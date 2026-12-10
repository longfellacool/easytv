# Easy TV

This project builds **two apps** from the same code:

| App | For | Download |
|---|---|---|
| **Easy TV** | Android TV, Google TV, Fire TV | `https://github.com/longfellacool/easytv/releases/latest/download/EasyTV.apk` |
| **Easy TV Mobile** | Android phones and tablets | `https://github.com/longfellacool/easytv/releases/latest/download/EasyTV-Mobile.apk` |

They have different package names, so both can be on the same device, and each one updates
itself from its own file in every release. Easy TV Mobile has touch layouts for phones held
upright: a two-row top menu, group chips, stacked game cards and a compact movie page. Videos
turn sideways and go full screen. The TV-only parts are left out: the phone QR sign-in and
add-on manager, the TV/phone choice and the Android TV launcher entry.

A very simple, large-print IPTV player for Android TV, Fire TV, phones and tablets.
It has only three screens: **Sign in → TV Guide → Watch**. It's made for people who find
technology difficult.

Easy TV is a cut-down version of [OpenTV](https://github.com/opentvproject/opentv). It uses the
same tools (Kotlin, Jetpack Compose and Media3/ExoPlayer) and adapts OpenTV's Xtream, M3U and
XMLTV code. Everything else was removed: films and series, recordings, downloads, catch-up,
search, profiles, settings, parental controls, phone pairing, self-update and diagnostics.

## What the viewer sees

The sign-in screen and TV guide follow OpenTV's design (its dark "Blue" theme and layout).

**Sign in**
- On a TV it opens on **Set up from your phone**. You scan the QR code, type the provider details on your phone, and enter the six-digit code shown on the TV. The TV runs a small web page on your home network for 5 minutes. Nothing goes over the internet.
- **Type it on the TV instead** opens OpenTV's "Add your provider" form. It has Xtream / M3U chips, paste buttons, *Test connection* and *Save and load*.
- On a phone or tablet the form opens straight away.

**TV guide (Live TV)**
- A "Live TV" rail of channel groups is on the left. It slides shut while you browse and comes back when you press LEFT.
- A preview pane is at the top: the highlighted channel plays muted in a 16:9 card, next to what's on now (with a progress bar), a synopsis and what's on next. It has buttons to **Refresh** and **Change provider (+)**.
- The programme grid has channels down the left and a 12-hour time-line. The programme on now is highlighted. Press OK on a channel or programme to watch.
- Back returns to the channel you were watching.
- Phones get OpenTV's compact layout: group chips and a channel list.

**Main menu:** **TV GUIDE** and **SPORTS HUB** tabs along the top, with the clock and ⚙ Settings.

**Sports Hub:** today's games from ESPN's public scores feed, with live scores updating every minute. They cover the NFL, NBA, NHL, MLB, college football and basketball, WNBA, CFL, MLS and the big European soccer leagues. Leagues are on the left, and the ‹ › arrows move between days. Each game is matched to the channels in your playlist that show it: an event channel that names both teams, a guide listing at game time, a team's channel, or the broadcaster ESPN lists. Press OK on a game to pick a channel and watch. Ported from VesperTV's live-scores feature (GPL-3.0). It's an independent port, not affiliated with or endorsed by VesperTV.

**Automatic refresh:** channels, groups and the guide reload every 3 hours. They also reload when the app is reopened after more than 3 hours. Whatever you're watching keeps playing.

**Watching:** ▲/▼ change channel, OK shows the info banner, and Back returns to the guide.

**Updates:** new versions published on this repository's Releases page are offered on the TV guide and install themselves.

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
  pairing/               phone sign-in: local web page, QR code (from OpenTV)
  update/                over-the-air updates from GitHub Releases
  sports/                Sports Hub: ESPN scores, channel matching (ported from VesperTV)
  ui/
    Common.kt            colours, BigButton/BigTile, clock
    RemoteTextField.kt   remote-friendly text box        (from OpenTV)
    SignInScreen.kt
    GuideScreen.kt
    PlayerScreen.kt
```

## Licence

The player setup and its FFmpeg audio decoder (`app/libs/nuvio-decoder-ffmpeg.aar`) come from [NuvioPlusIPTV](https://github.com/homelessbrian/NuvioPlusIPTV) (GPL-3.0). The decoder is GPL-3.0-only and keeps its AndroidX Media3 Apache-2.0 notices and Kodi-derived parts; see `app/libs/NUVIO-FFMPEG-NOTICE.md`.


Sports Hub is ported from [VesperTV](https://github.com/NoXqc/VesperTV) (GPL-3.0). "VesperTV" and its logo are trademarks of NoXqc and aren't used by this app.


OpenTV is licensed under GPL-3.0-or-later. Easy TV is derived from it, so it is GPL-3.0-or-later
too (see `LICENSE`). If you share the app, you must also offer its source code.
