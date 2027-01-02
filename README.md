# ChannelCast

ChannelCast turns Plex and Jellyfin libraries into scheduled TV channels. The project includes an Android TV and Fire TV app, a self-hosted streaming gateway, a browser administration portal, a Windows playback lab and a standalone Android playback diagnostic lab.

## Install on Fire TV

Enter your existing ChannelCast code in Downloader, or enter the permanent APK URL below. Install over the main ChannelCast app to retain its saved connections and settings. Playback Lab is a separate app.

[Download ChannelCast-TV.apk](https://github.com/ninefingers12345/ChannelCast/releases/latest/download/ChannelCast-TV.apk)

In ChannelCast, go to **Settings → Playback Settings → Playback engine → mpv (experimental)**. This mode supports original-quality direct Plex playback. Press OK to pause or resume, Left or Right to seek, and Back to return to the guide. Media3 remains the default and supports the complete guide and playback experience.

## Build Android TV and Playback Lab

Install JDK 17 or later, Gradle 8.11.1 and Android SDK Platform 36. Set ANDROID_HOME or configure a local tv/local.properties file. Run these commands from the repository root.

```sh
gradle -p tv :app:assembleDebug :plex-baseline:assembleDebug
```

Development APKs use a local debug key. Official downloads use the previously established production signing key.

## Run the self-hosted gateway

Copy .env.example to .env, set your Plex or Jellyfin server address and place the server token and a separate admin key in the local files named in .env. Choose plex or jellyfin as the provider. Run docker compose up -d --build. The default Compose port is bound to loopback. Open http://127.0.0.1:38471/admin/ on the host. See .env.example for the default port and connection variables.

In the portal, use **Channels → Auto-build channels** to scan selected libraries, review suggestions, and choose which channels to create. Use **Channel Builder** for a hand-picked lineup. In a channel’s **Scheduling** tab, use **At an exact time** to queue future lineup changes in chronological order. Times are shown in the browser’s local time zone. An exact change can end the on-air programme early. **At a programme boundary** preserves the on-air programme and replaces upcoming lineup changes. **Play once** leaves the channel off air when the lineup ends unless another lineup is queued.

Use **Scheduling → Weekly time slots** to play the current draft once at a fixed UTC weekday and time each week. A slot takes precedence over the regular schedule while it plays. Slots on the same channel cannot overlap. Open **Users → Shared favourites and channel order** to manage what a signed-in user sees across compatible gateway-connected TV apps. Collection suggestions are optional in the auto-build preview.

TV clients signed in to the ChannelCast gateway use these server-managed schedules. A TV connected directly to Plex or Jellyfin keeps its own local channel database.

Run backend tests with node --test tests/*.test.mjs. Run the portal smoke test with node tests/admin-browser.mjs.

## License

ChannelCast source in this repository is licensed under GPL-3.0-only. See [LICENSE](LICENSE). The public source is a clean snapshot of the release and includes build scripts and test fixtures.

The Android application bundles the io.github.makd:mpv-android:2026.12.17 build. The matching bindings, patches, dependency pins and build instructions are available in the [native source tree](https://github.com/MakD/mpv-build/tree/6955cbb42cd5ac675785ec1aa3e355626e6a8944) and from the release. The APK includes native library notices under assets/licenses. Android Media3 is available from the [version 1.11.0 source tree](https://github.com/androidx/media/tree/1.11.0).

ChannelCast is unaffiliated with Plex, Jellyfin and Plezy.

## Beta development

The stable Fire TV build is v0.93.8. Use the beta branch for experimental changes. Build the beta with its separate Android application ID so it can be installed alongside the stable app.

```sh
gradle -p tv :app:assembleDebug -PchannelcastEnvironment=beta -PjellycastVersionName=0.93.9-beta.1 -PjellycastVersionCode=17
```

For every beta update, publish the signed beta APK as ChannelCast-TV-Beta.apk in the latest release of this source repository. Attach the checksum, channelcast-update.json and corresponding source. GitHub must treat that release as latest here so the [permanent beta Downloader URL](https://github.com/ninefingers12345/ChannelCast-Source/releases/latest/download/ChannelCast-TV-Beta.apk) consistently serves the newest beta. Verify the downloaded APK has the beta package ID and expected version. Keep the stable release and updater metadata in the separate ChannelCast distribution repository.

Before publishing a beta, run `./release/Check-BetaUpgrade.ps1 -Apk path/to/ChannelCast-TV-Beta.apk -UpdateManifest channelcast-update.json` on Windows. It compares the candidate with the current beta download and rejects a change to the package ID or signing certificate, or a versionCode that does not increase. Keep the beta install in place when upgrading so Android retains its per-connection channel databases. Catalogue refresh may rebuild schedules, but custom channel definitions live in the database settings table. Clearing app storage, uninstalling, or explicitly removing a media-server connection can erase its local channel data.

Beta **0.93.9-beta.80 (100)** updates in place from beta.78 and beta.79. Use Downloader code **1596816** or the permanent beta download above. See the [beta.80 changelog and testing limitations](release/beta.80-notes.md).
