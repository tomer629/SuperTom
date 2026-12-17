# SuperTom for Android

This workspace is the greenfield Kotlin project. The older private repository
named SuperTom is a different app. Do not attach that remote here.

## Project map
- core/src/main/kotlin/com/tomer629/supertom contains Android-free logic.
- model defines session inputs. scoring covers ratings and adaptive rep targets.
- heartrate calculates HR reserve cues. importer/hevy reads local CSV and TSV.
- app/src/main/kotlin/com/tomer629/supertom contains the Android app.
- data/local holds the Room schema, DAOs and Winter Indoor seed.
- data/repository persists plans, workout history, day scores and imports.
- ui contains Today, Workout, History, Box Score, Settings and shared Compose controls.
- sensor handles BLE, simulated HR and workout pacing. sync handles Garmin, WorkManager and notification actions.
- update handles public releases, APK verification, backup and PackageInstaller.
- app/schemas holds generated schemas. Commit changes and provide migrations.
- .github/workflows/release-apk.yml verifies builds and handles tagged releases.

## Build
Use JDK 17, Android SDK 37.1 and Build Tools 36.0.0.
Keep versions in gradle/libs.versions.toml and use the Gradle wrapper.
On Tom's PC in PowerShell, if JAVA_HOME and ANDROID_HOME are unset:

    $env:JAVA_HOME = "$env:LOCALAPPDATA\Android\jdk\jdk-17.0.21.1+2"
    $env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
    .\gradlew.bat clean testDebugUnitTest assembleDebug --no-build-cache
    .\gradlew.bat assembleDebug lintDebug
    .\gradlew.bat assembleRelease

On Linux with the SDK and Java configured:

    ./gradlew testDebugUnitTest assembleDebug lintDebug

The Android debug test task depends on :core:test.
Room and UI tests run under Robolectric. A connected device is optional.
The debug APK is in app/build/outputs/apk/debug/app-debug.apk.

## Working agreements
- Use short-lived branches. Fetch and check open PRs when a remote exists.
- Keep workout and day calculations deterministic. Round scores for display only.
- Dumbbell weights are pounds per single dumbbell throughout, including Hevy, Smart Reps and exports. Never double or halve the load.
- A workout's target snapshot stays fixed regardless of later preference changes.
- Keep imported history available for reference and out of active scoring.
- Use synthetic test data. Keep health exports, local settings and keys out of Git.
- Explicit plan edits apply before the first logged set. Keep skipped targets in scoring.
- Only live BLE readings may raise the observed max HR. Keep speech recognition offline.
- For releases, increment versionCode and match versionName to the tag without the leading v.
- Updates require a signed APK with matching package and certificate. Never commit signing material.
- Run tests and check the APK before reporting success.
