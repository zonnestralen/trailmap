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

## Round 2 (test branch): settings, predownloads, ad skipping, update pop-up

- **Settings** (sliders icon on the home screen): automatic wifi downloads (latest two per podcast from the past week, on by default),
  two ad-skip methods (off by default), build number and Check for updates.
- **Update pop-up:** test builds (`-Pchannel=test`, from `claude/**`) publish a pre-release `podcast-test-N` and look for newer `podcast-test-` tags;
  main builds keep using `podcast-N`. Debug builds never check (the pop-up covered the emulator test).
- **Standard podcasts:** Pivot and Atlantic Audio Articles (`feeds.megaphone.fm/audioarticles`; Apple's search doesn't list it). Each is added once (`default:N` prefs).
- **Ad skipping** only uses times of the downloaded file (a stream can carry other ads). `PlayService` checks every 0.5 s and seeks past an ad;
  the phone shows "Skipped ad · Undo"; seeking into an ad by hand means "let me hear it".

### What the experiments on real Pivot episodes showed (`adlab/`, run on GitHub)

- Pivot is MP3, constant 160 kbps, so seeking to a time is exact. Megaphone serves the same bytes for the show itself; ads are stitched in.
- **Comparing downloads** (`AdDiff`): of about 8 ads per episode, only 1 or 2 differ between copies from one address; the rest are identical,
  as are host-read ads. Never cut real content in the tests. The app compares with two extra copies (other user agents).
- **Speech** (`Ads` + `AdWords`, Vosk small English model): transcribes an hour in about 4 minutes on a GitHub runner; slower on a phone, so
  it runs while charging on wifi, in steps of 8 minutes. Nearly every Pivot ad starts with "support for the show comes from" (often garbled)
  and ends with a web address ("dot com slash pivot"); ends were within 1 to 2 s. Ads after it with no sponsor phrase are joined when the next
  sponsor phrase comes within 90 s. Missed: stitched ads with no sponsor phrase at the end of a break.

## Refinement round, Dec 23 2026

- Playing: a lost connection is retried from the same place; a deleted download goes on as a stream; the Play queue follows changes while it plays;
  smart rewind only after a real pause (and when picking an episode up again), and never replays a skipped ad.
- Downloads: kept a month from the download, not from the episode's date; episodes gone from the server and wifi sign-in pages are handled.
- Speech check only for English podcasts (`language` in the feed). The Claude key is in its own preferences file `secret`, left out of the backup.
- Search matches whole words and also finds episode titles.

## Left for later

OPML import, playback speed, sleep timer.
