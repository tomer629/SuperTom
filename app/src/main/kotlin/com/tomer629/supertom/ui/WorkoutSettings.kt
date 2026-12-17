package com.tomer629.supertom.ui

import android.Manifest.permission.*
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.*
import android.os.Build
import android.os.ParcelUuid
import android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import com.tomer629.supertom.data.local.*
import com.tomer629.supertom.sensor.hrService
import com.tomer629.supertom.voice.OfflineModel
import kotlinx.coroutines.*

private fun permissions(sensor: Boolean) = buildList {
    if (sensor && Build.VERSION.SDK_INT >= 31) addAll(listOf(BLUETOOTH_SCAN, BLUETOOTH_CONNECT))
    if (sensor && Build.VERSION.SDK_INT < 31) add(ACCESS_FINE_LOCATION)
    if (Build.VERSION.SDK_INT >= 33) add(POST_NOTIFICATIONS)
}.toTypedArray()

@Composable
private fun Toggle(label: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked, change)
    }
}

@Composable
fun WorkoutSettings(screen: Screen, config: AppSettingsEntity) {
    val live = screen.app.workout
    val prefs = live.prefs
    var scan by remember { mutableStateOf(false) }
    val request = rememberLauncherForActivityResult(RequestMultiplePermissions()) { results ->
        if (results.any { it.key != POST_NOTIFICATIONS && !it.value })
            screen.toast("Allow nearby device access to scan")
        else scan = true
    }
    if (scan) SensorDialog(screen) { scan = false }
    Panel {
        Label("HEART RATE SENSOR", Mint)
        config.sensorAddress?.let { address ->
            Text(config.sensorName ?: address)
            TextButton({ screen.runTask { screen.home.train.pair(null, null) } }) { Text("Forget") }
        }
        Label(if (Build.VERSION.SDK_INT >= 31) "Nearby devices finds your watch. Notifications show pacing on the lock screen."
            else "Android requires location access to scan nearby Bluetooth devices.")
        OutlinedButton({ request.launch(permissions(true)) }) { Text("Scan & Pair BLE Sensor") }
        Toggle("Use Simulated HR", live.simulate) {
            live.simulate = it
            prefs.edit().putBoolean("mock", it).apply()
        }
    }
    Panel {
        Label("WORKOUT DISPLAY", Mint)
        var keep by remember { mutableStateOf(prefs.getBoolean("keep", true)) }
        Toggle("Keep Screen On During Workouts", keep) {
            keep = it
            prefs.edit().putBoolean("keep", it).apply()
        }
        var rest by remember { mutableStateOf(live.fallback.toString()) }
        Entry("Rest without sensor (1-600 seconds)", rest, {
            rest = it
            it.toIntOrNull()?.takeIf { n -> n in 1..600 }?.let { n -> prefs.edit().putInt("rest", n).apply() }
        })
        if (rest.toIntOrNull() !in 1..600) Label("Using ${live.fallback} seconds", Amber)
    }
    Panel {
        Label("VOICE MODE", Mint)
        Label("Tap Mic during a workout. Recognition runs on this phone.")
        ModelControls(screen)
        for ((key, label) in listOf("audio" to "Audio Cues", "tts" to "Spoken confirmations (TTS)")) {
            var enabled by remember { mutableStateOf(prefs.getBoolean(key, true)) }
            Toggle(label, enabled) {
                enabled = it
                prefs.edit().putBoolean(key, it).apply()
            }
        }
    }
}

@Composable
private fun ModelControls(screen: Screen, activate: (() -> Unit)? = null) {
    val model = remember { OfflineModel(screen.app) }
    var ready by remember { mutableStateOf(model.ready) }
    var progress by remember { mutableStateOf<Float?>(null) }
    val scope = rememberCoroutineScope()
    Label(if (ready) "Ready" else if (progress == null) "Not Downloaded (108 MB)" else "Preparing offline voice")
    when {
        progress != null -> LinearProgressIndicator({ progress ?: 0f }, Modifier.fillMaxWidth())
        !ready -> OutlinedButton({
            progress = 0f
            scope.launch {
                try {
                    model.download { progress = it }
                    ready = model.ready
                    if (ready) activate?.invoke()
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { screen.toast("Model download failed. Check connection and free space.") }
                finally { progress = null }
            }
        }) { Text("Download Offline Voice Model") }
        activate != null -> Button(activate) { Text("Enable microphone") }
        else -> TextButton({ model.delete(); ready = model.ready }) { Text("Delete Model") }
    }
}

@Composable
fun WorkoutAccess(screen: Screen, session: WorkoutSessionEntity, target: Int, config: AppSettingsEntity) {
    val live = screen.app.workout
    val window = LocalActivity.current?.window
    DisposableEffect(window) {
        if (live.prefs.getBoolean("keep", true)) window?.addFlags(FLAG_KEEP_SCREEN_ON)
        onDispose { window?.clearFlags(FLAG_KEEP_SCREEN_ON) }
    }
    LaunchedEffect(session.id) { live.begin(session, target, config.sensorAddress) }
    val request = rememberLauncherForActivityResult(RequestMultiplePermissions()) {
        live.restart(true)
    }
    var asked by rememberSaveable { mutableStateOf(false) }
    val missing = permissions(config.sensorAddress != null && !live.simulate).filter {
        screen.app.checkSelfPermission(it) != android.content.pm.PackageManager.PERMISSION_GRANTED
    }
    if (!asked && missing.isNotEmpty()) {
        TextButton({ asked = true; request.launch(missing.toTypedArray()) }) {
            Text(if (missing.size == 1 && missing.first() == POST_NOTIFICATIONS)
                "Allow lock-screen countdown notifications" else "Allow sensor access and workout alerts")
        }
    }
    val record = rememberLauncherForActivityResult(RequestPermission()) {
        if (it) { live.voice = true; live.restart() }
        else screen.toast("Voice Mode needs microphone access")
    }
    if (screen.modal == "voice") DialogCard("Voice Mode", { screen.modal = null }) {
        Text("The mic listens during this workout, even when locked. Audio stays on this device. Tap Mic again to stop.")
        ModelControls(screen) {
            screen.modal = null
            record.launch(RECORD_AUDIO)
        }
    }
}

@SuppressLint("MissingPermission")
@Composable
private fun SensorDialog(screen: Screen, close: () -> Unit) {
    val results = remember { mutableStateMapOf<String, Pair<String, Int>>() }
    var status by remember { mutableStateOf("Turn on Broadcast Heart Rate or wake your strap. Scanning...") }
    LaunchedEffect(Unit) {
        val scanner = screen.app.getSystemService(BluetoothManager::class.java)?.adapter?.bluetoothLeScanner
        val callback = object : ScanCallback() {
            override fun onScanFailed(errorCode: Int) { status = "Scan failed ($errorCode). Reopen to retry." }
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val address = result.device.address
                results[address] = (result.scanRecord?.deviceName ?: result.device.name ?: address) to result.rssi
            }
        }
        try {
            requireNotNull(scanner).startScan(listOf(ScanFilter.Builder().setServiceUuid(ParcelUuid(hrService)).build()),
                ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), callback)
            delay(30000)
            status = "Scan complete. Reopen to retry."
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { status = "Check Bluetooth and nearby device permissions." }
        finally { runCatching { scanner?.stopScan(callback) }.getOrNull() }
    }
    DialogCard("Scan & Pair BLE Sensor", close) {
        Text(status)
        results.entries.sortedByDescending { it.value.second }.forEach { (address, pair) ->
            TextButton({
                screen.runTask {
                    screen.home.train.pair(address, pair.first)
                    screen.app.workout.simulate = false
                    screen.app.workout.prefs.edit().putBoolean("mock", false).apply()
                    close()
                }
            }) { Text("${pair.first}   ${pair.second} dBm") }
        }
    }
}
