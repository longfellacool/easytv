# Easy TV

A very simple, large-print IPTV player for Android TV, Fire TV, phones and tablets.
It has only three screens: **Sign in → TV Guide → Watch**. It's made for people who find
technology difficult.

Easy TV is a cut-down version of [OpenTV](https://github.com/opentvproject/opentv). It uses the
same tools (Kotlin, Jetpack Compose and Media3/ExoPlayer) and adapts OpenTV's Xtream, M3U and
XMLTV code. Everything else was removed: films and series, recordings, downloads, catch-up,
search, profiles, settings, parental controls, phone pairing, self-update and diagnostics.

## What the viewer sees

**Sign in (only once)**
- There are two plain choices: *Username & Password* (Xtream Codes) or *Playlist Link* (M3U).
- Each box has a large label above it. The password is shown as it's typed, so typing mistakes are easy to see.
- Errors are written in plain English, for example: "The username or password is not right."
- The app remembers the login. From then on it opens straight to the TV Guide.

**TV Guide**
- A big clock and the date are at the top, with a one-line hint: "Use ▲ ▼ to pick a channel, then press OK to watch."
- Channel groups (News, Sports…) are big buttons on the left.
- Each channel row shows its number, logo and name, what's *on now* (with a progress bar and end time) and what's *on next*.
- When the viewer comes back to the guide, the remote is already on the channel they were last watching.
- *Sign out* is at the bottom of the groups list and always asks "Are you sure?". The safe answer is selected first.

**Watching**
- ▲ / ▼ (or CH+ / CH−) change channel, like a normal TV.
- OK shows the channel name, what's on now and next, and three big buttons: *◀ Previous channel*, *TV Guide* and *Next channel ▶*. The banner hides itself after 8 seconds.
- **Back always goes to the TV Guide.**
- If a channel stops, the app quietly tries again 3 times. If it still fails, it says "Sorry, this channel isn't working right now" and offers *Try again*.
- On a touchscreen, tap the picture to show or hide the buttons.

**Design:** near-black background, white text and large type everywhere (20–44 sp). Whatever
the remote is on turns **solid yellow with black text** and gets a thick white outline.

## Build it without Android Studio (GitHub, free)

Put these files in a GitHub repository. The workflow in `.github/workflows/build.yml` builds
the app automatically. The APK then appears on the repository's **Releases** page as
`EasyTV.apk`, with a direct link:
`https://github.com/<you>/<repo>/releases/download/latest/EasyTV.apk`

## Build it with Android Studio

You need Android Studio (or JDK 17 and the Android SDK, API 36).

1. Open the `easytv` folder in Android Studio and let Gradle sync.
2. Use **Build → Build APK(s)**, or run `./gradlew assembleRelease` from the command line.
3. The APK is written to `app/build/outputs/apk/release/app-release.apk`.

The release build is signed with the debug key so it installs without extra setup. Set up your
own keystore before you share it widely.

### Put it on a Fire TV / Android TV
- **Fire TV:** install the *Downloader* app, then turn on *Settings → My Fire TV → Developer options → Install unknown apps* for it. Open the APK's link in Downloader.
- **Android TV / Google TV:** use *Send Files to TV* or `adb install app-release.apk`.

### Tips for setting it up for someone
- Sign in for them. They will never see the sign-in screen again.
- On Fire TV / Google TV, move Easy TV to the first spot on the home screen.

## Project layout

```
app/src/main/java/app/easytv/
  MainActivity.kt        the three screens, plus "Getting ready" and "Can't connect"
  TvViewModel.kt         all app state: login, channels, groups, now/next, channel up/down
  data/
    AccountApi.kt        Xtream Codes: sign in, groups, channels, now/next (get_short_epg)
    PlaylistApi.kt       M3U link + its XMLTV guide (only the next 12 hours is kept)
    M3uParser.kt         streaming playlist reader       (adapted from OpenTV)
    XmltvParser.kt       streaming guide reader          (adapted from OpenTV)
    LoginStore.kt        remembers the login, last channel and last group
  ui/
    Common.kt            colours, BigButton/BigTile, clock
    EasyTextField.kt     remote-friendly text box        (adapted from OpenTV)
    SignInScreen.kt
    GuideScreen.kt
    PlayerScreen.kt
```

## Licence

OpenTV is licensed under GPL-3.0-or-later. Easy TV is derived from it, so it is GPL-3.0-or-later
too (see `LICENSE`). If you share the app, you must also offer its source code.
