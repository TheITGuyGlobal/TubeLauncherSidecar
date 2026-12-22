# Can the TV's own rows take the place of the YouTube sign-in?

The YouTube app and SmartTube already give rows to the TV's home screen. An app with the TV listings permission can read
them. If they hold enough, this app needs no sign-in, and all of its data comes from the TV.

## What SmartTube's source shows

SmartTube writes three channel rows: Subscriptions, History and Recommended.

| Question | Answer |
| --- | --- |
| Do the rows have the title, picture, length and video link? | Yes |
| Does the History row have the progress? | **No.** SmartTube knows the percentage, but does not write it. |
| Do the rows have the channel? | Only as text in the description, with the views and the date. |
| How often do they change? | Each 15 minutes, but not while SmartTube is open. |
| Can another app ask for an update? | Probably: its receiver is open to other apps. |

So the Subscriptions row can probably give the new videos, with a filter on the channel's name. The History row cannot
give the progress.

## What only the TV can show

1. Does the YouTube app write Continue watching cards on this TV?
2. Do they have the place and the length?
3. Does a video that you watch in SmartTube get a card there, with the YouTube app closed?
4. Does the card's link hold the video id? Without it, SmartTube cannot open the video.

Questions 3 and 4 decide it. If one answer is no, the progress must come from YouTube with the sign-in.

## How to find out

1. In the app, select **Check the TV's rows** (also on the sign-in screen), and allow the permission.
2. Note the cards of YouTube.
3. Play a part of another video in SmartTube, and close SmartTube. Do not open the YouTube app.
4. Wait some minutes, and select **Read again**. Then do the same the next day.

If Android does not ask for the permission, use this command from a computer:

```
adb shell pm grant com.biskyt.tubelaunchersidecar android.permission.READ_TV_LISTINGS
```

## If it works

- This app reads both rows, applies the filter, and writes its own cards. They open SmartTube.
- MyTVLauncher needs no change. It has a switch for each app's Continue watching cards: turn off YouTube's.
