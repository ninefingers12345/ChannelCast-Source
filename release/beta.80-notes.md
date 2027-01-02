# ChannelCast TV Beta 0.93.9-beta.80 (100)

- Native Plex and Jellyfin search uses a dedicated request queue, so background Home refreshes cannot delay search requests in the same queue. The change applies to the first results and subsequent pages.
- Cached Home results are discarded if the user navigates away before they arrive.
- During on-demand playback, tap Left or Right for a short skip, or hold to scrub progressively faster and release to seek.
- Plex Live TV recovery respects server-directed retry delays and limits alternate-route probes. Diagnostics provide more detail about HTTP failures without exposing credentials.

Install over your existing beta with Downloader code **1596816** or the in-app updater. The beta uses package `local.channelcast.tv.beta`. The signed upgrade from private beta.79 retained representative settings. The published beta.78 APK and beta.80 use the same package and signing certificate.

Controlled tests passed native search and paging, repeated Plex 503 recovery, startup destinations, Jellyfin Watchlist operations and Live TV/Media Browser switching. The source of the recurring Fire TV HTTP 503 remains unconfirmed. High-bitrate playback quality, the original large-file allocation failure, periodic stutter and Heat audio-only playback remain open.

The APK was built from commit `a6b3c7e9881b67e00c519226c3997891a9847889`.
