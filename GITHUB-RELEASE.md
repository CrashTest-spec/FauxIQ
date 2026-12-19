# Release FauxIQ on GitHub

This checkout contains the Android TV app and the launcher that runs the same
APK in the Android Emulator on Mac or Windows. GitHub Actions checks navigation
and compiles the app. Build signed release assets locally.

## Set up the release repository

Push this checkout to a GitHub repository you manage. The app uses
`CrashTest-spec/FauxIQ` by default and follows stable releases from the public
GitHub Releases API. For a build that follows a different public repository,
set `FAUXIQ_UPDATE_REPOSITORY=OWNER/REPO` at build time. Users can also choose an
update source under **Extra → System Setup → App Updates → Change Repository**.

Keep your app signing key and all signing credentials in your local build
environment. For an in-place upgrade, the release signer must match the
installed APK. You can verify the first GitHub release against the last APK you
shared. Matching signers let Android keep the app's settings and account
sessions across updates.

The checkout includes the app license text and third-party notices. Review the
broadcaster logos and artwork for public redistribution before publishing the
APK. The bundled FFmpeg JNI build has its compiler flags, exact upstream source
version, archive checksum, rebuild instructions and license notices under
[third-party/media3-ffmpeg](third-party/media3-ffmpeg/README.md). The
[APK notices](app/src/main/assets/notices/media3-ffmpeg/NOTICE.txt) identify
the included third-party components.

## Build the release

Use JDK 17, Android SDK 35, Build Tools 35.0.0, Python 3 and Node.js. Increment
`versionCode` and set the matching `versionName` in
[`app/build.gradle`](app/build.gradle). Set these signing variables in your
local build environment using the signing key already used on the TV.

- `FAUXIQ_KEYSTORE`
- `FAUXIQ_KEYSTORE_PASSWORD`
- `FAUXIQ_KEY_ALIAS`
- `FAUXIQ_KEY_PASSWORD`

From the checkout root, run the following with your repository and previous
signed APK. The example version refers to this release.

```sh
node test-tv-ui.cjs
./gradlew :app:assembleRelease
python3 prepare-update.py /path/to/FauxIQ-2.3.21.apk \
  app/build/outputs/apk/release/app-release.apk \
  --build-tools "$ANDROID_HOME/build-tools/35.0.0" \
  --output-dir dist/v2.3.22
```

The packaging step checks Android application ID, signing certificate and
version code. It writes the following files to a new directory.

| Asset | Purpose |
| --- | --- |
| `FauxIQ-2.3.22.apk` | Android TV installation and in-app update |
| `FauxIQ-Desktop-2.3.22.zip` | Same APK plus Mac and Windows launchers |
| `fauxiq-update.json` | Version, byte count and SHA-256 for the in-app updater |

## Publish

1. Create a GitHub Release for the matching tag, for example `v2.3.22`.
2. Attach the APK, desktop ZIP and generated `fauxiq-update.json` assets from
   that directory. Keep their filenames as generated.
3. Include the corresponding third-party source for the published native
   binaries. For FFmpeg, use the source archive with the recorded checksum and
   the rebuild material in this checkout.
4. Check the release title and assets, then publish it as a stable release.
   App Updates follows the latest public stable release.

Test the update on a dedicated TV or emulator profile with the previous APK
already installed. Open **App Updates**, confirm the version, and complete the
Android installer prompt. On first use, Android may ask you to allow FauxIQ to
install updates. Once installation finishes, reopen FauxIQ and check that the
version, saved channels and sign-ins are present.

[GitHub Releases documentation](https://docs.github.com/en/repositories/releasing-projects-on-github/managing-releases-in-a-repository)
