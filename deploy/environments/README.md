# ChannelCast release environments

| Environment | Android ID | Image alias | Proposed port | Docker volume |
| --- | --- | --- | --- | --- |
| Stable | `local.channelcast.tv` | `latest` | 38471 | `channelcast-stable-data` |
| Beta | `local.channelcast.tv.beta` | `beta` | 38473 | `channelcast-beta-data` |
| Alpha | `local.channelcast.tv.alpha` | `alpha` | 38474 | `channelcast-alpha-data` |
| Dev | `local.channelcast.tv.dev` | `dev` | 38475 | `channelcast-dev-data` |

These ports are provisional until checked on Unraid. The new Stable template creates a fresh volume. For an existing deployment, retain its existing service and storage until a stopped backup and restore have been verified.

## Private TV builds

Select an environment with `-PchannelcastEnvironment=dev` when building with Gradle. A local debug APK uses the local Android debug key. Keep the key and increment the environment's Android version code for an upgrade test. A production release uses `CHANNELCAST_KEYSTORE`, `CHANNELCAST_STORE_PASSWORD`, `CHANNELCAST_KEY_ALIAS` and `CHANNELCAST_KEY_PASSWORD` for Stable. Experimental release builds use the corresponding `CHANNELCAST_DEV_*`, `CHANNELCAST_ALPHA_*` or `CHANNELCAST_BETA_*` variables. Keep the signing keys outside the repo. Private CI release APK artifacts are unsigned until a separately configured signing step supplies the environment's key.

For Downloader, upload a verified signed APK to an existing authenticated or LAN-only HTTPS file endpoint on Unraid. Use a private URL such as `https://your-unraid-host/downloads/channelcast-dev.apk`. Restrict the endpoint to approved devices or your private network. Enter the direct URL in Downloader, then install. Confirm package ID, signature and checksum before serving the file. Avoid public URL shorteners for private downloads.

## Backend deployment and rollback

1. Check the proposed listener ports on Unraid. Create distinct secret files at the paths declared in the selected Compose file. Provide each environment its own admin key and provider credential.
2. Copy that environment's `.env.example` to a private `.env`. Set the exact approved image digest, provider and origin. Run `docker compose config --quiet` to validate the selected file, then start that environment.
3. Check its health endpoint from Unraid and verify the correct environment's accounts, channels and schedule. The default listener is loopback. Private viewers can use a separately approved proxy or explicit private-network listener for the selected environment.
4. Before an update, stop only the target environment. Back up its SQLite volume and configuration and preserve its previous image digest. Backup files and secret files belong in restricted storage.
5. Update only that environment's pinned digest. For rollback after a data migration, stop it and restore its saved volume before selecting the previous image. Validate the restored health endpoint, accounts and guide.

Promote the tested source revision and verified image digest through Dev, Alpha, Beta and Stable. Treat mutable tags as labels. Use independent Unraid update policies and require approval before Stable publication.
