# DriveDeck

A minimal, iPhone-style home screen (launcher) for the Carlinkit TBox Plus and other Android car boxes: pinned and recent apps on the left, a heading-up map that shows Google Maps' next turn, a now-playing card with album art, and a wide Flitsmeister alerts tile. Light by day, dark after sunset.

## Install on the TBox

1. On the TBox, open the browser and go to `https://github.com/justvi1982/drivedeck/releases/download/latest/DriveDeck.apk`
2. Open the downloaded file and allow installing from the browser if asked.
3. Press Home and choose **DriveDeck**, then **Always**.
4. Allow location when asked (for the map, and to work out sunrise and sunset).
5. Tap the now-playing card once and switch on **DriveDeck now playing** so it can show songs, album art and Flitsmeister alerts.
6. For the home button and swipe up: long-press the clock → **Home button and swipe up** → switch on **DriveDeck home button and swipe**.
7. For recent apps on the left: tap the clock icon on the left rail → switch on DriveDeck under **Usage access**.

If Android blocks step 5, 6 or 7 as a "restricted setting" (normal for apps installed from the browser on Android 13): Settings → Apps → DriveDeck → ⋮ menu → **Allow restricted settings**, then try again.

New builds publish to the same link and install as updates.

## Using it

- Tap the map to open navigation. Long-press it to pick a different navigation app.
- The left rail shows up to 2 pinned apps (Phone by default), then your most recent apps. Long-press an app (in the rail or in all apps) to pin or unpin it.
- Long-press the clock or the grid button for settings, including switching back to the original Carlinkit home screen.
- **App pages (CarPlay style):** swipe left on the home screen (not on the map) for pages with all your apps, 2 rows of 5. Swipe right, press Home or tap the grid button at the bottom left to go back. Dots at the bottom show the page. **Rearrange:** hold an app until everything wiggles, then drag it to another spot; hold it against the left or right edge to move it to another page. The round badge on each app pins it to the rail (✓) or unpins it (+). Tap **Done** (or press Home) when finished; the order is kept.
- **Dock over apps (CarPlay style, a floating dark glass pill):** over every app the dock stays out of sight, so YouTube can play full screen. Swipe in from the left edge and it slides in; a tap on the app or a few seconds without touching it slides it away again. Ordinary taps always go to the app. It has the time and date, your pinned and recent apps (the app in front is lit), the **play in the back** button, a **split screen** button and a home button. Switch it off under long-press the clock → Home button and swipe up.
- **Mini player** (off by default; switch on under Home button and swipe up): YouTube (without Premium) pauses when you leave it. Come home right after, and DriveDeck looks up the same video and plays it on from the same spot in a small window at the bottom right, with the picture in step with the car's sound. Tap it for close, play/pause and bigger (full screen). Closing it or opening another app stops it.
- **Call indicator (CarPlay style):** during a phone call the time turns into an orange pill, on the home screen and in the dock, and a small orange phone button floats at the left over other apps. Tap either to get back to the call screen. So you can leave the call screen and use other apps while you talk.
- **Audi-style background:** the dashboard and the app pages sit on dark graphite with soft light lines and a faint red accent (light grey in day mode).
- **Home, Work, Office:** three see-through glass buttons in a row, centred at the top of the map tile (they move down a bit when the directions card would cover them). Tap one and Maps (or Waze) starts the route right away. The first tap asks for the address; long-press to change it.
- **Arrow card:** while Google Maps is navigating and Maps is hidden or only a narrow split-screen window, a small card pops up with the next turn: arrow, distance, street and arrival. Like a CarPlay alert it only shows when there's something to do: for 7 seconds when a new instruction comes, and from 400 m before a turn until you've taken it (a setting makes it always visible). Drag it anywhere, flick it sideways to hide it until the next instruction, tap it to open Maps. On the home screen the map tile shows the same guidance. It reads Maps' navigation notification, so Maps needs notifications on and DriveDeck needs its "now playing" access.
- **Play in the back** (blue screen button, in the dock and in the rail on the home screen): tap sends what YouTube is playing at the front (or a link copied just now) to the back screen; hold opens the back-screen panel right over the app you're in.
- In any app, tap the floating home button or swipe up from the middle of the bottom edge to go home. **Swipe up and hold** (or swipe up far) to see all open apps and switch between them; long-pressing the floating button does the same. If that shows nothing on your box: long-press the clock → Home button and swipe up → switch on **Use DriveDeck's app switcher**.
- **Swipe sideways** along the bottom bar to jump to the previous app (right) and back again (left).
- **Double-tap** the bottom bar (or the floating button) for **split screen**: the app in front moves to one half and you pick the second app. If nothing happens on your box, switch on **Use DriveDeck's split-screen picker** in the same menu. Drag the button to either side; it fades when you're not using it.
- Under **Home button and swipe up → Hide in apps…**, pick apps (like a video player) where neither should appear.
- The wide tile shows the latest Flitsmeister alert; tap it to open Flitsmeister. Long-press it to use a different app. DriveDeck opens Flitsmeister once when the box starts and comes straight back, so alerts arrive in the background.
- While Google Maps is navigating, the map shows the next turn, distance and arrival time. The map turns with the car.
- If the home button or swipe doesn't appear: long-press the clock → **Home button and swipe up** → **Status**, and take a photo.
- **Phone:** the Bluetooth phone app gets the green phone icon and is pinned by default. To pick another: long-press the clock → **Choose phone app**.
- **Wi-Fi hotspot** (for the back screens): The round hotspot button above the grid button on the left switches it on or off (red = on). Long-press it for options, including switching it on automatically when the box starts (off by default). DriveDeck does this by opening the hotspot page in Settings and tapping the switch, so the home button service must be on. Tip: in the hotspot settings, switch off "Turn off hotspot automatically".
- **Light and dark mode** in settings: automatic (by sunrise and sunset), always light, or always dark.

## KidsDeck (back screens)

KidsDeck is a calm, always-dark home screen with a factory-style dark grille background for the kids' screens in the back (Android 9 and up): a big clock, large tiles for YouTube, Netflix and Prime Video, and nothing to get lost in. It also plays along with DriveDeck at the front.

**Install on a back screen**

1. Connect the screen to Wi-Fi (the TBox hotspot works) and open `https://github.com/justvi1982/drivedeck/releases/download/latest/KidsDeck.apk` in its browser.
2. Open the file and allow installing if asked.
3. Press Home and choose **KidsDeck**, then **Always**.
4. The grid button at the top opens **all apps** (scroll through them like on the TBox). Long-press an app there to put it on the home screen or take it off.
5. Parents: hold the clock for 3 seconds for settings: apps on the home screen, this screen's name (back right / back left), playing along on or off, and **media control**. Switch on **KidsDeck mediabediening** there so the front can pause and play Netflix and Prime in the back.

**Controlling the back from the front (only while parked, for example when charging)**

The TBox and the back screens must be on the same network: the back screens join the TBox hotspot. Give each back screen its own name in its parent settings (back right / back left).

On DriveDeck, tap the small screen button on the now-playing card. One panel has everything:

- **Screen:** right, left or both.
- **Mode:**
  - **Together:** the back plays the same YouTube video as the YouTube app at the front and follows play, pause and skipping. **Sound delay** makes up for the car playing the sound late (press + if the picture is ahead of the sound; steps of 0.01 s, hold for 0.1 s). Netflix and Prime in the back follow the front's play and pause.
  - **Back only:** the back plays on its own, so the front is free for Spotify and the like. Tap it while the back is playing along and the back lets go of the front and carries on by itself, from where it is; you can then close YouTube at the front or play something else.
- **Play, pause, stop, volume and mute** for the chosen screen(s).
- **What YouTube plays at the front:** sends the video the YouTube app at the front is playing, from the same spot, without copying anything (DriveDeck looks it up by its title, channel and length). Together: the back plays along, and when YouTube moves on to the next video the back follows by itself. Back only: the back takes over and the front pauses. **Long-pressing the screen button** does the same (or sends a link you copied in the last two minutes).
- **Mirror the front screen:** the back shows exactly what's on the TBox screen, without sound (the car plays it). Android asks each time: tap **Start now**. Tap **Stop mirroring** (or Stop in the notification) to end it. Netflix and Prime block screen recording and show black in the back: use Open / Play copied link for those. The kids can close it with ✕.
- **Play copied link:** in YouTube, Netflix or Prime, tap Share → Copy link, then this. YouTube videos play right away; Netflix and Prime open the title (and DriveDeck presses play a few seconds later). Long-pressing the screen button does the same without opening the panel. Share → More → **Play in the back** works too.
- **Open Netflix / Prime Video / YouTube** in the back.
- **Front player (experimental):** the car plays the TBox's sound a little late, so in the YouTube app the picture runs ahead. **Copied YouTube link in the front player** plays the video in DriveDeck's own player, with the picture held back by the **sound delay** so it lines up with the car's sound. In Together mode the back screens follow it too (picture in step with the car's sound, so the back can stay muted). Tap the video for controls: close, −10 s, play/pause, +10 s and the sound delay (steps of 0.01 s, hold for 0.1 s). It uses two video streams at once, so it uses more mobile data.

If a YouTube video can't play outside YouTube, the back opens it in its YouTube app instead. The kids can close a video with ✕. Switch control from the front off on a screen in its parent settings.

## Builds

Every push to `main` builds both APKs (DriveDeck and KidsDeck) and publishes them at the links above. With the `KEYSTORE_PASSWORD` secret set, builds are signed with the key in `signing/` and install as updates over each other.

Map data © OpenStreetMap contributors.
