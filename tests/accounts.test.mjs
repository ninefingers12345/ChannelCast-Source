import assert from 'node:assert/strict';
import { once } from 'node:events';
import { createServer, get } from 'node:http';
import { networkInterfaces, tmpdir } from 'node:os';
import { mkdtemp, rm } from 'node:fs/promises';
import { join } from 'node:path';
import { test } from 'node:test';
import { gateway } from '../backend/gateway.mjs';
import { accountStore } from '../backend/accounts.mjs';

test('remembered TV sessions survive restart and expiry of ordinary sessions', async t => {
    const directory = await mkdtemp(join(tmpdir(), 'jellycast-remembered-session-'));
    t.after(() => rm(directory, { recursive: true, force: true }));
    const filename = join(directory, 'accounts.sqlite');
    let now = Date.now();
    t.mock.method(Date, 'now', () => now);
    const name = 'fixture-tv';
    const password = 'temporary-fixture-password';
    let remembered;
    let ordinary;
    let secondDevice;
    const first = accountStore(filename);
    try {
        assert.equal(await first.create(name, password), true);
        ordinary = await first.login(name, password);
        remembered = await first.login(name, password, true);
        secondDevice = await first.login(name, password, true);
        assert.equal(first.identity(remembered.token).name, name);
    } finally { first.close(); }
    now += 365 * 24 * 60 * 60 * 1000;
    const reloaded = accountStore(filename);
    try {
        assert.equal(reloaded.identity(ordinary.token), undefined);
        const id = reloaded.identity(remembered.token).id;
        reloaded.logout(id);
        assert.equal(reloaded.identity(remembered.token), undefined);
        assert.equal(reloaded.identity(secondDevice.token).name, name);
        assert.equal(reloaded.remove(name), true);
        assert.equal(reloaded.identity(secondDevice.token), undefined);
    } finally { reloaded.close(); }
});

test('viewer grants constrain guides and media and independent sessions stop on revocation', async t => {
    const upstream = createServer((req, res) => {
        if (req.url.startsWith('/library/parts/')) {
            return res.writeHead(200, { 'Content-Type': 'video/mp4' }).end('fixture');
        }
        res.writeHead(200, { 'Content-Type': 'application/json' }).end(JSON.stringify({
            MediaContainer: { Metadata: [{ type: 'movie', Media: [{ Part: [{ key: '/library/parts/1/1/movie.mp4' }] }] }] },
        }));
    });
    upstream.listen(0, '127.0.0.1');
    await once(upstream, 'listening');
    t.after(() => upstream.close());
    const { server } = gateway({
        upstream: 'http://127.0.0.1:' + upstream.address().port, token: 'secret', key: 'admin-key',
        scheduleFile: ':memory:', publicOrigin: 'https://watch.example.test', tvPreview: true, lanViewer: true,
    });
    server.listen(0, '0.0.0.0');
    await once(server, 'listening');
    t.after(() => server.close());
    const base = 'http://127.0.0.1:' + server.address().port;
    const request = (path, method = 'GET', key, body) => fetch(base + path, {
        method, headers: { ...(key ? { Authorization: 'Bearer ' + key } : {}), 'Content-Type': 'application/json' },
        body: body ? JSON.stringify(body) : undefined,
    });
    const owner = 'admin-key';
    const anchor = Date.now();
    const create = name => request('/channels', 'POST', owner,
        { name, anchor, lineup: [{ itemId: '1', title: 'Film', durationMs: 3600000 }] });
    const { id: first } = await (await create('One')).json();
    const { id: second } = await (await create('Two')).json();

    const credentials = { name: 'viewer_one', password: 'lengthy-test-password' };
    assert.deepEqual(await (await request('/accounts', 'GET', owner)).json(), []);
    for (const invalid of [{ ...credentials, name: 'Viewer One' }, { ...credentials, password: 'short' }]) {
        const rejected = await request('/accounts', 'POST', owner, invalid);
        assert.equal(rejected.status, 400);
        assert.match((await rejected.json()).error, /lowercase username.*password of 12/);
    }
    assert.equal((await request('/accounts', 'POST', owner, credentials)).status, 201);
    assert.equal((await request('/accounts', 'POST', owner, credentials)).status, 409);
    assert.equal((await request('/auth/login', 'POST', undefined, { ...credentials, password: 'wrong' })).status, 401);
    const login = async () => (await (await request('/auth/login', 'POST', undefined, credentials)).json()).token;
    const a = await login();
    const b = await login();
    assert.notEqual(a, b);
    assert.equal((await request('/accounts')).status, 401);
    assert.equal((await request('/accounts', 'GET', a)).status, 403);
    const access = (channel, allowed) => request('/channels/' + channel + '/access', 'POST', owner, { name: credentials.name, allowed });
    const guide = channel => '/channels/' + channel + '/guide?from=' + anchor + '&to=' + (anchor + 60000);
    const programme = channel => '/channels/' + channel + '/programmes/0/0/play';
    assert.equal((await request(guide(first), 'GET', a)).status, 200);
    assert.equal((await access(first, false)).status, 200);
    assert.equal((await request(guide(first), 'GET', a)).status, 404);
    assert.deepEqual(await (await request('/accounts', 'GET', owner)).json(), [
        { name: credentials.name, removedChannels: [first], watchedMs: 0, lastWatched: null, mostWatchedChannel: null },
    ]);
    assert.equal((await access(first, true)).status, 200);
    assert.equal((await request(guide(first), 'GET', a)).status, 200);
    assert.equal((await request('/session/1', 'POST', a)).status, 403);
    assert.equal((await request(programme(first).replace('/play', '/details'), 'GET', a)).status, 200);
    const playA = await (await request(programme(first), 'POST', a)).json();
    const playB = await (await request(programme(second), 'POST', b)).json();
    assert.notEqual(playA.path, playB.path);
    const local = Object.values(networkInterfaces()).flat().find(({ family, address }) =>
        family === 'IPv4' && /^(10\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.)/.test(address));
    if (local) {
        const lanOrigin = 'http://' + local.address + ':' + server.address().port;
        const lanLogin = await fetch(lanOrigin + '/auth/login', {
            method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(credentials),
        });
        assert.equal(lanLogin.status, 200);
        const lanToken = (await lanLogin.json()).token;
        assert.equal((await fetch(lanOrigin + '/channels', {
            headers: { Authorization: 'Bearer ' + lanToken },
        })).status, 200);
        assert.equal(await (await fetch(lanOrigin + playB.path)).text(), 'fixture');
        assert.equal((await fetch(lanOrigin + '/admin/')).status, 404);
        const spoofedStatus = headers => new Promise((resolve, reject) => {
            get(lanOrigin + '/channels', { headers }, response => {
                response.resume();
                resolve(response.statusCode);
            }).on('error', reject);
        });
        assert.equal(await spoofedStatus({ Host: '127.0.0.1:' + server.address().port,
            Authorization: 'Bearer ' + owner }), 403);
        assert.equal(await spoofedStatus({ Host: 'watch.example.test', 'X-Forwarded-Proto': 'https',
            Authorization: 'Bearer ' + lanToken }), 403);
    } else {
        t.diagnostic('No private IPv4 interface available for the LAN transport assertions.');
    }
    const progress = (key, playbackId, positionMs) =>
        request('/session/progress', 'POST', key, { playbackId, positionMs });
    assert.equal((await progress(b, playA.playbackId, 90000)).status, 409);
    assert.equal((await progress(a, playA.playbackId, 90000)).status, 200);
    assert.equal((await (await request(guide(second), 'GET', b)).json())[0].resumeMs, 90000);
    assert.equal(await (await request(playA.path)).text(), 'fixture');
    const heartbeat = () => request('/session/keepalive', 'POST', a, { path: playA.path });
    assert.equal((await heartbeat()).status, 200);
    await new Promise(resolve => setTimeout(resolve, 15));
    assert.equal(await (await request(playA.path)).text(), 'fixture');
    assert.equal((await heartbeat()).status, 200);
    const [stats] = await (await request('/accounts', 'GET', owner)).json();
    assert.ok(stats.watchedMs > 0);
    assert.equal(stats.lastWatched.channel, first);
    assert.equal(stats.mostWatchedChannel, first);
    assert.equal((await access(first, false)).status, 200);
    assert.equal((await request(playA.path)).status, 401);
    assert.equal((await request(programme(first).replace('/play', '/details'), 'GET', a)).status, 404);
    assert.equal((await progress(a, playA.playbackId, 125000)).status, 409);
    assert.equal(await (await request(playB.path)).text(), 'fixture');
    assert.equal((await progress(b, playB.playbackId, 3600000)).status, 200);
    assert.equal((await (await request(guide(second), 'GET', b)).json())[0].resumeMs, 0);
    assert.equal((await request('/auth/session', 'DELETE', b)).status, 200);
    assert.equal((await request(playB.path)).status, 401);
    assert.equal((await request('/channels', 'GET', b)).status, 401);
    assert.equal((await request(programme(first), 'POST', a)).status, 404);
    const remote = (path, auth, forwarded = 'https') => new Promise((resolve, reject) => {
        get(base + path, { headers: {
            Host: 'watch.example.test', 'X-Forwarded-Proto': forwarded, Authorization: 'Bearer ' + auth,
        } }, async response => {
            try {
                const chunks = [];
                for await (const chunk of response) chunks.push(chunk);
                resolve({ status: response.statusCode, json: () => JSON.parse(Buffer.concat(chunks)) });
            } catch (error) { reject(error); }
        }).on('error', reject);
    });
    assert.equal((await remote('/channels', a, 'http')).status, 403);
    assert.equal((await remote('/channels', owner)).status, 401);
    assert.equal((await remote('/admin/', a)).status, 404);
    assert.equal((await remote('/accounts', owner)).status, 404);
    assert.deepEqual((await (await remote('/channels', a)).json()).map(channel => channel.id), [second]);
    const playing = await (await request(programme(second), 'POST', a)).json();
    assert.equal((await request('/channels/' + second + '/options', 'POST', owner, { enabled: false })).status, 200);
    assert.equal((await request(playing.path)).status, 401);
    assert.deepEqual(await (await request('/channels', 'GET', a)).json(), []);
    assert.equal((await request('/channels/' + second + '/options', 'POST', owner, { enabled: true })).status, 200);
    assert.equal((await (await request('/channels', 'GET', a)).json()).length, 1);
    assert.equal((await request('/lab/tv-preview', 'POST')).status, 404);
    const previewResponse = await fetch(base + '/lab/tv-preview', {
        method: 'POST', headers: { 'X-JellyCast-Preview': 'local-tv' },
    });
    assert.equal(previewResponse.status, 200);
    const preview = (await previewResponse.json()).token;
    assert.equal((await (await request('/channels', 'GET', preview)).json()).length, 2);
    const window = '/channels/grid?from=' + anchor + '&to=' + (anchor + 60000);
    const previewGrid = await (await request(window, 'GET', preview)).json();
    assert.equal(previewGrid.length, 2);
    assert.equal(previewGrid[0].programmes[0].title, 'Film');
    const viewerGrid = await (await request(window, 'GET', a)).json();
    assert.deepEqual(viewerGrid.map(channel => channel.id), [second]);
    assert.equal((await remote(window, preview)).status, 401);
    const art = 'data:image/png;base64,AAAA';
    assert.equal((await request('/channels/' + first + '/options', 'POST', owner, { thumbnail: art })).status, 200);
    assert.equal((await request('/channels/' + first + '/art', 'GET', a)).status, 404);
    assert.deepEqual(await (await request('/channels/' + first + '/art', 'GET', preview)).json(), { thumbnail: art });
    assert.equal((await request('/accounts', 'POST', preview, credentials)).status, 403);
    assert.equal((await remote('/channels', preview)).status, 401);
    const previewPlay = await (await request(programme(first), 'POST', preview)).json();
    const keepalive = '/session/keepalive';
    assert.equal((await request(keepalive, 'POST', preview, { path: previewPlay.path })).status, 200);
    assert.equal((await request(keepalive, 'POST', preview, { path: '/stream/stale' })).status, 409);
    assert.equal(await (await request(previewPlay.path)).text(), 'fixture');
    assert.equal((await remote(previewPlay.path, preview)).status, 404);
    assert.equal((await request('/auth/session', 'DELETE', preview)).status, 200);
    assert.equal((await request(previewPlay.path)).status, 401);

    const deletion = '/accounts/' + credentials.name;
    const otherSession = await login();
    const firstStream = await (await request(programme(second), 'POST', a)).json();
    const otherStream = await (await request(programme(second), 'POST', otherSession)).json();
    assert.equal((await request(deletion, 'DELETE', a)).status, 403);
    assert.equal((await request(deletion, 'DELETE')).status, 401);
    assert.equal((await request(deletion, 'DELETE', owner)).status, 200);
    assert.deepEqual(await (await request('/accounts', 'GET', owner)).json(), []);
    assert.equal((await request(deletion, 'DELETE', owner)).status, 404);
    assert.equal((await request('/auth/login', 'POST', undefined, credentials)).status, 401);
    for (const key of [a, otherSession]) assert.equal((await request('/channels', 'GET', key)).status, 401);
    for (const stream of [firstStream, otherStream]) assert.equal((await request(stream.path)).status, 401);
    assert.equal((await request('/accounts', 'POST', owner, credentials)).status, 201);
    assert.deepEqual(await (await request('/accounts', 'GET', owner)).json(), [
        { name: credentials.name, removedChannels: [], watchedMs: 0, lastWatched: null, mostWatchedChannel: null },
    ]);
});

test('admin portal assets are available and browser handoff is one-time and same-origin', async t => {
    const { server } = gateway({ upstream: 'http://127.0.0.1:38478', token: 'fixture', key: 'local-key' });
    server.listen(0, '127.0.0.1');
    await once(server, 'listening');
    t.after(() => server.close());
    const base = 'http://127.0.0.1:' + server.address().port;
    const page = await fetch(base + '/admin/');
    assert.equal(page.status, 200);
    assert.match(page.headers.get('content-security-policy'), /frame-ancestors 'none'/);
    assert.match(await page.text(), /<title>ChannelCast Server App<\/title>/);
    for (const file of ['admin.css', 'admin.mjs']) {
        assert.equal((await fetch(base + '/admin/' + file)).status, 200);
    }
    const init = await fetch(base + '/lab/admin-ticket', {
        method: 'POST', headers: { Authorization: 'Bearer local-key' },
    });
    const ticket = (await init.json()).path.split('#')[1];
    const exchange = origin => fetch(base + '/lab/admin-exchange', {
        method: 'POST', headers: { Origin: origin, 'Content-Type': 'application/json' },
        body: JSON.stringify({ ticket }),
    });
    assert.equal((await exchange('http://example.invalid')).status, 401);
    const accepted = await exchange(base);
    assert.equal(accepted.status, 200);
    assert.match((await accepted.json()).token, /^[a-f0-9]{64}$/);
    assert.equal((await exchange(base)).status, 401);
});

