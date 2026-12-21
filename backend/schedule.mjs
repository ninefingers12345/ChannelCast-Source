import { randomInt, randomUUID } from 'node:crypto';
import { DatabaseSync } from 'node:sqlite';

const day = 86400000;
const minute = 60000;
const weeklyCycle = 1000000000;
const resumedIndex = 1000;
export const minimumNetworkShows = 4;

export class ChannelThumbnailError extends TypeError {}

function validateThumbnail(thumbnail) {
    if (thumbnail !== undefined && (typeof thumbnail !== 'string' || thumbnail.length > 130000 ||
        (thumbnail !== '' && !/^data:image\/(?:png|jpeg|webp);base64,[A-Za-z0-9+/]+={0,2}$/.test(thumbnail)))) {
        throw new ChannelThumbnailError('Choose a PNG, JPEG or WebP thumbnail under 95 KB after resizing.');
    }
}

export function scheduleStore(filename, validItem, sourceIdentities = []) {
    const db = new DatabaseSync(filename);
    db.exec(`
        PRAGMA busy_timeout = 5000;
        CREATE TABLE IF NOT EXISTS channel (
            id TEXT PRIMARY KEY,
            name TEXT NOT NULL,
            anchor INTEGER NOT NULL,
            lineup TEXT NOT NULL
        ) STRICT;
        CREATE TABLE IF NOT EXISTS channel_setup (
            library TEXT PRIMARY KEY
        ) STRICT;
        CREATE TABLE IF NOT EXISTS media_source_binding (
            alias TEXT PRIMARY KEY,
            identity TEXT NOT NULL
        ) STRICT;
        CREATE TABLE IF NOT EXISTS channel_options (
            channel TEXT PRIMARY KEY, enabled INTEGER NOT NULL DEFAULT 1,
            genre_key TEXT UNIQUE, rules TEXT NOT NULL DEFAULT '{}'
        ) STRICT;
        CREATE TABLE IF NOT EXISTS channel_order (
            channel TEXT NOT NULL, cycle INTEGER NOT NULL, lineup TEXT NOT NULL,
            PRIMARY KEY (channel, cycle)
        ) STRICT;
        CREATE TABLE IF NOT EXISTS channel_art (
            channel TEXT PRIMARY KEY, thumbnail TEXT NOT NULL
        ) STRICT;
        CREATE TABLE IF NOT EXISTS channel_weekly (
            id TEXT PRIMARY KEY, channel TEXT NOT NULL, weekday INTEGER NOT NULL, minute INTEGER NOT NULL,
            duration INTEGER NOT NULL, effective INTEGER NOT NULL, retired INTEGER, lineup TEXT NOT NULL
        ) STRICT;
        CREATE INDEX IF NOT EXISTS channel_weekly_lookup ON channel_weekly(channel, effective);
        CREATE TABLE IF NOT EXISTS channel_series_reset (
            channel TEXT NOT NULL, slot TEXT NOT NULL, effective INTEGER NOT NULL,
            PRIMARY KEY (channel, slot, effective)
        ) STRICT;
        CREATE TABLE IF NOT EXISTS channel_revision (
            channel TEXT NOT NULL, anchor INTEGER NOT NULL, cycle INTEGER NOT NULL,
            lineup TEXT NOT NULL, original TEXT NOT NULL, repeat INTEGER NOT NULL,
            PRIMARY KEY (channel, anchor)
        ) STRICT;
    `);
    const binding = db.prepare('SELECT identity FROM media_source_binding WHERE alias = ?');
    const bind = db.prepare('INSERT OR IGNORE INTO media_source_binding VALUES (?, ?)');
    db.exec('BEGIN IMMEDIATE');
    try {
        for (const [alias, identity] of sourceIdentities) {
            const existing = binding.get(alias);
            if (existing && existing.identity !== identity) {
                throw new Error('Media server alias ' + alias + ' already belongs to a different server.');
            }
            bind.run(alias, identity);
        }
        db.exec('COMMIT');
    } catch (error) {
        db.exec('ROLLBACK');
        db.close();
        throw error;
    }
    db.exec('CREATE TABLE IF NOT EXISTS media_track_preferences (item TEXT PRIMARY KEY, preferences TEXT NOT NULL)');
    const getMediaTracks = db.prepare('SELECT preferences FROM media_track_preferences WHERE item = ?');
    const saveMediaTracks = db.prepare('INSERT OR REPLACE INTO media_track_preferences VALUES (?, ?)');
    const clearMediaTracks = db.prepare('DELETE FROM media_track_preferences WHERE item = ?');
    const listSummaries = db.prepare(`
        SELECT c.id, c.name, c.anchor, COALESCE(o.enabled, 1) AS enabled, COALESCE(o.rules, '{}') AS rules,
            o.genre_key, a.channel IS NOT NULL AS artwork, json_array_length(COALESCE((
                SELECT r.original FROM channel_revision r WHERE r.channel = c.id ORDER BY r.anchor DESC LIMIT 1
            ), c.lineup)) AS programmes
        FROM channel c LEFT JOIN channel_options o ON c.id = o.channel
        LEFT JOIN channel_art a ON c.id = a.channel ORDER BY c.name, c.id`);
    const add = db.prepare('INSERT INTO channel (id, name, anchor, lineup) VALUES (?, ?, ?, ?)');
    const list = db.prepare(`SELECT id, name, anchor, COALESCE(enabled, 1) AS enabled, COALESCE(rules, '{}') AS rules
        FROM channel LEFT JOIN channel_options ON channel.id = channel_options.channel ORDER BY name, id`);
    const find = db.prepare('SELECT id, name, anchor, lineup FROM channel WHERE id = ?');
    const options = db.prepare('SELECT * FROM channel_options WHERE channel = ?');
    const byGenre = db.prepare('SELECT channel FROM channel_options WHERE genre_key = ?');
    const saveOptions = db.prepare(`INSERT INTO channel_options VALUES (?, ?, ?, ?)
        ON CONFLICT(channel) DO UPDATE SET enabled=excluded.enabled, rules=excluded.rules`);
    const saveOrder = db.prepare('INSERT OR REPLACE INTO channel_order VALUES (?, ?, ?)');
    const findOrder = db.prepare('SELECT lineup FROM channel_order WHERE channel = ? AND cycle <= ? ORDER BY cycle DESC LIMIT 1');
    const getArt = db.prepare('SELECT thumbnail FROM channel_art WHERE channel = ?');
    const hasArt = db.prepare('SELECT 1 FROM channel_art WHERE channel = ?');
    const putArt = db.prepare('INSERT OR REPLACE INTO channel_art VALUES (?, ?)');
    const removeArt = db.prepare('DELETE FROM channel_art WHERE channel = ?');
    const renameChannel = db.prepare('UPDATE channel SET name = ? WHERE id = ?');
    const deleteChannel = db.prepare('DELETE FROM channel WHERE id = ?');
    const deleteRelated = ['channel_options', 'channel_order', 'channel_revision', 'channel_art', 'channel_weekly', 'channel_series_reset']
        .map(table => db.prepare('DELETE FROM ' + table + ' WHERE channel = ?'));
    const entriesAt = (channel, cycle) => JSON.parse(findOrder.get(channel.id, cycle)?.lineup ?? channel.lineup);
    const revisions = db.prepare('SELECT * FROM channel_revision WHERE channel = ? ORDER BY anchor');
    const clearFuture = db.prepare('DELETE FROM channel_revision WHERE channel = ? AND anchor > ?');
    const addRevision = db.prepare('INSERT INTO channel_revision VALUES (?, ?, ?, ?, ?, ?)');
    const durationOf = lineup => lineup.reduce((sum, row) => sum + row.durationMs, 0);
    const currentWeekly = db.prepare('SELECT * FROM channel_weekly WHERE channel = ? AND retired IS NULL ORDER BY weekday, minute');
    const weeklyHistory = db.prepare('SELECT * FROM channel_weekly WHERE channel = ? AND effective < ? AND (retired IS NULL OR retired > ?)');
    const insertWeekly = db.prepare('INSERT INTO channel_weekly VALUES (?, ?, ?, ?, ?, ?, NULL, ?)');
    const retireWeekly = db.prepare('UPDATE channel_weekly SET retired = ? WHERE channel = ? AND id = ? AND retired IS NULL');

    const seriesReset = db.prepare('SELECT MAX(effective) AS effective FROM channel_series_reset WHERE channel = ? AND slot = ? AND effective <= ?');
    const latestSeriesReset = db.prepare('SELECT MAX(effective) AS effective FROM channel_series_reset WHERE channel = ? AND slot = ?');
    const saveSeriesReset = db.prepare('INSERT OR IGNORE INTO channel_series_reset VALUES (?, ?, ?)');
    const premiereIndex = episodes => Math.max(0, episodes.findIndex(item => item.season === 1 && item.episode === 1));

    function slotDays(weekday, cadence) {
        if (cadence === 'daily') return [0, 1, 2, 3, 4, 5, 6];
        if (cadence === 'weekdays') return [1, 2, 3, 4, 5];
        return [weekday];
    }

    function episodesAired(firstDay, date, days) {
        const elapsed = Math.round((date - firstDay) / day);
        const weeks = Math.floor(elapsed / 7);
        const weekday = new Date(firstDay).getUTCDay();
        return weeks * days.length + days.filter(value => (value - weekday + 7) % 7 < elapsed % 7).length;
    }

    function weeklyWindows(channel, from, to) {
        const matches = [];
        const firstDay = Math.max(0, Math.floor((from - day) / day) * day);
        for (const slot of weeklyHistory.all(channel, to, from - day)) {
            const saved = JSON.parse(slot.lineup);
            const days = slotDays(slot.weekday, saved.cadence);
            const at = slot.minute * minute;
            const firstEligibleDay = Math.ceil((slot.effective - at) / day) * day;
            const reset = Array.isArray(saved) ? null : seriesReset.get(channel, slot.id, to - 1).effective;
            for (let date = Math.max(firstDay, firstEligibleDay); date < to; date += day) {
                if (!days.includes(new Date(date).getUTCDay())) continue;
                const start = date + at;
                if (start >= (slot.retired ?? Infinity) || start >= to || start + slot.duration <= from) continue;
                let lineup = saved;
                if (!Array.isArray(saved)) {
                    const activeReset = reset !== null && reset <= start ? reset :
                        reset === null ? null : seriesReset.get(channel, slot.id, start).effective;
                    const first = activeReset === null ? firstEligibleDay : Math.ceil((activeReset - at) / day) * day;
                    const index = activeReset === null ? saved.startIndex : premiereIndex(saved.episodes);
                    lineup = [saved.episodes[(index + episodesAired(first, date, days)) % saved.episodes.length]];
                }
                const end = start + durationOf(lineup);
                if (end > from) matches.push({ start, end, lineup, cycle: weeklyCycle + start / minute });
            }
        }
        return matches.sort((a, b) => a.start - b.start);
    }

    function overlayWeekly(channel, baseline, windows, from, to, now) {
        const entries = [];
        const emit = (media, startsAt, endsAt, id, mediaOffsetMs = 0) => {
            if (endsAt <= from || startsAt >= to || endsAt <= startsAt) return;
            const live = now >= startsAt && now < endsAt;
            entries.push({ ...media, id, startsAt, endsAt, live, mediaOffsetMs,
                offsetMs: live ? now - startsAt + mediaOffsetMs : 0 });
        };
        for (const entry of baseline) {
            let cursor = entry.startsAt;
            let id = entry.id;
            for (const slot of windows) {
                if (slot.end <= cursor || slot.start >= entry.endsAt) continue;
                emit(entry, cursor, slot.start, id, cursor - entry.startsAt);
                cursor = slot.end;
                id = channel + '/' + slot.cycle + '/' + resumedIndex;
            }
            emit(entry, cursor, entry.endsAt, id, cursor - entry.startsAt);
        }
        for (const slot of windows) {
            let cursor = slot.start;
            for (const [index, item] of slot.lineup.entries()) {
                emit(item, cursor, cursor + item.durationMs, channel + '/' + slot.cycle + '/' + index);
                cursor += item.durationMs;
            }
        }
        return entries.sort((a, b) => a.startsAt - b.startsAt);
    }
    function eras(channel) {
        return [{ anchor: channel.anchor, cycle: 0, lineup: channel.lineup, original: channel.lineup, repeat: 1, legacy: true },
            ...revisions.all(channel.id)].map(era => {
            const lineup = JSON.parse(era.lineup);
            return { ...era, lineup, duration: durationOf(lineup) };
        });
    }
    function validateLineup(lineup) {
        if (!Array.isArray(lineup) || !lineup.length || lineup.length > 1000) {
            throw new TypeError('Choose between 1 and 1,000 programmes.');
        }
        return lineup.map(row => {
            if (typeof row?.itemId !== 'string' || !validItem.test(row.itemId) ||
                typeof row.title !== 'string' || !row.title.trim() || row.title.length > 300 ||
                !Number.isSafeInteger(row.durationMs) || row.durationMs < 10000 || row.durationMs > day) {
                throw new TypeError('Each programme needs a valid media reference, title and duration.');
            }
            return { itemId: row.itemId, title: row.title.trim(), durationMs: row.durationMs,
                ...(typeof row.summary === 'string' && row.summary.trim() ?
                    { summary: row.summary.trim().slice(0, 1000) } : {}),
                ...(typeof row.resolution === 'string' && /^(?:4K|8K|SD|\d{3,4}p)$/.test(row.resolution) ?
                    { resolution: row.resolution } : {}),
                ...(typeof row.seriesTitle === 'string' && row.seriesTitle.trim() ?
                    { seriesTitle: row.seriesTitle.trim().slice(0, 300) } : {}),
                ...(typeof row.episodeTitle === 'string' && row.episodeTitle.trim() ?
                    { episodeTitle: row.episodeTitle.trim().slice(0, 300) } : {}),
                ...(typeof row.showId === 'string' && validItem.test(row.showId) ?
                    { showId: row.showId, season: Number(row.season) || 0, episode: Number(row.episode) || 0 } : {}) };
        });
    }

    function arrange(lineup, rules) {
        const groups = new Map();
        for (const item of lineup) {
            const group = item.showId ?? item.itemId;
            if (!groups.has(group)) groups.set(group, []);
            groups.get(group).push(item);
        }
        const queues = [...groups.values()].map(rows => {
            rows.sort((a, b) => (a.season ?? 0) - (b.season ?? 0) || (a.episode ?? 0) - (b.episode ?? 0));
            if (rules.randomEpisodes) {
                for (let i = rows.length - 1; i > 0; i--) {
                    const j = randomInt(i + 1);
                    [rows[i], rows[j]] = [rows[j], rows[i]];
                }
            }
            return rows;
        });
        const arranged = [];
        while (queues.length) {
            for (const queue of queues) arranged.push(...queue.splice(0, rules.episodesPerRun));
            for (let i = queues.length - 1; i >= 0; i--) if (!queues[i].length) queues.splice(i, 1);
        }
        return arranged;
    }

    function create({ name, anchor, lineup, genreKey, thumbnail, repeat = true,
        rules = { preserveOrder: false, randomEpisodes: true, episodesPerRun: 1 } } = {}) {
        const cleanName = typeof name === 'string' ? name.trim() : '';
        if (!cleanName || cleanName.length > 100 || !Number.isSafeInteger(anchor) ||
            anchor < 0 || anchor > 8640000000000000 - 15 * day || !Array.isArray(lineup) ||
            lineup.length === 0 || lineup.length > 1000) {
            throw new TypeError('Supply a name, UTC anchor in milliseconds, and a nonempty lineup.');
        }
        const entries = validateLineup(lineup);
        validateThumbnail(thumbnail);
        const existing = genreKey && byGenre.get(genreKey);
        if (existing) return { id: existing.channel, created: false };
        const id = randomUUID();
        if (typeof repeat !== 'boolean' || !rules || typeof rules.randomEpisodes !== 'boolean' ||
            !Number.isInteger(rules.episodesPerRun) || rules.episodesPerRun < 1 || rules.episodesPerRun > 20) {
            throw new TypeError('Choose a playback order and between 1 and 20 episodes per run.');
        }
        // Store the original lineup separately so the editor can still restore lineup order.
        db.exec('SAVEPOINT create_channel');
        try {
            add.run(id, cleanName, anchor, JSON.stringify(entries));
            saveOptions.run(id, 1, genreKey ?? null, JSON.stringify(rules));
            const arranged = JSON.stringify(rules.preserveOrder ? entries : arrange(entries, rules));
            if (repeat) saveOrder.run(id, 0, arranged);
            else addRevision.run(id, anchor, 1, arranged, JSON.stringify(entries), 0);
            if (thumbnail) putArt.run(id, thumbnail);
            db.exec('RELEASE create_channel');
        } catch (error) {
            db.exec('ROLLBACK TO create_channel; RELEASE create_channel');
            throw error;
        }
        return { id, name: cleanName, anchor };
    }

    const setupLibraries = db.prepare('SELECT library FROM channel_setup ORDER BY library');
    const recordSetupLibrary = db.prepare('INSERT OR IGNORE INTO channel_setup VALUES (?)');
    function remove(id) {
        db.exec('SAVEPOINT delete_channel');
        try {
            for (const removeRelated of deleteRelated) removeRelated.run(id);
            const deleted = deleteChannel.run(id).changes > 0;
            db.exec('RELEASE delete_channel');
            return deleted;
        } catch (error) {
            db.exec('ROLLBACK TO delete_channel; RELEASE delete_channel');
            throw error;
        }
    }

    // Check the latest saved lineup, including edits queued for a future start.
    db.exec('BEGIN IMMEDIATE');
    try {
        const networks = db.prepare(`
            SELECT c.id, COALESCE((
                SELECT r.original FROM channel_revision r WHERE r.channel = c.id ORDER BY r.anchor DESC LIMIT 1
            ), c.lineup) AS lineup
            FROM channel c JOIN channel_options o ON o.channel = c.id
            WHERE CASE WHEN json_valid(o.genre_key) THEN
                json_extract(o.genre_key, '$[1]') = 'show' AND json_extract(o.genre_key, '$[3]') = 'station'
            END
        `).all();
        for (const { id, lineup } of networks) {
            const showIds = new Set(JSON.parse(lineup).map(item => item.showId).filter(Boolean));
            if (showIds.size < minimumNetworkShows) remove(id);
        }
        db.exec('COMMIT');
    } catch (error) {
        db.exec('ROLLBACK');
        db.close();
        throw error;
    }
    return {
        create,
        preview({ lineup, rules }) {
            const entries = validateLineup(lineup);
            if (!rules || typeof rules.randomEpisodes !== 'boolean' || !Number.isInteger(rules.episodesPerRun) ||
                    rules.episodesPerRun < 1 || rules.episodesPerRun > 20) throw new TypeError('Choose 1 to 20 episodes per run.');
            return rules.preserveOrder ? entries : arrange(entries, rules);
        },
        setupLibraries: () => setupLibraries.all().map(row => row.library),
        createFromLibraries(libraries, candidates, anchor) {
            db.exec('BEGIN IMMEDIATE');
            try {
                let created = 0;
                for (const candidate of candidates) {
                    const channel = create({ ...candidate, anchor });
                    if (channel.created !== false) created++;
                }
                for (const library of libraries) recordSetupLibrary.run(library);
                db.exec('COMMIT');
                return { created, existing: candidates.length - created, startsAt: anchor };
            } catch (error) {
                db.exec('ROLLBACK');
                throw error;
            }
        },
        list: () => list.all().map(row => ({ ...row, enabled: Boolean(row.enabled), rules: JSON.parse(row.rules) })),
        mediaTracks(item) {
            const row = getMediaTracks.get(item);
            return row ? JSON.parse(row.preferences) : undefined;
        },
        setMediaTracks(item, preferences) {
            if (Object.values(preferences).some(Boolean)) saveMediaTracks.run(item, JSON.stringify(preferences));
            else clearMediaTracks.run(item);
        },
        summaries(now) {
            return listSummaries.all().map(({ genre_key, artwork, enabled, rules, ...channel }, index) => {
                const item = enabled ? this.guide(channel.id, now, now + 1, now)?.find(entry => entry.live) : undefined;
                return { ...channel, enabled: Boolean(enabled), rules: JSON.parse(rules), number: index + 1,
                    source: genre_key ? JSON.parse(genre_key) : null, hasArtwork: Boolean(artwork), current: item?.title ?? null };
            });
        },
        duplicate(id, now) {
            const original = find.get(id);
            if (!original) return undefined;
            const editor = this.editor(id);
            const rules = { preserveOrder: true, randomEpisodes: false, episodesPerRun: 1, ...editor.rules };
            return create({ name: original.name.slice(0, 93) + ' (copy)', anchor: now, repeat: editor.repeat,
                lineup: editor.lineup, thumbnail: this.thumbnail(id), rules });
        },
        remove,
        exists: id => Boolean(find.get(id)),
        thumbnail: id => getArt.get(id)?.thumbnail ?? '',
        hasArtwork: id => Boolean(hasArt.get(id)),
        editor(id) {
            const channel = find.get(id);
            if (!channel) return undefined;
            const versions = eras(channel);
            const era = versions.at(-1);
            const config = options.get(id);
            return { lineup: JSON.parse(era.original), scheduledLineup: era.legacy ? entriesAt(channel, Math.max(0, Math.floor((Date.now() - era.anchor) / era.duration))) : era.lineup, repeat: Boolean(era.repeat), startsAt: era.anchor,
                source: config?.genre_key ? JSON.parse(config.genre_key) : null,
                rules: JSON.parse(config?.rules ?? '{}'), planned: versions.filter(next => !next.legacy && next.anchor > Date.now())
                    .map(next => ({ startsAt: next.anchor, programmes: next.lineup.length, repeat: Boolean(next.repeat) })) };
        },
        revise(id, { lineup, repeat, startsAt, rules, startMode = 'boundary', reshuffleNextWeek = false }, now) {
            const channel = find.get(id);
            if (!channel) return undefined;
            const entries = validateLineup(lineup);
            const requested = startsAt ?? now;
            if (!Number.isSafeInteger(requested) || requested < now - 60000 || requested > now + 366 * day ||
                !['boundary', 'exact'].includes(startMode) || (startMode === 'exact' && (!startsAt || startsAt <= now)) ||
                typeof repeat !== 'boolean' || !rules || typeof rules.randomEpisodes !== 'boolean' ||
                !Number.isInteger(rules.episodesPerRun) || rules.episodesPerRun < 1 || rules.episodesPerRun > 20) {
                throw new TypeError('Choose a future start time, playback order, and between 1 and 20 episodes per run.');
            }
            const versions = eras(channel);
            const exact = startMode === 'exact';
            const newest = versions.at(-1);
            if (exact && (requested < newest.anchor || requested <= channel.anchor)) {
                throw new TypeError('Exact start must be at or after the latest planned change and after the channel start.');
            }
            const replaceLatest = exact && requested === newest.anchor;
            const last = exact ? (replaceLatest ? versions.at(-2) : newest) :
                versions.findLast(era => era.anchor <= now);
            let anchor = Math.max(requested, now);
            let cycle = 0;
            if (last) {
                const cycleOffset = Math.floor((anchor - last.anchor) / last.duration);
                const running = last.repeat || cycleOffset === 0;
                cycle = last.cycle + (running ? cycleOffset + 1 : 1);
                if (running && !exact) {
                    let boundary = last.anchor + cycleOffset * last.duration;
                    const currentLineup = last.legacy ? entriesAt(channel, cycle - 1) : last.lineup;
                    for (const item of currentLineup) {
                        if (boundary >= anchor && boundary > now) break;
                        boundary += item.durationMs;
                    }
                    anchor = boundary;
                }
            } else {
                anchor = Math.max(anchor, channel.anchor);
                cycle = 1;
            }
            if (typeof reshuffleNextWeek !== 'boolean' || (reshuffleNextWeek && (!repeat || !rules.preserveOrder))) {
                throw new TypeError('Next-week shuffle requires a repeating lineup in saved order.');
            }
            const current = options.get(id);
            db.exec('BEGIN IMMEDIATE');
            try {
                if (!exact) clearFuture.run(id, now);
                else if (replaceLatest) clearFuture.run(id, requested - 1);
                addRevision.run(id, anchor, cycle, JSON.stringify(rules.preserveOrder ? entries : arrange(entries, rules)),
                    JSON.stringify(entries), Number(repeat));
                if (reshuffleNextWeek) {
                    const sunday = new Date(anchor);
                    sunday.setUTCHours(3, 0, 0, 0);
                    sunday.setUTCDate(sunday.getUTCDate() - sunday.getUTCDay());
                    if (+sunday <= anchor) sunday.setUTCDate(sunday.getUTCDate() + 7);
                    const duration = durationOf(entries);
                    const cycles = Math.floor((+sunday - anchor) / duration);
                    const cycleStart = anchor + cycles * duration;
                    let next = cycleStart;
                    for (const item of entries) {
                        if (next >= +sunday) break;
                        next += item.durationMs;
                    }
                    const shuffled = [...entries];
                    for (let i = shuffled.length - 1; i > 0; i--) {
                        const j = randomInt(i + 1);
                        [shuffled[i], shuffled[j]] = [shuffled[j], shuffled[i]];
                    }
                    if (shuffled.every((item, index) => item.itemId === entries[index].itemId)) {
                        const different = shuffled.findIndex(item => item.itemId !== shuffled[0].itemId);
                        if (different > 0) [shuffled[0], shuffled[different]] = [shuffled[different], shuffled[0]];
                    }
                    addRevision.run(id, next, cycle + cycles + Number(next > cycleStart),
                        JSON.stringify(shuffled), JSON.stringify(entries), 1);
                }
                saveOptions.run(id, current?.enabled ?? 1, current?.genre_key ?? null, JSON.stringify(rules));
                db.exec('COMMIT');
            } catch (error) {
                db.exec('ROLLBACK');
                throw error;
            }
            return { appliesAt: anchor };
        },
        enabled: id => options.get(id)?.enabled !== 0,
        configure(id, { enabled, rules, thumbnail, name }, now) {
            const channel = find.get(id);
            if (!channel) return undefined;
            const current = options.get(id);
            validateThumbnail(thumbnail);
            const cleanName = typeof name === 'string' ? name.trim() : '';
            if (name !== undefined && (!cleanName || cleanName.length > 100)) {
                throw new TypeError('Enter a channel name of up to 100 characters.');
            }
            if ((enabled !== undefined && typeof enabled !== 'boolean') ||
                (rules !== undefined && (!rules || typeof rules.randomEpisodes !== 'boolean' ||
                    !Number.isInteger(rules.episodesPerRun) || rules.episodesPerRun < 1 || rules.episodesPerRun > 20))) {
                throw new TypeError('Choose up to 20 episodes per run and sequential or random order.');
            }
            let appliesAt;
            if (rules) {
                const base = JSON.parse(channel.lineup);
                const duration = base.reduce((sum, item) => sum + item.durationMs, 0);
                const cycle = Math.max(0, Math.floor((now - channel.anchor) / duration) + 1);
                saveOrder.run(id, cycle, JSON.stringify(arrange(base, rules)));
                appliesAt = channel.anchor + cycle * duration;
            }
            saveOptions.run(id, enabled === undefined ? (current?.enabled ?? 1) : Number(enabled),
                current?.genre_key ?? null, rules ? JSON.stringify(rules) : (current?.rules ?? '{}'));
            if (name !== undefined) renameChannel.run(cleanName, id);
            if (thumbnail === '') removeArt.run(id);
            else if (thumbnail !== undefined) putArt.run(id, thumbnail);
            return { appliesAt };
        },
        weekly(id) {
            if (!find.get(id)) return undefined;
            return currentWeekly.all(id).map(({ id: slotId, weekday, minute, duration, lineup }) => {
                const saved = JSON.parse(lineup);
                const resetAt = saved.cadence ? latestSeriesReset.get(id, slotId).effective : undefined;
                const index = resetAt != null && resetAt <= Date.now() ? premiereIndex(saved.episodes) : saved.startIndex;
                return { id: slotId, weekday, minute, duration, programmes: saved.episodes?.length ?? saved.length,
                    cadence: saved.cadence, firstEpisode: saved.episodes?.[index]?.title, resetAt };
            });
        },
        resetRecurringSeries(id, now) {
            if (!find.get(id)) return undefined;
            const today = Math.floor(now / day) * day;
            const daysUntilMonday = (8 - new Date(today).getUTCDay()) % 7 || 7;
            const startsAt = today + daysUntilMonday * day;
            db.exec('BEGIN IMMEDIATE');
            try {
                const series = currentWeekly.all(id).filter(slot => JSON.parse(slot.lineup).cadence);
                for (const slot of series) saveSeriesReset.run(id, slot.id, startsAt);
                db.exec('COMMIT');
                return { count: series.length, startsAt };
            } catch (error) {
                db.exec('ROLLBACK');
                throw error;
            }
        },
        addWeekly(id, { weekday, minute: at, lineup, cadence, firstEpisode }, now) {
            if (!find.get(id)) return undefined;
            const entries = validateLineup(lineup);
            let saved = entries;
            let duration = durationOf(entries);
            if (cadence !== undefined) {
                if (!['weekly', 'daily', 'weekdays'].includes(cadence) || !entries[0].showId ||
                    entries.some(item => item.showId !== entries[0].showId)) {
                    throw new TypeError('Choose one TV show and a daily, weekday or weekly airtime.');
                }
                const episodes = [...new Map(entries.map(item => [item.itemId, item])).values()]
                    .sort((a, b) => a.season - b.season || a.episode - b.episode);
                const startIndex = episodes.findIndex(item => item.itemId === firstEpisode);
                if (startIndex < 0) throw new TypeError('Choose the episode that should air first.');
                duration = Math.max(...episodes.map(item => item.durationMs));
                saved = { cadence, episodes, startIndex };
            }
            if (!Number.isInteger(weekday) || weekday < 0 || weekday > 6 || !Number.isInteger(at) || at < 0 || at >= 1440 || duration > day) {
                throw new TypeError('Choose a UTC weekday, start time and a lineup of up to 24 hours.');
            }
            const rows = currentWeekly.all(id);
            if (rows.length >= 32) throw new TypeError('A channel can have up to 32 weekly slots.');
            const starts = slotDays(weekday, cadence).map(value => value * day + at * minute);
            for (const row of rows) {
                const others = slotDays(row.weekday, JSON.parse(row.lineup).cadence);
                const overlaps = others.some(value => [-7 * day, 0, 7 * day].some(shift => {
                    const other = value * day + row.minute * minute + shift;
                    return starts.some(start => start < other + row.duration && other < start + duration);
                }));
                if (overlaps) throw new TypeError('This airtime overlaps an existing slot.');
            }
            const slot = randomUUID();
            insertWeekly.run(slot, id, weekday, at, duration, now, JSON.stringify(saved));
            return { id: slot };
        },
        removeWeekly: (id, slot, now) => retireWeekly.run(now, id, slot).changes > 0,
        baseOccurrence(id, cycle, index) {
            if (!Number.isSafeInteger(cycle) || cycle < 0 || !Number.isSafeInteger(index) || index < 0) return undefined;
            const channel = find.get(id);
            if (!channel) return undefined;
            const versions = eras(channel);
            const position = versions.findLastIndex(era => era.cycle <= cycle);
            if (position < 0) return undefined;
            const era = versions[position];
            if (!era.repeat && cycle !== era.cycle) return undefined;
            const lineup = era.legacy ? entriesAt(channel, cycle) : era.lineup;
            const item = lineup[index];
            if (!item) return undefined;
            const offset = lineup.slice(0, index).reduce((sum, entry) => sum + entry.durationMs, 0);
            const startsAt = era.anchor + (cycle - era.cycle) * era.duration + offset;
            const nextAnchor = versions[position + 1]?.anchor ?? Infinity;
            if (!Number.isSafeInteger(startsAt) || startsAt >= nextAnchor) return undefined;
            return { ...item, startsAt, endsAt: Math.min(startsAt + item.durationMs, nextAnchor) };
        },
        occurrence(id, cycle, index) {
            if (!Number.isSafeInteger(cycle) || !Number.isSafeInteger(index)) return undefined;
            if (cycle >= weeklyCycle) {
                const start = (cycle - weeklyCycle) * minute;
                if (start > 8640000000000000 - day) return undefined;
                const slot = weeklyWindows(id, start, start + 1).find(row => row.start === start);
                if (!slot) return undefined;
                const ends = index === resumedIndex ? slot.end : start + durationOf(slot.lineup.slice(0, index + 1));
                const selection = index === resumedIndex ? ends : Math.max(start, ends - 1);
                return this.guide(id, selection, selection + 1, selection)?.find(entry => entry.id === id + '/' + cycle + '/' + index);
            }
            const entry = this.baseOccurrence(id, cycle, index);
            if (!entry) return undefined;
            return this.guide(id, entry.startsAt, entry.startsAt + 1, entry.startsAt)?.find(row => row.id === id + '/' + cycle + '/' + index);
        },
        guide(id, from, to, now) {
            const baseline = this.baseGuide(id, from, to, now);
            if (!baseline) return undefined;
            const earliest = Math.min(from, baseline[0]?.startsAt ?? from);
            const windows = weeklyWindows(id, earliest, to);
            return windows.length ? overlayWeekly(id, baseline, windows, from, to, now) : baseline;
        },
        baseGuide(id, from, to, now) {
            if (!Number.isSafeInteger(from) || !Number.isSafeInteger(to) ||
                from < 0 || to > 8640000000000000 - day || to <= from || to - from > 14 * day) {
                throw new TypeError('Guide range must be one to fourteen days or a smaller positive interval.');
            }
            const channel = find.get(id);
            if (!channel) return undefined;
            const entries = [];
            const versions = eras(channel);
            for (const [position, era] of versions.entries()) {
                const nextAnchor = versions[position + 1]?.anchor ?? Infinity;
                const end = Math.min(to, nextAnchor, era.repeat ? Infinity : era.anchor + era.duration);
                if (end <= Math.max(from, era.anchor)) continue;
                let cycle = era.cycle + Math.floor(Math.max(0, from - era.anchor) / era.duration);
                let startsAt = era.anchor + (cycle - era.cycle) * era.duration;
                while (startsAt < end) {
                for (const [index, media] of (era.legacy ? entriesAt(channel, cycle) : era.lineup).entries()) {
                    if (startsAt >= end) break;
                    const endsAt = Math.min(startsAt + media.durationMs, nextAnchor);
                    if (endsAt > from) {
                        const live = now >= startsAt && now < endsAt;
                        entries.push({
                            ...media, id: id + '/' + cycle + '/' + index, startsAt, endsAt, live,
                            offsetMs: live ? now - startsAt : 0,
                        });
                    }
                    startsAt = endsAt;
                }
                cycle++;
                }
            }
            return entries;
        },
        close: () => db.close(),
    };
}

