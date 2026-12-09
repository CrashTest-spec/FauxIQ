# Fauxtel TV web player — 2.0.1

The launcher now opens TvWebActivity: a bundled, remote-friendly version of
the gateway guide. Native Media3 handles DASH, HLS and Widevine, rather than
requiring DRM inside an HTTP WebView. The former direct-provider activity source
is retained but is not a launcher.

Legacy gateway mode: install the APK, open Settings → Connection → Gateway, and enter the
gateway's LAN URL, such as `http://192.168.1.10:8787`. Both devices need network
access to that address. The gateway must stay running and hold the subscriptions.
No Binge/Kayo passwords or session tokens are copied into this APK.

Remote: Up/Down browse, OK tunes and automatically opens full screen. Native
Media3 controls are disabled; the custom overlay has Previous, Play/Pause,
Next, TV guide and Hide buttons. OK opens controls; Left/Right selects actions.
Back dismisses the overlay first, then returns to the guide on a second press.
Controls auto-hide after five seconds. Menu opens gateway settings. Channel +/- changes
channels. Numeric keys tune when the gateway provides channel numbers.
Captions are disabled by default. Refresh updates channels and schedules.

The guide uses half-hour headings and duration-scaled programme cells. Up and
Down preserve the selected time across channels. Left and Right browse available
schedule pages, including recent listings. Hold Select on a programme for its
options. Start Over and recent programme playback use the seekable window made
available by the live stream. Select a channel name to watch live.

Paid channel numbers come from the bundled Foxtel mapping; local Freeview
numbers remain those supplied by the gateway. Unknown/unverified numbers are
left blank rather than invented. Duplicate Fox Sports News is collapsed. The
mapping is separate from the order of the source API so native number tuning,
the guide and channel +/- all use the same normalized lineup.

Channel logos appear beside numbers, in the detail header and the native
player overlay. Public Binge logo PNGs are bundled as offline fallbacks;
Freeview/Kayo logos still use the gateway's supplied logo URLs where no bundled
asset exists. Guide scrolling and focus colours animate; detail changes fade in,
and custom controls slide/fade in. Reduced-motion disables web animations.

Number reference: https://www.foxtel.com.au/tv-guide/grid

1.6.0: refined charcoal/white interface, quieter focus transitions, active filter
indicators and in-container scrolling. The custom native playback overlay uses
a gradient backdrop, rounded focus states, channel artwork and current programme
title, with fade/slide entry and exit. CSI Channel is hidden from the normalized
lineup (including channel +/- and number tuning). Original ABC Kids and Family
PNGs are bundled and selected using Melbourne time (04:00 / 19:30); the web header,
channel row and native player refresh the artwork at changeover without tuning
another stream. No change to the server's shared ABC video switching or EPG.

1.7.0 fullscreen remote mapping supersedes the older button bar: Up changes to
the next numbered channel and Down changes to the previous one. Left opens an
on-now channel drawer without stopping video; Up/Down browses that drawer,
OK tunes/closes it and Back dismisses it. Right opens the full guide at the playing
channel's current programme, resetting a future time or category filter. OK in
fullscreen opens the compact Play/Pause control. Back dismisses the drawer or
controls first, otherwise returning to the guide. The drawer uses two-line smart
wrapping for programme titles. Guide descriptions normalize whitespace, wrap long
words safely and fit their line count to the available detail-panel height.

1.8.0: Right now opens a matching right-side overlay for the playing channel's
current/upcoming schedule, without leaving fullscreen or stopping video. Up/Down
browses its programmes and updates the description; Right/Back dismisses it and
Left switches to the channel drawer. The left drawer includes logos using a shared
bounded bitmap cache and disk artwork cache. The web guide preloads artwork before
making an image visible, shares successful loads and prefers bundled artwork over
remote Binge image URLs to eliminate broken-image flashes during fast navigation.

Startup reads a per-gateway cached public lineup (valid for 24 hours), restores the
last successfully played channel and refreshes schedules in the background. Guide
cache includes only channel metadata/local stream paths, never subscription
passwords, provider tokens or DRM licences. Last channel is keyed to the gateway
address so different servers do not restore each other's channels. A warm return
resumes the existing player; after more than two minutes or an error it reacquires
the stream. An intentional pause remains paused on a warm return. Cold launches
restore the last channel once the cached/fresh lineup is available. Android may
still kill a background process; this implements restoration, not an immortal app.

TV device verification still required: Right/Back overlay; Left logo list/OK tune;
Home then reopen; Exit then reopen; return after >2 minutes; guide refresh while
playing; changing gateway address. Node tests cover navigation, timeline geometry,
decoded-image caching, local artwork priority and missing-image placeholder hiding.

1.9.0 rebrands the app and gateway to Fauxtel. White-background launcher artwork
and TV banner, transparent wordmark in the guide and native playback overlay.
The Android application ID (`au.local.foxtellive`), signing key, saved preferences,
Keystore alias and source-folder names remain unchanged for in-place upgrades.
Gateway downloads are now `/fauxtel.apk`; `/foxtel-live.apk` remains an alias.
Actual provider channel names, including Foxtel One, are not renamed. Existing
service IDs/log paths and the active gateway folder are retained for compatibility.

2.0.0 defaults to standalone on-device authentication/guide/playback. See README.md
for direct Hubbl credential entry and the preserved gateway fallback. StandaloneTv
adapts the existing Provider/Freeview clients to the same TV web interface, keeping
only public channel/schedule metadata in the cache. Native Media3 fetches manifest,
segments and Widevine licences directly with the provider's required headers.
The software profile replaces the obsolete Shield profile in the direct client.
No content keys are extracted, no manifest caps removed, no passwords saved.

Scroll performance: IntersectionObserver mounts only nearby programme cells and
releases offscreen ones, explicit preventScroll focus avoids duplicate scrolling,
CSS native smooth scrolling is disabled and a single rAF loop retargets movement.
Detail-panel work is batched to frames. Tests cover 120-row lazy mounting and 50
rapid channel movements. Actual-device frame smoothness still needs user feedback.

The bottom Fauxtel wordmark is removed; channel logo/title remain. Explicit PNG
icon/banner references are now on both the application and launcher activity to
replace launchers' stale legacy vector tile. Authentication and paid playback
require the user's TV-side sign-in for verification; host credentials are not read.

The packaged web UI loads only local scripts/styles. Native bridge methods
accept channel indices, not arbitrary playback or licence URLs. Navigation to
other pages is blocked. The bridge requests the configured gateway's channel
API; Media3 requests only gateway stream/licence paths from that listing.
HTTP is permitted for trusted LAN gateways and logos. This is not suitable for
exposing a credential-bearing gateway to the public internet without HTTPS
and access control. SSL errors are never ignored.

Validation: Gradle offline assembleDebug; apksigner verification; JavaScript
syntax and test-tv-ui.cjs navigation checks. Still requires testing on actual
Android TV for rendering, D-pad behaviour, gateway connectivity and provider
licence acceptance. Built with the existing debug key, not a Play Store release.

2.0.1 fixes TV sign-in navigation: Email exposes Next, Password exposes Done,
explicit D-pad/forward focus IDs connect both fields to Sign in, and the form
scrolls/resizes with the keyboard. No credential submission is triggered by Done.

Android local web content reference:
https://developer.android.com/develop/ui/views/layout/webapps/load-local-content
