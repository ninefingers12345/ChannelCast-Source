import { hlsSession } from './hls-session.mjs';

const id = /^[a-f0-9]{32}$|^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/i;

export function jellyfinProvider({ request, base, token }) {
    async function json(path, options) {
        const result = await request(path, options);
        if (!result.ok) {
            await result.body?.cancel();
            throw Object.assign(new Error('Jellyfin rejected the request.'), { upstreamStatus: result.status });
        }
        return result.json();
    }

    return {
        id,
        async libraries() {
            const { Items: items } = await json('/UserViews');
            return (items ?? []).filter(item => id.test(item.Id) &&
                ['movies', 'tvshows'].includes(item.CollectionType)).map(item => ({
                    id: item.Id, label: item.Name, kind: item.CollectionType === 'tvshows' ? 'show' : 'movie',
                }));
        },
        async collections() {
            const query = new URLSearchParams({ recursive: 'true', includeItemTypes: 'BoxSet', limit: '50' });
            return ((await json('/Items?' + query)).Items ?? []).filter(item => id.test(item.Id))
                .map(item => ({ id: item.Id, name: item.Name }));
        },
        async collectionMembers(collection, startIndex) {
            const query = new URLSearchParams({ parentId: collection, startIndex: String(startIndex), limit: '50' });
            return ((await json('/Items?' + query)).Items ?? []).map(item => item.Id);
        },
        async items(library, kind, offset, title, genre, details = false) {
            const query = new URLSearchParams({
                parentId: library, recursive: 'true', includeItemTypes: kind === 'show' ? 'Episode' : kind === 'series' ? 'Series' : 'Movie',
                startIndex: offset, limit: '50', sortBy: 'SortName', sortOrder: 'Ascending',
            });
            if (title) query.set('searchTerm', title);
            if (genre) query.set('genres', genre);
            if (details) query.set('fields', kind === 'movie' ? 'Genres,Overview,MediaStreams,DateCreated' : 'Genres,Studios,Overview,DateCreated');
            if (!details && kind === 'movie') query.set('fields', 'MediaSources,MediaStreams');
            const { Items: items } = await json('/Items?' + query);
            return (items ?? []).filter(item => id.test(item.Id)).map(item => ({
                id: item.Id, label: [item.SeriesName, item.Name].filter(Boolean).join(' - '),
                durationMs: Math.floor((item.RunTimeTicks ?? 0) / 10000),
                ...(!details && kind === 'movie' && item.MediaStreams?.some(stream =>
                    stream.Type === 'Video' && (stream.Width >= 3800 || stream.Height >= 2160)) ? { resolution: '4K' } : {}),
                ...(details ? { showId: item.SeriesId, show: item.SeriesName, season: item.ParentIndexNumber,
                    episode: item.IndexNumber, title: item.Name, genres: item.Genres ?? [],
                    summary: item.Overview, addedAt: Date.parse(item.DateCreated),
                    resolution: kind === 'movie' ? jellyfinResolution(item.MediaStreams) : undefined,
                    stations: item.SeriesStudio ? [item.SeriesStudio] : (item.Studios ?? []).map(studio => studio.Name) } : {}),
            }));
        },
        async programmeDetails(item) {
            const query = new URLSearchParams({ ids: item, fields: 'Overview,MediaStreams,People,Genres', enableUserData: 'false' });
            return (await json('/Items?' + query)).Items?.find(row => row.Id?.toLowerCase() === item.toLowerCase());
        },
        transcode(localId, item) {
            const root = '/videos/' + item.toLowerCase() + '/';
            let playback;
            const jsonHeaders = { 'Content-Type': 'application/json' };
            const validResource = target => {
                const path = target.pathname.toLowerCase();
                if (!path.startsWith(root)) return false;
                return /^(?:master|main)\.m3u8$|^hls1\/[a-z0-9_-]+\/[0-9]+\.(?:ts|mp4|m4s)$/i.test(path.slice(root.length));
            };
            async function control(path, body) {
                const result = await request(path, {
                    method: 'POST', headers: jsonHeaders, body: body ? JSON.stringify(body) : undefined,
                    signal: AbortSignal.timeout(2500),
                });
                await result.body?.cancel();
                if (!result.ok && result.status !== 404) throw new Error('Jellyfin playback control failed.');
            }
            return hlsSession({
                id: localId, base, request, token, headers: {}, validResource,
                async prepare(signal) {
                    const result = await json('/Items/' + item + '/PlaybackInfo', {
                        method: 'POST', signal, headers: jsonHeaders, body: JSON.stringify({
                            AutoOpenLiveStream: false,
                            EnableDirectPlay: false, EnableDirectStream: false, EnableTranscoding: true,
                            AllowVideoStreamCopy: false, AllowAudioStreamCopy: false, MaxStreamingBitrate: 2000000,
                            DeviceProfile: {
                                Name: 'ChannelCast VLC 720p', MaxStreamingBitrate: 2000000,
                                TranscodingProfiles: [{
                                    Container: 'ts', Type: 'Video', Protocol: 'hls',
                                    Context: 'Streaming', VideoCodec: 'h264', AudioCodec: 'aac',
                                    MaxAudioChannels: '2', MinSegments: 2, SegmentLength: 4,
                                }],
                                CodecProfiles: [{
                                    Type: 'Video', Codec: 'h264', Conditions: [
                                        { Condition: 'LessThanEqual', Property: 'Width', Value: '1280', IsRequired: true },
                                        { Condition: 'LessThanEqual', Property: 'Height', Value: '720', IsRequired: true },
                                    ],
                                }],
                            },
                        }),
                    });
                    const source = result.MediaSources?.find(row => id.test(row.Id) &&
                        row.SupportsTranscoding && row.TranscodingUrl && !row.RequiresOpening && !row.IsInfiniteStream);
                    if (result.ErrorCode || !source || !result.PlaySessionId) {
                        throw new Error('Jellyfin did not approve conversion.');
                    }
                    const target = new URL(source.TranscodingUrl, base);
                    if (target.origin !== base.origin || target.username || target.password ||
                        target.hash || !validResource(target) || !target.pathname.toLowerCase().endsWith('.m3u8')) {
                        throw new Error('Invalid Jellyfin transcode target.');
                    }
                    for (const key of Array.from(target.searchParams.keys())) {
                        if (key.toLowerCase() === 'api_key') target.searchParams.delete(key);
                    }
                    playback = { ItemId: item, MediaSourceId: source.Id, PlaySessionId: result.PlaySessionId };
                    return target.pathname + target.search;
                },
                pingProvider: () => control('/Sessions/Playing/Ping?playSessionId=' + encodeURIComponent(playback.PlaySessionId)),
                async stopProvider() {
                    try { await control('/Sessions/Playing/Stopped', playback); }
                    catch { await control('/Sessions/Playing/Stopped', playback); }
                },
            });
        },
        async original(item) {
            const query = new URLSearchParams({
                autoOpenLiveStream: 'false', enableDirectPlay: 'true',
                enableDirectStream: 'false', enableTranscoding: 'false',
            });
            const data = await json('/Items/' + item + '/PlaybackInfo?' + query, { method: 'POST' });
            const source = data.MediaSources?.find(row => row.SupportsDirectPlay && id.test(row.Id) &&
                row.Protocol === 'File' && !row.RequiresOpening && !row.IsInfiniteStream);
            if (!source || data.ErrorCode) return undefined;
            const stream = new URLSearchParams({ static: 'true', mediaSourceId: source.Id });
            if (data.PlaySessionId) stream.set('playSessionId', data.PlaySessionId);
            return '/Videos/' + item + '/stream?' + stream;
        },
    };
}

export function jellyfinResolution(streams) {
    const video = streams?.find(stream => stream.Type === 'Video');
    if (!video) return undefined;
    if (video.Width >= 3800 || video.Height >= 2160) return '4K';
    if (video.Width >= 1900 || video.Height >= 1080) return '1080p';
    if (video.Width >= 1250 || video.Height >= 720) return '720p';
    return video.Height >= 350 ? 'SD' : undefined;
}
