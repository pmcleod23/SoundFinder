# SoundFinder

Find your phone by whistling or clapping. SoundFinder listens in the background for a whistle (or three claps) and, when it hears one, sounds an alarm — even if the phone is on silent — so you can follow the sound to it.

Built for the Samsung Galaxy S26; runs on any Android 14+ phone.

**Current version:** 1.7 — download the APK from [Releases](https://github.com/pmcleod23/SoundFinder/releases).

---

## Features

- **Whistle detection** — listens for a sustained, steady whistle (~½ second) and ignores speech, music and most household noise.
- **Clap detection** — or choose three even claps within about 2 seconds. Knocks, thuds, speech and running water are ignored.
- **My Recording (beta)** — or record your own trigger: say a word (or whistle a tune) 3 times in Settings, and SoundFinder listens for that sound. Only a numeric fingerprint is kept, never the audio. The main screen lists the last 8 match scores to help tune it. **Beta:** matching is still being tuned — it can miss your sound or go off for other sounds, so Whistle and 3 claps remain the dependable choices for now.
- **Loud alarm** — plays on the alarm channel at full volume, so it sounds through silent mode and Do Not Disturb. Your original alarm volume is restored afterwards.
- **Built-in voice alert** — "I'm over here" by default, or pick any phone sound or audio file.
- **Stops when picked up** — the alarm ends as soon as you lift the phone (can be turned off).
- **Pauses while you use the phone** — while the screen is on and unlocked, detection pauses so videos and music played on the phone don't set it off. Listening resumes when the screen locks (can be turned off).
- **Flashlight blink** — the rear flashlight blinks during the alarm.
- **Full-screen flash** — the screen flashes white at full brightness, even over the lock screen, with a big "I found it" button.
- **Choose your alerts** — sound, vibration, flashlight and screen flash each have their own switch (e.g. lights only, no sound). At least one always stays on.
- **"I found it" button** — in the app and on the notification; the alarm also stops on its own after 30 seconds.
- **Setup checklist** — the app shows which permissions and battery settings still need attention.
- **Simple main screen** — one big 3D ON/OFF button (green = on, red = off) that sends out water-like ripples when tapped; everything else is under the ☰ menu.
- **Mic sensitivity slider** — one slider on the main screen tunes both whistle and clap detection, from "fewer false alarms" to "hears quieter sounds". A line on the mic-level bar shows how loud a sound must be.
- **3D look throughout** — raised cards, 3D toggle switches, radio buttons, push buttons and knobs on the main and Settings screens, and a big 3D red "I found it" button during the alarm.
- **Follows your phone's theme** — light or dark, with your wallpaper colours.
- **App icon** — white phone with sound waves on orange; supports One UI / Android themed icons.
- **Title** — "Finder" in SoundFinder is the same orange as the app icon.
- **Version shown on screen** — next to the title, so you can tell at a glance which build is installed.
- **In-app updates** — Settings → About → **Check for updates** asks GitHub for the newest release and, if there is one, downloads, verifies and installs it (Android asks you to confirm).
- **Private by design** — the only network connection is to GitHub, and only when you tap Check for updates or Download and install. Audio is analysed on the phone in real time and never recorded, stored or sent anywhere.

---

## How it works

| Part | What it does |
|---|---|
| **Listener** | A foreground service reads the microphone at 16 kHz and runs each ~64 ms frame through an FFT. |
| **Whistle detector** | A frame counts as "whistle" when one pitch in the 800–4000 Hz range dominates (tonality ≥ 0.45) and is loud enough (≥ −50 dBFS). Whistle frames must continue for 500 ms with a steady pitch before the alarm fires; a 3 s cooldown prevents repeats. |
| **Alarm** | Plays the chosen sound with vibration and a high-priority notification. Short clips repeat with a short pause. |
| **Clap detector** | Works in 8 ms slices. A clap must rise sharply above the background noise, die away within 150 ms, and be bright (high-frequency, unlike a knock or door thud). Three claps with gaps of 0.15–0.8 s, within 2× of each other, start the alarm; 3 s cooldown. |
| **My Recording (beta)** | Every 16 ms the audio is reduced to 12 MFCCs (the shape of the spectrum on the hearing-based mel scale, loudness removed). A noise-tracking level gate cuts out each separate sound (0.2–3 s). Each sound is lined up against the 3 recorded takes with dynamic time warping, so saying it faster or slower still matches. A sound must last 0.6–1.6× as long as the recording, and counts when the average distance to the two closest takes is within 1.0–1.8× (by sensitivity) of how much the takes differed from each other. Setup records 3-second takes, analyses each whole take, and asks you to redo one that doesn't match the other two. |
| **In-use pause** | About twice a second the listener checks whether the screen is on and unlocked; if so it skips analysis and resets both detectors. SoundFinder's own screen is exempt so it can be tested. |
| **Sensitivity** | One value from 0 to 100% sets each detector's thresholds. 50% is the original tuning. Whistle: loudness −40 → −60 dBFS and tone purity 0.55 → 0.35. Clap: loudness −25 → −45 dBFS and rise above room noise 20 → 10 dB. |
| **Pickup detector** | Watches the accelerometer while the alarm sounds; a tilt of 25° or more, or a sharp movement, stops the alarm. |
| **Flashlight** | Blinks at 1.25 Hz — below the 3 Hz photosensitivity threshold. |
| **Alarm screen** | Opened by the notification's full-screen intent, so it appears over the lock screen without unlocking. Alternates white/black at 1.25 Hz at full brightness (that window only), and closes when the alarm stops. |
| **Updater** | The app's only network code (`Updater.kt`), run only when you tap a button. It reads `api.github.com/repos/pmcleod23/SoundFinder/releases/latest`, compares the tag with the installed version, downloads the release's APK into the app's private cache, and checks its SHA-256 against the digest GitHub publishes for that file (a mismatch is deleted). Android's installer then asks you to confirm, and only accepts an APK signed with the same key as the installed app. |

The detectors are plain Kotlin with unit tests (`WhistleDetectorTest`, `PickupDetectorTest`).

---

## Installing

SoundFinder isn't on the Play Store; it's installed from an APK file.

1. **Samsung phones:** turn off **Settings → Security and privacy → Auto Blocker** (it blocks installs from outside the Galaxy Store). You can turn it back on after installing.
2. Copy the APK to the phone and open it.
3. Allow **Install unknown apps** for the app you opened it with (Files, Chrome, etc.).
4. If Play Protect warns about an unknown developer, choose **More details → Install anyway**.

Updates install over the top of the existing app, keeping your settings.

## Updates

From version 1.6.8, open **☰ → About → Check for updates**. If a newer release is on [GitHub](https://github.com/pmcleod23/SoundFinder/releases), tap **Download and install**. The first time, Android asks you to allow SoundFinder to **install unknown apps**; turn it on, go back and tap Download and install again. Updating closes the app, so open it and turn listening back **ON** afterwards.

Source code and every release: **https://github.com/pmcleod23/SoundFinder**

---

## First-time setup

Open the app and follow the **Setup** checklist:

1. **Microphone** — required for listening.
2. **Notifications** — shows the alarm and the "I found it" button.
3. **Battery: Unrestricted** — stops Android from shutting the listener down.
4. **Full-screen alerts** — lets the flashing screen appear over the lock screen (only shown if Flash screen is on).
5. **Samsung only:** Settings → Battery → Background usage limits → **Never sleeping apps** → add SoundFinder.

Then tap the big **OFF** button so it reads **ON**. A "SoundFinder is listening" notification stays visible while it's active — Android requires this for any app using the microphone in the background.

**Tip:** listening must be started from inside the app. After the phone restarts, open SoundFinder and turn it back ON.

---

## Permissions

| Permission | Why |
|---|---|
| Microphone | Hear the whistle or claps |
| Foreground service (microphone) | Keep listening while the app is closed |
| Notifications | Alarm notification and "I found it" button |
| Vibrate | Vibrate with the alarm |
| Ignore battery optimisations | Keep the listener running |
| Full-screen intent | Show the flashing alarm screen over the lock screen |
| Internet | Update checks and downloads — GitHub only, only when you tap the button |
| Install packages | Install an update you've downloaded and confirmed |

No location, contacts, storage or camera access. No analytics, ads or tracking.

---

## Building from source

**Requirements:** Android Studio (2026.2 or newer), Android SDK 37, JDK from Android Studio.

```
git clone https://github.com/pmcleod23/SoundFinder.git
```

Open the folder in Android Studio, let Gradle sync, then **Run ▶** for a debug build.

Run the unit tests:

```
./gradlew :app:testDebugUnitTest
```

Release builds are signed with **Build → Generate Signed App Bundle / APK**. The signing keystore and its password are **not** in this repository and must never be committed (`*.jks`, `*.keystore` and `/app/release/` are git-ignored).

---

## Roadmap

| Version | Planned |
|---|---|
| Beta follow-up | My Recording: make live listening cut sounds out the same way setup does (fewer "wrong length" skips), then tune the match limit from real scores |
| Next (waiting on sound clips) | More built-in alert sounds · a one-time "found it" sound on pickup |
| 1.8 | Optional photo clue: front + rear photo sent by text to a chosen number (off by default) |

---

## Author

DeadCritter
