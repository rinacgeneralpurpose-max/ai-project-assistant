package com.rinac.projectassistant

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import com.rinac.projectassistant.data.ProjectExcelExporter
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.rinac.projectassistant.core.KnownProject
import com.rinac.projectassistant.core.NaturalUpdateParser
import com.rinac.projectassistant.core.SalesWorkflow
import com.rinac.projectassistant.core.EnglishTranscriptConverter
import com.rinac.projectassistant.data.ProjectRow
import com.rinac.projectassistant.data.TaskRow
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { ProjectAssistantApp() }
    }
}

private val Forest = Color(0xFF176449)
private val Light = Color(0xFFF6F8F7)

@Composable
private fun ProjectAssistantApp(vm: MainViewModel = viewModel()) {
    val projects by vm.projects.collectAsState()
    val tasks by vm.pendingTasks.collectAsState()
    val allTasks by vm.allTasks.collectAsState()
    val updates by vm.updates.collectAsState()
    val status by vm.status.collectAsState()
    val context = LocalContext.current
    var showUpdate by rememberSaveable { mutableStateOf(false) }
    var transcript by rememberSaveable { mutableStateOf("") }
    var language by rememberSaveable { mutableStateOf("hi-IN") }
    var voiceInProgress by rememberSaveable { mutableStateOf(false) }
    var translating by rememberSaveable { mutableStateOf(false) }
    var voiceError by rememberSaveable { mutableStateOf("") }

    val exportLauncher = rememberLauncherForActivityResult(
        CreateDocument("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
    ) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    ProjectExcelExporter.export(out, projects, allTasks, updates)
                }
            } catch (_: Exception) {
                // Android's document provider reports file failures outside app storage.
            }
        }
    }

    var tts by remember { mutableStateOf<TextToSpeech?>(null) }
    DisposableEffect(context) {
        lateinit var engine: TextToSpeech
        engine = TextToSpeech(context) { result ->
            if (result == TextToSpeech.SUCCESS) {
                val voice = engine.voices?.firstOrNull {
                    it.locale.language == "hi" &&
                        Regex("(?i)swara|heera|female|priya").containsMatchIn(it.name)
                }
                if (voice != null) {
                    engine.voice = voice
                    tts = engine
                }
            }
        }
        onDispose {
            tts = null
            engine.stop()
            engine.shutdown()
        }
    }

    val voiceLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        voiceInProgress = false
        if (result.resultCode == Activity.RESULT_OK) {
            val candidates = result.data?.getStringArrayListExtra(
                RecognizerIntent.EXTRA_RESULTS).orEmpty()
            val recognized = candidates.firstOrNull { it.isNotBlank() }?.trim()
            if (!recognized.isNullOrBlank()) {
                translating = true
                EnglishTranscriptConverter.convert(recognized) { english, error ->
                    translating = false
                    // Never claim untranslated text is an English transcription.
                    transcript = english ?: recognized
                    voiceError = if (english == null)
                        "English translation unavailable. Original recognized speech shown for correction. " +
                            (error ?: "") else ""
                    // Review opens after recognition AND translation, not before speaking.
                    showUpdate = true
                }
            } else {
                voiceError = "Nothing was recognized. Try the microphone again."
            }
        } else {
            // Cancellation must never create a blank update popup.
            voiceError = "Voice input was cancelled or unavailable. Tap Add / Update to retry."
        }
    }
    fun launchVoice() {
        if (voiceInProgress) return
        voiceError = ""
        transcript = ""
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, language)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
            // Allow online speech models when the phone recognizer supports them.
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, false)
            putExtra(RecognizerIntent.EXTRA_PROMPT,
                "Describe the project, customer, progress and pending tasks")
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                val glossary = arrayListOf("ORIS", "JTS", "PSS", "BOQ", "PO",
                    "purchase order", "advance payment", "site visit", "Sun Pharma")
                glossary.addAll(projects.map { it.client }.filter { it.isNotBlank() }.take(40))
                putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, glossary)
            }
            if (android.os.Build.VERSION.SDK_INT >= 34) {
                putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_DETECTION, true)
                putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_SWITCH,
                    RecognizerIntent.LANGUAGE_SWITCH_BALANCED)
                putStringArrayListExtra(RecognizerIntent.EXTRA_LANGUAGE_SWITCH_ALLOWED_LANGUAGES,
                    arrayListOf("hi-IN", "en-IN"))
            }
        }
        try {
            voiceInProgress = true
            voiceLauncher.launch(intent)
        } catch (_: Exception) {
            voiceInProgress = false
            voiceError = "Speech recognition is unavailable on this device."
        }
    }
    MaterialTheme(colorScheme = lightColorScheme(
        primary = Forest,
        background = Light,
        surface = Color.White
    )) {
        Scaffold(containerColor = Light) { padding ->
            Column(Modifier.fillMaxSize().padding(padding)) {
                // The single primary action occupies the top fifth of the display.
                Column(
                    modifier = Modifier.fillMaxWidth().fillMaxHeight(0.20f)
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("My Projects", style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold)
                            Text("Pending tasks", style = MaterialTheme.typography.bodySmall,
                                color = Color.DarkGray)
                        }
                        Text("Offline", style = MaterialTheme.typography.labelMedium)
                    }
                    Button(
                        onClick = { launchVoice() },
                        enabled = !voiceInProgress && !translating,
                        modifier = Modifier.fillMaxWidth().height(56.dp),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Icon(Icons.Default.Mic, null)
                        Spacer(Modifier.width(10.dp))
                        Text(if (translating) "Translating to English…" else if (voiceInProgress) "Listening…" else "Add / Update Project",
                            style = MaterialTheme.typography.titleMedium)
                    }
                }
                // Remaining height is a scrollable, in-place expandable project list.
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Projects & tasks", style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.weight(1f))
                            TextButton(onClick = {
                                exportLauncher.launch("Rinac-Projects.xlsx")
                            }) { Text("Export Excel") }
                        }
                    }
                    if (projects.isEmpty()) {
                        item {
                            Card {
                                Column(Modifier.padding(20.dp)) {
                                    Text("No projects saved on this phone",
                                        fontWeight = FontWeight.SemiBold)
                                    Spacer(Modifier.height(6.dp))
                                    Text("Describe your project through Add / Update. The ID is created automatically.")
                                }
                            }
                        }
                    }
                    items(projects, key = { it.id }) { project ->
                        ProjectCard(project, allTasks.filter { it.projectId == project.id })
                    }
                    item {
                        Text("Phone storage · " + updates.size + " local updates",
                            style = MaterialTheme.typography.bodySmall, color = Color.DarkGray)
                        Text(status, style = MaterialTheme.typography.bodySmall,
                            color = Color.DarkGray)
                        if (voiceError.isNotBlank()) {
                            Text(voiceError, color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall)
                            TextButton(onClick = {
                                transcript = ""
                                showUpdate = true
                            }) { Text("Type update instead") }
                        }
                    }
                }
            }
        }

        if (showUpdate) {
            UpdateDialog(
                transcript = transcript,
                onTranscript = { transcript = it },
                projects = projects,
                tasks = allTasks,
                language = language,
                onLanguage = { language = it },
                onVoice = ::launchVoice,
                voiceError = voiceError,
                onDismiss = { showUpdate = false },
                onSave = { projectId, newProjectName ->
                    vm.saveUpdate(transcript, projectId, newProjectName)
                    showUpdate = false
                }
            )
        }
    }
}

@Composable
private fun ProjectCard(project: ProjectRow, tasks: List<TaskRow>) {
    var expanded by rememberSaveable(project.id) { mutableStateOf(false) }
    val pendingCount = tasks.count { it.status == "pending" }
    val orderedStages = listOf(SalesWorkflow.LEAD, SalesWorkflow.OPPORTUNITY, SalesWorkflow.PROJECT)
    val terminal = project.stage in listOf(SalesWorkflow.GENERAL, SalesWorkflow.LOST,
        SalesWorkflow.HANDOVER)
    Card(shape = RoundedCornerShape(14.dp)) {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().clickable { expanded = !expanded }) {
                Icon(if (expanded) Icons.Default.KeyboardArrowDown else
                    Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = Forest)
                Spacer(Modifier.width(6.dp))
                Column(Modifier.weight(1f)) {
                    Text(project.client.ifBlank { project.name },
                        fontWeight = FontWeight.SemiBold)
                    Text("Current stage: " + project.stage.ifBlank { SalesWorkflow.LEAD },
                        style = MaterialTheme.typography.bodySmall)
                }
                Text(if (terminal) "Closed" else "$pendingCount pending",
                    color = Forest, style = MaterialTheme.typography.labelLarge)
            }
            if (expanded) {
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                orderedStages.forEach { stage ->
                    val stageTasks = tasks.filter { it.stage == stage }
                    var stageExpanded by rememberSaveable(project.id, stage) {
                        mutableStateOf(stage == project.stage)
                    }
                    val active = stageTasks.count { it.status == "pending" }
                    val done = stageTasks.count { it.status == "complete" || it.status == "not_applicable" }
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .clickable { stageExpanded = !stageExpanded }
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(if (stageExpanded) Icons.Default.KeyboardArrowDown else
                            Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = Forest)
                        Spacer(Modifier.width(6.dp))
                        Text(stage, modifier = Modifier.weight(1f),
                            fontWeight = FontWeight.SemiBold)
                        Text("$active pending · $done done",
                            style = MaterialTheme.typography.labelSmall)
                    }
                    if (stageExpanded) stageTasks.sortedBy { task ->
                        SalesWorkflow.templates.indexOfFirst {
                            it.stage == task.stage && it.title == task.title
                        }.let { if (it < 0) 999 else it }
                    }.forEach { task ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(start = 25.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Text(when (task.status) {
                                "complete" -> "✓"
                                "locked" -> "–"
                                "not_applicable" -> "—"
                                "closed" -> "×"
                                else -> "○"
                            }, color = Forest)
                            Spacer(Modifier.width(7.dp))
                            Column(Modifier.weight(1f)) {
                                Text(task.title, style = MaterialTheme.typography.bodyMedium)
                                Text(when (task.status) {
                                    "locked" -> "Locked until previous stage is cleared"
                                    "not_applicable" -> "Not applicable"
                                    "closed" -> "Closed"
                                    else -> task.status.replaceFirstChar { it.uppercase() }
                                }, style = MaterialTheme.typography.labelSmall,
                                    color = Color.DarkGray)
                                if (!task.dueDate.isNullOrBlank()) Text("Due " + task.dueDate,
                                    style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun UpdateDialog(
    transcript: String,
    onTranscript: (String) -> Unit,
    projects: List<ProjectRow>,
    tasks: List<TaskRow>,
    language: String,
    onLanguage: (String) -> Unit,
    onVoice: () -> Unit,
    voiceError: String,
    onDismiss: () -> Unit,
    onSave: (String?, String?) -> Unit
) {
    val interpretation = remember(transcript, projects) {
        NaturalUpdateParser.parse(transcript,
            projects.map { KnownProject(it.id, it.client, it.name) })
    }
    var projectId by rememberSaveable { mutableStateOf("") }
    val inferred = interpretation.projectId?.takeIf { id -> projects.any { it.id == id } }
        ?: projects.filter { p ->
            listOf(p.client, p.name).any { it.isNotBlank() &&
                transcript.contains(it, ignoreCase = true) }
        }.singleOrNull()?.id
    val chosen = projectId.takeIf { id -> projects.any { it.id == id } } ?: inferred
    val project = projects.firstOrNull { it.id == chosen }
    var chooseProject by remember { mutableStateOf(false) }
    val projectSuggestion = remember(transcript) {
        val normalized = transcript.trim().replace(Regex("(?i)^(update|project|प्रोजेक्ट|अपडेट)\\s*[:：-]?\\s*"), "")
        normalized.split(Regex("(?i)\\s+(?:में|मे|का|की|के|mein|me|ke|ki|ka|में\\s+आज)\\s*")).firstOrNull()
            ?.trim()?.take(100).orEmpty()
    }
    var proposedName by rememberSaveable { mutableStateOf("") }
    var suggestNew by rememberSaveable { mutableStateOf(false) }
    val projectTasks = tasks.filter { it.projectId == chosen }
    val workflowStage = project?.stage?.ifBlank { SalesWorkflow.LEAD } ?: SalesWorkflow.LEAD
    val completedCodes = SalesWorkflow.templates.filter { template ->
        projectTasks.any { task ->
            task.stage == template.stage && task.title == template.title &&
                task.status == "complete"
        }
    }.map { it.stage to it.index }.toSet()
    val predicted = remember(transcript, workflowStage, completedCodes) {
        SalesWorkflow.interpret(transcript, workflowStage, completedCodes)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New project update") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.verticalScroll(rememberScrollState())) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Speak once or type", modifier = Modifier.weight(1f),
                        fontWeight = FontWeight.Medium)
                    TextButton(onClick = { onLanguage(if (language == "hi-IN") "en-IN" else "hi-IN") }) {
                        Text(if (language == "hi-IN") "हिंदी" else "English")
                    }
                    IconButton(onClick = onVoice) { Icon(Icons.Default.Mic, "Dictate update") }
                }
                OutlinedTextField(value = transcript, onValueChange = onTranscript,
                    label = { Text("English transcript / project update") },
                    placeholder = { Text("Project 1 की मीटिंग 20 दिसंबर 2026 कर दो") },
                    minLines = 3, modifier = Modifier.fillMaxWidth())
                if (voiceError.isNotBlank()) Text(voiceError,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall)
                Text("Review interpretation", fontWeight = FontWeight.Bold)
                OutlinedButton(onClick = { chooseProject = true },
                    modifier = Modifier.fillMaxWidth()) {
                    Text(if (project == null) "Choose existing project" else project.client)
                }
                DropdownMenu(expanded = chooseProject, onDismissRequest = { chooseProject = false }) {
                    projects.forEach { item ->
                        DropdownMenuItem(text = {
                            Text(item.client)
                        }, onClick = {
                            projectId = item.id
                            chooseProject = false
                        })
                    }
                }
                if (project == null && transcript.isNotBlank()) {
                    Text("Project not found. Create a new local project?",
                        color = Forest)
                    OutlinedTextField(
                        value = if (proposedName.isNotBlank()) proposedName else projectSuggestion,
                        onValueChange = { proposedName = it; suggestNew = true },
                        label = { Text("Detected project name — edit if needed") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = suggestNew, onCheckedChange = { suggestNew = it })
                        Text("Create new project with automatic ID")
                    }
                }
                if (interpretation.dueDate != null) {
                    Text("Due date: " + interpretation.dueDate)
                }
                if (interpretation.nextAction != null) {
                    Text("Next action: " + interpretation.nextAction)
                }
                if (interpretation.warnings.isNotEmpty() && project == null &&
                    !suggestNew) {
                    Text(interpretation.warnings.joinToString("; "),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall)
                }
                if (predicted.complete.isNotEmpty()) {
                    Text("Detected completed tasks", fontWeight = FontWeight.SemiBold)
                    predicted.complete.forEach { code ->
                        val title = SalesWorkflow.templates.firstOrNull {
                            it.stage == code.first && it.index == code.second
                        }?.title ?: "Task"
                        Text("✓ " + title, style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (predicted.skip.isNotEmpty()) {
                    Text("Marked not applicable: " + predicted.skip.mapNotNull { code ->
                        SalesWorkflow.templates.firstOrNull {
                            it.stage == code.first && it.index == code.second
                        }?.title
                    }.joinToString(", "), style = MaterialTheme.typography.bodySmall)
                }
                if (predicted.nextStage != null) {
                    Text("Stage outcome: " + predicted.nextStage,
                        color = Forest, fontWeight = FontWeight.SemiBold)
                }
                if (predicted.note != null) {
                    Text(predicted.note,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall)
                }
                Text("Project records stay on this phone. Translation models may need one-time setup.",
                    style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            Button(
                enabled = transcript.isNotBlank() &&
                    (project != null || (suggestNew &&
                        (proposedName.ifBlank { projectSuggestion }).isNotBlank())) &&
                    true,
                onClick = {
                    onSave(chosen, if (chosen == null)
                        proposedName.ifBlank { projectSuggestion } else null)
                }
            ) { Text("Save on phone") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

