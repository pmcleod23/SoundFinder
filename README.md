# SoundFinder

Find your phone by whistling. SoundFinder listens in the background for a whistle and, when it hears one, sounds an alarm — even if the phone is on silent — so you can follow the sound to it.

Built for the Samsung Galaxy S26; runs on any Android 14+ phone.

**Current version:** 1.4 — download the APK from [Releases](https://github.com/pmcleod23/SoundFinder/releases).

---

## Features

- **Whistle detection** — listens for a sustained, steady whistle (~½ second) and ignores speech, music and most household noise.
- **Loud alarm** — plays on the alarm channel at full volume, so it sounds through silent mode and Do Not Disturb. Your original alarm volume is restored afterwards.
- **Built-in voice alert** — "I'm over here" by default, or pick any phone sound or audio file.
- **Stops when picked up** — the alarm ends as soon as you lift the phone (can be turned off).
- **Flashlight blink** — the rear flashlight blinks during the alarm (can be turned off).
- **"I found it" button** — in the app and on the notification; the alarm also stops on its own after 30 seconds.
- **Setup checklist** — the app shows which permissions and battery settings still need attention.
- **Version shown on screen** — next to the title, so you can tell at a glance which build is installed.
- **Private by design** — no internet permission. Audio is analysed on the phone in real time and never recorded, stored or sent anywhere.

---

## How it works

| Part | What it does |
|---|---|
| **Listener** | A foreground service reads the microphone at 16 kHz and runs each ~64 ms frame through an FFT. |
| **Whistle detector** | A frame counts as "whistle" when one pitch in the 800–4000 Hz range dominates (tonality ≥ 0.45) and is loud enough (≥ −50 dBFS). Whistle frames must continue for 500 ms with a steady pitch before the alarm fires; a 3 s cooldown prevents repeats. |
| **Alarm** | Plays the chosen sound with vibration and a high-priority notification. Short clips repeat with a short pause. |
| **Pickup detector** | Watches the accelerometer while the alarm sounds; a tilt of 25° or more, or a sharp movement, stops the alarm. |
| **Flashlight** | Blinks at 1.25 Hz — below the 3 Hz photosensitivity threshold. |

The detectors are plain Kotlin with unit tests (`WhistleDetectorTest`, `PickupDetectorTest`).

---

## Installing

SoundFinder isn't on the Play Store; it's installed from an APK file.

1. **Samsung phones:** turn off **Settings → Security and privacy → Auto Blocker** (it blocks installs from outside the Galaxy Store). You can turn it back on after installing.
2. Copy the APK to the phone and open it.
3. Allow **Install unknown apps** for the app you opened it with (Files, Chrome, etc.).
4. If Play Protect warns about an unknown developer, choose **More details → Install anyway**.

Updates install over the top of the existing app, keeping your settings.

---

## First-time setup

Open the app and follow the **Setup** checklist:

1. **Microphone** — required for listening.
2. **Notifications** — shows the alarm and the "I found it" button.
3. **Battery: Unrestricted** — stops Android from shutting the listener down.
4. **Samsung only:** Settings → Battery → Background usage limits → **Never sleeping apps** → add SoundFinder.

Then tap **Start listening**. A "SoundFinder is listening" notification stays visible while it's active — Android requires this for any app using the microphone in the background.

**Tip:** listening must be started from inside the app. After the phone restarts, open SoundFinder and tap Start listening again.

---

## Permissions

| Permission | Why |
|---|---|
| Microphone | Hear the whistle |
| Foreground service (microphone) | Keep listening while the app is closed |
| Notifications | Alarm notification and "I found it" button |
| Vibrate | Vibrate with the alarm |
| Ignore battery optimisations | Keep the listener running |

No internet, location, contacts, storage or camera access.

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
| Next (waiting on sound clips) | More built-in alert sounds · a one-time "found it" sound on pickup |
| 1.5 | Lights-only mode · full-screen white flash during the alarm · visual refresh |
| 1.6 | Optional photo clue: front + rear photo sent by text to a chosen number (off by default) |
| 1.7 | Clap trigger |
| 1.8 | Custom recorded word trigger |

---

## Author

DeadCritter
