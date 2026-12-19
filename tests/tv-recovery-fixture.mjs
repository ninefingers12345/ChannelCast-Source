import { createServer } from 'node:http';
import { once } from 'node:events';
import { readFileSync } from 'node:fs';
import { gateway } from '../backend/gateway.mjs';

const failing = process.env.JELLYCAST_FIXTURE_FAILURE || '';
const bytes = readFileSync(process.argv[2] || 'builds/epg-back-long.mp4');
const port = Number(process.env.JELLYCAST_RECOVERY_PORT || 38476);
const upstream = Number(process.env.JELLYCAST_RECOVERY_UPSTREAM || 38477);
let failureStarted;
const injectedStatus = Number(process.env.JELLYCAST_FIXTURE_HTTP_STATUS || 0);
let injected = false;
const plex = createServer((req, res) => {
    if (req.url.startsWith('/library/metadata/')) {
        if (failing === 'outage') return res.writeHead(503).end();
        return res.end(JSON.stringify({ MediaContainer: { Metadata: [{
            type: 'movie', title: 'Synthetic test film',
            Media: [{ Part: [{ key: '/library/parts/' + req.url.split('/').at(-1) + '/1/sample.mp4' }] }],
        }] } }));
    }
    if (!req.url.startsWith('/library/parts/')) return res.writeHead(404).end();
    if (injectedStatus >= 400 && injectedStatus <= 599 && !injected && req.url.includes('/parts/10/')) {
        injected = true;
        return res.writeHead(injectedStatus, injectedStatus === 429 ? {'Retry-After': '2'} : {}).end();
    }
    if (failing === 'temporary' && req.url.includes('/parts/10/')) {
        failureStarted ??= Date.now();
        if (Date.now() - failureStarted < 7000) return res.writeHead(503).end();
    }
    if (failing === 'missing' && req.url.includes('/parts/10/')) return res.writeHead(404).end();
    if (failing === 'connection' && req.url.includes('/parts/10/')) return res.writeHead(503).end();
    res.setHeader('Content-Type', 'video/mp4');
    res.setHeader('Accept-Ranges', 'bytes');
    const range = /^bytes=(\d+)-(\d*)$/.exec(req.headers.range ?? '');
    if (!range) {
        res.setHeader('Content-Length', bytes.length);
        return res.end(req.method === 'HEAD' ? undefined : bytes);
    }
    const start = Number(range[1]);
    const end = Math.min(range[2] ? Number(range[2]) : bytes.length - 1, bytes.length - 1);
    if (start > end) return res.writeHead(416, { 'Content-Range': 'bytes */' + bytes.length }).end();
    res.writeHead(206, { 'Content-Range': 'bytes ' + start + '-' + end + '/' + bytes.length,
        'Content-Length': end - start + 1 });
    res.end(req.method === 'HEAD' ? undefined : bytes.subarray(start, end + 1));
});
plex.listen(upstream, '127.0.0.1');
await once(plex, 'listening');
const { server } = gateway({ upstream: 'http://127.0.0.1:' + upstream, token: 'fixture', key: 'fixture',
    scheduleFile: ':memory:', tvPreview: true });
let guideFault = '';
const handleRequest = server.listeners('request')[0];
server.removeListener('request', handleRequest);
server.on('request', (req, res) => {
    const url = new URL(req.url, 'http://localhost');
    if (url.pathname === '/fixture-guide-fault' && req.method === 'POST') {
        guideFault = url.searchParams.get('mode');
        return res.writeHead(204).end();
    }
    if (url.pathname === '/channels/grid') {
        if (guideFault === 'disconnect') return req.socket.destroy();
        if (guideFault === 'empty') return res.writeHead(200, {'Content-Type':'application/json'}).end('[]');
        if (guideFault === 'unauthorised') return res.writeHead(401).end();
        if (guideFault === 'invalid') return res.writeHead(200, {'Content-Type':'application/json'}).end('[{}]');
    }
    return handleRequest(req,res);
});
server.listen(port, '127.0.0.1');
await once(server, 'listening');
for (const [name, title, next] of [
    ['Harbour Cinema', 'The Long Way Home', 'Out past the breakwater'],
    ['Field Notes', 'The Shape of Rain', 'River crossings'],
    ['After Hours', 'Night shift', 'The last train'],
]) {
    await fetch('http://127.0.0.1:' + port + '/channels', {
        method: 'POST', headers: { Authorization: 'Bearer fixture' },
        body: JSON.stringify({ name, anchor: Date.now() - 8000, rules: {preserveOrder: true, randomEpisodes: false, episodesPerRun: 1},
            lineup: [{ itemId: '10', title, showId: '100', seriesTitle: name + ' Stories', episodeTitle: title, durationMs: 600000, summary: title + ' follows a story that changes after dark.', resolution: '1080p' }, { itemId: '11', title: next, showId: '100', seriesTitle: name + ' Stories', episodeTitle: next, durationMs: 600000 }] }),
    });
}
console.log('Synthetic TV fixture is ready.');
setTimeout(() => { server.close(); plex.close(); }, 20 * 60000);
