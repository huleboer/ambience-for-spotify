# Towards Google Play

What Google Play and the services ask for, checked in December 2026. This is a reading of their terms, not legal advice.

## In the way

Google Play removes apps that use another service against its terms
([policy](https://support.google.com/googleplay/android-developer/answer/16559646)). The app as it is does so in these places:

| What | Rule | A way out |
|---|---|---|
| The song card, lyrics and menus lie on top of YouTube's player, and its links to other videos are hidden or covered | No overlays in front of any part of the player ([YouTube](https://developers.google.com/youtube/terms/required-minimum-functionality)) | Put them beside a smaller player, or use backgrounds of your own instead of YouTube |
| Search without a login, and finding music videos, read YouTube's results page | No scraping ([YouTube](https://developers.google.com/youtube/terms/developer-policies)) | YouTube's official search, which has a small daily quota |
| Music videos and photos that follow the song | Don't synchronise recordings with visual media ([Spotify](https://developer.spotify.com/policy)) | Leave it out when the song comes from Spotify, or ask Spotify |
| Pub mode with Spotify | Spotify is for personal use, not for playing in bars | A music service that is licensed for businesses |
| The name | Spotify has rules for the use of its name in app names | Check the rules, or pick a name without it |

The likely way is an edition for the store without these parts, next to the full one on GitHub. Its background could be photos, which the
app already has, and videos you may distribute.

## Ready

- Target API level 36, and no native code that only fits some devices.
- Works with a remote only, has a TV banner, and doesn't need a touch screen.
- No ads, tracking or accounts. [Privacy policy](privacy.md).
- Logins are left out of backups. Only the permissions for internet and network state.
- `./gradlew bundlePlay` makes the bundle that Google Play wants, once there is a key.

## Left to do, by the owner

1. A developer account, and for new personal accounts a closed test first.
2. A signing key. Keep it, and a copy, outside git, and add to `local.properties`: `signing.file`, `signing.alias` and `signing.password`.
3. The *Data safety* form. [privacy.md](privacy.md) has the answers.
4. Explain in the store why the app asks for notification access.
5. If the login to Google Photos or YouTube is to work for everyone: Google's review of the app. For Spotify: its extended quota.
