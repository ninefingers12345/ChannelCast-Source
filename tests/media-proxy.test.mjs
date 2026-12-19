import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { once } from 'node:events';
import { createServer } from 'node:http';
import { test } from 'node:test';
import { setTimeout as wait } from 'node:timers/promises';
import { gateway } from '../backend/gateway.mjs';
import { mediaType, singleRange } from '../backend/media-transfer.mjs';

const mib = 1024 * 1024;
const fixtureSize = Number(process.env.JELLYCAST_BENCHMARK_MIB ?? 8) * mib;
const block = Buffer.alloc(64 * 1024);
for (let i = 0; i < block.length; i++) block[i] = i % 251;
const plexFile = '/library/parts/8/12/movie.mkv';
const jellyfinId = 'ab'.repeat(16);
const jellyfinFile = '/Videos/' + jellyfinId + '/stream';
const auth = token => ({ Authorization: 'Bearer ' + token });

test('media boundary accepts only a single bounded byte-range expression and media types', () => {
    for (const range of ['bytes=0-1023', 'bytes=64-', 'bytes=-32']) assert.match(range, singleRange);
    for (const range of ['bytes=0-1,3-4', 'items=0-5', 'bytes=-', 'bytes=' + '9'.repeat(21) + '-']) {
        assert.doesNotMatch(range, singleRange);
    }
    for (const type of ['video/x-matroska', 'audio/flac', 'application/mp4', 'application/octet-stream']) {
        assert.match(type, mediaType);
    }
    for (const type of ['text/html', 'application/json', 'application/mp4-script']) assert.doesNotMatch(type, mediaType);
});

async function listen(server, t) {
    server.listen(0, '127.0.0.1');
    await once(server, 'listening');
    t.after(() => { server.closeAllConnections(); server.close(); });
    return 'http://127.0.0.1:' + server.address().port;
}

async function setup(t, provider, options = {}) {
    const mediaSize = options.mediaSize ?? fixtureSize;
    const state = { requests: 0, open: 0, fail: false, redirect: false, hold: false };
    const sourcePath = provider === 'plex' ? plexFile : jellyfinFile;
    const token = 'fixture-provider-token';
    const fixture = createServer(async (req, res) => {
        const path = new URL(req.url, 'http://localhost').pathname;
        if (!(req.headers['x-plex-token'] === token || req.headers.authorization?.includes(token))) {
            return res.writeHead(401).end();
        }
        if (path.endsWith('/PlaybackInfo')) {
            return res.end(JSON.stringify({ MediaSources: [{ Id: jellyfinId, SupportsDirectPlay: true, Protocol: 'File' }] }));
        }
        if (path === '/library/metadata/8') {
            return res.end(JSON.stringify({ MediaContainer: { Metadata: [{ type: 'movie', Media: [{
                Part: [{ key: sourcePath }],
            }] }] } }));
        }
        if (path !== sourcePath) return res.writeHead(404).end();
        state.requests++;
        if (state.fail) { state.fail = false; return res.writeHead(503).end(); }
        if (state.redirect) return res.writeHead(302, { Location: 'http://example.invalid/media' }).end();
        const match = /^bytes=(\d+)-(\d*)$/.exec(req.headers.range ?? '');
        const start = match ? Number(match[1]) : 0;
        const end = match?.[2] ? Math.min(mediaSize - 1, Number(match[2])) : mediaSize - 1;
        if (start > end) return res.writeHead(416, { 'Content-Range': 'bytes */' + mediaSize }).end();
        const headers = { 'Content-Type': 'video/x-matroska', 'Content-Length': end - start + 1,
            'Accept-Ranges': 'bytes' };
        if (match) headers['Content-Range'] = 'bytes ' + start + '-' + end + '/' + mediaSize;
        res.writeHead(match ? 206 : 200, headers);
        if (req.method === 'HEAD') return res.end();
        state.open++;
        res.once('close', () => state.open--);
        for (let offset = start; offset <= end && !res.destroyed;) {
            const index = offset % block.length;
            const length = Math.min(block.length - index, end - offset + 1);
            const writable = res.write(block.subarray(index, index + length));
            offset += length;
            if (state.hold) return;
            if (!writable) {
                try { await once(res, 'drain', { signal: AbortSignal.timeout(2000) }); }
                catch { res.destroy(); return; }
            }
        }
        res.end();
    });
    const direct = await listen(fixture, t);
    const { server, closeAllPlayback } = gateway({ upstream: direct, provider, token, key: 'admin',
        scheduleFile: ':memory:', ...options });
    t.after(closeAllPlayback);
    const proxy = await listen(server, t);
    function call(path, key, method = 'GET', body) {
        return fetch(proxy + path, { method, headers: { ...auth(key), 'Content-Type': 'application/json' },
            body: body ? JSON.stringify(body) : undefined });
    }
    const { id } = await (await call('/channels', 'admin', 'POST', { name: 'Fixture', anchor: Date.now(),
        lineup: [{ itemId: provider === 'plex' ? '8' : jellyfinId, title: 'Fixture media', durationMs: 3600000 }] })).json();
    async function viewer(index, allowed = true) {
        const name = 'viewer_' + index;
        const credentials = { name, password: 'fixture-password-long' };
        assert.equal((await call('/accounts', 'admin', 'POST', credentials)).status, 201);
        if (!allowed) assert.equal((await call('/channels/' + id + '/access', 'admin', 'POST',
            { name, allowed })).status, 200);
        return (await (await call('/auth/login', '', 'POST', credentials)).json()).token;
    }
    const tune = key => fetch(proxy + '/channels/' + id + '/programmes/0/0/play', {
        method: 'POST', headers: { ...auth(key), 'X-JellyCast-Media-Auth': 'bearer' },
    });
    const directHeaders = provider === 'plex' ? { 'X-Plex-Token': token } : { Authorization: 'MediaBrowser Token="' + token + '"' };
    return { state, proxy, direct: direct + sourcePath, directHeaders, viewer, tune, call };
}

async function consume(url, headers) {
    const started = performance.now();
    const result = await fetch(url, { headers });
    assert.equal(result.status, 200);
    const hash = createHash('sha256');
    let bytes = 0;
    let firstByteMs;
    for await (const part of result.body) {
        firstByteMs ??= performance.now() - started;
        bytes += part.length;
        hash.update(part);
    }
    assert.equal(bytes, fixtureSize);
    return { bytes, hash: hash.digest('hex'), firstByteMs };
}

async function measure(urls) {
    const started = performance.now();
    const cpu = process.cpuUsage();
    const initialRss = process.memoryUsage.rss();
    let peakRss = initialRss;
    const sample = setInterval(() => { peakRss = Math.max(peakRss, process.memoryUsage.rss()); }, 10);
    let files;
    try { files = await Promise.all(urls.map(([url, headers]) => consume(url, headers))); }
    finally { clearInterval(sample); }
    const elapsed = performance.now() - started;
    const usage = process.cpuUsage(cpu);
    return { files, metrics: { Mbps: Math.round(files.length * fixtureSize * 8 / elapsed / 1000),
        cpuMs: Math.round((usage.user + usage.system) / 1000), rssIncreaseMiB: Math.ceil((peakRss - initialRss) / mib),
        meanFirstByteMs: Math.round(files.reduce((sum, file) => sum + file.firstByteMs, 0) / files.length) } };
}

for (const provider of ['plex', 'jellyfin']) {
    test(provider + ' direct vs proxy with four independent concurrent byte-identical streams', async t => {
        const fixture = await setup(t, provider, { maxStreams: 4 });
        const keys = await Promise.all([0, 1, 2, 3, 4].map(i => fixture.viewer(i)));
        const denied = await fixture.viewer(5, false);
        assert.equal((await fixture.tune(denied)).status, 404);
        const paths = await Promise.all(keys.slice(0, 4).map(async key => {
            const result = await fixture.tune(key);
            assert.equal(result.status, 200);
            return (await result.json()).path;
        }));
        assert.equal(fixture.state.requests, 0);
        assert.equal((await fixture.tune(keys[4])).status, 429);
        const first = fixture.proxy + paths[0];
        assert.equal((await fetch(first)).status, 401);
        assert.equal((await fetch(first, { headers: auth(keys[1]) })).status, 401);
        assert.equal((await fetch(first + '/http://example.invalid', { headers: auth(keys[0]) })).status, 403);
        assert.equal((await fetch(first, { headers: { ...auth(keys[0]), Range: 'bytes=0-9,12-13' } })).status, 400);
        const seek = await fetch(first, { headers: { ...auth(keys[0]), Range: 'bytes=4096-8191' } });
        assert.equal(seek.status, 206);
        assert.equal(seek.headers.get('content-range'), 'bytes 4096-8191/' + fixtureSize);
        assert.deepEqual(Buffer.from(await seek.arrayBuffer()), block.subarray(4096, 8192));
        const unavailable = await fetch(first, { headers: { ...auth(keys[0]), Range: 'bytes=' + fixtureSize + '-' } });
        assert.equal(unavailable.status, 416);
        await unavailable.body.cancel();
        fixture.state.fail = true;
        assert.equal((await fetch(first, { headers: auth(keys[0]) })).status, 502);
        fixture.state.redirect = true;
        assert.equal((await fetch(first, { headers: auth(keys[0]) })).status, 502);
        fixture.state.redirect = false;
        const direct = await measure(paths.map(() => [fixture.direct, fixture.directHeaders]));
        const proxy = await measure(paths.map((path, i) => [fixture.proxy + path, auth(keys[i])]));
        assert.deepEqual(proxy.files.map(file => file.hash), direct.files.map(file => file.hash));
        t.diagnostic(JSON.stringify({ MiBPerStream: fixtureSize / mib, direct: direct.metrics, proxy: proxy.metrics }));
        const stats = await (await fixture.call('/lab/playback', 'admin')).json();
        assert.equal(stats.length, 4);
        assert.ok(stats.every(row => row.bytesDelivered >= fixtureSize && row.mode === 'Original'));
        fixture.state.hold = true;
        const abort = new AbortController();
        const interrupted = await fetch(first, { headers: auth(keys[0]), signal: abort.signal });
        assert.equal(interrupted.status, 200);
        assert.ok((await interrupted.body.getReader().read()).value.length);
        abort.abort();
        for (let i = 0; fixture.state.open && i < 40; i++) await wait(20);
        assert.equal(fixture.state.open, 0);
        assert.equal((await fixture.call('/session', keys[0], 'DELETE')).status, 200);
        assert.equal((await fetch(first, { headers: auth(keys[0]) })).status, 403);
    });
}

test('aggregate bandwidth cap paces two simultaneous viewers', async t => {
    const fixture = await setup(t, 'plex', { bandwidthBps: 2_000_000 });
    const keys = await Promise.all([1, 2].map(i => fixture.viewer(i)));
    const paths = await Promise.all(keys.map(async key => (await (await fixture.tune(key)).json()).path));
    const started = performance.now();
    await Promise.all(paths.map(async (path, i) => {
        const response = await fetch(fixture.proxy + path, { headers: { ...auth(keys[i]), Range: 'bytes=0-124999' } });
        assert.equal(response.status, 206);
        assert.equal((await response.arrayBuffer()).byteLength, 125000);
    }));
    assert.ok(performance.now() - started >= 800, '250 KB must share the same 2 Mb/s budget');
});

test('Plex proxy preserves authenticated byte ranges across 2 and 4 GiB', async t => {
    const size = 5 * 1024 ** 3;
    const fixture = await setup(t, 'plex', { mediaSize: size });
    const key = await fixture.viewer(0);
    const response = await fixture.tune(key);
    assert.equal(response.status, 200);
    const stream = fixture.proxy + (await response.json()).path;
    for (const boundary of [2 ** 31, 2 ** 32]) {
        const start = boundary - 4;
        const end = boundary + 3;
        const media = await fetch(stream, { headers: { ...auth(key), Range: 'bytes=' + start + '-' + end } });
        assert.equal(media.status, 206);
        assert.equal(media.headers.get('content-range'), 'bytes ' + start + '-' + end + '/' + size);
        assert.deepEqual(Buffer.from(await media.arrayBuffer()),
            Buffer.from(Array.from({ length: 8 }, (_, i) => block[(start + i) % block.length])));
    }
    const outside = await fetch(stream, { headers: { ...auth(key), Range: 'bytes=' + size + '-' } });
    assert.equal(outside.status, 416);
    await outside.body.cancel();
});