import { createServer } from 'node:http';
import { readFileSync } from 'node:fs';
import { pathToFileURL } from 'node:url';

const HOUR = 3600000;
const SOURCE = 'https://api.themoviedb.org/3/trending/movie/week';

export function createTrendingServer({ token, request = fetch, now = Date.now }) {
    if (!token) throw new Error('A TMDB application read token is required.');
    let lastGood, pending, retryAt = 0;
    async function load() {
        const signal = AbortSignal.timeout(5000);
        async function readPage(page) {
            const response = await request(SOURCE + '?page=' + page, {
                headers: { Authorization: 'Bearer ' + token, Accept: 'application/json' },
                redirect: 'error', signal,
            });
            if (!response.ok) throw new Error('Trending source unavailable.');
            const body = await response.json();
            if (!Array.isArray(body.results)) throw new Error('Invalid trending source response.');
            return body;
        }
        const first = await readPage(1);
        const remaining = Number.isInteger(first.total_pages) ? Math.max(0, Math.min(4, first.total_pages - 1)) : 0;
        const pages = [first, ...await Promise.all(Array.from({ length: remaining }, (_, index) => readPage(index + 2)))];
        const ids = new Set();
        let validResults = 0;
        for (const { results } of pages) {
            for (const entry of results) {
                if (!Number.isSafeInteger(entry?.id) || entry.id <= 0) continue;
                validResults++;
                if (!entry.adult && ids.size < 100) ids.add(entry.id);
            }
        }
        if (validResults === 0 && pages.some(page => page.results.length > 0))
            throw new Error('Trending source supplied no valid movie IDs.');
        lastGood = { refreshedAt: now(), tmdbIds: [...ids] };
    }
    return createServer(async (req, res) => {
        if (req.url !== '/v1/trending-films' || req.method !== 'GET') {
            res.writeHead(404).end();
            return;
        }
        if ((!lastGood || now() - lastGood.refreshedAt >= 6 * HOUR) && now() >= retryAt) {
            if (!pending) pending = load().catch(() => { retryAt = now() + 5 * 60000; })
                .finally(() => { pending = null; });
            await pending;
        }
        if (!lastGood || now() - lastGood.refreshedAt > 7 * 24 * HOUR) {
            res.writeHead(503, { 'Cache-Control': 'no-store', 'Retry-After': '300' }).end();
            return;
        }
        res.writeHead(200, { 'Content-Type': 'application/json', 'Cache-Control': 'public, max-age=300' });
        res.end(JSON.stringify(lastGood));
    });
}

if (process.argv[1] && pathToFileURL(process.argv[1]).href === import.meta.url) {
    const file = process.env.JELLYCAST_TMDB_TOKEN_FILE;
    const token = file ? readFileSync(file, 'utf8').trim() : process.env.JELLYCAST_TMDB_TOKEN?.trim();
    delete process.env.JELLYCAST_TMDB_TOKEN;
    const port = Number(process.env.JELLYCAST_TRENDING_PORT ?? 38500);
    createTrendingServer({ token }).listen(port, '127.0.0.1');
}
