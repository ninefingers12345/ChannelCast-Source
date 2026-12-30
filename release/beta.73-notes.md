# ChannelCast TV Beta 0.93.9-beta.73 (93)

## What's new

- View and edit the native Plex Watchlist, keep unavailable entries visible, and preview an opt-in migration of legacy Plex entries.
- Select a Jellyfin playlist or create a private Watchlist playlist for movies and individual episodes. Jellyfin favourites keep their existing purpose.
- Pin, reorder or hide sidebar entries from Settings → Customise Sidebar. Settings remains available and library preferences are retained.
- Larger library selector tiles, Hero Banner Content under Appearance, cached source choices, and provider-backed sorting before pagination.
- Inspect file and track information separately for each available media version. Selecting a version for playback is still under development.
- Back from nested Playback Settings returns to More Options. Diagnostics is under About.
- Contextual Skip Intro uses provider markers in Media3 and the Plex libmpv direct-play route. The native route still needs live validation.
- Temporary sequential episode playback leaves the guide schedule intact. Watched-status edits preserve the current series page.
- Playback diagnostics include more specific teardown, source-replacement and engine events.

## Testing and limitations

The exact signed APK was installed over beta.72 in an isolated Android emulator and retained representative seeded preferences. Release assembly, lint, the signed launch smoke test, 24 backend tests and targeted Android fixtures passed.

This beta is for physical TV and live Plex/Jellyfin testing. Watchlist cross-client behaviour, Jellyfin legacy migration, codec and endurance coverage, native libmpv playback and fallback, performance benchmarks, 1080p/4K layouts, remaining remote navigation and watched-status cases, fully populated account/channel data retention, and the Fire OS launcher tile still need validation. Provider sorting choices vary. Release lint reports an existing Kotlin metadata compatibility warning.
