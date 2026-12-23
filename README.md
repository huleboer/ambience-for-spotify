# Ambience for Spotify

A fireplace, a snowy forest, a beach or space on your TV, with a small card that
shows what's playing on Spotify. For Android TV, Google TV and phones; made with the NVIDIA Shield in mind.

![A full-screen fireplace with the song card in the corner](docs/screenshots/fireplace.png)

![A Christmas fireplace, here on Google TV](docs/screenshots/christmas.png)

- **The video fills the screen, without sound** unless you want the crackling fire or the waves: *Player > Sound from
  the video*. Any YouTube video works. It loops, goes silent while Spotify plays on the same device, and picks up again after a network drop.
- **A small song card** with cover, title, artist and progress.
  Four corners, three sizes, as see-through as you like, and with or without a box around it. It moves a few pixels now and then to prevent burn-in.
- **Lyrics while they sing,** if you turn them on under *Lyrics*: the current line and the next one,
  in white or black, with the word being sung in bold or in colour. They fade, roll up or roll sideways, in a box or straight on the video. The word is an estimate, since the lyrics only tell when each line starts.
  If they come too early or too late, move them with *Earlier* and *Later*. The app remembers that for each speaker.
- **Two players** to choose from under *Player*: the built-in one, which suits most TVs, or the TV's own YouTube app, for the best picture on a strong box. See [Which player?](#which-player)
- **Photos** instead of the video: all the time, when a song has no music video, or for a moment between the songs. From phones, where guests can send some too, or from albums in Google Photos. See [Photos](#photos).
- **Music videos,** if you turn them on under *Player*: while a song with an official video on YouTube plays, that video is on,
  silent and in step with the song. When a song has none, or its owner doesn't allow it in other apps, your own video is back. Spotify's own music videos
  can't be used, since Spotify doesn't let other apps show them. YouTube's links to other videos at the end are hidden; over the YouTube app, your photos or the
  song's cover take their place. If the video still is a little early or late, press left or right; the app remembers it for each video.
- **Pub mode:** the bar's menu beside the video, for a moment between the songs, or both, and the last two check-ins on Untappd. See [Pub mode](#pub-mode).
- **A clock,** if you like.
- **The volume of the music** under *Music*, for a stereo in your network or whatever Spotify plays on. The volume buttons on the remote are still for the TV.
- **Codes for guests** under *Guests*: to join your Wi-Fi, your Spotify Jam, or to send photos. See [Guests](#guests).
- **A countdown** that stops the music, after 30 minutes or at ten o'clock, say. Keep the app open until then.
- **Night mode** is like lamplight: dim, warm and with little blue, so that it draws less attention late in the evening.
- **The next 3, 5 or 10 songs,** with who added them, and the name of the playlist, if you connect Spotify. While its DJ picks the songs, the card says so instead.
- **Next and previous song from the remote:** the rewind and fast forward buttons, or channel up and down. Left and right can do it too, see *Settings*. In the menu they only move around.
- **Each choice explains itself:** move to it, and the text at the bottom tells what it does before you press OK.
- **No login needed** for the rest. The app finds stereos in your home network that tell what they play, and also sees Spotify on the TV itself.
- **Easy to pick a video:** ready-made fireplaces, Christmas, winter, beaches, waterfalls, northern lights, space, aquariums, Halloween and hell, YouTube search on the TV or on your phone, or paste a link.

| Volume, next song and countdown | Pub mode, with codes for the guests |
|---|---|
| ![The Music page](docs/screenshots/music.png) | ![A bar menu, check-ins and QR codes beside the fireplace](docs/screenshots/pub.png) |

The song, the bar and the codes in the screenshots are made-up examples.

## Install

1. On the TV, open *Settings > Device Preferences > About* and press OK on *Build* seven times. Then turn on
   *Developer options > Network debugging* (on some devices *USB debugging* or *Wireless debugging*).
2. Download the APK from the [latest release](https://github.com/huleboer/ambience-for-spotify/releases/latest)
   and install it from a computer with [adb](https://developer.android.com/tools/releases/platform-tools):

   ```sh
   adb connect <ip of the TV>
   adb install -r Ambience-for-Spotify.apk
   ```

On a phone, just open the downloaded APK.

The release also has *Ambience TV*, the edition made for Google Play: no YouTube, lyrics or Spotify login, but a fireplace, snow, northern lights and space
that the app draws itself. Both can be installed, but use one at a time. [What differs, and why](docs/google-play.md).

To build it yourself, with JDK 17 or newer and the Android SDK, run `./gradlew assembleRelease`. The APK ends up in
`app/build/outputs/apk/release`. Uninstall the downloaded one first, since yours is signed with another key.

The same APK runs on Android TV and Google TV, Android 8 or newer. The ready-made videos work right away.

**Remote:** OK or Back opens the menu, Back closes it. Rewind and fast forward go to the previous and the next song. Left and right wind the video, faster the longer you hold them.
While photos are on, left and right change the photo. Home leaves the app.

## On a phone, when you visit someone

The same APK runs on a phone. Tap the screen for the menu, drag sideways to wind the video, and tap *Cast* to mirror the phone to a TV on the network you
are on. If the TV isn't listed, open the Google Home app, pick it and tap *Cast my screen*. Under *Settings*, tap *Give access* once: the
card then shows what Spotify on the phone plays, also when it plays on someone else's speaker. If Android calls that a
restricted setting, open the app's *App info*, tap the three dots and choose *Allow restricted settings*.

To show another video, tap *Share* in the YouTube app and pick this app.

## Show the song, without a login

**On a stereo or speaker:** nothing to set up. The app looks for devices that share what they play over UPnP, such as WiiM
and other Linkplay streamers, and follows the one that is playing. It only reads, except when you change the song or the volume, and when the countdown pauses the music. Not every
device shares its song when Spotify plays on it.

**In Spotify on the TV itself:** give the app notification access once. Android requires that to see what another app is playing; the app reads no
notifications.

```sh
adb shell cmd notification allow_listener io.github.huleboer.hearth/io.github.huleboer.hearth.MusicAccess
```

Then pick the TV as the device in Spotify on your phone. The Spotify app must be installed on the TV.

## Connect Spotify (optional)

Everything else works without it. A login adds the next songs, and music from devices that don't share it themselves, such as
your phone. The downloaded APK has no Spotify app built in, since Spotify only lets a few approved accounts use each one. So
everyone who wants this registers their own.

The next songs come from Spotify's own queue, also when it shuffles. Who added a song is only known for playlists that you
own. Spotify gives IDs instead of names, so you can name people on the phone page. For some music, such as playlists made by Spotify, it
doesn't tell what comes next; *Accounts* then says so.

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

## Which player?

| | Built in | YouTube app |
|---|---|---|
| Best for | Most TVs and small devices | A strong box, such as the NVIDIA Shield |
| Picture | Up to the 4K stream, but most TV boxes draw apps in 1080p, so then it is a cleaner 1080p | The video has a layer of its own in the TV's full resolution, which a box like the Shield can also upscale |
| Music videos | Closely in step with the song | Within about half a second, and a few seconds to change video |
| Memory | Least | Two apps at once |
| Quality and volume | You choose | YouTube chooses the quality; the sound is on or off |
| Videos | Only those that may be shown in other apps | All, with the account you have there |

With the YouTube app the picture comes from that app, and this one lies see-through on top. To loop and wind the video it needs the
same notification access as [Spotify on the TV](#show-the-song-without-a-login). The YouTube app has no volume of its own, so with the video's sound off, the whole TV box is
silent until you leave the app. Play the music on another device then.

## Photos

Open *Photos* on the TV.

- **From phones:** scan the code and choose photos. Guests can scan it too: it lets them send photos and nothing else. The phone makes them smaller first and leaves out where
  they were taken. They stay on the TV, up to 300, also when it is switched off. To remove some, scan the code under *Settings* and open *Photos from this phone*.
- **From Google Photos:** scan, log in and pick the albums in Google Photos. New photos in them show up by themselves. The app only sees the albums you pick. This needs the same Google app ID as
  [YouTube](#connect-youtube-optional), with **Google Photos Ambient API** enabled in the same project.

Photos that others have posted from a place on Instagram, Facebook or Snapchat can't be shown: none of them lets an app ask for that.

## Guests

Open *Guests* on the TV and scan a code with your own phone to set it up. The codes are always on that page, and can stay beside the video too.

- **Wi-Fi:** write the network's name and password once. Android doesn't let apps read them. Anyone who scans the code, or sees it in a picture, can join, so use your guest network if you have one.
  It must let its guests reach the TV if they are to send photos.
- **Spotify Jam:** start a Jam in Spotify on your phone, pick *Invite* and *Share link*, copy the link and paste it on the phone page. Guests who scan the code join and can add songs. Spotify doesn't let other apps start a Jam
  or find its link, so each new Jam needs its own; the code goes away after a day. Hosting one needs Premium.
- **Photos:** see [Photos](#photos).

## Pub mode

Open *Pub* on the TV, scan the code and open *Bar menu* on the phone. Then either

- **write the menu,** one drink on each line. A price at the end lines up on the right. A long menu turns its pages by itself.

  ```
  # On tap
  Pale Ale - 4.7%, citrus 89
  Stout - 6.2% 95
  ```
  To change it later, scan again: the menu is there, ready to edit. It is kept on the TV, also when the power goes.
- **take a picture of it,** or
- **connect Untappd for Business,** which the bar itself must subscribe to. Use the *read only* key. The app then shows the
  published menus, and with *Last two check-ins* on, who just checked in which beer there. Only the first name and an initial are shown, and no comments. Untappd's
  ordinary accounts can't be used, since they give no menu.

## Connect YouTube (optional)

Needed only for your own playlists. Search works without it, by reading YouTube's ordinary results page. That may stop
working when YouTube changes the page; with a login, the app uses YouTube's official search instead.

1. In the [Google Cloud console](https://console.cloud.google.com/) create a project and enable **YouTube Data API v3**.
2. Set up the OAuth consent screen (*External*), then set its status to **In production**. While it says *Testing*,
   Google ends your login after 7 days.
3. Create an OAuth client of the type **TVs and Limited Input devices**.
4. Scan the QR code under *Your own video* in *Settings* on the TV, open *One-time setup*, enter the client ID and secret, and tap *Save and log in*. The next
   button copies the code and opens Google, where you paste it. Google warns that the app isn't verified; it is your own app, so continue.

Google allows 100 searches a day.

## Skip typing the IDs

If you build the app yourself, put your IDs in `local.properties` (ignored by git). Debug and `own` builds then have them filled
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
  in a store. [The Google Play edition](docs/google-play.md) leaves those parts out.
- **Lyrics** are off until you turn them on. They come from [LRCLIB](https://lrclib.net), a free database made by
  volunteers, so some songs have none. While lyrics are on, the title, artist, album and length of each song are sent
  there.
- While **music videos** are on, the title and artist of each song are searched for on YouTube. Spoken intros and
  breaks are skipped with data from [SponsorBlock](https://sponsor.ajay.app) (CC BY-NC-SA 4.0), which people fill in by hand. A video that nobody has marked, or that is cut
  differently from the song, may be out of step. When its length differs, the app assumes that the start and the end share the difference.
- Logins, photos and menus are kept in the app's private storage on the TV. The phone page is reachable only in your home network, only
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

`scripts/measure.sh "what is new"` measures start time, memory and CPU on that TV and adds them to [performance](performance/README.md).
`scripts/release.sh` builds the files of a release: the APK of both editions, an SBOM and checksums. See [SECURITY.md](SECURITY.md) for how the code is checked.

## License

[MIT](LICENSE), for the code. The videos and thumbnails, also in the screenshots, belong to their creators on YouTube. Not affiliated with YouTube, Google, Spotify or NVIDIA.
