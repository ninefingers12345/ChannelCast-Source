import { mkdtempSync, writeFileSync, rmSync, rmdirSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { spawnSync } from 'node:child_process';
import { DatabaseSync } from 'node:sqlite';

const serial = process.argv[2];
if (!/^emulator-[0-9]+$/.test(serial ?? '')) throw new Error('Use a dedicated Android emulator.');
const adb = join(process.env.ANDROID_HOME, 'platform-tools', process.platform === 'win32' ? 'adb.exe' : 'adb');
const app = 'local.jellycast.tv';
function device(args, optional = false) {
    const command = spawnSync(adb, ['-s', serial, ...args], {maxBuffer: 64 * 1024 * 1024});
    if (command.status !== 0 && !optional) throw new Error('ADB fixture operation failed.');
    return command.status === 0 ? command.stdout : null;
}

device(['shell', 'am', 'force-stop', app]);
const prefs = device(['exec-out', 'run-as', app, 'cat', 'shared_prefs/jellycast-connections.xml']).toString();
const active = /<string name="active">([a-f0-9-]{36})<\/string>/.exec(prefs)?.[1];
if (!active) throw new Error('The emulator has no saved fixture connection.');
const name = 'jellycast-direct-' + active + '.sqlite';
const path = 'databases/' + name;
const working = mkdtempSync(join(tmpdir(), 'jellycast-guide-test-'));
const local = join(working, name);
const remote = '/data/local/tmp/' + name;
try {
    writeFileSync(local, device(['exec-out', 'run-as', app, 'cat', path]));
    const wal = device(['exec-out', 'run-as', app, 'cat', path + '-wal'], true);
    if (wal?.length) writeFileSync(local + '-wal', wal);
    const db = new DatabaseSync(local);
    const count = Number(db.prepare('SELECT COUNT(*) AS count FROM channel').get().count);
    if (count < 1 || !db.prepare("SELECT value FROM settings WHERE name='libraries'").get())
        throw new Error('Expected playable channels and saved libraries in the test fixture.');
    db.exec("BEGIN; UPDATE channel SET lineup = '{unreadable'; COMMIT; PRAGMA wal_checkpoint(TRUNCATE); PRAGMA journal_mode=DELETE;");
    db.close();
    device(['push', local, remote]);
    device(['shell', 'run-as', app, 'cp', remote, path]);
    device(['shell', 'run-as', app, 'rm', '-f', path + '-wal', path + '-shm', path + '-journal']);
    console.log('Damaged ' + count + ' cached schedules while preserving the fixture connection, media and settings.');
} finally {
    device(['shell', 'rm', '-f', remote], true);
    for (const suffix of ['', '-wal', '-shm', '-journal']) rmSync(local + suffix, {force: true});
    rmdirSync(working);
}
