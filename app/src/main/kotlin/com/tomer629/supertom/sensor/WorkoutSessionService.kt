package com.tomer629.supertom.sensor

import android.Manifest
import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo.*
import android.media.*
import android.os.*
import android.os.SystemClock.elapsedRealtime
import android.widget.Toast
import androidx.compose.runtime.*
import com.tomer629.supertom.*
import com.tomer629.supertom.R
import com.tomer629.supertom.data.local.WorkoutSessionEntity
import com.tomer629.supertom.data.local.deskRemaining
import com.tomer629.supertom.heartrate.*
import com.tomer629.supertom.voice.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

class LiveWorkout(private val app: SuperApp) {
    val prefs = app.getSharedPreferences("workout", 0)
    var simulate by mutableStateOf(prefs.getBoolean("mock", false))
    var pacingPaused by mutableStateOf(false)
    var sessionPaused = false
    var threshold by mutableIntStateOf(120)
    var clock by mutableStateOf(ShotClockEngine())
    var bpm by mutableStateOf<Int?>(null)
    private var peakHr: Int? = null

    fun recordBleSample(value: Int) {
        if (id != 0L && !simulate && !sessionPaused && value in 40..220) {
            peakHr = maxOf(peakHr ?: value, value)
        }
    }

    fun peakFor(sessionId: Long) = peakHr.takeIf { id == sessionId }

    var stale by mutableStateOf(false)
    var title = ""
    var id = 0L
    var address: String? = null
    var voice by mutableStateOf(false)
    var transcript: (String) -> Unit = {}
    var speaker: Speaker? = null
    private var last = elapsedRealtime()
    val fallback get() = prefs.getInt("rest", 60)
    var deskSession: WorkoutSessionEntity? = null
    val label get() = deskSession?.let {
        val seconds = (it.deskRemaining(System.currentTimeMillis()) + 999) / 1000
        if (it.pausedAt != null) "Desk break paused" else "Desk break   ${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
    } ?: when (clock.phase) {
        Phase.PAUSED -> "CLOCK PAUSED"
        Phase.IDLE -> "SHOT CLOCK   /   30s after recovery"
        Phase.LIFTING -> "LIFTING"
        Phase.RECOVERING -> if (bpm == null) "REST   /   ${(fallback-clock.seconds).coerceAtLeast(0)}s"
            else "RECOVERING   /   Target $threshold bpm"
        Phase.SHOT_CLOCK -> "SHOT CLOCK   /   ${30-clock.seconds}s"
        Phase.OVERRUN -> "OVERRUN   /   +${clock.seconds}s"
    }
    private val intent get() = Intent(app, WorkoutSessionService::class.java)

    fun begin(session: WorkoutSessionEntity, target: Int, sensor: String?) {
        if (id != session.id) {
            deskSession = session.takeIf { it.deskMinutes != null }
            peakHr = session.peakHr
            id = session.id
            title = session.title
            threshold = target
            address = sensor
            pacingPaused = false
            sessionPaused = session.pausedAt != null
            clock = ShotClockEngine(paused = sessionPaused)
            last = elapsedRealtime()
        }
        restart()
    }

    fun restart(reconnect: Boolean = false) {
        if (id != 0L) runCatching { app.startForegroundService(intent.putExtra("reconnect", reconnect)) }.onFailure {
            voice = false
            Toast.makeText(app, "Reopen the workout to restart pacing", Toast.LENGTH_LONG).show()
        }
    }

    fun end() {
        id = 0
        peakHr = null
        deskSession = null
        voice = false
        app.stopService(intent)
    }

    fun tick() {
        val now = elapsedRealtime()
        clock = clock.advance((now-last).coerceAtLeast(0), bpm, threshold, fallback)
        last = now
    }

    fun pause(session: Boolean, pacing: Boolean) {
        tick()
        sessionPaused = session
        pacingPaused = pacing
        clock = clock.copy(paused = session || pacing)
    }
}

class WorkoutSessionService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val app get() = application as SuperApp
    private val live get() = app.workout
    private val manager get() = getSystemService(NotificationManager::class.java)
    private var sensor: Job? = null
    private var capture: Job? = null
    private var ticker: Job? = null
    private var sourceKey: Pair<Boolean, String?>? = null
    private var tone: ToneGenerator? = null
    override fun onBind(intent: Intent?) = null

    private fun notification() = Notification.Builder(this, "workout")
        .setSmallIcon(R.drawable.ic_supertom).setContentTitle(live.title)
        .setContentText("${live.bpm ?: "--"} bpm  ${if (live.simulate) "SIM" else ""}  ${live.label}")
        .setOnlyAlertOnce(true).setOngoing(true).setShowWhen(false)
        .setContentIntent(PendingIntent.getActivity(this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE)).build()

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (live.id == 0L) {
            stopSelf()
            return START_NOT_STICKY
        }
        manager.createNotificationChannel(NotificationChannel("workout", "Active workout", NotificationManager.IMPORTANCE_LOW))
        val address = live.address.takeIf { !live.simulate && (Build.VERSION.SDK_INT < 31 ||
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == android.content.pm.PackageManager.PERMISSION_GRANTED) }
        var type = when {
            address != null -> FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            Build.VERSION.SDK_INT >= 34 -> FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            else -> 0
        }
        if (live.voice && Build.VERSION.SDK_INT >= 30) type = type or FOREGROUND_SERVICE_TYPE_MICROPHONE
        try {
            startForeground(730, notification(), type)
        } catch (_: SecurityException) {
            live.voice = false
            Toast.makeText(this, "Check workout permissions and reopen the workout", Toast.LENGTH_LONG).show()
            stopSelf()
            return START_NOT_STICKY
        }
        if (ticker == null) {
            live.speaker = Speaker(app)
            ticker = scope.launch { runClock() }
        }
        val key = live.simulate to address
        if (sourceKey != key || intent?.getBooleanExtra("reconnect", false) == true) {
            sourceKey = key
            sensor?.cancel()
            live.bpm = null
            live.stale = false
            sensor = scope.launch {
                val source = when {
                    key.first -> MockHrSource(this)
                    address != null -> StandardBleHrSource(app, this, address) { value ->
                        live.recordBleSample(value)
                        scope.launch { app.home.train.observeHr(value) }
                    }
                    else -> return@launch
                }
                source.connect()
                launch { source.connectionState.collect { live.stale = it == HrConnectionState.STALE } }
                source.heartRateBpm.collect {
                    live.bpm = it
                    live.tick()
                }
            }
        }
        if (!live.voice) capture?.cancel()
        else if (capture?.isActive != true) capture = scope.launch {
            try {
                listen(app, requireNotNull(live.speaker)) { live.transcript(it) }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                Toast.makeText(app, "Voice unavailable. Check microphone and model.", Toast.LENGTH_LONG).show()
                live.voice = false
                live.restart()
            }
        }
        return START_NOT_STICKY
    }

    @Suppress("DEPRECATION")
    private suspend fun runClock() {
        var next = 0L
        var recovered = false
        var warned = false
        while (currentCoroutineContext().isActive) {
            live.tick()
            val clock = live.clock
            if (clock.phase in listOf(Phase.RECOVERING, Phase.LIFTING, Phase.IDLE)) {
                recovered = false
                warned = false
            }
            val cue = clock.phase == Phase.SHOT_CLOCK && !recovered
            if (cue || clock.warning && !warned) {
                if (cue) {
                    recovered = true
                    getSystemService(Vibrator::class.java)?.vibrate(VibrationEffect.createWaveform(longArrayOf(0,100,80,150), -1))
                    if (live.voice) live.speaker?.say("Recovered. 30 seconds.")
                } else warned = true
                if (live.prefs.getBoolean("audio", true)) runCatching {
                    if (tone == null) tone = ToneGenerator(AudioManager.STREAM_MUSIC, 60)
                    tone?.startTone(if (cue) ToneGenerator.TONE_PROP_ACK else ToneGenerator.TONE_PROP_BEEP, if (cue) 300 else 80)
                }.getOrNull()
            }
            if (elapsedRealtime() >= next) {
                if (manager.areNotificationsEnabled()) manager.notify(730, notification())
                next = elapsedRealtime() + 1000
            }
            delay(200)
        }
    }

    override fun onDestroy() {
        scope.cancel()
        tone?.release()
        live.speaker?.close()
        live.speaker = null
        live.bpm = null
        live.voice = false
        super.onDestroy()
    }
}
