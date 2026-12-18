package com.tomer629.supertom.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import com.tomer629.supertom.data.repository.*
import com.tomer629.supertom.model.*
import com.tomer629.supertom.sync.dismiss

@Composable
fun DeskBreakLibrary(screen: Screen, data: Today, back: () -> Unit) {
    var time by rememberSaveable { mutableStateOf<Int?>(null) }
    var intensity by rememberSaveable { mutableStateOf<Intensity?>(null) }
    var gear by rememberSaveable { mutableStateOf<Gear?>(null) }
    var muscle by rememberSaveable { mutableStateOf<String?>(null) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var recent by remember { mutableStateOf(emptySet<String>()) }
    LaunchedEffect(data.day.dateIso) {
        recent = screen.home.train.recentMuscles(System.currentTimeMillis() - 48 * 3600000L).toSet()
    }
    val planned = data.preview.map { it.exercise.muscleGroup }.toSet()
    val results = DeskBreaks.all.filter { it.matches(time, intensity, gear, muscle) }
    val pick = results.filter { gear != null || it.gear == Gear.NONE || it.gear.tag in data.season.equipmentTagsJson }
        .maxByOrNull { it.preference(data.day.readinessTier, planned, recent) }
    val list = rememberLazyListState()
    LaunchedEffect(time, intensity, gear, muscle) { list.scrollToItem(0) }
    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(back) { Text("Back") }
            Title("Desk Breaks", Modifier.weight(1f))
            TextButton({ time = null; intensity = null; gear = null; muscle = null }) { Text("Reset") }
        }
        LazyColumn(state = list, contentPadding = PaddingValues(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Filter("Duration", time, listOf(1, 2, 3, 5), { "$it min" }) { time = it }
                    Filter("Intensity", intensity, Intensity.entries, { it.label }) { intensity = it }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Filter("Equipment", gear, Gear.entries, { it.label }) { gear = it }
                    Filter("Muscle", muscle, DeskBreaks.all.flatMap { it.muscles }.distinct().sorted(), { it }) { muscle = it }
                }
                Spacer(Modifier.height(8.dp))
                Label(if (results.isEmpty()) "No matches. Reset or change a filter."
                    else "${results.size} matches   /   ${data.breaks} of ${data.season.dailyDeskBreakTarget} breaks today")
            }
            items(results.sortedByDescending { it == pick }, key = { it.title }) { routine ->
                val accent = when (routine.intensity) {
                    Intensity.LIGHT -> Mint
                    Intensity.MEDIUM -> Cyan
                    Intensity.HIGH -> Amber
                }
                Panel(Modifier.clickable { selected = routine.title }, if (routine == pick) Mint else Track) {
                    if (routine == pick) Label("SUGGESTED FOR YOU", Mint)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Title(routine.title, Modifier.weight(1f), 18)
                        Label("${routine.minutes} MIN", accent)
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = accent)
                    }
                    Label("${routine.intensity.label}   /   ${if (routine.gear == Gear.NONE) "No equipment" else routine.gear.label}", accent)
                    Text(routine.muscles.joinToString(", "), fontSize = 14.sp, color = Muted)
                }
            }
        }
    }
    DeskBreaks.all.find { it.title == selected }?.let { routine ->
        DialogCard(routine.title, { selected = null }) {
            Label("${routine.minutes} min   /   ${routine.intensity.label}   /   Equipment: ${routine.gear.label}", Cyan)
            routine.moves.forEachIndexed { i, move -> Text("${i+1}. ${move.name}") }
            Label("Smart Reps uses your previous sets. The timer is a guide. Finish when you're ready.")
            Button({
                screen.runTask {
                    screen.home.startDeskBreak(routine, System.currentTimeMillis())
                    dismiss(screen.app)
                    selected = null
                    back()
                }
            }, Modifier.fillMaxWidth(), enabled = !screen.busy) { Text("Start break") }
        }
    }
}

@Composable
private fun <T : Any> RowScope.Filter(label: String, selected: T?, values: List<T>,
                                     display: (T) -> String, onSelect: (T?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(Modifier.weight(1f)) {
        FilterChip(selected != null, { open = true }, { Text(selected?.let(display) ?: label) },
            Modifier.fillMaxWidth(), trailingIcon = { Icon(Icons.Default.ArrowDropDown, null) })
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem({ Text("Any ${label.lowercase()}") }, { open = false; onSelect(null) })
            values.forEach { value ->
                DropdownMenuItem({ Text(display(value)) }, { open = false; onSelect(value) })
            }
        }
    }
}
