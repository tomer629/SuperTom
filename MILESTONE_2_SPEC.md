# SuperTom Android App : Milestone 2 Build Spec

## 0. Milestone 1 Pre-Build Patch (Do First, Commit Separately)
Before starting Milestone 2 features, apply these 4 quick data-layer updates to Milestone 1 and re-run `./gradlew testDebugUnitTest`:
1. **Per-Dumbbell Weight Convention:** Document and enforce per-dumbbell weight (single DB in lbs, matching Hevy exports) across all DB exercises, Smart Reps, and UI labels.
2. **Band Resistance Weight Support:** Keep `Face Pull` and `Banded Lateral Raise` on `TOTAL_EFFECTIVE_VOLUME` so the user can enter calibrated or listed band resistance in lbs (e.g., `15 lbs`, `25 lbs`). Add a defensive fallback in `TOTAL_EFFECTIVE_VOLUME` scoring: if `weightLbs` is `null` or `<= 0.0` on a working set, fall back to raw working reps so a missing weight can never produce zero volume.
3. **Split Workout B Superset:** Split the seeded `Face Pull + Banded Lateral Raise` into two separate `ExerciseEntity` records (`Face Pull` and `Banded Lateral Raise`) linked in `WorkoutTemplateExerciseEntity` by a shared `supersetGroupId` (e.g., `"B_SUP_1"`).
4. **Lock Room Schema Exports:** Verify `exportSchema = true` on the Room database and commit the exported schema JSON (`schemas/`) to the repo so future schema changes use clean migrations instead of destructive rebuilds.

---

## 1. Milestone 2 Scope & Goals
Ship a daily-usable Android app with the 3 core dark-mode screens, long-press context menus, real Garmin Personal API sync, workday desk-break notifications, Hevy CSV/TSV file import UI, and an in-app GitHub Releases self-updater.

- **DO NOT build in Milestone 2:** Real BLE GATT scanning (`0x180D` / `0x2A37`), Android Foreground Service for BLE, or Sherpa-ONNX offline voice recognition. Those belong to Milestone 3. Use `MockHrSource` from Milestone 1 for the live HR strip and keep the `Voice Mode` button wired to a clean "Coming in Milestone 3" notice.

---

## 2. Core UI & Navigation (Material 3 Dark Mode)
Match the visual hierarchy in `docs/ui_mockups.jpg` (if present): dark-mode-first, high-contrast numbers, tonal surface cards, zero clutter on main screens, and secondary actions tucked into **long-press context menus**.

- **Bottom Navigation (3 tabs only):** `Today`, `History`, `Settings`.
- **Custom Branding:** All screen headers, notifications, and Box Score shares must read `AppSettingsEntity.displayName` (default `"SUPERTOM"`).

### Screen 1: Today Home (`Today` Tab)
Designed to fit on one screen with zero scrolling:
- **Top Bar:** `displayName` title, active Season Profile pill (`Winter Indoor`), manual sync icon button, Garmin connection/sync status dot, and compact **Readiness Badge** (`GREEN`, `YELLOW`, or `RED` with HRV + sleep summary).
- **Hero Section:** Large **158.3 Day Score Ring** with a visible `100.0 WIN` tick mark. Directly beneath it, a single horizontal row of 4 compact status cards matching the 4 formula pillars:
  - `[A] READY` (x.xx / 2.375)
  - `[B] BREAKS` (x.xx / 2.375 + `count/target`)
  - `[C] WORKOUT` (x.xx / 2.375)
  - `[D] FLOOR` (x.xx / 2.375)
- **Single Dynamic "Next Action" Card:**
  - *Workday window (8 AM - 5 PM) when a break is due:* Shows the next desk break (e.g., **20 Band Pullaparts**) with `Start / Done` and `Snooze 30m`.
  - *Workout window:* Shows the queued rotation (e.g., **Workout A: Push + Quads**) with exercise preview and two buttons: `Start Free-Form` (primary) and `Voice Mode` (M3 stub).
- **Desk Breaks Strip:** Compact bottom summary (`DESK BREAKS: X/4 COMPLETED`). Show a brief `+9.9 pts` feedback toast/pulse whenever a break is logged.

### Screen 2: Active Workout (Hevy-Style Free-Form)
- **Pinned Top Strip:** Workout title, elapsed timer, live HR readout (powered by `MockHrSource` in M2 with target recovery BPM), **30s Shot Clock bar** (turns amber at 25s, red past 30s), `Pause`, and `Finish`.
- **Exercise Cards (Any Order):**
  - Show all planned exercises for the session (`Suggested First` badge on #1).
  - Visually group linked superset exercises (same `supersetGroupId`) with a subtle shared accent/connector.
  - Tap an exercise to expand its sets: pre-filled Smart Reps target, weight (lbs), reps, RPE, `Drop` toggle (`DROPSET`), and 1-tap completion checkmark.
  - Completed exercises auto-collapse to the bottom of the list.
  - Include a 1-tap `Finisher Completed` toggle before finishing.

### Screen 3: 158.3 Box Score (Post-Workout & History Detail)
- **Hero Rating:** Huge **Workout Rating** (e.g., `125.0 / 158.3`), tier label (`Solid Overload`, `Maintenance`, `Red-Day Recovery`, `Perfect Game`), and immediate Day Score delta (`Day Score: +XX.X pts`).
- **4 Component Bars:** Horizontal progress bars for `[A] Execution`, `[B] Output vs Baseline`, `[C] Breakthroughs (PRs)`, and `[D] Pacing & Focus`, each showing `x.xxx / 2.375` and a 1-line summary.
- **Penalty & Check-In Strip:** 1-line turnover/penalty summary, quick 1-tap Session RPE selector (`1 - 10`), `Done - Return to Today`, and `Share Box Score` (Android share sheet with formatted text summary).

### Long-Press Context Menus (Required)
| Element | Long-Press Actions |
|---|---|
| **Day Score Ring** | View full point breakdown, manual Garmin sync, toggle Rest Day target met |
| **Next Action Card** | Switch A/B workout, start 5-Min Starter Sprint, skip desk break |
| **Exercise Card (Workout)** | Swap exercise (same `swapGroupId`), adjust target sets / pin Smart Reps, view Hevy PR history, mark exercise skipped |
| **Live HR / Shot Clock Strip** | Pause pacing clock, adjust HR recovery threshold, toggle Mock HR simulation state |
| **History Session Row** | View full Box Score, export session JSON/CSV, delete session |

### History & Settings Tabs
- **History:** Reverse-chronological list of completed workouts (showing 158.3 rating, date, title, PR badge) and daily Day Score summaries. Tap any workout to open its Box Score.
- **Settings:**
  - **Custom App Name:** Edit `displayName`.
  - **Garmin Personal API:** Input field for Personal API Key (stored encrypted), `Test & Sync Now` button, last sync timestamp.
  - **Profile & HR:** User age, Max HR override, workday hours (`8 AM - 5 PM`), Ramp-In 2-set mode toggle.
  - **Data & Import:** `Import Hevy CSV/TSV` (Android Storage Access Framework file picker wired to Milestone 1's importer, showing `ImportResult` summary), `Export Full Backup (JSON)`.
  - **App Updates:** Current version display + `Check for Updates` button.

---

## 3. Garmin Personal API Integration (Direct Android Client)
- **Storage:** Store the user's Garmin Personal API Key and cached Bearer JWT in Android encrypted storage (Android Keystore / Tink). Never log tokens.
- **Token Exchange Endpoint:**
  - `POST https://personal.connectapi.garmin.com/personalapitoken-service/personal-api/personal-api-key/token`
  - Header: `Authorization: ApiKey <user_api_key>`
  - **Critical parsing rule:** The response body is **raw JWT text**, NOT a JSON object with an `access_token` field. Cache it with a 24-hour TTL and force a refresh on any HTTP `401`.
- **Background Sync (`WorkManager`):**
  - Morning readiness pull (sleep, HRV, resting HR, Body Battery, stress) mapped into `DailyGarminSnapshotEntity` (`GREEN` = `2.00..2.375`, `YELLOW` = `1.20..1.99`, `RED` = `0.00..1.19`).
  - Workday polling every 15 to 20 minutes between `workdayStartHour` and `workdayEndHour` for daily steps, intensity minutes, and inactivity detection.
  - Graceful offline fallback: if no API key is set or network fails, the app works 100% offline with manual readiness/step entry.

---

## 4. Workday Desk-Break Notification Engine
- During workday hours (`8 AM - 5 PM`), if Garmin polling (or local timer fallback when offline) indicates 50+ minutes of inactivity and `completedBreaks < dailyDeskBreakTarget`, fire an Android notification.
- **Notification Actions:** Include direct `Done` and `Snooze 30m` action buttons on the notification itself so the user can log a break without unlocking the phone.
- Tapping `Done` inserts a `DeskBreakLogEntity(status = COMPLETED)` and recalculates today's 158.3 Day Score immediately.

---

## 5. In-App GitHub Releases Self-Updater
- **Source:** Public GitHub repo `tomer629/SuperTom` (`GET https://api.github.com/repos/tomer629/SuperTom/releases/latest`), zero auth tokens required.
- **Flow:**
  1. Compare latest release tag (e.g., `v0.2.0`) against `BuildConfig.VERSION_NAME`.
  2. If newer, show a subtle update badge in `Settings` (and a non-intrusive indicator on `Today`), displaying the GitHub Release markdown notes in an update dialog.
  3. **Pre-Update Safety Backup:** Before launching the installer, silently write a timestamped JSON backup of the Room database to app-specific external storage.
  4. Download the `.apk` asset with a progress bar and install via Android's `PackageInstaller` API (declare `REQUEST_INSTALL_PACKAGES` and `UPDATE_PACKAGES_WITHOUT_USER_ACTION` with `USER_ACTION_NOT_REQUIRED` for Android 12+ low-friction updates).

---

## 6. Verification & Milestone 2 Report
- All existing Milestone 1 unit tests plus new tests for:
  - Band zero-weight fallback & split superset seeding
  - Garmin raw-JWT token parser and 401 refresh handling (mocked HTTP)
  - Desk-break notification action receiver -> Day Score `+9.9` update
  - GitHub release version comparator and JSON backup serialization
- Run `.\gradlew.bat clean testDebugUnitTest assembleDebug --no-build-cache` and return a concise Milestone 2 Report listing created screens, test counts, APK build status, and any open items before Milestone 3.
