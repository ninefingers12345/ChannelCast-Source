import assert from 'node:assert/strict';
import { once } from 'node:events';
import { createServer } from 'node:http';
import { mkdtemp, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { test } from 'node:test';
import { gateway } from '../backend/gateway.mjs';
import { scheduleStore } from '../backend/schedule.mjs';

test('startup removes saved TV networks with fewer than four distinct shows', async t => {
    const directory = await mkdtemp(join(tmpdir(), 'jellycast-network-cleanup-'));
    t.after(() => rm(directory, { recursive: true, force: true }));
    const filename = join(directory, 'schedule.sqlite');
    const store = scheduleStore(filename, /^\d+$/);
    const anchor = 1000000;
    const episode = (itemId, showId) => ({ itemId, showId, title: 'Episode ' + itemId, durationMs: 60000 });
    const oneShow = ['1', '2', '3', '4'].map(id => episode(id, '10'));
    const fourShows = ['1', '2', '3', '4'].map(id => episode(id, '10' + id));
    try {
        const network = (name, lineup) => ({ name, lineup, genreKey: JSON.stringify(['1', 'show', name, 'station']) });
        store.createFromLibraries(['1'], [
            network('One show network', oneShow),
            network('Four show network', fourShows),
            { name: 'Genre', lineup: oneShow, genreKey: '["1","show","animation"]' },
            { name: 'Playlist', lineup: oneShow, genreKey: '["plex-playlist","2"]' },
            { name: 'Custom', lineup: oneShow },
        ], anchor);
        const edited = store.create({ ...network('Edited network', fourShows), anchor });
        store.revise(edited.id, { lineup: oneShow, repeat: true,
            rules: { randomEpisodes: true, episodesPerRun: 1 } }, anchor + 10000);
    } finally { store.close(); }

    const reloaded = scheduleStore(filename, /^\d+$/);
    try {
        assert.deepEqual(reloaded.list().map(row => row.name), ['Custom', 'Four show network', 'Genre', 'Playlist']);
        assert.deepEqual(reloaded.setupLibraries(), ['1']);
    } finally { reloaded.close(); }
});

test('lineup edits preserve the on-air programme and run-once schedules stop', () => {
    const store = scheduleStore(':memory:', /^\d+$/);
    try {
        const anchor = 1000000;
        const first = { itemId: '1', title: 'First', durationMs: 60000 };
        const second = { itemId: '2', title: 'Second', durationMs: 60000 };
        const channel = store.create({ name: 'TV', anchor, lineup: [first, second] });
        const applied = store.revise(channel.id, {
            lineup: [second], repeat: false, rules: { preserveOrder: true, randomEpisodes: false, episodesPerRun: 1 },
        }, anchor + 10000);
        assert.equal(applied.appliesAt, anchor + 60000);
        const rows = store.guide(channel.id, anchor, anchor + 240000, anchor + 10000);
        assert.deepEqual(rows.map(row => row.itemId), ['1', '2']);
        assert.equal(rows[1].startsAt, applied.appliesAt);
        assert.equal(store.occurrence(channel.id, 0, 1), undefined);
        assert.equal(store.occurrence(channel.id, 1, 0).itemId, '2');
        assert.deepEqual(store.guide(channel.id, anchor + 120000, anchor + 240000, anchor + 120000), []);
        assert.deepEqual(store.editor(channel.id).lineup, [second]);
    } finally {
        store.close();
    }
});

test('channel structure preserves the current cycle and groups later episodes by show', () => {
    const store = scheduleStore(':memory:', /^\d+$/);
    try {
        const durationMs = 60000;
        const anchor = 1000000;
        const lineup = ['1', '2', '3', '4'].map((itemId, index) => ({
            itemId, title: itemId, durationMs, showId: index % 2 ? '9' : '8',
            season: 1, episode: index < 2 ? 1 : 2,
        }));
        const grouped = [lineup[0], lineup[2], lineup[1], lineup[3]];
        const channel = store.create({ name: 'TV', anchor, lineup: grouped });
        const initial = Array.from({ length: 4 }, (_, index) => store.occurrence(channel.id, 0, index));
        assert.deepEqual(initial.map(row => row.showId), ['8', '9', '8', '9']);
        assert.deepEqual(initial.map(row => row.itemId).sort(), ['1', '2', '3', '4']);
        assert.deepEqual(store.editor(channel.id).lineup, grouped);
        assert.deepEqual(store.editor(channel.id).rules, { preserveOrder: false, randomEpisodes: true, episodesPerRun: 1 });
        const next = store.configure(channel.id, { rules: { episodesPerRun: 2, randomEpisodes: false } }, anchor);
        assert.equal(next.appliesAt, anchor + 4 * durationMs);
        assert.equal(store.occurrence(channel.id, 0, 1).itemId, initial[1].itemId);
        assert.equal(store.occurrence(channel.id, 1, 1).itemId, '3');
        store.configure(channel.id, { enabled: false }, anchor);
        assert.equal(store.enabled(channel.id), false);
        assert.equal(store.list()[0].rules.episodesPerRun, 2);
    } finally {
        store.close();
    }
});

test('schedule occurrence IDs and live offset survive restart across the London DST change', async t => {
    const folder = await mkdtemp(join(tmpdir(), 'jellycast-schedule-'));
    t.after(() => rm(folder, { recursive: true, force: true }));
    const filename = join(folder, 'schedule.sqlite');
    const anchor = Date.parse('2026-10-25T00:30:00Z');
    const lineup = [
        { itemId: '10', title: 'First', durationMs: 3600000 },
        { itemId: '11', title: 'Second', durationMs: 1800000 },
    ];

    let store = scheduleStore(filename, /^\d+$/, [['archive', 'jellyfin https://first.example.test']]);
    const { id } = store.create({ name: 'Weekend', anchor, lineup });
    const guide = store.guide(id, anchor - 1000, anchor + 7200000, anchor + 5400000);
    store.close();
    assert.throws(() => scheduleStore(filename, /^\d+$/, [['archive', 'jellyfin https://second.example.test']]),
        /belongs to a different server/);
    store = scheduleStore(filename, /^\d+$/);
    try {
        assert.deepEqual(store.guide(id, anchor - 1000, anchor + 7200000, anchor + 5400000), guide);
        assert.equal(guide.length, 3);
        const london = new Intl.DateTimeFormat('en-GB', {
            timeZone: 'Europe/London', hour: '2-digit', minute: '2-digit',
        });
        assert.equal(london.format(guide[0].startsAt), london.format(guide[1].startsAt));
        assert.notEqual(guide[0].id, guide[1].id);
        assert.deepEqual(guide.map(entry => entry.itemId), ['10', '11', '10']);
        assert.equal(guide[2].live, true);
        assert.equal(guide[2].offsetMs, 0);
        const [mid] = store.guide(id, anchor + 5500000, anchor + 5600000, anchor + 5500000);
        assert.equal(mid.id, guide[2].id);
        assert.equal(mid.offsetMs, 100000);
        const boundary = guide[0].endsAt;
        const [next] = store.guide(id, boundary, boundary + 1, boundary);
        assert.equal(next.id, guide[1].id);
        assert.equal(next.startsAt, boundary);
        assert.equal(next.offsetMs, 0);
        assert.throws(() => store.create({ name: 'Invalid', anchor, lineup: [{ ...lineup[0], durationMs: 0 }] }), TypeError);
    } finally {
        store.close();
    }
});

test('100 virtual channels, schedule advancement and guide browsing make zero provider requests', async t => {
    let requests = 0;
    const upstream = createServer((req, res) => { requests++; res.writeHead(500).end(); });
    upstream.listen(0, '127.0.0.1');
    await once(upstream, 'listening');
    t.after(() => upstream.close());
    const { server } = gateway({
        upstream: 'http://127.0.0.1:' + upstream.address().port, token: 'fixture', key: 'key',
        scheduleFile: ':memory:',
    });
    server.listen(0, '127.0.0.1');
    await once(server, 'listening');
    t.after(() => server.close());
    const local = 'http://127.0.0.1:' + server.address().port;
    const headers = { Authorization: 'Bearer key', 'Content-Type': 'application/json' };
    const anchor = Date.now() - 3600000;
    const channels = Array.from({ length: 100 }, (_, index) => ({
        name: 'Channel ' + index, anchor, lineup: [{ itemId: '8', title: 'Example', durationMs: 60000 }],
    }));
    assert.equal((await fetch(local + '/channels')).status, 401);
    for (const channel of channels) {
        assert.equal((await fetch(local + '/channels', { method: 'POST', headers, body: JSON.stringify(channel) })).status, 201);
    }
    const listed = await (await fetch(local + '/channels', { headers })).json();
    assert.equal(listed.length, 100);
    const horizon = anchor + 7 * 86400000;
    const guide = await (await fetch(local + '/channels/' + listed[0].id + '/guide?from=' + (horizon - 120000) + '&to=' + horizon, { headers })).json();
    assert.equal(guide.length, 2);
    assert.equal(guide.every(entry => !entry.live), true);
    assert.equal(requests, 0);
});


test('exact lineup changes queue in order and cut over at the stated instant', () => {
    const store = scheduleStore(':memory:', /^\d+$/);
    try {
        const now = Date.now();
        const row = itemId => ({ itemId, title: 'Programme ' + itemId, durationMs: 60000 });
        const channel = store.create({ name: 'Timed', anchor: now - 10000, lineup: [row('1')] });
        const rules = { preserveOrder: true, randomEpisodes: false, episodesPerRun: 1 };
        const queue = (startsAt, itemId) => store.revise(channel.id, {
            lineup: [row(itemId)], repeat: true, startsAt, startMode: 'exact', rules,
        }, now);
        const first = now + 15000;
        const second = now + 38000;
        assert.equal(queue(first, '2').appliesAt, first);
        assert.equal(queue(second, '3').appliesAt, second);
        assert.throws(() => queue(first - 1, '4'), /latest planned change/);
        assert.equal(queue(second, '4').appliesAt, second);
        assert.deepEqual(store.editor(channel.id).planned.map(entry => entry.startsAt), [first, second]);
        const guide = store.guide(channel.id, now, second + 1, now);
        assert.deepEqual(guide.map(entry => [entry.itemId, entry.startsAt, entry.endsAt]),
            [['1', now - 10000, first], ['2', first, second], ['4', second, second + 60000]]);
        for (const entry of guide) {
            const [, cycle, index] = entry.id.split('/');
            assert.equal(store.occurrence(channel.id, Number(cycle), Number(index)).endsAt, entry.endsAt);
        }
        store.configure(channel.id, { name: 'Renamed' }, now);
        assert.equal(store.list()[0].name, 'Renamed');
    } finally { store.close(); }
});

test('weekly lineups recur, split the regular programme, and resolve playback IDs', () => {
    const store = scheduleStore(':memory:', /^\d+$/);
    try {
        const start = Date.UTC(2026, 3, 5, 19, 30);
        const hour = 3600000;
        const base = { itemId: '1', title: 'Scheduled film', durationMs: 2 * hour };
        const special = { itemId: '2', title: 'Weekly slot', durationMs: hour / 2 };
        const channel = store.create({ name: 'Weekly', anchor: start - hour / 2, lineup: [base] });
        const slot = store.addWeekly(channel.id, { weekday: 0, minute: 1170, lineup: [special] }, start - 1);
        assert.throws(() => store.addWeekly(channel.id, { weekday: 0, minute: 1175, lineup: [special] }, start - 1), /overlaps/);
        const rows = store.guide(channel.id, start - 1, start + hour, start + hour / 2 + 1000);
        assert.deepEqual(rows.map(row => [row.itemId, row.startsAt, row.endsAt, row.mediaOffsetMs]), [
            ['1', start - hour / 2, start, 0],
            ['2', start, start + hour / 2, 0],
            ['1', start + hour / 2, start + hour * 1.5, hour],
        ]);
        for (const row of rows) {
            const [, cycle, index] = row.id.split('/');
            assert.equal(store.occurrence(channel.id, Number(cycle), Number(index)).itemId, row.itemId);
        }
        const nextWeek = start + 7 * 24 * hour;
        assert.equal(store.guide(channel.id, nextWeek, nextWeek + 1, nextWeek)[0].itemId, '2');
        assert.equal(store.removeWeekly(channel.id, slot.id, start + hour), true);
        assert.equal(store.guide(channel.id, nextWeek, nextWeek + 1, nextWeek)[0].itemId, '1');
        assert.equal(store.guide(channel.id, start, start + 1, start)[0].itemId, '2');
    } finally { store.close(); }
});

test('saved order stays on air until the next-week shuffle starts at a programme boundary', () => {
    const store = scheduleStore(':memory:', /^\d+$/);
    try {
        const sunday = Date.UTC(2026, 11, 20, 3);
        const anchor = sunday - 3600001;
        const lineup = ['1', '2', '3'].map(itemId => ({ itemId, title: itemId, durationMs: 60000 }));
        const channel = store.create({ name: 'TV', anchor, lineup });
        const saved = [lineup[2], lineup[0], lineup[1]];
        const update = store.revise(channel.id, { lineup: saved, repeat: true, reshuffleNextWeek: true,
            rules: { preserveOrder: true, randomEpisodes: false, episodesPerRun: 1 },
        }, anchor + 1);
        const first = store.guide(channel.id, update.appliesAt, update.appliesAt + 180000, anchor);
        assert.deepEqual(first.map(row => row.itemId), ['3', '1', '2']);
        const around = store.guide(channel.id, sunday - 60000, sunday + 240000, sunday);
        for (const [index, entry] of around.entries()) {
            if (index) assert.equal(entry.startsAt, around[index - 1].endsAt);
            const [, cycle, slot] = entry.id.split('/');
            assert.equal(store.occurrence(channel.id, +cycle, +slot)?.itemId, entry.itemId);
        }
        const shuffled = around.filter(entry => entry.startsAt >= sunday).slice(0, 3).map(row => row.itemId);
        assert.deepEqual([...shuffled].sort(), ['1', '2', '3']);
        assert.notDeepEqual(shuffled, ['3', '1', '2']);
    } finally { store.close(); }
});

test('recurring series advance one episode per airtime across seasons and weekends', () => {
    const store = scheduleStore(':memory:', /^\d+$/);
    try {
        const monday = Date.UTC(2026, 11, 21);
        const day = 86400000;
        const episode = (itemId, season, number) => ({
            itemId, title: 'Episode ' + itemId, showId: '10', season, episode: number, durationMs: 60000,
        });
        const lineup = [episode('3', 5, 1), episode('1', 4, 3), episode('2', 4, 4), episode('4', 5, 2)];
        const { id } = store.create({ name: 'TV', anchor: monday, lineup });
        store.addWeekly(id, { weekday: 1, minute: 1080, lineup, cadence: 'weekdays', firstEpisode: '1' }, monday);
        store.addWeekly(id, { weekday: 1, minute: 1200, lineup, cadence: 'weekly', firstEpisode: '2' }, monday);
        assert.throws(() => store.addWeekly(id, { weekday: 2, minute: 1080, lineup }, monday), /overlaps/);
        function airing(days, hours) {
            const when = monday + days * day + hours * 3600000;
            const result = store.guide(id, when, when + 1, when)[0];
            const [, cycle, index] = result.id.split('/');
            assert.equal(store.occurrence(id, Number(cycle), Number(index)).itemId, result.itemId);
            return { item: result.itemId, recurring: Number(cycle) >= 1000000000 };
        }
        for (const [day, item] of [[0, '1'], [1, '2'], [2, '3'], [3, '4'], [4, '1'], [7, '2']]) {
            assert.deepEqual(airing(day, 18), { item, recurring: true });
        }
        assert.equal(airing(5, 18).recurring, false);
        assert.equal(airing(0, 20).item, '2');
        assert.equal(airing(7, 20).item, '3');
        const otherShow = [
            { ...episode('5', 1, 0), showId: '11' },
            { ...episode('6', 1, 1), showId: '11' },
            { ...episode('7', 1, 2), showId: '11' },
        ];
        store.addWeekly(id, { weekday: 1, minute: 1140, lineup: otherShow, cadence: 'daily', firstEpisode: '7' }, monday);
        store.addWeekly(id, { weekday: 1, minute: 1260, lineup: [lineup[0]] }, monday);
        const reset = store.resetRecurringSeries(id, monday + day);
        assert.deepEqual(reset, { count: 3, startsAt: monday + 7 * day });
        assert.deepEqual(store.resetRecurringSeries(id, monday + 2 * day), reset);
        assert.equal(airing(4, 18).item, '1');
        assert.equal(airing(7, 18).item, '1'); // Earliest available when S1 E1 is missing.
        assert.equal(airing(8, 18).item, '2');
        assert.equal(airing(7, 19).item, '6'); // S1 E1, even with a special before it.
        assert.equal(airing(8, 19).item, '7');
        assert.equal(airing(7, 20).item, '1');
        assert.equal(airing(7, 21).item, '3');
    } finally { store.close(); }
});
