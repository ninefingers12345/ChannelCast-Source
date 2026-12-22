import { randomBytes } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import { createServer } from 'node:http';
import { isIPv4 } from 'node:net';
import { mediaDelivery, mediaResponse, mediaType, singleRange } from './media-transfer.mjs';
import { transcodeSession } from './plex-transcode.mjs';
import { jellyfinProvider, jellyfinResolution } from './jellyfin.mjs';
import { scheduleStore, ChannelThumbnailError, minimumNetworkShows } from './schedule.mjs';
import { accountStore } from './accounts.mjs';

const idPattern = /^[0-9]+$/;
const partPattern = /^\/library\/parts\/[0-9]+\/[0-9]+\/[^/?#\\]+$/;
function privateIPv4(address) {
    if (!isIPv4(address)) return false;
    const [first, second] = address.split('.').map(Number);
    return first === 10 || (first === 172 && second >= 16 && second <= 31)
        || (first === 192 && second === 168);
}
function plexResolution(media = [], preferredOnly = false) {
    const is4K = item => item?.width >= 3800 || /^(?:4k|2160p?)$/i.test(item?.videoResolution ?? '');
    if (is4K(media[0])) return '4K';
    if (!preferredOnly && media.some(is4K)) return '4K available in another version';
    const resolution = media[0]?.videoResolution;
    return resolution && /^\d{3,4}p?$/.test(resolution) ? resolution.replace(/p?$/, 'p') : undefined;
}
const adminFiles = new Map([
    ['/admin/', ['index.html', 'text/html']],
    ['/admin/admin.css', ['admin.css', 'text/css']],
    ['/admin/channelcast-mark.png', ['channelcast-mark.png', 'image/png']],
    ['/admin/admin.mjs', ['admin.mjs', 'text/javascript']],
]);

function mediaSource({ upstream, token, provider }) {
    const base = new URL(upstream);
    if (!['http:', 'https:'].includes(base.protocol) || base.username || base.password ||
        base.pathname !== '/' || base.search || base.hash) {
        throw new Error('Enter a media server origin with no path or credentials.');
    }
    if (!token) throw new Error('Missing media server token.');
    if (!['plex', 'jellyfin'].includes(provider)) throw new Error('Unsupported media provider.');
    const client = randomBytes(16).toString('hex');
    const jellyfin = provider === 'jellyfin' ? jellyfinProvider({ request: upstreamRequest, base, token, deviceId: client }) : undefined;

    async function upstreamRequest(path, options = {}) {
        const target = new URL(path, base);
        if (target.origin !== base.origin || target.username || target.password || target.hash) {
            throw new Error('Invalid media server target.');
        }
        const upstreamResponse = await fetch(target, {
            redirect: 'error',
            method: options.method ?? 'GET',
            body: options.body,
            signal: options.signal ?? AbortSignal.timeout(10000),
            headers: {
                Accept: options.accept ?? 'application/json',
                'Accept-Encoding': 'identity',
                ...(jellyfin ? {
                    Authorization: 'MediaBrowser Client="ChannelCast Windows Lab", Device="Windows", DeviceId="' +
                        client + '", Version="0.1.0", Token="' + token + '"',
                } : {
                    'X-Plex-Token': token,
                    'X-Plex-Product': 'ChannelCast Windows Lab',
                    'X-Plex-Client-Identifier': client,
                }),
                ...options.headers,
            },
        });
        return upstreamResponse;
    }

    async function metadata(path) {
        const result = await upstreamRequest(path);
        if (!result.ok) {
            await result.body?.cancel();
            throw Object.assign(new Error('Plex rejected the metadata request.'), { upstreamStatus: result.status });
        }
        return (await result.json()).MediaContainer;
    }

    return { base, token, provider, jellyfin, id: jellyfin?.id ?? idPattern, upstreamRequest, metadata };
}

async function programmeArtwork(source, id, item) {
    let path;
    if (source.jellyfin) {
        const type = item.BackdropImageTags?.length ? 'Backdrop' : item.ImageTags?.Thumb ? 'Thumb' :
            item.ImageTags?.Primary ? 'Primary' : undefined;
        if (type) path = '/Items/' + id + '/Images/' + type + '?maxWidth=900&maxHeight=600';
    } else {
        path = [item.art, item.thumb].find(value =>
            typeof value === 'string' && /^\/library\/metadata\/\d+\/(?:art|thumb)(?:\/\d+)?$/.test(value));
    }
    return imageData(source, path, 1024 * 1024);
}

async function imageData(source, path, limit) {
    if (!path) return undefined;
    try {
        const response = await source.upstreamRequest(path, { accept: 'image/*', signal: AbortSignal.timeout(2000) });
        const mime = response.headers.get('content-type')?.split(';')[0];
        if (!response.ok || !response.body || !/^image\/(jpeg|png|webp)$/.test(mime) ||
            Number(response.headers.get('content-length')) > limit) {
            await response.body?.cancel();
            return undefined;
        }
        const chunks = [];
        let size = 0;
        for await (const chunk of response.body) {
            size += chunk.length;
            if (size > limit) return undefined;
            chunks.push(chunk);
        }
        return size ? 'data:' + mime + ';base64,' + Buffer.concat(chunks).toString('base64') : undefined;
    } catch {
        return undefined;
    }
}

function plexReviewScores(item) {
    const imdb = 'imdb://image.rating';
    const tomato = image => /^rottentomatoes:\/\/image\.rating\.(ripe|rotten)$/.test(image ?? '');
    const valid = value => value != null && value !== '' && Number.isFinite(Number(value)) && Number(value) >= 0 && Number(value) <= 10;
    const ratings = Array.isArray(item?.Rating) ? item.Rating : [];
    const audience = ratings.find(row => row?.image === imdb && valid(row.value))?.value ??
        (item?.audienceRatingImage === imdb ? item.audienceRating : item?.ratingImage === imdb ? item.rating : undefined);
    const critics = ratings.find(row => row?.type === 'critic' && tomato(row.image) && valid(row.value))?.value ??
        (tomato(item?.ratingImage) ? item.rating : undefined);
    return [valid(audience) ? 'IMDb ' + Number(audience).toFixed(1) + '/10' : '',
        valid(critics) ? 'Rotten Tomatoes ' + Math.round(Number(critics) * 10) + '%' : ''].filter(Boolean).join(' | ');
}

function principalCast(item) {
    return (item?.People ?? item?.Role ?? []).filter(person => (!person.Type || person.Type === 'Actor') &&
        typeof (person.Name ?? person.tag) === 'string').slice(0, 5);
}

function castDetails(source, cast) {
    return Promise.all(cast.map(async person => {
        const thumb = person.thumb;
        const path = source.jellyfin ? typeof person.Id === 'string' && source.id.test(person.Id) && person.PrimaryImageTag
            ? '/Items/' + person.Id + '/Images/Primary?maxWidth=96&maxHeight=96' : '' :
            typeof thumb === 'string' && /^\/library\/metadata\/\d+\/thumb(?:\/\d+)?$/.test(thumb)
                ? '/photo/:/transcode?' + new URLSearchParams({ width: 96, height: 96, minSize: 0, url: thumb }) : '';
        return { name: person.Name ?? person.tag, role: person.Role ?? person.role ?? '',
            image: await imageData(source, path, 48 * 1024) };
    }));
}

function mediaTrackOptions(item) {
    return (item.MediaStreams ?? item.Media?.[0]?.Part?.[0]?.Stream ?? []).flatMap(track => {
        const type = track.Type === 'Audio' || track.streamType === 2 ? 'audio' :
            track.Type === 'Subtitle' || track.streamType === 3 ? 'subtitle' : '';
        const id = track.Index ?? track.index ?? track.id;
        if (!type || !Number.isSafeInteger(Number(id))) return [];
        const language = track.Language ?? track.languageCode ?? track.languageTag ?? '';
        const label = track.Title ?? track.title ?? '';
        const codec = track.Codec ?? track.codec ?? '';
        return [{ id: String(id), type, language, label, codec,
            display: track.DisplayTitle ?? track.displayTitle ?? [language, label, codec].filter(Boolean).join(' � ') }];
    });
}

export function gateway({ upstream, token, key, provider = 'plex', extraSources = [], scheduleFile,
    sessionIdleMs = 90000, publicOrigin, tvPreview = false, lanViewer = false, version,
    maxStreams = 16, bandwidthBps = 0 }) {
    if (!key) throw new Error('Missing local gateway configuration.');
    if (!Number.isInteger(sessionIdleMs) || sessionIdleMs < 50 || sessionIdleMs > 3600000) {
        throw new Error('Set session idle timeout between 50 and 3600000 milliseconds.');
    }
    if (!Number.isInteger(maxStreams) || maxStreams < 1 || maxStreams > 256 ||
        !Number.isSafeInteger(bandwidthBps) || bandwidthBps < 0 || (bandwidthBps > 0 && bandwidthBps < 64000)) {
        throw new Error('Set max streams to 1–256 and bandwidth to 0 or at least 64000 bits per second.');
    }
    const deliver = mediaDelivery(bandwidthBps);
    const publicUrl = publicOrigin ? new URL(publicOrigin) : undefined;
    if (publicUrl && (publicUrl.protocol !== 'https:' || publicUrl.origin !== publicOrigin.replace(/\/$/, ''))) {
        throw new Error('Set the public viewer origin to an HTTPS origin without a path or credentials.');
    }
    const sources = new Map([['', mediaSource({ upstream, token, provider })]]);
    const startedAt = Date.now();
    const upstreamErrors = [];
    let serverChecks;
    let checkAgain = 0;
    function mediaServerStatus() {
        if (!serverChecks || Date.now() >= checkAgain) {
            checkAgain = Date.now() + 30000;
            serverChecks = Promise.all(Array.from(sources, async ([alias, source]) => {
                const row = { name: alias || 'Primary', provider: source.provider, origin: source.base.origin };
                try {
                    const response = await source.upstreamRequest(source.jellyfin ? '/UserViews' : '/library/sections',
                        { signal: AbortSignal.timeout(2500) });
                    await response.body?.cancel();
                    return { ...row, connected: response.ok };
                } catch {
                    return { ...row, connected: false };
                }
            }));
        }
        return serverChecks;
    }
    for (const source of extraSources) {
        if (!/^[a-z][a-z0-9-]{0,31}$/.test(source.alias ?? '') || sources.has(source.alias)) {
            throw new Error('Choose a unique media server alias.');
        }
        sources.set(source.alias, mediaSource(source));
    }
    function resolve(reference) {
        const [left, right, extra] = reference.split(':');
        if (extra !== undefined) return undefined;
        const alias = right === undefined ? '' : left;
        const id = right ?? left;
        const source = sources.get(alias);
        return source?.id.test(id) ? { source, alias, id } : undefined;
    }
    const reference = (alias, id) => alias ? alias + ':' + id : id;
    async function catalogueRows(resolved, kind, res, singleShow = false, report) {
        const { source, alias, id } = resolved;
        const rows = new Map();
        for (let offset = 0; !res.destroyed && offset <= 100000; offset += 50) {
            const limit = '50';
            const page = source.jellyfin ? await source.jellyfin.items(id, kind, String(offset), '', '', true) :
                ((await source.metadata((singleShow ? '/library/metadata/' + id + '/allLeaves?' : '/library/sections/' + id + '/all?') + new URLSearchParams({
                    type: kind === 'show' ? '4' : kind === 'series' ? '2' : '1',
                    'X-Plex-Container-Start': String(offset), 'X-Plex-Container-Size': limit,
                }))).Metadata ?? []).map(row => ({
                    id: String(row.ratingKey), title: row.title, durationMs: row.duration,
                    showId: row.grandparentRatingKey, show: row.grandparentTitle,
                    season: row.parentIndex, episode: row.index, genres: (row.Genre ?? []).map(genre => genre.tag),
                    summary: row.summary, addedAt: Number(row.addedAt) * 1000,
                    resolution: kind === 'movie' ? plexResolution(row.Media, true) : undefined,
                    stations: Array.isArray(row.Network) && row.Network.length
                        ? row.Network.map(network => typeof network === 'string' ? network : network?.tag ?? network?.title)
                        : [row.network ?? row.Network ?? row.studio],
                }));
            const before = rows.size;
            for (const row of page) {
                if (source.id.test(row.id)) rows.set(row.id, { ...row, id: reference(alias, row.id),
                    showId: source.id.test(row.showId ?? '') ? reference(alias, row.showId) : undefined });
            }
            report?.(rows.size);
            if (page.length < Number(limit)) return [...rows.values()];
            if (before === rows.size) throw new Error('Provider did not advance the catalogue page.');
        }
        if (res.destroyed) return [];
        throw new Error('Catalogue scan limit reached.');
    }

    function playable(row) {
        return typeof row.title === 'string' && row.title.trim() && Number.isSafeInteger(row.durationMs) &&
            row.durationMs >= 10000 && row.durationMs <= 86400000;
    }

    function lineupItem(row) {
        return { itemId: row.id, title: [row.show, row.title].filter(Boolean).join(' - ').slice(0, 300),
            durationMs: row.durationMs, showId: row.showId, season: row.season, episode: row.episode,
            seriesTitle: row.show, episodeTitle: row.show ? row.title : undefined,
            summary: row.summary, resolution: row.resolution };
    }

    async function playlistLineup(resolved, res) {
        const { source, alias, id } = resolved;
        const lineup = [];
        for (let offset = 0; !res.destroyed && lineup.length < 1000 && offset < 10000; offset += 50) {
            const page = await source.metadata('/playlists/' + id + '/items?X-Plex-Container-Start=' +
                offset + '&X-Plex-Container-Size=50');
            const entries = page.Metadata ?? [];
            for (const row of entries) {
                if (!['movie', 'episode'].includes(row.type) || !idPattern.test(row.ratingKey) ||
                    !playable({ title: row.title, durationMs: row.duration })) continue;
                lineup.push(lineupItem({ id: reference(alias, String(row.ratingKey)), title: row.title,
                    durationMs: row.duration, show: row.grandparentTitle,
                    showId: idPattern.test(row.grandparentRatingKey) ? reference(alias, row.grandparentRatingKey) : undefined,
                    season: row.parentIndex, episode: row.index, summary: row.summary,
                    resolution: row.type === 'movie' ? plexResolution(row.Media, true) : undefined }));
                if (lineup.length === 1000) break;
            }
            if (entries.length < 50) break;
        }
        return lineup;
    }

    async function libraryGroups(library, kind, res, includeStations = false, includeRecent = false, report) {
        const resolved = resolve(library);
        const shows = new Map();
        if (kind === 'show') {
            for (const series of await catalogueRows(resolved, 'series', res, false, count => report?.('TV series', count))) shows.set(series.id, series);
        }
        const groups = new Map();
        const recent = [];
        const recentCutoff = Date.now() - 45 * 86400000;
        for (const row of await catalogueRows(resolved, kind, res, false, count => report?.(kind === 'show' ? 'episodes' : 'films', count))) {
            if (!playable(row)) continue;
            if (includeRecent && row.addedAt >= recentCutoff) recent.push(row);
            const show = shows.get(row.showId);
            const categories = [['genre', [...(row.genres ?? []), ...(show?.genres ?? [])]]];
            if (includeStations && kind === 'show') {
                const episodeStations = (row.stations ?? []).filter(Boolean);
                categories.push(['station', episodeStations.length ? episodeStations : (show?.stations ?? [])]);
            }
            for (const [type, tags] of categories) {
                for (const label of tags) {
                    if (typeof label !== 'string') continue;
                    const name = label.trim();
                    if (!name || name.length > 100) continue;
                    const key = name.toLowerCase();
                    const genreKey = JSON.stringify(type === 'genre' ? [library, kind, key] : [library, kind, key, type]);
                    if (!groups.has(genreKey)) groups.set(genreKey, {
                        name, genreKey, items: new Map(), samples: type === 'station' ? new Map() : null,
                    });
                    const group = groups.get(genreKey);
                    const item = lineupItem(row);
                    if (group.samples && row.showId && group.samples.size < minimumNetworkShows && !group.samples.has(row.showId)) {
                        group.samples.set(row.showId, item);
                    }
                    if (group.items.size < 1000) group.items.set(row.id, item);
                }
            }
        }
        const result = [...groups.values()].filter(group => !group.samples || group.samples.size >= minimumNetworkShows)
            .map(({ name, genreKey, items, samples }) => {
                const lineup = samples ? new Map([...Array.from(samples.values(), item => [item.itemId, item]), ...items]) : items;
                return { name, genreKey, lineup: [...lineup.values()].slice(0, 1000) };
            });
        if (recent.length) {
            recent.sort((a, b) => b.addedAt - a.addedAt);
            result.push({ name: kind === 'movie' ? 'Recently Added Films' : 'Recently Added TV',
                genreKey: JSON.stringify([library, kind, 'recently-added', 'recent']),
                lineup: recent.slice(0, 1000).map(lineupItem) });
        }
        return result;
    }

    async function collectionGroups(library, kind, res, only) {
        const resolved = resolve(library);
        const { source, id, alias } = resolved;
        const available = (await catalogueRows(resolved, kind, res)).filter(playable);
        const collections = source.jellyfin ? await source.jellyfin.collections() :
            ((await source.metadata('/library/sections/' + id + '/collections')).Metadata ?? [])
                .map(row => ({ id: String(row.ratingKey), name: row.title }));
        const groups = [];
        for (const collection of collections.slice(0, only ? undefined : 50)) {
            if (res.destroyed) break;
            if (!source.id.test(collection.id) || (only && collection.id !== only) ||
                    typeof collection.name !== 'string' || !collection.name.trim()) continue;
            const members = new Set();
            for (let offset = 0; offset < 10000 && !res.destroyed; offset += 50) {
                const page = source.jellyfin ? await source.jellyfin.collectionMembers(collection.id, offset) :
                    ((await source.metadata('/library/metadata/' + collection.id + '/children?X-Plex-Container-Start=' +
                        offset + '&X-Plex-Container-Size=50')).Metadata ?? []).map(row => String(row.ratingKey));
                const previousCount = members.size;
                for (const member of page) if (source.id.test(member)) members.add(reference(alias, member));
                if (page.length < 50 || members.size === previousCount) break;
            }
            const matching = available.filter(item => members.has(item.id) || members.has(item.showId));
            if (!matching.length) continue;
            groups.push({ name: collection.name.trim().slice(0, 100),
                genreKey: JSON.stringify([library, kind, collection.id, 'collection']),
                lineup: matching.slice(0, 1000).map(lineupItem) });
        }
        return groups;
    }

    async function discoverLibraries() {
        const results = await Promise.allSettled(Array.from(sources, async ([alias, source]) => {
            const rows = source.jellyfin ? await source.jellyfin.libraries()
                : ((await source.metadata('/library/sections')).Directory ?? [])
                    .filter(row => idPattern.test(row.key) && ['movie', 'show'].includes(row.type))
                    .map(row => ({ id: String(row.key), label: row.title, kind: row.type }));
            return rows.map(row => ({ ...row, id: reference(alias, row.id),
                label: alias ? alias + ' · ' + row.label : row.label }));
        }));
        if (results.every(result => result.status === 'rejected')) throw new Error('No media server replied.');
        return results.flatMap(result => result.status === 'fulfilled' ? result.value : []);
    }

    const bindings = Array.from(sources, ([alias, source]) => [alias, source.provider + ' ' + source.base.origin]);
    const schedule = scheduleFile ? scheduleStore(scheduleFile, { test: id => Boolean(resolve(id)) }, bindings) : undefined;
    const accounts = scheduleFile ? accountStore(scheduleFile) : undefined;
    const active = new Map();
    const streams = new Map();
    const stopping = new Map();
    let previewSession;
    let adminTicket;
    let browserAdmin;
    let setupPlan;
    let setupProgress;
    let loginWindow = Date.now();
    let loginAttempts = 0;
    let buildingSetup = false;

    function revoke(control = 'admin', saveStats = true) {
        const previous = active.get(control);
        active.delete(control);
        if (!previous?.id) return stopping.get(control);
        if (saveStats) recordWatch(previous, true);
        streams.delete(previous.id);
        previous.controller.abort();
        if (!previous.transcode) return stopping.get(control);
        const cleanup = previous.transcode.stop().finally(() => {
            if (stopping.get(control) === cleanup) stopping.delete(control);
        });
        stopping.set(control, cleanup);
        return cleanup;
    }

    function closeAllPlayback() {
        return Promise.allSettled(Array.from(new Set([...active.keys(), ...stopping.keys()]), owner => revoke(owner)));
    }

    function grantValid(current) {
        return (!current.channel || schedule.exists(current.channel) && schedule.enabled(current.channel)) &&
            (!current.viewer || (current.viewer.expires > Date.now() &&
            (current.viewer.preview ? previewSession?.id === current.viewer.id :
                accounts.permitted(current.viewer.name, current.viewer.channel))));
    }

    const canView = (viewer, channel) => viewer.preview || accounts.permitted(viewer.name, channel);

    function trackActivity(current, res) {
        current.lastUse = Date.now();
        current.active++;
        res.once('close', () => {
            current.active--;
            current.lastUse = Date.now();
            if (!current.watchSample && streams.has(current.id)) recordWatch(current);
        });
    }

    function recordWatch(current, heartbeat = false) {
        if (!current.viewer || current.viewer.preview || !current.channel || !current.bytes) return;
        const previous = current.watchSample;
        if (previous && !heartbeat) return;
        const now = Date.now();
        if (!previous || current.bytes > previous.bytes) {
            const milliseconds = previous ? Math.min(25000, Math.max(0, now - previous.at)) : 0;
            try {
                accounts.recordWatch(current.viewer.name, current.channel, milliseconds, now, current.title ?? current.itemId);
            } catch {
                process.stderr.write('Could not save user watch statistics.\n');
            }
        }
        current.watchSample = { at: now, bytes: current.bytes };
    }

    function mediaStats(current) {
        const now = performance.now();
        const elapsed = now - current.sample.at;
        if (elapsed >= 1000) {
            current.sample.bps = Math.round((current.bytes - current.sample.bytes) * 8000 / elapsed);
            current.sample.bytes = current.bytes;
            current.sample.at = now;
        }
        return { bytesDelivered: current.bytes, bitsPerSecond: current.sample.bps,
            activeRequests: current.active, sessionAgeSeconds: Math.floor((now - current.started) / 1000) };
    }

    async function readLineup(req) {
        const payload = [];
        let length = 0;
        for await (const chunk of req.iterator({ destroyOnReturn: false })) {
            length += chunk.length;
            if (length > 512 * 1024) {
                req.resume();
                throw new TypeError('Channel payload is too large.');
            }
            payload.push(chunk);
        }
        const value = JSON.parse(Buffer.concat(payload));
        if (!value || typeof value !== 'object' || Array.isArray(value)) throw new TypeError('Expected a channel object.');
        return value;
    }

    const server = createServer(async (req, res) => {
        const json = (status, data) => {
            if (status === 502) {
                upstreamErrors.push({ at: Date.now() });
                if (upstreamErrors.length > 10) upstreamErrors.shift();
            }
            res.writeHead(status, { 'Content-Type': 'application/json', 'Cache-Control': 'no-store' });
            res.end(JSON.stringify(data));
        };
        try {
            const path = req.url;
            const loopback = req.socket.remoteAddress === '127.0.0.1';
            const host = req.headers.host;
            const port = server.address().port;
            const lan = lanViewer && privateIPv4(req.socket.localAddress)
                && privateIPv4(req.socket.remoteAddress)
                && host === req.socket.localAddress + ':' + port;
            const remote = lan || Boolean(publicUrl && host === publicUrl.host &&
                req.headers['x-forwarded-proto'] === 'https' && (!lanViewer || loopback));
            const previewLoopback = tvPreview && req.socket.remoteAddress === '127.0.0.1' &&
                req.headers.host === '127.0.0.1:38471';
            if (!remote && !previewLoopback && (host !== '127.0.0.1:' + port || (lanViewer && !loopback))) {
                return json(403, { error: 'Invalid host.' });
            }
            if (remote && !/^\/(?:auth\/(?:login|session)$|session(?:\/(?:diagnostics|progress|keepalive))?$|channels(?:$|\/grid\?|\/[a-f0-9-]{36}\/(?:art$|guide\?|programmes\/))|stream\/[a-f0-9]{48}(?:\/|$))/.test(path)) {
                return json(404, { error: 'Route unavailable.' });
            }
            if (path === '/health' && req.method === 'GET') return json(200, { status: 'ok' });
            if (path === '/lab/tv-preview' && req.method === 'POST') {
                if (!tvPreview || !accounts || remote || req.socket.remoteAddress !== '127.0.0.1' ||
                    req.headers['x-jellycast-preview'] !== 'local-tv') {
                    return json(404, { error: 'TV preview is disabled.' });
                }
                if (previewSession) await revoke(previewSession.id);
                const id = randomBytes(32).toString('hex');
                previewSession = { id, name: 'TV preview', preview: true, expires: Date.now() + 4 * 3600000 };
                return json(200, { token: id });
            }
            if (req.method === 'GET' && adminFiles.has(path)) {
                const [file, type] = adminFiles.get(path);
                const bytes = await readFile(new URL('../admin-web/' + file, import.meta.url));
                res.writeHead(200, {
                    'Content-Type': type.startsWith('image/') ? type : type + '; charset=utf-8',
                    'Cache-Control': 'no-store',
                    'X-Content-Type-Options': 'nosniff',
                    'Referrer-Policy': 'no-referrer',
                    'Content-Security-Policy': "default-src 'self'; img-src 'self' data:; object-src 'none'; base-uri 'none'; frame-ancestors 'none'",
                }).end(bytes);
                return;
            }

            const streamRoute = /^\/stream\/([a-f0-9]{48})(?:\/(.*))?$/.exec(path);
            const current = streamRoute ? streams.get(streamRoute[1]) : undefined;
            if (remote && current && (!current.viewer || current.viewer.preview)) return json(404, { error: 'Stream unavailable.' });
            if (current && !grantValid(current)) {
                await revoke(current.control);
                return json(401, { error: 'Playback access expired.' });
            }
            if (current?.bound && accounts.identity(req.headers.authorization?.startsWith('Bearer ')
                ? req.headers.authorization.slice(7) : '')?.id !== current.viewer.id) {
                return json(401, { error: 'Playback authentication required.' });
            }
            if (current?.active >= 8) return json(429, { error: 'Too many requests for this playback session.' });
            if (current?.transcode && streamRoute[2]) {
                trackActivity(current, res);
                const client = new AbortController();
                res.once('close', () => { if (!res.writableFinished) client.abort(); });
                const signal = AbortSignal.any([client.signal, current.controller.signal]);
                await current.transcode.serve(path.slice(('/stream/' + current.id + '/').length), req, res, signal,
                    current.controller.signal, (body, output) => deliver(body, output, signal, current));
                return;
            }

            if (current && !current.transcode && streamRoute[2] === undefined && ['GET', 'HEAD'].includes(req.method)) {
                trackActivity(current, res);
                const client = new AbortController();
                res.once('close', () => { if (!res.writableFinished) client.abort(); });
                const signal = AbortSignal.any([client.signal, current.controller.signal]);
                const range = req.headers.range;
                if (range && !singleRange.test(range)) {
                    return json(400, { error: 'Only one byte range is supported.' });
                }
                const file = await mediaResponse(current.source.upstreamRequest, current.part, {
                    method: req.method,
                    accept: '*/*',
                    signal,
                    headers: range ? { Range: range } : {},
                });
                if (file.status === 416) {
                    await file.body?.cancel();
                    const contentRange = file.headers.get('content-range');
                    if (contentRange) res.setHeader('Content-Range', contentRange);
                    return json(416, { error: 'Requested range is unavailable.' });
                }
                if (file.status === 404 || file.status === 410) {
                    await file.body?.cancel();
                    return json(404, { error: 'The scheduled media file is unavailable.' });
                }
                if (![200, 206].includes(file.status) || file.headers.has('content-encoding') ||
                    !mediaType.test(file.headers.get('content-type') ?? '')) {
                    await file.body?.cancel();
                    return json(502, { error: 'The media server did not provide an original file stream.' });
                }
                for (const name of ['content-type', 'content-length', 'content-range', 'accept-ranges']) {
                    if (file.headers.has(name)) res.setHeader(name, file.headers.get(name));
                }
                res.setHeader('Cache-Control', 'no-store');
                res.writeHead(file.status);
                if (file.body) {
                    current.mediaServed = true;
                    await deliver(file.body, res, signal, current);
                }
                else res.end();
                return;
            }

            if (accounts && path === '/auth/login' && req.method === 'POST') {
                if (Date.now() - loginWindow >= 60000) {
                    loginWindow = Date.now();
                    loginAttempts = 0;
                }
                if (++loginAttempts > 15) return json(429, { error: 'Try signing in again in a minute.' });
                const { name, password, remember } = await readLineup(req);
                const login = await accounts.login(name, password, remember === true);
                return login ? json(200, login) : json(401, { error: 'Invalid credentials.' });
            }
            const authorization = req.headers.authorization ?? '';
            const localAdmin = !remote && authorization === 'Bearer ' + key;
            if (localAdmin && path === '/lab/admin-ticket' && req.method === 'POST') {
                adminTicket = { ticket: randomBytes(32).toString('hex'), expires: Date.now() + 30000 };
                return json(200, { path: '/admin/#' + adminTicket.ticket });
            }
            if (path === '/lab/admin-exchange' && req.method === 'POST') {
                const { ticket } = await readLineup(req);
                if (!adminTicket || ticket !== adminTicket.ticket || adminTicket.expires <= Date.now() ||
                    req.headers.origin !== 'http://' + req.headers.host) {
                    return json(401, { error: 'Portal link expired. Open the portal from ChannelCast again.' });
                }
                adminTicket = undefined;
                browserAdmin = { token: randomBytes(32).toString('hex'), expires: Date.now() + 3600000 };
                return json(200, { token: browserAdmin.token });
            }
            const admin = localAdmin || (!remote && browserAdmin && browserAdmin.expires > Date.now() &&
                authorization === 'Bearer ' + browserAdmin.token);
            const supplied = authorization.startsWith('Bearer ') ? authorization.slice(7) : '';
            const viewer = !admin && supplied ? (!remote && previewSession?.id === supplied &&
                previewSession.expires > Date.now() ? previewSession : accounts?.identity(supplied)) : undefined;
            if (!admin && !viewer) return json(401, { error: 'Unauthorised.' });
            const control = admin ? 'admin' : viewer.id;
            if (path === '/session/diagnostics' && req.method === 'GET') {
                const playback = active.get(control);
                if (!playback?.id || !grantValid(playback)) return json(200, { active: false });
                return json(200, { active: true, provider: playback.source.provider, quality: playback.transcode ? '720p' : 'original',
                    ...mediaStats(playback),
                    ...(playback.transcode?.diagnostics() ?? { mediaServed: Boolean(playback.mediaServed) }) });
            }
            if (path === '/session/keepalive' && req.method === 'POST') {
                const { path: streamPath } = await readLineup(req);
                const playback = active.get(control);
                if (!playback?.id || !grantValid(playback) ||
                    streamPath !== (playback.transcode?.path ?? '/stream/' + playback.id)) {
                    return json(409, { error: 'Playback session changed.' });
                }
                playback.lastUse = Date.now();
                recordWatch(playback, true);
                return json(200, {});
            }
            if (viewer && path === '/session/progress' && req.method === 'POST') {
                if (viewer.preview) return json(403, { error: 'Preview does not save viewing progress.' });
                const { playbackId, positionMs } = await readLineup(req);
                const playback = active.get(control);
                if (!playback?.id || playback.id !== playbackId || !grantValid(playback)) {
                    return json(409, { error: 'Playback session changed.' });
                }
                if (!Number.isSafeInteger(positionMs) || positionMs < 0 || positionMs > playback.viewer.durationMs) {
                    return json(400, { error: 'Invalid playback position.' });
                }
                accounts.savePosition(viewer.name, playback.itemId,
                    positionMs >= playback.viewer.durationMs - 3000 ? 0 : positionMs);
                return json(200, {});
            }
            if (viewer && path === '/auth/session' && req.method === 'DELETE') {
                if (viewer.preview) previewSession = undefined;
                else accounts.logout(viewer.id);
                await revoke(control);
                return json(200, {});
            }
            if (path === '/session' && req.method === 'DELETE') {
                await revoke(control);
                return json(200, {});
            }
            if (localAdmin && path === '/lab/sessions' && req.method === 'DELETE') {
                const results = await closeAllPlayback();
                if (results.some(result => result.status === 'rejected')) {
                    return json(502, { error: 'Upstream playback cleanup was not confirmed.' });
                }
                return json(200, {});
            }
            if (admin && accounts && path === '/accounts' && req.method === 'GET') {
                return json(200, accounts.list());
            }
            const account = /^\/accounts\/([a-z0-9][a-z0-9_.-]{2,47})$/.exec(path);
            if (admin && accounts && account && req.method === 'DELETE') {
                const name = account[1];
                if (!accounts.remove(name)) return json(404, { error: 'User account unavailable.' });
                await Promise.allSettled(Array.from(active.entries())
                    .filter(([, entry]) => !entry.viewer?.preview && entry.viewer?.name === name)
                    .map(([owner]) => revoke(owner, false)));
                return json(200, {});
            }
            if (admin && accounts && path === '/accounts' && req.method === 'POST') {
                try {
                    const { name, password } = await readLineup(req);
                    if (!await accounts.create(name, password)) return json(409, { error: 'Viewer already exists.' });
                    return json(201, { name });
                } catch (error) {
                    if (error instanceof TypeError) return json(400, { error: error.message });
                    throw error;
                }
            }
            const preferencesRoute = /^\/accounts\/([a-z0-9][a-z0-9_.-]{2,47})\/channel-preferences$/.exec(path);
            if (accounts && schedule && (path === '/viewer/channel-preferences' || preferencesRoute) &&
                    ['GET', 'PUT'].includes(req.method)) {
                const name = preferencesRoute && admin ? preferencesRoute[1] :
                    !preferencesRoute && viewer && !viewer.preview ? viewer.name : null;
                if (!name) return json(403, { error: 'Sign in to manage channel preferences.' });
                if (!accounts.hasViewer(name)) return json(404, { error: 'User account unavailable.' });
                const available = new Set(schedule.list().filter(row => row.enabled &&
                    accounts.permitted(name, row.id)).map(row => row.id));
                const previous = accounts.channelPreferences(name);
                if (req.method === 'PUT') {
                    const body = await readLineup(req);
                    const next = { ...previous };
                    for (const key of ['favourites', 'order']) {
                        if (!Object.hasOwn(body, key)) continue;
                        const ids = body[key];
                        if (!Array.isArray(ids) || ids.length > 1000 ||
                                ids.some(id => typeof id !== 'string' || !available.has(id))) {
                            return json(400, { error: 'Choose enabled channels available to this user.' });
                        }
                        next[key] = [...new Set(ids)];
                    }
                    accounts.saveChannelPreferences(name, next);
                    Object.assign(previous, next);
                }
                return json(200, Object.fromEntries(Object.entries(previous).map(([key, ids]) =>
                    [key, ids.filter(id => available.has(id))])));
            }
            const resetSeriesRoute = /^\/channels\/([a-f0-9-]{36})\/weekly\/reset-series$/.exec(path);
            if (admin && schedule && resetSeriesRoute && req.method === 'POST') {
                const reset = schedule.resetRecurringSeries(resetSeriesRoute[1], Date.now());
                return reset ? json(200, reset) : json(404, { error: 'Channel unavailable.' });
            }
            const weeklyRoute = /^\/channels\/([a-f0-9-]{36})\/weekly(?:\/([a-f0-9-]{36}))?$/.exec(path);
            if (admin && schedule && weeklyRoute) {
                const [, channel, slot] = weeklyRoute;
                if (!slot && req.method === 'GET') {
                    const rules = schedule.weekly(channel);
                    return rules ? json(200, rules) : json(404, { error: 'Channel unavailable.' });
                }
                if (!slot && req.method === 'POST') {
                    const body = await readLineup(req);
                    try {
                        const created = schedule.addWeekly(channel, body, Date.now());
                        return created ? json(201, created) : json(404, { error: 'Channel unavailable.' });
                    } catch (error) {
                        if (error instanceof TypeError) return json(400, { error: error.message });
                        throw error;
                    }
                }
                if (slot && req.method === 'DELETE') {
                    return schedule.removeWeekly(channel, slot, Date.now()) ? json(200, {}) :
                        json(404, { error: 'Weekly slot unavailable.' });
                }
            }
            const access = /^\/channels\/([a-f0-9-]{36})\/access$/.exec(path);
            if (admin && accounts && access && req.method === 'POST') {
                const { name, allowed } = await readLineup(req);
                if (typeof allowed !== 'boolean') return json(400, { error: 'Expected an allowed boolean.' });
                if (!schedule.exists(access[1]) || !accounts.grant(name, access[1], allowed)) {
                    return json(404, { error: 'Channel or viewer unavailable.' });
                }
                if (!allowed) {
                    await Promise.allSettled(Array.from(active.entries())
                        .filter(([, entry]) => entry.viewer?.name === name && entry.viewer.channel === access[1])
                        .map(([owner]) => revoke(owner)));
                }
                return json(200, {});
            }
            if (schedule && path === '/channels') {
                if (req.method === 'GET') return json(200, schedule.list().filter(row => admin ||
                    (row.enabled && canView(viewer, row.id))));
                if (admin && req.method === 'POST') {
                    try { return json(201, schedule.create(await readLineup(req))); }
                    catch (error) {
                        if (error instanceof TypeError || error instanceof SyntaxError) return json(400, { error: error.message });
                        throw error;
                    }
                }
            }
            const channelOptions = /^\/channels\/([a-f0-9-]{36})\/options$/.exec(path);
            const lineupRoute = /^\/channels\/([a-f0-9-]{36})\/lineup$/.exec(path);
            const refreshRoute = /^\/channels\/([a-f0-9-]{36})\/refresh$/.exec(path);
            if (admin && schedule && refreshRoute && req.method === 'POST') {
                const id = refreshRoute[1];
                const before = schedule.editor(id);
                if (!before?.source) return json(404, { error: 'This channel has no linked library group or playlist.' });
                if (before.planned.length) return json(409, { error: 'This channel has upcoming lineup changes. Refresh after those changes take effect.' });
                const [first, second, sourceId, type] = before.source;
                const playlist = first === 'plex-playlist';
                const resolved = resolve(playlist ? second : first);
                if (!resolved || (playlist && resolved.source.provider !== 'plex')) {
                    return json(404, { error: 'The linked source is unavailable.' });
                }
                const lineup = playlist ? await playlistLineup(resolved, res) : type === 'collection' ?
                    (await collectionGroups(first, second, res, sourceId))[0]?.lineup ?? [] :
                    (await libraryGroups(first, second, res, type === 'station', type === 'recent'))
                        .find(group => group.genreKey === JSON.stringify(before.source))?.lineup ?? [];
                if (res.destroyed) return;
                if (!lineup.length) return json(422, { error: 'The source has no playable titles. The lineup was kept.' });
                const latest = schedule.editor(id);
                if (!latest || JSON.stringify(latest) !== JSON.stringify(before)) {
                    return json(409, { error: 'The channel changed during refresh. Try again.' });
                }
                if (lineup.length === before.lineup.length &&
                    lineup.every((row, index) => row.itemId === before.lineup[index].itemId &&
                        row.title === before.lineup[index].title && row.durationMs === before.lineup[index].durationMs)) {
                    return json(200, { unchanged: true, count: lineup.length });
                }
                const updated = schedule.revise(id, { lineup, repeat: before.repeat,
                    rules: { preserveOrder: true, randomEpisodes: false, episodesPerRun: 1, ...before.rules } }, Date.now());
                return json(200, { ...updated, count: lineup.length });
            }
            if (admin && schedule && lineupRoute) {
                const id = lineupRoute[1];
                if (req.method === 'GET') {
                    const editor = schedule.editor(id);
                    return editor ? json(200, editor) : json(404, { error: 'Channel unavailable.' });
                }
                if (req.method === 'POST') {
                    const body = await readLineup(req);
                    try {
                        const updated = schedule.revise(id, body, Date.now());
                        return updated ? json(200, updated) : json(404, { error: 'Channel unavailable.' });
                    } catch (error) {
                        if (error instanceof TypeError) return json(400, { error: error.message });
                        throw error;
                    }
                }
            }
            const grid = /^\/(lab\/schedule|channels\/grid)\?from=([0-9]{1,16})&to=([0-9]{1,16})$/.exec(path);
            const channelArt = /^\/channels\/([a-f0-9-]{36})\/art$/.exec(path);
            if (schedule && channelArt && req.method === 'GET') {
                const id = channelArt[1];
                if (!schedule.exists(id) || (!admin && (!schedule.enabled(id) || !canView(viewer, id)))) {
                    return json(404, { error: 'Channel unavailable.' });
                }
                return json(200, { thumbnail: schedule.thumbnail(id) });
            }
            if (schedule && grid && (admin || grid[1] === 'channels/grid') && req.method === 'GET') {
                const from = Number(grid[2]);
                const to = Number(grid[3]);
                if (!Number.isSafeInteger(from) || !Number.isSafeInteger(to) || to <= from || to - from > 21600000) {
                    return json(400, { error: 'Select a schedule window of up to six hours.' });
                }
                const now = Date.now();
                const positions = viewer && !viewer.preview ? accounts.positions(viewer.name) : new Map();
                return json(200, schedule.list().filter(channel => admin ||
                    (channel.enabled && canView(viewer, channel.id))).map(channel => ({
                    id: channel.id, name: channel.name, enabled: channel.enabled,
                    hasArtwork: schedule.hasArtwork(channel.id),
                    programmes: schedule.guide(channel.id, from, to, now).map(entry => {
                        const position = positions.get(entry.itemId) ?? 0;
                        return { ...entry, resumeMs: position < entry.durationMs - 3000 ? position : 0 };
                    }),
                })));
            }
            if (admin && schedule && channelOptions && req.method === 'GET') {
                if (!schedule.exists(channelOptions[1])) return json(404, { error: 'Channel unavailable.' });
                return json(200, { thumbnail: schedule.thumbnail(channelOptions[1]) });
            }
            if (admin && schedule && channelOptions && req.method === 'POST') {
                const update = await readLineup(req);
                let result;
                try { result = schedule.configure(channelOptions[1], update, Date.now()); }
                catch (error) {
                    if (error instanceof TypeError) return json(400, { error: error.message });
                    throw error;
                }
                if (!result) return json(404, { error: 'Channel unavailable.' });
                if (update.enabled === false) {
                    await Promise.allSettled(Array.from(active)
                        .filter(([, entry]) => entry.channel === channelOptions[1])
                        .map(([owner]) => revoke(owner)));
                }
                return json(200, result);
            }
            if (admin && schedule && path === '/channels/from-genre' && req.method === 'POST') {
                const { library, genre, name, thumbnail, anchor = Date.now(), repeat, rules, preview } = await readLineup(req);
                const resolved = typeof library === 'string' ? resolve(library) : undefined;
                const genreName = typeof genre === 'string' ? genre.trim() : '';
                const channelName = typeof name === 'string' ? name.trim() || genreName : genreName;
                if (!resolved || !genreName || genreName.length > 100 || channelName.length > 100) {
                    return json(400, { error: 'Choose a media library and a genre of up to 100 characters.' });
                }
                const { source, alias, id } = resolved;
                const kind = (await discoverLibraries()).find(row => row.id === library)?.kind;
                if (!kind) return json(404, { error: 'Media library unavailable.' });
                if (kind === 'show') {
                    const group = (await libraryGroups(library, kind, res)).find(
                        row => row.name.toLowerCase() === genreName.toLowerCase());
                    if (res.destroyed) return;
                    if (!group) return json(422, { error: 'No playable episodes match that genre.' });
                    if (preview === true) return json(200, { ...group, name: channelName });
                    const channel = schedule.create({ ...group, name: channelName, anchor, repeat, rules, thumbnail });
                    return json(channel.created === false ? 200 : 201, { ...channel, count: group.lineup.length });
                }
                const lineup = new Map();
                const target = genreName.toLowerCase();
                for (let offset = 0; !res.destroyed && lineup.size < 1000; offset += 50) {
                    let rows;
                    let pageSize;
                    if (source.jellyfin) {
                        rows = await source.jellyfin.items(id, 'movie', String(offset), '', genreName);
                        pageSize = rows.length;
                    } else {
                        const query = new URLSearchParams({ type: '1', 'X-Plex-Container-Start': String(offset),
                            'X-Plex-Container-Size': '50' });
                        const data = await source.metadata('/library/sections/' + id + '/all?' + query);
                        const entries = data.Metadata ?? [];
                        pageSize = entries.length;
                        rows = entries.filter(row => idPattern.test(row.ratingKey) &&
                            row.Genre?.some(g => g.tag?.trim().toLowerCase() === target))
                            .map(row => ({ id: String(row.ratingKey), label: row.title, durationMs: row.duration }));
                    }
                    for (const row of rows) {
                        if (lineup.size >= 1000) break;
                        if (typeof row.label !== 'string' || !row.label.trim() || !Number.isSafeInteger(row.durationMs) ||
                            row.durationMs < 10000 || row.durationMs > 86400000) continue;
                        const itemId = reference(alias, row.id);
                        lineup.set(itemId, { itemId, title: row.label.trim().slice(0, 300), durationMs: row.durationMs });
                    }
                    if (pageSize < 50) break;
                    if (offset >= 100000) return json(422, { error: 'This library is too large to scan for genre in one request.' });
                }
                if (res.destroyed) return;
                if (!lineup.size) return json(422, { error: 'No playable films match that genre in the selected library.' });
                const draft = { name: channelName, lineup: [...lineup.values()], genreKey: JSON.stringify([library, 'movie', target]) };
                if (preview === true) return json(200, draft);
                const channel = schedule.create({ ...draft, anchor, repeat, rules, thumbnail });
                return json(channel.created === false ? 200 : 201, { ...channel, count: lineup.size });
            }
            const setupProgressRoute = /^\/setup\/channels\/progress\/([a-f0-9]{32})$/.exec(path);
            if (admin && schedule && setupProgressRoute && req.method === 'GET') {
                return setupProgress?.id === setupProgressRoute[1] ? json(200, setupProgress) :
                    json(404, { error: 'Channel setup progress is unavailable.' });
            }
            if (admin && schedule && path === '/setup/channels' && req.method === 'GET') {
                const libraries = schedule.setupLibraries();
                return json(200, { needed: libraries.length === 0 && schedule.list().length === 0, libraries });
            }
            if (admin && schedule && path === '/setup/channels' && req.method === 'POST') {
                const { libraries, preview, plan, keys, progressId } = await readLineup(req);
                const progress = (label, completed, total, count = 0) => {
                    if (typeof progressId === 'string' && /^[a-f0-9]{32}$/.test(progressId))
                        setupProgress = { id: progressId, label, completed, total, count };
                };
                if (plan !== undefined) {
                    if (!setupPlan || setupPlan.id !== plan || setupPlan.expires <= Date.now()) {
                        return json(409, { error: 'This preview expired. Scan your libraries again.' });
                    }
                    if (!Array.isArray(keys) || !keys.length || keys.some(key => !setupPlan.candidates.has(key))) {
                        return json(400, { error: 'Select at least one channel from this preview.' });
                    }
                    const selected = [...new Set(keys)].map(key => setupPlan.candidates.get(key));
                    progress('Building channels and schedules', 0, 0);
                    const result = schedule.createFromLibraries(setupPlan.libraries, selected, Date.now());
                    progress('Channels and schedules saved', 1, 1);
                    const empty = setupPlan.empty;
                    setupPlan = undefined;
                    return json(200, { ...result, empty });
                }
                if (!Array.isArray(libraries) || !libraries.length ||
                    libraries.some(library => typeof library !== 'string' || !resolve(library))) {
                    return json(400, { error: 'Select at least one available film or TV library.' });
                }
                if (buildingSetup) return json(409, { error: 'Channel setup is already running.' });
                buildingSetup = true;
                try {
                    const selected = [...new Set(libraries)];
                    progress('Connecting to media servers', 0, 0);
                    const available = new Map((await discoverLibraries()).map(row => [row.id, row]));
                    if (selected.some(id => !available.has(id))) {
                        return json(400, { error: 'One or more selected libraries are unavailable. Reload the library list.' });
                    }
                    const candidates = [];
                    const empty = [];
                    const plexAliases = preview === true ? new Set(selected.map(resolve)
                        .filter(row => row.source.provider === 'plex').map(row => row.alias)) : new Set();
                    const total = selected.length * (preview === true ? 2 : 1) + plexAliases.size + 1;
                    let completed = 0;
                    for (const id of selected) {
                        if (res.destroyed) return;
                        const library = available.get(id);
                        progress('Scanning ' + (library.kind === 'show' ? 'TV' : 'films') + ' · ' + library.label, completed, total);
                        const groups = await libraryGroups(id, library.kind, res, true, preview === true,
                            (kind, count) => progress('Scanning ' + kind + ' · ' + library.label, completed, total, count));
                        completed++;
                        if (!groups.length) empty.push(library.label);
                        candidates.push(...groups);
                    }
                    if (res.destroyed) return;
                    if (preview === true) {
                        const unavailable = [];
                        for (const library of selected) {
                            if (res.destroyed) return;
                            progress('Checking collections · ' + available.get(library).label, completed, total);
                            try { candidates.push(...await collectionGroups(library, available.get(library).kind, res)); }
                            catch { unavailable.push(available.get(library).label + ' collections'); }
                            completed++;
                        }
                        for (const alias of plexAliases) {
                            const source = sources.get(alias);
                            progress('Checking playlists · ' + (alias || 'Plex'), completed, total);
                            try {
                                const { Metadata: playlists = [] } = await source.metadata('/playlists?playlistType=video');
                                for (const entry of playlists.slice(0, 50)) {
                                    if (res.destroyed) return;
                                    if (entry.playlistType !== 'video' || !idPattern.test(entry.ratingKey) ||
                                            typeof entry.title !== 'string' || !entry.title.trim()) continue;
                                    const id = String(entry.ratingKey);
                                    const lineup = await playlistLineup({ source, alias, id }, res);
                                    if (!lineup.length) continue;
                                    candidates.push({ name: entry.title.trim().slice(0, 100), lineup,
                                        genreKey: JSON.stringify(['plex-playlist', reference(alias, id)]) });
                                }
                            } catch { unavailable.push(alias || 'Primary Plex server'); }
                            completed++;
                        }
                        if (!candidates.length) return json(422, { error: 'No playable channel suggestions were found.' });
                        progress('Preparing channel suggestions', completed, total);
                        const id = randomBytes(18).toString('hex');
                        const channels = candidates.map(group => {
                            const [source, kind, , type] = JSON.parse(group.genreKey);
                            if (source === 'plex-playlist') return { key: group.genreKey, name: group.name,
                                titles: new Set(group.lineup.map(item => item.showId || item.itemId)).size, category: 'Plex playlists', selected: true };
                            const films = kind === 'movie';
                            const titles = new Set(group.lineup.map(item => films ? item.itemId : item.showId).filter(Boolean)).size;
                            return { key: group.genreKey, name: group.name, titles,
                                category: type === 'collection' ? 'Collections' : type === 'recent' ? 'Smart channels' :
                                    type === 'station' ? 'Networks' : films ? 'Film genres' : 'TV genres',
                                selected: type === 'recent' ? films : !['collection', 'station'].includes(type) && titles >= (films ? 10 : 4), films };
                        }).sort((a, b) => b.titles - a.titles || a.name.localeCompare(b.name));
                        setupPlan = { id, expires: Date.now() + 600000, libraries: selected, empty,
                            candidates: new Map(candidates.map(group => [group.genreKey, group])) };
                        setTimeout(() => { if (setupPlan?.id === id) setupPlan = undefined; }, 600000).unref();
                        progress('Channel suggestions ready', total, total);
                        return json(200, { id, channels, unavailable });
                    }
                    if (!candidates.length) return json(422, { error: 'No playable genres or networks with at least four shows were found.' });
                    return json(200, { ...schedule.createFromLibraries(selected, candidates, Date.now()), empty });
                } finally {
                    buildingSetup = false;
                }
            }
            if (admin && schedule && path === '/channels/from-all-genres' && req.method === 'POST') {
                const { library, kind, thumbnail } = await readLineup(req);
                const resolved = typeof library === 'string' ? resolve(library) : undefined;
                if (!resolved || !['movie', 'show'].includes(kind)) return json(400, { error: 'Choose a media library.' });
                const groups = await libraryGroups(library, kind, res);
                if (res.destroyed) return;
                let created = 0;
                for (const group of groups) {
                    if (schedule.create({ ...group, anchor: Date.now(), thumbnail }).created !== false) created++;
                }
                return json(200, { created, existing: groups.length - created });
            }
            const guide = /^\/channels\/([a-f0-9-]{36})\/guide\?from=([0-9]{1,16})&to=([0-9]{1,16})$/.exec(path);
            if (schedule && guide && req.method === 'GET') {
                if (!admin && (!schedule.enabled(guide[1]) || !canView(viewer, guide[1]))) {
                    return json(404, { error: 'Channel unavailable.' });
                }
                try {
                    const entries = schedule.guide(guide[1], Number(guide[2]), Number(guide[3]), Date.now());
                    if (!entries) return json(404, { error: 'Channel unavailable.' });
                    if (!viewer || viewer.preview) return json(200, entries);
                    const positions = accounts.positions(viewer.name);
                    return json(200, entries.map(entry => {
                        const position = positions.get(entry.itemId) ?? 0;
                        return { ...entry, resumeMs: position < entry.durationMs - 3000 ? position : 0 };
                    }));
                } catch (error) {
                    if (error instanceof TypeError) return json(400, { error: error.message });
                    throw error;
                }
            }
            const programme = /^\/channels\/([a-f0-9-]{36})\/programmes\/([0-9]+)\/([0-9]+)\/(details(?:\?text=[12])?|play(?:\/720p)?)$/.exec(path);
            if (schedule && programme && (programme[4].startsWith('details') ? req.method === 'GET' :
                accounts && req.method === 'POST')) {
                const programmeChannel = programme[1];
                const detailsOnly = programme[4].startsWith('details');
                if ((!admin || !detailsOnly) && !schedule.enabled(programmeChannel) ||
                    (!admin && !canView(viewer, programmeChannel))) {
                    return json(404, { error: 'Channel unavailable.' });
                }
                const occurrence = schedule.occurrence(programmeChannel, Number(programme[2]), Number(programme[3]));
                const horizon = 7 * 86400000;
                if (!occurrence || occurrence.endsAt < Date.now() - horizon || occurrence.startsAt > Date.now() + horizon) {
                    return json(404, { error: 'Programme is outside the viewing window.' });
                }
                if (detailsOnly) {
                    const media = resolve(occurrence.itemId);
                    if (!media) return json(404, { error: 'Programme details unavailable.' });
                    const { source, id } = media;
                    const item = source.jellyfin ? await source.jellyfin.programmeDetails(id) :
                        (await source.metadata('/library/metadata/' + id)).Metadata?.[0];
                    if (!item) return json(404, { error: 'Programme details unavailable.' });
                    const text = value => typeof value === 'string' ? value.trim().slice(0, 2000) : undefined;
                    let summary = text(item.Overview ?? item.summary) || occurrence.summary;
                    const parentId = item.SeriesId ?? item.grandparentRatingKey;
                    let cast = programme[4].endsWith('=2') ? principalCast(item) : undefined;
                    let reviewScores = cast && !source.jellyfin ? plexReviewScores(item) : '';
                    let seriesScores = false;
                    if ((!summary || cast?.length === 0 || cast && !source.jellyfin && !reviewScores) && typeof parentId === 'string' && source.id.test(parentId)) {
                        try {
                            const parent = source.jellyfin ? await source.jellyfin.programmeDetails(parentId) :
                                (await source.metadata('/library/metadata/' + parentId)).Metadata?.[0];
                            summary ||= text(parent?.Overview ?? parent?.summary);
                            if (cast?.length === 0) cast = principalCast(parent);
                            if (cast && !source.jellyfin && !reviewScores) {
                                reviewScores = plexReviewScores(parent);
                                seriesScores = Boolean(reviewScores);
                            }
                        } catch {}
                    }
                    return json(200, {
                        title: text(item.Name ?? item.title),
                        series: text(item.SeriesName ?? item.grandparentTitle),
                        season: item.ParentIndexNumber ?? item.parentIndex,
                        episode: item.IndexNumber ?? item.index,
                        year: item.ProductionYear ?? item.year,
                        rating: text(item.OfficialRating ?? item.contentRating),
                        summary,
                        ...(cast ? { cast: await castDetails(source, cast), durationMs: occurrence.durationMs, reviewScores, seriesScores,
                            director: /^movie$/i.test(item.Type ?? item.type ?? '') ? (item.Director?.map(person => person.tag) ??
                                item.People?.filter(person => person.Type === 'Director').map(person => person.Name) ?? [])
                                .filter(Boolean).join(', ') : undefined,
                            genres: (item.Genres ?? item.Genre?.map(row => row.tag) ?? []).filter(Boolean).join(' � ') } : {}),
                        resolution: item.SeriesName || item.grandparentTitle ? undefined :
                            source.jellyfin ? jellyfinResolution(item.MediaStreams) : plexResolution(item.Media, true),
                        artwork: programme[4] === 'details' ? await programmeArtwork(source, id, item) : undefined,
                    });
                }
                return await beginPlayback(occurrence.itemId, programme[4] === 'play/720p', control,
                    viewer ? { ...viewer, channel: programmeChannel, durationMs: occurrence.durationMs } : undefined,
                    res, json, programmeChannel, occurrence.title, req.headers['x-jellycast-media-auth'] === 'bearer');
            }
            if (!admin) return json(403, { error: 'This operation requires the local administrator.' });
            const mediaTracks = /^\/lab\/media\/([a-z0-9:-]{1,100})\/tracks$/i.exec(path);
            if (schedule && mediaTracks && ['GET', 'POST'].includes(req.method)) {
                const itemId = mediaTracks[1];
                const media = resolve(itemId);
                if (!media) return json(404, { error: 'Media item unavailable.' });
                const { source, id } = media;
                const item = source.jellyfin ? await source.jellyfin.programmeDetails(id) :
                    (await source.metadata('/library/metadata/' + id)).Metadata?.[0];
                if (!item || !['Movie', 'Episode', 'movie', 'episode'].includes(item.Type ?? item.type)) {
                    return json(404, { error: 'Choose a film or television episode.' });
                }
                const tracks = mediaTrackOptions(item);
                if (req.method === 'GET') return json(200, { tracks, preferences: schedule.mediaTracks(itemId) });
                const submitted = await readLineup(req);
                const preferences = {};
                for (const key of ['audioLanguage', 'subtitleLanguage']) {
                    const value = submitted[key] ?? '';
                    if (typeof value !== 'string' || value && !/^[a-z]{2,3}$/i.test(value)) {
                        return json(400, { error: 'Enter a two- or three-letter language code.' });
                    }
                    if (value) preferences[key] = value.toLowerCase();
                }
                const mode = submitted.subtitleMode ?? '';
                if (!['', 'inherit', 'off', 'on', 'automatic'].includes(mode)) return json(400, { error: 'Choose a subtitle mode.' });
                if (mode && mode !== 'inherit') preferences.subtitleMode = mode;
                for (const [key, type] of [['audioTrack', 'audio'], ['subtitleTrack', 'subtitle']]) {
                    const value = submitted[key] ?? '';
                    if (!value) continue;
                    const track = tracks.find(candidate => candidate.type === type && candidate.id === value);
                    if (!track) return json(400, { error: 'The selected track is no longer available.' });
                    preferences[key] = track;
                }
                schedule.setMediaTracks(itemId, preferences);
                return json(200, { tracks, preferences });
            }
            const channelStatistics = /^\/lab\/channels\/([a-f0-9-]{36})\/statistics$/.exec(path);
            if (schedule && channelStatistics && req.method === 'GET') {
                const id = channelStatistics[1];
                if (!schedule.exists(id)) return json(404, { error: 'Channel unavailable.' });
                const playing = [...streams.values()].filter(stream => stream.channel === id && grantValid(stream));
                return json(200, { ...accounts?.channelWatch(id), sessions: playing.length,
                    bandwidthBps: playing.reduce((sum, stream) => sum + mediaStats(stream).bitsPerSecond, 0) });
            }
            const catalogueArtwork = /^\/lab\/catalogue-art\/([a-z0-9:-]+)$/i.exec(path);
            if (catalogueArtwork && req.method === 'GET') {
                const media = resolve(catalogueArtwork[1]);
                if (!media) return json(404, { error: 'Artwork unavailable.' });
                const { source, id } = media;
                const item = source.jellyfin ? await source.jellyfin.programmeDetails(id) :
                    (await source.metadata('/library/metadata/' + id)).Metadata?.[0];
                return json(200, { artwork: item ? await programmeArtwork(source, id, item) : null });
            }
            if (path === '/lab/status' && req.method === 'GET') {
                return json(200, { version: version?.versionName ?? null, startedAt, servers: await mediaServerStatus(),
                    maxStreams, bandwidthBps, sessionIdleMs, lanViewer, publicOrigin: publicUrl?.origin ?? null,
                    upstreamErrors });
            }
            if (path === '/lab/update' && req.method === 'GET') {
                if (!version) return json(200, { available: null });
                try {
                    const result = await fetch('https://github.com/ninefingers12345/ChannelCast/releases/latest/download/channelcast-update.json',
                        { signal: AbortSignal.timeout(3000) });
                    if (!result.ok) throw new Error('Update unavailable');
                    const published = await result.json();
                    if (!Number.isSafeInteger(published.versionCode) || typeof published.versionName !== 'string') {
                        throw new Error('Invalid release metadata');
                    }
                    return json(200, { available: published.versionCode > version.versionCode, latest: published.versionName });
                } catch {
                    return json(200, { available: null });
                }
            }
            if (schedule && path === '/lab/channels' && req.method === 'GET') {
                return json(200, schedule.summaries(Date.now()));
            }
            if (schedule && path === '/lab/channels/bulk' && req.method === 'POST') {
                const { ids, operation, name } = await readLineup(req);
                if (!Array.isArray(ids) || !ids.length || ids.length > 1000 ||
                    !ids.every(id => typeof id === 'string' && schedule.exists(id)) ||
                    !['enable', 'disable', 'delete', 'allow', 'deny', 'duplicate'].includes(operation) ||
                    (['allow', 'deny'].includes(operation) && (!accounts || typeof name !== 'string'))) {
                    return json(400, { error: 'Choose existing channels and a valid operation.' });
                }
                if (['allow', 'deny'].includes(operation) && !accounts.list().some(user => user.name === name)) {
                    return json(404, { error: 'User account unavailable.' });
                }
                const changed = new Set(ids);
                for (const id of changed) {
                    if (operation === 'delete') schedule.remove(id);
                    else if (operation === 'duplicate') schedule.duplicate(id, Date.now());
                    else if (operation === 'allow' || operation === 'deny') accounts.grant(name, id, operation === 'allow');
                    else schedule.configure(id, { enabled: operation === 'enable' }, Date.now());
                }
                if (['delete', 'disable', 'deny'].includes(operation)) {
                    await Promise.allSettled([...active].filter(([, entry]) => changed.has(entry.channel) &&
                        (operation !== 'deny' || entry.viewer?.name === name)).map(([owner]) => revoke(owner)));
                }
                return json(200, { count: changed.size });
            }
            if (path === '/lab/playback' && req.method === 'GET') {
                return json(200, Array.from(streams.values()).filter(grantValid).map(stream => {
                    const info = stream.transcode?.diagnostics();
                    return {
                        viewer: stream.viewer?.name ?? 'Administrator', title: stream.title ?? stream.itemId,
                        provider: stream.source.provider, channel: stream.channel ?? null,
                        mode: stream.transcode ? 'Transcode' : 'Original',
                        delivering: Boolean(info?.mediaServed ?? stream.mediaServed),
                        resolution: info?.resolution ?? null,
                        ...mediaStats(stream),
                    };
                }));
            }
            if (path === '/plex/playlists' && req.method === 'GET') {
                const lists = await Promise.allSettled(Array.from(sources, async ([alias, source]) => {
                    if (source.provider !== 'plex') return [];
                    const data = await source.metadata('/playlists?playlistType=video');
                    return (data.Metadata ?? []).filter(row => row.playlistType === 'video' &&
                        idPattern.test(row.ratingKey) && typeof row.title === 'string')
                        .map(row => ({ id: reference(alias, String(row.ratingKey)),
                            label: alias ? alias + ' · ' + row.title : row.title }));
                }));
                if (lists.every(result => result.status === 'rejected')) {
                    return json(502, { error: 'Plex playlists are unavailable.' });
                }
                return json(200, lists.flatMap(result => result.status === 'fulfilled' ? result.value : []));
            }
            if (schedule && path === '/channels/from-playlist' && req.method === 'POST') {
                const { playlist, name, thumbnail, anchor = Date.now(), repeat, rules, preview } = await readLineup(req);
                const resolved = typeof playlist === 'string' ? resolve(playlist) : undefined;
                if (!resolved || resolved.source.provider !== 'plex') return json(400, { error: 'Choose a Plex video playlist.' });
                const { source, alias, id } = resolved;
                const data = await source.metadata('/playlists?playlistType=video');
                const list = data.Metadata?.find(row => String(row.ratingKey) === id);
                if (list?.playlistType !== 'video') return json(404, { error: 'Video playlist unavailable.' });
                const label = typeof name === 'string' ? name.trim() || list.title : list.title;
                if (typeof label !== 'string' || !label.trim() || label.length > 100) {
                    return json(400, { error: 'Enter a channel name of up to 100 characters.' });
                }
                const lineup = await playlistLineup(resolved, res);
                if (res.destroyed) return;
                if (!lineup.length) return json(422, { error: 'No playable films or episodes in this playlist.' });
                const draft = { name: label, lineup, genreKey: JSON.stringify(['plex-playlist', playlist]) };
                if (preview === true) return json(200, draft);
                const channel = schedule.create({ ...draft, anchor, repeat, rules, thumbnail });
                return json(channel.created === false ? 200 : 201, channel);
            }
            if (schedule && path === '/lab/lineup-preview' && req.method === 'POST') {
                try { return json(200, schedule.preview(await readLineup(req))); }
                catch (error) {
                    if (error instanceof TypeError) return json(400, { error: error.message });
                    throw error;
                }
            }
            const showEpisodes = /^\/libraries\/([a-z0-9:-]+)\/shows\/([a-z0-9:-]+)\/episodes$/i.exec(path);
            if (showEpisodes && req.method === 'GET') {
                const library = resolve(showEpisodes[1]);
                const show = resolve(showEpisodes[2]);
                if (!library || !show || show.alias !== library.alias) return json(400, { error: 'Invalid show identifier.' });
                const episodes = (await catalogueRows(show, 'show', res, true)).filter(row => playable(row) && row.showId === showEpisodes[2]);
                const seasons = new Map();
                for (const row of episodes) {
                    const number = row.season ?? 0;
                    if (!seasons.has(number)) seasons.set(number, []);
                    seasons.get(number).push({ ...lineupItem(row), label: row.title });
                }
                if (!res.destroyed) return json(200, { id: showEpisodes[2], seasons: [...seasons].sort(([a],[b]) => a-b)
                    .map(([number, rows]) => ({ number, episodes: rows.sort((a,b) => a.episode-b.episode) })) });
                return;
            }
            const tv = /^\/libraries\/([a-z0-9:-]+)\/tv-tree$/i.exec(path);
            if (tv && req.method === 'GET') {
                const resolved = resolve(tv[1]);
                if (!resolved) return json(400, { error: 'Invalid library identifier.' });
                const shows = new Map();
                for (const row of await catalogueRows(resolved, 'show', res)) {
                    if (!playable(row) || !row.showId || !row.show) continue;
                    if (!shows.has(row.showId)) shows.set(row.showId, { title: row.show, seasons: new Map() });
                    const seasons = shows.get(row.showId).seasons;
                    const season = row.season ?? 0;
                    if (!seasons.has(season)) seasons.set(season, []);
                    seasons.get(season).push({ ...lineupItem(row), label: row.title });
                }
                if (res.destroyed) return;
                return json(200, Array.from(shows, ([id, show]) => ({
                    id,
                    title: show.title,
                    seasons: [...show.seasons].sort(([a], [b]) => a - b)
                        .map(([number, episodes]) => ({ number, episodes: episodes.sort((a, b) => a.episode - b.episode) })),
                })).sort((a, b) => a.title.localeCompare(b.title)));
            }
            const genres = /^\/libraries\/([a-z0-9:-]+)\/genres$/i.exec(path);
            if (genres && req.method === 'GET') {
                const library = (await discoverLibraries()).find(row => row.id === genres[1]);
                if (!library) return json(404, { error: 'Media library unavailable.' });
                const groups = await libraryGroups(library.id, library.kind, res);
                if (res.destroyed) return;
                return json(200, groups.map(group => group.name).sort((a, b) => a.localeCompare(b)));
            }
            if (path === '/libraries' && req.method === 'GET') {
                return json(200, await discoverLibraries());
            }
            const items = /^\/libraries\/([a-z0-9:-]+)\/(movie|show|series)\/([0-9]{1,7})(?:\?([^#]*))?$/i.exec(path);
            if (items && req.method === 'GET') {
                const [, library, kind, offset, query] = items;
                const title = (new URLSearchParams(query).get('title') ?? '').trim();
                if (title.length > 150) return json(400, { error: 'Search titles must be 150 characters or fewer.' });
                const resolved = resolve(library);
                if (!resolved) return json(400, { error: 'Invalid library identifier.' });
                const { source, alias, id } = resolved;
                if (source.jellyfin) {
                    const rows = await source.jellyfin.items(id, kind, offset, title);
                    return json(200, rows.map(row => ({ ...row, id: reference(alias, row.id) })));
                }
                const type = kind === 'show' ? 4 : kind === 'series' ? 2 : 1;
                const data = await source.metadata('/library/sections/' + id + '/all?type=' + type +
                    '&X-Plex-Container-Start=' + offset + '&X-Plex-Container-Size=50' +
                    (title ? '&' + new URLSearchParams({ title }) : ''));
                return json(200, (data.Metadata ?? []).filter(row => idPattern.test(row.ratingKey))
                    .map(row => ({ id: reference(alias, String(row.ratingKey)),
                        label: [row.grandparentTitle, row.title].filter(Boolean).join(' - '), durationMs: row.duration ?? 0,
                        ...(kind === 'movie' ? { resolution: plexResolution(row.Media) } : {}) })));
            }
            const play = /^\/session\/([a-z0-9:-]+)(\/720p)?$/i.exec(path);
            if (play && req.method === 'POST') {
                return await beginPlayback(play[1], Boolean(play[2]), control, undefined, res, json);
            }
            return json(404, { error: 'Route unavailable.' });
        } catch (error) {
            if (res.headersSent) res.destroy();
            else if (error instanceof SyntaxError) json(400, { error: 'Invalid request data.' });
            else if (error instanceof ChannelThumbnailError) json(400, { error: error.message });
            else json(502, { error: 'Media server request failed. Check server reachability and credentials.' });
        }
    });
    async function beginPlayback(itemId, conversion, control, viewer, res, json, channel, title, bindMedia = false) {
        const resolved = resolve(itemId);
        if (!resolved) return json(400, { error: 'Invalid item identifier.' });
        const { source, id: upstreamId } = resolved;
        const { jellyfin, base, token, upstreamRequest, metadata } = source;
        if (!active.has(control) && new Set([...active.keys(), ...stopping.keys(), control]).size > maxStreams) {
            return json(429, { error: 'Playback session limit reached.' });
        }
        const cleanup = revoke(control);
        const reservation = { viewer, channel };
        active.set(control, reservation);
        try {
            const lookupOriginal = async () => {
                if (jellyfin) return conversion ? undefined : jellyfin.original(upstreamId);
                const data = await metadata('/library/metadata/' + upstreamId);
                const item = data.Metadata?.[0];
                title ??= item?.title;
                const parts = item?.Media?.[0]?.Part;
                if (['movie', 'episode'].includes(item?.type) && parts?.length === 1 && partPattern.test(parts[0]?.key)) {
                    return parts[0].key;
                }
            };
            const [part] = await Promise.all([lookupOriginal(), cleanup]);
            if (active.get(control) !== reservation || res.destroyed || !grantValid(reservation)) {
                if (!res.destroyed) return json(409, { error: 'Playback request superseded.' });
                return;
            }
            if (!part && !(jellyfin && conversion)) return json(409, { error: 'No supported single-part original file.' });
            const id = randomBytes(24).toString('hex');
            const transcode = !conversion ? undefined : jellyfin
                ? jellyfin.transcode(id, upstreamId)
                : transcodeSession({ id, item: upstreamId, base, request: upstreamRequest, token });
            const started = performance.now();
            const current = { id, control, viewer, channel, itemId, title, source, part, transcode, active: 0, lastUse: Date.now(),
                bound: Boolean(bindMedia && viewer && !viewer.preview), bytes: 0, started, sample: { at: started, bytes: 0, bps: 0 },
                controller: new AbortController() };
            active.set(control, current);
            streams.set(id, current);
            return json(200, { path: transcode?.path ?? '/stream/' + id,
                ...(viewer && !viewer.preview ? { playbackId: id } : {}),
                trackPreferences: schedule?.mediaTracks(itemId) });
        } catch (error) {
            if (error.upstreamStatus === 404 || error.upstreamStatus === 410)
                return json(404, { error: 'The scheduled media is unavailable.' });
            throw error;
        } finally {
            if (active.get(control) === reservation) active.delete(control);
        }
    }

    const expiry = setInterval(() => {
        for (const current of streams.values()) {
            if (!grantValid(current) || (!current.active && Date.now() - current.lastUse >= sessionIdleMs)) {
                revoke(current.control)?.catch(() => process.stderr.write('Could not confirm upstream transcode cleanup.\n'));
            }
        }
    }, Math.min(5000, Math.max(25, sessionIdleMs / 2)));
    expiry.unref();
    server.once('close', () => {
        clearInterval(expiry);
        schedule?.close();
        accounts?.close();
    });
    return { server, revoke, closeAllPlayback };
}


