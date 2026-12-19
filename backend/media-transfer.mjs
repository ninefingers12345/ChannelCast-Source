import { pipeline } from 'node:stream/promises';
import { setTimeout as delay } from 'node:timers/promises';

export const singleRange = /^bytes=(?:[0-9]{1,20}-[0-9]{0,20}|-[0-9]{1,20})$/;
export const mediaType = /^(?:video\/|audio\/|text\/vtt(?:;|$)|application\/(?:octet-stream|mp4)(?:;|$))/i;

export async function mediaResponse(request, path, options) {
    const deadline = new AbortController();
    const timer = setTimeout(() => deadline.abort(), 30000);
    timer.unref();
    try {
        return await request(path, { ...options, signal: AbortSignal.any([options.signal, deadline.signal]) });
    } finally {
        clearTimeout(timer);
    }
}

export function mediaDelivery(bandwidthBps) {
    const bytesPerSecond = bandwidthBps / 8;
    // Allow an initial burst of 100 ms and pace bounded chunks thereafter.
    const quantum = Math.max(1024, Math.min(32768, Math.ceil(bytesPerSecond / 10)));
    let next = 0;
    let queue = Promise.resolve();
    function pace(length, signal) {
        const turn = queue.then(async () => {
            signal.throwIfAborted();
            const now = performance.now();
            const due = Math.max(now - 100, next) + length * 1000 / bytesPerSecond;
            if (due > now) await delay(due - now, undefined, { signal });
            next = due;
        });
        // A cancelled request releases its turn without reserving future bandwidth.
        queue = turn.catch(() => {});
        return turn;
    }

    return async function deliver(body, res, signal, stats) {
        if (!body) { res.end(); return; }
        const stalled = new AbortController();
        const stopStalled = () => stalled.abort();
        res.setTimeout(30000, stopStalled);
        try {
            await pipeline(body, async function* (source, { signal: transferSignal }) {
                const reader = source[Symbol.asyncIterator]();
                try {
                    for (;;) {
                        const timeout = setTimeout(stopStalled, 30000);
                        timeout.unref();
                        let value;
                        try { value = await reader.next(); }
                        finally { clearTimeout(timeout); }
                        if (value.done) break;
                        const chunk = value.value;
                        if (!bytesPerSecond) {
                            stats.bytes += chunk.byteLength;
                            yield chunk;
                            continue;
                        }
                        for (let offset = 0; offset < chunk.byteLength; offset += quantum) {
                            const part = chunk.subarray(offset, offset + quantum);
                            await pace(part.byteLength, transferSignal);
                            stats.bytes += part.byteLength;
                            yield part;
                        }
                    }
                } finally {
                    await reader.return?.();
                }
            }, res, { signal: AbortSignal.any([signal, stalled.signal]) });
        } finally {
            res.removeListener('timeout', stopStalled);
        }
    };
}
