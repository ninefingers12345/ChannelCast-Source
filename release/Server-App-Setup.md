# ChannelCast Server App v1.0

Use the Server App to build detailed channel schedules and share them with viewers. The TV app can also connect directly to Plex or Jellyfin. A TV signed in to the Server App uses the channels, guide and access permissions you set in the browser.

## Windows setup

Install Node.js 26 and VLC. Use the existing Windows launcher from PowerShell. The launcher asks for the media server token locally and opens the ChannelCast Windows window. Select **Admin portal** there to open the authenticated browser session.

```powershell
.\Start-JellyCast.ps1 -ServerOrigin 'http://127.0.0.1:32400' -Provider plex
```

For Jellyfin, use its origin and `-Provider jellyfin`. Use a separate data directory when running alongside an existing installation. The launcher respects `JELLYCAST_DATA_DIRECTORY` and accepts `-Port` in the range 38470–38479.

## Docker setup

Copy `.env.example` to `.env`. Configure your provider origin and the two local secret paths, then run `docker compose up -d --build`. The default administrator port is loopback only. Use the same local administrator handoff as your existing deployment. For a manual handoff, submit an authenticated POST to `/lab/admin-ticket` from the server host and open the returned URL immediately. Keep the admin key and ticket in your local environment.

