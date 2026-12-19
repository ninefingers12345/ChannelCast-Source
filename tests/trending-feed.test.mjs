import assert from 'node:assert/strict';
import { once } from 'node:events';
import { test } from 'node:test';
import { createTrendingServer } from '../backend/trending-feed.mjs';

test('TMDB trending feed sends only ranked IDs, shares cache and tolerates temporary failure', async () => {
    let clock = Date.UTC(2026, 11, 13);
    let calls = 0;
    let fail = false;
    const server = createTrendingServer({
        token: 'test-only-token',
        now: () => clock,
        request: async (url, options) => {
            calls++;
            assert.equal(new URL(url).pathname, '/3/trending/movie/week');
            assert.equal(options.headers.Authorization, 'Bearer test-only-token');
            if (fail) return new Response(null, { status: 429 });
            const page = Number(new URL(url).searchParams.get('page'));
            return Response.json({ total_pages: 2, results: page === 1 ?
                [{ id: 3, title: 'Not emitted' }, { id: 2 }] : [{ id: 2 }, { id: 1 }] });
        },
    }).listen(0, '127.0.0.1');
    await once(server, 'listening');
    const url = 'http://127.0.0.1:' + server.address().port + '/v1/trending-films';
    try {
        const [first, second] = await Promise.all([fetch(url), fetch(url)]);
        for (const response of [first, second])
            assert.deepEqual(await response.json(), { refreshedAt: clock, tmdbIds: [3, 2, 1] });
        assert.equal(calls, 2);
        assert.equal((await fetch(url + '?source=other')).status, 404);
        clock += 7 * 3600000;
        fail = true;
        assert.deepEqual((await (await fetch(url)).json()).tmdbIds, [3, 2, 1]);
        assert.equal((await fetch(url)).status, 200);
        assert.equal(calls, 3);
        clock += 8 * 86400000;
        assert.equal((await fetch(url)).status, 503);
    } finally {
        await new Promise(resolve => server.close(resolve));
    }
});
