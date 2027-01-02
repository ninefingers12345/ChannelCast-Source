# ChannelCast TV Beta 0.93.9-beta.82 (102)

- Plex bounded-range playback reuses healthy HTTP connections and retries the same range once on a fresh connection if the peer closes before sending response headers.
- Media3 can refill earlier on eligible Plex range streams when recent delivery, estimated media bitrate and Java heap headroom support it. The supplemental buffer is bounded and disabled under memory pressure.
- Range-worker cancellation and decoder events are isolated to their playback session. The diagnostics writer limits queued work.

Install over beta.80 with Downloader code **1596816** or the in-app updater. Keep the existing installation to retain saved settings.

Controlled development tests exercised 1080p playback and HTTP 502, 503 and 504 recovery. The original Fire TV starvation, codec rejection and physical HTTP 503 incidents remain under investigation. Automatic Media3-to-libmpv fallback and disk-backed buffering are still outstanding.
