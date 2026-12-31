# ChannelCast TV Beta 0.93.9-beta.74 (94)

- Live TV endpoint recovery now re-resolves the current scheduled programme and retries it over fresh media transport after cooldown. Persistent outages have a bounded retry budget. The EPG schedule stays intact, and manual tuning remains available.
- Diagnostics distinguish network startup stages and the first rendered video frame.
- Libraries retains the selected library's focus while changing shelves. Search can open before loading the cached catalogue.
- Watchlist displays provider-backed media in a vertically scrolling six-column poster grid.
- Media Browser removes the source-resolution caption, quality badge and duplicate timing above the timeline. More Options removes the duplicate View Details entry.
- Media Browser startup can proceed before a missing guide is regenerated.

Physical Fire TV testing, sustained Live TV playback, provider-native Search, full Watchlist validation, and equivalent startup and Categories benchmarks remain open. The beta.72 Fire TV trace showed successful manual recovery, and the cause of the original interruption was not captured.

Intentional Plex range cancellation has its own diagnostic classification and does not enter playback recovery.
