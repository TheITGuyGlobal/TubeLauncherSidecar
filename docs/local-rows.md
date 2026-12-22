# Can the TV's own rows take the place of the YouTube sign-in?

**No.** The owner did the test on their TV on 2026-12-22, with version 0.2.x. Nothing on the TV gives the place in a video
that plays in SmartTube.

The YouTube app and SmartTube give rows to the TV's home screen. An app with the TV listings permission
(`READ_TV_LISTINGS`) can read them. With enough data in them, this app would need no sign-in.

## What the TV showed

| Source | Result |
| --- | --- |
| The YouTube app's Continue watching cards | They did not update after a video in SmartTube. |
| SmartTube's rows | No row had the place in a video. |
| SmartTube's Subscriptions row | It was readable, and had the correct videos. |

So the progress comes from YouTube, with the sign-in.

The Subscriptions row could give the new videos, but the app does not use it. YouTube's public feeds give them already,
with the channel's id. The row gives the channel only as text, and it is only as new as SmartTube's last update of it.

Version 0.2.0 had a screen for this test, **Check the TV's rows**. Version 0.2.2 removed it, with its permission. Its code
is `TvRows.kt` in the tag `v0.2.1`.

## What SmartTube's source shows

SmartTube writes three channel rows: Subscriptions, History and Recommended.

| Question | Answer |
| --- | --- |
| Do the rows have the title, picture, length and video link? | Yes |
| Does the History row have the progress? | **No.** SmartTube knows the percentage, but does not write it. |
| Do the rows have the channel? | Only as text in the description, with the views and the date. |
| How often do they change? | Each 15 minutes, but not while SmartTube is open. |
| Can another app ask for an update? | Probably: its receiver is open to other apps. |
