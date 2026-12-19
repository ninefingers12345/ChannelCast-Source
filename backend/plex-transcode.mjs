import { randomBytes } from 'node:crypto';
import { hlsSession } from './hls-session.mjs';

const transcode = '/video/:/transcode/universal/';

export function transcodeSession({ id, item, base, request, token }) {
    const upstreamId = randomBytes(16).toString('hex');
    const resourceRoot = transcode + 'session/' + upstreamId + '/';
    const headers = {
        'X-Plex-Platform': 'Generic',
        'X-Plex-Client-Profile-Name': 'Generic',
        'X-Plex-Session-Identifier': upstreamId,
        'X-Plex-Client-Profile-Extra':
            'add-transcode-target(type=videoProfile&context=streaming&protocol=hls&container=mpegts&videoCodec=h264&audioCodec=aac)',
    };
    const query = new URLSearchParams({
        path: '/library/metadata/' + item, mediaIndex: '0', partIndex: '0',
        protocol: 'hls', session: upstreamId, directPlay: '0', directStream: '0',
        directStreamAudio: '0', autoAdjustQuality: '0', videoResolution: '1280x720',
        maxVideoBitrate: '2000', videoBitrate: '2000', videoQuality: '75',
    });
    const start = transcode + 'start.m3u8?' + query;

    async function prepare(signal) {
        const result = await request(transcode + 'decision?' + query, { headers, signal });
        if (!result.ok) {
            await result.body?.cancel();
            throw new Error('Plex refused transcode negotiation.');
        }
        const decision = (await result.json()).MediaContainer;
        if (String(decision?.transcodeDecisionCode ?? decision?.generalDecisionCode) !== '1001') {
            throw new Error('Plex did not approve conversion.');
        }
        return start;
    }

    async function control(command) {
        const result = await request(transcode + command + '?session=' + upstreamId, {
            headers, signal: AbortSignal.timeout(2500),
        });
        await result.body?.cancel();
        if (!result.ok && result.status !== 404) throw new Error('Plex rejected transcode control.');
    }

    return hlsSession({
        id, base, request, token, headers, prepare,
        validResource: target => target.pathname.startsWith(resourceRoot),
        pingProvider: () => control('ping'),
        async stopProvider() {
            try { await control('stop'); }
            catch { await control('stop'); }
        },
    });
}