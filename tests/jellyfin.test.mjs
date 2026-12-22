import assert from 'node:assert/strict';
import { once } from 'node:events';
import { createServer } from 'node:http';
import { test } from 'node:test';
import { gateway } from '../backend/gateway.mjs';

test('Jellyfin catalogue, original file, native HLS negotiation and teardown', async t => {
    const item = 'a'.repeat(32);
    const library = 'b'.repeat(32);
    const providerSession = 'jellyfin-play-session';
    const token = 'jellyfin-fixture-token';
    const root = '/Videos/' + item + '/';
    const calls = [];
    const upstream = createServer(async (req, res) => {
        const url = new URL(req.url, 'http://127.0.0.1');
        const text = [];
        for await (const chunk of req) text.push(chunk);
        const body = text.length ? JSON.parse(Buffer.concat(text)) : undefined;
        calls.push({ path: url.pathname, params: url.searchParams, auth: req.headers.authorization, body });
        const json = data => res.writeHead(200, { 'Content-Type': 'application/json' }).end(JSON.stringify(data));
        if (url.pathname === '/UserViews') return json({ Items: [{ Id: library, Name: 'Example', CollectionType: 'movies' }] });
        if (url.pathname === '/Items') return json({ Items: [{ Id: item, Name: 'Example film' }] });
        if (url.pathname === '/Items/' + item + '/PlaybackInfo') {
            return json({ PlaySessionId: providerSession, MediaSources: [{
                Id: item, Protocol: 'File', SupportsDirectPlay: true, SupportsTranscoding: true,
                TranscodingUrl: root + 'master.m3u8?api_key=' + token,
            }] });
        }
        if (url.pathname === root + 'stream') return res.writeHead(200, { 'Content-Type': 'video/mp4' }).end('file');
        if (url.pathname === root + 'master.m3u8') return res.end('#EXTM3U\nmain.m3u8\n');
        if (url.pathname === root + 'main.m3u8') return res.end('#EXTM3U\n#EXTINF:4,\nhls1/main/0.ts?api_key=' + token + '\n');
        if (url.pathname === root + 'hls1/main/0.ts') return res.writeHead(200, { 'Content-Type': 'video/mp2t' }).end('segment');
        if (url.pathname === '/Videos/ActiveEncodings' && req.method === 'DELETE') return res.writeHead(204).end();
        res.writeHead(404).end();
    });
    upstream.listen(0, '127.0.0.1');
    await once(upstream, 'listening');
    t.after(() => upstream.close());

    const { server, revoke } = gateway({
        provider: 'jellyfin', upstream: 'http://127.0.0.1:' + upstream.address().port, key: 'control', token,
    });
    server.listen(0, '127.0.0.1');
    await once(server, 'listening');
    t.after(async () => { await revoke(); server.close(); });
    const local = 'http://127.0.0.1:' + server.address().port;
    const headers = { Authorization: 'Bearer control' };
    const get = (path, method = 'GET') => fetch(local + path, { headers, method });
    const stream = path => fetch(local + path);
    const pick = body => body.split('\n').find(line => line.startsWith('/stream/'));

    assert.deepEqual(await (await get('/libraries')).json(), [{ id: library, kind: 'movie', label: 'Example' }]);
    assert.deepEqual(await (await get('/libraries/' + library + '/movie/0')).json(), [{ id: item, label: 'Example film', durationMs: 0 }]);
    assert.equal(calls.length, 2);
    const original = await (await get('/session/' + item, 'POST')).json();
    assert.equal(calls.at(-1).params.get('enableTranscoding'), 'false');
    assert.equal(await (await stream(original.path)).text(), 'file');
    assert.equal(calls.at(-1).params.get('static'), 'true');

    const before = calls.length;
    const conversion = await (await get('/session/' + item + '/720p', 'POST')).json();
    assert.equal(calls.length, before);
    const master = await (await stream(conversion.path)).text();
    assert.equal(calls[before].body.EnableDirectPlay, false);
    assert.equal(calls[before].body.MaxStreamingBitrate, 2000000);
    const index = await (await stream(pick(master))).text();
    assert.doesNotMatch(master + index, /api_key|jellyfin-fixture-token/);
    assert.equal(await (await stream(pick(index))).text(), 'segment');
    assert.ok(calls.every(call => call.auth.includes('Token="' + token + '"') && !call.params.has('api_key')));
    assert.equal((await get('/session', 'DELETE')).status, 200);
    assert.equal(calls.at(-1).path, '/Videos/ActiveEncodings');
    assert.equal(calls.at(-1).params.get('playSessionId'), providerSession);
    assert.match(calls.at(-1).params.get('deviceId'), /^[a-f0-9]{32}$/);
    assert.ok(!calls.some(call => call.path === '/Sessions/Playing/Stopped'));
    assert.equal((await stream(pick(index))).status, 401);
});

