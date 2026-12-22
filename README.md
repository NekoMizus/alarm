# Alarm

A single-screen Android starter using Kotlin, Jetpack Compose and Material 3.
It displays “No alarms set” and follows the system theme. Alarm scheduling
is outside this starter's scope.

## Run locally

Open this directory in Android Studio. Select JDK 17 for Gradle, install
Android SDK Platform 36 and Build Tools 35.0.0, then sync and run the
`app` configuration on a device or emulator running API 23 or newer.

For a command-line build, set `JAVA_HOME` to JDK 17 and `ANDROID_HOME` to
the Android SDK directory. Run `./gradlew assembleDebug` (Windows users
can run `gradlew.bat assembleDebug`). The APK is written to
`app/build/outputs/apk/debug/app-debug.apk`.

The application ID and namespace use the placeholder `com.example.alarm`.
