package com.rinac.projectassistant

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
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
import androidx.compose.material.icons.filled.Sync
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
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.NoCredentialException
import androidx.credentials.exceptions.GetCredentialCancellationException
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.rinac.projectassistant.core.KnownProject
import com.rinac.projectassistant.core.NaturalUpdateParser
import com.rinac.projectassistant.data.ProjectRow
import com.rinac.projectassistant.data.TaskRow
import kotlinx.coroutines.launch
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
    val updates by vm.updates.collectAsState()
    val waiting by vm.waitingCount.collectAsState()
    val status by vm.status.collectAsState()
    val signedIn by vm.authenticated.collectAsState()
    val context = LocalContext.current
    val activity = context as ComponentActivity
    val scope = rememberCoroutineScope()
    var showUpdate by rememberSaveable { mutableStateOf(false) }
    var showProject by rememberSaveable { mutableStateOf(false) }
    var taskForProject by rememberSaveable { mutableStateOf<String?>(null) }
    var transcript by rememberSaveable { mutableStateOf("") }
    var language by rememberSaveable { mutableStateOf("hi-IN") }
    var voiceError by rememberSaveable { mutableStateOf("") }
    var signInError by rememberSaveable { mutableStateOf("") }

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
    suspend fun googleSignIn() {
        signInError = ""
        try {
            // Explicit button press uses Google's account chooser.
            val clientId = com.rinac.projectassistant.sync.MobileApi().publicGoogleClientId()
            require(clientId.isNotBlank()) { "Server Google OAuth client is not configured." }
            val option = GetSignInWithGoogleOption.Builder(serverClientId = clientId).build()
            val request = GetCredentialRequest.Builder().addCredentialOption(option).build()
            val response = CredentialManager.create(activity)
                .getCredential(context = activity, request = request)
            val credential = response.credential
            require(credential is CustomCredential &&
                credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                "Google did not return an ID token."
            }
            val token = GoogleIdTokenCredential.createFrom(credential.data).idToken
            vm.connect(token)
        } catch (_: GetCredentialCancellationException) {
            signInError = "Google sign-in cancelled."
        } catch (_: NoCredentialException) {
            signInError = "No Google account was offered. Verify Google Play Services, a signed-in Google account, and Android OAuth package + SHA-1 registration."
        } catch (error: Exception) {
            signInError = "Google sign-in failed (" + error.javaClass.simpleName +
                "). Verify Google Cloud Android OAuth package and certificate SHA-1; check the connection and authorized requester access."
        }
    }

    MaterialTheme(colorScheme = lightColorScheme(
        primary = Forest,
        background = Light,
        surface = Color.White
    )) {
        Scaffold(containerColor = Light) { padding ->
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 22.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("My Projects", style = MaterialTheme.typography.headlineMedium,
                                fontWeight = FontWeight.Bold)
                            Text("Pending tasks", style = MaterialTheme.typography.bodyMedium,
                                color = Color.DarkGray)
                        }
                        TextButton(onClick = {
                            if (signedIn) vm.requestSync()
                            else scope.launch { googleSignIn() }
                        }) {
                            Icon(Icons.Default.Sync, null)
                            Spacer(Modifier.width(4.dp))
                            Text(if (signedIn) "Sync" else "Sign in")
                        }
                    }
                }
                item {
                    Button(
                        onClick = {
                            transcript = ""
                            voiceError = ""
                            showUpdate = true
                        },
                        modifier = Modifier.fillMaxWidth().height(60.dp),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Icon(Icons.Default.Mic, null)
                        Spacer(Modifier.width(10.dp))
                        Text("New Update", style = MaterialTheme.typography.titleMedium)
                    }
                }
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Projects & tasks", style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f))
                        TextButton(onClick = { showProject = true }) { Text("+ Project") }
                    }
                }
                if (projects.isEmpty()) {
                    item {
                        Card {
                            Column(Modifier.padding(20.dp)) {
                                Text("No projects saved on this phone",
                                    fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.height(6.dp))
                                Text("Add a local project or sign in to cache your assigned projects. " +
                                    "After a sync, they stay accessible offline.")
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
                    Text(
                        if (waiting > 0) "Saved on phone · " + waiting + " waiting to sync" else
                            "Phone storage · " + updates.size + " local updates",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.DarkGray
                    )
                    Spacer(Modifier.height(5.dp))
                    Text(status, style = MaterialTheme.typography.bodySmall,
                        color = Color.DarkGray)
                    if (signInError.isNotBlank()) {
                        Spacer(Modifier.height(5.dp))
                        Text(signInError, color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall)
                    }
                    if (signedIn) {
                        TextButton(onClick = vm::signOut) { Text("Sign out") }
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
                signedIn = signedIn,
                language = language,
                onLanguage = { language = it },
                onVoice = ::launchVoice,
                voiceError = voiceError,
                onDismiss = { showUpdate = false },
                onSave = { projectId, cloud, completedTaskId ->
                    vm.saveUpdate(transcript, projectId, cloud, completedTaskId)
                    showUpdate = false
                }
            )
        }
        if (showProject) {
            LocalProjectDialog(onDismiss = { showProject = false },
                onAdd = { id, client, name ->
                    vm.addProject(id, client, name)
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
                    Text("ID " + project.id + " · " + tasks.size + " pending",
                        style = MaterialTheme.typography.bodySmall)
                }
                if (!expanded) Text(tasks.size.toString(), color = Forest)
            }
            if (expanded) {
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                val groups = tasks.groupBy { it.stage.ifBlank { "Tasks" } }
                groups.forEach { (stage, items) ->
                    Text(stage, style = MaterialTheme.typography.labelLarge, color = Forest,
                        modifier = Modifier.padding(vertical = 6.dp))
                    items.forEach { task ->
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
    signedIn: Boolean,
    language: String,
    onLanguage: (String) -> Unit,
    onVoice: () -> Unit,
    voiceError: String,
    onDismiss: () -> Unit,
    onSave: (String, Boolean, String?) -> Unit
) {
    val interpretation = remember(transcript, projects) {
        NaturalUpdateParser.parse(transcript,
            projects.map { KnownProject(it.id, it.client, it.name) })
    }
    var projectId by rememberSaveable { mutableStateOf("") }
    val inferred = interpretation.projectId?.takeIf { id -> projects.any { it.id == id } }
    val chosen = projectId.takeIf { id -> projects.any { it.id == id } } ?: inferred
    val project = projects.firstOrNull { it.id == chosen }
    var chooseProject by remember { mutableStateOf(false) }
    var sendForReview by rememberSaveable { mutableStateOf(true) }
    var chosenTaskId by rememberSaveable { mutableStateOf("") }
    var choosingTask by remember { mutableStateOf(false) }
    val projectTasks = tasks.filter { it.projectId == chosen }
    val matchedTask = projectTasks.filter {
        transcript.contains(it.title, ignoreCase = true)
    }.singleOrNull()
    val completedTaskId = chosenTaskId.takeIf { id ->
        projectTasks.any { it.id == id }
    } ?: matchedTask?.id
    val ambiguousDate = interpretation.warnings.any { it.contains("date", true) }
    val validRemoteChange = transcript.length <= 1000 ||
        interpretation.dueDate != null || interpretation.nextAction != null
    val cloudAllowed = signedIn && project?.source == "server" &&
        !ambiguousDate && validRemoteChange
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
                    Text(if (project == null) "Select project" else
                        project.client + " · " + project.id)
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
                if (interpretation.dueDate != null) {
                    Text("Due date: " + interpretation.dueDate)
                }
                if (interpretation.nextAction != null) {
                    Text("Next action: " + interpretation.nextAction)
                }
                if (interpretation.warnings.isNotEmpty()) {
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
                    Text("Task completion is local; a queued server update requires review.",
                        style = MaterialTheme.typography.bodySmall)
                }
                if (cloudAllowed) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = sendForReview,
                            onCheckedChange = { sendForReview = it })
                        Text("Queue for independent review when online",
                            style = MaterialTheme.typography.bodySmall)
                    }
                } else {
                    Text("Local save only · Sign in, select a synced project, " +
                        "and confirm a valid field change for cloud review.",
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(
                enabled = transcript.isNotBlank() && project != null &&
                    (!interpretation.taskCompletion || completedTaskId != null),
                onClick = { if (chosen != null) onSave(chosen,
                    cloudAllowed && sendForReview, completedTaskId) }
            ) { Text(if (cloudAllowed && sendForReview) "Save & queue" else "Save on phone") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun LocalProjectDialog(onDismiss: () -> Unit,
                               onAdd: (String, String, String) -> Unit) {
    var id by rememberSaveable { mutableStateOf("") }
    var client by rememberSaveable { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf("") }
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text("Add project on phone") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(id, { id = it }, label = { Text("Exact Project ID") })
            OutlinedTextField(client, { client = it }, label = { Text("Client name") })
            OutlinedTextField(name, { name = it }, label = { Text("Project name") })
            Text("Local projects are not automatically created on the server.",
                style = MaterialTheme.typography.bodySmall)
        } },
        confirmButton = { Button(enabled = id.isNotBlank() && client.isNotBlank(),
            onClick = { onAdd(id.trim(), client.trim(), name.trim()) }) {
            Text("Save locally")
        } },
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
