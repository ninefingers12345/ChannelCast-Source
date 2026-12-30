import { spawn, execFileSync } from 'node:child_process';
import { createWriteStream, mkdirSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { createInterface } from 'node:readline';

const [serial, output, minutes = '480', mode = 'channelcast', appPackage = 'local.channelcast.tv.beta'] = process.argv.slice(2);
const independent = mode === 'independent';
const duration = Number(minutes) * 60_000;
if (!serial || !output || !Number.isFinite(duration) || duration < 60_000 || !['independent', 'channelcast'].includes(mode) || !/^([a-zA-Z][a-zA-Z0-9_]*\.)+[a-zA-Z][a-zA-Z0-9_]*$/.test(appPackage)) {
    throw new Error('Usage: node tests/tv-playback-soak.mjs <ADB serial> <new log directory> [minutes] [channelcast|independent] [ChannelCast package]');
}
mkdirSync(output);
const adb = join(process.env.ANDROID_HOME, 'platform-tools', process.platform === 'win32' ? 'adb.exe' : 'adb');
const log = createWriteStream(join(output, 'playback.log'));
const memory = createWriteStream(join(output, 'memory.log'));
const capture = spawn(adb, ['-s', serial, 'logcat', '-T', '1', '-v', 'monotonic', '-s',
    ...(independent ? ['PlaybackBaseline'] : ['ChannelCastSoak', 'JellyCastPlayback']), 'AndroidRuntime'], { stdio: ['ignore', 'pipe', 'inherit'] });
const started = performance.now();
let lastProgress = started;
let lastSample;
let maxGap = 0;
let advanced = 0;
let fatal = 0;
let unexpectedStop = 0;
let handoffs = 0;
let recoveries = 0;
let recoveryFrames = 0;
let bufferingCount = 0;
let bufferingTotal = 0;
let bufferingMax = 0;

createInterface({ input: capture.stdout }).on('line', line => {
    log.write(line + '\n');
    if (line.includes('FATAL EXCEPTION')) fatal++;
    if (/handoff .*first_frame_ms=/.test(line)) handoffs++;
    if (/recovery programme=/.test(line)) recoveries++;
    if (/recovery .*first_frame_ms=/.test(line)) recoveryFrames++;
    const buffering = /buffering_ms=(\d+)/.exec(line);
    if (buffering) {
        const ms = Number(buffering[1]);
        bufferingCount++;
        bufferingTotal += ms;
        bufferingMax = Math.max(bufferingMax, ms);
    }
    if (independent && /release_requested| state=\w+->(?:FAILED|STOPPED)/.test(line)) unexpectedStop++;
    const sample = independent
        ? /session=([a-f0-9-]+).*sample position_ms=(\d+).*playing=true/.exec(line)
        : /revision=(\d+) position_ms=\d+ advancing_ms=(\d+).*playing=true/.exec(line);
    if (!sample) return;
    const played = Number(sample[2]);
    if (lastSample) {
        const delta = sample[1] === lastSample.revision ? played - lastSample.played : played;
        if (delta > 0 && (!independent || (sample[1] === lastSample.revision && delta <= 15000))) {
            const now = performance.now();
            maxGap = Math.max(maxGap, now - lastProgress);
            advanced += delta;
            lastProgress = now;
        }
    }
    lastSample = { revision: sample[1], played };
});

const stats = setInterval(() => {
    try {
        const info = execFileSync(adb, ['-s', serial, 'shell', 'dumpsys', 'meminfo', independent ? 'local.channelcast.plexbaseline' : appPackage],
            { encoding: 'utf8', timeout: 4000 });
        memory.write(new Date().toISOString() + ' ' + (info.match(/TOTAL PSS:.*$/m)?.[0] ?? 'unavailable') + '\n');
    } catch {
        memory.write(new Date().toISOString() + ' unavailable\n');
    }
}, 30_000);
let completed = false;
const timer = setTimeout(() => { completed = true; capture.kill(); }, duration);
capture.on('error', error => { console.error(error); process.exitCode = 1; });
capture.on('close', () => {
    clearTimeout(timer);
    clearInterval(stats);
    log.end();
    memory.end();
    maxGap = Math.max(maxGap, performance.now() - lastProgress);
    const report = { requestedMs: duration, observedMs: Math.round(performance.now() - started), advanced,
        maxGap: Math.round(maxGap), handoffs, recoveries, recoveryFrames, bufferingCount, bufferingTotal, bufferingMax, fatal, unexpectedStop, mode,
        pass: completed && advanced >= duration * 0.97 - 5000 && maxGap <= 15_000 && fatal === 0 && unexpectedStop === 0 };
    writeFileSync(join(output, 'report.json'), JSON.stringify(report, null, 2) + '\n');
    console.log(report);
    if (!report.pass) process.exitCode = 1;
});
