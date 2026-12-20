package com.tomer629.supertom.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.tomer629.supertom.data.local.*
import com.tomer629.supertom.data.repository.*
import com.tomer629.supertom.model.*
import com.tomer629.supertom.scoring.*
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.*

private data class MetricCardData(
    val title: String,
    val value: String,
    val badge: String,
    val badgeColor: Color,
    val subtext: String?,
    val meaning: String,
    val ranges: String,
    val baselineNote: String?
)

private fun buildMetrics(data: Today): List<MetricCardData> {
    val day = data.day
    val base = data.baselines
    val sleepHours = day.sleepSeconds?.div(3600.0)
    val sleepBadge = when {
        sleepHours == null -> "No data" to Muted
        sleepHours >= 7.0 -> "Good" to Mint
        sleepHours >= 6.0 -> "Fair" to Amber
        else -> "Low" to Red
    }
    val sleepDelta = if (sleepHours != null && base.sleepHours != null) {
        val d = sleepHours - base.sleepHours
        val sign = if (d >= 0) "+" else ""
        "${sign}${d.fmt()}h vs 7d"
    } else null

    val hrv = day.hrvMs
    val hrvBadge = when {
        hrv == null -> "No data" to Muted
        base.hrvMs != null && base.hrvMs > 0 -> when {
            hrv >= base.hrvMs * 0.95 -> "Balanced" to Mint
            hrv >= base.hrvMs * 0.85 -> "Fair" to Amber
            else -> "Low" to Red
        }
        hrv >= 50 -> "Good" to Mint
        hrv >= 35 -> "Fair" to Amber
        else -> "Low" to Red
    }
    val hrvDelta = if (hrv != null && base.hrvMs != null) {
        val d = (hrv - base.hrvMs).roundToInt()
        val sign = if (d >= 0) "+" else ""
        "${sign}$d vs 7d"
    } else null

    val bb = day.bodyBattery
    val bbBadge = when {
        bb == null -> "No data" to Muted
        bb >= 75 -> "High" to Mint
        bb >= 45 -> "Fair" to Amber
        else -> "Low" to Red
    }
    val bbDelta = if (bb != null && base.bodyBattery != null) {
        val d = (bb - base.bodyBattery).roundToInt()
        val sign = if (d >= 0) "+" else ""
        "${sign}$d vs 7d"
    } else null

    val stress = day.stress
    val stressBadge = when {
        stress == null -> "No data" to Muted
        stress <= 25 -> "Rest" to Cyan
        stress <= 50 -> "Low" to Mint
        stress <= 75 -> "Med" to Amber
        else -> "High" to Red
    }
    val stressDelta = if (stress != null && base.stress != null) {
        val d = (stress - base.stress).roundToInt()
        val sign = if (d >= 0) "+" else ""
        "${sign}$d vs 7d"
    } else null

    val rhr = day.restingHr
    val rhrBadge = when {
        rhr == null -> "No data" to Muted
        base.restingHr != null -> when {
            rhr <= base.restingHr + 2.0 -> "Good" to Mint
            rhr <= base.restingHr + 5.0 -> "Elevated" to Amber
            else -> "High" to Red
        }
        rhr <= 65 -> "Good" to Mint
        rhr <= 75 -> "Fair" to Amber
        else -> "High" to Red
    }
    val rhrDelta = if (rhr != null && base.restingHr != null) {
        val d = (rhr - base.restingHr).roundToInt()
        val sign = if (d >= 0) "+" else ""
        "${sign}$d vs 7d"
    } else null

    val intensityMin = day.intensityMinutes
    val intensityBadge = when {
        intensityMin >= 30 -> "Active" to Mint
        intensityMin >= 10 -> "Building" to Cyan
        else -> "Light" to Muted
    }

    return listOf(
        MetricCardData(
            title = "Sleep",
            value = sleepHours?.let { "${it.fmt()}h" } ?: "—",
            badge = sleepBadge.first,
            badgeColor = sleepBadge.second,
            subtext = sleepDelta,
            meaning = "Total time asleep last night. Consistent 7+ hour nights support strength, recovery, and readiness.",
            ranges = "Good: 7.0+ h  •  Fair: 6.0-6.9 h  •  Low: < 6.0 h",
            baselineNote = base.sleepHours?.let { "7-day average: ${it.fmt()} h" }
        ),
        MetricCardData(
            title = "HRV",
            value = hrv?.let { "$it ms" } ?: "—",
            badge = hrvBadge.first,
            badgeColor = hrvBadge.second,
            subtext = hrvDelta,
            meaning = "Heart Rate Variability tracks autonomic recovery. Higher than your personal baseline means you're recovered and ready to push.",
            ranges = "Balanced: within 5% of 7d avg or above  •  Fair: -5% to -15%  •  Low: > 15% below avg",
            baselineNote = base.hrvMs?.let { "7-day average: ${it.roundToInt()} ms" }
        ),
        MetricCardData(
            title = "Body Battery",
            value = bb?.toString() ?: "—",
            badge = bbBadge.first,
            badgeColor = bbBadge.second,
            subtext = bbDelta,
            meaning = "Garmin's 0-100 energy reserve estimate built from sleep, HRV, stress, and daily activity.",
            ranges = "High: 75-100  •  Fair: 45-74  •  Low: < 45",
            baselineNote = base.bodyBattery?.let { "7-day average: ${it.roundToInt()}" }
        ),
        MetricCardData(
            title = "Stress",
            value = stress?.toString() ?: "—",
            badge = stressBadge.first,
            badgeColor = stressBadge.second,
            subtext = stressDelta,
            meaning = "Garmin's 0-100 average physiological stress for the day. Lower numbers mean calmer recovery.",
            ranges = "Rest: 0-25  •  Low: 26-50  •  Medium: 51-75  •  High: 76-100",
            baselineNote = base.stress?.let { "7-day average: ${it.roundToInt()}" }
        ),
        MetricCardData(
            title = "Resting HR",
            value = rhr?.let { "$it bpm" } ?: "—",
            badge = rhrBadge.first,
            badgeColor = rhrBadge.second,
            subtext = rhrDelta,
            meaning = "Your lowest sustained resting heart rate. A lower trend shows fitness; a jump of 3-5+ bpm can signal fatigue or illness.",
            ranges = "Good: <= 7d avg +2 bpm  •  Elevated: +3 to +5 bpm  •  High: > +5 bpm",
            baselineNote = base.restingHr?.let { "7-day average: ${it.fmt()} bpm" }
        ),
        MetricCardData(
            title = "Intensity",
            value = "${intensityMin}m",
            badge = intensityBadge.first,
            badgeColor = intensityBadge.second,
            subtext = "${data.weekly.intensityMinutes}/${data.weekly.intensityTarget}m wk",
            meaning = "Garmin Intensity Minutes count moderate cardio 1x and vigorous cardio 2x. Fuels both Training Volume and Intensity pillars.",
            ranges = "Active: 30+ min/day  •  Building: 10-29 min  •  Weekly target: 150 min",
            baselineNote = "This week: ${data.weekly.intensityMinutes} / ${data.weekly.intensityTarget} min"
        )
    )
}

@Composable
fun TodayPage(screen: Screen, data: Today, openWorkout: () -> Unit, openBreaks: () -> Unit) {
    val day = data.day
    val season = data.season
    val tint = when (day.readinessTier) { Tier.GREEN -> Mint; Tier.YELLOW -> Amber; Tier.RED -> Red }
    val connected = screen.configured && data.lastSync != null && !screen.app.status.getBoolean("offline", false)
    val count = "${data.breaks}/${season.dailyDeskBreakTarget}"
    val volume = day.compA ?: 0.0
    val intensity = day.compB ?: 0.0
    val movement = day.compC ?: 0.0
    val recovery = day.compD ?: 0.0
    val score = day.dayScore ?: 0.0
    val pillars = listOf(
        Triple("Volume", volume to VOLUME_MAX, Mint),
        Triple("Intensity", intensity to INTENSITY_MAX, Cyan),
        Triple("Movement", movement to MOVEMENT_MAX, Amber),
        Triple("Recovery", recovery to RECOVERY_MAX, Mint)
    )
    val metrics = remember(day, data.baselines, data.weekly.intensityMinutes) { buildMetrics(data) }
    var inspectedMetric by remember { mutableStateOf<MetricCardData?>(null) }
    var showReadinessInfo by remember { mutableStateOf(false) }

    fun rest() = screen.runTask {
        screen.home.refresh { it.copy(isRestDay = !it.restDayTargetMet, restDayTargetMet = !it.restDayTargetMet) }
    }

    fun scoreOptions() = screen.options(
        "Full point breakdown" to {
            val baseSum = volume + intensity + movement + recovery
            val bonus = (score - baseSum).coerceAtLeast(0.0)
            val lines = listOf(
                "Training Volume (45%)   ${volume.fmt()} / ${VOLUME_MAX.fmt()} pts",
                "Intensity & Quality (20%)   ${intensity.fmt()} / ${INTENSITY_MAX.fmt()} pts",
                "Daily Movement (20%)   ${movement.fmt()} / ${MOVEMENT_MAX.fmt()} pts",
                "Recovery (15%)   ${recovery.fmt()} / ${RECOVERY_MAX.fmt()} pts"
            ) + if (bonus > 0.05) listOf("Extra Break Bonus   +${bonus.fmt()} pts") else emptyList()
            screen.note = "Day Score  •  ${score.fmt()} / 158.3" to lines.joinToString("\n\n")
        },
        "Sync Garmin" to { screen.sync() },
        (if (day.restDayTargetMet) "Clear rest day" else "Rest day target met") to { rest() }
    )

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 6.dp, bottom = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Header row
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Title(data.settings.displayName, Modifier.weight(1f), size = 19)
            if (screen.release != null) {
                Label("↑ NEW", Mint, Modifier.clickable { screen.modal = "update" }.padding(4.dp))
            }
            Text(
                season.name.uppercase(),
                color = Muted,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                modifier = Modifier.background(Track, RoundedCornerShape(10.dp)).padding(8.dp, 4.dp)
            )
            IconButton({ screen.sync() }, Modifier.size(34.dp), enabled = !screen.syncing) {
                Icon(Icons.Default.Refresh, "Sync Garmin", tint = Cyan, modifier = Modifier.size(20.dp))
            }
        }

        // Top Readings 3x2 Grid
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val garminLabel = when {
                screen.syncing -> "Syncing…"
                !screen.configured -> "Connect Garmin"
                connected -> "● Garmin synced"
                else -> "Garmin offline"
            }
            val garminColor = when {
                connected -> Mint
                !screen.configured -> Cyan
                else -> Amber
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier.weight(1f).clip(RoundedCornerShape(8.dp))
                        .clickable { showReadinessInfo = true }.padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Label("READINESS  ·  ${day.readinessTier}", tint)
                    Label("ⓘ", Muted)
                }
                Text(
                    garminLabel,
                    color = garminColor,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(garminColor.copy(.12f))
                        .clickable { screen.modal = "garmin" }.padding(8.dp, 3.dp)
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                metrics.take(3).forEach { metric ->
                    BiometricTile(metric, Modifier.weight(1f)) { inspectedMetric = metric }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                metrics.drop(3).forEach { metric ->
                    BiometricTile(metric, Modifier.weight(1f)) { inspectedMetric = metric }
                }
            }
        }

        // Day Score Hero Card (Ring + 4 Readable Pillar Bars)
        Panel(
            Modifier.semantics { contentDescription = "Day Score" }.combinedClickable(
                onClick = { scoreOptions() },
                onLongClick = { scoreOptions() }
            ),
            accent = if (score >= 100.0) Mint.copy(.75f) else Track
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                CompactScoreRing(score, Modifier.size(116.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    pillars.forEach { (name, pair, color) ->
                        val (earned, maxPts) = pair
                        val fraction = if (maxPts > 0.0) (earned / maxPts).coerceIn(0.0, 1.0).toFloat() else 0f
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(name, Modifier.weight(1f), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                Text("${earned.fmt()} / ${maxPts.fmt()}", color = Muted, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                            }
                            Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(4.dp)).background(Track)) {
                                Box(Modifier.fillMaxHeight().fillMaxWidth(fraction).clip(RoundedCornerShape(4.dp)).background(color))
                            }
                        }
                    }
                }
            }
        }

        // Compact Action Buttons Row
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = openWorkout,
                modifier = Modifier.weight(1f).height(46.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Icon(Icons.Default.PlayArrow, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("Start Workout", fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Box(
                Modifier.weight(1f).height(46.dp).clip(RoundedCornerShape(24.dp))
                    .background(Cyan.copy(.12f))
                    .border(1.dp, Cyan.copy(.7f), RoundedCornerShape(24.dp))
                    .combinedClickable(
                        onClick = openBreaks,
                        onLongClick = {
                            screen.options(
                                "Choose a desk break" to openBreaks,
                                "Log completed break" to { screen.logBreak(BreakStatus.COMPLETED) },
                                "Skip desk break" to { screen.logBreak(BreakStatus.SKIPPED) }
                            )
                        }
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text("Desk Break ($count)", color = Cyan, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1)
            }
        }

        if (data.due) {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Mint.copy(.10f))
                    .border(1.dp, Mint.copy(.5f), RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Label("DESK BREAK DUE", Mint, Modifier.weight(1f))
                TextButton({ screen.logBreak(BreakStatus.SNOOZED) }, Modifier.height(34.dp), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
                    Text("Snooze 30m", fontSize = 12.sp)
                }
            }
        }

        // THIS WEEK Stats Card
        WeeklyStatsCard(data.weekly, day.steps)

        // 7-DAY SCORE TREND Card
        ScoreTrendCard(data.trend)
    }

    inspectedMetric?.let { metric ->
        DialogCard("${metric.title}  •  ${metric.value}", { inspectedMetric = null }) {
            Label(metric.badge.uppercase(), metric.badgeColor)
            metric.baselineNote?.let { Label(it, Cyan) }
            Text(metric.meaning, color = Color.White, fontSize = 14.sp)
            Label(metric.ranges, Muted)
        }
    }

    if (showReadinessInfo) {
        val pct = (day.readinessScoreNormalized / CAP * 100.0).coerceIn(0.0, 100.0).roundToInt()
        val hasMorningSignals = day.sleepSeconds != null || day.hrvMs != null ||
            day.bodyBattery != null || day.stress != null || day.readinessScoreNormalized > 0.0
        val guidance = when {
            !hasMorningSignals -> "No morning Garmin signals synced yet. Tap the refresh icon after your watch syncs to Garmin Connect."
            day.readinessTier == Tier.GREEN -> "Well recovered: great day to push for overload and PRs."
            day.readinessTier == Tier.YELLOW -> "Moderate recovery: train normally and watch pacing."
            else -> "Low recovery: prioritize lighter work, mobility, or active recovery today."
        }
        DialogCard("Readiness  •  ${day.readinessTier} ($pct%)", { showReadinessInfo = false }) {
            Label("RECOVERY PILLAR   ${recovery.fmt()} / ${RECOVERY_MAX.fmt()} pts", tint)
            Text(guidance, color = Color.White, fontSize = 14.sp)
            Label("Estimated from available morning signals: Sleep, morning peak Body Battery, daily Stress, and HRV status.", Muted)
            Label("GREEN: 84%+  •  YELLOW: 51-83%  •  RED: < 51%", Muted)
        }
    }
}

@Composable
private fun BiometricTile(metric: MetricCardData, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(
        modifier.clip(RoundedCornerShape(12.dp)).background(Tile)
            .border(1.dp, Track, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Text(metric.title, color = Muted, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(metric.value, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                metric.badge,
                color = metric.badgeColor,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(metric.badgeColor.copy(.14f)).padding(horizontal = 5.dp, vertical = 1.dp),
                maxLines = 1
            )
        }
        Text(
            metric.subtext ?: " ",
            color = Muted,
            fontSize = 10.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun CompactScoreRing(score: Double, modifier: Modifier) {
    val win = score >= 100.0
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.minDimension * .085f
            val radius = size.minDimension * .43f
            val top = center - Offset(radius, radius)
            val arcSize = Size(radius * 2, radius * 2)
            val stroke = Stroke(w, cap = StrokeCap.Round)
            drawCircle(Track, radius, style = stroke)
            if (score > 0) {
                drawArc(
                    Brush.sweepGradient(listOf(Mint, Cyan, Mint)),
                    -90f,
                    (score / PERFECT * 360).toFloat(),
                    false,
                    top,
                    arcSize,
                    style = stroke
                )
            }
            val theta = (100.0 / PERFECT * 2 - .5) * PI
            val dir = Offset(cos(theta).toFloat(), sin(theta).toFloat())
            drawLine(Color.White, center + dir * (radius - w * .85f), center + dir * (radius + w * .85f), 2.5.dp.toPx())
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(score.fmt(), fontSize = 24.sp, lineHeight = 26.sp, fontWeight = FontWeight.Black, color = if (win) Mint else Color.White)
            Text("/ 158.3", fontSize = 11.sp, lineHeight = 13.sp, color = Muted)
            Text(if (win) "DAILY WIN" else "DAY SCORE", fontSize = 9.sp, lineHeight = 12.sp, fontWeight = FontWeight.Bold, color = if (win) Mint else Cyan)
        }
    }
}

@Composable
private fun WeeklyStatsCard(weekly: WeeklyStats, stepsToday: Int) {
    val formattedSteps = remember(stepsToday) { NumberFormat.getIntegerInstance(Locale.US).format(stepsToday) }
    Panel {
        Label("THIS WEEK", Muted)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatColumn("Lifts", "${weekly.lifts}", "/ ${weekly.liftingFloor}", Mint, Modifier.weight(1f))
            StatColumn("Intensity", "${weekly.intensityMinutes}", "/ ${weekly.intensityTarget}m", Cyan, Modifier.weight(1f))
            StatColumn("Sets", "${weekly.sets}", if (weekly.prs > 0) "· ${weekly.prs} PR" else "logged", Color.White, Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                weekly.days.forEach { dot ->
                    val dotColor = when (dot.status) {
                        DayActivity.LIFT -> Mint
                        DayActivity.ACTIVE -> Cyan
                        DayActivity.NONE -> Track
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Box(
                            Modifier.size(10.dp).clip(CircleShape).background(dotColor)
                                .then(if (dot.isToday) Modifier.border(1.5.dp, Color.White, CircleShape) else Modifier)
                        )
                        Text(dot.label, color = if (dot.isToday) Color.White else Muted, fontSize = 10.sp, fontWeight = if (dot.isToday) FontWeight.Bold else FontWeight.Normal)
                    }
                }
            }
            Text("Steps today: $formattedSteps", color = Muted.copy(.85f), fontSize = 11.sp)
        }
    }
}

@Composable
private fun StatColumn(label: String, main: String, suffix: String, accent: Color, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, color = Muted, fontSize = 11.sp)
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(main, color = accent, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
            Text(suffix, color = Muted, fontSize = 11.sp, modifier = Modifier.padding(bottom = 2.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun ScoreTrendCard(trend: ScoreTrend) {
    Panel {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Label("7-DAY SCORE TREND", Muted)
                Text(
                    trend.average?.let { "${it.fmt()} avg" } ?: "No scored days yet",
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            if (trend.streak > 0) {
                Label(
                    "${trend.streak}-day streak",
                    Mint,
                    Modifier.clip(RoundedCornerShape(10.dp)).background(Mint.copy(.14f)).padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }
        val points = trend.points
        if (points.isNotEmpty()) {
            Box(Modifier.fillMaxWidth().height(72.dp)) {
                val winFraction = (100.0 / PERFECT).toFloat()
                Canvas(Modifier.fillMaxSize()) {
                    val yWin = size.height * (1f - winFraction)
                    drawLine(
                        color = Muted.copy(.45f),
                        start = Offset(0f, yWin),
                        end = Offset(size.width, yWin),
                        strokeWidth = 1.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f)
                    )
                }
                Row(
                    Modifier.fillMaxSize().padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Bottom
                ) {
                    points.forEach { pt ->
                        val frac = ((pt.score ?: 0.0) / PERFECT).coerceIn(0.0, 1.0).toFloat()
                        val barColor = when {
                            pt.score == null -> Track
                            pt.score >= 100.0 -> Mint
                            else -> Cyan
                        }
                        Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.BottomCenter) {
                            Box(
                                Modifier.fillMaxWidth(.65f)
                                    .fillMaxHeight(maxOf(0.08f, frac))
                                    .clip(RoundedCornerShape(topStart = 5.dp, topEnd = 5.dp))
                                    .background(if (pt.isToday) barColor else barColor.copy(.78f))
                            )
                        }
                    }
                }
                Text(
                    "100 WIN",
                    color = Muted,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.align(Alignment.TopEnd).padding(top = 14.dp)
                )
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                points.forEach { pt ->
                    Text(
                        pt.label,
                        Modifier.weight(1f),
                        color = if (pt.isToday) Color.White else Muted,
                        fontSize = 10.sp,
                        fontWeight = if (pt.isToday) FontWeight.Bold else FontWeight.Normal,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                }
            }
        }
    }
}
