import { createHash, randomBytes, scrypt, timingSafeEqual } from 'node:crypto';
import { promisify } from 'node:util';
import { DatabaseSync } from 'node:sqlite';

const derive = promisify(scrypt);
const sessionLifetime = 12 * 60 * 60 * 1000;
// Remembered device sessions persist until they are revoked.
const rememberedSessionExpiry = Number.MAX_SAFE_INTEGER;
const usernamePattern = /^[a-z0-9][a-z0-9_.-]{2,47}$/;

function digest(value) {
    return createHash('sha256').update(value).digest('hex');
}

export function accountStore(filename) {
    const db = new DatabaseSync(filename);
    db.exec(`
        PRAGMA foreign_keys = ON;
        PRAGMA busy_timeout = 5000;
        CREATE TABLE IF NOT EXISTS viewer (
            name TEXT PRIMARY KEY,
            salt TEXT NOT NULL,
            hash TEXT NOT NULL
        ) STRICT;
        CREATE TABLE IF NOT EXISTS viewer_session (
            id TEXT PRIMARY KEY,
            viewer TEXT NOT NULL REFERENCES viewer(name) ON DELETE CASCADE,
            expires INTEGER NOT NULL
        ) STRICT;
        CREATE TABLE IF NOT EXISTS channel_denial (
            viewer TEXT NOT NULL REFERENCES viewer(name) ON DELETE CASCADE,
            channel TEXT NOT NULL,
            PRIMARY KEY (viewer, channel)
        ) STRICT;
        CREATE TABLE IF NOT EXISTS channel_watch (
            viewer TEXT NOT NULL REFERENCES viewer(name) ON DELETE CASCADE,
            channel TEXT NOT NULL,
            watched_ms INTEGER NOT NULL,
            last_at INTEGER NOT NULL,
            last_title TEXT NOT NULL,
            PRIMARY KEY (viewer, channel)
        ) STRICT;
        CREATE TABLE IF NOT EXISTS viewer_channel_preferences (
            viewer TEXT PRIMARY KEY REFERENCES viewer(name) ON DELETE CASCADE,
            body TEXT NOT NULL
        ) STRICT;
        CREATE TABLE IF NOT EXISTS playback_progress (
            viewer TEXT NOT NULL REFERENCES viewer(name) ON DELETE CASCADE,
            item TEXT NOT NULL,
            position INTEGER NOT NULL,
            PRIMARY KEY (viewer, item)
        ) STRICT;
    `);
    const getViewer = db.prepare('SELECT salt, hash FROM viewer WHERE name = ?');
    const listViewers = db.prepare('SELECT name FROM viewer ORDER BY name');
    const listDenials = db.prepare('SELECT viewer, channel FROM channel_denial ORDER BY channel');
    const listWatch = db.prepare('SELECT * FROM channel_watch ORDER BY watched_ms DESC, last_at DESC');
    const channelWatch = db.prepare(`SELECT COUNT(*) AS users, COALESCE(SUM(watched_ms), 0) AS watchedMs,
        MAX(last_at) AS lastAt FROM channel_watch WHERE channel = ?`);
    const saveWatch = db.prepare(`INSERT INTO channel_watch VALUES (?, ?, ?, ?, ?)
        ON CONFLICT(viewer, channel) DO UPDATE SET watched_ms = watched_ms + excluded.watched_ms,
        last_at = excluded.last_at, last_title = excluded.last_title`);
    const insertViewer = db.prepare('INSERT OR IGNORE INTO viewer (name, salt, hash) VALUES (?, ?, ?)');
    const deleteViewer = db.prepare('DELETE FROM viewer WHERE name = ?');
    const saveSession = db.prepare('INSERT INTO viewer_session (id, viewer, expires) VALUES (?, ?, ?)');
    const getSession = db.prepare('SELECT viewer, expires FROM viewer_session WHERE id = ? AND expires > ?');
    const destroySession = db.prepare('DELETE FROM viewer_session WHERE id = ?');
    const deleteExpired = db.prepare('DELETE FROM viewer_session WHERE expires <= ?');
    const denyChannel = db.prepare('INSERT OR IGNORE INTO channel_denial (viewer, channel) VALUES (?, ?)');
    const restoreChannel = db.prepare('DELETE FROM channel_denial WHERE viewer = ? AND channel = ?');
    const isDenied = db.prepare('SELECT 1 FROM channel_denial WHERE viewer = ? AND channel = ?');
    const positions = db.prepare('SELECT item, position FROM playback_progress WHERE viewer = ?');
    const savePosition = db.prepare(`INSERT INTO playback_progress VALUES (?, ?, ?)
        ON CONFLICT(viewer, item) DO UPDATE SET position = excluded.position`);
    const readPreferences = db.prepare('SELECT body FROM viewer_channel_preferences WHERE viewer = ?');
    const writePreferences = db.prepare('INSERT OR REPLACE INTO viewer_channel_preferences VALUES (?, ?)');
    const decoySalt = randomBytes(16).toString('hex');

    return {
        channelWatch: id => channelWatch.get(id),
        hasViewer: name => Boolean(getViewer.get(name)),
        channelPreferences: name => JSON.parse(readPreferences.get(name)?.body ?? '{}'),
        saveChannelPreferences(name, preferences) {
            writePreferences.run(name, JSON.stringify(preferences));
        },
        list() {
            const users = new Map(listViewers.all().map(({ name }) => [name, {
                name, removedChannels: [], watchedMs: 0, lastWatched: null, mostWatchedChannel: null,
            }]));
            for (const row of listDenials.iterate()) users.get(row.viewer).removedChannels.push(row.channel);
            for (const row of listWatch.iterate()) {
                const user = users.get(row.viewer);
                user.watchedMs += row.watched_ms;
                if (row.watched_ms > 0) user.mostWatchedChannel ??= row.channel;
                if (!user.lastWatched || row.last_at > user.lastWatched.at) {
                    user.lastWatched = { at: row.last_at, channel: row.channel, title: row.last_title };
                }
            }
            return Array.from(users.values());
        },
        async create(name, password) {
            if (typeof name !== 'string' || !usernamePattern.test(name) ||
                typeof password !== 'string' || password.length < 12 || password.length > 256) {
                throw new TypeError('Use a lowercase username of 3–48 characters and a password of 12–256 characters.');
            }
            const salt = randomBytes(16).toString('hex');
            const hash = await derive(password, salt, 64);
            return insertViewer.run(name, salt, hash.toString('hex')).changes > 0;
        },
        async login(name, password, remember = false) {
            if (typeof name !== 'string' || !usernamePattern.test(name) ||
                typeof password !== 'string' || password.length > 256) return undefined;
            const viewer = getViewer.get(name);
            const hash = await derive(password, viewer?.salt ?? decoySalt, 64);
            if (!viewer || !timingSafeEqual(hash, Buffer.from(viewer.hash, 'hex'))) return undefined;
            // An administrator can delete and recreate this username while scrypt runs.
            if (getViewer.get(name)?.salt !== viewer.salt) return undefined;
            const token = randomBytes(32).toString('hex');
            const expires = remember ? rememberedSessionExpiry : Date.now() + sessionLifetime;
            deleteExpired.run(Date.now());
            saveSession.run(digest(token), name, expires);
            return { token, expires };
        },
        identity(token) {
            if (typeof token !== 'string' || !/^[a-f0-9]{64}$/.test(token)) return undefined;
            const id = digest(token);
            const identity = getSession.get(id, Date.now());
            return identity ? { id, name: identity.viewer, expires: identity.expires } : undefined;
        },
        logout: id => destroySession.run(id),
        remove: name => deleteViewer.run(name).changes > 0,
        grant(name, channel, allowed) {
            if (typeof name !== 'string' || !getViewer.get(name)) return false;
            if (allowed) restoreChannel.run(name, channel);
            else denyChannel.run(name, channel);
            return true;
        },
        permitted: (name, channel) => !isDenied.get(name, channel),
        recordWatch: (name, channel, milliseconds, at, title) => saveWatch.run(name, channel, milliseconds, at, title),
        positions: name => new Map(positions.all(name).map(row => [row.item, row.position])),
        savePosition: (name, item, position) => savePosition.run(name, item, position),
        close: () => db.close(),
    };
}

