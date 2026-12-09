# FauxIQ privacy

FauxIQ is a personal TV app. Its Android build keeps settings, viewing progress,
and optional account sessions on the selected TV or Android Emulator profile.

## Account sessions

Signing in sends the information required by the selected streaming provider to
that provider. FauxIQ stores session tokens on the device encrypted with an
Android Keystore key. Use **Accounts** in FauxIQ to sign out. Streaming,
subscriptions, and provider accounts are subject to the provider's own terms and
privacy policy.

## Guide, companion, and updates

- The app requests channel schedules and artwork from the configured services.
- The optional browser companion lets a paired browser on your local network
  browse the guide and control playback on the TV. Pairing requires a code
  shown by FauxIQ. In **Remote Control**, choose **Forget paired devices** to
  revoke browser access.
- The app requests public release information and update files from GitHub
  when you use **App Updates**. The selected repository identifies the update
  source. Android prompts before installing the downloaded APK.

## Local permissions

- **Usage access** lets the Apps tab sort installed apps by recent use.
- **FauxIQ Home Button** is an optional accessibility service. It watches for
  the selected Android launcher opening and then opens FauxIQ.
- **Install unknown apps** lets FauxIQ pass an update file to Android's
  package installer.
