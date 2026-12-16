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

@Composable
fun RepPreview(screen: Screen) {
    var templates by remember { mutableStateOf(emptyList<WorkoutTemplateEntity>()) }
    var slot by remember { mutableIntStateOf(0) }
    var index by remember { mutableIntStateOf(0) }
    var previews by remember { mutableStateOf(emptyList<Preview>()) }
    LaunchedEffect(slot, screen.version) {
        templates = screen.home.training.templates()
        previews = screen.home.training.preview(templates[slot].id, System.currentTimeMillis())
    }
    DialogCard("Smart Reps", { screen.modal = null }) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            templates.forEachIndexed { i, template ->
                FilterChip(slot == i, { slot = i; index = 0 }, { Text("Workout ${template.slot}") })
            }
        }
        previews.getOrNull(index)?.let { plan ->
            Title(plan.exercise.name, size = 16)
            Label("Change a target to pin it. Reset restores Auto. Load is ${plan.exercise.weightLabel()}.")
            plan.reps.forEachIndexed { set, reps ->
                val rule = plan.rules[set]
                fun pin(value: Int?) = screen.runTask {
                    screen.home.training.customize(SetPreference(plan.exercise.id, set, value, rule.plannedLbs,
                        rule.min, rule.max, rule.targetRpe))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Label("#${set+1}", modifier = Modifier.weight(1f))
                    TextButton({ pin(reps-1) }, enabled = reps > 1) { Text("−") }
                    Title(reps.toString())
                    TextButton({ pin(reps+1) }) { Text("+") }
                    TextButton({ pin(null) }, enabled = rule.override != null) {
                        Text(if (rule.override == null) "Auto" else "Reset")
                    }
                }
            }
            Button({ index = (index + 1) % previews.size }) { Text("Next exercise") }
        }
    }
}
