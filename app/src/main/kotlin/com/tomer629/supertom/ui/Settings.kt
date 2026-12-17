package com.tomer629.supertom.ui

import android.content.Intent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.tomer629.supertom.*
import com.tomer629.supertom.data.local.*
import com.tomer629.supertom.data.repository.*
import com.tomer629.supertom.model.*
import com.tomer629.supertom.scoring.*
import java.time.*
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.*

import android.Manifest
import android.content.pm.PackageManager
import androidx.core.content.edit
import androidx.core.net.toUri
import android.os.Build
import android.provider.Settings as AndroidSettings
import android.widget.TextView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.viewinterop.AndroidView
import com.tomer629.supertom.update.install
import io.noties.markwon.Markwon

@Composable
fun Settings(screen: Screen, data: Today) {
    val config = data.settings
    val context = LocalContext.current
    var name by remember(config.displayName) { mutableStateOf(config.displayName) }
    var age by remember { mutableStateOf(config.userAge?.toString().orEmpty()) }
    var max by remember { mutableStateOf(config.maxHrOverride?.toString().orEmpty()) }
    var start by remember { mutableStateOf(config.workdayStartHour.toString()) }
    var end by remember { mutableStateOf(config.workdayEndHour.toString()) }
    var ramp by remember { mutableStateOf(config.rampInTwoSetMode) }
    val day = data.day
    var steps by remember(day.steps) { mutableStateOf(day.steps.toString()) }
    var ready by remember(day.readinessScoreNormalized) { mutableStateOf(day.readinessScoreNormalized.fmt(3)) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        screen.toast(if (it) "Reminders enabled" else "Reminders require notification access")
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) screen.runTask {
            val result = withContext(Dispatchers.IO) {
                requireNotNull(context.contentResolver.openInputStream(uri)).bufferedReader().use {
                    HevyRepository(screen.home.db).load(it)
                }
            }
            screen.note = "Hevy import" to
                ("${result.sessionsImported} sessions  •  ${result.setsImported} sets\n" +
                "${result.duplicatesSkipped} duplicates skipped  •  ${result.warnings.size} warnings\n" +
                result.warnings.take(5).joinToString("\n"))
        }
    }
    if (screen.modal == "reps") RepPreview(screen)
    Column(Modifier.verticalScroll(rememberScrollState()).imePadding().padding(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Title("${config.displayName}   /   Settings")
        Panel {
            Label("PROFILE & HEART RATE", Mint)
            OutlinedButton({ screen.modal = "reps" }) { Text("Smart Reps") }
            OutlinedTextField(name, { name = it.take(30) }, Modifier.fillMaxWidth(),
                label = { Text("App name") }, singleLine = true)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Entry("Age", age, { age = it }, Modifier.weight(1f))
                Entry("Max HR override", max, { max = it }, Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Entry("Start hour (0-23)", start, { start = it }, Modifier.weight(1f))
                Entry("End hour (1-24)", end, { end = it }, Modifier.weight(1f))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Ramp-in • 2 sets", Modifier.weight(1f))
                Switch(ramp, { ramp = it })
            }
            Button({
                screen.runTask {
                    screen.home.training.configure(config.copy(displayName = name.trim(), userAge = age.toIntOrNull(),
                        maxHrOverride = max.toIntOrNull(), workdayStartHour = start.toInt(),
                        workdayEndHour = end.toInt(), rampInTwoSetMode = ramp))
                    screen.toast("Profile saved")
                }
            }, enabled = name.isNotBlank() && (age.isBlank() || age.toIntOrNull() in 1..120)
                && (max.isBlank() || max.toIntOrNull() in 40..250) && start.toIntOrNull() in 0..23
                && end.toIntOrNull() in 1..24 && start.toInt() < end.toInt()) { Text("Save profile") }
            OutlinedButton({
                if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) request.launch(Manifest.permission.POST_NOTIFICATIONS)
                else context.startActivity(Intent(AndroidSettings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(AndroidSettings.EXTRA_APP_PACKAGE, context.packageName))
            }) { Text("Enable desk-break reminders") }
        }
        Panel {
            Label("GARMIN CONNECT", Mint)
            Label("Last sync   " + (data.lastSync?.let { stamp(it) } ?: "Never"))
            Button({ screen.modal = "garmin" }) {
                Text(if (screen.configured) "Manage Garmin" else "Connect Garmin")
            }
            Label("SuperTom estimates readiness from available sleep, HRV status, Body Battery and stress. Without data, readiness starts at zero.")
        }
        WorkoutSettings(screen, config)
        Panel {
            Label("TODAY   /   MANUAL ENTRY", Cyan)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Entry("Ready 0–2.375", ready, { ready = it }, Modifier.weight(1f), true)
                Entry("Steps", steps, { steps = it }, Modifier.weight(1f))
            }
            Button({
                screen.runTask {
                    screen.home.refresh { it.copy(readinessScoreNormalized = ready.toDouble(), steps = steps.toInt(),
                        lastMovementMs = if (steps.toInt() > it.steps) System.currentTimeMillis() else it.lastMovementMs) }
                    screen.toast("Day Score updated")
                }
            }, enabled = (ready.toDoubleOrNull() ?: -1.0) in 0.0..CAP && steps.toIntOrNull() != null) {
                Text("Save today")
            }
        }
        Panel {
            Label("DATA & IMPORT", Cyan)
            Label("Hevy weights use pounds per dumbbell. Backups include health data and exclude Garmin keys.")
            OutlinedButton({ pick.launch(arrayOf("*/*")) }) { Text("Import Hevy CSV/TSV") }
            OutlinedButton({ screen.save() }) { Text("Export Full Backup (JSON)") }
        }
        Panel {
            Label("APP UPDATES    /    v${BuildConfig.VERSION_NAME}")
            Label("SuperTom checks GitHub at launch. You choose when to update. Android may ask for confirmation.")
            screen.release?.let { release ->
                Button({ screen.modal = "update" }) { Text("Update available   ${release.tag}") }
            }
            OutlinedButton({ screen.checkUpdates(true) }) { Text("Check for Updates") }
        }
    }
}

@Composable
fun GarminSetup(screen: Screen) {
    val context = LocalContext.current
    var key by remember { mutableStateOf("") }
    fun open(url: String) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
        } catch (_: android.content.ActivityNotFoundException) {
            screen.toast("Open connect.garmin.com in a browser")
        }
    }
    Column(Modifier.fillMaxSize().imePadding()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Title("Connect your Garmin", Modifier.weight(1f))
            TextButton({ screen.modal = null }) { Text("Close") }
        }
        GarminInstructions(screen, key, { key = it }, ::open)
    }
}

@Composable
private fun GarminInstructions(screen: Screen, key: String, onKey: (String) -> Unit, open: (String) -> Unit) {
    Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Your watch syncs to Garmin Connect. SuperTom reads your data from that account.")
        Label("1   •   Sync your watch", Mint)
        Text("In the Garmin Connect phone app, open More, then Garmin Devices. If your watch is missing, tap Add Device. Sync it there first.")
        TextButton({ open("https://support.garmin.com/en-US/?faq=nvCECLZzFu7UzXdBlDlVY5") }) {
            Text("Watch pairing help")
        }
        Label("2   •   Create a Personal API key", Mint)
        Text("Use the same Garmin account on the web. Open Profile & Account, Settings, then Personal API Key. Select Create Key, choose an expiry and copy the key. Garmin shows it once.")
        OutlinedButton({ open("https://connect.garmin.com/app/settings/personalApiToken") }) {
            Text("Open Garmin key page")
        }
        Label("3   •   Link your account", Mint)
        Text("Paste only the key below. SuperTom encrypts it on this phone. Never share it in chat.")
        OutlinedTextField(key, onKey, Modifier.fillMaxWidth(),
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            label = { Text(if (screen.configured) "Replace saved key" else "Personal API key") },
            enabled = !screen.syncing, singleLine = true)
        Button({ screen.sync(key); onKey("") }, enabled = !screen.syncing && (screen.configured || key.isNotBlank())) {
            Text(if (screen.syncing) "Syncing…" else "Test & Sync Now")
        }
        screen.syncResult?.let { Label(it, if (screen.app.status.getBoolean("offline", false)) Amber else Mint) }
        Label("Last sync   " + (screen.today?.lastSync?.let { stamp(it) } ?: "Never"))
        Text("Compare today’s steps with Garmin Connect. Live workout heart rate is simulated until Milestone 3.")
        if (screen.configured) TextButton({
            screen.runTask {
                screen.app.garmin.configure(null)
                screen.app.status.edit {
                    remove("morning")
                    remove("offline")
                }
                screen.syncResult = null
                onKey("")
            }
        }, enabled = !screen.syncing) { Text("Forget key") }
    }
}

@Composable
fun UpdateDialog(screen: Screen) {
    val release = screen.release ?: return
    val context = LocalContext.current
    val renderer = remember { Markwon.create(context) }
    var progress by remember { mutableFloatStateOf(0f) }
    fun begin() = screen.runTask(false) {
        progress = 0f
        install(screen.app, release) { progress = it }
        screen.modal = null
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (context.packageManager.canRequestPackageInstalls()) begin()
        else screen.toast("Installation permission was not granted")
    }
    DialogCard("Update ${release.tag}", { if (!screen.busy) screen.modal = null }) {
        AndroidView(factory = { TextView(it).apply { setTextColor(android.graphics.Color.WHITE) } },
            update = { renderer.setMarkdown(it, release.notes.ifBlank { "No release notes" }) })
        Label("Source: github.com/tomer629/SuperTom")
        Label("The APK checksum, signing certificate and version must match before SuperTom backs up your data and requests installation.")
        if (release.asset == null) Text("No signed release APK available.")
        else if (screen.busy) {
            LinearProgressIndicator({ progress }, Modifier.fillMaxWidth())
            Label(if (progress < 1f) "Downloading   ${(progress*100).toInt()}%" else "Verifying and backing up…")
        } else Button({
            if (context.packageManager.canRequestPackageInstalls()) begin()
            else permission.launch(Intent(AndroidSettings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                "package:${context.packageName}".toUri()))
        }) { Text("Back up and install") }
    }
}
