# SafeSleep Guard

SafeSleep Guard loops an MP3 on an Android phone and monitors the microphone for sustained sound. When sound triggers an alert, the app fades the loop to silence over two seconds and posts a phone notification if automatic alerts are enabled. Monitoring continues. After uninterrupted quiet for twice the sustained duration, the loop fades back to its original level over two seconds.

Quiet means below the threshold. With the default 1.5-second duration, recovery requires 3 seconds of quiet. Quiet time counts during fade-out, but the volume always reaches zero first. Sound at or above the threshold resets the quiet timer and reverses any fade-in. The app rearms for another alert once full volume returns.

The detector measures volume. It cannot identify the source of a sound, and it can pick up its own playback. Watch delivery depends on notification forwarding. Test the whole setup on your phone and watch before relying on it. Keep independent alarms in place.

## Install on a phone

Use a phone running **Android 10 (API 29) or newer**. Install `SafeSleep-alerts.apk` from the project root or build from current source for automatic fades and the alert switch. The original root-level `SafeSleep.apk` predates that fix. The later `SafeSleep-live.apk` was a manually packaged test build. Gradle does not update these root-level APKs.

### Run directly from Android Studio

1. Open the project folder in Android Studio and let Gradle sync. See [Build requirements](#build-requirements) if sync fails.
2. On the phone, open **Settings → About phone** and tap **Build number** seven times. Some phones put this under **Software information**.
3. Enable **USB debugging** in **Developer options**. Connect the phone with a USB data cable, unlock it, and approve the debugging prompt for your computer.
4. Select the physical phone in Android Studio's device dropdown and click **Run ▶**. Once installed, the app works without the cable.

### Build an APK to transfer

From the project root, with JDK 17 available to your shell, run the following command.

```sh
./gradlew :app:assembleDebug
```

On Windows, use `gradlew.bat :app:assembleDebug`. The expected output is `app/build/outputs/apk/debug/app-debug.apk`. On the original Mac, Gradle should write the APK here.

```text
/Users/jason/Documents/safesleep/app/build/outputs/apk/debug/app-debug.apk
```

In Finder, press **⌘⇧G** and paste the folder path. Transfer the APK to the phone, open it in Files, and allow installation from that source if prompted. You can revoke the permission afterward. Only install builds you trust.

Avoid the APK under `app/build/intermediates/` for manual installation. Android Studio's **Run** build in this project had `android:testOnly="true"`, which blocked installation by tapping the file.

## First run

1. Grant microphone access and, on Android 13 or later, notification permission.
2. Copy a short white noise MP3 to the phone. A 30-second clip is enough. The app repeats the selected track automatically for the entire session. The APK does not include audio.
3. Tap **Select White Noise MP3** and choose the file. The app remembers the selection. Select it again if you move or delete the file.
4. Tap **Start Sleep Guard**. Check that playback starts, the status says **ACTIVE**, and the room noise meter responds.
5. Use **Stop Sleep Guard** to end the session manually. Manual stop also cancels automatic recovery.

To check the loop, play a 30-second clip for just over a minute and listen at both repeat points. If you hear a pause, check the file for silence or fades at either end. The player repeats the whole file, including any silence.

## Saved settings and restarts

SafeSleep automatically saves your **selected MP3**, **Noise Threshold**, **Sustained Duration**, and **Automatic alerts** switch. All four survive app restarts and phone reboots. There is no Save button.

**After a reboot, tap Start Sleep Guard to resume monitoring.** If you simply reopen the app while the service is still running, monitoring continues. Check the status card. If it says **IDLE**, tap **Start Sleep Guard**.

To keep your settings when updating, install the new APK over the existing app using the same signing key. Uninstalling or clearing app storage removes local preferences. SafeSleep remembers the MP3’s location, so keep the file accessible on your phone.

## Tune and test the detector

| Control | Default | Range | Effect |
| --- | --- | --- | --- |
| Noise Threshold | −25 dBFS | −60 to −5 dBFS | More negative values increase sensitivity. A sound at −35 dBFS crosses a −40 threshold but falls below a −25 threshold. |
| Sustained Duration | 1.5 seconds | 0.5 to 5 seconds | Longer settings reject more brief noises. |

Both sliders take effect during monitoring and persist between sessions. The meter turns **red** when the measured level reaches the threshold. Red alone does not mean the duration has been met.

The phone measures microphone amplitude relative to digital full scale (dBFS). This is not a calibrated room sound level. The detector adds time while the level is at or above the threshold. Below it, the detector subtracts twice the elapsed time, down to zero. For example, a 0.2-second dip removes 0.4 seconds of progress.

### Quick end-to-end test

1. Start playback at your usual volume. Set **Sustained Duration** to **1 second**.
2. Set the threshold above the normal playback level. Speak steadily so the meter stays red for at least one second.
3. Confirm that the audio fades to silence. If **Automatic alerts** is on and notifications are allowed, check for **SafeSleep Emergency Alert** on the phone. Keep speaking to verify it stays muted.
4. Stop speaking. After two seconds below threshold, listen for a two-second fade back up. Speak again during fade-in to check that it reverses without a duplicate alert.
5. Repeat with **Automatic alerts** off. The same fades should occur without a new phone or watch alert. Restore your preferred settings after testing, since the app saves changes automatically.

## Automatic alerts

Turn **Automatic alerts** off to keep the fades and microphone monitoring without posting a noise notification to the phone or watch. The switch defaults to on, takes effect for the next trigger even during a session, and stays set when you reopen the app. The ongoing monitoring notification remains visible. **Send Test Alert to Zepp Watch** still sends a manual notification.

## Zepp watch setup

SafeSleep posts a phone notification. It has no direct connection to the watch. In Zepp, make sure the watch is connected, grant notification access if requested, and enable app alerts for **SafeSleep Guard**.

Tap **Send Test Alert to Zepp Watch**. This exercises the notification path only. Despite the wording of the test message, the app cannot confirm delivery. Check the watch itself for the alert.

If the phone receives an alert but the watch stays silent, check Zepp's app selection, phone and watch Do Not Disturb settings, and any forwarding rules for when the phone screen is on. If the phone gets no alert, check Android's notification permission and the **Emergency Sound Alerts (Zepp)** channel. The separate **Background Sleep Guard** channel shows monitoring status.

## Troubleshooting

| Symptom | What to check |
| --- | --- |
| Meter goes red after a slider change but playback never fades | Older builds read settings only at startup. Stop and restart the guard as a workaround, or install a fresh build from this source. Check for brief dips below the threshold. |
| Meter stays at −90 dBFS while active | Check microphone permission, the phone's microphone privacy toggle, and whether another app is using the mic. The service requests the built-in mic, but device routing can vary. |
| Android refuses to install the APK | Check Android version, installation permission, and whether you copied a test-only build. Updates require the same signing key. Uninstalling an older build clears its saved settings. |
| Pixel Launcher isn't responding | The emulator's home screen has stalled. Try **Device Manager → device menu → Cold Boot**, or test on a physical phone. |
| Manifest merger reports missing name attributes | The root manifest must declare `xmlns:android="http://schemas.android.com/apk/res/android"`. The source includes this fix. |
| Kotlin daemon fails with `IllegalArgumentException: 25.0.4.1` or cache errors | Kotlin 1.9.24 failed parsing the Java 25 runtime. Use JDK 17, sync Gradle, then clean and rebuild. |
| Android Studio warns about compile SDK 35 | The Android Gradle plugin emitted this warning during successful builds too. Look for the first failing task in the build output. |

## Build requirements

- Install Android SDK Platform 35 and configure the SDK location in Android Studio. Keep machine-specific paths in `local.properties`.
- Use JDK 17. If the terminal reports that it cannot locate Java, set `JAVA_HOME` to an installed JDK 17 and add its `bin` directory to `PATH`. The [daemon configuration](gradle/gradle-daemon-jvm.properties) requests Java 17. The wrapper still needs Java to start.
- The project uses Android Gradle plugin 8.5.0, Kotlin 1.9.24, Compose compiler 1.5.14, and Media3 ExoPlayer 1.4.0. The local Gradle wrapper specifies 9.6.0. The [GitHub Actions workflow](.github/workflows/build.yml) uses Gradle 8.7 and uploads `SafeSleepAudioGuard-APK` on a successful manual run or push to `main`.

## Code guide

- [MainActivity.kt](app/src/main/java/com/personal/safesleep/MainActivity.kt) handles permissions, the MP3 picker, saved sliders, live meter, and controls.
- [SafeSleepService.kt](app/src/main/java/com/personal/safesleep/SafeSleepService.kt) loops playback, requests the built-in microphone, reads the latest preferences for each audio buffer, and handles shutdown and notifications.
- [NoiseDetector.kt](app/src/main/java/com/personal/safesleep/NoiseDetector.kt) counts samples above threshold and applies the decay rule.
- [AndroidManifest.xml](app/src/main/AndroidManifest.xml) declares permissions and the playback and microphone foreground service.

The service processes microphone samples in memory without saving recordings. It requests 16 kHz mono audio and reads up to 1,024 samples at a time (about 64 ms). Android will not automatically restart this service if it is killed. Check that monitoring is active after an interruption.
