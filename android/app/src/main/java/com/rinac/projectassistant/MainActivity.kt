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
    var showProject by rememberSaveable { mutableStateOf(false) }
    var taskForProject by rememberSaveable { mutableStateOf<String?>(null) }
    var transcript by rememberSaveable { mutableStateOf("") }
    var language by rememberSaveable { mutableStateOf("hi-IN") }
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
        if (result.resultCode == Activity.RESULT_OK) {
            val spoken = result.data?.getStringArrayListExtra(
                RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim()
            if (!spoken.isNullOrBlank()) {
                transcript = spoken
                voiceError = ""
                tts?.speak("मैंने आपका अपडेट सुना है। कृपया जाँचें।",
                    TextToSpeech.QUEUE_FLUSH, null, "review")
            } else voiceError = "No speech recognized. Type your update or try English."
        } else {
            voiceError = "Voice input was cancelled or unavailable. You can type the update."
        }
    }
    fun launchVoice() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, false)
            putExtra(RecognizerIntent.EXTRA_PROMPT,
                if (language == "hi-IN") "प्रोजेक्ट अपडेट बोलिए" else "Speak project update")
        }
        try { voiceLauncher.launch(intent) }
        catch (error: Exception) {
            voiceError = "Google speech recognition unavailable. Type the update or try another language."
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
                        onClick = {
                            transcript = ""
                            voiceError = ""
                            showUpdate = true
                        },
                        modifier = Modifier.fillMaxWidth().height(56.dp),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Icon(Icons.Default.Mic, null)
                        Spacer(Modifier.width(10.dp))
                        Text("Add / Update Project", style = MaterialTheme.typography.titleMedium)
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
                        ProjectCard(project, tasks.filter { it.projectId == project.id },
                            onComplete = vm::completeTask,
                            onAddTask = { taskForProject = project.id })
                    }
                    item {
                        Text("Phone storage · " + updates.size + " local updates",
                            style = MaterialTheme.typography.bodySmall, color = Color.DarkGray)
                        Text(status, style = MaterialTheme.typography.bodySmall,
                            color = Color.DarkGray)
                        if (voiceError.isNotBlank()) {
                            Text(voiceError, color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall)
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
                tasks = tasks,
                language = language,
                onLanguage = { language = it },
                onVoice = ::launchVoice,
                voiceError = voiceError,
                onDismiss = { showUpdate = false },
                onSave = { projectId, newProjectName, completedTaskId ->
                    vm.saveUpdate(transcript, projectId, newProjectName, completedTaskId)
                    showUpdate = false
                }
            )
        }
        if (showProject) {
            LocalProjectDialog(onDismiss = { showProject = false },
                onAdd = { name ->
                    vm.addProject(name)
                    showProject = false
                })
        }
        val target = taskForProject
        if (target != null) {
            AddTaskDialog(onDismiss = { taskForProject = null }, onAdd = { title, stage ->
                vm.addTask(target, title, stage)
                taskForProject = null
            })
        }
    }
}

@Composable
private fun ProjectCard(
    project: ProjectRow, tasks: List<TaskRow>,
    onComplete: (String) -> Unit,
    onAddTask: () -> Unit
) {
    var expanded by rememberSaveable(project.id) { mutableStateOf(false) }
    Card(shape = RoundedCornerShape(14.dp)) {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().clickable { expanded = !expanded }) {
                Icon(
                    if (expanded) Icons.Default.KeyboardArrowDown else
                        Icons.AutoMirrored.Filled.KeyboardArrowRight, null,
                    tint = Forest
                )
                Spacer(Modifier.width(6.dp))
                Column(Modifier.weight(1f)) {
                    Text(project.client.ifBlank { project.name.ifBlank { "Project " + project.id } },
                        fontWeight = FontWeight.SemiBold)
                    Text("Current stage: " + project.stage.ifBlank { "Not set" },
                        style = MaterialTheme.typography.bodySmall)
                    Text(tasks.size.toString() + " pending tasks",
                        style = MaterialTheme.typography.bodySmall)
                }
                if (!expanded) Text(tasks.size.toString(), color = Forest)
            }
            if (expanded) {
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                val groups = tasks.groupBy { it.stage.ifBlank { "Unassigned" } }
                groups.forEach { (stage, items) ->
                    var stageExpanded by rememberSaveable(project.id, stage) { mutableStateOf(false) }
                    Row(modifier = Modifier.fillMaxWidth().clickable { stageExpanded = !stageExpanded }
                        .padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (stageExpanded) Icons.Default.KeyboardArrowDown else
                            Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = Forest)
                        Spacer(Modifier.width(6.dp))
                        Text(stage.ifBlank { "Unassigned" }, style = MaterialTheme.typography.labelLarge,
                            color = Forest, modifier = Modifier.weight(1f))
                        Text(items.size.toString() + " pending")
                    }
                    if (stageExpanded) items.forEach { task ->
                        Row(verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().padding(start = 8.dp)) {
                            Checkbox(checked = false, onCheckedChange = { onComplete(task.id) })
                            Column(Modifier.weight(1f)) {
                                Text(task.title, maxLines = 3,
                                    overflow = TextOverflow.Ellipsis)
                                if (!task.dueDate.isNullOrBlank()) {
                                    Text("Due " + task.dueDate,
                                        style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
                TextButton(onClick = onAddTask) {
                    Icon(Icons.Default.Add, null)
                    Spacer(Modifier.width(5.dp))
                    Text("Add task")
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
    onSave: (String?, String?, String?) -> Unit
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
    var chosenTaskId by rememberSaveable { mutableStateOf("") }
    var choosingTask by remember { mutableStateOf(false) }
    val projectTasks = tasks.filter { it.projectId == chosen }
    val matchedTask = projectTasks.filter {
        transcript.contains(it.title, ignoreCase = true)
    }.singleOrNull()
    val completedTaskId = chosenTaskId.takeIf { id ->
        projectTasks.any { it.id == id }
    } ?: matchedTask?.id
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
                    label = { Text("What changed?") },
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
                            Text(item.client + " · " + item.id)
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
                if (interpretation.taskCompletion) {
                    Text("Task to mark complete", fontWeight = FontWeight.Medium)
                    OutlinedButton(
                        onClick = { choosingTask = true },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(projectTasks.firstOrNull { it.id == completedTaskId }?.title
                            ?: "Select the completed task")
                    }
                    DropdownMenu(expanded = choosingTask,
                        onDismissRequest = { choosingTask = false }) {
                        projectTasks.forEach { task ->
                            DropdownMenuItem(text = { Text(task.title) }, onClick = {
                                chosenTaskId = task.id
                                choosingTask = false
                            })
                        }
                    }
                    Text("Task completion is saved on this phone.",
                        style = MaterialTheme.typography.bodySmall)
                }
                Text("Offline mode · No account or internet connection required.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            Button(
                enabled = transcript.isNotBlank() &&
                    (project != null || (suggestNew &&
                        (proposedName.ifBlank { projectSuggestion }).isNotBlank())) &&
                    (!interpretation.taskCompletion || completedTaskId != null),
                onClick = {
                    onSave(chosen, if (chosen == null)
                        proposedName.ifBlank { projectSuggestion } else null, completedTaskId)
                }
            ) { Text("Save on phone") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun LocalProjectDialog(onDismiss: () -> Unit, onAdd: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Create local project") },
        text = { OutlinedTextField(name, { name = it },
            label = { Text("Project name") },
            supportingText = { Text("Internal project ID is generated automatically.") }) },
        confirmButton = { Button(enabled = name.isNotBlank(), onClick = {
            onAdd(name.trim())
        }) { Text("Create") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun AddTaskDialog(onDismiss: () -> Unit,
                          onAdd: (String, String) -> Unit) {
    var title by rememberSaveable { mutableStateOf("") }
    var stage by rememberSaveable { mutableStateOf("") }
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text("New task") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(title, { title = it }, label = { Text("Task") })
            OutlinedTextField(stage, { stage = it },
                label = { Text("Stage (optional)") })
        } },
        confirmButton = { Button(enabled = title.isNotBlank(),
            onClick = { onAdd(title.trim(), stage.trim()) }) { Text("Add") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
