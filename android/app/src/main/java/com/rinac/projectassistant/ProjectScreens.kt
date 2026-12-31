package com.rinac.projectassistant

import android.os.SystemClock
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.rinac.projectassistant.core.KnownProject
import com.rinac.projectassistant.core.NaturalUpdateParser
import com.rinac.projectassistant.core.SpokenDateParser
import com.rinac.projectassistant.core.SalesWorkflow
import com.rinac.projectassistant.core.LocalGuidance
import com.rinac.projectassistant.core.StructuredFields
import com.rinac.projectassistant.data.ProjectRow
import com.rinac.projectassistant.data.TaskRow
import com.rinac.projectassistant.data.UpdateRow
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val Subdued = Color(0xFF45645F)

@Composable
fun SummaryStrip(total: Int, active: Int, pending: Int, closed: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth()) {
        listOf(Triple("Projects", total, RinacGreen), Triple("Active", active, RinacGreen),
            Triple("Pending", pending, Color(0xFF9C5B16)),
            Triple("Closed", closed, Subdued)).forEach { (label, number, tint) ->
            Card(Modifier.weight(1f), shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor =
                    when (label) {
                        "Projects" -> Color(0xFFDDF9F5)
                        "Active" -> Color(0xFFE7F8D3)
                        "Pending" -> Color(0xFFFFF1CD)
                        else -> Color(0xFFEAEAF9)
                    })) {
                Column(Modifier.padding(vertical = 10.dp, horizontal = 7.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(number.toString(), fontWeight = FontWeight.Bold,
                        color = tint, style = MaterialTheme.typography.titleMedium)
                    Text(label, color = Subdued,
                        style = MaterialTheme.typography.labelSmall, maxLines = 1)
                }
            }
        }
    }
}

@Composable
fun VoiceCapturePanel(recorder: VoiceCaptureController, onStop: () -> Unit,
                      onCancel: () -> Unit,
                      isOfflineWhisper: Boolean = false) {
    val state = recorder.ui
    var seconds by remember { mutableIntStateOf(0) }
    LaunchedEffect(recorder) {
        while (true) {
            seconds = recorder.elapsedSeconds()
            delay(500)
        }
    }
    val remaining = (180 - seconds).coerceAtLeast(0)
    Dialog(onDismissRequest = { }, properties = DialogProperties(
        dismissOnClickOutside = false, dismissOnBackPress = false
    )) {
        Card(shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Mic, null, tint = RinacGreen)
                    Spacer(Modifier.width(8.dp))
                    Text("Speak your project update", fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleLarge)
                }
                Text(state.message, color = RinacGreen,
                    style = MaterialTheme.typography.bodyMedium)
                Text("Recording window: " + (remaining / 60) + ":" +
                    (remaining % 60).toString().padStart(2, '0') + " remaining",
                    style = MaterialTheme.typography.bodyMedium)
                LinearProgressIndicator(progress = { seconds / 180f },
                    modifier = Modifier.fillMaxWidth())
                if (state.recording) {
                    Row(verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Mic level", style = MaterialTheme.typography.labelSmall,
                            color = Subdued)
                        LinearProgressIndicator(
                            progress = { state.audioLevel },
                            modifier = Modifier.weight(1f).height(6.dp),
                            color = if (state.audioLevel > 0.15f) RinacGreen else Subdued
                        )
                    }
                }
                Text(
                    if (isOfflineWhisper)
                        "Continuous 100% offline recording with Silero VAD. Audio stays in RAM and never leaves this phone. Tap Finish & Review when done."
                    else
                        "Pause naturally. The microphone resumes for the next phrase. Tap Finish & Review when you are done.",
                    style = MaterialTheme.typography.bodySmall, color = Subdued
                )
                Column(Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 230.dp)
                    .verticalScroll(rememberScrollState())) {
                    val currentText = (state.transcript + " " + state.partial).trim()
                    Text(currentText.ifBlank { "Listening for your update…" },
                        style = MaterialTheme.typography.bodyMedium)
                }
                if (state.processing) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                        Text("Preparing the transcript…")
                    }
                }
                Row(Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onCancel) { Text("Cancel") }
                    Spacer(Modifier.width(8.dp))
                    Button(onClick = onStop, enabled = state.recording && !state.processing) {
                        Text("Finish & Review")
                    }
                }
            }
        }
    }
}

@Composable
fun ProjectStageCard(project: ProjectRow, tasks: List<TaskRow>,
                     updates: List<UpdateRow>, onCompleteTask: (String) -> Unit,
                     onCompleteStage: (String) -> Unit) {
    var expanded by rememberSaveable(project.id) { mutableStateOf(false) }
    var historyOpen by rememberSaveable(project.id) { mutableStateOf(false) }
    var taskToConfirm by remember { mutableStateOf<TaskRow?>(null) }
    var stageToConfirm by remember { mutableStateOf(false) }
    val pending = tasks.count { it.status in setOf("pending", "queued") }
    val completed = tasks.count { it.status in listOf("complete", "not_applicable") }
    val terminal = project.stage in listOf(SalesWorkflow.GENERAL,
        SalesWorkflow.LOST, SalesWorkflow.HANDOVER)
    val progress = if (tasks.isEmpty()) 0f else completed.toFloat() / tasks.size
    val orderedStages = listOf(SalesWorkflow.LEAD, SalesWorkflow.OPPORTUNITY,
        SalesWorkflow.PROJECT)

    Card(shape = RoundedCornerShape(17.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)) {
        Column(Modifier.fillMaxWidth().padding(14.dp)) {
            Row(Modifier.fillMaxWidth().clickable { expanded = !expanded },
                verticalAlignment = Alignment.CenterVertically) {
                Icon(if (expanded) Icons.Default.KeyboardArrowDown else
                    Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = if (expanded) "Collapse project" else "Expand project",
                    tint = RinacGreen)
                Spacer(Modifier.width(7.dp))
                Column(Modifier.weight(1f)) {
                    Text(project.client.ifBlank { project.name },
                        fontWeight = FontWeight.SemiBold,
                        style = MaterialTheme.typography.titleMedium)
                    Text(project.stage.ifBlank { SalesWorkflow.LEAD },
                        style = MaterialTheme.typography.bodySmall, color = Subdued)
                }
                Text(if (terminal) "Closed" else "$pending to do",
                    color = RinacGreen, fontWeight = FontWeight.SemiBold,
                    style = MaterialTheme.typography.labelMedium)
            }
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(progress = { progress },
                modifier = Modifier.fillMaxWidth())
            Text("$completed of ${tasks.size} workflow tasks completed",
                style = MaterialTheme.typography.labelSmall, color = Subdued)
            val suggested = LocalGuidance.question(project.stage,
                tasks.filter { it.stage == project.stage && it.status == "pending" }
                    .map { it.title })
            if (suggested != null) {
                Text("NEXT ACTION", style = MaterialTheme.typography.labelSmall,
                    color = RinacGreen, fontWeight = FontWeight.SemiBold)
                Text(suggested, style = MaterialTheme.typography.bodySmall,
                    color = Subdued, maxLines = 3)
            }
            if (expanded) {
                HorizontalDivider(Modifier.padding(vertical = 10.dp))
                orderedStages.forEach { stage ->
                    val stageTasks = tasks.filter { it.stage == stage }
                    var stageOpen by rememberSaveable(project.id, stage) {
                        mutableStateOf(project.stage == stage)
                    }
                    val active = stageTasks.count { it.status in setOf("pending", "queued") }
                    val done = stageTasks.count { it.status in listOf("complete", "not_applicable") }
                    Row(modifier = Modifier.fillMaxWidth()
                        .clickable { stageOpen = !stageOpen }
                        .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (stageOpen) Icons.Default.KeyboardArrowDown else
                            Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = null, tint = RinacGreen)
                        Spacer(Modifier.width(6.dp))
                        Text(stage, modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold)
                        Text("$active to do • $done done",
                            style = MaterialTheme.typography.labelSmall, color = Subdued)
                    }
                    if (stageOpen && project.stage == stage && !terminal) {
                        Row(Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End) {
                            TextButton(onClick = { stageToConfirm = true }) {
                                Text("Mark stage complete",
                                    style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                    if (stageOpen) {
                        stageTasks.sortedBy { task ->
                            SalesWorkflow.templates.indexOfFirst {
                                it.stage == task.stage && it.title == task.title
                            }.let { if (it < 0) 999 else it }
                        }.forEach { task ->
                            Row(Modifier.fillMaxWidth().padding(start = 23.dp, bottom = 8.dp),
                                verticalAlignment = Alignment.Top) {
                                Text(when (task.status) {
                                    "complete" -> "✓"
                                    "not_applicable" -> "—"
                                    "locked" -> "–"
                                    "closed" -> "×"
                                    else -> "○"
                                }, color = RinacGreen)
                                Spacer(Modifier.width(7.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(task.title, style = MaterialTheme.typography.bodyMedium)
                                    Text(when (task.status) {
                                        "not_applicable" -> "Not applicable"
                                        "locked" -> "Locked until stage transition"
                                        "queued" -> "Up next in sequence"
                                        "closed" -> "Closed"
                                        else -> task.status.replaceFirstChar(Char::uppercase)
                                    }, style = MaterialTheme.typography.labelSmall,
                                        color = Subdued)
                                    if (!task.dueDate.isNullOrBlank()) {
                                        Text("Due: " + task.dueDate,
                                            color = Subdued,
                                            style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                                if (project.stage == stage && !terminal &&
                                    task.status in setOf("pending", "queued") &&
                                    !(stage == SalesWorkflow.LEAD && task.title.startsWith("Classify lead"))) {
                                    TextButton(onClick = { taskToConfirm = task }) {
                                        Text("Done", color = RinacGreen,
                                            fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 7.dp))
                Row(Modifier.fillMaxWidth().clickable { historyOpen = !historyOpen }
                    .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("Activity history", fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f))
                    Text(updates.size.toString() + " updates",
                        style = MaterialTheme.typography.labelMedium,
                        color = RinacGreen)
                }
                if (historyOpen) {
                    if (updates.isEmpty()) Text("No updates recorded yet.",
                        style = MaterialTheme.typography.bodySmall)
                    updates.sortedByDescending(UpdateRow::createdAt).take(10).forEach { update ->
                        val date = remember(update.createdAt) {
                            SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.ENGLISH)
                                .format(Date(update.createdAt))
                        }
                        Column(Modifier.fillMaxWidth().padding(vertical = 7.dp)) {
                            Text(date, style = MaterialTheme.typography.labelSmall,
                                color = Subdued)
                            Text(update.transcript,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 5, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
    if (taskToConfirm != null) {
        AlertDialog(onDismissRequest = { taskToConfirm = null },
            title = { Text("Mark task complete?") },
            text = { Text("Earlier normal steps are automatically completed and the next task becomes due. Confirmed order, PO and advance still require explicit approval.") },
            confirmButton = { Button(onClick = {
                val task = taskToConfirm
                taskToConfirm = null
                if (task != null) onCompleteTask(task.id)
            }) { Text("Complete") } },
            dismissButton = { TextButton(onClick = { taskToConfirm = null }) {
                Text("Cancel")
            } })
    }
    if (stageToConfirm) {
        AlertDialog(onDismissRequest = { stageToConfirm = false },
            title = { Text("Complete stage?") },
            text = { Text("All prior normal tasks will be completed automatically. Lead classification, confirmed order, PO, advance and JTS still need explicit confirmation.") },
            confirmButton = { Button(onClick = {
                stageToConfirm = false
                onCompleteStage(project.id)
            }) { Text("Complete stage") } },
            dismissButton = { TextButton(onClick = { stageToConfirm = false }) {
                Text("Cancel")
            } })
    }

}

private fun suggestProjectName(transcript: String): String {
    val trimmed = transcript.trim().replace(
        Regex("(?iu)^(?:new enquiry|new project|update for|project|for|client)\\s*[:：-]?\\s*"), "")
    val phrase = trimmed.split(Regex(
        "(?iu)\\s+(?:site visit|drawing|quotation|offer|project|enquiry|boq|pss|follow.?up|order|meeting|mein|में|का|की|के)\\b"
    )).firstOrNull().orEmpty().trim(' ', '.', ',', ':')
    return phrase.split(Regex("\\s+")).take(5).joinToString(" ").take(80)
}

@Composable
fun ProjectUpdateReview(
    english: String,
    onEnglishChange: (String) -> Unit,
    rawSpeech: String,
    translationWarning: String,
    projects: List<ProjectRow>,
    tasks: List<TaskRow>,
    preselectedProjectId: String? = null,
    onCancel: () -> Unit,
    onRetake: () -> Unit,
    onSave: (String?, String?) -> Unit
) {
    val parsed = remember(english, projects) {
        NaturalUpdateParser.parse(english, projects.map {
            KnownProject(it.id, it.client, it.name)
        })
    }
    var selectedId by rememberSaveable(preselectedProjectId) {
        mutableStateOf(preselectedProjectId.orEmpty())
    }
    var chooseExisting by remember { mutableStateOf(false) }
    var createNew by rememberSaveable { mutableStateOf(false) }
    var proposedName by rememberSaveable { mutableStateOf("") }
    val inferred = parsed.projectId?.takeIf { id -> projects.any { it.id == id } }
        ?: projects.filter { p ->
            listOf(p.client, p.name).any { it.isNotBlank() &&
                english.contains(it, ignoreCase = true) }
        }.singleOrNull()?.id
    val currentId = selectedId.takeIf { id -> projects.any { it.id == id } } ?: inferred
    val project = projects.firstOrNull { it.id == currentId }
    val candidate = remember(english) { suggestProjectName(english) }
    val newName = proposedName.ifBlank { candidate }
    val projectTasks = tasks.filter { it.projectId == currentId }
    val currentStage = project?.stage ?: SalesWorkflow.LEAD
    val completedCodes = SalesWorkflow.templates.filter { t ->
        projectTasks.any { it.stage == t.stage && it.title == t.title &&
            it.status == "complete" }
    }.map { it.stage to it.index }.toSet()
    val outcome = remember(english, currentStage, completedCodes) {
        SalesWorkflow.interpret(english, currentStage, completedCodes)
    }

    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Review project update") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Text("English transcript", style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold)
                OutlinedTextField(value = english,
                    onValueChange = onEnglishChange,
                    minLines = 4, maxLines = 9, modifier = Modifier.fillMaxWidth(),
                    label = { Text("Edit only if necessary") })
                if (translationWarning.isNotBlank()) {
                    Text(translationWarning, color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall)
                }
                if (rawSpeech.isNotBlank() && rawSpeech != english) {
                    var showOriginal by rememberSaveable { mutableStateOf(false) }
                    TextButton(onClick = { showOriginal = !showOriginal }) {
                        Text(if (showOriginal) "Hide original recognition" else "Show original recognition")
                    }
                    if (showOriginal) Text(rawSpeech, style = MaterialTheme.typography.bodySmall,
                        color = Subdued)
                }
                Text("Project", fontWeight = FontWeight.SemiBold)
                if (projects.isNotEmpty()) {
                    OutlinedButton(onClick = { chooseExisting = true },
                        modifier = Modifier.fillMaxWidth()) {
                        Text(project?.client ?: "Choose an existing project")
                    }
                    DropdownMenu(expanded = chooseExisting,
                        onDismissRequest = { chooseExisting = false }) {
                        projects.forEach { item ->
                            DropdownMenuItem(text = { Text(item.client) }, onClick = {
                                selectedId = item.id
                                createNew = false
                                chooseExisting = false
                            })
                        }
                    }
                }
                if (project == null) {
                    Text("No matching project found. Confirm a new project name.",
                        style = MaterialTheme.typography.bodySmall, color = Subdued)
                    OutlinedTextField(value = proposedName.ifBlank { candidate },
                        onValueChange = { proposedName = it; createNew = true },
                        label = { Text("New project name") },
                        singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = createNew,
                            onCheckedChange = { createNew = it })
                        Text("Create new project and its 20 stage tasks",
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
                val recognizedFacts = remember(english) {
                    StructuredFields.extract(english)
                }
                if (recognizedFacts.isNotEmpty()) {
                    Text("Extracted sales details",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold)
                    recognizedFacts.forEach { (label, value) ->
                        Text("$label: $value",
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (project != null) {
                    val nextQuestion = LocalGuidance.question(project.stage,
                        projectTasks.filter { it.status == "pending" }.map { it.title })
                    if (nextQuestion != null) {
                        Text("Next missing detail: $nextQuestion",
                            color = RinacGreen,
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (outcome.complete.isNotEmpty()) {
                    Text("Detected completed tasks", fontWeight = FontWeight.SemiBold)
                    outcome.complete.forEach { key ->
                        Text("✓ " + (SalesWorkflow.templates.firstOrNull {
                            it.stage == key.first && it.index == key.second
                        }?.title ?: "Task"), style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (outcome.nextStage != null) {
                    Text("Stage outcome: " + outcome.nextStage,
                        color = RinacGreen, fontWeight = FontWeight.SemiBold)
                }
                if (outcome.note != null) {
                    Text(outcome.note!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error)
                }
                if (parsed.nextAction != null) Text("Next action: " + parsed.nextAction)
                if (parsed.dueDate != null) {
                    val isRelative = remember(english) {
                        SpokenDateParser.extract(english).relativeDate
                    }
                    Text(
                        "Date mentioned: ${parsed.dueDate}" +
                            if (isRelative) " (resolved from relative date — please verify)" else "",
                        color = if (isRelative) RinacGreen else MaterialTheme.colorScheme.onSurface
                    )
                }
                Text("Nothing is saved until you confirm. All project data stays on this phone.",
                    style = MaterialTheme.typography.labelSmall, color = Subdued)
            }
        },
        confirmButton = {
            Button(enabled = english.isNotBlank() &&
                (project != null || (createNew && newName.isNotBlank())),
                onClick = { onSave(currentId, if (currentId == null) newName else null) }) {
                Text("Save locally")
            }
        },
        dismissButton = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onRetake) { Text("Retake") }
                TextButton(onClick = onCancel) { Text("Cancel") }
            }
        }
    )
}
