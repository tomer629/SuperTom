package com.tomer629.supertom.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.tomer629.supertom.data.local.*
import com.tomer629.supertom.data.repository.*
import com.tomer629.supertom.model.*
import com.tomer629.supertom.voice.OfflineModel

@Composable
fun StartWorkout(screen: Screen, data: Today, back: () -> Unit) {
    val templates = data.templates.ifEmpty { listOf(data.template) }
    var selectedSlot by rememberSaveable(data.template.slot) { mutableStateOf(data.template.slot) }
    val selectedTemplate = templates.find { it.slot == selectedSlot } ?: data.template
    val preview = data.previews[selectedTemplate.slot] ?: data.preview
    val totalSets = preview.sumOf { it.reps.size }
    var sprint by rememberSaveable { mutableStateOf(false) }
    var showQuickSet by rememberSaveable { mutableStateOf(false) }
    val live = screen.app.workout
    val voiceReady = remember { OfflineModel(screen.app).ready }
    val bleStatus = when {
        live.simulate -> "BLE HR: Sim"
        data.settings.sensorAddress != null -> "BLE HR: Ready"
        else -> "BLE HR: Not paired"
    }
    val readinessColor = when (data.day.readinessTier) {
        Tier.GREEN -> Mint
        Tier.YELLOW -> Amber
        Tier.RED -> Red
    }

    if (showQuickSet) {
        QuickSetScreen(screen, data.exercises) { showQuickSet = false }
        return
    }

    Column(Modifier.fillMaxSize().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Title("Start Workout", Modifier.weight(1f))
            TextButton({ showQuickSet = true }) { Text("Quick Set") }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Panel {
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Base).padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    templates.forEach { template ->
                        val active = template.slot == selectedTemplate.slot
                        val isNext = template.slot == data.season.nextRotationSlot
                        val label = "Workout ${template.slot}" + if (isNext) " · Next" else ""
                        Box(
                            Modifier.weight(1f).clip(RoundedCornerShape(9.dp))
                                .background(if (active) Mint.copy(.20f) else Color.Transparent)
                                .border(1.dp, if (active) Mint.copy(.6f) else Color.Transparent, RoundedCornerShape(9.dp))
                                .clickable { selectedSlot = template.slot }
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(label, color = if (active) Mint else Muted, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1)
                        }
                    }
                }
                Title(selectedTemplate.name, size = 18)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Label("${preview.size} exercises · $totalSets sets")
                    Label("·")
                    Label("Readiness: ${data.day.readinessTier}", readinessColor)
                }
            }

            Panel {
                Label("EXERCISE PLAN PREVIEW", Cyan)
                preview.forEachIndexed { idx, item ->
                    if (idx > 0) HorizontalDivider(color = Track.copy(.7f))
                    Column(Modifier.padding(vertical = 2.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(item.exercise.name, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val weight = item.rules.firstNotNullOfOrNull { it.plannedLbs }
                        val weightPart = weight?.let { " · ${it.cleanNumber()} lb/db" }.orEmpty()
                        val repsPart = item.reps.joinToString(", ")
                        Label("${item.reps.size} sets$weightPart · $repsPart reps")
                    }
                }
            }

            Panel(dense = true) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatusPill(bleStatus, if (data.settings.sensorAddress != null || live.simulate) Mint else Muted, Modifier.weight(1f))
                    StatusPill(if (voiceReady) "Voice: Ready" else "Voice: Offline model", if (voiceReady) Cyan else Muted, Modifier.weight(1f))
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("5-Min Starter Sprint", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Label("Low-friction 5-minute countdown to build momentum")
                    }
                    Switch(sprint, { sprint = it })
                }
            }

            OutlinedButton({ showQuickSet = true }, Modifier.fillMaxWidth()) {
                Text("Log Quick Set (Pull-Ups or Any Lift)")
            }
        }

        Button(
            onClick = {
                screen.start(templateId = selectedTemplate.id, sprint = sprint)
                back()
            },
            modifier = Modifier.fillMaxWidth().height(50.dp),
            enabled = !screen.busy
        ) {
            Text("Begin Workout ${selectedTemplate.slot}", fontWeight = FontWeight.Bold, fontSize = 15.sp)
        }
    }
}

@Composable
private fun StatusPill(text: String, tint: Color, modifier: Modifier = Modifier) {
    Row(
        modifier.clip(RoundedCornerShape(10.dp)).background(Base)
            .border(1.dp, Track, RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(Modifier.size(7.dp).clip(RoundedCornerShape(50)).background(tint))
        Text(text, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun QuickSetScreen(screen: Screen, exercises: List<ExerciseEntity>, dismiss: () -> Unit) {
    val defaultExercise = remember(exercises) {
        exercises.find { it.name.equals("Pull Up", ignoreCase = true) } ?: exercises.firstOrNull()
    }
    var selectedId by rememberSaveable { mutableStateOf(defaultExercise?.id) }
    val selected = exercises.find { it.id == selectedId } ?: defaultExercise
    var pickerOpen by remember { mutableStateOf(false) }
    var reps by rememberSaveable { mutableStateOf("10") }
    var weight by rememberSaveable { mutableStateOf("") }
    var rpe by rememberSaveable { mutableStateOf("") }

    val repsInt = reps.toIntOrNull()
    val isBodyweight = selected?.scoringMode == Mode.BODYWEIGHT_REPS
    val weightVal = if (isBodyweight || weight.isBlank()) null else weight.toDoubleOrNull()
    val rpeVal = if (rpe.isBlank()) null else rpe.toDoubleOrNull()
    val valid = selected != null && repsInt in 1..999 &&
        (isBodyweight || weight.isBlank() || (weightVal != null && weightVal > 0.0)) &&
        (rpe.isBlank() || (rpeVal != null && rpeVal in 1.0..10.0))

    Column(
        Modifier.fillMaxSize().imePadding().padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(dismiss) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Title("Log Quick Set", Modifier.weight(1f))
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Panel {
                Label("Counts toward Training Volume and Smart Reps history. Does not rotate A/B or count as a formal weekly lift.")
                OutlinedButton({ pickerOpen = !pickerOpen }, Modifier.fillMaxWidth()) {
                    Text(selected?.name ?: "Choose exercise", Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Icon(Icons.Default.ArrowDropDown, null)
                }
                if (pickerOpen) {
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                            .background(Base).border(1.dp, Track, RoundedCornerShape(10.dp))
                            .padding(4.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        exercises.forEach { ex ->
                            val chosen = ex.id == selected?.id
                            TextButton(
                                onClick = {
                                    if (selectedId != ex.id) {
                                        selectedId = ex.id
                                        weight = ""
                                    }
                                    pickerOpen = false
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    "${ex.name} (${ex.muscleGroup})",
                                    Modifier.weight(1f),
                                    color = if (chosen) Mint else Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Entry("Reps", reps, { reps = it }, Modifier.weight(1f))
                    if (!isBodyweight) {
                        Entry("lb/db", weight, { weight = it }, Modifier.weight(1f), decimal = true)
                    }
                    Entry("RPE (opt)", rpe, { rpe = it }, Modifier.weight(1f), decimal = true)
                }
            }
        }
        Button(
            onClick = {
                val ex = selected ?: return@Button
                screen.logQuickSet(ex.id, repsInt!!, weightVal, rpeVal)
                dismiss()
            },
            modifier = Modifier.fillMaxWidth().height(50.dp),
            enabled = valid && !screen.busy
        ) {
            Text("Save Quick Set", fontWeight = FontWeight.Bold, fontSize = 15.sp)
        }
    }
}
