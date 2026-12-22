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
2. Open the app, and turn on **Follow SmartTube's player**. Android then shows its notification access page.
3. Select **Account**, and type the code on a phone or computer.
4. Select **Channels for new videos**, and turn on the channels that you want.

SmartTube beta is the default. To use the other version, change **Open videos in**.

If your TV has no notification access page, run this command from a computer:

```
adb shell cmd notification allow_listener com.biskyt.tubelaunchersidecar/com.biskyt.tubelaunchersidecar.PlaybackListener
```

## Where the data comes from

| Data | Source | Sign-in |
| --- | --- | --- |
| Your place in videos on this TV | SmartTube's media session, on the TV | No |
| Videos that you watched on other devices | YouTube's history page | Yes |
| Your subscriptions | YouTube's subscriptions page | Yes |
| New videos | YouTube's public channel feeds | No |

The sign-in stays in the app's private storage on the TV. The app does not write to your YouTube account.

**Know this before you sign in:** the app signs in as YouTube's own TV app, as SmartTube does. Google does not offer
this access to other apps, so it can stop at any time, and it can be against YouTube's terms. Without it, part-watched
videos from this TV still work.

## Limits

- SmartTube has a setting that turns off playback notifications. With it, the app cannot see your place in videos.
- **Mark as watched** changes only the Continue watching row.
- YouTube's history gives a percentage, so your place from another device is approximate.
- New videos do not include Shorts.

## Build

You need JDK 17 or later, and the Android SDK with platform 36.

```
./gradlew ktlintCheck detekt lintDebug
./gradlew :core:test :app:testDebugUnitTest
./gradlew :app:assembleRelease
```

The licence is GPL-3.0: see `LICENSE`.
