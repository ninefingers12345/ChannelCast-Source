import { createServer } from 'node:http';
import { readFile } from 'node:fs/promises';
import { once } from 'node:events';

const port = Number(process.env.JELLYCAST_DIRECT_FIXTURE_PORT ?? 38476);
const media = await readFile(process.argv[2] ?? 'builds/epg-back-long.mp4');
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
    ParentIndexNumber:1, IndexNumber:j+1, RunTimeTicks:600_000 * 10000,
    DateCreated:new Date(Date.now() - (i === 0 && j === 0 ? 1 : 120) * 86400000).toISOString(),
})));
const movies = Array.from({length:process.env.JELLYCAST_FIXTURE_GRID ? 48 : 10},(_,i) => ({
    Id:id(300+i), Name:'Action film ' + (i+1), ProductionYear:1994+i%10, Type:'Movie', Genres:i === 0 ? ['Action','Indie'] : ['Action'], RunTimeTicks:1_800_000 * 10000,
    DateCreated:new Date(Date.now() - (i === 0 ? 1 : 120) * 86400000).toISOString(),
    ProviderIds:{Tmdb:String(1000+i)},
}));
const token = 'fixture-jellyfin-viewer-token';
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
let firstPlexMedia;
let mediaFailureSent = false;
let mediaFault = '';
const mediaSockets = new Set();
const retryHeaders = process.env.CHANNELCAST_FIXTURE_NO_RETRY_AFTER === '1' ? {} : { 'Retry-After': '2' };
const server = createServer(async (req,res) => {
    const url = new URL(req.url,'http://localhost');
    const json = (status,data) => res.writeHead(status, {'Content-Type':'application/json'}).end(JSON.stringify(data));
    if (url.pathname === '/events') return json(200,events);
    if (url.pathname === '/fixture-media-fault' && req.method === 'POST') {
        const mode = url.searchParams.get('mode') ?? '';
        if (mode === 'close') {
            for (const socket of mediaSockets) socket.destroy();
        } else if (['', 'unavailable', '502', '503', '504', 'interrupt'].includes(mode)) {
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
        if (url.pathname === '/api/v2/pins' && req.method === 'POST') return json(201,{id:215,code:'A2F4'});
        if (url.pathname === '/api/v2/pins/215') return json(200,{authToken:'fixture-plex-account'});
        const access = req.headers['x-plex-token'];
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
        if (poster && url.pathname === '/photo/:/transcode') {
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
            const rows = type === '1' ? movies : type === '2' ? series : episodes;
            const offset = Number(url.searchParams.get('X-Plex-Container-Start') ?? 0);
            const limit = Number(url.searchParams.get('X-Plex-Container-Size') ?? rows.length);
            return container({Metadata:plexRows(rows.slice(offset,offset+Math.min(limit,shortPage))),totalSize:rows.length});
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
        if (url.pathname === '/playlists/96/items') return container({Metadata:plexRows(movies.slice(0,1))});
        if (url.pathname === '/playlists/'+plexId(list)+'/items') return container({Metadata:plexRows(movies.slice(0,4))});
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
                {title:'Recently Added Movies', Metadata:plexRows(movies.slice(5))},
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
        const leaves = /^\/library\/metadata\/([0-9]+)\/allLeaves$/.exec(url.pathname);
        if (leaves) {
            const rows = episodes.filter(item => plexId(item.SeriesId) === leaves[1]);
            const entries = plexRows(rows);
            if (process.env.CHANNELCAST_FIXTURE_CAROUSEL && leaves[1] === plexId(series[0].Id)) {
                entries.push({...entries[0], ratingKey:'5000', parentIndex:2});
            }
            return container({Metadata:entries, totalSize:entries.length});
        }
        if (url.pathname.startsWith('/library/metadata/')) {
            const item = [...series,...episodes,...movies].find(row => plexId(row.Id) === url.pathname.split('/').at(-1));
            if (!item) return json(404,{});
            const row = plexRows([item])[0];
            return container({Metadata:[{...row,summary:'Synthetic Plex fixture programme.',
                Image:logo ? [{type:'clearLogo',url:'/library/metadata/'+row.ratingKey+'/clearLogo/1'}] : [],
                art:item.Type === 'Movie' && movieBackdrop ? '/library/metadata/'+row.ratingKey+'/art/1' :
                    item.Type === 'Series' && seriesBackdrop ? '/library/metadata/'+row.ratingKey+'/art/1' : undefined,
                Media:[{Part:[{key:'/library/parts/'+plexId(item.Id)+'/1/sample.mp4'}]}]}]});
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
    if (!plex && !req.headers.authorization?.includes('Token="' + token + '"')) return json(401,{});
    if (url.pathname === '/UserItems/Resume') {
        return json(200,{Items:[{...episodes[1],UserData:{PlaybackPositionTicks:450000000}}]});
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
    if (url.pathname === '/Items') {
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
        const all = types === 'Playlist' ? catalogue['Playlist,BoxSet'].filter(item => item.Type === 'Playlist') :
            types === 'BoxSet' ? catalogue['Playlist,BoxSet'].filter(item => item.Type === 'BoxSet') : catalogue[types] ?? [];
        const offset=Number(url.searchParams.get('startIndex'));
        const limit=Number(url.searchParams.get('limit'));
        return json(200,{Items:all.slice(offset,offset+Math.min(limit,shortPage)),TotalRecordCount:all.length});
    }
    if (url.pathname === '/Playlists/' + list + '/Items') return json(200,{Items:movies.slice(0,4),TotalRecordCount:4});
    const match=/^\/Items\/([^/]+)(\/PlaybackInfo)?$/.exec(url.pathname);
    if (match) {
        let item=[...series,...episodes,...movies].find(row=>row.Id===match[1]);
        if (!item) return json(404,{});
        if (!match[2]) return json(200,{...item,Overview:'Synthetic fixture programme for the standalone guide.',
            BackdropImageTags: item.Type === 'Movie' && movieBackdrop ? ['fixture-movie'] :
                item.Type === 'Series' && seriesBackdrop ? ['fixture-series'] : []});
        events.push('playback-info');
        return json(200,{PlaySessionId:'fixture-session',MediaSources:[{Id:item.Id,SupportsDirectPlay:true,Protocol:'File'}]});
    }
    if (plex || /^\/Videos\/[a-f0-9]{32}\/stream$/.test(url.pathname)) {
        events.push('media');
        const socket = req.socket;
        mediaSockets.add(socket);
        res.once('close', () => mediaSockets.delete(socket));
        if (mediaFault === 'unavailable' || /^(502|503|504)$/.test(mediaFault)) {
            const status = mediaFault === 'unavailable' ? 503 : Number(mediaFault);
            if (mediaFault !== 'unavailable') mediaFault = '';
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
        if (mediaFault === 'interrupt') {
            mediaFault = '';
            const start = Number(range?.[1] ?? 0);
            if (start >= media.length) return res.writeHead(416, {'Content-Range':'bytes */' + media.length}).end();
            const end = Math.min(Number(range?.[2] || media.length - 1), media.length - 1);
            if (end < start) return res.writeHead(416, {'Content-Range':'bytes */' + media.length}).end();
            const headers = {'Content-Type':'video/mp4', 'Content-Length':end - start + 1};
            if (range) headers['Content-Range'] = 'bytes ' + start + '-' + end + '/' + media.length;
            res.writeHead(range ? 206 : 200, headers);
            res.write(media.subarray(start, Math.min(start + 4096, end + 1)), () => socket.destroy());
            return;
        }
        if (!range) return res.writeHead(200,{'Content-Type':'video/mp4','Accept-Ranges':'bytes','Content-Length':media.length}).end(media);
        const start=Number(range[1]), end=Math.min(range[2] ? Number(range[2]) : media.length-1,media.length-1);
        if (start>end) return res.writeHead(416,{'Content-Range':'bytes */'+media.length}).end();
        return res.writeHead(206,{'Content-Type':'video/mp4','Accept-Ranges':'bytes',
            'Content-Range':'bytes '+start+'-'+end+'/'+media.length,'Content-Length':end-start+1}).end(media.subarray(start,end+1));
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
