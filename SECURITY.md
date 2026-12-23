# Security

Found a hole? Please tell it privately under [Security > Report a vulnerability](../../security/advisories/new), not in an issue.
Only the latest release gets fixes.

**What the app protects:** your Spotify and Google logins, the Wi-Fi password if you make a code for guests, and the photos you send it. They stay in the app's private storage, are left out of backups and of
transfers to a new device, and the logins are only sent to Spotify and Google, over https.

**What it opens:** a small web page on port 8765, only in the home network and only while the app is on screen. It answers
no one without the random key in the QR code, which is new each time. The code for guests has a key of its own that only takes photos. The page uses plain http, so someone who can listen in on your network could
read what you send it. Use a network you trust.

**What it reads from others:** speakers in the home network and YouTube's web pages. Both are treated as untrusted.

**How it is checked:** CodeQL, tests and Android lint run on GitHub at each push and every week, Dependabot watches the
libraries, and secret scanning stops keys from being pushed. Each release comes with a list of all its parts (SBOM, CycloneDX) and checksums.
