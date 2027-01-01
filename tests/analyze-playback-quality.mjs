import { readFile } from 'node:fs/promises';

const [file, fpsText] = process.argv.slice(2);
const fps = Number(fpsText);
if (!file || !Number.isFinite(fps) || fps <= 0) {
    throw new Error('Usage: node tests/analyze-playback-quality.mjs <endurance log> <verified source fps>');
}

const log = await readFile(file, 'utf8');
const samples = log.split(/\r?\n/).filter(line => /\belapsed_ms=\d+ position_ms=\d+/.test(line))
    .map(line => Object.fromEntries(Array.from(line.matchAll(/(\w+)=(-?\d+(?:\.\d+)?)/g),
        ([, key, value]) => [key, Number(value)])));
if (samples.length < 2 || samples.some(({ elapsed_ms, position_ms, dropped_frames, buffering_events }) =>
    ![elapsed_ms, position_ms, dropped_frames, buffering_events].every(Number.isFinite))) {
    throw new Error('Expected one run with at least two complete playback samples.');
}
const first = samples[0];
const last = samples.at(-1);
if (samples.some((sample, index) => index > 0 && (
    sample.elapsed_ms <= samples[index - 1].elapsed_ms ||
    sample.dropped_frames < samples[index - 1].dropped_frames))) {
    throw new Error('Elapsed time and cumulative drop count must belong to one monotonic run.');
}

const intervals = samples.slice(1).map((sample, index) => {
    const previous = samples[index];
    const playbackSeconds = (sample.position_ms - previous.position_ms) / 1000;
    const wallSeconds = (sample.elapsed_ms - previous.elapsed_ms) / 1000;
    const dropped = sample.dropped_frames - previous.dropped_frames;
    return {
        endingSecond: sample.elapsed_ms / 1000,
        dropped,
        dropsPerWallSecond: dropped / wallSeconds,
        mediaClockDriftMs: (playbackSeconds - wallSeconds) * 1000,
        bufferingEvents: sample.buffering_events - previous.buffering_events,
    };
});

const limitSeconds = 1200;
const checkpoints = [];
for (let second = limitSeconds; second <= last.elapsed_ms / 1000; second += limitSeconds) {
    const candidates = intervals.filter(interval => Math.abs(interval.endingSecond - second) <= 90);
    checkpoints.push({ second, intervals: candidates });
}

const positionAdvanceMs = last.position_ms - first.position_ms;
const expectedSourceFrames = positionAdvanceMs * fps / 1000;
const droppedEvents = last.dropped_frames - first.dropped_frames;
const ranges = {};
for (const field of ['pss_kib', 'java_heap_bytes', 'native_heap_bytes', 'graphics_kib', 'gc_count', 'gc_freed_bytes']) {
    const known = samples.map(sample => sample[field]).filter(Number.isFinite);
    if (known.length) ranges[field] = {
        first: known[0], last: known.at(-1), min: Math.min(...known), max: Math.max(...known),
    };
}

function delta(field) {
    if (!Number.isFinite(first[field]) || !Number.isFinite(last[field]) || first[field] < 0 || last[field] < first[field])
        return null;
    return last[field] - first[field];
}

console.log(JSON.stringify({
    samples: samples.length,
    reportedCompletion: /completed minutes=/.test(log),
    elapsedMs: last.elapsed_ms - first.elapsed_ms,
    positionAdvanceMs,
    expectedSourceFrames,
    droppedEvents,
    eventDropsAsPercentOfExpectedSource: expectedSourceFrames > 0 ? 100 * droppedEvents / expectedSourceFrames : null,
    rendererOutputFrames: delta('rendered'),
    decoderDroppedFrames: delta('decoder_dropped'),
    decoderSkippedFrames: delta('decoder_skipped'),
    decoderInitializations: delta('decoder_inits'),
    bufferingEvents: delta('buffering_events'),
    bufferingMs: delta('buffering_ms'),
    worstInterval: intervals.reduce((worst, item) => item.dropsPerWallSecond > worst.dropsPerWallSecond ? item : worst),
    checkpoints,
    memory: ranges,
}, null, 2));
