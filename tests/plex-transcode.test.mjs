import assert from 'node:assert/strict';
import { once } from 'node:events';
import { createServer } from 'node:http';
import { test } from 'node:test';
import { setTimeout as wait } from 'node:timers/promises';
import { gateway } from '../backend/gateway.mjs';

test('Plex 720p starts only on first playlist request, proxies HLS, and explicitly stops', async t => {
    const calls = [];
    const secret = 'fixture-plex-token';
    let foreign = false;
    let adaptive = false;
    let rejectDecision = false;
    let delayStop;
    const fixture = createServer((req, res) => {
        const url = new URL(req.url, 'http://127.0.0.1');
        calls.push({ url, token: req.headers['x-plex-token'], range: req.headers.range });
        if (url.pathname === '/library/metadata/8') {
            res.setHeader('Content-Type', 'application/json');
            return res.end(JSON.stringify({ MediaContainer: { Metadata: [{ type: 'movie',
                Media: [{ Part: [{ key: '/library/parts/8/12/movie.mkv' }] }] }] } }));
        }
        if (url.pathname.endsWith('/decision')) {
            if (rejectDecision) return res.writeHead(503).end();
            res.setHeader('Content-Type', 'application/json');
            return res.end(JSON.stringify({ MediaContainer: { transcodeDecisionCode: 1001 } }));
        }
        if (url.pathname.endsWith('/start.m3u8')) {
            const target = 'session/' + url.searchParams.get('session') + '/base/index.m3u8';
            return res.end('#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=2000000,RESOLUTION=720x404\n' +
                (foreign ? 'http://example.invalid/track.m3u8' : target + '?X-Plex-Token=' + secret) + '\n' +
                (adaptive ? '#EXT-X-STREAM-INF:BANDWIDTH=600000,RESOLUTION=640x360\n' +
                    target.replace('/base/', '/low/') + '\n' : ''));
        }
        if (url.pathname.endsWith('/index.m3u8')) return res.end('#EXTM3U\n#EXTINF:3,\nsegment.ts\n#EXT-X-ENDLIST\n');
        if (url.pathname.endsWith('/segment.ts')) {
            res.setHeader('Content-Type', 'video/mp2t');
            if (req.headers.range === 'bytes=0-6') {
                return res.writeHead(206, { 'Content-Range': 'bytes 0-6/15' }).end('segment');
            }
            return res.end('segment-fixture');
        }
        if (url.pathname.endsWith('/stop')) {
            if (delayStop) return delayStop.then(() => res.end());
            return res.end();
        }
        res.writeHead(404).end();
    });
    fixture.listen(0, '127.0.0.1');
    await once(fixture, 'listening');
    t.after(() => fixture.close());

    const { server, revoke } = gateway({
        upstream: 'http://127.0.0.1:' + fixture.address().port,
        token: secret,
        key: 'control',
        sessionIdleMs: 600,
    });
    server.listen(0, '127.0.0.1');
    await once(server, 'listening');
    t.after(async () => { await revoke(); server.close(); });
    const local = 'http://127.0.0.1:' + server.address().port;
    const headers = { Authorization: 'Bearer control' };
    const create = async () => (await (await fetch(local + '/session/8/720p', { headers, method: 'POST' })).json()).path;
    const stop = () => fetch(local + '/session', { headers, method: 'DELETE' });

    const path = await create();
    assert.equal(calls.length, 1);
    rejectDecision = true;
    assert.equal((await fetch(local + path)).status, 502);
    rejectDecision = false;
    const manifest = await (await fetch(local + path)).text();
    assert.doesNotMatch(manifest, /fixture-plex-token|X-Plex-Token|\/video\//i);
    const childPath = manifest.split('\n').find(line => line.startsWith('/stream/'));
    const child = await (await fetch(local + childPath)).text();
    const segmentPath = child.split('\n').find(line => line.startsWith('/stream/'));
    assert.equal(await (await fetch(local + segmentPath)).text(), 'segment-fixture');
    const { negotiationMs, firstSegmentResponseMs, bytesDelivered, activeRequests, bitsPerSecond, sessionAgeSeconds,
        ...diagnostics } =
        await (await fetch(local + '/session/diagnostics', { headers })).json();
    assert.ok(Number.isInteger(negotiationMs) && negotiationMs >= 0);
    assert.ok(Number.isInteger(firstSegmentResponseMs) && firstSegmentResponseMs >= negotiationMs);
    assert.equal(bytesDelivered, Buffer.byteLength('segment-fixture'));
    assert.ok([activeRequests, bitsPerSecond, sessionAgeSeconds].every(value => Number.isInteger(value) && value >= 0));
    assert.deepEqual(diagnostics, {
        active: true, provider: 'plex', quality: '720p', resolution: '720x404', mediaServed: true,
    });
    const [activity] = await (await fetch(local + '/lab/playback', { headers })).json();
    assert.equal(activity.mode, 'Transcode');
    assert.equal(activity.delivering, true);
    const decision = calls.findLast(call => call.url.pathname.endsWith('/decision')).url;
    assert.equal(decision.searchParams.get('directPlay'), '0');
    assert.equal(decision.searchParams.get('videoResolution'), '1280x720');
    assert.equal(decision.searchParams.get('maxVideoBitrate'), '2000');
    assert.ok(calls.every(call => call.token === secret && !call.url.searchParams.has('X-Plex-Token')));
    assert.equal((await stop()).status, 200);
    assert.equal(calls.at(-1).url.searchParams.get('session'), decision.searchParams.get('session'));
    assert.match(calls.at(-1).url.pathname, /\/stop$/);
    assert.equal((await fetch(local + segmentPath)).status, 401);
    assert.deepEqual(await (await fetch(local + '/session/diagnostics', { headers })).json(), { active: false });

    adaptive = true;
    const adaptivePath = await create();
    const variants = (await (await fetch(local + adaptivePath)).text()).split('\n')
        .filter(line => line.startsWith('/stream/'));
    assert.equal(new Set(variants).size, 2);
    const low = (await (await fetch(local + variants[1])).text()).split('\n').find(line => line.startsWith('/stream/'));
    const range = await fetch(local + low, { headers: { Range: 'bytes=0-6' } });
    assert.equal(range.status, 206);
    assert.equal(range.headers.get('content-range'), 'bytes 0-6/15');
    assert.equal(await range.text(), 'segment');
    assert.match(calls.at(-1).url.pathname, /\/low\/segment\.ts$/);
    assert.equal(calls.at(-1).range, 'bytes=0-6');
    assert.equal((await stop()).status, 200);
    adaptive = false;

    foreign = true;
    const invalid = await create();
    assert.equal((await fetch(local + invalid)).status, 502);
    assert.equal((await stop()).status, 200);

    foreign = false;
    const disconnected = await create();
    assert.equal((await fetch(local + disconnected)).status, 200);
    const idleSession = calls.at(-1).url.searchParams.get('session');
    for (let attempt = 0; attempt < 40 && calls.at(-1).url.pathname.split('/').at(-1) !== 'stop'; attempt++) {
        await wait(50);
    }
    assert.match(calls.at(-1).url.pathname, /\/stop$/);
    assert.equal(calls.at(-1).url.searchParams.get('session'), idleSession);
    assert.equal((await fetch(local + disconnected)).status, 401);

    const replacing = await create();
    assert.equal((await fetch(local + replacing)).status, 200);
    let releaseStop;
    delayStop = new Promise(resolve => { releaseStop = resolve; });
    const tune = () => fetch(local + '/session/8', { headers, method: 'POST' });
    const earlier = tune();
    try {
        for (let attempt = 0; attempt < 30 && !calls.at(-1).url.pathname.endsWith('/stop'); attempt++) await wait(5);
        // Original file lookup can finish while the provider still holds the old transcode.
        for (let attempt = 0; attempt < 30 && !calls.at(-1).url.pathname.includes('/metadata/'); attempt++) await wait(5);
        const latest = tune();
        const premature = await Promise.race([latest.then(() => true), wait(50, false)]);
        assert.equal(premature, false);
        releaseStop();
        assert.equal((await earlier).status, 409);
        assert.equal((await latest).status, 200);
        assert.equal((await fetch(local + replacing)).status, 401);
    } finally {
        releaseStop();
    }
});

