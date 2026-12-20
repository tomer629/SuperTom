package com.tomer629.supertom.sync

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.tomer629.supertom.data.repository.*
import com.tomer629.supertom.scoring.CAP
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import java.time.LocalDate
import javax.crypto.*
import javax.crypto.spec.GCMParameterSpec
import kotlin.math.roundToInt
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

interface Credentials {
    fun read(name: String): String?
    fun write(name: String, value: String?)
}

class Vault(context: Context) : Credentials {
    private val prefs = context.getSharedPreferences("garmin_vault", Context.MODE_PRIVATE)
    private val key by lazy {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val alias = "superTom.personal.v1"
        store.getKey(alias, null) as? SecretKey ?: KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build())
            generateKey()
        }
    }

    override fun read(name: String): String? {
        val bytes = Base64.decode(prefs.getString(name, null) ?: return null, Base64.NO_WRAP)
        return Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes, 0, 12))
            updateAAD(name.toByteArray())
            doFinal(bytes, 12, bytes.size - 12).decodeToString()
        }
    }

    override fun write(name: String, value: String?) {
        val sealed = value?.let {
            Cipher.getInstance("AES/GCM/NoPadding").run {
                init(Cipher.ENCRYPT_MODE, key)
                updateAAD(name.toByteArray())
                Base64.encodeToString(iv + doFinal(it.toByteArray()), Base64.NO_WRAP)
            }
        }
        check(prefs.edit().putString(name, sealed).commit())
    }
}

class Response(val status: Int, val body: String)
fun interface Transport { fun request(path: String, method: String, authorization: String): Response }

private val direct = Transport { path, method, authorization ->
    val connection = URL("https://personal.connectapi.garmin.com$path").openConnection() as HttpURLConnection
    try {
        connection.instanceFollowRedirects = false
        connection.useCaches = false
        connection.connectTimeout = 10000
        connection.readTimeout = 15000
        connection.requestMethod = method
        connection.setRequestProperty("Authorization", authorization)
        val status = connection.responseCode
        Response(status, if (status == 200) connection.inputStream.bufferedReader().use { it.readText() } else "")
    } finally { connection.disconnect() }
}

class GarminError(val reason: String) : Exception(reason)

class Garmin(private val vault: Credentials, private val http: Transport = direct,
             private val now: () -> Long = System::currentTimeMillis) {
    private val lock = Mutex()
    fun configured() = vault.read("api") != null

    private fun expire() = vault.write("bearer", null)
    suspend fun configure(key: String?) = withContext(Dispatchers.IO) {
        lock.withLock {
            expire()
            vault.write("morning_signals", null)
            vault.write("api", key?.trim()?.ifBlank { null })
        }
    }

    private fun token(): String {
        val cached = vault.read("bearer")
        if (cached != null && cached.substringBefore(':').toLong() > now()) return cached.substringAfter(':')
        val api = vault.read("api") ?: throw GarminError("Add your Personal API key in Settings")
        val start = now()
        val result = http.request("/personalapitoken-service/personal-api/personal-api-key/token", "POST", "ApiKey $api")
        if (result.status != 200) throw GarminError("Garmin key exchange failed (${result.status})")
        val jwt = result.body.trim()
        if (!Regex("[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+").matches(jwt))
            throw GarminError("Invalid Garmin token response")
        vault.write("bearer", "${start + 86_400_000}:$jwt")
        return jwt
    }

    internal fun get(path: String, optional: Boolean = false): JsonObject {
        repeat(2) {
            val response = http.request(path, "GET", "Bearer ${token()}")
            when (response.status) {
                200 -> return JsonParser.parseString(response.body).asJsonObject
                401 -> expire()
                404, 204 -> if (optional) return JsonObject() else throw GarminError("No Garmin data for today")
                else -> throw GarminError("Garmin sync failed (${response.status})")
            }
        }
        throw GarminError("Garmin authorization expired. Check the key in Settings.")
    }

    private data class MorningSignals(
        val date: String,
        val sleep: Double? = null,
        val wakeBattery: Double? = null,
        val stress: Double? = null,
        val hrvStatus: Double? = null,
        val backfillAttempts: Int = 0
    )

    private fun readMorning(date: LocalDate): MorningSignals {
        val raw = runCatching { vault.read("morning_signals") }.getOrNull() ?: return MorningSignals(date.toString())
        val parts = raw.split('|')
        if (parts.size !in 5..6 || parts[0] != date.toString()) return MorningSignals(date.toString())
        return MorningSignals(
            date = parts[0],
            sleep = parts[1].toDoubleOrNull()?.takeIf { it > 0.0 },
            wakeBattery = parts[2].toDoubleOrNull(),
            stress = parts[3].toDoubleOrNull(),
            hrvStatus = parts[4].toDoubleOrNull(),
            backfillAttempts = parts.getOrNull(5)?.toIntOrNull() ?: 0
        )
    }

    private fun writeMorning(signals: MorningSignals) {
        val encoded = listOf(
            signals.date,
            signals.sleep?.toString().orEmpty(),
            signals.wakeBattery?.toString().orEmpty(),
            signals.stress?.toString().orEmpty(),
            signals.hrvStatus?.toString().orEmpty(),
            signals.backfillAttempts.toString()
        ).joinToString("|")
        try {
            vault.write("morning_signals", encoded)
        } catch (_: Exception) {
            // Non-fatal: readiness still persists in Room.
        }
    }

    fun needsMorningBackfill(date: LocalDate, snapshot: com.tomer629.supertom.data.local.DailyGarminSnapshotEntity): Boolean {
        val cached = readMorning(date)
        if (cached.backfillAttempts >= 6) return false
        return (snapshot.sleepSeconds ?: 0) <= 0 || snapshot.hrvMs == null || cached.hrvStatus == null
    }

    suspend fun sync(home: Dashboard, full: Boolean, date: LocalDate = LocalDate.now(),
                     onlyBackfillReadiness: Boolean = false) = withContext(Dispatchers.IO) {
        lock.withLock {
            val summary = get("/usersummary-service/usersummary/daily?calendarDate=$date")
            val sleep = if (full) get("/sleep-service/sleep/dailySleep?date=$date", true) else JsonObject()
            val hrv = if (full) get("/hrv-service/hrv/$date", true) else JsonObject()
            val heart = if (full && summary.number("restingHeartRate") == null)
                get("/wellness-service/wellness/dailyHeartRate?date=$date", true) else JsonObject()
            val cached = readMorning(date)
            var updatedSignals = cached
            home.refresh(date) { old ->
                val steps = summary.number("totalSteps") ?: old.steps
                val dto = sleep.obj("dailySleepDTO") ?: sleep
                val seconds = dto.number("sleepTimeSeconds")?.takeIf { it > 0 }
                    ?: summary.number("sleepingSeconds")?.takeIf { it > 0 }
                    ?: old.sleepSeconds?.takeIf { it > 0 }
                val sleepSecondsRaw = dto.decimal("sleepTimeSeconds")?.takeIf { it > 0.0 }
                    ?: summary.decimal("sleepingSeconds")?.takeIf { it > 0.0 }
                    ?: old.sleepSeconds?.takeIf { it > 0 }?.toDouble()
                val battery = summary.number("bodyBatteryMostRecentValue") ?: summary.number("bodyBatteryHighestValue")
                val incomingStress = summary.number("averageStressLevel")
                val nightly = hrv.obj("hrvSummary") ?: hrv
                val hrvMs = nightly.number("lastNightAvg") ?: nightly.number("lastNight")
                    ?: dto.number("avgOvernightHrv") ?: old.hrvMs
                val incomingHrvStatus = when (nightly.get("status")?.takeIf { it.isJsonPrimitive }?.asString) {
                    "BALANCED" -> 1.0
                    "UNBALANCED" -> 0.6
                    "LOW", "POOR" -> 0.25
                    else -> null
                }
                val incomingSleep = dto.obj("sleepScores")?.obj("overall")?.decimal("value")?.takeIf { it > 0.0 }?.div(100.0)
                    ?: sleepSecondsRaw?.let { (it / 28800.0).coerceAtMost(1.0) }
                val authoritativeWakeBattery = (summary.decimal("bodyBatteryAtWakeTime")
                    ?: summary.decimal("bodyBatteryHighestValue"))?.div(100.0)
                val fallbackWakeBattery = summary.decimal("bodyBatteryMostRecentValue")?.div(100.0)
                val incomingStressScore = summary.decimal("averageStressLevel")
                    ?.let { (1.0 - it / 100.0).coerceIn(0.0, 1.0) }

                val mergedSleep = if (onlyBackfillReadiness) {
                    when {
                        incomingSleep != null && (cached.sleep == null || incomingSleep > cached.sleep) -> incomingSleep
                        else -> cached.sleep ?: incomingSleep
                    }
                } else {
                    incomingSleep ?: cached.sleep
                }
                val mergedWakeBattery = if (onlyBackfillReadiness) {
                    authoritativeWakeBattery?.let { maxOf(it, cached.wakeBattery ?: 0.0) }
                        ?: cached.wakeBattery ?: fallbackWakeBattery
                } else {
                    authoritativeWakeBattery ?: fallbackWakeBattery ?: cached.wakeBattery
                }
                val mergedStress = if (onlyBackfillReadiness) cached.stress ?: incomingStressScore else incomingStressScore ?: cached.stress
                val mergedHrvStatus = incomingHrvStatus ?: cached.hrvStatus

                val newScoringSignal = old.readinessScoreNormalized <= 0.0 ||
                    (mergedSleep != null && (cached.sleep == null || mergedSleep > cached.sleep)) ||
                    (mergedWakeBattery != null && (cached.wakeBattery == null || (authoritativeWakeBattery != null && mergedWakeBattery > cached.wakeBattery))) ||
                    (cached.stress == null && mergedStress != null) ||
                    (cached.hrvStatus == null && mergedHrvStatus != null)
                val shouldUpdateReadiness = full && (!onlyBackfillReadiness || newScoringSignal)
                if (full) {
                    updatedSignals = MorningSignals(
                        date = date.toString(),
                        sleep = mergedSleep,
                        wakeBattery = authoritativeWakeBattery?.let { maxOf(it, cached.wakeBattery ?: 0.0) } ?: cached.wakeBattery,
                        stress = mergedStress,
                        hrvStatus = mergedHrvStatus,
                        backfillAttempts = if (onlyBackfillReadiness) cached.backfillAttempts + 1 else cached.backfillAttempts
                    )
                }
                // Estimate from available morning signals only. Missing readings have no weight.
                val readiness = if (!shouldUpdateReadiness) null else listOfNotNull(
                    mergedSleep,
                    mergedWakeBattery,
                    mergedStress,
                    mergedHrvStatus
                ).takeIf { it.isNotEmpty() }?.average()?.coerceIn(0.0, 1.0)?.times(CAP)
                val moderate = summary.number("moderateIntensityMinutes")
                val vigorous = summary.number("vigorousIntensityMinutes")
                old.copy(readinessScoreNormalized = readiness ?: old.readinessScoreNormalized,
                    steps = steps, sleepSeconds = seconds, hrvMs = hrvMs,
                    restingHr = summary.number("restingHeartRate") ?: heart.number("restingHeartRate") ?: old.restingHr,
                    bodyBattery = battery ?: old.bodyBattery, stress = incomingStress ?: old.stress,
                    intensityMinutes = summary.number("intensityMinutes") ?: if (moderate == null && vigorous == null)
                        old.intensityMinutes else (moderate ?: 0) + 2 * (vigorous ?: 0),
                    lastSyncMs = now(), lastMovementMs = if (steps > old.steps) now() else old.lastMovementMs)
            }
            if (full) writeMorning(updatedSignals)
        }
    }
}

private fun JsonObject.decimal(key: String) = get(key)?.takeIf { it.isJsonPrimitive }
    ?.asString?.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 }

private fun JsonObject.number(key: String) = decimal(key)
    ?.takeIf { it <= Int.MAX_VALUE.toDouble() }?.roundToInt()
private fun JsonObject.obj(key: String) = get(key)?.takeIf { it.isJsonObject }?.asJsonObject
