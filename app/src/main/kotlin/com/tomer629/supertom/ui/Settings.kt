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
import android.net.Uri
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
    var key by remember { mutableStateOf("") }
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
            Label("GARMIN PERSONAL API", Mint)
            Label("Last sync   " + (data.lastSync?.let { stamp(it) } ?: "Never"))
            Label("Readiness is estimated from available sleep, HRV status, Body Battery and stress. Without data, readiness starts at zero. Tap the sync button to refresh.")
            OutlinedTextField(key, { key = it }, Modifier.fillMaxWidth(),
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                label = { Text(if (screen.configured) "Replace saved key" else "Personal API key") }, singleLine = true)
            Button({ screen.sync(key); key = "" }, enabled = !screen.syncing && (screen.configured || key.isNotBlank())) {
                Text(if (screen.syncing) "Syncing…" else "Test & Sync Now")
            }
            if (screen.configured) TextButton({
                screen.runTask { screen.app.garmin.configure(null); key = "" }
            }, enabled = !screen.syncing) { Text("Forget key") }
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
                Uri.parse("package:${context.packageName}")))
        }) { Text("Back up and install") }
    }
}
