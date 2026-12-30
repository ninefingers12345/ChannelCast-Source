# Media3 FFmpeg audio extension

ChannelCast uses the Apache-2.0 Media3 FFmpeg bridge from Plezy commit b3d4e66da12e340c8653c777f85aef5bb777ad97. The original source headers and licence notice are retained. It links to FFmpeg n8.0.1 from the existing ChannelCast mpv Android 2026.12.17 AAR. The build reuses the same libavcodec, libavutil and libswresample as mpv. It does not add a second FFmpeg build.

On Windows, install Android NDK r28c and use the pinned mpv AAR:

```powershell
./tests/Build-FfmpegAudio.ps1 -Ndk <ndk-r28c-directory> -MpvAar <mpv-android-2026.12.17.aar> -Output <output-directory>
```

The script validates the AAR and FFmpeg header archive, links for Android API 25, and emits four ABIs under the output directory's jniLibs. The compile target and ELF segment alignment are explicit. Set Gradle property channelcastFfmpegJniDir to that jniLibs path to include the bridge. The release task checks that a bridge exists for each requested ABI. ARM beta APKs contain armeabi-v7a and arm64-v8a. The matching native source, scripts, dependency manifest and notices for the existing AAR ship with ChannelCast's release.

Media3's platform renderer retains priority and checks sink capabilities. If the platform route cannot handle an exposed format, the FFmpeg extension checks whether the linked package contains the decoder and can output to the sink. Native decoding outputs PCM and does not preserve Atmos or DTS:X object metadata. The on-demand software fallback toggle applies when a player is created. Audio-only server conversion remains available. Supported codecs, passthrough and audio output modes still depend on the device and receiver. This bridge does not implement custom downmix matrices, passthrough options, new HDR processing or libass integration.

For verification, run the installed debug test build with tests/Check-PlexAudioPlayback.ps1 for DTS and with -SourceAudio truehd. The synthetic fixtures exercise H.264 video, preferred six-channel audio, alternate French AAC, direct playback, seeking and recorded FFmpeg decoder selection. The DTS run also exercises original-video Plex HLS audio conversion via manual selection and automatic fallback with local software decoding disabled. Device-specific licensing and codec patent analysis remain necessary for wider distribution. This document records build provenance and test scope.
