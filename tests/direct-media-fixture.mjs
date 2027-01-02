import { createServer } from 'node:http';
import { createReadStream } from 'node:fs';
import { open, readFile, stat } from 'node:fs/promises';
import { once } from 'node:events';
import { extname, join } from 'node:path';

async function loadFixtureMedia(file) {
    const { size } = await stat(file);
    if (!Number.isSafeInteger(size) || size <= 0) throw new Error('Invalid fixture media size.');
    const type = extname(file).toLowerCase() === '.mkv' ? 'video/x-matroska' : 'video/mp4';
    const bytes = size <= 32 * 1024 * 1024 ? await readFile(file) : null;
    return { file, size, type, bytes };
}

function sendFixtureMedia(response, content, start, end) {
    if (content.bytes) return response.end(content.bytes.subarray(start, end + 1));
    const stream = createReadStream(content.file, { start, end });
    response.once('close', () => stream.destroy());
    stream.once('error', error => response.destroy(error));
    return stream.pipe(response);
}

async function truncatedFixtureMedia(content, start, end) {
    const length = Math.min(4096, end - start + 1);
    if (content.bytes) return content.bytes.subarray(start, start + length);
    const source = await open(content.file, 'r');
    try {
        const bytes = Buffer.alloc(length);
        const { bytesRead } = await source.read(bytes, 0, length, start);
        return bytes.subarray(0, bytesRead);
    } finally {
        await source.close();
    }
}

const port = Number(process.env.JELLYCAST_DIRECT_FIXTURE_PORT ?? 38476);
const media = await loadFixtureMedia(process.argv[2] ?? 'builds/epg-back-long.mp4');
const alternateMedia = process.env.CHANNELCAST_FIXTURE_ALT_MEDIA
    ? await loadFixtureMedia(process.env.CHANNELCAST_FIXTURE_ALT_MEDIA) : null;
const audioHls = process.env.CHANCAST_AUDIO_HLS_FIXTURE;

async function serveFixtureAudioHls(response, name) {
    if (name === 'audio.m3u8') {
        const playlist = await readFile(join(audioHls, name));
        return response.writeHead(200, {'Content-Type':'application/vnd.apple.mpegurl'}).end(playlist);
    }
    const segment = await loadFixtureMedia(join(audioHls, name));
    response.writeHead(200, {'Content-Type':'video/mp2t', 'Content-Length':segment.size});
    return sendFixtureMedia(response, segment, 0, segment.size - 1);
}
const qualityProfile = process.env.CHANNELCAST_FIXTURE_MEDIA_PROFILE
    ? JSON.parse(await readFile(process.env.CHANNELCAST_FIXTURE_MEDIA_PROFILE, 'utf8')) : null;
const qualityStreams = qualityProfile
    ? (qualityProfile.streams ?? []).filter(stream => ['video','audio','subtitle'].includes(stream.codec_type)) : null;
const qualityVideo = qualityStreams?.find(stream => stream.codec_type === 'video');
if (qualityProfile && !qualityVideo?.codec_name) throw new Error('Missing video stream in fixture profile.');
const profileDurationMs = qualityProfile ? Math.round(1000 * Number(qualityProfile.format?.duration)) : 0;
const durationOverride = Number(process.env.CHANCAST_FIXTURE_MEDIA_DURATION_MS || profileDurationMs);
const qualityContainer = media.type === 'video/x-matroska' ? 'mkv' : 'mp4';
const streamTypes = { video:1, audio:2, subtitle:3 };
const plexQualityStreams = qualityStreams?.map(stream => ({
    streamType:streamTypes[stream.codec_type], id:10 + stream.index,
    codec:stream.codec_name === 'dts' ? 'dca' : stream.codec_name, channels:stream.channels,
    languageCode:stream.tags?.language, title:stream.tags?.title, selected:stream.disposition?.default,
    forced:stream.disposition?.forced,
}));
const jellyfinQualityStreams = qualityStreams?.map(stream => ({
    Type:{ video:'Video', audio:'Audio', subtitle:'Subtitle' }[stream.codec_type], Index:stream.index,
    Codec:stream.codec_name, Language:stream.tags?.language, DisplayTitle:stream.tags?.title,
    Channels:stream.channels, SampleRate:Number(stream.sample_rate) || undefined,
    Width:stream.width, Height:stream.height, IsDefault:stream.disposition?.default === 1, IsForced:stream.disposition?.forced === 1,
}));
if (!Number.isSafeInteger(durationOverride) || durationOverride < 0) throw new Error("Invalid fixture media duration.");
const poster = process.env.JELLYCAST_FIXTURE_POSTER ? await readFile(process.env.JELLYCAST_FIXTURE_POSTER) : null;
const episodeStill = process.env.JELLYCAST_FIXTURE_EPISODE_STILL
    ? await readFile(process.env.JELLYCAST_FIXTURE_EPISODE_STILL) : null;
const logo = process.env.JELLYCAST_FIXTURE_LOGO ? await readFile(process.env.JELLYCAST_FIXTURE_LOGO) : null;
const movieBackdrop = process.env.JELLYCAST_FIXTURE_MOVIE_BACKDROP ? await readFile(process.env.JELLYCAST_FIXTURE_MOVIE_BACKDROP) : null;
const seriesBackdrop = process.env.JELLYCAST_FIXTURE_SERIES_BACKDROP ? await readFile(process.env.JELLYCAST_FIXTURE_SERIES_BACKDROP) : null;
const id = number => number.toString(16).padStart(32,'0');
const user = id(90), tv = id(91), films = id(92), list = id(93);
const series = Array.from({ length:4 }, (_, i) => ({
    Id:id(100+i), Name:'Comedy series ' + (i+1), Type:'Series',
    Genres: ['Comedy'], ProductionYear: 1994, Studios: [{Name:'Fixture Network'}],
}));
const episodes = series.flatMap((show,i) => Array.from({length:process.env.CHANNELCAST_FIXTURE_UNEVEN ? 3 + i : 3}, (_,j) => ({
    Id:id(200+i*10+j), Name:'Episode ' + (j+1), Type:'Episode', SeriesId:show.Id, SeriesName:show.Name,
    ParentIndexNumber:i === 0 && j === 2 ? 2 : 1,
    IndexNumber:i === 0 && j === 2 ? 1 : j+1, RunTimeTicks:(durationOverride || 600_000) * 10000,
    DateCreated:new Date(Date.now() - (i === 0 && j === 0 ? 1 : 120) * 86400000).toISOString(),
})));
const movies = Array.from({length:process.env.JELLYCAST_FIXTURE_GRID ? 48 : 10},(_,i) => ({
    Id:id(300+i), Name:'Action film ' + (i+1), ProductionYear:1994+i%10, Type:'Movie', Genres:i === 0 ? ['Action','Indie'] : ['Action'], RunTimeTicks:(durationOverride || 1_800_000) * 10000,
    DateCreated:new Date(Date.now() - (i === 0 ? 1 : 120) * 86400000).toISOString(),
    ProviderIds:{Tmdb:String(1000+i)}, SortBitrate:(i * 13 % 49) * 1000, SortCritic:(i * 17 % 49),
}));
const token = 'fixture-jellyfin-viewer-token';
let testPosterRevision = 0;
let playlistFixtureCreated = false;
let playlistFixtureSequence = 0;
const playlistFixtureEntries = [];
const fixturePerson = { Id:id(500), Name:'Fixture Actor', Role:'Lead', Type:'Actor', PrimaryImageTag:'fixture-person' };
const fixtureDirector = { Id:id(501), Name:'Fixture Director', Type:'Director', PrimaryImageTag:'fixture-director' };
const fixtureWriters = process.env.JELLYCAST_FIXTURE_LARGE_CREW ? Array.from({length:120}, (_, i) => ({
    id:600+i, tag:"Crew member " + (i+1) + (i%2 ? " with a longer name" : ""), role:"Writer", thumb:"/library/metadata/" + (600+i) + "/thumb"
})) : [];
const plexDirector = { id:501, tag:'Fixture Director', thumb:'/library/metadata/501/thumb' };
const plexReviews = [{image:'imdb://image.rating',value:8.2},{image:'rottentomatoes://image.rating.ripe',type:'critic',value:9.3},{image:'rottentomatoes://image.rating.upright',type:'audience',value:8.8}];
const plexPerson = { id:500, tag:'Fixture Actor', role:'Lead', thumb:'/library/metadata/500/thumb' };
const plexId = value => Number.parseInt(value,16).toString();
const plexRows = rows => rows.map(row => ({
    ratingKey:plexId(row.Id), title:row.Name, type:row.Type === "Series" ? "show" : row.Type.toLowerCase(), duration:(row.RunTimeTicks ?? 0)/10000,
    grandparentRatingKey:row.SeriesId && plexId(row.SeriesId), grandparentTitle:row.SeriesName,
    parentIndex:row.ParentIndexNumber, index:row.IndexNumber, year:row.ProductionYear,
    Genre:(row.Genres ?? []).map(tag => ({tag})), network:row.Studios?.[0]?.Name,
    addedAt:row.DateCreated ? Math.floor(Date.parse(row.DateCreated) / 1000) : undefined,
    studio:row.Type === "Movie" ? "Fixture Studio" : undefined,
    Guid:row.ProviderIds ? [{id:"tmdb://"+row.ProviderIds.Tmdb}] : undefined,
}));
const catalogue = { Series: series, Episode: episodes, Movie: movies,
    'Playlist,BoxSet': [{Id:list,Name:'Friday Night Films',Type:'Playlist'}] };
const machine = process.env.JELLYCAST_FIXTURE_PLEX_MACHINE ?? 'fixture-plex';
if (!/^[a-z0-9-]+$/.test(machine)) throw new Error("Invalid fixture machine ID.");
const plexServerToken = process.env.JELLYCAST_FIXTURE_PLEX_TOKEN ?? "fixture-plex-server";
if (!/^[a-z0-9-]+$/.test(plexServerToken)) throw new Error("Invalid fixture Plex token.");
const events = [];
let scanFault = '';
const shortPage = process.env.CHANNELCAST_FIXTURE_SHORT_PAGES ? 4 : Infinity;
const failAfterMs = Number(process.env.CHANNELCAST_FIXTURE_MEDIA_503_AFTER_MS || 0);
const mediaLatencyMs = Number(process.env.CHANNELCAST_FIXTURE_MEDIA_LATENCY_MS || 0);
if (!Number.isInteger(mediaLatencyMs) || mediaLatencyMs < 0 || mediaLatencyMs > 5000)
    throw new Error('Fixture media latency must be between 0 and 5000 ms.');
let firstPlexMedia;
let mediaFailureSent = false;
let mediaFault = '';
let missingPlexParts = new Set();
const mediaSockets = new Set();
const plexWatched = new Map();
const jellyfinWatched = new Map();
const watchedDelay = Number(process.env.CHANNELCAST_FIXTURE_WATCH_DELAY_MS || 0);
const retryHeaders = process.env.CHANNELCAST_FIXTURE_NO_RETRY_AFTER === '1' ? {} : { 'Retry-After': '2' };
const server = createServer(async (req,res) => {
    const url = new URL(req.url,'http://localhost');
    const json = (status,data) => res.writeHead(status, {'Content-Type':'application/json'}).end(JSON.stringify(data));
    if (url.pathname === '/events') return json(200,events);
    if (url.pathname === '/fixture-missing-plex-parts' && req.method === 'POST') {
        const parts = url.searchParams.get('parts') || '';
        if (parts && !/^\d{1,12}(,\d{1,12}){0,19}$/.test(parts)) return json(400, {});
        missingPlexParts = new Set(parts ? parts.split(',') : []);
        return json(200, { count:missingPlexParts.size });
    }
    if (url.pathname === '/fixture-media-fault' && req.method === 'POST') {
        const mode = url.searchParams.get('mode') ?? '';
        if (mode === 'close') {
            for (const socket of mediaSockets) socket.destroy();
        } else if (['', 'unavailable', '502', '503', '504', 'persistent-502', 'persistent-503', 'persistent-504', 'interrupt', 'socket-timeout', 'session-timeout'].includes(mode)) {
            mediaFault = mode;
        } else {
            return json(400, {});
        }
        return json(200, { mode });
    }
    if (url.pathname === '/fixture-scan-fault' && req.method === 'POST') {
        scanFault = url.searchParams.get('mode');
        return json(200,{ok:true});
    }
    function backdrop(image, kind) {
        if (!image) return json(404,{});
        events.push('backdrop-' + kind);
        return res.writeHead(200, {'Content-Type':'image/png'}).end(image);
    }
    if (url.pathname === '/v1/trending-films' && process.env.JELLYCAST_FIXTURE_TRENDING) {
        if (req.headers.authorization || req.headers['x-plex-token']) return json(400,{});
        return json(200,{refreshedAt:Date.now(),tmdbIds:[1024,1000,1003]});
    }
    const plex = req.headers['x-plex-client-identifier'];
    if (url.pathname === '/identity') {
        events.push(req.headers['x-plex-token'] ? 'plex-identity-with-token' : 'plex-identity');
        return res.writeHead(200, {'Content-Type':'application/xml'}).end('<MediaContainer machineIdentifier="' + machine + '"/>');
    }
    if (plex) {
        const container = value => json(200,{MediaContainer:value});
        if (process.env.CHANNELCAST_PLEX_HOME_FIXTURE && url.pathname === '/library/all' && url.searchParams.has('guid')) {
            if (req.headers['x-plex-token'] !== plexServerToken) return json(401,{});
            const guid = url.searchParams.get('guid');
            const key = 'plex://movie/' + '1'.padStart(24,'0');
            return container({Metadata:guid === key ? [{...plexRows(movies.slice(0,1))[0],guid:key}] : []});
        }
        if (url.pathname === '/library/all') {
            if (url.searchParams.get('director') === '500' && url.searchParams.get('type') === '1')
                return container({Metadata:plexRows(movies.slice(0,1)).map(item => ({...item,Director:[plexPerson]}))});
            const matching = url.searchParams.get('actor') === '500'
                ? url.searchParams.get('type') === '1' ? movies.slice(0,1) : series.slice(0,1) : [];
            return container({Metadata:plexRows(matching).map(item => ({...item,Role:[plexPerson]}))});
        }
        if (/^\/library\/metadata\/[0-9]+\/similar$/.test(url.pathname))
            return container({Metadata:plexRows(movies.slice(1,3))});
        if (url.pathname === '/api/v2/pins' && req.method === 'POST') return json(201,{id:215,code:'A2F4'});
        if (url.pathname === '/api/v2/pins/215') return json(200,{authToken:'fixture-plex-account'});
        const access = req.headers['x-plex-token'];
        if (process.env.CHANNELCAST_PLEX_HOME_FIXTURE && url.pathname === '/api/home/users') {
            if (!['fixture-plex-account', 'fixture-plex-managed'].includes(access)) return json(401,{});
            return res.writeHead(200, {'Content-Type':'application/xml'}).end(
                '<MediaContainer><User id="34" title="Fixture owner" protected="0" restricted="0"/>' +
                '<User id="35" title="Fixture child" protected="1" restricted="1" thumb="https://avatars.plex.tv/fixture.png"/>' +
                '<User id="36" title="Fixture guest" protected="0" restricted="1" thumb="http://invalid.test/avatar"/></MediaContainer>');
        }
        if (process.env.CHANNELCAST_PLEX_HOME_FIXTURE && /^\/api\/home\/users\/(34|35)\/switch$/.test(url.pathname)) {
            if (req.method !== 'POST' || !['fixture-plex-account','fixture-plex-managed'].includes(access))
                return json(401,{});
            const child = url.pathname.includes('/35/');
            if (child && url.searchParams.get('pin') !== '1234') return json(403,{});
            return res.writeHead(200, {'Content-Type':'application/xml'}).end(
                '<user authenticationToken="' + (child ? 'fixture-plex-managed' : 'fixture-plex-account') + '"/>');
        }
        if (process.env.CHANNELCAST_PLEX_HOME_FIXTURE && url.pathname === '/api/v2/user' &&
            access === 'fixture-plex-managed') return json(200,{id:35});
        if (process.env.CHANNELCAST_PLEX_HOME_FIXTURE && url.pathname === '/api/v2/resources' &&
            access === 'fixture-plex-managed') return json(200,[{name:'Fixture Plex',provides:'server',clientIdentifier:machine,
                accessToken:plexServerToken,connections:[{local:true,uri:'http://127.0.0.1:'+port}]}]);
        if (process.env.CHANNELCAST_PLEX_HOME_FIXTURE && url.pathname === '/library/sections/watchlist/all') {
            if (access !== 'fixture-plex-account') return json(401,{});
            const offset = Number(url.searchParams.get('X-Plex-Container-Start') ?? 0);
            const limit = Number(url.searchParams.get('X-Plex-Container-Size') ?? 12);
            const entries = Array.from({length:25}, (_, n) => ({type:'movie', title:'Fixture Watchlist ' + n,
                ratingKey:(n + 1).toString(16).padStart(24,'0')}));
            return container({Metadata:entries.slice(offset,offset + limit),totalSize:entries.length});
        }
        if (url.pathname === '/api/v2/user') {
            const accepted = access === 'fixture-plex-account' && !process.env.JELLYCAST_FIXTURE_PLEX_REVOKED;
            events.push(accepted ? 'plex-account-validated' : 'plex-account-rejected');
            return accepted ? json(200,{id:34}) : json(401,{});
        }
        if (url.pathname === '/api/v2/resources' && access === 'fixture-plex-account' && process.env.JELLYCAST_FIXTURE_PLEX_FALLBACK)
            return json(200,[{name:'Fixture Plex',provides:'server',clientIdentifier:machine,owned:false,
                accessToken:plexServerToken,connections:[
                    {local:true,protocol:'https',uri:'https://plex-fixture.invalid:'+port,address:'10.0.2.2'},
                    {local:false,protocol:'http',uri:'http://example.com:32400'}
                ]}]);
        if (url.pathname === '/api/v2/resources' && access === 'fixture-plex-account' && process.env.JELLYCAST_FIXTURE_PLEX_XML) {
            events.push('plex-xml-resources');
            return res.writeHead(200, {'Content-Type':'application/xml'}).end(
                '<MediaContainer><Device name="Fixture Plex" provides="server" clientIdentifier="' + machine +
                '" accessToken="' + plexServerToken + '"><Connection local="1" protocol="http" uri="http://127.0.0.1:' +
                port + '"/></Device></MediaContainer>');
        }
        if (url.pathname === '/api/v2/resources' && access === 'fixture-plex-account')
            return json(200,[{name:'Fixture Plex',provides:'server',clientIdentifier:machine,
                accessToken:plexServerToken,connections:process.env.JELLYCAST_FIXTURE_PLEX_MANUAL ?
                    [null,{local:false,uri:'http://example.com:32400'}] : [{local:true,uri:'http://127.0.0.1:'+port}]}]);
        if (access !== plexServerToken) return json(401,{});
        if (url.pathname === '/photo/:/transcode' && /\/art(?:\/|$)/.test(url.searchParams.get('url') ?? '')) {
            const key = url.searchParams.get('url').split('/')[3];
            return Number(key) >= 300 ? backdrop(movieBackdrop, 'movie') : backdrop(seriesBackdrop, 'series');
        }
        if (logo && url.pathname === '/photo/:/transcode' && /\/clearLogo\//.test(url.searchParams.get('url') ?? '')) {
            events.push('hero-clearlogo');
            return res.writeHead(200, {'Content-Type':'image/png'}).end(logo);
        }
        if (url.pathname === '/library/metadata/99999') {
            testPosterRevision++;
            return container({Metadata:[{ratingKey:'99999',type:'movie',title:'Artwork revision fixture',
                thumb:'/library/metadata/99999/thumb/' + testPosterRevision}]});
        }
        if (poster && url.pathname === '/photo/:/transcode') {
            const revised = /^\/library\/metadata\/99999\/thumb\/(\d+)\?channelcastArtworkDay=\d+$/.exec(url.searchParams.get('url') ?? '');
            if (revised) events.push('poster-revision:' + revised[1]);
            const key = Number((url.searchParams.get('url') ?? '').split('/')[3]);
            events.push('poster-' + (key < 200 ? 'series' : key < 300 ? 'episode' : 'movie'));
            return res.writeHead(200, {'Content-Type':'image/png'}).end(key >= 200 && key < 300 && episodeStill ? episodeStill : poster);
        }
        if (url.pathname === '/library/sections') {
            events.push('plex-libraries');
            if (process.env.JELLYCAST_FIXTURE_LIBRARY_DELAY)
                await new Promise(resolve => setTimeout(resolve, Number(process.env.JELLYCAST_FIXTURE_LIBRARY_DELAY)));
            if (process.env.JELLYCAST_FIXTURE_PLEX_XML) {
                const sections = process.env.JELLYCAST_FIXTURE_EMPTY_LIBRARIES ? '' :
                    '<Directory key="' + plexId(tv) + '" title="TV Programmes" type="show"/>' +
                    '<Directory key="' + plexId(films) + '" title="Films &amp; Cinema" type="movie"/>' +
                    (process.env.JELLYCAST_FIXTURE_LARGE_SELECTION ? Array.from({length:1000}, (_, i) =>
                        '<Directory key="' + (1000 + i) + '" title="Fixture library ' + (i + 1) + '" type="movie"/>').join('') : '');
                return res.writeHead(200, {'Content-Type':'application/xml'}).end('<MediaContainer>' + sections + '</MediaContainer>');
            }
            return container({Directory:[
            {key:plexId(tv),title:'TV Programmes',type:'show'},{key:plexId(films),title:'Films',type:'movie'},
            ]});
        }
        if (url.pathname.endsWith('/all')) {
            events.push('plex-scan');
            if (scanFault === 'empty') return container({Metadata:[],totalSize:0});
            if (scanFault === 'unauthorised') return json(401,{});
            if (scanFault === 'temporary') { scanFault = ''; return json(503,{}); }
            if (scanFault === 'delay') {
                events.push('scan-delayed');
                await new Promise(resolve => setTimeout(resolve, 12000));
            }
            if (process.env.JELLYCAST_FIXTURE_SCAN_DELAY) {
                await new Promise(resolve => setTimeout(resolve, Number(process.env.JELLYCAST_FIXTURE_SCAN_DELAY)));
            }
            const type = url.searchParams.get('type');
            const sourceRows = type === '1' ? movies : type === '2' ? series : episodes;
            const order = url.searchParams.get('sort');
            const sort = order?.split(':')[0];
            const rows = process.env.CHANNELCAST_SORT_FIXTURE && ['titleSort', 'media.bitrate', 'criticRating'].includes(sort)
                ? sourceRows.slice().sort((a,b) => (order.endsWith(':desc') ? -1 : 1) *
                    (sort === 'media.bitrate' ? a.SortBitrate - b.SortBitrate : sort === 'criticRating' ? a.SortCritic - b.SortCritic : a.Name.localeCompare(b.Name)))
                : sourceRows;
            const offset = Number(url.searchParams.get('X-Plex-Container-Start') ?? 0);
            const limit = Number(url.searchParams.get('X-Plex-Container-Size') ?? rows.length);
            return container({Metadata:plexRows(rows.slice(offset,offset+Math.min(limit,shortPage))),totalSize:rows.length});
        }
        if (process.env.CHANNELCAST_SORT_FIXTURE && url.pathname === '/library/sections/' + plexId(films) &&
            url.searchParams.get('includeMeta') === '1') {
            return container({Meta:{Type:[{type:'movie',Sort:[{key:'titleSort',title:'Title'},
                {key:'criticRating:desc',title:'Critic rating'}, {key:'media.bitrate:asc',title:'Bitrate'}, {key:'originallyAvailableAt:desc',title:'Release date'}, {key:'random:desc',title:'Random'}]}]}});
        }
        if (url.pathname === '/library/sections/'+plexId(films)+'/collections')
            return container({Metadata:[{ratingKey:'95',title:'Fixture Collection',type:'collection'}]});
        if (url.pathname.endsWith('/collections')) return container({Metadata:[]});
        if (url.pathname === '/library/metadata/95/children') return container({Metadata:plexRows(movies.slice(0,1))});
        if (url.pathname === '/playlists') events.push('plex-discover-playlists');
        if (url.pathname === '/playlists') return container({Metadata:[
            {ratingKey:'96',title:'Short Playlist',playlistType:'video'},
            {ratingKey:plexId(list),title:'Friday Night Films',playlistType:'video'},
            {ratingKey:'94',title:'Music only',playlistType:'audio'},
        ]});
        if (url.pathname === '/playlists/96/items' && req.method === 'PUT') {
            const valid = req.headers['x-plex-token'] === 'fixture-plex-server' &&
                url.searchParams.get('uri') === 'server://' + machine + '/com.plexapp.plugins.library/library/metadata/300';
            return json(valid ? 200 : 400, {});
        }
        if (url.pathname === '/playlists/96/items') return container({Metadata:plexRows(movies.slice(0,1))});
        if (url.pathname === '/playlists/'+plexId(list)+'/items') return container({Metadata:plexRows(movies.slice(0,4))});
        if (url.pathname === '/hubs/search') {
            const query = (url.searchParams.get('query') ?? '').toLowerCase();
            const limit = Number(url.searchParams.get('limit') ?? 24);
            return container({Hub: [['movie', movies], ['show', series], ['episode', episodes]]
                .map(([type, rows]) => ({type, Metadata: plexRows(rows
                    .filter(row => row.Name.toLowerCase().includes(query)).slice(0, limit))}))});
        }
        if (url.pathname === '/hubs/sections/' + plexId(tv)) {
            events.push('plex-tv-library-recommendations');
            return container({Hub:[
                {title:'Recently Added TV', Metadata:plexRows(series)},
                {title:'Recommended TV', Metadata:plexRows(series.slice(1))},
            ]});
        }
        if (url.pathname === '/hubs/sections/' + plexId(films)) {
            events.push('plex-film-library-recommendations');
            return container({Hub:[
                {title:'Recently Released Movies', Metadata:plexRows(movies.slice(0, 5))},
                {title:'Recently Added Movies', Metadata:plexRows(movies.slice(0,10))},
            ]});
        }
        const filmPicks = process.env.CHANNELCAST_FIXTURE_CAROUSEL ? plexRows(movies) : [];
        if (url.pathname === '/hubs/fixture/film-picks') {
            const start = Number(url.searchParams.get('X-Plex-Container-Start') ?? 0);
            const size = Number(url.searchParams.get('X-Plex-Container-Size') ?? 24);
            return container({Metadata:filmPicks.slice(start, start + size), totalSize:filmPicks.length});
        }
        if (url.pathname === '/hubs/promoted') {
            return container({Hub:[
                {title:'Continue Watching', promoted:true, Metadata:[{...plexRows([episodes[1]])[0], viewOffset:45000}]},
                filmPicks.length ? {title:'Plex Film Picks', promoted:true, hubKey:'/hubs/fixture/film-picks',
                    more:true, Metadata:filmPicks.slice(0, 8)} :
                    {title:'Plex Film Picks', promoted:true, hubKey:'/library/metadata/' + plexId(movies[0].Id)},
                {title:'Hidden on Plex', promoted:false, Metadata:plexRows(movies.slice(1, 2))},
            ]});
        }
        if (url.pathname === '/library/onDeck') {
            return container({Metadata:plexRows([episodes[0], episodes.find(item => item.SeriesId === series[1].Id)])});
        }
        const leaves = /^\/library\/metadata\/([0-9]+)\/allLeaves$/.exec(url.pathname);
        if (leaves) {
            const rows = episodes.filter(item => plexId(item.SeriesId) === leaves[1]);
            const entries = plexRows(rows).map(row => ({...row, viewCount:plexWatched.get(row.ratingKey) ? 1 : 0}));
            if (process.env.CHANNELCAST_FIXTURE_CAROUSEL && leaves[1] === plexId(series[0].Id)) {
                entries.push({...entries[0], ratingKey:'5000', parentIndex:2});
            }
            return container({Metadata:entries, totalSize:entries.length});
        }
        if (url.pathname === '/library/metadata/300/extras')
            return container({Metadata:[{ratingKey:'301', type:'clip', extraType:1, title:'Fixture trailer', duration:20000}]});
        if (url.pathname === '/library/people/000000000000000000000501/media')
            return container({Metadata:[{ratingKey:'406',title:'The Rehearsal',type:'show'}]});
        if (url.pathname === '/library/people/501' || url.pathname === '/library/people/000000000000000000000501')
            return container({Directory:[{id:501,tagKey:'000000000000000000000501',tag:'Nathan Fielder',
                summary:'Canadian comedian and creator of The Rehearsal and Nathan for You.',
                bornAt:'1983-05-12',birthPlace:'Vancouver, British Columbia, Canada'}]});
        if (url.pathname.startsWith('/library/metadata/')) {
            const item = [...series,...episodes,...movies].find(row => plexId(row.Id) === url.pathname.split('/').at(-1));
            if (!item) return json(404,{});
            const row = plexRows([item])[0];
            const markers = url.searchParams.get('includeMarkers') === '1' ? [
                {type:'intro',startTimeOffset:1000,endTimeOffset:5000},
                {type:'credits',startTimeOffset:20000,endTimeOffset:25000},
                {type:'intro',startTimeOffset:9000,endTimeOffset:8000},
            ] : undefined;
            return container({Metadata:[{...row, viewCount:plexWatched.get(row.ratingKey) ? 1 : 0, summary:'Synthetic Plex fixture programme.',Role:[plexPerson],Director:[plexDirector],Writer:fixtureWriters,Rating:plexReviews,Marker:markers,
                Chapter:url.searchParams.get("includeChapters") === "1" ? [
                    {tag:"Second",startTimeOffset:10000},{tag:"Opening",startTimeOffset:0},{tag:"Invalid",startTimeOffset:-1},
                ] : undefined,
                Image:logo ? [{type:'clearLogo',url:'/library/metadata/'+row.ratingKey+'/clearLogo/1'}] : [],
                art:item.Type === 'Movie' && movieBackdrop ? '/library/metadata/'+row.ratingKey+'/art/1' :
                    item.Type === 'Series' && seriesBackdrop ? '/library/metadata/'+row.ratingKey+'/art/1' : undefined,
                Media:[{videoCodec:qualityVideo?.codec_name ?? 'h264', container:qualityProfile ? qualityContainer : undefined,
                    width:qualityVideo?.width, height:qualityVideo?.height,
                    Part:[{key:'/library/parts/'+plexId(item.Id)+'/1/sample.'+qualityContainer, Stream:plexQualityStreams ?? [
                    {streamType:1, id:10, codec:'h264'},
                    {streamType:2, id:11, codec:'dca', languageCode:'eng', channels:6, selected:1},
                    {streamType:2, id:14, codec:'dca', languageCode:'eng', channels:6, title:'Commentary'},
                    {streamType:2, id:12, codec:'aac', languageCode:'fra', channels:2},
                    {streamType:3, id:13, languageCode:'eng', displayTitle:'English subtitles'},
                ]}]}]}]});
        }
        if (url.pathname === '/video/:/transcode/universal/decision' && url.searchParams.get('directStream') === '1') {
            const valid = url.searchParams.get('audioStreamID') === '11' &&
                url.searchParams.get('directStream') === '1' && url.searchParams.get('directStreamAudio') === '0';
            if (!valid) return json(400,{});
            const videoDecision = url.searchParams.get('path') === '/library/metadata/301' ? 'transcode' : 'copy';
            return container({Metadata:[{Media:[{Part:[{Stream:[
                {streamType:1, id:10, decision:videoDecision}, {streamType:2, id:11, decision:'transcode'},
            ]}]}]}]});
        }
        if (url.pathname === '/video/:/transcode/universal/decision') {
            events.push('quality:' + url.searchParams.get('videoResolution') + ':' + url.searchParams.get('maxVideoBitrate'));
            return container({Metadata:[]});
        }
        if (url.pathname === '/video/:/transcode/universal/ping') {
            events.push('plex-transcode-ping');
            return res.writeHead(204).end();
        }
        if (url.pathname === '/video/:/transcode/universal/stop') {
            events.push('plex-transcode-stop');
            return res.writeHead(204).end();
        }
        if (audioHls && url.pathname.startsWith('/video/:/transcode/universal/')) {
            const name = url.pathname.split('/').at(-1);
            if (name === 'start.m3u8' && url.searchParams.get('audioStreamID') === '11') {
                events.push('plex-audio-only-manifest');
                return serveFixtureAudioHls(res, 'audio.m3u8');
            }
            if (/^audio-\d{2,6}\.ts$/.test(name)) return serveFixtureAudioHls(res, name);
        }
        if (req.method === 'PUT' && (url.pathname === '/:/scrobble' || url.pathname === '/:/unscrobble')) {
            const item = url.searchParams.get('key');
            const watched = url.pathname === '/:/scrobble';
            if (watchedDelay) {
                events.push('watched-pending:plex:' + item);
                await new Promise(resolve => setTimeout(resolve, watchedDelay));
            }
            plexWatched.set(item, watched);
            events.push('plex-watched:' + item + ':' + watched);
            return res.writeHead(200, {'Content-Type':'application/json'}).end('{}');
        }
        if (url.pathname === '/:/timeline' && req.method === 'POST') {
            events.push('plex-timeline:' + url.searchParams.get('state') + ':' + url.searchParams.get('time'));
            return res.writeHead(204).end();
        }
        if (!url.pathname.startsWith('/library/parts/')) return json(404,{});
    }
    if (url.pathname === '/System/Info/Public') return json(200,{ServerName:'Fixture Jellyfin'});
    if (url.pathname === '/QuickConnect/Initiate') return json(200,{Code:'123456',Secret:'fixture-quick-connect'});
    if (url.pathname === '/QuickConnect/Connect' && url.searchParams.get('secret') === 'fixture-quick-connect')
        return json(200,{Authenticated:true});
    if (url.pathname === '/Users/AuthenticateWithQuickConnect' && req.method === 'POST') {
        let payload='';
        for await (const chunk of req) payload += chunk;
        return JSON.parse(payload).Secret === 'fixture-quick-connect' ?
            json(200,{AccessToken:token,User:{Id:user}}) : json(401,{});
    }
    if (url.pathname === '/Users/AuthenticateByName' && req.method === 'POST') {
        let payload='';
        for await (const chunk of req) payload += chunk;
        const credentials=JSON.parse(payload);
        return credentials.Username === 'fixture-user' && credentials.Pw === 'fixture-password' ?
            json(200,{AccessToken:token,User:{Id:user}}) : json(401,{});
    }
    if (url.pathname === '/Users/Me') {
        if (req.headers.authorization?.includes('Token="fixture-jellyfin-second-token"')) {
            events.push('jellyfin-profile-verified');
            return json(200,{Id:id(91),Name:'Fixture second Jellyfin user'});
        }
        if (req.headers.authorization?.includes('Token="' + token + '"'))
            return json(200,{Id:user,Name:'Fixture Jellyfin user'});
        events.push('jellyfin-profile-expired');
        return json(401,{});
    }
    if (!plex && !req.headers.authorization?.includes('Token="' + token + '"')) return json(401,{});
    if (audioHls && !plex && /^\/Videos\/[a-f0-9]{32}\//.test(url.pathname)) {
        const name = url.pathname.split('/').at(-1);
        if (name === 'master.m3u8' && url.searchParams.get('VideoCodec') === 'copy' &&
            url.searchParams.get('AudioCodec') === 'aac') {
            events.push('jellyfin-audio-only-manifest');
            return serveFixtureAudioHls(res, 'audio.m3u8');
        }
        if (/^audio-\d{2,6}\.ts$/.test(name)) return serveFixtureAudioHls(res, name);
    }
    const played = /^\/UserPlayedItems\/([a-f0-9]{32})$/.exec(url.pathname);
    if (played && url.searchParams.get('userId') === user && ['POST', 'DELETE'].includes(req.method)) {
        if (watchedDelay) {
            events.push('watched-pending:jellyfin:' + played[1]);
            await new Promise(resolve => setTimeout(resolve, watchedDelay));
        }
        jellyfinWatched.set(played[1], req.method === 'POST');
        events.push('jellyfin-watched:' + played[1] + ':' + (req.method === 'POST'));
        return json(200,{Played:req.method === 'POST'});
    }
    if (url.pathname === '/UserItems/Resume') {
        return json(200,{Items:[{...episodes[1],UserData:{PlaybackPositionTicks:450000000}}]});
    }
    if (url.pathname === '/Shows/NextUp' && url.searchParams.get('userId') === user) {
        return json(200,{Items:[episodes[0], episodes.find(item => item.SeriesId === series[1].Id)]});
    }
    if (logo && /^\/Items\/[^/]+\/Images\/Logo$/.test(url.pathname))
        return res.writeHead(200, {'Content-Type':'image/png'}).end(logo);
    if (url.pathname.startsWith('/Sessions/Playing') && req.method === 'POST') {
        let payload = '';
        for await (const chunk of req) payload += chunk;
        const state = JSON.parse(payload);
        events.push('jellyfin-session:' + (url.pathname.split('/')[3] ?? 'Start') + ':' + state.PositionTicks);
        return res.writeHead(204).end();
    }
    const imageMatch = /^\/Items\/([a-f0-9]{32})\/Images\/Backdrop\/0$/.exec(url.pathname);
    if (imageMatch) return movies.some(item => item.Id === imageMatch[1]) ? backdrop(movieBackdrop, 'movie') : backdrop(seriesBackdrop, 'series');
    if (poster && /^\/Items\/[^/]+\/Images\/Primary$/.test(url.pathname)) {
        const key = Number.parseInt(url.pathname.split('/')[2], 16);
        events.push('poster-' + (key < 200 ? 'series' : key < 300 ? 'episode' : 'movie'));
        return res.writeHead(200, {'Content-Type':'image/png'}).end(key >= 200 && key < 300 && episodeStill ? episodeStill : poster);
    }
    if (url.pathname === '/UserViews') return json(200,{Items:[
        {Id:tv,Name:'TV Programmes',CollectionType:'tvshows'},{Id:films,Name:'Films',CollectionType:'movies'},
    ]});
    if (process.env.CHANNELCAST_SORT_FIXTURE && url.pathname === '/Items' && url.searchParams.has('sortBy')) {
        if (url.searchParams.get('parentId') !== films || url.searchParams.get('userId') !== user ||
            url.searchParams.get('includeItemTypes') !== 'Movie') return json(400,{});
        const sort = url.searchParams.get('sortBy');
        if (!['SortName', 'VideoBitRate,SortName', 'CriticRating,SortName'].includes(sort)) return json(400,{});
        const direction = url.searchParams.get('sortOrder') === 'Descending' ? -1 : 1;
        const rows = movies.slice().sort((a,b) => direction * (sort.startsWith('VideoBitRate') ? a.SortBitrate - b.SortBitrate :
            sort.startsWith('CriticRating') ? a.SortCritic - b.SortCritic : a.Name.localeCompare(b.Name)));
        const offset = Number(url.searchParams.get('startIndex') ?? 0), limit = Number(url.searchParams.get('limit') ?? 36);
        return json(200,{Items:rows.slice(offset, offset + limit), TotalRecordCount:rows.length});
    }
    if (url.pathname === '/Items' && url.searchParams.has('searchTerm')) {
        if (url.searchParams.get('userId') !== user) return json(403,{});
        const query = url.searchParams.get('searchTerm').toLowerCase();
        const rows = [...movies, ...series, ...episodes].filter(row => row.Name.toLowerCase().includes(query));
        const offset = Number(url.searchParams.get('startIndex') ?? 0);
        const limit = Number(url.searchParams.get('limit') ?? 24);
        return json(200, {Items: rows.slice(offset, offset + limit), TotalRecordCount: rows.length});
    }
    if (url.pathname === '/Items') {
        if (url.searchParams.get('personIds') === fixturePerson.Id && url.searchParams.get('userId') === user)
            return json(200,{Items:[{...movies[0],People:[fixturePerson,{...fixturePerson,Type:'Director'}]},
                {...series[0],People:[fixturePerson]}],TotalRecordCount:2});
        events.push('scan');
        if (scanFault === 'empty') return json(200,{Items:[],TotalRecordCount:0});
        if (scanFault === 'unauthorised') return json(401,{});
        if (scanFault === 'temporary') { scanFault = ''; return json(503,{}); }
        if (scanFault === 'delay') {
            events.push('scan-delayed');
            await new Promise(resolve => setTimeout(resolve, 12000));
        }
        const types = url.searchParams.get('includeItemTypes');
        if (/Playlist|BoxSet/.test(types ?? '')) events.push('jellyfin-discover-' + types);
        const all = types === 'Playlist' && playlistFixtureCreated
            ? [{Id:id(940), Name:'Watchlist', Type:'Playlist', MediaType:'Video'}]
            : types === 'Playlist' ? catalogue['Playlist,BoxSet'].filter(item => item.Type === 'Playlist') :
            types === 'BoxSet' ? catalogue['Playlist,BoxSet'].filter(item => item.Type === 'BoxSet') : catalogue[types] ?? [];
        const offset=Number(url.searchParams.get('startIndex'));
        const limit=Number(url.searchParams.get('limit'));
        return json(200,{Items:all.slice(offset,offset+Math.min(limit,shortPage)),TotalRecordCount:all.length});
    }
    if (url.pathname === '/Users/' + user + '/Items/' + movies[0].Id && url.searchParams.get('Fields') === 'Chapters')
        return json(200,{Chapters:[{Name:'Second',StartPositionTicks:100000000},{Name:'Opening',StartPositionTicks:0},
            {Name:'Invalid',StartPositionTicks:-1}]});
    if (url.pathname === '/Persons/' + fixturePerson.Id)
        return json(200,{...fixturePerson,Overview:'Biography from the fixture media server.'});
    if (/^\/MediaSegments\/[a-f0-9]{32}$/.test(url.pathname))
        return json(200,{Items:[
            {Type:'Intro',StartTicks:10000000,EndTicks:50000000},
            {Type:'Outro',StartTicks:200000000,EndTicks:250000000},
            {Type:'Intro',StartTicks:90000000,EndTicks:80000000},
        ]});
    if (/^\/Items\/[a-f0-9]{32}\/Similar$/.test(url.pathname))
        return json(200,{Items:movies.slice(1,3)});
    if (url.pathname === '/Items/' + movies[0].Id + '/LocalTrailers')
        return json(200,[{Id:movies[1].Id, Name:'Fixture trailer', RunTimeTicks:200000000}]);
    if (process.env.CHANNELCAST_JELLYFIN_WATCHLIST_FIXTURE) {
        const watchlist = id(940);
        if (url.pathname === '/Playlists' && req.method === 'POST') {
            let body = '';
            for await (const chunk of req) body += chunk;
            const value = JSON.parse(body);
            if (value.Name !== 'Watchlist' || value.UserId !== user || value.MediaType !== 'Video' ||
                value.IsPublic !== false) return json(400, {});
            if (playlistFixtureCreated) return json(409, {});
            playlistFixtureCreated = true;
            return json(200, {Id:watchlist});
        }
        if (url.pathname === '/Playlists/' + watchlist + '/Items' && playlistFixtureCreated) {
            if (url.searchParams.get('userId') !== user && req.method !== 'DELETE') return json(403,{});
            if (req.method === 'POST') {
                const mediaId = url.searchParams.get('ids');
                const row = [...movies,...episodes].find(item => item.Id === mediaId);
                if (!row) return json(404,{});
                if (playlistFixtureEntries.some(item => item.Id === mediaId)) return json(409,{});
                playlistFixtureEntries.push({...row, PlaylistItemId:'entry-' + (++playlistFixtureSequence)});
                return res.writeHead(204).end();
            }
            if (req.method === 'DELETE') {
                const entry = url.searchParams.get('entryIds');
                const index = playlistFixtureEntries.findIndex(item => item.PlaylistItemId === entry);
                if (index < 0) return json(404,{});
                playlistFixtureEntries.splice(index,1);
                return res.writeHead(204).end();
            }
            const offset = Number(url.searchParams.get('startIndex') ?? 0);
            const limit = Number(url.searchParams.get('limit') ?? 100);
            return json(200,{Items:playlistFixtureEntries.slice(offset,offset + limit),TotalRecordCount:playlistFixtureEntries.length});
        }
    }
    if (url.pathname === '/Playlists/' + list + '/Items' && req.method === 'POST')
        return json(url.searchParams.get('ids') === movies[0].Id && url.searchParams.get('userId') === user ? 200 : 400,{});
    if (url.pathname === '/Playlists/' + list + '/Items') return json(200,{Items:movies.slice(0,4),TotalRecordCount:4});
    const match=/^\/Items\/([^/]+)(\/PlaybackInfo)?$/.exec(url.pathname);
    if (match) {
        let item=[...series,...episodes,...movies].find(row=>row.Id===match[1]);
        if (!item) return json(404,{});
        if (!match[2]) return json(200,{...item,UserData:{Played:jellyfinWatched.get(item.Id) === true},Overview:'Synthetic fixture programme for the standalone guide.',People:[fixturePerson,fixtureDirector],
            MediaStreams:jellyfinQualityStreams ?? [{Type:'Audio', Index:1, Language:'eng'}, {Type:'Subtitle', Index:2, Language:'eng'}],
            BackdropImageTags: item.Type === 'Movie' && movieBackdrop ? ['fixture-movie'] :
                item.Type === 'Series' && seriesBackdrop ? ['fixture-series'] : []});
        events.push('playback-info');
        let payload = '';
        for await (const chunk of req) payload += chunk;
        const options = payload ? JSON.parse(payload) : {};
        const streams = jellyfinQualityStreams ?? [
            {Type:'Video', Index:0, Codec:'h264'},
            {Type:'Audio', Index:1, Codec:'dts', Language:'eng', Channels:6},
            {Type:'Audio', Index:2, Codec:'aac', Language:'fra', Channels:2},
        ];
        const row = {Id:item.Id, SupportsDirectPlay:true, Protocol:'File', MediaStreams:streams,
            Container:qualityProfile ? qualityContainer : undefined};
        if (options.MediaSourceId === item.Id && options.AudioStreamIndex === 1 &&
            options.AllowVideoStreamCopy === true && options.AllowAudioStreamCopy === false) {
            const video = item.Id === id(301) ? 'h264' : 'copy';
            row.TranscodingUrl = '/Videos/' + item.Id + '/master.m3u8?VideoCodec=' + video +
                '&AudioCodec=aac&AllowAudioStreamCopy=false&AudioStreamIndex=1';
        }
        return json(200,{PlaySessionId:'fixture-session',MediaSources:[row]});
    }
    if (plex || /^\/Videos\/[a-f0-9]{32}\/stream$/.test(url.pathname)) {
        const content = alternateMedia && url.pathname.startsWith('/library/parts/301/') ? alternateMedia : media;
        events.push('media');
        const part = /^\/library\/parts\/(\d+)\//.exec(url.pathname)?.[1];
        if (part && missingPlexParts.has(part)) {
            events.push('media-status:404:part:' + part);
            return res.writeHead(404).end();
        }
        const socket = req.socket;
        mediaSockets.add(socket);
        res.once('close', () => mediaSockets.delete(socket));
        if (mediaFault === 'unavailable' || /^(persistent-)?(502|503|504)$/.test(mediaFault)) {
            const status = mediaFault === 'unavailable' ? 503 : Number(mediaFault.replace('persistent-', ''));
            const bounded = /^bytes=\d+-\d+$/.test(req.headers.range ?? "");
            events.push("media-status:" + status + ":" + (bounded ? "bounded" : "standard"));
            if (!mediaFault.startsWith('persistent-') && mediaFault !== 'unavailable') mediaFault = '';
            return res.writeHead(status, status === 503 ? retryHeaders : {}).end('Service Unavailable');
        }
        if (plex && failAfterMs > 0) {
            firstPlexMedia ??= Date.now();
            if (!mediaFailureSent && Date.now() - firstPlexMedia >= failAfterMs) {
                mediaFailureSent = true;
                events.push('delayed-media-503');
                return res.writeHead(503, retryHeaders).end('Service Unavailable');
            }
        }
        const range=/^bytes=(\d+)-(\d*)$/.exec(req.headers.range ?? '');
        if (mediaFault === 'socket-timeout' || mediaFault === 'session-timeout') {
            const sessionTimeout = mediaFault === 'session-timeout';
            if (!sessionTimeout) mediaFault = '';
            events.push('media-socket-timeout');
            const timeout = setTimeout(() => socket.destroy(), sessionTimeout ? 35_000 : 3000);
            res.once('close', () => clearTimeout(timeout));
            return;
        }
        const interrupted = mediaFault === 'interrupt';
        if (interrupted) mediaFault = '';
        const start = Number(range?.[1] ?? 0);
        const end = Math.min(Number(range?.[2] || content.size - 1), content.size - 1);
        if (!Number.isSafeInteger(start) || !Number.isSafeInteger(end) || start > end) {
            return res.writeHead(416, {'Content-Range':'bytes */' + content.size}).end();
        }
        const headers = {
            'Content-Type':content.type, 'Accept-Ranges':'bytes', 'Content-Length':end - start + 1,
        };
        if (range) headers['Content-Range'] = 'bytes ' + start + '-' + end + '/' + content.size;
        if (interrupted) {
            const head = await truncatedFixtureMedia(content, start, end);
            res.writeHead(range ? 206 : 200, headers);
            return res.write(head, () => socket.destroy());
        }
        if (mediaLatencyMs) {
            await new Promise(resolve => setTimeout(resolve, mediaLatencyMs));
            if (res.destroyed) return;
        }
        res.writeHead(range ? 206 : 200, headers);
        if (req.method === 'HEAD') return res.end();
        return sendFixtureMedia(res, content, start, end);
    }
    if (url.pathname.startsWith('/Sessions/')) {
        for await (const chunk of req) { /* Drain playback telemetry. */ }
        events.push(url.pathname);
        return res.writeHead(204).end();
    }
    return json(404,{});
});
server.listen(port,'127.0.0.1');
await once(server,'listening');
console.log('Standalone Jellyfin fixture listening on ' + port);
