package com.tomer629.supertom.voice

import android.Manifest
import android.media.*
import android.media.audiofx.AcousticEchoCanceler
import android.os.*
import android.speech.tts.*
import com.tomer629.supertom.SuperApp
import kotlinx.coroutines.*
import java.util.Locale

class Speaker(private val app: SuperApp) : UtteranceProgressListener() {
    private val audio = app.getSystemService(AudioManager::class.java)
    private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(attributes).build()
    private val main = Handler(Looper.getMainLooper())
    private var ready = false
    private var current: String? = null
    private var seq = 0
    @Volatile private var mutedUntil = 0L
    val gated get() = SystemClock.elapsedRealtime() < mutedUntil
    private val tts: TextToSpeech = TextToSpeech(app) { status ->
        main.post { init(status) }
    }

    private fun init(status: Int) {
        if (status != TextToSpeech.SUCCESS) return
        val voice = tts.voices?.firstOrNull { it.locale.language == Locale.ENGLISH.language && !it.isNetworkConnectionRequired }
            ?: return
        tts.voice = voice
        tts.setAudioAttributes(attributes)
        tts.setOnUtteranceProgressListener(this)
        ready = true
    }

    fun say(text: String) {
        if (!ready || !app.workout.prefs.getBoolean("tts", true)) return
        if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return
        val id = (++seq).toString()
        current = id
        mutedUntil = Long.MAX_VALUE
        if (tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, id) == TextToSpeech.ERROR) onDone(id)
        main.postDelayed({ if (current == id) { tts.stop(); finish(id) } }, 10000)
    }

    private fun finish(id: String) {
        if (current != id) return
        current = null
        mutedUntil = SystemClock.elapsedRealtime() + 300
        audio.abandonAudioFocusRequest(focus)
    }
    override fun onStart(id: String) {}
    override fun onDone(id: String) { main.post { finish(id) } }
    @Deprecated("TTS callback")
    override fun onError(id: String) = onDone(id)
    override fun onStop(id: String, interrupted: Boolean) = onDone(id)
    fun close() {
        main.removeCallbacksAndMessages(null)
        current?.let(::finish)
        tts.stop()
        tts.shutdown()
    }
}

suspend fun listen(app: SuperApp, speaker: Speaker, command: (String) -> Unit) = withContext(Dispatchers.IO) {
    check(app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED)
    val rate = 16000
    val channel = AudioFormat.CHANNEL_IN_MONO
    val format = AudioFormat.ENCODING_PCM_16BIT
    val recognizer = OfflineModel(app).open()
    try {
        val stream = recognizer.createStream()
        try {
            val mic = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, rate, channel, format,
                maxOf(8192, AudioRecord.getMinBufferSize(rate, channel, format)))
            var echo: AcousticEchoCanceler? = null
            try {
                if (AcousticEchoCanceler.isAvailable()) {
                    echo = runCatching { AcousticEchoCanceler.create(mic.audioSessionId) }.getOrNull()
                    echo?.enabled = true
                }
                mic.startRecording()
                val buffer = ShortArray(1600)
                var gated = false
                while (isActive) {
                    val n = mic.read(buffer, 0, buffer.size)
                    check(n > 0)
                    if (speaker.gated) {
                        if (!gated) recognizer.reset(stream)
                        gated = true
                        continue
                    }
                    gated = false
                    stream.acceptWaveform(FloatArray(n) { buffer[it] / 32768f }, rate)
                    while (isActive && recognizer.isReady(stream)) recognizer.decode(stream)
                    if (recognizer.isEndpoint(stream)) {
                        val text = recognizer.getResult(stream).text.trim()
                        recognizer.reset(stream)
                        if (text.isNotEmpty()) withContext(Dispatchers.Main) { command(text) }
                    }
                }
            } finally {
                echo?.release()
                mic.release()
            }
        } finally { stream.release() }
    } finally { recognizer.release() }
}
