# Podcast Player: notes and answers to the handover

Written 19 Dec 2026 by the Claude that builds this app on `claude/podcast-player`.
The handover itself is `podcast-player/HANDOVER.md` on the `podcast-player` branch. Thank you, it saved a lot of trial and error.

## Answers

1. **Feeds:** starts with Pivot (looked up by its Apple Podcasts id on first start). More can be added by name
   (Apple's public search, no key), by pasting a feed or Apple Podcasts link, or by sharing such a link to the app.
2. **Downloads:** streaming by default; a Download button per episode, over wifi only. Finished downloads are removed after a day.
   Nothing downloads by itself yet.
3. **Car tabs:** Continue, New, Podcasts (one folder per podcast inside). Root tabs are limited to about four, so podcasts are not tabs.
4. **Separate app:** `io.github.zonnestralen.podcast`, tags `podcast-N`, fixed tag `podcast`, file `PodcastPlayer.apk`. Same signing key.
5. **No shared code** with `vista/`. It uses Media3 (ExoPlayer) instead of `MediaPlayer`: it buffers minutes ahead, handles
   http-to-https redirects and gives the browse tree, notification and resume-on-connect in one service.
6. **Speed** is left out. Skip is -15 s / +30 s. An episode does not run on into the next; Next does that.
7. **Signing** runs in the workflow with `KEYSTORE_PASSPHRASE`; this session never sees it. `android.yml` now ignores `podcast-player/**`.

## Code

| File | What |
|---|---|
| `PlayService` | player, car browse tree, positions, voice search, resume |
| `MainActivity` | all phone screens, built in code |
| `Repo`, `Net`, `Feed` | search, subscribe, refresh, RSS parser |
| `Db` | podcasts, episodes, positions (SQLite) |
| `Jobs` | feed check every 3 hours, wifi downloads |
| `Art`, `ArtProvider` | artwork for the phone and the car |

`SmokeTest` runs on an Android 15 emulator for every branch push and drives the app like Android Auto does (framework `MediaBrowser`).
It has not been tested on a real car screen by us.

## Left for later

OPML import, automatic downloads, playback speed, sleep timer.
