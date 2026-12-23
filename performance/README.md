# Performance over time

Made by `scripts/measure.sh` from [history.csv](history.csv). Newest first; the percentages compare with the measurement before it on the same device.
Start is the median of five cold starts. Memory and CPU are the app and its video page, or the YouTube app, together. The video, its quality and the network play a part too, so small changes mean little.

| Date | Version | Device | APK, MB | Start, ms | Memory, MB | Free on device, MB | CPU, % of a core | Late frames, % | Note |
|---|---|---|---:|---:|---:|---:|---:|---:|---|
| 2026-12-23 | 1.1 (333e51e+) | SHIELD Android TV, Android 11 | 1.63 (+3%) | 650 (-25%) | 395 (-3%) | 423 (-43%) | 69 (-69%) | 12.50 | With the YouTube app as the player. Photos, guest codes, volume and help texts |
| 2026-12-23 | 1.1 (333e51e+) | SHIELD Android TV, Android 11 | 1.58 (-1%) | 862 (-57%) | 406 | 747 (+92%) | 222 (+242%) | 0.22 | Music videos, pub mode, security fixes |
| 2026-12-23 | 1.0 (333e51e+) | SHIELD Android TV, Android 11 | 1.6 (-87%) | 2000 (-35%) |  | 389 (+25%) | 65 (-16%) |  | Smaller and optimised build. By hand, one run |
| 2026-12-23 | 1.0 (333e51e+) | SHIELD Android TV, Android 11 | 12 | 3100 |  | 312 | 77 |  | Before the optimisation: a debug build. By hand, one run |
