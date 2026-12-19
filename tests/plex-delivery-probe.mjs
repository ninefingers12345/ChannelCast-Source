import http from 'node:http';
import https from 'node:https';
import { createHash } from 'node:crypto';
import { setTimeout as wait } from 'node:timers/promises';

const [origin, part, mode = 'open', minutes = '30', mbps = '8', offset = '0'] = process.argv.slice(2);
const token = process.env.CHANNELCAST_PLEX_PROBE_TOKEN;
const address = new URL(origin);
const privateAddress = /^(?:127\.0\.0\.1|10\.|192\.168\.|172\.(?:1[6-9]|2\d|3[01])\.)/.test(address.hostname)
    && /^\d+(?:\.\d+){3}$/.test(address.hostname);
if (address.origin !== origin || (address.protocol !== 'https:' && !(address.protocol === 'http:' && privateAddress)) ||
    !/^\/library\/parts\/[0-9]+(?:\/[0-9]+)?\/[^?&#/\s]+$/.test(part ?? '') || !token ||
    !['open', 'bounded', 'persistent', 'fresh'].includes(mode)) {
    throw new Error('Supply a verified Plex origin, a file part path, and an authorised token via the local environment.');
}
const duration = Number(minutes) * 60000;
const bytesPerSecond = Number(mbps) * 125000;
let position = Number(offset);
if (!(duration > 0 && duration <= 86400000 && bytesPerSecond > 0 && bytesPerSecond <= 125000000) ||
    !Number.isSafeInteger(position) || position < 0) throw new Error('Invalid duration, bitrate or starting offset.');

const client = address.protocol === 'https:' ? https : http;
const reusable = mode !== 'fresh';
const agent = new client.Agent({ keepAlive: reusable, maxSockets: 1 });
const block = 4 * 1024 * 1024;
const endpoint = [...origin].reduce((hash, char) => (Math.imul(hash, 31) + char.charCodeAt(0)) | 0, 0) >>> 0;
const started = performance.now();
const deadline = started + duration;
const controller = new AbortController();
const timer = setTimeout(() => controller.abort(), duration);
let transferred = 0;
let requests = 0;
let reachedEof = false;
let nextPause = started + 60000;
const log = data => console.log(JSON.stringify({ elapsedMs: Math.round(performance.now() - started),
    endpoint: endpoint.toString(16), ...data }));
const numeric = value => /^\d{1,19}$/.test(value ?? '') ? value : undefined;
function serverSignature(value = '') {
    return ['plex relay', 'plex media server', 'cloudflare', 'nginx', 'envoy', 'haproxy', 'traefik']
        .find(name => value.toLowerCase().includes(name)) ?? 'unknown';
}
async function transfer() {
    const requested = position;
    const end = mode === 'open' ? '' : requested + block - 1;
    const range = 'bytes=' + requested + '-' + end;
    const began = performance.now();
    let reopened;
    const response = await new Promise((resolve, reject) => {
        const request = client.get(address.origin + part, { agent, signal: controller.signal,
            headers: { 'X-Plex-Token': token, Range: range }, timeout: 15000 }, reply => {
            reopened = request.reusedSocket;
            resolve(reply);
        });
        request.on('timeout', () => request.destroy(Object.assign(new Error('Request timed out'), { code: 'ETIMEDOUT' })));
        request.on('error', reject);
    });
    const status = response.statusCode;
    const raw = response.headers['content-range'];
    const contentRange = /^bytes (?:\d{1,19}-\d{1,19}|\*)\/(?:\d{1,19}|\*)$/.test(raw ?? '') ? raw : undefined;
    const meta = { request: ++requests, range, status, headerMs: Math.round(performance.now() - began),
        reusedSocket: reopened, contentRange, contentLength: numeric(response.headers['content-length']),
        server: serverSignature(response.headers.server), via: serverSignature(response.headers.via),
        retryAfterSeconds: numeric(response.headers['retry-after']) };
    log(meta);
    if (status !== 206 || !contentRange?.startsWith('bytes ' + requested + '-')) {
        const parts = [];
        let size = 0;
        for await (const chunk of response) {
            const sample = chunk.subarray(0, 512 - size);
            parts.push(sample);
            size += sample.length;
            if (size >= 512) break;
        }
        const sample = Buffer.concat(parts);
        const body = sample.toString('utf8').toLowerCase();
        log({ failure: 'Unexpected media response', status, sampleBytes: size,
            sampleSha256: createHash('sha256').update(sample).digest('hex'),
            recognizedText: ['service unavailable', 'upstream', 'bad gateway', 'gateway timeout'].filter(word => body.includes(word)) });
        throw Object.assign(new Error('Unexpected media response'), { code: 'MEDIA_STATUS' });
    }
    const wireRange = /^bytes \d+-(\d+)\/(\d+|\*)$/.exec(contentRange);
    const last = Number(wireRange[1]);
    if (!Number.isSafeInteger(last) || last < requested || (end !== '' && last > end)) {
        response.destroy();
        throw Object.assign(new Error('Wrong returned range'), { code: 'MEDIA_RANGE' });
    }
    for await (const chunk of response) {
        position += chunk.length;
        transferred += chunk.length;
        const now = performance.now();
        const pace = chunk.length * 1000 / bytesPerSecond;
        if (now >= nextPause) {
            log({ pauseMs: 3000, position, transferred });
            await wait(3000, undefined, { signal: controller.signal });
            nextPause = performance.now() + 60000;
        }
        await wait(Math.max(1, pace), undefined, { signal: controller.signal });
    }
    if (position !== last + 1) throw Object.assign(new Error('Incomplete range'), { code: 'MEDIA_TRUNCATED' });
    reachedEof = wireRange[2] !== '*' && position === Number(wireRange[2]);
    log({ request: requests, requestMs: Math.round(performance.now() - began), position, transferred, reachedEof });
}

try {
    do {
        await transfer();
    } while (performance.now() < deadline && !reachedEof && mode !== 'bounded');
} catch (error) {
    if (!controller.signal.aborted) {
        log({ failure: /^[A-Z_]+$/.test(error.code ?? '') ? error.code : 'IO_ERROR', position, transferred });
        process.exitCode = 1;
    }
} finally {
    clearTimeout(timer);
    agent.destroy();
    log({ mode, requestedMs: duration, requests, transferred, position, reachedEof, durationReached: controller.signal.aborted });
}
