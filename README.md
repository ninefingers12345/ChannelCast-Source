# ChannelCast

ChannelCast turns Plex and Jellyfin libraries into scheduled TV channels. The project includes an Android TV and Fire TV app, the self-hosted ChannelCast Server App with a browser administration portal, a Windows playback lab and a standalone Android playback diagnostic lab.

Start with the [ChannelCast downloads and project overview](https://github.com/ninefingers12345/ChannelCast) for TV installation, direct and managed modes, and comparisons with QuasiTV, dizqueTV and Tunarr. This repository contains the source and build instructions. Download the [ChannelCast Server App package](https://github.com/ninefingers12345/ChannelCast/releases/latest/download/ChannelCast-Server-App.zip) for Windows and Docker.

## Install on Fire TV

Enter your existing ChannelCast code in Downloader, or enter the permanent APK URL below. Install over the main ChannelCast app to retain its saved connections and settings. Playback Lab is a separate app.

[Download ChannelCast-TV.apk](https://github.com/ninefingers12345/ChannelCast/releases/latest/download/ChannelCast-TV.apk)

In ChannelCast, go to **Settings → Playback Settings → Playback engine → mpv (experimental)**. This mode supports original-quality direct Plex playback. Press OK to pause or resume, Left or Right to seek, and Back to return to the guide. Media3 remains the default and supports the complete guide and playback experience.

## Build Android TV and Playback Lab

Install JDK 17 or later, Gradle 8.11.1 and Android SDK Platform 36. Set ANDROID_HOME or configure a local tv/local.properties file. Run these commands from the repository root.

```sh
gradle -p tv :app:assembleDebug :plex-baseline:assembleDebug
```

Development APKs use a local debug key. Stable TV downloads use the production signing key. Beta downloads use the existing beta signing certificate and can be installed alongside stable.

<a name="run-the-self-hosted-gateway"></a>

## Run the ChannelCast Server App

Copy [`.env.example`](.env.example) to `.env`, set your Plex or Jellyfin server address and place the server token and a separate admin key in the local files named in .env. Choose plex or jellyfin as the provider. Run docker compose up -d --build. The default Compose port is bound to loopback. The admin portal is served at http://127.0.0.1:38471/admin/ and requires an authenticated local admin handoff. See .env.example for the default port and connection variables.

Run Server App tests with `node --test tests/*.test.mjs`.

## License

ChannelCast source in this repository is licensed under GPL-3.0-only. See [LICENSE](LICENSE). The public source is a clean snapshot of the release and includes build scripts and test fixtures.

The Android application bundles the io.github.makd:mpv-android:2026.12.17 build. The matching bindings, patches, dependency pins and build instructions are available in the [native source tree](https://github.com/MakD/mpv-build/tree/6955cbb42cd5ac675785ec1aa3e355626e6a8944) and from the release. The APK includes native library notices under assets/licenses. Android Media3 is available from the [version 1.6.1 source tree](https://github.com/androidx/media/tree/1.6.1).

ChannelCast is unaffiliated with Plex, Jellyfin and Plezy.
