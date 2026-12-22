# Tube Launcher Sidecar

This Android TV app adds SmartTube videos to the Continue watching row of
[MyTVLauncher](https://github.com/TheITGuyGlobal/MyTVLauncher). SmartTube itself does not change.

The row shows two types of video:
- **Part-watched videos**, with your place in each one.
- **New videos**, only from the channels that you choose from your YouTube subscriptions.

A card opens its video in SmartTube. Hold OK on a card for more options, such as **Open channel**.

This is a personal project. It has no connection with SmartTube, YouTube or Google.

## Set up

1. Install the APK from the [releases](https://github.com/TheITGuyGlobal/TubeLauncherSidecar/releases) page.
2. Open the app, and scan its QR code with your phone to sign in to YouTube. The app does nothing without the sign-in.
3. Select **Channels for new videos**, and turn on the channels that you want.
4. Turn on **Update when SmartTube closes**. Android then shows its notification access page.

SmartTube beta is the default. To use the other version, change **Open videos in**.

If your TV has no notification access page, run this command from a computer:

```
adb shell cmd notification allow_listener com.biskyt.tubelaunchersidecar/com.biskyt.tubelaunchersidecar.PlaybackListener
```

## Where the data comes from

| Data | Source | Sign-in |
| --- | --- | --- |
| Part-watched videos | YouTube's history page | Yes |
| Your subscriptions | YouTube's subscriptions page | Yes |
| New videos | YouTube's public channel feeds | No |

The app asks YouTube when SmartTube's player closes, when the launcher asks, and each hour. After the TV starts, it waits
for 1 minute. You can change this time in the settings. The app does not write to your YouTube account.

**Know this before you sign in:** the app signs in as YouTube's own TV app, as SmartTube does. Google does not offer
this access to other apps, so it can stop at any time, and it can be against YouTube's terms. Without it, the app does
not work.

## Backup

A backup has your settings, your account and your channels. The app makes one after a change:
- The latest one is in the app's private storage. Android copies it to your Google account, if the TV's backup is on.
- A copy for each day is in `Download/TubeLauncherSidecar`, and the newest 5 stay. On Android 9 and earlier, the copies
  are in the app's own folder.

**A backup file holds your YouTube sign-in.** Do not share it. Other apps on the TV with access to files can read the
copies. To make no copies, turn off **Automatic backup**.

To restore, select **Restore a backup** on the sign-in screen or in the settings.

## Limits

- SmartTube has a setting that turns off playback notifications. With it, the app does not know that the
  player closed.
- **Mark as watched** changes only the Continue watching row.
- YouTube's history gives a percentage, so your place on a card is approximate. SmartTube
  opens the video at its own place.
- New videos do not include Shorts.

## Build

You need JDK 17 or later, and the Android SDK with platform 36.

```
./gradlew ktlintCheck detekt lintDebug
./gradlew :core:test :app:testDebugUnitTest
./gradlew :app:assembleRelease
```

The licence is GPL-3.0: see `LICENSE`.
