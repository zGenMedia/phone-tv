<div align="center">

# Phone TV

**Android TV on mobile devices, finally.**

A free, open-source, TV-style home screen that turns any Android phone (especially the old one in your drawer) into a streaming box. Runs on Windows PCs and Apple Silicon Macs too, through BlueStacks, for a clean lean-back screen on the big TV.

[**Download the latest APK**](https://zgenmedia.github.io/phone-tv/downloads/PhoneTV.apk) · [Website](https://zgenmedia.github.io/phone-tv/) · [Guide: turn any device into a TV](https://zgenmedia.github.io/phone-tv/guide.html) · [Support on Ko-fi](https://ko-fi.com/zgenmedia/tiers) · [zGenMedia](https://zgenmedia.com)

![Build](https://github.com/zGenMedia/phone-tv/actions/workflows/build.yml/badge.svg)
![Android 7.1+](https://img.shields.io/badge/Android-7.1%2B-3ddc84)
![APK size](https://img.shields.io/badge/APK-~7%20MB-informational)
![License: GPL-3.0](https://img.shields.io/badge/license-GPL--3.0-blue)

</div>

---

<p align="center">
  <img src="docs/assets/screens/pc-bluestacks-landscape.jpg" width="68%" alt="Phone TV in landscape on a Windows PC via BlueStacks">
  &nbsp;
  <img src="docs/assets/screens/phone-portrait.jpg" width="22%" alt="Phone TV in portrait on an Android phone">
</p>
<p align="center"><sub>Real screenshots: Windows PC via BlueStacks (left) and an Android phone in portrait (right).</sub></p>

## Why

Plenty of us have a 2–6 year old phone that still has a great screen, Wi-Fi, HDMI-over-USB-C or Cast, and enough power to stream 1080p. What it doesn't have is a living-room interface. Phone TV gives it one: a lean-back home screen with a featured carousel, a shelf of your streaming apps, and rows of what's on, closer to a Shield-style TV box than a phone launcher.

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
| **Library** | Save movies and shows, save actors with everything they've been in, and keep a watch history that folds in Plex and Trakt. All of it sortable |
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
| **Made for old hardware** | The video player, its decoders and the torrent engine are the only large dependencies, about 55 MB APK, lazy image loading, downsized disk cache, background-priority threads, spring scrolling |
| **Fullscreen** | Hides status and navigation bars; portrait and landscape layouts |
| **Private** | No accounts, analytics or ads. Network calls: the public catalog and image CDN, Wikidata, Wikimedia Commons, Wikipedia and TVmaze (banner tuning, actors, casts), and your Plex server, Trakt, TMDB or add-ons if you set them up |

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

## On a Windows PC (BlueStacks)

1. Install the free [BlueStacks](https://www.bluestacks.com/) player.
2. Drag `PhoneTV.apk` onto the BlueStacks window, or use its *Install APK* button.
3. Open Phone TV and switch BlueStacks to fullscreen. Mouse and keyboard work out of the box; BlueStacks also supports game controllers.

## On a Mac (BlueStacks Air)

1. Install [BlueStacks Air](https://www.bluestacks.com/mac) on an Apple Silicon Mac (M1 to M4, 8 GB RAM or more).
2. Drag `PhoneTV.apk` onto the BlueStacks Air window. If Air doesn't offer to install it, turn on Android Debug Bridge in Air's settings and run `adb install ~/Downloads/PhoneTV.apk` (`brew install android-platform-tools` gets you `adb`).
3. Open Phone TV and go fullscreen. Step-by-step: [zgenmedia.github.io/phone-tv/mac.html](https://zgenmedia.github.io/phone-tv/mac.html)

Plug the PC into a TV and you have a lean-back home screen without buying a streaming box.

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
No. Google's TV software only runs on certified TV hardware. Phone TV is an independent launcher that recreates the experience on a phone.

**Does it run on PC?**
Yes, inside BlueStacks on Windows. See [On a Windows PC](#on-a-windows-pc-bluestacks).

**Will TV-only apps work?**
Most TV editions install and launch. Some expect a remote (use a Bluetooth controller) or lock to landscape.

**Where do the movie and show rows come from?**
The open Cinemeta catalog (the same metadata Stremio uses). No API key, no account. Titles open in whichever app you choose.

**Does it collect data?**
No analytics, no tracking. Plex tokens are stored only on the device and excluded from backups.

## Contributing

Issues and pull requests are welcome. Keep changes dependency-free where possible and test on a low-end device if you can. That's who this is for.

## Support

Phone TV is free and always will be. If it gave an old phone a second life, you can [buy zGenMedia a coffee on Ko-fi](https://ko-fi.com/zgenmedia/tiers).

---

## Credits

Actor photos come from [Wikimedia Commons](https://commons.wikimedia.org) and biographies from [Wikipedia](https://www.wikipedia.org), each under its own free license (mostly CC BY-SA). Filmographies and casts come from [Wikidata](https://www.wikidata.org) and [TVmaze](https://www.tvmaze.com). Titles and artwork come from the catalogs and add-ons you set up. With a TMDB key, where a title is streaming comes from TMDB, which takes it from [JustWatch](https://www.justwatch.com).

Video formats the device cannot decode itself are decoded with [NextLib](https://github.com/anilbeesetti/nextlib) (GPL-3.0, built on FFmpeg). The optional second player engine plug-in is [mpv](https://mpv.io) (GPL-2.0-or-later builds, with FFmpeg), from the [libmpv](https://github.com/jarnedemeulemeester/libmpv-android) build published by the Findroid project (GPL-3.0). Torrent sources are played with [libtorrent4j](https://github.com/aldenml/libtorrent4j) (MIT), and QR codes are drawn with [ZXing](https://github.com/zxing/zxing) (Apache 2.0). The site edition's on-TV Home button setup talks to the TV's own debugging service with [libadb-android](https://github.com/MuntashirAkon/libadb-android) (GPL-3.0-or-later), with [Bouncy Castle](https://www.bouncycastle.org) (MIT) and [HiddenApiBypass](https://github.com/LSPosed/AndroidHiddenApiBypass) (Apache 2.0).

## License

Phone TV is licensed under the **GNU GPL v3.0** from version 0.7.0 onward: you can use, study, share and modify it, but anything you distribute that's built on it must stay open source under the same license and keep the copyright notice. Versions up to 0.6.0 were released under MIT.

Made by [zGenMedia](https://zgenmedia.com) · © 2026 zGenMedia

## Trakt

Phone TV uses Trakt but is not endorsed or certified by Trakt. It only reads your Trakt data (history, watchlist, lists). See the [privacy page](https://zgenmedia.github.io/phone-tv/privacy.html).

<sub>Phone TV is an independent project and is not affiliated with or endorsed by Google, NVIDIA, Plex, Stremio or Nuvio. Android and Android TV are trademarks of Google LLC. Movie and show metadata and artwork are provided by third-party services and belong to their respective owners.</sub>

## Windows, Mac and the web

Phone TV also runs as a computer app, with no emulator: an `.msi` for Windows and a `.dmg` for Mac, on the
[releases page](https://github.com/zGenMedia/phone-tv/releases). Its code is in `desktop/`. It builds the Android
app's own catalog, add-on, library and download-service classes against small stand-ins for the Android classes
they use (`desktop/shim/`), and adds screens in JavaFX and a player on libVLC.

    ./gradlew -p desktop run

The web version is the static page in `docs/app/`.

The computer app includes software from other projects: VLC's engine libVLC (LGPL-2.1 or later, with plug-ins
under the GPL), vlcj and vlcj-javafx (GPL-3.0), TwelveMonkeys ImageIO (BSD 3-Clause), OpenJFX and the Java runtime (GPL-2.0 with the Classpath
exception), JNA (LGPL-2.1 or Apache-2.0) and Android's org.json (Apache-2.0). The web version loads hls.js
(Apache-2.0).
