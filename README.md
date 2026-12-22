# Alarm

A local Android alarm clock built with Kotlin, Java, Compose and Material 3.
Create one-time alarms or repeat them on selected weekdays. Each alarm has a
label, sound, playback level, vibration level and lift target.

## Set up a wake-up

1. Leave the phone on the surface where it will rest overnight. Tap **Add
   alarm**, then tap the time to change it. Leaving all days unselected makes
   the alarm ring once.
2. Start **Test lift** with the phone still in that spot. Try your highest
   seated reach, then try standing with the phone overhead. The silent test
   shows the highest reading. Adjust the target until only the standing lift
   succeeds. The default is **1.65 m**. The range is 0.50–2.50 m in 5 cm steps.
3. Tap **Alarm sound** to use the current system default, another phone alarm
   tone or a document selected with the audio file picker. Tap play to test
   sound and vibration together for up to eight seconds. During the preview,
   use the phone's volume buttons to adjust Android's alarm volume.
4. Save and grant alarm and notification access when requested. Full-screen
   access lets Android open the lift screen over the lock screen. Otherwise,
   open the alarm notification to see progress.

Above **70% volume**, the app requests extra gain for the selected sound,
up to **+12 dB** at 100%. Actual loudness depends on the recording, the
phone's alarm volume and speaker, and support for Android's loudness effect.
Without the effect, the alarm still plays at the regular level. The app
doesn't automatically change the system volume or unmute alarms.

Above **50% vibration**, pulses get longer and pauses get shorter, even on
phones with a single vibration strength. At 100%, the motor runs for 980 ms,
pauses for 80 ms, runs for another 980 ms and pauses for 200 ms before
repeating. Set vibration to **Off** for sound alone.

## Stop a ringing alarm

Tap **Start lift** on the alarm screen to pause sound and vibration for
10 seconds. Wait for the prompt to raise your phone, then stand up and
hold it overhead. If the countdown expires, the alarm rings again.
Tap **Start lift** to retry from the same original height.

The service records the bedside pressure before starting sound and vibration,
waiting at most one second. While ringing, it checks sensor availability but
ignores lift progress. Each attempt discards the first 300 milliseconds of
readings to let the phone settle. If the sensor provided no initial reading,
leave the phone on the nightstand until the prompt to raise it appears.
The app estimates relative height from pressure and filters outliers.
Reaching the full target starts a two-second hold. When an accelerometer is
available, recent movement is checked only as the hold starts. You can then
keep your arm still. The progress bar shows elapsed hold time.

To tolerate pressure noise, the hold continues through dips of up to 12% of
the target (at most 20 cm). Larger dips pause the timer for up to 0.6 seconds.
Lowering the phone longer resets the timer and requires the full lift again.
Opening the app or rotating the phone does not reset the reference during an
alarm. There is no snooze or ordinary dismiss button.
If alarms overlap, they share the original reference and the higher target.

A barometer is required to enable alarms. If it fails to register or stops
providing valid readings for ten seconds during ringing, a stop button appears.
The sensor measures the phone, so posture cannot be guaranteed. Pressure
changes, sensor noise, bedside height and individual reach affect results.
Test with the actual phone and placement before relying on an alarm.

## Android behavior

Android's alarm clock scheduler handles each occurrence. Alarms are restored
after reboot and recalculated on clock and time zone changes. A one-time alarm
switches off when it fires. Repeating alarms schedule the next local occurrence.
The app manages its own schedule and uses the phone's alarm sounds. It does
not change alarms saved in other clock apps.

Alarm settings are stored locally in device-protected preferences where
available so that alarms can run before the first unlock. Selected files use
a persistent Android document read grant. If a file cannot be opened, the
app tries the default alarm and then a built-in beep. No network, location
or broad media permission is needed.

## Build and verify

Use JDK 17, Android SDK Platform 36 and Build Tools 35.0.0. Set `JAVA_HOME`
and `ANDROID_HOME` or open the project in Android Studio. The minimum Android
version is API 23. The application ID remains `com.example.alarm`.

```sh
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

The standard debug APK is `app/build/outputs/apk/debug/app-debug.apk`.
The JVM suite uses deterministic pressure traces and Robolectric for service,
scheduling and Compose interactions. For a device check, schedule an alarm
a few minutes ahead, lock the screen and verify sound and vibration.
Tap **Start lift**, try a short lift and let the countdown expire. Check
that ringing resumes, then retry and sustain the full lift. Compare readings
with the silent lift test. Repeat after a reboot and with a selected audio
document.
