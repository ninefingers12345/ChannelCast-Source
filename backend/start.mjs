import { createHash } from 'node:crypto';
import { mkdirSync, readFileSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { gateway } from './gateway.mjs';

const port = Number(process.env.JELLYCAST_API_PORT ?? 38471);
if (!Number.isInteger(port) || port < 38470 || port > 38479) {
    throw new Error('Set JELLYCAST_API_PORT to an available port in 38470–38479.');
}
const bind = process.env.JELLYCAST_BIND_ADDRESS ?? '127.0.0.1';
if (bind !== '127.0.0.1' && bind !== '0.0.0.0') throw new Error('Unsupported local or container bind address.');

function secret(fileVariable, localVariable) {
    const file = process.env[fileVariable];
    const value = file ? readFileSync(file, 'utf8').trim() : process.env[localVariable];
    delete process.env[localVariable];
    return value;
}

const directory = process.env.JELLYCAST_DATA_DIRECTORY;
const provider = process.env.JELLYCAST_PROVIDER ?? 'plex';
if (!['plex', 'jellyfin'].includes(provider)) throw new Error('Unsupported media provider.');
const origin = process.env.JELLYCAST_PROVIDER_ORIGIN ?? process.env.JELLYCAST_PLEX_ORIGIN;
const originKey = directory ? createHash('sha256').update(new URL(origin).origin).digest('hex').slice(0, 24) : '';
if (directory) mkdirSync(directory, { recursive: true });

const sourceFile = process.env.JELLYCAST_EXTRA_SOURCES_FILE;
let extraSources = [];
if (sourceFile) {
    const entries = JSON.parse(readFileSync(sourceFile, 'utf8'));
    if (!Array.isArray(entries)) throw new Error('The additional media server file must contain an array.');
    extraSources = entries.map(({ alias, provider, upstream, tokenFile }) => ({
        alias, provider, upstream, token: readFileSync(resolve(dirname(sourceFile), tokenFile), 'utf8').trim(),
    }));
}

const { server, closeAllPlayback } = gateway({
    version: JSON.parse(readFileSync(new URL('../release/version.json', import.meta.url), 'utf8')),
    scheduleFile: directory ? join(directory, provider + '-' + originKey + '-schedule.sqlite') : undefined,
    provider,
    extraSources,
    publicOrigin: process.env.JELLYCAST_PUBLIC_ORIGIN,
    lanViewer: process.env.JELLYCAST_LAN_VIEWER === '1',
    tvPreview: bind === '127.0.0.1' && process.env.JELLYCAST_TV_PREVIEW === '1',
    sessionIdleMs: Number(process.env.JELLYCAST_SESSION_IDLE_MS ?? 90000),
    maxStreams: Number(process.env.JELLYCAST_MAX_STREAMS ?? 16),
    bandwidthBps: Number(process.env.JELLYCAST_BANDWIDTH_BPS ?? 0),
    upstream: origin,
    token: secret('JELLYCAST_PROVIDER_TOKEN_FILE', 'JELLYCAST_PLEX_TOKEN'),
    key: secret('JELLYCAST_ADMIN_KEY_FILE', 'JELLYCAST_LAB_KEY'),
});
server.listen(port, bind);

let stopping = false;
async function shutdown() {
    if (stopping) return;
    stopping = true;
    server.close();
    const results = await closeAllPlayback();
    if (results.some(result => result.status === 'rejected')) {
        process.stderr.write('Could not confirm upstream playback cleanup.\n');
        process.exitCode = 1;
    }
}
process.once('SIGINT', shutdown);
process.once('SIGTERM', shutdown);

