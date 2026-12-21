import assert from 'node:assert/strict';
import { once } from 'node:events';
import { createServer } from 'node:http';
import { test } from 'node:test';
import { gateway } from '../backend/gateway.mjs';

async function listen(t, server) {
    server.listen(0, '127.0.0.1');
    await once(server, 'listening');
    t.after(() => server.close());
    return 'http://127.0.0.1:' + server.address().port;
}

test('one lineup can resolve Plex and Jellyfin media with separate upstream credentials', async t => {
    const jellyId = '1'.repeat(32);
    const calls = { plex: [], jellyfin: [] };
    let playlistTitle = 'Plex film';
    const queryStrings = { plex: [], jellyfin: [] };
    const plex = await listen(t, createServer((req, res) => {
        calls.plex.push(req.headers);
        queryStrings.plex.push(new URL(req.url, 'http://localhost').searchParams);
        let container;
        if (req.url === '/library/metadata/1/art/12') return res.writeHead(200, { 'Content-Type': 'image/jpeg' }).end('art');
        if (req.url === '/library/sections') container = { Directory: [{ key: '1', type: 'movie', title: 'Plex' },
            { key: '2', type: 'show', title: 'TV' }] };
        else if (req.url.startsWith('/library/sections/2/all?')) container = { Metadata:
            new URL(req.url, 'http://localhost').searchParams.get('type') === '2'
                ? [{ ratingKey: '70', title: 'Series A', Genre: [{ tag: 'Comedy' }] }]
                : [{ ratingKey: '71', title: 'Pilot', duration: 1200000, grandparentRatingKey: '70',
                    grandparentTitle: 'Series A', parentIndex: 1, index: 1 }] };
        else if (req.url.startsWith('/library/sections/1/all?')) container = { Metadata: [
            { ratingKey: '1', title: 'Plex film', duration: 3600000, Genre: [{ tag: 'Comedy' }], Media: [{ videoResolution: '4k' }] },
            { ratingKey: '2', title: 'Drama film', duration: 3600000, Genre: [{ tag: 'Drama' }] },
        ] };
        else if (req.url.startsWith('/playlists?')) container = { Metadata: [
            { ratingKey: '57', playlistType: 'video', title: 'British Comedy' },
        ] };
        else if (req.url.startsWith('/playlists/57/items?')) container = { Metadata: [
            { ratingKey: '1', type: 'movie', title: playlistTitle, duration: 3600000 },
        ] };
        else if (req.url.startsWith('/library/parts/')) return res.writeHead(200, { 'Content-Type': 'video/mp4' }).end('plex');
        else container = { Metadata: [{ type: 'movie', title: 'Plex film', year: 1997, contentRating: 'PG', summary: 'Plex synopsis', Rating: [{ image: 'imdb://image.rating', value: 8.2 }, { image: 'rottentomatoes://image.rating.ripe', type: 'critic', value: 9.3 }], Director: [{ tag: 'Fixture director' }], Role: Array.from({length: 7}, (_, index) => ({ tag: 'Actor ' + index, role: 'Character' })), Genre: [{ tag: 'Comedy' }], art: '/library/metadata/1/art/12', Media: [{ Part: [{ key: '/library/parts/1/1/movie.mp4', Stream: [{ index: 2, streamType: 3, languageCode: 'eng' }] }] }] }] };
        res.end(JSON.stringify({ MediaContainer: container }));
    }));
    const jelly = await listen(t, createServer((req, res) => {
        calls.jellyfin.push(req.headers);
        queryStrings.jellyfin.push(new URL(req.url, 'http://localhost').searchParams);
        let data;
        if (req.url === '/UserViews') data = { Items: [{ Id: jellyId, CollectionType: 'movies', Name: 'Films' }] };
        else if (req.url.startsWith('/Items?')) data = { Items: [{ Id: jellyId, Name: 'Film', Overview: 'Jellyfin synopsis', ProductionYear: 1996, OfficialRating: '12', ImageTags: { Thumb: 'tag' }, RunTimeTicks: 36000000000 }] };
        else if (req.url.startsWith('/Items/' + jellyId + '/Images/Thumb?')) return res.writeHead(200, { 'Content-Type': 'image/png' }).end('art');
        else if (req.url.startsWith('/Videos/')) return res.writeHead(200, { 'Content-Type': 'video/mp4' }).end('jellyfin');
        else data = { MediaSources: [{ Id: jellyId, Protocol: 'File', SupportsDirectPlay: true }] };
        res.end(JSON.stringify(data));
    }));
    const { server, closeAllPlayback } = gateway({
        upstream: plex, token: 'plex-token', key: 'control', scheduleFile: ':memory:',
        extraSources: [{ alias: 'archive', provider: 'jellyfin', upstream: jelly, token: 'jellyfin-token' }],
    });
    const base = await listen(t, server);
    t.after(closeAllPlayback);
    const admin = (path, body, method = body ? 'POST' : 'GET') => fetch(base + path, {
        method, headers: { Authorization: 'Bearer control', 'Content-Type': 'application/json' },
        body: body ? JSON.stringify(body) : undefined,
    });
    const libraries = await (await admin('/libraries')).json();
    assert.deepEqual(libraries.map(row => row.id), ['1', '2', 'archive:' + jellyId]);
    assert.equal((await fetch(base + '/libraries/2/series/0')).status, 401);
    const picker = await (await admin('/libraries/2/series/0?title=Series+A')).json();
    assert.deepEqual(picker.map(({ id, label }) => ({ id, label })), [{ id: '70', label: 'Series A' }]);
    assert.equal(queryStrings.plex.at(-1).get('type'), '2');
    assert.equal(queryStrings.plex.at(-1).get('title'), 'Series A');
    const [series] = await (await admin('/libraries/2/tv-tree')).json();
    assert.equal(series.id, picker[0].id);
    assert.equal(series.title, 'Series A');
    assert.equal(series.seasons[0].number, 1);
    assert.equal(series.seasons[0].episodes[0].itemId, '71');
    const generateAll = () => admin('/channels/from-all-genres', { library: '2', kind: 'show' });
    assert.deepEqual(await (await admin('/libraries/2/genres')).json(), ['Comedy']);
    assert.deepEqual(await (await admin('/libraries/1/genres')).json(), ['Comedy', 'Drama']);
    const thumbnail = 'data:image/png;base64,AAAA';
    const tvGenre = await admin('/channels/from-genre', { library: '2', genre: 'Comedy', thumbnail });
    assert.equal(tvGenre.status, 201);
    const { id: tvChannel } = await tvGenre.json();
    assert.deepEqual(await (await admin('/channels/' + tvChannel + '/options')).json(), { thumbnail });
    assert.deepEqual(await (await generateAll()).json(), { created: 0, existing: 1 });
    assert.deepEqual(await (await generateAll()).json(), { created: 0, existing: 1 });
    const search = await admin('/libraries/1/movie/0?title=Plex+%26+Film');
    assert.equal(search.status, 200);
    assert.equal((await search.json())[0].resolution, '4K');
    assert.equal(queryStrings.plex.at(-1).get('title'), 'Plex & Film');
    const generated = await admin('/channels/from-genre', { library: '1', genre: 'comedy' });
    assert.equal(generated.status, 201);
    assert.equal((await generated.json()).count, 1);
    assert.equal((await admin('/channels/from-genre', { library: '1', genre: 'Unknown' })).status, 422);
    assert.equal((await admin('/channels/from-genre', { library: 'archive:' + jellyId, genre: 'Comedy' })).status, 201);
    assert.equal(queryStrings.jellyfin.at(-1).get('genres'), 'Comedy');
    assert.deepEqual(await (await admin('/plex/playlists')).json(), [{ id: '57', label: 'British Comedy' }]);
    assert.equal((await admin('/channels/from-playlist', { playlist: '57', thumbnail: 'invalid' })).status, 400);
    const imported = await admin('/channels/from-playlist', { playlist: '57', thumbnail });
    assert.equal(imported.status, 201);
    const { id: importedId, name } = await imported.json();
    assert.equal(name, 'British Comedy');
    assert.equal((await (await admin('/channels/from-playlist', { playlist: '57' })).json()).id, importedId);
    const art = 'data:image/png;base64,AAAA';
    assert.equal((await admin('/channels/' + importedId + '/options', { thumbnail: art })).status, 200);
    assert.deepEqual(await (await admin('/channels/' + importedId + '/options')).json(), { thumbnail: art });
    const start = Date.now();
    const grid = await (await admin('/lab/schedule?from=' + start + '&to=' + (start + 60000))).json();
    assert.equal(grid.find(row => row.id === importedId).programmes[0].title, 'Plex film');
    assert.equal((await (await admin('/channels/' + importedId + '/refresh', {})).json()).unchanged, true);
    playlistTitle = 'Updated film';
    const refresh = await (await admin('/channels/' + importedId + '/refresh', {})).json();
    assert.equal(refresh.count, 1);
    assert.ok(refresh.appliesAt > start);
    assert.equal((await (await admin('/channels/' + importedId + '/lineup')).json()).lineup[0].title, 'Updated film');
    const updated = await (await admin('/channels/' + importedId + '/guide?from=' + start + '&to=' + (refresh.appliesAt + 1))).json();
    assert.deepEqual(updated.map(row => row.title), ['Plex film', 'Updated film']);
    const [item] = await (await admin('/libraries/' + libraries[2].id + '/movie/0')).json();
    assert.equal(item.id, 'archive:' + jellyId);
    const anchor = Date.now();
    const channel = await (await admin('/channels', { name: 'Mixed', anchor, lineup: [
        { itemId: '1', title: 'Plex film', durationMs: 3600000 },
        { itemId: item.id, title: item.label, durationMs: item.durationMs },
    ] })).json();
    const detailsBase = '/channels/' + channel.id + '/programmes/0/';
    assert.deepEqual(await (await admin(detailsBase + '0/details')).json(),
        { title: 'Plex film', year: 1997, rating: 'PG', summary: 'Plex synopsis', artwork: 'data:image/jpeg;base64,YXJ0' });
    assert.deepEqual(await (await admin(detailsBase + '1/details')).json(),
        { title: 'Film', year: 1996, rating: '12', summary: 'Jellyfin synopsis', artwork: 'data:image/png;base64,YXJ0' });
    assert.equal(queryStrings.jellyfin.at(-2).get('ids'), jellyId);
    const extended = await (await admin(detailsBase + '0/details?text=2')).json();
    assert.equal(extended.cast.length, 5);
    assert.equal(extended.director, 'Fixture director');
    assert.equal(extended.reviewScores, 'IMDb 8.2/10 | Rotten Tomatoes 93%');
    assert.equal(extended.cast[0].name, 'Actor 0');
    assert.equal(extended.durationMs, 3600000);
    assert.equal(extended.genres, 'Comedy');
    const trackPath = '/lab/media/1/tracks';
    assert.equal((await fetch(base + trackPath)).status, 401);
    const tracks = await (await admin(trackPath)).json();
    assert.equal(tracks.tracks[0].id, '2');
    assert.equal((await admin(trackPath, { subtitleTrack: '100' })).status, 400);
    assert.equal((await admin(trackPath, { subtitleMode: 'on', subtitleLanguage: 'eng', subtitleTrack: '2' })).status, 200);
    const preferences = (await (await admin(trackPath)).json()).preferences;
    assert.equal(preferences.subtitleTrack.language, 'eng');
    assert.deepEqual(await (await admin('/lab/playback')).json(), []);
    for (const [index, expected] of ['plex', 'jellyfin'].entries()) {
        const { path, trackPreferences } = await (await admin('/channels/' + channel.id + '/programmes/0/' + index + '/play', {})).json();
        assert.deepEqual(trackPreferences, index === 0 ? preferences : undefined);
        assert.equal(await (await fetch(base + path)).text(), expected);
        const [activity] = await (await admin('/lab/playback')).json();
        assert.equal(activity.provider, expected);
        assert.equal(activity.viewer, 'Administrator');
        assert.equal(activity.mode, 'Original');
    }
    assert.ok(calls.plex.every(headers => headers['x-plex-token'] === 'plex-token' && !headers.authorization));
    assert.ok(calls.jellyfin.every(headers => headers.authorization.includes('Token="jellyfin-token"') && !headers['x-plex-token']));
});

test('first-run setup creates scheduled genres and TV stations from selected Plex and Jellyfin libraries', async t => {
    const jellyLibrary = '1'.repeat(32);
    const jellySeries = '2'.repeat(32);
    const jellyEpisode = '3'.repeat(32);
    const reads = [];
    let rejectSelectedLibrary = false;
    const plex = await listen(t, createServer((req, res) => {
        const url = new URL(req.url, 'http://localhost');
        reads.push(url.pathname);
        const type = url.searchParams.get('type');
        let data;
        if (url.pathname === '/library/sections') data = { Directory: [
            { key: '1', title: 'Unselected films', type: 'movie' },
            { key: '2', title: 'Television', type: 'show' },
        ] };
        else if (url.pathname === '/library/sections/2/all') data = type === '2'
            ? { Metadata: Array.from({ length: 4 }, (_, index) => ({
                ratingKey: String(20 + index), title: 'Fixture series ' + index, studio: 'Broadcast One',
                Genre: [{ tag: 'Comedy' }, { tag: 'comedy' }],
            })) }
            : { Metadata: Array.from({ length: 4 }, (_, index) => ({
                ratingKey: String(30 + index), title: 'Fixture episode', duration: 1800000,
                grandparentRatingKey: String(20 + index), grandparentTitle: 'Fixture series ' + index,
                parentIndex: 1, index: 1,
            })) };
        else return res.writeHead(404).end();
        res.end(JSON.stringify({ MediaContainer: data }));
    }));
    const jellyfin = await listen(t, createServer((req, res) => {
        const url = new URL(req.url, 'http://localhost');
        reads.push(url.pathname);
        if (url.pathname === '/UserViews') return res.end(JSON.stringify({ Items: [
            { Id: jellyLibrary, CollectionType: 'tvshows', Name: 'Television' },
        ] }));
        if (url.pathname !== '/Items' || rejectSelectedLibrary) return res.writeHead(503).end();
        const series = url.searchParams.get('includeItemTypes') === 'Series';
        return res.end(JSON.stringify({ Items: series
            ? [{ Id: jellySeries, Name: 'Jelly series', Genres: ['Drama'], Studios: [{ Name: 'Broadcast Two' }] }]
            : [{ Id: jellyEpisode, SeriesId: jellySeries, Name: 'Jelly episode', SeriesName: 'Jelly series',
                RunTimeTicks: 18000000000, ParentIndexNumber: 1, IndexNumber: 1 }],
        }));
    }));
    const { server } = gateway({ upstream: plex, token: 'fixture', key: 'admin-fixture',
        scheduleFile: ':memory:', extraSources: [{ provider: 'jellyfin', alias: 'archive', upstream: jellyfin, token: 'fixture' }] });
    const base = await listen(t, server);
    const admin = (path, body) => fetch(base + path, { method: body ? 'POST' : 'GET',
        headers: { Authorization: 'Bearer admin-fixture', 'Content-Type': 'application/json' },
        body: body ? JSON.stringify(body) : undefined,
    });
    const selection = { libraries: ['2', 'archive:' + jellyLibrary] };
    assert.deepEqual(await (await admin('/setup/channels')).json(), { needed: true, libraries: [] });
    assert.equal((await admin('/setup/channels', { libraries: ['999'] })).status, 400);
    assert.equal((await fetch(base + '/setup/channels')).status, 401);
    rejectSelectedLibrary = true;
    assert.equal((await admin('/setup/channels', selection)).status, 502);
    assert.deepEqual(await (await admin('/channels')).json(), []);
    rejectSelectedLibrary = false;

    const setup = await (await admin('/setup/channels', selection)).json();
    assert.equal(setup.created, 3);
    assert.equal(setup.existing, 0);
    assert.deepEqual(await (await admin('/setup/channels')).json(), { needed: false, libraries: selection.libraries });
    const channels = await (await admin('/channels')).json();
    assert.deepEqual(channels.map(channel => channel.name), ['Broadcast One', 'Comedy', 'Drama']);
    for (const channel of channels) {
        assert.deepEqual(channel.rules, { preserveOrder: false, randomEpisodes: true, episodesPerRun: 1 });
    }
    const grid = await (await admin('/lab/schedule?from=' + setup.startsAt + '&to=' + (setup.startsAt + 3600000))).json();
    assert.equal(grid.length, 3);
    for (const row of grid) {
        assert.equal(row.programmes.length, 2);
        assert.equal(row.programmes[0].startsAt, setup.startsAt);
        assert.equal(row.programmes[1].startsAt, row.programmes[0].endsAt);
    }
    const station = channels[0];
    assert.equal((await admin('/channels/' + station.id + '/options', { enabled: false })).status, 200);
    const refreshed = await (await admin('/channels/' + station.id + '/refresh', {})).json();
    assert.equal(refreshed.unchanged, true);
    const duplicate = await (await admin('/setup/channels', selection)).json();
    assert.deepEqual([duplicate.created, duplicate.existing], [0, 3]);
    const updated = await (await admin('/channels')).json();
    assert.equal(updated.find(channel => channel.id === station.id).enabled, false);
    assert.equal(updated.find(channel => channel.id === station.id).anchor, setup.startsAt);
    assert.ok(!reads.some(path => path.includes('/library/sections/1/all') ||
        /PlaybackInfo|\/library\/parts|\/Videos\//i.test(path)));
    assert.deepEqual(await (await admin('/lab/playback')).json(), []);
});
