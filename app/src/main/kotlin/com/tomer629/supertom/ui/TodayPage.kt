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

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.*
import kotlin.math.*

@Composable
fun TodayPage(screen: Screen, data: Today, openBreaks: () -> Unit) {
    val day = data.day
    val season = data.season
    val tint = when (day.readinessTier) { Tier.GREEN -> Mint; Tier.YELLOW -> Amber; Tier.RED -> Red }
    val connected = screen.configured && data.lastSync != null && !screen.app.status.getBoolean("offline", false)
    val values = listOf(day.compA, day.compB, day.compC, day.compD)
    val labels = listOf("READY", "BREAKS", "WORKOUT", "FLOOR")
    val colors = listOf(tint, Cyan, Amber, Mint)
    val count = "${data.breaks}/${season.dailyDeskBreakTarget}"
    fun rest() = screen.runTask {
        screen.home.refresh { it.copy(isRestDay = !it.restDayTargetMet, restDayTargetMet = !it.restDayTargetMet) }
    }
    fun scoreOptions() = screen.options(
        "Full point breakdown" to {
            val base = values.sumOf { it ?: 0.0 } / 6 * 100
            val bonus = (day.dayScore ?: base) - base
            screen.note = "Day Score  •  ${day.dayScore.fmt()}" to labels.indices.joinToString("\n\n") {
                "${labels[it]}   ${values[it].fmt(3)} / 2.375    +${(values[it]?.times(100.0/6)).fmt()} pts"
            } + if (bonus > 0) "\n\nBREAK & CARDIO BONUS   +${bonus.fmt()} pts" else ""
        },
        "Sync Garmin" to { screen.sync() },
        (if (day.restDayTargetMet) "Clear rest day" else "Rest day target met") to { rest() }
    )
    fun actionOptions() = screen.options(
        "Switch A/B workout" to { screen.runTask { screen.home.rotate() } },
        "Start 5-Min Starter Sprint" to { screen.start(true) },
        "Skip desk break" to { screen.logBreak(BreakStatus.SKIPPED) }
    )
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compact = maxHeight < 620.dp
        val short = maxHeight < 430.dp
        val dense = maxHeight < 510.dp
        val small = maxHeight < 360.dp || androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.3f
        val narrow = maxWidth < 320.dp
        // Preserve space for the workout actions when text or controls grow taller.
        val layout = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).heightIn(min = maxHeight)
        Column(layout, verticalArrangement = Arrangement.spacedBy(if (dense) 3.dp else if (compact) 5.dp else 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Title(data.settings.displayName, Modifier.weight(1f))
                if (screen.release != null) Label("↑ NEW", Mint, Modifier.clickable { screen.modal = "update" }.padding(4.dp))
                Label(season.name.uppercase(), Muted, Modifier.background(Track, Shape).padding(8.dp, 5.dp))
                IconButton({ screen.sync() }, enabled = !screen.syncing) {
                    Icon(Icons.Default.Refresh, "Sync Garmin", tint = Cyan)
                }
            }
            Row(Modifier.fillMaxWidth().background(tint.copy(.08f), Shape).clickable { screen.modal = "garmin" }
                .padding(10.dp, 6.dp), verticalAlignment = Alignment.CenterVertically) {
                val status = when {
                    screen.syncing -> "Syncing…"
                    !screen.configured -> "Connect Garmin"
                    connected -> "●  Garmin synced"
                    else -> "Garmin offline"
                }
                Label(status, if (connected) Mint else Cyan, Modifier.weight(1f))
                Column(horizontalAlignment = Alignment.End) {
                    Label("READINESS   ${day.readinessTier}", tint)
                    Label("HRV ${day.hrvMs ?: "—"} ms   •   Sleep ${day.sleepSeconds?.div(3600.0).fmt()} h")
                    if (!short && (day.bodyBattery != null || day.stress != null || day.restingHr != null)) {
                        Label("BB ${day.bodyBattery ?: "—"}   •   Stress ${day.stress ?: "—"}   •   RHR ${day.restingHr ?: "—"}")
                    }
                }
            }
            Row(Modifier.fillMaxWidth().clip(Shape).background(Cyan.copy(.10f))
                .border(1.dp, Cyan.copy(.65f), Shape)
                .combinedClickable(onClick = openBreaks, onLongClick = {
                    screen.options(
                        "Choose a desk break" to openBreaks,
                        "Log completed break" to { screen.logBreak(BreakStatus.COMPLETED) },
                        "Skip desk break" to { screen.logBreak(BreakStatus.SKIPPED) }
                    )
                }).padding(horizontal = 12.dp, vertical = if (dense) 4.dp else 9.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Label("DESK BREAKS   $count", Cyan)
                    Label("${day.steps} / ${season.dailyStepFloor} steps")
                }
                Button(openBreaks, contentPadding = PaddingValues(10.dp, 4.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Cyan)) { Text("Start a Desk Break") }
            }
            if (short && !small) {
                Row(Modifier.fillMaxWidth().semantics { contentDescription = "Day Score" }
                    .combinedClickable(onClick = { scoreOptions() }, onLongClick = { scoreOptions() })
                    .padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Label(if ((day.dayScore ?: 0.0) >= 100) "DAILY WIN" else "DAY SCORE", Cyan, Modifier.weight(1f))
                    Title((day.dayScore ?: 0.0).fmt() + " / 158.3", size = 16)
                }
            } else {
                val hero = if (small) Modifier.height(190.dp) else Modifier.weight(1f)
                ScoreRing(day.dayScore ?: 0.0, hero.fillMaxWidth().combinedClickable(
                    onClick = { scoreOptions() }, onLongClick = { scoreOptions() }))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                for (i in labels.indices) {
                    val color = colors[i]
                    Column(Modifier.weight(1f).background(color.copy(.07f), RoundedCornerShape(10.dp))
                        .border(1.dp, color.copy(.55f), RoundedCornerShape(10.dp)).padding(6.dp)) {
                    Text("[${'A' + i}] ${labels[i]}", fontSize = if (narrow) 8.sp else 9.sp, lineHeight = 12.sp,
                            maxLines = 1, color = color, fontWeight = FontWeight.Bold)
                        Title(values[i].fmt(if (values[i] == CAP) 3 else 2), size = if (narrow) 16 else 18)
                        Text("/ 2.375" + if (i == 1) "  $count" else "", fontSize = if (narrow) 8.sp else 10.sp,
                            lineHeight = 13.sp, color = Muted, maxLines = 1)
                    }
                }
            }
            Panel(Modifier.combinedClickable(onClick = { actionOptions() }, onLongClick = { actionOptions() }), Mint, dense) {
                if (data.due) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Label("DESK BREAK DUE", Mint, Modifier.weight(1f))
                        TextButton({ screen.logBreak(BreakStatus.SNOOZED) }, Modifier.height(if (dense) 32.dp else 48.dp), contentPadding = PaddingValues(2.dp)) { Text("Snooze 30m") }
                    }
                }
                if (!dense && !data.due) Label("NEXT ACTION    /    WORKOUT ${data.template.slot}", Mint)
                Title((if (dense) "Workout ${data.template.slot} • " else "") + data.template.name, size = if (dense) 14 else 17)
                if (!dense || !data.due) Text(data.preview.joinToString("  •  ") { it.exercise.name.replace(" (Dumbbell)", "") },
                    fontSize = 12.sp, color = Muted, lineHeight = 15.sp, maxLines = if (dense) 1 else if (compact) 2 else 3,
                    overflow = TextOverflow.Ellipsis)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button({ screen.start() }, Modifier.weight(1.25f), contentPadding = PaddingValues(4.dp)) {
                        Text("Start Free-Form", maxLines = 1)
                    }
                    OutlinedButton({ screen.toast("Coming in Milestone 3") }, Modifier.weight(1f),
                        contentPadding = PaddingValues(4.dp)) { Text("Voice Mode", maxLines = 1) }
                }
            }
        }
    }
}

@Composable
private fun ScoreRing(score: Double, modifier: Modifier) {
    BoxWithConstraints(modifier.semantics { contentDescription = "Day Score" }, contentAlignment = Alignment.Center) {
        val side = minOf(maxHeight, maxWidth, 315.dp)
        val win = score >= 100
        Canvas(Modifier.size(side)) {
            val w = size.minDimension * .055f
            val radius = size.minDimension * .42f
            val top = center - Offset(radius, radius)
            val arcSize = Size(radius*2, radius*2)
            val stroke = Stroke(w, cap = StrokeCap.Round)
            drawCircle(Track, radius, style = stroke)
            if (score > 0) drawArc(Brush.sweepGradient(listOf(Mint, Cyan, Mint)), -90f,
                (score / PERFECT * 360).toFloat(), false, top, arcSize, style = stroke)
            val theta = (100 / PERFECT * 2 - .5) * PI
            val dir = Offset(cos(theta).toFloat(), sin(theta).toFloat())
            drawLine(Color.White, center + dir * (radius - w), center + dir * (radius + w), 3.dp.toPx())
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            val scale = side.value
            Text(score.fmt(), fontSize = (scale * .205f).sp, lineHeight = (scale * .22f).sp,
                fontWeight = FontWeight.Black, color = if (win) Mint else Color.White)
            Text("/ 158.3", fontSize = (scale * .078f).sp, lineHeight = (scale * .09f).sp, color = Muted)
            Text(if (win) "DAILY WIN" else "DAY SCORE", fontSize = (scale * .05f).sp,
                lineHeight = (scale * .075f).sp, fontWeight = FontWeight.Bold, color = Cyan)
        }
        Label("100.0 WIN", Color.White, Modifier.align(Alignment.Center)
            .offset(x = -side * .40f, y = side * .37f).background(Base.copy(.86f), Shape).padding(3.dp))
    }
}
