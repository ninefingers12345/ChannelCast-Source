# ChannelCast Server App Beta

This package is for reviewing the Server App alongside ChannelCast TV Beta. The TV app can also connect directly to Plex or Jellyfin. A TV signed in to the Server App uses the channels, guide and access permissions you set in the browser.

## Windows review

Install Node.js 26 and VLC. Use the existing Windows launcher from PowerShell. The launcher asks for the media server token locally and opens the ChannelCast Windows window. Select **Admin portal** there to open the authenticated browser session.

```powershell
.\Start-JellyCast.ps1 -ServerOrigin 'http://127.0.0.1:32400' -Provider plex
```

For Jellyfin, use its origin and `-Provider jellyfin`. Use a separate data directory when reviewing alongside an existing installation. The launcher respects `JELLYCAST_DATA_DIRECTORY` and accepts `-Port` in the range 38470–38479.

## Docker review

Copy `.env.example` to `.env`. Configure your provider origin and the two local secret paths, then run `docker compose up -d --build`. The default administrator port is loopback only. Use the same local administrator handoff as your existing deployment. For a manual handoff, submit an authenticated POST to `/lab/admin-ticket` from the server host and open the returned URL immediately. Keep the admin key and ticket in your local environment.

## What to verify

- Open the dashboard, TV guide, and a large channel directory.
- Create and adjust a lineup in Channel Builder. Check the preview, exact starts, weekly slots, and sequential episodes.
- In a saved channel, open **Scheduling**, select a programme in the timeline, and choose **Audio and subtitles**. Save a film or episode preference, then play it on a Beta TV signed in as a viewer.
- Connect one Beta TV directly to Plex or Jellyfin and check the default and remembered subtitle rules there as well.
- On the TV, press Up from On Now to read programme details. Press Back and check that focus returns to the same card.
- Browse from What’s On through Channel Management and Channel Builder and press Back through each level while a programme plays.

The Server App adds one SQLite table for media track preferences. Existing channel schedules, library selections and accounts remain in their existing tables.
