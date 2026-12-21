# Kiaplay

A retro, 80s-style home screen for **Chromecast with Google TV**. Black background, cream and red, CRT scanlines and film grain, and a startup ident that switches on like an old picture tube.

## What it does

- **Startup animation** with synthesised sound, every time the TV turns on, only after a restart, or never. Length, sound, volume and skip-on-key can be set.
- **Home**: a featured "keep watching" title with backdrop, finish time ("ferdig kl. 21:47") and progress, a row of covers and your favourite apps.
- **Films, series and music** straight from your own **Jellyfin** server: genre filters, sorting, seasons and episodes, favourite and watched toggles.
- **Apps**: every installed TV app, with favourites that show up on the home screen.
- **Quick menu** (☰ or the Menu key): TV settings, Wi‑Fi and volume.
- **Weather** from MET Norway for Bergen, Oslo, Trondheim, Stavanger or Tromsø.
- **CRT effects** (scanlines, rounded corners, grain) that can be switched off.

## Install

1. Download `kiaplay.apk` from the latest [release](../../releases) (or the Actions artifact) and install it with `adb install kiaplay.apk`.
2. Make Kiaplay the home screen. Google TV does not let you pick another launcher, so the stock one has to be switched off over adb:

   ```sh
   adb shell pm disable-user --user 0 com.google.android.apps.tv.launcherx
   adb shell pm disable-user --user 0 com.google.android.tungsten.setupwraith
   ```

   To undo it, run the same commands with `pm enable` instead.
3. Open **Innstillinger** in Kiaplay and log in to Jellyfin (address like `192.168.1.20:8096`).
4. Updates: open **Innstillinger → Oppdateringer** and press *Oppdater*. Kiaplay downloads the newest release from GitHub and installs it (the first time, allow Kiaplay to install apps). It also checks by itself every six hours and shows a notice on the home screen. Obtainium still works if you prefer it.

## Kiaplay ADB (phone app)

`kiaplay-adb.apk` in each release is a small Android app for your phone that talks to the Chromecast over Wi‑Fi (Wireless debugging), so you don't need a PC:

1. On the TV: Settings → System → About → tap *Android TV OS build* 7 times. Then Settings → System → Developer options → **Wireless debugging** on → *Pair device with pairing code*.
2. In Kiaplay ADB: enter the TV's IP, the pairing port and the six-digit code → **PAR** (first time only).
3. Enter the port shown at the top of the Wireless debugging screen → **KOBLE TIL**.
4. Use the buttons: make Kiaplay the home screen, go back to Google TV, install the newest Kiaplay, install any APK from the phone, start Kiaplay, or run your own `adb shell` command.

The ADB code is vendored from [libadb-android](https://github.com/MuntashirAkon/libadb-android) (Apache-2.0) and [spake2-java](https://github.com/MuntashirAkon/spake2-java) (LGPL-3.0); their licences are in `remote/third_party/`.

## Playback

Kiaplay has its own player. It plays straight from Jellyfin, resumes where you left off, and reports progress back, so "keep watching" and watched status stay right in Jellyfin and its other apps. Files the TV can't decode are transcoded by the server automatically. Series play on into the next episode, and albums play as a queue.

Remote: **OK** pause/play, **◀ / ▶** back 10 s / forward 30 s, **▼** audio track and subtitles, **▲** show the progress bar, **Back** stop.

Subtitles: text subtitles (SRT, ASS, embedded or external) are fetched from Jellyfin as WebVTT and work in direct play and transcoding. Picture subtitles (PGS, DVD) work in direct play. Preferred audio and subtitle language are set in the settings.

In the settings you can choose an external player (VLC etc.) or the Jellyfin app instead.

## Building

GitHub Actions builds a release APK on every push to `main`. Signed releases need these repository secrets: `KEYSTORE_BASE64`, `STORE_PASSWORD`, `KEY_PASSWORD`, `KEY_ALIAS`. Without them the build still runs, but the APK is signed with a throwaway debug key and is only uploaded as an Actions artifact, not as a release.

Fonts: Anton and VT323, both under the SIL Open Font License.
