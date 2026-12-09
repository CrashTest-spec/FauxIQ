# Media3 FFmpeg audio decoder

FauxIQ uses the AndroidX Media3 1.9.4 FFmpeg audio renderer and JNI adapter
under the Apache License 2.0. The Java codec map also directs MPEG layers I and II
to their respective FFmpeg decoders. The renderer uses FFmpeg 8.1.2 audio
decoding code under the GNU Lesser General Public License 2.1 or later.
[AndroidX renderer source](https://github.com/androidx/media/tree/1.9.4/libraries/decoder_ffmpeg) · [FFmpeg source archive](https://ffmpeg.org/releases/ffmpeg-8.1.2.tar.xz)

The build enables AAC, MPEG audio layers I–III, AC-3, E-AC-3, TrueHD, MLP, DTS,
Vorbis, Opus, AMR, FLAC, ALAC and G.711 decoding. The platform player also
supports PCM and can provide AC-4 on compatible devices. Media3 still needs to
recognise the container. The software renderer sends decoded PCM to Android.
Dolby Atmos and DTS:X object rendering depend on the device and audio setup.
[Media3 supported formats](https://developer.android.com/media/media3/exoplayer/supported-formats)

## Rebuild

Use Android NDK r28c with the unmodified FFmpeg 8.1.2 source archive.
Its SHA-256 is
`464beb5e7bf0c311e68b45ae2f04e9cc2af88851abb4082231742a74d97b524c`.
The build script lists the exact flags and decoder set.

```sh
tar -xf ffmpeg-8.1.2.tar.xz
bash third-party/media3-ffmpeg/build.sh /path/to/android-ndk-r28c ffmpeg-8.1.2
./gradlew :app:assembleDebug
```

The script builds separate libraries for arm64-v8a, armeabi-v7a, x86_64 and x86.
The JNI adapter is a shared library with static FFmpeg components. Rebuilding
it from the corresponding source above allows relinking with modified FFmpeg.
Each compiled library is aligned for 16 KiB pages. The APK contains the license
texts under `assets/notices/media3-ffmpeg/`.
