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
fun TodayPage(screen: Screen, data: Today) {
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
            screen.note = "Day Score  •  ${day.dayScore.fmt()}" to labels.indices.joinToString("\n\n") {
                "${labels[it]}   ${values[it].fmt(3)} / 2.375    +${(values[it]?.times(100.0/6)).fmt()} pts"
            }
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
        val dense = maxHeight < 510.dp
        val small = maxHeight < 360.dp || androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.3f
        val narrow = maxWidth < 320.dp
        val layout = if (small) Modifier.verticalScroll(rememberScrollState()) else Modifier
        Column(layout.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(if (dense) 3.dp else if (compact) 5.dp else 10.dp)) {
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
                }
            }
            val hero = if (small) Modifier.height(190.dp) else Modifier.weight(1f)
            ScoreRing(day.dayScore ?: 0.0, hero.fillMaxWidth().combinedClickable(
                onClick = { scoreOptions() }, onLongClick = { scoreOptions() }))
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
                    var started by rememberSaveable { mutableStateOf(false) }
                    if (!dense) Label("NEXT ACTION    /    DESK BREAK", Mint)
                    Title("20 Band Pullaparts")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button({
                            if (started) screen.logBreak(BreakStatus.COMPLETED) else started = true
                        }, Modifier.weight(1f)) { Text(if (started) "Done" else "Start") }
                        OutlinedButton({ screen.logBreak(BreakStatus.SNOOZED) }, Modifier.weight(1f)) { Text("Snooze 30m") }
                    }
                } else {
                    if (!dense) Label("NEXT ACTION    /    WORKOUT ${data.template.slot}", Mint)
                    Title((if (dense) "Workout ${data.template.slot} • " else "") + data.template.name, size = if (dense) 14 else 17)
                    Text(data.preview.joinToString("  •  ") { it.exercise.name.replace(" (Dumbbell)", "") },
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
            Row(Modifier.fillMaxWidth().clip(Shape).background(Tile).clickable {
                if (data.breaks < season.dailyDeskBreakTarget) screen.options(
                    "Log completed break" to { screen.logBreak(BreakStatus.COMPLETED) })
            }.padding(if (dense) 4.dp else 10.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Label("DESK BREAKS   $count" + if (narrow) "" else " COMPLETED", Mint)
                Label("${day.steps} / ${season.dailyStepFloor} steps")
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
