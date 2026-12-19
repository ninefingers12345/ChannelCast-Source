import assert from 'node:assert/strict';
import { createServer } from 'node:http';
import { once } from 'node:events';
import { setTimeout as sleep } from 'node:timers/promises';
import { test } from 'node:test';
import { gateway } from '../backend/gateway.mjs';

test('origins with embedded credentials or paths are rejected', () => {
    for (const upstream of ['http://user:pass@localhost', 'https://localhost/prefix', 'file:///tmp']) {
        assert.throws(() => gateway({ upstream, token: 'test', key: 'test', port: 38479 }));
    }
});

test('browse without playback, authorise file streaming, seek and revoke', async t => {
    const seen = [];
    const mock = createServer((req, res) => {
        seen.push({ url: req.url, token: req.headers['x-plex-token'], range: req.headers.range });
        if (req.url.startsWith('/library/parts/')) {
            res.writeHead(206, { 'content-type': 'video/mp4', 'content-range': 'bytes 2-4/10' });
            return res.end('234');
        }
        let data;
        if (req.url === '/library/sections') {
            data = { Directory: [{ key: '1', title: 'Films', type: 'movie' }] };
        } else if (req.url.startsWith('/library/sections/1/all?')) {
            data = { Metadata: [{ ratingKey: '5', title: 'Fixture' }] };
        } else {
            const part = req.url.endsWith('/6') ? 'http://127.0.0.1/invalid' : '/library/parts/10/20/fixture.mp4';
            data = { Metadata: [{ type: 'movie', Media: [{ Part: [{ key: part }] }] }] };
        }
        res.setHeader('content-type', 'application/json');
        res.end(JSON.stringify({ MediaContainer: data }));
    }).listen(0, '127.0.0.1');
    t.after(() => mock.close());
    await once(mock, 'listening');

    const { server, revoke } = gateway({
        upstream: 'http://127.0.0.1:' + mock.address().port,
        token: 'fixture-only-secret',
        key: 'control-key',
        sessionIdleMs: 400,
    });
    server.listen(0, '127.0.0.1');
    t.after(() => { revoke(); server.close(); });
    await once(server, 'listening');
    const local = 'http://127.0.0.1:' + server.address().port;
    const headers = { Authorization: 'Bearer control-key' };

    assert.equal((await fetch(local + '/libraries')).status, 401);
    assert.equal(seen.length, 0);
    assert.deepEqual(await (await fetch(local + '/libraries', { headers })).json(),
        [{ id: '1', label: 'Films', kind: 'movie' }]);
    assert.deepEqual(await (await fetch(local + '/libraries/1/movie/0', { headers })).json(),
        [{ id: '5', label: 'Fixture', durationMs: 0 }]);
    assert.equal(seen.length, 2);
    assert.equal((await fetch(local + '/session/6', { headers, method: 'POST' })).status, 409);
    const response = await fetch(local + '/session/5', { headers, method: 'POST' });
    const payload = await response.text();
    assert.doesNotMatch(payload, /fixture-only-secret|library\/parts/);
    const { path } = JSON.parse(payload);
    assert.equal(seen.filter(row => row.url.startsWith('/library/parts/')).length, 0);
    const media = await fetch(local + path, { headers: { Range: 'bytes=2-4' } });
    assert.equal(media.status, 206);
    assert.equal(media.headers.get('content-range'), 'bytes 2-4/10');
    assert.equal(await media.text(), '234');
    assert.equal(seen.at(-1).range, 'bytes=2-4');
    assert.ok(seen.every(entry => entry.token === 'fixture-only-secret'));
    assert.equal((await fetch(local + '/session', { headers, method: 'DELETE' })).status, 200);
    assert.equal((await fetch(local + path)).status, 401);
    const abandoned = await (await fetch(local + '/session/5', { headers, method: 'POST' })).json();
    await sleep(1000);
    assert.equal((await fetch(local + abandoned.path)).status, 401);
});

