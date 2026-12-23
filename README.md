# Hearth

A fireplace for your TV, with a small card that shows what's playing on Spotify. For Android TV and
Google TV; made with the NVIDIA Shield in mind.

![A full-screen fireplace with the song card in the corner](docs/screenshots/fireplace.png)

![A Christmas fireplace, here on Google TV](docs/screenshots/christmas.png)

- **The fire fills the screen, without sound.** Any YouTube video works. It loops, stays muted, never takes
  the audio away from Spotify, and picks up again after a network drop.
- **A small song card** with cover, title, artist and progress, for music on *any* of your Spotify devices.
  Four corners, three sizes. It moves a few pixels now and then to prevent burn-in.
- **Log in with your phone** by scanning a QR code. No passwords with the remote.
- **Easy to pick a video:** ready-made fireplaces, YouTube search, your own playlists, or paste a link on your phone.

| Pick a video | Log in | Song card |
|---|---|---|
| ![Video picker](docs/screenshots/videos.png) | ![QR code login](docs/screenshots/accounts.png) | ![Song card settings](docs/screenshots/song-card.png) |

<details><summary>The phone page</summary><img src="docs/screenshots/phone.png" width="320" alt="Phone page"></details>

The song in the screenshots is a made-up example.

## Install

1. On the TV, open *Settings > Device Preferences > About* and press OK on *Build* seven times. Then turn on
   *Developer options > Network debugging* (on some devices *USB debugging* or *Wireless debugging*).
2. Build and install, with JDK 17 or newer and the Android SDK:

   ```sh
   ./gradlew assembleDebug
   adb connect <ip of the TV>
   adb install -r app/build/outputs/apk/debug/app-debug.apk
   ```

The same APK runs on Android TV and Google TV, Android 8 or newer. The fireplaces work right away.

**Remote:** OK opens the menu, Back closes it.

## Connect Spotify

Spotify only lets registered apps read what's playing, so you register your own once. It is free, but the
account that owns the app needs Spotify Premium.

1. Create an app in the [Spotify dashboard](https://developer.spotify.com/dashboard). Choose *Web API* and add the
   redirect URI `http://127.0.0.1:8765/callback`. Copy the **Client ID** (the secret isn't needed).
2. On the TV open *Accounts* and scan the QR code. Paste the Client ID and tap *Log in with Spotify*.
3. After you agree, the phone says it can't open `127.0.0.1`. That is expected: copy the address, paste it on the
   first page, and tap *Finish login*.

You can avoid step 3's copying in two ways:

- **From a computer with adb:** run `adb forward tcp:8765 tcp:8765` and open `http://127.0.0.1:8765/<key>`, with the key
  that the TV shows below the QR code. The login then completes by itself.
- **With a relay page:** host [docs/callback.html](docs/callback.html) at an `https://` address of yours. Add that
  address as a redirect URI in the Spotify dashboard, and on the phone page under *Redirect address*. It passes the
  answer on to the TV in your own network.

Spotify asks you to log in again every six months.

## Connect YouTube (optional)

Needed only for search and your own playlists.

1. In the [Google Cloud console](https://console.cloud.google.com/) create a project and enable **YouTube Data API v3**.
2. Set up the OAuth consent screen (*External*), then set its status to **In production**. While it says *Testing*,
   Google ends your login after 7 days.
3. Create an OAuth client of the type **TVs and Limited Input devices**.
4. Scan the QR code on the TV, enter the client ID and secret, and tap *Log in with Google*. Open the link and enter the
   code. Google warns that the app isn't verified; it is your own app, so continue.

Google allows 100 searches a day.

## Good to know

- YouTube may show **ads**, also if you have Premium: the YouTube login gives access to search and playlists, not to
  the player. Many fireplace videos have none.
- This is for personal use. YouTube's terms don't allow apps to put things on top of its player, so don't publish it
  in a store as it is.
- Logins are kept in the app's private storage on the TV. The phone page is reachable only in your home network, only
  while the app is on screen, and only with the key from the QR code. It uses plain `http`, so use a network you trust.

## Development

```sh
./gradlew testDebugUnitTest lintDebug
adb shell am start -n io.github.huleboer.hearth/.MainActivity --ez demo true   # example song, debug builds only
```

To test, build, install and start the app on your own TV in one go, put its address in `local.properties` (ignored by
git) as `tv.address=<ip of the TV>:5555`, and run:

```sh
scripts/deploy.sh   # --skip-tests for a quicker push
```

## License

[MIT](LICENSE), for the code. The videos and thumbnails, also in the screenshots, belong to their creators on YouTube. Not affiliated with YouTube, Google, Spotify or NVIDIA.
