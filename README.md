# Alarm Glow

A small Android app. About 30 min before your next Clock-app alarm, it wakes the screen with a
very faint solid colour (blue). About 15 min before, it switches to a second colour (green).
It makes no sound, no vibration, and needs no daily interaction.

How it works: you enter your morning alarm time once, e.g. 05:15. The app sets its own trigger
for 30 min before it with `setExactAndAllowWhileIdle()`. It never uses `setAlarmClock()`, which
would make its own trigger the "next alarm". At the trigger it checks that the Clock app really
has an alarm that morning, using `AlarmManager.getNextAlarmClock()`. If not, for example on a
weekend with the alarm off, nothing happens. If there is one, it posts a silent notification with
a full-screen intent. That notification opens `GlowActivity`, which shows the colour over the
lock screen.

**Why the time is entered by hand:** on MIUI/HyperOS, the Clock app reports intermediate
checkpoints as its "next alarm": 1 h before the alarm, then 15 min before. The real time only
appears from 15 min before. That's too late for a 30-min glow, so the reported time is used only
as a yes/no check: is any alarm reported between 2 h before the morning time and the time itself?
If you change your alarm time in the Clock app, change it in Alarm Glow too.

## Build

Requirements: JDK 17+ and the Android SDK (platform 34, build-tools 34).

```bash
cd alarm-glow
echo "sdk.dir=$HOME/Android/Sdk" > local.properties   # or export ANDROID_HOME
./gradlew assembleDebug
# → app/build/outputs/apk/debug/app-debug.apk
```

**Signing:** debug builds are signed with `keystore/debug.keystore`, which is committed to the
repo. That way an APK built on any machine installs over the existing app, keeping its settings
and permissions. It's a debug key for a private, sideloaded app, so anyone with access to this
repo could sign an update for it.

## Install (USB)

1. On the phone, go to **Settings → About phone** and tap **OS version** 7 times to enable
   developer options.
2. Go to **Settings → Additional settings → Developer options** and enable **USB debugging**.
   MIUI also has **Install via USB**, which needs a Mi account and a SIM. Enable it if the
   install below fails with `INSTALL_FAILED_USER_RESTRICTED`.
3. Connect the phone, accept the RSA prompt, then run:
   ```bash
   adb devices
   adb install -r app/build/outputs/apk/debug/app-debug.apk
   ```

## One-time permission setup (Xiaomi / HyperOS)

Open **Alarm Glow**. The **Permissions** list shows ✓ / ✗ / ? for each item, with an **Open**
button. Work down the list until everything shows ✓:

| Permission | Why |
|---|---|
| Notifications | The glow is started by a (silent) notification. Without it, nothing happens. |
| Exact alarms | Starts on the minute, even in Doze. Granted automatically on Android 13+. |
| Full-screen intent | On Android 14 this lets the notification turn the screen on. |
| Display over other apps | Fallback that lets the app start the glow from the background. |
| Ignore battery optimisations | Stops Android from deferring the trigger. |
| Xiaomi: Autostart | Lets MIUI deliver boot and alarm-changed events while the app is closed. |
| Xiaomi: Show on lock screen | Without it, MIUI hides the glow behind the lock screen. |
| Xiaomi: Pop-up windows while running in background | MIUI's own block on background activity starts. |

Also do these on the phone. The app can't check them:
- **App info → Battery saver → No restrictions**. This is MIUI's own battery setting, separate
  from Android's battery optimisation.
- In **Recents**, long-press Alarm Glow and tap the **lock** icon, so MIUI doesn't kill it when
  you clear recent apps.
- Check the notification channel "Glow" is allowed and is not set to silent/minimised. The app
  creates it with no sound and no vibration.

The ✓ status of the three Xiaomi items comes from MIUI's private app-ops and is a best guess.
"?" means it couldn't be read. Check those screens manually once.

## Test procedure

1. **Quick test:** tap **Test in 1 minute**, lock the phone and wait. After ~1 min the screen
   should show stage 1 colour for 1 min, then stage 2 colour for 1 min, then turn off.
   Holding a finger on the screen for 2 s dismisses it.
2. **Real test:** in the Clock app, set an alarm 32 min ahead. In Alarm Glow, set the morning
   alarm time to the same time and check "Glow" shows a time ~2 min from now. Lock the phone and
   wait. The blue glow should start at T−30, turn green at T−15 and stay on through the 15-min
   checkpoint, then close when the alarm rings. Afterwards, set the morning time back.
3. **Doze test** (phone on USB, screen off):
   ```bash
   adb shell dumpsys deviceidle force-idle        # enter Doze immediately
   adb shell dumpsys deviceidle get deep          # should print IDLE
   # …wait for the trigger: the glow should still appear…
   adb shell dumpsys deviceidle unforce           # leave Doze
   ```
   Useful checks:
   ```bash
   adb shell dumpsys alarm | grep -A3 com.alarmglow   # our pending trigger
   adb shell dumpsys alarm | grep -i "next alarm"     # what the system thinks is next
   adb logcat | grep -iE "alarmglow|fullscreen|background activity"
   ```

## Behaviour notes / known limits

- **Rescheduling** happens when the next alarm changes, on boot, on app update, on time or
  timezone change, when you open the app, and after each glow ends. If you're already inside the
  glow period and an alarm is confirmed, the glow starts at once.
- **Once per morning:** after a glow ends (dismissed, alarm rang, screen turned off), it won't
  start again that morning.
- **How the glow ends:**
  - The Clock alarm rings, is snoozed or is turned off, so no alarm for that morning remains.
    The 15-min checkpoint change doesn't end it.
  - The activity is covered or the screen is turned off.
  - A safety stop at the morning time + 1 min.
  - A 2-second hold on the screen.
- **Other apps' alarms:** the confirmation check accepts any app's `setAlarmClock` alarm in the
  2 h before your morning time, such as some calendar or sleep apps.
- **After a reboot:** the trigger is only re-armed after you first unlock, because
  `BOOT_COMPLETED` arrives after unlock.
- **Glow strength:** from 1 to 50 the slider raises the colour level, with the screen at its
  minimum 1% brightness. From 51 to 100 the colour is full and screen brightness rises from 1%
  to 50%. Use **Preview now** to tune it while the phone is unlocked.
- **Shape:** full screen, or an 8 dp line on the left or right edge (default: right). The line
  moves by 0-3 px each minute so the same OLED pixels don't wear out every morning.
- **Logs:** glow lifecycle events go to logcat. Run `adb logcat -s AlarmGlow` to see them.
