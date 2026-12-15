# FauxIQ for Android — 2.3.21

An unofficial personal TV player combining Binge/Kayo live TV, Stremio movies and shows, and regional Freeview.
The default standalone mode runs the guide, authentication and playback on the
TV. No Mac, Windows gateway or Docker is needed. This is not a Foxtel/Hubbl product.

## Install and sign in

Install `FauxIQ-2.3.21.apk` over the existing FauxIQ or Fauxtel build to preserve data. The APK uses the same package ID and signing certificate.
Install future updates over the existing app on the same TV or emulator profile.
This retains Hubbl (Binge and Kayo), Box Office (Stremio) and local viewing progress.
If a provider can no longer renew a saved session, sign in again.
Requires Android TV/Google TV 8 or newer with compatible Widevine support.
Open FauxIQ and enter your shared Hubbl email/password in the native sign-in
dialog, or go to Settings → Hubbl sign-in / accounts. Sign-in is submitted to
the existing Binge and Kayo authentication services, not a new Hubbl OAuth flow.
Each service checks its own subscription; both subscriptions are needed for the
complete subscription lineup. Most Freeview channels work without an account; SBS uses its own phone approval under Settings → SBS On Demand. Choose Freeview only to skip Hubbl sign-in.
Use the email keyboard's Next action to reach Password. D-pad Down also moves
from Email to Password when the field has focus. Password's Done action closes
the keyboard and focuses Sign in; it does not submit automatically.

Passwords are never saved. Tokens are encrypted with the existing Android
Keystore key, stay on the TV and are refreshed directly with each provider.
No credentials are transferred from the desktop gateway. Never paste passwords
into chat, logs or source files. DRM and manifest quality restrictions remain intact.

Settings → Freeview region selects the broadcast region. Settings → Connection
can switch back to the existing gateway setup; its address is preserved. This
fallback does not require uninstalling or removing local accounts.

Movies and TV Shows now use Stremio instead of Binge VOD, per the selected setup.
Open either tab to sign in, or use Settings → Movies & TV account → Stremio.
Your configured add-ons and existing Stremio library load from that account.
Add to My Library saves movies and shows on this TV under the current profile.
My Library combines those titles with your imported library. New progress saves
locally on this TV. Settings → Stremio → Manage
can sync the add-ons and library or sign out.

Standalone means on-device playback, not an exported LAN M3U server. The desktop
gateway remains available separately if other IPTV devices need shared playlists.

## Remote

The FauxIQ layout has five tabs: TV Guide, Box Office, Extra, Sports and Apps.
TV Guide opens the grouped channel guide. Box Office contains Continue Watching,
My Library, Movies, TV Shows and Search from your configured Stremio add-ons.
Continue Watching opens from saved progress and syncs Stremio history in the background.
Sports opens Live Channels, Replays by Sport, and Sports Shows. Replays and Shows
use the same landscape sport picker. Replays sort dated events newest first.
Sports Calendar shows upcoming guide listings with scheduled coverage times and
channels. It opens from the loaded guide and updates when the guide refreshes.
Browse by team or competition where the listing identifies them.
Apps displays installed TV apps directly. Sort by Name, Last Used or Newest.
Hold Select on an app for App Info or Hide from Apps. To restore an icon, open
Hidden Apps, hold Select on the icon and choose Show in Apps.
Choose New Folder in Apps. Hold Select to move an app, pin it to the first row
or manage a folder. The first row holds up to seven pins.
Extra opens System Setup, News, Weather, FOX Sports News and Google Play Store. News lists world headlines from BBC, The Guardian and
Al Jazeera. FOX Sports News lists articles from FOX Sports Australia. Weather uses
Open-Meteo for current conditions and hourly and seven-day forecasts. You can
save multiple locations. Weather starts with your Freeview city.
Browse the five-column poster grid with the direction buttons. OK opens the
title. Movies open their bio first, including movies in Continue Watching. Play
Movie opens the source list. Show pages offer View Episodes and Resume when a
saved episode is available. Hold Select on a movie or episode to open its
available actions. Remove from Continue Watching clears its saved resume
position and keeps the title in My Library. Watch Trailer appears when the add-on
supplies a YouTube trailer. Embeddable trailers play inside FauxIQ. Back returns
to the movie page. Play Movie brings up the available sources. Torrentio can
take up to 30 seconds to reply. Single-season shows open the episode list directly. For other shows,
choose a season first. Hold Select on a season folder and choose Mark All Episodes
as Watched. For single-season shows, hold Select on View Episodes. Episodes are
marked Watched when they finish playing. The season list shows watched episodes
out of the total and marks the season Watched when they are all watched. Back
restores the exact card, season, or episode you left.
Returning to the menu or switching tabs stops playback and releases the previous playback lock.

The video controls sit in an inset blue panel. VOD shows the title, episode,
elapsed time and seek bar above the transport controls. Rewind and forward skip
30 seconds. Up reveals the controls or focuses the timeline. Left and Right
seek when the controls are hidden. Down returns from the timeline to Play/Pause.
The controls hide after 3.5 seconds during playback and stay visible while paused.
Change the timeout under Extra → System Setup → Remote Control.
Hold Select on a guide programme for playback options. Start Over works when
the live stream can seek to the scheduled start. Recent programmes work within
the same replay window. Choose Go Live to return to live coverage.
Enable Mini Player in Extra → System Setup to keep Live TV visible while browsing
the guide. Back from fullscreen opens the guide preview. Leaving the guide stops it.
Audio & Language has independent audio and subtitle timing adjustments, plus
optional loudness levelling for decoded PCM audio.
Resume positions save locally every 15 seconds
and on leaving playback. Each library's Continue watching row restores unfinished
titles, with progress and remaining time. Use Watch Status on a movie or episode
to mark it Watched or Finished. Finished hides its bookmark from Continue Watching.
Clear Watch Status to restore a saved bookmark. Search
also retains saved sports progress. Live TV
has no seek bar or time-seeking buttons. DVR/recording is not included.

CC opens the available caption tracks for both live and VOD playback, including
an Off option. Captions default off; the enabled setting and language preference
are saved on this TV. Availability depends on tracks supplied by each stream.
With controls visible, Left/Right navigates the compact transport icons.
Audio lists available soundtracks with codec and channel layout. Automatic lets
the player select a track.
FauxIQ prefers compatible stereo tracks when a source supplies them.

At the end of a Box Office episode, Watch Next Episode appears when the series
has another episode. FauxIQ starts looking for its sources when you choose it.

The software decoder covers AAC, MPEG audio, Dolby Digital and Digital Plus,
TrueHD, DTS and DTS-HD, Opus, Vorbis, FLAC, ALAC, AMR and G.711 in supported
containers. Android supplies PCM and device-specific AC-4 support. Protected
tracks use the device's protected playback path. [Decoder build instructions](third-party/media3-ffmpeg/README.md)

- Fullscreen live TV Up/Down: change channels.
- Left: channel list with logos and on-now programmes; OK tunes.
- Right: playing channel's programme-guide overlay; Up/Down browses descriptions.
- Back: close overlays/controls, then return to the main guide.
- Back returns from the guide to its selected category. On the home menu, Back
  moves focus to the current top tab. Back from there opens the Exit/Stay prompt
  when FauxIQ is being used as an app, and returns to Apps when it is the launcher.
- OK: show playback controls; Play/Pause works with the remote media button.
- Menu opens settings. Number keys show in a box at the top right. Press OK
  to tune immediately, or wait for the entry to finish.

The guide uses the Mac app’s eight-row pages. Press Right at the edge of the guide to move the visible timeline 30 minutes forward through the available programme listings. Left moves it back. Programme cells render near visible
rows only, and detail updates are batched to animation frames. The gold vertical line marks the current time when it falls within the visible guide. Cached artwork prevents broken-image flashes.
The FauxIQ wordmark and blue and gold theme carry through the guide, launcher and playback controls. The wordmark appears in the guide header.
Channel logos and programme information remain in the bottom overlay.

FauxIQ remembers the last successfully played channel separately per source and
region. A fresh launch restores its selection without starting playback on the
menu. If you leave the app in full-screen playback, returning can resume it.
Paid playback uses the software-player profile used by the Kodi add-on and
normal device-generated Widevine requests. Concurrency locks are refreshed and
released on channel changes, exit or extended backgrounding. ABC Kids/Family keeps
its combined guide and switches feeds/artwork at 04:00 and 19:30 Melbourne time.

## Launcher and System Setup

Select a large icon in the Apps tab to launch it. The rounded gold focus outline
follows the icon. A narrow dark edge makes it visible against bright artwork.
Last Used records apps opened through FauxIQ. Choose Use TV history under Last Used to optionally grant
Android usage access and include recent apps opened elsewhere on the TV.
Newest uses the Android installation date.

To select FauxIQ as Android’s Home app, open Extra → System Setup → Set as
Default Launcher. Some TVs give their built-in launcher higher priority even
after you select FauxIQ. Home Button shows whether Android routes Home directly
to FauxIQ and links to the accessibility option.

For the accessibility option, open Extra → System Setup → Home Button →
Open Accessibility. Select FauxIQ Home Button, then Enable and confirm Android’s
prompt. The service watches for the selected launcher opening and returns to
your last main FauxIQ tab. Turn it off in the same Android menu. Android may restrict
accessibility for sideloaded apps. In that case, look for Allow restricted settings
under FauxIQ’s App Info. [Android’s restricted settings help](https://support.google.com/android/answer/12623953)

Picture Settings controls Fit, Zoom and Stretch. Audio & Language sets audio and
caption preferences. Parental Control uses a TV-local PIN to lock FauxIQ’s Box
Office, Sports, Live TV or Apps sections. Storage shows available space and clears
FauxIQ’s guide and artwork cache. System Details links to Android’s device and
network settings.

### Browser companion

1. On the TV, open Extra → System Setup → Remote Control and turn on Browser
   companion. Choose Pair a device to get a six-digit code.
2. On a phone or computer on the same home network, open the address shown on the
   TV and enter the code. Close the pairing screen when you’re done.
3. Browse the TV Guide, Box Office or Sports. Choose a channel or source to play
   it on the TV. The guide and playback bar show channel logos. The playback bar
   offers pause and stop. Keep FauxIQ open on the TV to start or control playback.
4. Open Remote for the direction pad, OK, Back, channel numbers, play/pause,
   stop, and 30-second skips for seekable on-demand video. Complete Android
   prompts and PIN entry on the TV.

Box Office uses the account already connected on the TV, including My Library,
Continue Watching, and title search. Open a season’s Options to mark all its
episodes as watched. Watched and Finished labels appear in the episode list.
PIN-protected sections open directly on
the TV. Use Forget paired devices or turn off Browser companion to revoke
access from the same settings menu.

## Desktop wrapper

The [desktop launcher](desktop/README.md) runs this same APK in a dedicated Android TV emulator. The emulator stores its own Android app data. Sign in directly there if testing a paid service. Platform and provider checks still apply to the virtual device.

For the six new Kayo Premium feeds, FauxIQ uses beIN SPORTS 1–3 at 513–515,
LALIGA TV at 516, LFCTV at 517, and MUTV at 518. The LALIGA TV number is local
to FauxIQ. The other five use historical Foxtel numbers provisionally for
the return on 8 December. [Foxtel's historical guide](https://www.foxtel.com.au/content/dam/foxtel/support/pdf/channel-guide-27-may-2018.pdf) · [Launch announcement](https://foxtelgroup.com.au/newsroom/kayo-sports-and-foxtel-supercharge-international-live-sport-line-up-with-addition-of-bein-sports-channels)

Fox Cricket+ uses 505. Its Kayo schedule matches the FOX SPORTS 505 entry in
the Foxtel guide. [Foxtel 505 schedule](https://www.foxtel.com.au/tv-guide/channel/FOX-SPORTS-505-HD/FSP/2026/12/02/1343)

## Build and verify

This is the APK source for FauxIQ. The application ID remains
`au.local.foxtellive` for in-place upgrades. Run `node test-tv-ui.cjs` for guide,
scrolling, lazy rendering and artwork tests. Build with Gradle `:app:assembleDebug`.
Full Xcode is not needed; this project is Android only. Test direct sign-in and
licence acceptance on the actual subscribed TV; a successful build cannot verify
account access. In-place releases keep the existing APK signing certificate.

### App Updates

Open **Extra → System Setup → App Updates** to check for new releases from
the official FauxIQ repository. **Open GitHub Repository** opens the project
in a browser or shows the address on TVs without one. **Change Repository**
lets you choose a different update source.

FauxIQ verifies the download, app ID, version and signing certificate before
handing it to Android’s installer. Confirm the update on the TV to keep your
accounts and settings. [FauxIQ on GitHub](https://github.com/CrashTest-spec/FauxIQ)

See [GitHub release preparation](GITHUB-RELEASE.md) for a clean build and release assets.

### Package an in-place update

Build with the same private signing key as the published APK and increment
`versionCode`. Keep the key in the build environment. A different computer’s
default debug key cannot update the existing installation.

From this directory, point `ANDROID_HOME` to the SDK and use the last published
APK for the first argument. The command verifies both signatures, the package ID
and the version code. It produces the APK, desktop ZIP and updater manifest.

```sh
python3 prepare-update.py /path/to/FauxIQ-2.3.20.apk \
  app/build/outputs/apk/release/app-release.apk \
  --build-tools "$ANDROID_HOME/build-tools/35.0.0" --output-dir dist/2.3.21
```

Use the Android installer's Update action or `adb -s SERIAL install -r APK` to
replace the app in place. On desktop, open the new bundle with the same AVD.
If Android rejects the update, keep the current install and correct the build.

Keep the `accounts` preferences, Android Keystore alias `foxtel-live-account`,
and saved `BINGE`, `KAYO`, and `STREMIO` token formats compatible across releases.
Hubbl also uses the saved per-service device IDs. Any future storage change
needs to read and migrate existing values before saving in a new format.

To test account storage changes, build `:app:assembleUpgradeSmoke` from the
previous and candidate source, and `:app:assembleUpgradeSmokeAndroidTest`
from the candidate. This variant has its own application ID for the test.
On a dedicated Android TV emulator, install the previous app and the candidate
test APK. Run the seed phase with the old version code, install the candidate
app with `adb install -r`, then run the verify phase with its version code:

```sh
adb -s TEST_EMULATOR shell am instrument -w -r -e phase seed -e version OLD_VERSION_CODE \
  au.local.foxtellive.upgradesmoke.test/au.local.foxtellive.AccountUpgradeSmoke
adb -s TEST_EMULATOR install -r CANDIDATE_UPGRADE_SMOKE_APK
adb -s TEST_EMULATOR shell am instrument -w -r -e phase verify -e version NEW_VERSION_CODE \
  au.local.foxtellive.upgradesmoke.test/au.local.foxtellive.AccountUpgradeSmoke
```

The test uses synthetic sign-ins and checks account restoration, Hubbl device
IDs and Box Office resume progress without calling the providers.

Playback requests that report an expired session (401) or an unregistered device
(403 with that explicit message) refresh the account token using the existing
device ID and retry once. Other 403 responses and licence rejections are not
retried. If renewal fails, Accounts must be used to sign in again. Diagnostic
logs contain the service and recovery outcome, never credentials or tokens.

See `TV-WEB-PLAYER.md` for implementation history. Third-party provider/channel
names and trademarks remain their owners'. Source licensing: `LICENSE.txt`.

The playback icons use the [Material Icons attribution and licence](third-party/material-icons/NOTICE.md).
