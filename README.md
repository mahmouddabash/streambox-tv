# StreamBox TV

An IPTV **player** for Android TV, Google TV, Fire TV, car head units and touch screens, written in Kotlin with Media3/ExoPlayer.
It contains no channels or content and no built-in login: you add the Xtream Codes login or M3U playlist URL from your own IPTV provider.

**Download (always the newest version):**
https://github.com/mahmouddabash/streambox-tv/releases/latest/download/StreamBoxTV.apk

Open the link in Downloader (or any browser) on the TV. Inside the app, updates install with **Install now**.

## Features

| Area | What it does |
|---|---|
| Profiles | Add from the TV or **from your phone by QR code** (both show the same values), several profiles, Xtream Codes or M3U (+ XMLTV EPG), account status / expiry / connections, viewers with avatars, kids profiles with PIN and daily time limits |
| First start | Choose **TV (remote)** or **Touch screen**; one APK for both |
| Home | Hero with backdrop and plot at the top, rows load in stages: Continue watching, recent channels, new episodes, downloaded, Because you watched, trending, watch later, new this week, your series, favourites |
| Live TV | Categories, logos, now/next, quality variants collapsed into one channel, number keys, last channel, multi-screen (2 / 4), pause live TV, catch-up, reminders, recording |
| Movies & series | Details, cast (press an actor to see their films and series), trailers, film copies, collections, resume, next-episode countdown, **automatic intro detection** from two downloaded episodes |
| Search | Channels, movies, series and actors at once; sound-alike matching across Arabic and Latin spelling; voice search |
| Player | HLS / TS / DASH / MP4 / MKV with automatic format detection, quality and format failover, freeze watchdog, **smart reconnect** (waits while the internet is down, reconnects at once when Wi-Fi / Ethernet / hotspot changes, keeps retrying live TV in the background), **smart buffer** that learns how steady each connection is, Stream Doctor, audio and subtitle choice, subtitle timing, picture modes, fit modes, match frame rate, even volume, stereo downmix for car audio, PiP, touch gestures |
| Downloads | Films and single episodes or whole seasons, HLS downloads (parallel, AES-128, resume), speed limit, TV or USB storage (falls back to the TV if the drive is unplugged), delete many at once |
| Network Center | Full check, speed test, **26 DNS choices** including "Best for my provider" (tests every DNS with a real login), custom DNS / DoH, mobile data limit |
| Free VPN | Optional Cloudflare WARP tunnel for StreamBox only (when a provider blocks your home connection); 12 entry points, health colour on the shield (green / orange / red), off by default |
| Look | Dark glass theme, colour themes, light mode, true black, text size, **screen zoom** (75–100 %), poster size, full Arabic (right-to-left) |
| Settings | Grouped in sections with search; backup & restore to phone or USB |
| Reliability | Crash, ANR and native-exit reports (About → Problem report, sent only if you choose), memory trimming for very large catalogues, **low-memory mode** for ≈ 2 GB TVs (automatic), automatic tests on every build |

## Remote control

| Screen | Keys |
|---|---|
| Lists | OK = open. **Hold OK** = menu (favourite, guide, lock category, delete) |
| Live player | ▲▼ or CH± change channel, digits jump to a number, OK shows info, MENU opens quick settings |
| Movie player | OK shows the controls, MENU opens options, Back hides the bar / exits |

Touch screens: tap to show the controls, swipe for seek / volume / brightness; the back arrow hides while a video plays.

## Build

- Android Gradle Plugin 8.10.1, Gradle 8.11.1, Kotlin 1.9.24, JDK 17, compileSdk / targetSdk 36.
- `./gradlew assembleRelease` (or *Build → Build APK(s)* in Android Studio).
- Unit tests: `./gradlew testReleaseUnitTest` (quality grouping, sound-alike search, subtitle timing, intro matching, TS index).

## Releases

Every push to `main` runs the unit tests and lint, builds the optimized APK and publishes it as release `v1.0.<run>` with a `.sha256` file.
Releases are signed with a private key stored in the repository secret `SB_SIGNING`; the `streambox.keystore` in the project is only for local builds, so keep the secret in place or updates stop installing over existing copies.

## Project layout

```
app/src/main/java/com/streambox/tv/
  data/  Repo (Xtream / M3U catalogue, EPG, catch-up), Net (OkHttp, DNS choices, provider tests), FreeVpn (WireGuard / WARP),
         Downloads, Recorder, TsIndex, LocalShift, IntroFinder, Names, Prefs, Vault (encrypted logins), CrashReporter, Updater
  ui/    Home, Live, Browse, MovieDetail, SeriesDetail, Search, Player, Downloads, Recordings, Network, Settings, About, Tr (Arabic)
app/src/test/  Unit tests run by CI
```

## Privacy

See [PRIVACY.md](PRIVACY.md).
