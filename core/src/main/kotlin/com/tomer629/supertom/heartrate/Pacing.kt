package com.tomer629.supertom.heartrate

fun parseHeartRate(bytes: ByteArray): Int? {
    if (bytes.size < 2) return null
    val low = bytes[1].toInt() and 255
    if (bytes[0].toInt() and 1 == 0) return low
    val high = bytes.getOrNull(2)?.toInt()?.and(255) ?: return null
    return low + high * 256
}

fun stale(now: Long, lastPacket: Long) = now - lastPacket >= 10_000

enum class Phase { IDLE, LIFTING, RECOVERING, SHOT_CLOCK, OVERRUN, PAUSED }

// Advance using elapsed realtime deltas. Immutable snapshots also support voice undo.
data class ShotClockEngine(
    private val active: Phase = Phase.IDLE,
    private val ms: Long = 0,
    private val below: Long? = null,
    private val banked: Int = 0,
    val paused: Boolean = false
) {
    val phase get() = if (paused) Phase.PAUSED else active
    val warning get() = phase == Phase.SHOT_CLOCK && ms >= 25_000
    val seconds get() = (ms / 1000).toInt()
    val overrun get() = if (active == Phase.OVERRUN) seconds else banked
    fun startSet() = ShotClockEngine(Phase.LIFTING, banked = overrun, paused = paused)
    fun complete() = ShotClockEngine(Phase.RECOVERING, paused = paused)

    fun advance(delta: Long, bpm: Int?, target: Int, fallback: Int): ShotClockEngine {
        require(delta >= 0 && fallback > 0)
        if (paused) return this
        val elapsed = ms + delta
        val shot = when (active) {
            Phase.RECOVERING -> {
                val low = if (bpm != null && bpm <= target) below?.plus(delta) ?: 0L else null
                val extra = if (bpm == null) elapsed - fallback * 1000L else (low ?: 0) - 3000
                if (extra < 0) return copy(ms = elapsed, below = low)
                extra
            }
            Phase.SHOT_CLOCK -> elapsed
            Phase.OVERRUN -> return copy(ms = elapsed)
            else -> return this
        }
        return if (shot >= 30_000) ShotClockEngine(Phase.OVERRUN, shot - 30_000)
        else ShotClockEngine(Phase.SHOT_CLOCK, shot)
    }
}
