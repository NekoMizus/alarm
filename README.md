# Alarm

A local Android alarm clock built with Kotlin, Java, Compose and Material 3.
Create one-time alarms or repeat them on selected weekdays. Each alarm has a
label, sound, playback level, vibration level and wake-up challenge.

## Set up a wake-up

1. Tap **Add alarm**, then tap the time to change it. Leaving all days unselected makes
   the alarm ring once.
2. Tap **Alarm sound** to use the current system default, another phone alarm
   tone or a document selected with the audio file picker. Tap play to test
   sound and vibration together for up to eight seconds. During the preview,
   use the phone's volume buttons to adjust Android's alarm volume.
3. New alarms use **Puzzles**. Tap **Edit times** to customize the game
   rotation and play goals for this alarm. Tap **Try puzzles** for silent
   practice with the current settings. Use **Next game** to try another
   game. Practice never earns time toward a real alarm. Phones with a barometer
   can also use **Lift**. Alarms saved before puzzles were added keep their
   lift settings.
4. Save and grant alarm and notification access when requested. Full-screen
   access lets Android open the challenge over the lock screen. Otherwise,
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

## Skip an upcoming alarm

Each alarm can be skipped starting at its scheduled local time the day before
it rings. For example, you can skip Monday’s 7 AM alarm from Sunday at 7 AM.
Tap **Dismiss tomorrow** the night before or **Dismiss today** if you’re
already awake. Repeating alarms stay on for their next scheduled day.
Dismissing a one-time alarm cancels its only ring.

**Undo** stays available across midnight until the original alarm time. Changing the time
or repeat days, or switching the alarm off and back on, clears the dismissal.
Once an alarm starts ringing, complete its wake-up challenge to stop it.

## Stop a ringing alarm

Fill either play bar. Sound and vibration continue until the move that
reaches either goal. **Edit times** accepts whole seconds. Tap **Apply**
and then **Save**. Existing alarms start with the same defaults.

| Setting | Default | Range |
| --- | ---: | --- |
| Nonstop | 60 s | 5–600 s |
| Total play | 120 s | Nonstop goal through 1,200 s |
| Time per game | 15 s | 5–120 s |
| Max gap between moves | 4 s | 1–10 s |

Six games rotate in shuffled order with no consecutive repeats. Tap
numbers in ascending order, solve a small sum or difference, spot the
odd tile or flip cards to match pairs. In **Bubble Pop**, tap any bubble
to pop it and make another appear in a random spot. In **Arrow Chase**,
swipe across the play area in the direction of the arrow. There is no
score requirement.

After three moves, the timer credits the time between them, starting
with the first move. Mistakes count. Tapping a disabled tile, repeatedly
tapping one spot or rapidly tapping less than 150 ms apart doesn't add
moves. Waiting alone earns nothing. Exceeding the chosen gap or
leaving the challenge resets the streak. Switching games keeps it going.
The total survives breaks and restarts of the ringing service and clears
when the alarm stops.

Overlapping alarms share a challenge and keep the timing of a puzzle
session already in progress. Puzzles take precedence if either
alarm uses them. On a lift alarm, tap **Play puzzles** to switch for this
ring only. The app switches automatically if the pressure sensor is
missing, fails to register or stops sending valid readings for ten seconds.

## Check that you're still awake

Turn on **Wake-up check** in an alarm and choose a delay of 1–30 minutes.
The default delay is five minutes. The check starts off for new alarms and
alarms saved in earlier versions.

Once you complete the challenge, the alarm goes quiet. The Alarms screen
shows when to expect the check. When **Are you awake?** appears, tap
**I’m awake** on the screen or in the notification within 60 seconds.
A short, quiet alert plays at the start and halfway through, with a light
vibration if the alarm has vibration enabled.

If time runs out, the full alarm rings again with a fresh challenge. The
cycle repeats until you confirm. A backup alarm takes priority and starts
one shared check after its challenge, using the shortest enabled delay.

Editing, deleting or skipping a future alarm leaves a pending check intact.
Checks survive a restart and work for one-time alarms without enabling
them again. If exact alarm access is lost during the challenge, the check
appears immediately. Puzzle practice and lift tests never start checks.

## Optional lift challenge

Start **Test lift** from the nightstand. The test uses the selected sound,
volume, vibration and lift target, including unsaved changes. Try your
highest seated reach, then stand and reach overhead. Adjust the target
until only the standing lift succeeds. The default is **1.65 m**. The range
is 0.50–2.50 m in 5 cm steps.

Choose **Silent test** to start with both outputs off. During either test,
tap **Sound** and **Vibration** independently to compare readings. These
controls only affect the test. The highest reading stays visible after
success. Return the phone to the nightstand before tapping **Try again**.

Stand up, raise the phone overhead and keep it there until the alarm stops.
You can do this with the screen locked. On phones with an accelerometer,
the alarm briefly mutes its sound when it detects a possible pickup.
Vibration keeps running. A pause in sound means the app is checking height.
It still takes a two-second hold at the target to dismiss the alarm.

The service records the bedside pressure before starting sound and vibration,
waiting at most one second. Both the alarm and lift test estimate relative
height from pressure. Phone speakers can [disturb barometer readings](https://link.springer.com/article/10.1186/s42400-025-00401-5).
To distinguish pickup from vibration, the app averages accelerometer readings
along each axis and looks for sustained acceleration or deceleration.

- Each sound pause lasts up to three seconds. The app discards pressure
  readings from playback and the first 300 ms of silence. A dash appears
  while waiting for a fresh height. Each check uses the original reference.
- If a hold is underway, the pause can extend to 5.5 seconds in total.
  If the hold fails, sound returns for at least three seconds. Another check
  can start within 12 seconds of the last detected movement. If the phone
  is already overhead, keep it there for the next check.
- Without an accelerometer, or with **Sound** off in the test, the app
  measures continuously. When available, the accelerometer still needs to
  detect recent movement to start a hold. You can stay still afterward.

The app trims extreme pressure readings and averages the rest over a
trailing second. This adds a short delay to the height display.
The progress bar shows elapsed hold time.

To tolerate pressure noise, the hold continues through dips of up to 12% of
the target (at most 20 cm). Larger dips pause the timer for up to 0.6 seconds.
Lowering the phone longer resets the timer and requires the full lift again.
Opening the app or rotating the phone does not reset the reference during an
alarm. There is no snooze or dismiss button while the alarm is ringing.
Overlapping lift alarms share the original reference and the higher target.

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
a few minutes ahead and lock the screen. Verify idle puzzles keep ringing,
pauses retain only the total and reaching either goal stops both outputs.
With **Lift** selected, verify the alarm keeps sounding while stationary.
Try a partial pickup and check that sound returns, then lift overhead and
check that the alarm stops only after the full hold. Switch to puzzles
during a pause and confirm the sound resumes immediately.
Compare against **Test lift** with both outputs, each one alone and both
muted. Repeat after a reboot and with a selected audio document.
