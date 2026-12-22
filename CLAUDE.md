# CLAUDE.md: work on Tube Launcher Sidecar

An Android TV app in Kotlin that adds SmartTube videos to Android's Watch Next table. MyTVLauncher shows that table as
Continue watching. For the user's view, see `README.md`.
- `core` (pure Kotlin): the YouTube client, the readers of its replies, the backup and the card rules.
- `app` (Android): storage, Watch Next, the listener for SmartTube's player, the worker and the screens.

## Rules from the owner
- Write all text as the `plain-english` skill says (`.claude/skills/plain-english/SKILL.md`).
- Run `/simplify` and `/code-review` before each commit.
- The first version went straight to `main`. Each later change goes through a pull request.
- This is a sidecar. Do not fork SmartTube, and do not ask for a change in it.
- The app needs the YouTube sign-in. Without it, only the sign-in screen shows, and there are no cards.
- The progress comes from YouTube, when SmartTube's player closes. The app does not follow the player's position.
- A backup has the settings, the chosen channels and the account, as the owner asked.
- All cards, part-watched and new, come only from channels that the user chose. Never show every subscription.
- Release each new version after its merge, unless the owner says otherwise: merge the pull request when its CI passes,
  then start `release.yml`.
- SmartTube beta is the default version.
- Never slow the start of the TV or the launcher's home page (see below).
- The app is for personal use, in English only, and is not on Google Play.

## The launcher never waits
- The launcher reads only Android's Watch Next table. This app writes to it in the background.
- `SidecarApp.onCreate` does nothing. Android starts the process with the TV, for `PlaybackListener`.
- `RefreshWorker` waits until the TV has been on for the time in the settings (1 minute at first).
  WorkManager starts at its first use.
- `PlayActivity` and `ItemOptionsActivity` read the app's own file only. The exception is **Open channel** for a video
  with no known channel: it asks YouTube after the user selects it.

## MyTVLauncher's contract
- `internal_provider_id` is the video id. It is the card's key.
- The launcher opens a card only in the package that owns it. So a card opens `PlayActivity`, which opens SmartTube.
- `<applicationId>.action.ITEM_OPTIONS` with the string extra `key` opens a card's options.
- `<applicationId>.action.REFRESH_HOME_ROWS` asks for an update. The launcher sends it only to the packages in its
  `HomeRowsNudge.APPS`. For a launcher that does not send it, the app updates each hour.

## SmartTube
- Its packages are in `SmartTubeApp`, with the names from before 2026. `AndroidManifest.xml` lists them too.
- It takes `https://www.youtube.com/` links for a video or channel. It ignores `t=0`.
- The `account_name` extra selects its account with that name.
- It has no API for its history or positions. Its media session ends when its player closes: `PlaybackListener`.
- Its rows on the TV's home screen, and the YouTube app's cards, cannot replace the sign-in: see `docs/local-rows.md`.

## YouTube
- The sign-in and the `youtubei` calls are YouTube's private API for its TV app. They change without notice.
- The client id and secret come from YouTube's TV page at each sign-in. Never put them in this repository.
- The page has its script in one of two forms, which depends on the User-Agent (`scriptAddresses`).
- The history has an order and percentages, but no times. `Library.history` finds what changed since the last read.
- `UULF` plus a channel id without `UC` is the feed of its normal videos, with no Shorts.

## Files from MyTVLauncher
`ui/common`, `ui/theme`, `core/ui/AccentPalette.kt` and most of `testutil` are copies. Make a fix there first, then
copy it here.

## Release
1. Increase `versionCode` and `versionName` in `app/build.gradle.kts`.
2. Add a section to `CHANGELOG.md`: one short sentence for each change.
3. Merge to `main`, then start `release.yml` by hand. It runs the checks and makes the tag and the release.

`RELEASE_KEYSTORE_2_*` organisation secrets sign the APK. Without them, the public development key signs it. Android
does not install an APK over one with another key.
