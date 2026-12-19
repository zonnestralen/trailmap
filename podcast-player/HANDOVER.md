# Podcast player: handover

Written 19 Dec 2026 for the Claude that builds Chris's new podcast player in
`zonnestralen/trailmap`. Everything below was checked against `main` at commit
`b17d096`. Where something comes from earlier conversations rather than the code,
it says so.

## 1. Repo layout

One repo, several Android apps, each in its own folder with its own workflow.

| Folder | App | Kind | Workflow | Release tags |
|---|---|---|---|---|
| repo root (`index.html`, `android-build/`) | TrailMap (offline hiking map) | Capacitor web app | `android.yml` | `build-N` (marked *latest*) |
| `pulse/` | Pulse (heart rate from a Garmin over BLE) | Capacitor | `pulse.yml` | `pulse-N` |
| `spits/` | SpitsTracker (commute traffic) | Capacitor | `spits.yml` | own tags |
| `nieuws/` | Evides Nieuws (water outage map) | Capacitor | `nieuws.yml` | own tags |
| `charge/` | Charge Planner (BYD Seal charging) | Capacitor | `charge.yml` | own tags |
| **`vista/`** | **NYT Player** (was "Vista") | **plain native Gradle, Java, no Capacitor** | **`vista.yml`** | **`vista-N` + fixed `vista`** |
| `android-build/` | shared: encrypted keystore, shared BLE Java code, manifest patcher, icon | | | |

**The NYT Player lives in `vista/`.** Only the visible label was renamed; the
package (`io.github.zonnestralen.vista`), signing key, `vista-N` tags and the
`Vista.apk` file name are unchanged, so installed copies keep updating.

`vista/` layout:

```
vista/
  build.gradle            AGP 8.10.1 plugin declaration
  settings.gradle         google(), mavenCentral()
  gradle.properties       useAndroidX, -Xmx3g
  app/build.gradle        sdk levels, buildNumber, signing
  app/src/main/AndroidManifest.xml
  app/src/main/res/xml/automotive_app_desc.xml   uses template + media
  app/src/main/java/io/github/zonnestralen/vista/*.java
```

There is no Gradle wrapper in the repo; CI installs Gradle itself (see 2).

## 2. Build, sign and release (GitHub Actions)

`.github/workflows/vista.yml` is the model to copy for `podcast-player/`.

- **Triggers:** push to `main` or `claude/**` that touches `vista/**` or the
  workflow file, plus `workflow_dispatch`. `main` builds are released;
  `claude/**` builds are a build check and upload the APK as a workflow artifact.
  A branch with any other name (such as `podcast-player`) builds nothing.
- **Runner:** `ubuntu-latest`, `working-directory: vista`.
- **Java:** `actions/setup-java@v5`, Temurin **17**. Source/target compatibility 17.
- **Gradle:** `gradle/actions/setup-gradle@v4` with Gradle **8.14.3**; Android
  Gradle Plugin **8.10.1**.
- **SDK:** `compileSdk 35`, `targetSdk 35`, `minSdk 26`. Dependency:
  `androidx.car.app:app:1.7.0` (only needed for the full-screen car template; a
  pure media app needs no extra library, `MediaBrowserService` is in the framework).
- **Build number:** `gradle assembleRelease --no-daemon -PbuildNumber=${{ github.run_number }}`.
  `app/build.gradle` turns that into `versionCode`, `versionName "build N"` and
  `BuildConfig.BUILD_NUMBER`, which the update check compares with release tags.
- **Signing:**
  1. The workflow refuses to build if the secret is empty.
  2. It decrypts `android-build/release.keystore.enc` with
     `openssl enc -d -aes-256-cbc -pbkdf2 -iter 200000` into `$RUNNER_TEMP`.
  3. It exports the path as `TM_KEYSTORE`; `app/build.gradle` uses the `own`
     signing config only when that variable is set (debug signing locally).
  4. `enableV1Signing true` is set explicitly, because with `minSdk 26` AGP
     drops v1 and then `keytool -printcert -jarfile` can't read the certificate.
  5. After the build it checks the APK certificate SHA-256 against the
     fingerprint written in `vista.yml` and fails if it differs. Copy that
     line as is: all apps share this one key.
  6. It deletes the decrypted keystore.
- **Release (main only):** `softprops/action-gh-release@v2`, twice:
  - tag `vista-${run_number}`, file `vista/Vista.apk`, `make_latest: false`;
  - fixed tag `vista`, same file, `overwrite_files: true`, `make_latest: false`.
- `make_latest: false` matters: TrailMap's own update check uses the repo's
  *latest* release, so any other app marked latest would break it.
- `permissions: contents: write` is needed for the release step.

**When you add `podcast-player/`:** also add `'podcast-player/**'` and its
workflow file to the `paths-ignore` list in `.github/workflows/android.yml`.
Otherwise every podcast-player push to `main` rebuilds TrailMap and all
TrailMap users get a spurious update pop-up.

Use a new `applicationId` (for example `io.github.zonnestralen.podcast`), its own
tag prefix and its own fixed tag and file name.

## 3. Secrets (names only)

- `KEYSTORE_PASSPHRASE`: decrypts `android-build/release.keystore.enc`. It is
  the only secret any workflow uses. Chris has it; never print, log or commit it.

No API keys are stored in the repo. Where an app needs one (Pulse's
intervals.icu upload), Chris types it into the app's settings on the phone.

## 4. Update check and fixed download link

**Fixed link** (always the newest build), served by the `vista` tag:
`https://github.com/zonnestralen/trailmap/releases/download/vista/Vista.apk`.
For the podcast player this would be `.../releases/download/<fixed-tag>/<File>.apk`.
Chris installs from these links; each thread ends by sending him the link.

**In-app check** (`MainActivity.java`, `autoCheckUpdate()`, `checkUpdate()`,
`updatePopup()`):

- Reads `https://api.github.com/repos/zonnestralen/trailmap/git/matching-refs/tags/vista-`
  (no auth). This returns only that app's tags. Don't use the releases list:
  with six apps releasing into one repo, the page overflows and the newest
  build can fall off it (Pulse and NYT Player both switched in Dec 2026).
- Takes the highest `N` from `refs/tags/vista-(\d+)`. If it is above
  `BuildConfig.BUILD_NUMBER`, it offers
  `.../releases/download/vista-N/Vista.apk`.
- Runs on every app start (again when the app returns after 10 minutes) and
  shows an "Update available" dialog (Download / Later) at most once per build
  per process. Settings has a manual check button. All of Chris's apps show this
  pop-up on launch; he expects it in new apps.
- "Download" just opens the URL in the browser; Android's installer does the rest.

## 5. What we learned

### Android Auto on the BYD Seal
- Chris has Android Auto developer mode and "Unknown sources" turned on.
- With Unknown sources, Android Auto **does show sideloaded media apps**
  (`MediaBrowserService` with the `android.media.browse.MediaBrowserService`
  intent filter, plus `<uses name="media"/>` in `automotive_app_desc.xml` and
  the `com.google.android.gms.car.application` meta-data). **A podcast player
  should be a media app.** That route works on his car.
- Android Auto **still blocks sideloaded Car App Library (template) apps**, even
  with Unknown sources. They only appear if the installer is recorded as Play
  (a Play internal test track, or a tool like KingInstaller). Don't build on templates.
- The car screen is driven by the media browse tree: `onGetRoot`/`onLoadChildren`,
  browsable vs playable items, icons per list, `PlaybackState` custom actions
  (NYT Player has -15 s / +30 s, "Not for me", "Remove"), `setQueue` for
  next/previous within the current list, and `onPlayFromSearch` for voice search.
  The framework `MediaBrowserService` has no `onSearch` (a build failed on it).
- The app can't change Android Auto's font size; long titles are cut off.
- Chris's main use: browsing and **picking items himself on the car screen**.
  He doesn't want auto-filled queues; autoplay only within a list he made.
- Auto-resume on Android Auto connect is liked.
- Artwork: give each image a unique content URI (NYT Player uses a
  `ContentProvider`, `ArtProvider.java`), or Android Auto shows a cached old one.
- Once Android Auto stalled while the phone app was open; the cause was never found.

### Play Protect
- Play Protect **blocks installing** a sideloaded APK that declares a
  notification listener (NYT Player build 10). Removing it fixed install.
- Don't declare notification listener, accessibility or SMS permissions.
- The APK is signed with the same private key every time; changing key means
  Chris has to uninstall first and loses data. Keep the shared key.

### Android 15 insets
- With `targetSdk 35`, apps are edge-to-edge: buttons at the top ended up
  under the status bar and camera cutout. Fix in `MainActivity.java`
  (`setOnApplyWindowInsetsListener`): top padding from
  `WindowInsets.Type.systemBars() | displayCutout()`, bottom padding from
  `systemBars()` for anything near the gesture bar, with a fallback for API < 30.
  Do this in every screen from the start.

### Background downloads and jobs
- `JobScheduler` (`TopJob.java`, `Offline.java`) with `setPersisted(true)` and
  `RECEIVE_BOOT_COMPLETED`; jobs survive restarts.
- Android stops a job after about 10 minutes, so work runs in **slices of
  8 minutes** with saved progress, and a stopped job resumes where it was.
- Failed steps retry every 50 minutes and give up 2.5 h after the slot.
- Audio downloads for offline listening use `NETWORK_TYPE_UNMETERED` (wifi
  only), saved under `filesDir/audio/`, deleted when the item leaves the list.
  Headline refreshes run on any network.
- Plain `HttpURLConnection` with timeouts and a size cap (`Vista.download`).
- Playback: `MediaPlayer` in the media service, foreground service type
  `mediaPlayback` (needs `FOREGROUND_SERVICE_MEDIA_PLAYBACK`), `MediaStyle`
  notification, audio focus with ducking, pause on `ACTION_AUDIO_BECOMING_NOISY`,
  resume position saved per item.
- Chris leaves for work between 5:30 and 6:00, so morning content must be ready
  well before that (NYT Player refreshes from 4:00, and again at 13:00).

## 6. NYT Player files worth reusing

All in `vista/app/src/main/java/io/github/zonnestralen/vista/`.

| File | Reuse |
|---|---|
| `VistaMediaService.java` | **Main one.** Browse tree for the car, `MediaSession` callbacks, player, audio focus, noisy receiver, foreground notification, custom actions, queue, voice search, resume position. Strip the NYT and photo parts. |
| `TopJob.java` | Scheduled refresh with time slots, slices, retries, boot persistence. Good base for "fetch new episodes". |
| `Offline.java` | Wifi-only download job, local file per URL, cleanup. Fits episode downloads almost directly. |
| `MainActivity.java` | Insets handling, update check and pop-up, settings card pattern, log view. UI is built in code (no XML layouts). |
| `ArtProvider.java` | Content provider for artwork URIs that Android Auto can load. |
| `ShareActivity.java` | Share-sheet target (could take a podcast feed URL). |
| `Nyt.java` | RSS parsing (`dc:creator`, enclosures style), prefs storage, history, ranking. Take the feed parsing; the NYT scraping parts don't apply. |
| `res/drawable/ic_back15.xml`, `ic_fwd30.xml`, `ic_l_*.xml`, `mipmap-anydpi-v26/ic_launcher.xml` | Vector icons for car actions and lists; adaptive launcher icon (PNG mipmaps were dropped). |
| `.github/workflows/vista.yml`, `vista/app/build.gradle` | Copy for the workflow and signing. |

Don't reuse `VistaCarService.java`, `VistaScreen.java`, `Painter.java`,
`Aerial.java` (car template and aerial photo; templates don't run sideloaded).

## 7. What failed (don't try again)

- **Car App Library template apps** sideloaded: hidden by Android Auto.
- **Notification listener** permission: Play Protect blocks the install.
- **Controlling another app's playback** (sending Play media keys or broadcasts
  to the NYT app): a generic Play key resumed Spotify instead; a key aimed at NYT
  did nothing. Play audio inside your own app.
- **Deep links into another app** from the car: opened the app, but no audio,
  and needed "Display over other apps".
- **Bursts of page requests** (30 in a row with cookies and a Chrome user agent)
  got HTTP 403. Plain requests, few, spaced 4 s apart worked. Do not add
  bot evasion (spoofed user agents, WebView scraping), even if asked.
- **`onSearch`** on the framework `MediaBrowserService`: doesn't exist, build fails.
- **Releases list for update checks**: overflowed; use `git/matching-refs/tags/<prefix>`.
- **Pushing straight to `main`**: auto mode blocks it, and also blocks merging
  PRs via the API without Chris's own OK in the thread. Work on a branch, open a
  PR, ask Chris to approve the merge, then send the download link.
- **Wikimedia Commons photos** as album art (Chris found them dull), and
  **Arts & books** topics, a morning notification, playback speed, a widget and
  voice choice in NYT Player were declined by Chris. Ask before adding similar extras.
- The cloud container's browser can't reach nytimes.com, PDOK or Esri; test
  network code on the phone or with URLs that the network allows.

## About Chris (useful context)

- Prefers English UI, short labels, and choosing content himself.
- Drives a BYD Seal; listens on the commute (leaves 5:30 to 6:00).
- Wants just the download link at the end, not instructions.

## Questions for the other Claude

1. Which podcasts or feeds should it start with, and how does Chris add new
   ones: by RSS URL, by search (which directory, and does it need an API key),
   or by sharing a link?
2. Should episodes download on wifi ahead of time (like Listen later), stream,
   or both? How many per show and how long to keep them?
3. What should the car's browse tree look like: by show, a single "New"
   list, a playlist Chris builds himself, or all three?
4. Is it a separate app (own `applicationId`, tag prefix and fixed link), or
   should it be part of the NYT Player so both live in one Android Auto entry?
5. Should it share any code with `vista/` directly (like Pulse and TrailMap share
   `android-build/java`), or copy what it needs into `podcast-player/`?
6. Playback speed and skip lengths: Chris declined speed in NYT Player; does he
   want it for podcasts?
7. Do you have `KEYSTORE_PASSPHRASE` access in the repo from your account, and
   will you add `podcast-player/**` to `android.yml`'s `paths-ignore`?
