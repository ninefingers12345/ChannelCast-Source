import { mediaResponse, mediaType, singleRange } from './media-transfer.mjs';

const playlistType = 'application/vnd.apple.mpegurl';
const maxPlaylistSize = 4 * 1024 * 1024;

export function hlsSession({ id, base, request, token, headers, prepare, validResource, pingProvider, stopProvider }) {
    const localPath = '/stream/' + id + '/';

    const resources = new Map();
    const identifiers = new Map();
    let resourceBytes = 0;
    let negotiation;
    let startAttempt;
    let resolution = null;
    let mediaServed = false;
    let negotiationStarted;
    let negotiationMs = null;
    let firstSegmentResponseMs = null;
    let lastActivity = Date.now();

    function register(reference, source) {
        const target = new URL(reference, new URL(source, base));
        if (target.origin !== base.origin || !validResource(target) ||
            target.username || target.password || target.hash || /%2f|%5c|%00/i.test(target.pathname)) {
            throw new Error('Plex returned a resource outside this transcode session.');
        }
        for (const key of Array.from(target.searchParams.keys())) {
            if (['x-plex-token', 'api_key', 'x-emby-token', 'x-mediabrowser-token'].includes(key.toLowerCase())) {
                target.searchParams.delete(key);
            }
        }
        const path = target.pathname + target.search;
        let name = identifiers.get(path);
        if (!name) {
            if (resources.size >= 20000 || resourceBytes + path.length > 2 * 1024 * 1024 || path.length > 4096) {
                throw new Error('Provider playlist resource limit exceeded.');
            }
            resourceBytes += path.length;
            name = String(resources.size + 1);
            if (target.pathname.endsWith('.m3u8')) name += '.m3u8';
            resources.set(name, path);
            identifiers.set(path, name);
        }
        return localPath + name;
    }

    async function serve(name, req, res, signal, sessionSignal, deliver) {
        const initial = name === 'index.m3u8';
        const playlist = name.endsWith('.m3u8');
        const source = initial ? undefined : resources.get(name);
        if (!initial && !source) {
            res.writeHead(404).end();
            return;
        }
        if (req.method !== 'GET' && (playlist || req.method !== 'HEAD')) {
            res.writeHead(405, { Allow: playlist ? 'GET' : 'GET, HEAD' }).end();
            return;
        }
        if (req.headers.range && !singleRange.test(req.headers.range)) {
            res.writeHead(400).end();
            return;
        }
        lastActivity = Date.now();
        if (initial && !negotiation) {
            negotiationStarted = performance.now();
            negotiation = prepare(AbortSignal.any([sessionSignal, AbortSignal.timeout(15000)])).then(path => {
                negotiationMs = Math.round(performance.now() - negotiationStarted);
                return path;
            }).catch(error => {
                negotiation = undefined;
                throw error;
            });
        }
        const start = initial ? await negotiation : undefined;
        signal.throwIfAborted();
        const path = initial ? start : source;
        const upstreamHeaders = { ...headers };
        if (req.headers.range && !name.endsWith('.m3u8')) upstreamHeaders.Range = req.headers.range;
        const requestSignal = playlist ? AbortSignal.any([signal, AbortSignal.timeout(30000)]) : signal;
        const upstream = mediaResponse(request, path, { method: req.method, headers: upstreamHeaders,
            signal: requestSignal, accept: '*/*' });
        if (initial) startAttempt = upstream;
        const response = await upstream;
        if (response.status === 416 && !playlist) {
            await response.body?.cancel();
            const range = response.headers.get('content-range');
            res.writeHead(416, range ? { 'Content-Range': range } : {}).end();
            return;
        }
        if (![200, 206].includes(response.status)) {
            await response.body?.cancel();
            throw new Error('The provider did not supply the transcoded resource.');
        }
        if (playlist) {
            const reader = response.body.getReader();
            const decoder = new TextDecoder();
            let size = 0;
            let text = '';
            try {
                for (;;) {
                    const { done, value } = await reader.read();
                    if (done) break;
                    size += value.length;
                    if (size > maxPlaylistSize) throw new Error('Plex playlist too large.');
                    text += decoder.decode(value, { stream: true });
                }
                text += decoder.decode();
            } finally {
                await reader.cancel().catch(() => {});
            }
            if (!text.startsWith('#EXTM3U')) throw new Error('Invalid Plex HLS playlist.');
            const rewritten = text.split(/\r?\n/).map(line => {
                const value = line.trim();
                if (!value || (value.startsWith('#') && !value.startsWith('#EXT'))) return '';
                if (!value.startsWith('#')) return register(value, path);
                if (/^#EXT-X-(DEFINE|CONTENT-STEERING):/.test(value) ||
                    /\bURI\s*=(?!\s*")/.test(value)) {
                    throw new Error('Unsupported HLS resource declaration.');
                }
                return value.replace(/(URI=")([^"]+)"/g, (_, prefix, uri) => prefix + register(uri, path) + '"');
            }).join('\n');
            if ((token.length >= 8 && rewritten.includes(token)) || /x-plex-token|api_key|x-emby-token|x-mediabrowser-token/i.test(rewritten)) {
                throw new Error('Refusing to forward a playlist with credentials.');
            }
            const resolutions = [...new Set([...text.matchAll(/^#EXT-X-STREAM-INF:.*?\bRESOLUTION=(\d{1,5}x\d{1,5})(?=,|\r?$)/gm)]
                .map(match => match[1]))];
            if (resolutions.length === 1) resolution = resolutions[0];
            res.writeHead(200, { 'Content-Type': playlistType, 'Cache-Control': 'no-store' }).end(rewritten);
            return;
        }
        const type = response.headers.get('content-type') ?? '';
        if (!mediaType.test(type) || response.headers.has('content-encoding')) {
            await response.body?.cancel();
            throw new Error('Unexpected Plex transcode resource type.');
        }
        const outputHeaders = { 'Content-Type': type, 'Cache-Control': 'no-store' };
        for (const key of ['content-length', 'content-range', 'accept-ranges']) {
            if (response.headers.has(key)) outputHeaders[key] = response.headers.get(key);
        }
        if (req.method === 'HEAD') {
            res.writeHead(response.status, outputHeaders).end();
            return;
        }
        firstSegmentResponseMs ??= Math.round(performance.now() - negotiationStarted);
        res.writeHead(response.status, outputHeaders);
        mediaServed = true;
        await deliver(response.body, res);
    }

    const ping = setInterval(async () => {
        if (!startAttempt || Date.now() - lastActivity >= 90000) return;
        try { await pingProvider(); }
        catch { /* A later request can recover from a brief provider outage. */ }
    }, 25000);
    ping.unref();

    return {
        path: localPath + 'index.m3u8',
        serve,
        diagnostics: () => ({ resolution, mediaServed, negotiationMs, firstSegmentResponseMs }),
        async stop() {
            clearInterval(ping);
            if (!startAttempt) return;
            await startAttempt.catch(() => {});
            await stopProvider();
        },
    };
}
