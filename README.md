# StepWake: walk to switch off your alarm

One alarm. You pick the time and the number of steps. When it rings you must walk that many steps to stop it.

## How it behaves

| Requirement | How it is done |
|---|---|
| Single alarm | One time, one step goal, one on/off switch. Repeats daily until switched off. |
| Choose steps when setting | Slider, 10 to 500 steps (shows roughly how many metres that is). |
| Only walking stops it | The ring screen has no dismiss, snooze or close button. Back is disabled. |
| Can't turn it down | Plays on the ALARM stream at full volume. Volume keys are swallowed, and a volume watcher plus a 250 ms watchdog force the alarm stream back to maximum if anything changes it. |
| Can't switch the phone off | See "Honest limits" below. The app cannot block the power menu, but it makes powering off pointless (the alarm resumes after boot). |
| Works with the screen off or locked | Foreground service, wake lock, full-screen notification, screen turns on and shows over the lock screen. |
| Survives reboot | Settings live in device-protected storage. After a reboot the alarm is re-armed, and if it was ringing it rings again within seconds, with the step count back at zero. |

Step counting uses the phone's step detector, then step counter, then falls back to accelerometer motion detection if there is no step sensor or the Physical activity permission is denied.

## Honest limits (important)

Android does not let a normal app block the power button or the system power menu. No Play Store alarm app can. So a determined user can still:

- hold the power button and shut the phone down (the alarm rings again at next boot and must be walked off), or
- force-stop the app from Settings if they can get there (Home is bounced back to the ring screen while ringing, which makes this very hard).

Fully blocking those needs device-owner / kiosk mode, which is not appropriate for a public Play Store app.

Shaking the phone can fool the accelerometer fallback and, on some phones, the hardware step sensor. Walking is the reliable way.

## Build

Requires Android Studio (Ladybug or newer) with JDK 17.

1. Open the `StepWake` folder in Android Studio and let Gradle sync.
2. Plug in a real phone (the emulator has no step sensor) and press Run.

Command line: `./gradlew assembleDebug`, APK at `app/build/outputs/apk/debug/`.

This project was written without access to the Android SDK, so it has not yet been compiled. If Gradle reports a version mismatch, let Android Studio's upgrade assistant bump the plugin versions in `build.gradle.kts`. The code itself uses only stable AndroidX and Material APIs.

## Test checklist before publishing

Test on a real phone, ideally two brands (for example a Samsung and a Xiaomi/Realme/Oppo):

1. Set the alarm 2 minutes ahead with 10 steps. Lock the phone and wait.
2. Screen turns on, sound is at full volume, vibration runs.
3. Press the volume-down key repeatedly: no change. Press Back and Home: ring screen stays or returns.
4. Pull down the notification shade and the volume panel: sound stays loud.
5. Walk 10 steps: the counter moves and the alarm stops.
6. Repeat with the app swiped from recents before the alarm time.
7. Repeat and reboot the phone while it rings: it rings again shortly after boot.
8. Deny the Physical activity permission and confirm motion fallback works.
9. Enable Do Not Disturb (alarms allowed) and confirm it still rings.

## Brand-specific battery settings (tell your users)

Xiaomi, Oppo, Vivo, Realme, Huawei and some Samsung models kill background apps aggressively. For reliable alarms tell users to set StepWake to "No restrictions" under battery settings and enable "Autostart". `setAlarmClock` alarms normally survive this, but the boot-resume feature needs autostart on some brands.

## Release build for Google Play

1. Create an upload key (keep it safe and back it up, losing it is painful):
   `keytool -genkeypair -v -keystore stepwake-upload.jks -keyalg RSA -keysize 2048 -validity 10000 -alias upload`
2. Create `keystore.properties` next to `settings.gradle.kts`:
   ```
   storeFile=stepwake-upload.jks
   storePassword=...
   keyAlias=upload
   keyPassword=...
   ```
3. Build the bundle: `./gradlew bundleRelease`. The upload file is `app/build/outputs/bundle/release/app-release.aab`.
4. Change `applicationId` in `app/build.gradle.kts` to your own reverse-domain id before the first upload, since it is permanent.
5. Fill in the Play Console using `PLAY_STORE_LISTING.md` and host `PRIVACY_POLICY.md` at a public URL.

### Play Console declarations you will be asked about

- **Full-screen intent (USE_FULL_SCREEN_INTENT):** core functionality is an alarm clock that must show over the lock screen.
- **Foreground service type (mediaPlayback):** plays the alarm sound while the alarm rings.
- **Physical activity (ACTIVITY_RECOGNITION):** counts steps to turn off the alarm; data never leaves the device.
- Add a store screenshot set (phone, 2 to 8), a 512x512 icon and a 1024x500 feature graphic. These are not included.
