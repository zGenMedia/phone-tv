<div align="center">

# Phone TV

**A lean-back home screen for everyone.**

Phone TV is a free, open-source suite that brings a TV-style launcher, a media library and Live TV to the screens you already own: Android phones and tablets, TV boxes and sticks, Windows PCs, Macs, and any browser. It comes with no films, shows or channels of its own. You bring your own apps, add-ons, Plex server and playlists.

[**Get Phone TV for your device**](https://zgenmedia.github.io/phone-tv/download.html) · [Try it in a browser](https://zgenmedia.github.io/phone-tv/app/) · [Website](https://zgenmedia.github.io/phone-tv/) · [Guide: turn any device into a TV](https://zgenmedia.github.io/phone-tv/guide.html) · [Support on Ko-fi](https://ko-fi.com/zgenmedia/tiers) · [zGenMedia](https://zgenmedia.com)

![Build](https://github.com/zGenMedia/phone-tv/actions/workflows/build.yml/badge.svg)
![Android 7.1+](https://img.shields.io/badge/Android-7.1%2B-3ddc84)
![Windows and Mac](https://img.shields.io/badge/Windows%20%C2%B7%20Mac-native%20apps-informational)
![Web](https://img.shields.io/badge/Web-no%20install-informational)
![License: GPL-3.0](https://img.shields.io/badge/license-GPL--3.0-blue)

</div>

---

<p align="center">
  <img src="docs/assets/screens/pc-bluestacks-landscape.jpg" width="68%" alt="Phone TV's home screen in landscape">
  &nbsp;
  <img src="docs/assets/screens/phone-portrait.jpg" width="22%" alt="Phone TV in portrait on an Android phone">
</p>
<p align="center"><sub>Real screenshots: the home screen in landscape (left) and on an Android phone held upright (right).</sub></p>

<p align="center">
  <img src="docs/assets/screens/live-guide.jpg" width="45%" alt="The Live TV guide">
  &nbsp;
  <img src="docs/assets/screens/person-page.jpg" width="45%" alt="An actor's page with their filmography">
</p>
<p align="center"><sub>The Live TV guide (shown with made-up channels) and an actor's page.</sub></p>

## Where it runs

| Device | What you get | How to get it |
|---|---|---|
| **Android phone or tablet** | Replaces the home screen. Launcher, library, player and Live TV | [`PhoneTV.apk`](https://zgenmedia.github.io/phone-tv/downloads/PhoneTV.apk) |
| **TV box or stick** (Shield, Google TV, Fire TV) | The same app with full remote support, in front of the stock home screen | Sideload the same APK |
| **Windows PC** | A full-screen launcher for your programs and games, with the library, player and Live TV. No emulator. Installer or portable zip. Updates from inside the app | [Download page](https://zgenmedia.github.io/phone-tv/download.html) |
| **Mac** (Apple chip or Intel) | The same for your Mac apps and games. No emulator. Updates from inside the app | [Download page](https://zgenmedia.github.io/phone-tv/download.html) |
| **Any browser** | Catalog, library and Trakt, with Watch opening Netflix, Prime Video and the other services you have, plus your own add-ons. Live TV from your own playlists, straight from providers that allow web pages, or through another Phone TV at home. Laid out for phones, tablets and desktops. Nothing to install | [Open the web version](https://zgenmedia.github.io/phone-tv/app/) |

Three ways people use it:

1. **You already have a TV box.** Phone TV is your home screen, IPTV player and the player for your Stremio add-ons in one app. Add the other apps you like beside it.
2. **You look after your parents' TV.** Put your add-ons, playlists and their favorite shows on your own phone, install Phone TV on their Android TV, and scan a code to sign it in to the same account. Fix things later from your phone.
3. **You don't have a smart TV.** Install Phone TV on an old phone and run a USB-C to HDMI cable to the TV. Check first that the phone can send video over USB-C, because some can't.

The Android app has the most in it. The computer app is a launcher for your programs and games, and it and the web version cover browsing, add-ons, the library, Live TV and playing. Plex is in the Android app for now. An iPhone and iPad edition is in `ios/` and is not released yet.

New here? A fresh install asks one question: **Sign in or register** (an account brings your add-ons, playlists and history; it is optional), **Try the demo** (a ready-made look and a sample list, nothing signed in, nothing plays until you add your own add-ons) or **Set it up myself** (the set-up guide).

## Why

Home screens on TVs and boxes fill up with ads and sponsored rows, and plenty of us have a 2–6 year old phone that still has a great screen, Wi-Fi, HDMI-over-USB-C or Cast, and enough power to stream 1080p. What it doesn't have is a living-room interface. Phone TV gives it one: a lean-back home screen with a featured carousel, a shelf of your streaming apps, and rows of what's on, closer to a Shield-style TV box than a phone launcher.

## Features

| | |
|---|---|
| **TV home screen** | Hero carousel, *Your apps* shelf, Movies / Shows tabs, auto-hiding top bar |
| **Runs Android TV apps** | Detects TV (leanback) editions of apps you've sideloaded and launches them correctly |
| **TV-style tiles** | Real Android TV banners when an app ships one; otherwise a banner built from the app's adaptive icon, or any image you choose |
| **Plex** | Link with a 4-character code at plex.tv/link. *Continue watching* with progress bars, *Recently added* |
| **Tune the hero** | Type 2–3 words like *asian romance*, *latest spanish* or *nigerian comedy* and the banner fills with matching titles. No account, no key |
| **Your lists (optional)** | Power users can add public Trakt lists (e.g. Black cinema, Nollywood, anime) as extra rows with their own Trakt Client ID. Off by default |
| **Keyboard & remote friendly** | Arrow keys page the hero carousel; D-pad focus everywhere; on-screen arrows for mouse users |
| **Title pages** | Every movie and show opens full screen: artwork, cast, seasons and episodes |
| **Live TV** | Add an M3U link or an Xtream login and get a guide: groups, favorites, search, what's on now and next. Works like a TV box's remote, with every button yours to change, and with touch. What you watch can go in your history by itself, after a question, or never. A Sports page from your guide, several channels at once on Android, and your own channel order. Shows that are over can be watched where the provider keeps them. Reminders for shows to come. Your provider's movies and shows, by category, and as a source on any title's page. What you watch can count toward your history |
| **Actor pages** | Every name in a cast opens a page: photo, biography and full filmography, sortable. Save a person to the Library or share their page as a link |
| **Scenes** | Mark a moment in a film or episode, name it, and jump straight back to it. Build a top 10 and share it |
| **Library** | Save movies and shows, save actors with everything they've been in, and keep a watch history that folds in Plex and Trakt. All of it sortable |
| **Trakt** | Sign in and your history and watchlist follow you. Finished films and episodes can be sent to Trakt, on Android and in the web version |
| **A player that knows the show** | Skip intro, the next episode at the credits, "if you love this actor" at the end of a film, and a More like this row you can browse while the film plays |
| **Picture modes** | Fit, fill, stretch, zooms, and Panorama: old 4:3 shows fill a widescreen TV with the middle of the picture kept in its true shape |
| **Faster loading** | The built-in player can load a film over several connections at once when one can't keep up, and backs off by itself if a host objects |
| **Household** | Several Phone TVs in one home keep the same library, history, Continue watching, add-ons and look, over your own network with no account |
| **What's on TV** | Add the address of your XMLTV guide and the home screen shows what is on your five favorite channels, with time left, and the movies on TV now and next |
| **Your streaming apps first** | A title that is on Netflix, HBO Max, Disney+ or another streaming app you have installed opens there. Other apps you have (Plex and the like) follow; apps that are not installed are not shown |
| **Channels** | A guide of always-on line-ups (networks, studios, genres) to tune in to at the live point. Phone TV's own schedules built from each catalog, not the networks' broadcasts |
| **Pick for me** | One suggestion at a time from what you've watched, with the reason |
| **Networks & studios** | See who made a title, browse everything else they made, save them to the Library |
| **Add-ons** | Paste Stremio add-on links or import them from a Stremio account with a code. Sources, subtitles and add-on catalog rows |
| **Continue watching** | Resume where you stopped, next episode when one ends, plus Trakt's paused items |
| **Discover** | Search titles and actors; browse popular, top rated, by year or by streaming service (with a TMDB key), by genre |
| **Profiles** | Separate saved titles, actors, history and Continue watching for each person in the house |
| **Make it yours** | Accent colors, pure black, card size and corners, banner layout, and a switch for each row |
| **Made for old hardware** | The video player, its decoders and the torrent engine are the only large dependencies, about 54 MB APK, lazy image loading, downsized disk cache, background-priority threads, spring scrolling |
| **Fullscreen** | Hides status and navigation bars; portrait and landscape layouts |
| **Your other screens** | One device can serve the web version to the phones and laptops on your Wi-Fi and fetch your channels for them, so they play providers that refuse web pages |
| **Your own server** | Sign in to Jellyfin or Emby and it is a source on every title |
| **Account (optional)** | Sign in with Google or a username and your Library, watch history, Continue watching, add-ons and Live TV playlists follow you between Android, Windows, Mac and the web version. Each device keeps its own home screen, look and plug-ins, and which add-ons are on. Sign-ins to other services never leave the device. Delete the account from Settings at any time |
| **Private** | No analytics or ads, and no account needed. Network calls: the public catalog and image CDN, Wikidata, Wikimedia Commons, Wikipedia and TVmaze (banner tuning, actors, casts), and your Plex server, Trakt, TMDB or add-ons if you set them up |

## Install

1. Download [`PhoneTV.apk`](https://zgenmedia.github.io/phone-tv/downloads/PhoneTV.apk) on the phone (the link always serves the newest version).
2. Open it and allow *Install unknown apps* for your browser or file manager.
   On Samsung, temporarily turn off **Settings › Security and privacy › Auto Blocker** if it blocks the install.
3. Press **Home** and choose **Phone TV**, or open it and go to **Settings › System › Make Phone TV my Home screen**.

From v0.8.0 Phone TV updates itself: it checks for new versions, downloads them in the background and installs with one tap (Android asks once for permission). Updates keep your favorites and settings.

Prefer the command line?

```sh
adb install -r PhoneTV.apk
adb shell cmd package set-home-activity com.kinglifer.tvlauncher/com.kinglifer.tvlauncher.MainActivity
```

## Turning an old phone into a TV box

- **Big screen:** USB-C to HDMI (phones with DisplayPort Alt Mode), MHL on older models, or Cast / Smart View / Miracast.
- **Control:** any Bluetooth keyboard, game controller or air-mouse remote. Phone TV supports D-pad focus.
- **Power:** keep it plugged in; enable your phone's battery-protect / 85 % charge limit if it has one.
- **Apps:** install TV editions where they exist. Phone TV puts them on the shelf with their TV banners.

## On NVIDIA Shield, Google TV and Fire TV

Tired of ads and sponsored rows on your TV's home screen? Phone TV runs on TV boxes too, with full remote support.

1. **Shield / Google TV:** sideload `PhoneTV.apk` (for example with the *Downloader* app or `adb install`).
   **Fire TV:** enable *Settings › My Fire TV › Developer options › Install unknown apps* for your downloader app, then open
   `https://zgenmedia.github.io/phone-tv/downloads/PhoneTV.apk`.
2. Open **Phone TV** from your apps row. D-pad moves, OK selects, MENU opens options, Back exits.
3. Long-press OK (or press MENU) on any app to favorite, hide or uninstall it.

**Making it the home screen.** TV platforms don't offer a "choose Home app" setting. Phone TV includes an optional, experimental
replacement (Settings › System › *Replace the TV home screen*) that steps in front of the stock launcher. On Fire TV it has to be switched on over ADB:

```sh
adb shell settings put secure enabled_accessibility_services com.kinglifer.tvlauncher/com.zgenmedia.tvhome.HomeKeeperService
adb shell settings put secure accessibility_enabled 1
```

System updates can block this, and you can turn it off the same way (set the first value to an empty string). Fire OS 6 or newer / Android 7.1 or newer.

## On a Windows PC or a Mac

Phone TV has its own computer app. No emulator is needed.

1. Open the [download page](https://zgenmedia.github.io/phone-tv/download.html). It picks the right file for your computer: an `.msi` installer or a portable `.zip` for Windows, a `.dmg` for Mac (Apple chip or Intel).
2. Install and open it. Windows may show a "Windows protected your PC" notice because the app is not signed with a paid certificate; choose *More info*, then *Run anyway*.
3. From version 0.57.1 the app updates itself from inside the app.

Plug the computer into a TV and you have a lean-back screen without buying a streaming box.

**Want the full Android app on a computer?** It also runs inside an Android emulator such as BlueStacks (Windows) or BlueStacks Air (Apple Silicon Macs): drag `PhoneTV.apk` onto the emulator window. Step by step: [Windows](https://zgenmedia.github.io/phone-tv/pc.html) and [Mac](https://zgenmedia.github.io/phone-tv/mac.html).

## In a browser

Open [zgenmedia.github.io/phone-tv/app](https://zgenmedia.github.io/phone-tv/app/) on a phone, tablet or computer. Open a setup file saved from the Android app, sign in, try the demo, or start fresh. Watch opens the title in the streaming service you have. Everything stays in that browser's own storage.

## Building from source

Requirements: JDK 17 and the Android SDK (platform 36).

```sh
git clone https://github.com/zGenMedia/phone-tv.git
cd phone-tv
./gradlew assembleSiteRelease
# → app/build/outputs/apk/site/release/app-site-release.apk
```

The iPhone and iPad edition lives in `ios/` (SwiftUI; the Xcode project is made with `xcodegen generate`). It carries the same version number as the Android app and is built on every change by the iOS workflow. Store rules shape it: everything is built in (nothing is downloaded later), and the store does the updating.

There are two editions of the Android code. **site** is the download from the website: it updates itself and adds plug-ins from Settings. **store** (`./gradlew bundleStoreRelease`, an Android App Bundle) is for the app stores: a separate app (`com.zgenmedia.phonetv`), updated by the store, with every engine built in and without the parts store rules leave to the store (installing packages, the Home-key keeper, payment links). Building it needs `patchelf` for the second engine's libraries, and `upload.properties` (same fields as below) for the store's upload key.

Without a `keystore.properties` file the build is signed with the standard debug key, which is fine for sideloading. Release signing reads `keystore.properties` from the project root:

```properties
storeFile=keystore/your-key.jks
storePassword=…
keyAlias=…
keyPassword=…
```

### Project layout

```
app/src/main/java/com/zgenmedia/tvhome/
  HomeActivity.java       home screen, remote navigation, dialogs, actions
  DetailsScreen.java      full-screen page for one movie or show
  SettingsScreen.java     settings page (two panes sideways, stacked upright)
  PersonScreen.java       full-screen page for one actor and their work
  Overlay.java            contract for pages shown above the home screen
  Library.java            saved titles, saved actors and watch history, kept on the device
  People.java             a title's cast, actor profiles and filmographies from Wikidata
  CaseScreen.java         what the phone shows while a TV is attached; screen saver
  CoolingLoopView.java    the animated cooling loop
  TvHomeActivity.java     the home screen as it runs on an attached TV
  Motion.java             shared timing, easing and focus scrolling
  AppRepository.java      phone + Android TV app discovery, launching, favorites
  TileArt.java            TV banners, adaptive-icon banners, custom tile images
  CatalogRepository.java  public movie/show catalog with offline cache
  PlexClient.java         plex.tv PIN linking, server discovery, library rows
  ImageLoader.java        downsampling memory + disk image cache, lazy loading
  MediaItem.java          one title from either source
  Prefs.java, Ui.java, Http.java
```

Views are built in code (no XML layouts, no androidx) so the whole screen rebuilds in one pass on rotation or size changes and the APK stays tiny.

## FAQ

**Is this the real Android TV / Google TV?**
No. Google's TV software only runs on certified TV hardware. Phone TV is an independent launcher that recreates the experience on phones, tablets, TV boxes and computers.

**Does it run on PC or Mac?**
Yes, as its own app for Windows and Mac, with no emulator. See [On a Windows PC or a Mac](#on-a-windows-pc-or-a-mac). There is a web version too.

**Does it come with movies, shows or channels?**
No. Phone TV is the screen and the player. What you can watch comes from the apps you have installed, your own Plex server, the add-ons you add and the playlists you bring.

**Will TV-only apps work?**
Most TV editions install and launch. Some expect a remote (use a Bluetooth controller) or lock to landscape.

**Where do the movie and show rows come from?**
The open Cinemeta catalog (the same metadata Stremio uses). No API key, no account. Titles open in whichever app you choose.

**Does it collect data?**
No analytics, no tracking. A Phone TV account is optional and keeps your Library, watch history, add-on links and Live TV playlists (with any login in them). Plex tokens are stored only on the device and excluded from backups.

## Contributing

Issues and pull requests are welcome. Keep changes dependency-free where possible and test on a low-end device if you can. That's who this is for.

## Support

Phone TV is free and always will be. If it gave an old phone a second life or cleaned up your TV's home screen, you can [buy zGenMedia a coffee on Ko-fi](https://ko-fi.com/zgenmedia/tiers).

---

## Credits

Actor photos come from [Wikimedia Commons](https://commons.wikimedia.org) and biographies from [Wikipedia](https://www.wikipedia.org), each under its own free license (mostly CC BY-SA). Filmographies and casts come from [Wikidata](https://www.wikidata.org) and [TVmaze](https://www.tvmaze.com). Titles and artwork come from the catalogs and add-ons you set up. With a TMDB key, where a title is streaming comes from TMDB, which takes it from [JustWatch](https://www.justwatch.com).

Video formats the device cannot decode itself are decoded with [NextLib](https://github.com/anilbeesetti/nextlib) (GPL-3.0, built on FFmpeg). The optional second player engine plug-in is [mpv](https://mpv.io) (GPL-2.0-or-later builds, with FFmpeg), from the [libmpv](https://github.com/jarnedemeulemeester/libmpv-android) build published by the Findroid project (GPL-3.0). Torrent sources are played with [libtorrent4j](https://github.com/aldenml/libtorrent4j) (MIT), and QR codes are drawn with [ZXing](https://github.com/zxing/zxing) (Apache 2.0). The site edition's on-TV Home button setup talks to the TV's own debugging service with [libadb-android](https://github.com/MuntashirAkon/libadb-android) (GPL-3.0-or-later), with [Bouncy Castle](https://www.bouncycastle.org) (MIT) and [HiddenApiBypass](https://github.com/LSPosed/AndroidHiddenApiBypass) (Apache 2.0).

## License

Phone TV is licensed under the **GNU GPL v3.0** from version 0.7.0 onward: you can use, study, share and modify it, but anything you distribute that's built on it must stay open source under the same license and keep the copyright notice. Versions up to 0.6.0 were released under MIT.

Made by [zGenMedia](https://zgenmedia.com) · © 2026 zGenMedia

## Trakt

Phone TV uses Trakt but is not endorsed or certified by Trakt. It reads your Trakt data (history, watchlist, lists) and, only while you are signed in and have it switched on, adds the films and episodes you finish and the titles you save. See the [privacy page](https://zgenmedia.github.io/phone-tv/privacy.html).

<sub>Phone TV is an independent project and is not affiliated with or endorsed by Google, NVIDIA, Plex, Stremio or Nuvio. Android and Android TV are trademarks of Google LLC. Movie and show metadata and artwork are provided by third-party services and belong to their respective owners.</sub>

## How the computer app and the web version are built

The computer app's files are on the [download page](https://zgenmedia.github.io/phone-tv/download.html) and the
[releases page](https://github.com/zGenMedia/phone-tv/releases). Its code is in `desktop/`. It builds the Android
app's own catalog, add-on, library and download-service classes against small stand-ins for the Android classes
they use (`desktop/shim/`), and adds screens in JavaFX and a player on libVLC.

    ./gradlew -p desktop run

The web version is the static page in `docs/app/`.

The computer app includes software from other projects: VLC's engine libVLC (LGPL-2.1 or later, with plug-ins
under the GPL), vlcj and vlcj-javafx (GPL-3.0), Jamepad and Gson (Apache 2.0), SDL and the SDL game controller list (zlib), kXML2 (BSD), TwelveMonkeys ImageIO (BSD 3-Clause), OpenJFX and the Java runtime (GPL-2.0 with the Classpath
exception), JNA (LGPL-2.1 or Apache-2.0) and Android's org.json (Apache-2.0). The web version loads hls.js
(Apache-2.0) and includes mpegts.js (Apache-2.0) and Mediabunny with its AC-3 decoder (MPL-2.0; the decoder is built from FFmpeg, LGPL-2.1 or later).
