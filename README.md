# Ambience for Spotify

A fireplace, a snowy forest, a beach or space on your TV, with a small card that
shows what's playing on Spotify. For Android TV, Google TV and phones; made with the NVIDIA Shield in mind.

![A full-screen fireplace with the song card in the corner](docs/screenshots/fireplace.png)

![A Christmas fireplace, here on Google TV](docs/screenshots/christmas.png)

- **The video fills the screen, without sound.** Any YouTube video works. It loops, stays muted, never takes
  the audio away from Spotify, and picks up again after a network drop.
- **A small song card** with cover, title, artist and progress.
  Four corners, three sizes, and as see-through as you like. It moves a few pixels now and then to prevent burn-in.
- **Lyrics while they sing,** if you turn them on under *Settings*: the current line and the next one.
- **No login needed.** The app finds stereos in your home network that tell what they play, and also sees Spotify on the TV itself.
- **Easy to pick a video:** ready-made fireplaces, Christmas, winter, beaches, waterfalls, northern lights, space, aquariums, Halloween and hell, YouTube search, your own playlists, or paste a link on your phone.

| Pick a video | Settings |
|---|---|
| ![Video picker](docs/screenshots/videos.png) | ![Settings](docs/screenshots/settings.png) |

The song in the screenshots is a made-up example.

## Install

1. On the TV, open *Settings > Device Preferences > About* and press OK on *Build* seven times. Then turn on
   *Developer options > Network debugging* (on some devices *USB debugging* or *Wireless debugging*).
2. Download the APK from the [latest release](https://github.com/huleboer/android_tv_youtube_background_spotify_front/releases/latest)
   and install it from a computer with [adb](https://developer.android.com/tools/releases/platform-tools):

   ```sh
   adb connect <ip of the TV>
   adb install -r Ambience-for-Spotify.apk
   ```

On a phone, just open the downloaded APK.

To build it yourself, with JDK 17 or newer and the Android SDK, run `./gradlew assembleDebug`. The APK ends up in
`app/build/outputs/apk/debug`. Uninstall the downloaded one first, since yours is signed with another key.

The same APK runs on Android TV and Google TV, Android 8 or newer. The ready-made videos work right away.

**Remote:** OK or Back opens the menu, Back closes it. Home leaves the app.

## On a phone, when you visit someone

The same APK runs on a phone. Tap the screen for the menu, and tap *Cast* to mirror the phone to a TV on the network you
are on. If the TV isn't listed, open the Google Home app, pick it and tap *Cast my screen*. Under *Settings*, tap *Give access* once: the
card then shows what Spotify on the phone plays, also when it plays on someone else's speaker. If Android calls that a
restricted setting, open the app's *App info*, tap the three dots and choose *Allow restricted settings*.

To show another video, tap *Share* in the YouTube app and pick this app.

## Show the song, without a login

**On a stereo or speaker:** nothing to set up. The app looks for devices that share what they play over UPnP, such as WiiM
and other Linkplay streamers, and follows the one that is playing. It only reads, and never controls them. Not every
device shares its song when Spotify plays on it.

**In Spotify on the TV itself:** give the app notification access once. Android requires that to see what another app is playing; the app reads no
notifications.

```sh
adb shell cmd notification allow_listener io.github.huleboer.hearth/io.github.huleboer.hearth.MusicAccess
```

Then pick the TV as the device in Spotify on your phone. The Spotify app must be installed on the TV.

## Connect Spotify (optional)

Needed only to show music from devices that don't share it themselves, such as your phone.

Spotify only lets registered apps read what's playing, so you register your own once. It is free, but the
account that owns the app needs Spotify Premium.

1. Create an app in the [Spotify dashboard](https://developer.spotify.com/dashboard). Choose *Web API* and add the
   redirect URI `http://127.0.0.1:8765/callback`. Copy the **Client ID** (the secret isn't needed).
2. On the TV open *Settings* and scan the QR code under *Your own video*. Open *One-time setup*, paste the Client ID and tap *Save and log in*.
3. After you agree, the phone says it can't open `127.0.0.1`. That is expected: copy the address, go back to the
   first page, reload it, open *The browser can't open 127.0.0.1?*, paste the address and tap *Finish login*.

You can avoid step 3's copying in two ways:

- **From a computer with adb:** run `adb forward tcp:8765 tcp:8765` and open `http://127.0.0.1:8765/<key>`, with the key
  that the TV shows below that QR code. The login then completes by itself.
- **With a relay page:** host [docs/callback.html](docs/callback.html) at an `https://` address of yours. Add that
  address as a redirect URI in the Spotify dashboard, and on the phone page under *One-time setup*. It passes the
  answer on to the TV in your own network.

Spotify asks you to log in again every six months.

## Connect YouTube (optional)

Needed only for search and your own playlists.

1. In the [Google Cloud console](https://console.cloud.google.com/) create a project and enable **YouTube Data API v3**.
2. Set up the OAuth consent screen (*External*), then set its status to **In production**. While it says *Testing*,
   Google ends your login after 7 days.
3. Create an OAuth client of the type **TVs and Limited Input devices**.
4. Scan the QR code under *Your own video* in *Settings* on the TV, open *One-time setup*, enter the client ID and secret, and tap *Save and log in*. The next
   button copies the code and opens Google, where you paste it. Google warns that the app isn't verified; it is your own app, so continue.

Google allows 100 searches a day.

## Skip typing the IDs

If you build the app yourself, put your IDs in `local.properties` (ignored by git). Debug builds then have them filled
in, and the phone page has just a login button for each. With `spotify.redirect` set to a relay page, nothing has to be copied
for Spotify either: the TV then shows one QR code that opens Spotify's login, and one for YouTube. All of them are optional:

```properties
spotify.clientId=...
spotify.redirect=https://...
google.clientId=....apps.googleusercontent.com
google.clientSecret=...
```

Don't share an APK that you built this way: your IDs are inside it.

## Good to know

- YouTube may show **ads**, also if you have Premium: the YouTube login gives access to search and playlists, not to
  the player. Many long background videos have none.
- This is for personal use. YouTube's terms don't allow apps to put things on top of its player, so don't publish it
  in a store as it is.
- **Lyrics** are off until you turn them on. They come from [LRCLIB](https://lrclib.net), a free database made by
  volunteers, so some songs have none. While lyrics are on, the title, artist, album and length of each song are sent
  there.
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
