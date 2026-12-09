# FauxIQ desktop launcher

This launcher opens the same FauxIQ APK that runs on Android TV. It starts an Android TV virtual device, installs the app in place and opens the guide. Your Android Emulator profile retains its app settings and sign-in between launches.

For updates, open the newer bundle using the same Android Emulator profile. Hubbl and Box Office sign-ins and local viewing progress belong to that profile. Keep the existing profile and its data when replacing the bundle.

## Set up once

1. Install Android Studio, Android Emulator and Android SDK Platform-Tools. Install Python 3.8 or later.
2. In Android Studio’s Device Manager, create a TV (1080p) profile named `FauxIQ_TV`. Use a supported Android TV image matching your processor. Android TV 14 with an ARM64 image is the Mac test configuration.
3. In the desktop bundle, open `FauxIQ.command` on Mac or `FauxIQ.bat` on Windows. You can also run `python3 FauxIQ.py` from a terminal. Keep the bundled `FauxIQ.apk` alongside the launcher files.

Run `python3 FauxIQ.py --list-avds` to see the available profiles. Use `--avd NAME` for a different emulator profile, `--sdk PATH` for a custom Android SDK, or `--apk PATH` for a different FauxIQ build. The launcher targets only the named emulator. To quit, close the emulator window.

The wrapper requires a host with a supported Android SDK and hardware virtualisation. Android devices can install the APK directly. iPhone, iPad, and Apple TV need their own builds. Binge and Kayo still determine whether an emulator can play paid channels. Native Android TV playback and emulator playback need separate validation.

[Android Emulator installation and AVD setup](https://developer.android.com/studio/run/managing-avds.html)
