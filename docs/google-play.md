# The Google Play edition

*Ambience TV* is a second edition of the same code, made to fit the rules of Google Play and of the services the full app uses.
The full one, *Ambience for Spotify*, stays on GitHub. This is a reading of the terms in December 2026, not legal advice, and Google decides.

## What is switched off, and why

Google Play removes apps that use another service against its terms
([policy](https://support.google.com/googleplay/android-developer/answer/16559646)).

| Off in Ambience TV | Because |
|---|---|
| YouTube: background videos, music videos, search and sharing. SponsorBlock with it | Nothing may lie on top of YouTube's player ([rule](https://developers.google.com/youtube/terms/required-minimum-functionality)), and its pages may not be scraped ([rule](https://developers.google.com/youtube/terms/developer-policies)) |
| The Spotify login, and with it the next songs and the playlist's name | Spotify only lets a few approved accounts use an app until it has granted more, and it is for personal use, not for bars ([policy](https://developer.spotify.com/policy)) |
| Lyrics | They are written by volunteers, and nobody has cleared the rights to them |
| Google Photos albums | Google must first review the app |
| "Spotify" in the name | It avoids any doubt about who made the app |

Instead of videos, the app draws a fireplace, a snowy night, northern lights and space by itself. What is left: the song card, from stereos in the
network and from other apps on the TV, volume and next song, the countdown, photos from phones, guest codes, the bar menu, the clock and night mode.

The switch is `BuildConfig.STORE`, set by the build type `play` in [app/build.gradle.kts](../app/build.gradle.kts). The manifest entries for YouTube are in
`app/src/full` and are not part of this edition. To try it with a made-up song: `./gradlew -Pstore assembleDebug`.

## Build it

`scripts/release.sh` makes the APK of both editions, and the bundle that Google Play wants in `app/build/outputs/bundle/play/app-play.aab`.
Google Play only takes the bundle when it is signed with a key of your own:

```sh
keytool -genkeypair -keystore ~/ambience-upload.jks -alias upload -keyalg RSA -keysize 4096 -validity 10000
```

Keep the file and its password outside git, with a copy somewhere safe, and add to `local.properties`:

```properties
signing.file=/home/you/ambience-upload.jks
signing.alias=upload
signing.password=...
```

The application ID is `io.github.huleboer.ambience`. **It can never change once the app is published.** Raise `versionCode` for each upload.

## Left to do, by the owner

1. A [developer account](https://play.google.com/console). New personal accounts must first run a closed test; the console tells with how many people and for how long.
2. The key above, then upload the bundle. Under *Advanced settings > Form factors*, add Android TV, which has a review of its own.
3. *Data safety* and the privacy policy: [privacy.md](privacy.md) has the answers.
4. *Content rating*: the bar menu can show alcohol, which the user writes. Say so.
5. *App access*: no login is needed. Tell the reviewers that the song card needs music on a stereo in the network, or notification access and a music app.
6. The text and pictures below.

## For the store page

Pictures are in [store](store): the icon, the feature graphic, the TV banner and screenshots, with a made-up song.

**Short description:** A fireplace, snow or northern lights on your TV, with the song that's playing.

**Full description:**

> Turn the TV into a fireplace, a snowy night, northern lights or a journey through space, or show your own photos. A small card tells which song is playing.
>
> - Finds stereos in your home network that share what they play, such as WiiM. Nothing to set up.
> - Change the volume and the song, or stop the music after 30 minutes or at ten o'clock.
> - Guests can scan a code to join your Wi-Fi or send photos to the TV.
> - Show a bar menu beside the picture.
> - Night mode with dim, warm light.
> - No account, no ads, no tracking.
>
> To show music from an app on the TV itself, the app asks for notification access. Android requires that to see which song another app is playing. No notifications are read, and it is optional.
