package com.rinac.projectassistant

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Factory
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rinac.projectassistant.core.LocalGuidance
import com.rinac.projectassistant.core.SalesWorkflow
import com.rinac.projectassistant.core.SequentialTaskFlow
import com.rinac.projectassistant.data.ProjectRow
import com.rinac.projectassistant.data.TaskRow
import com.rinac.projectassistant.data.UpdateRow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun BlueConceptProjectCard(
    project: ProjectRow,
    tasks: List<TaskRow>,
    updates: List<UpdateRow>,
    onCompleteTask: (String) -> Unit,
    onCompleteStage: (String) -> Unit,
    onRecord: () -> Unit
) {
    var expanded by rememberSaveable(project.id) { mutableStateOf(false) }
    var historyExpanded by rememberSaveable(project.id) { mutableStateOf(false) }
    var pendingConfirmation by remember { mutableStateOf<TaskRow?>(null) }
    var stageConfirmation by remember { mutableStateOf(false) }
    val terminal = project.stage in setOf(SalesWorkflow.GENERAL,
        SalesWorkflow.LOST, SalesWorkflow.HANDOVER)
    val pendingCount = tasks.count { it.status in setOf("pending", "queued") }
    val doneCount = tasks.count { it.status in setOf("complete", "not_applicable") }
    val progress = if (tasks.isEmpty()) 0f else doneCount.toFloat() / tasks.size
    val accent = when (project.stage) {
        SalesWorkflow.LEAD -> Color(0xFF4EED27)
        SalesWorkflow.OPPORTUNITY -> ElectricYellow
        SalesWorkflow.PROJECT -> ElectricCyan
        else -> Color(0xFF9DB5DB)
    }
    val tagFill = when (project.stage) {
        SalesWorkflow.LEAD -> Color(0xFFB9FFBE)
        SalesWorkflow.OPPORTUNITY -> Color(0xFFFFEE6D)
        SalesWorkflow.PROJECT -> Color(0xFF95F2FF)
        else -> Color(0xFFE0E8F5)
    }
    Surface(
        shape = RoundedCornerShape(20.dp),
        shadowElevation = 5.dp,
        color = Color.White,
        border = BorderStroke(1.dp, Color(0xFFCADDF5))
    ) {
        Column {
            Box(Modifier.fillMaxWidth().height(5.dp).background(accent))
            Column(Modifier.fillMaxWidth().padding(13.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { expanded = !expanded },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        Modifier.size(48.dp)
                            .clip(RoundedCornerShape(13.dp))
                            .background(Brush.linearGradient(
                                listOf(BrandBlue, DeepBlue))),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.Factory, contentDescription = null,
                            tint = Color.White, modifier = Modifier.size(30.dp))
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(project.client.ifBlank { project.name },
                            color = NavyBlue, fontWeight = FontWeight.ExtraBold,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis)
                        Text(if (terminal) "Sales workflow closed"
                            else "Current stage: " + project.stage,
                            color = Color(0xFF4D6079),
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 2)
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(pendingCount.toString(),
                            color = BrandBlue,
                            fontWeight = FontWeight.ExtraBold,
                            style = MaterialTheme.typography.headlineSmall)
                        Text(if (terminal) "Closed" else "Pending",
                            color = DeepBlue,
                            style = MaterialTheme.typography.labelSmall)
                    }
                    IconButton(
                        onClick = onRecord,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            Icons.Default.Mic,
                            contentDescription = "Record update for ${project.client.ifBlank { project.name }}",
                            tint = BrandBlue,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                    Icon(if (expanded) Icons.Default.KeyboardArrowDown
                        else Icons.Default.KeyboardArrowRight,
                        contentDescription = if (expanded) "Collapse project"
                            else "Expand project",
                        tint = DeepBlue, modifier = Modifier.size(23.dp))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(color = tagFill,
                        shape = RoundedCornerShape(50.dp)) {
                        Text(project.stage,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            color = NavyBlue,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1)
                    }
                    Spacer(Modifier.width(10.dp))
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.weight(1f).height(9.dp)
                            .clip(RoundedCornerShape(10.dp)),
                        color = Color(0xFF68E91F),
                        trackColor = Color(0xFFD9E8F5)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text((progress * 100).toInt().toString() + "%",
                        style = MaterialTheme.typography.labelMedium,
                        color = DeepBlue, fontWeight = FontWeight.Bold)
                }
                if (expanded) {
                    HorizontalDivider(color = Color(0xFFCBE3F5))
                    stagesForDisplay().forEach { stage ->
                        val stageTasks = tasks.filter { it.stage == stage }
                        var stageExpanded by rememberSaveable(project.id, stage) {
                            mutableStateOf(stage == project.stage)
                        }
                        val totalDone = stageTasks.count {
                            it.status in setOf("complete", "not_applicable")
                        }
                        val currentActive = stage == project.stage && !terminal
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Surface(
                                onClick = { stageExpanded = !stageExpanded },
                                shape = RoundedCornerShape(11.dp),
                                color = if (currentActive) BrandBlue else Color(0xFFE8F3FF)
                            ) {
                                Row(Modifier.fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    Icon(if (stageExpanded) Icons.Default.KeyboardArrowDown
                                        else Icons.Default.KeyboardArrowRight,
                                        contentDescription = null,
                                        tint = if (currentActive) Color.White else DeepBlue,
                                        modifier = Modifier.size(20.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(stage, fontWeight = FontWeight.Bold,
                                        color = if (currentActive) Color.White else DeepBlue,
                                        style = MaterialTheme.typography.bodyMedium,
                                        modifier = Modifier.weight(1f))
                                    Text(totalDone.toString() + "/" + stageTasks.size,
                                        color = if (currentActive) ElectricYellow else NavyBlue,
                                        fontWeight = FontWeight.Bold,
                                        style = MaterialTheme.typography.labelSmall)
                                }
                            }
                            if (stageExpanded) {
                                stageTasks.sortedBy { task ->
                                    SalesWorkflow.templates.indexOfFirst {
                                        it.stage == task.stage && it.title == task.title
                                    }.let { if (it == -1) 999 else it }
                                }.forEachIndexed { index, task ->
                                    val isDone = task.status in setOf("complete", "not_applicable")
                                    val isNext = task.status == "pending"
                                    val taskBackground = when {
                                        isDone -> Color(0xFFEAFFF1)
                                        isNext -> Color(0xFFFFFAD4)
                                        else -> Color(0xFFF1F7FC)
                                    }
                                    Surface(
                                        color = taskBackground,
                                        shape = RoundedCornerShape(11.dp),
                                        border = if (isNext) BorderStroke(1.dp, ElectricYellow)
                                            else null
                                    ) {
                                        Row(Modifier.fillMaxWidth()
                                            .padding(horizontal = 8.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically) {
                                            Icon(if (isDone) Icons.Default.CheckCircle
                                                else Icons.Default.RadioButtonUnchecked,
                                                contentDescription = null,
                                                tint = when {
                                                    isDone -> Color(0xFF0AA942)
                                                    isNext -> Color(0xFFFFB400)
                                                    else -> BrandBlue
                                                },
                                                modifier = Modifier.size(21.dp))
                                            Spacer(Modifier.width(7.dp))
                                            Column(Modifier.weight(1f)) {
                                                Text((index + 1).toString() + ". " + task.title,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    fontWeight = if (isNext) FontWeight.Bold
                                                        else FontWeight.Medium,
                                                    color = NavyBlue)
                                                if (!task.dueDate.isNullOrBlank()) {
                                                    Text("Due: " + task.dueDate,
                                                        color = Color(0xFF53647A),
                                                        style = MaterialTheme.typography.labelSmall)
                                                }
                                            }
                                            if (isDone) {
                                                Text("Done", color = Color(0xFF137934),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.Bold)
                                            } else if (isNext && currentActive) {
                                                val gated = SalesWorkflow.templates.any {
                                                    it.stage == task.stage && it.title == task.title &&
                                                        SequentialTaskFlow.requiresExplicitConfirmation(it.stage, it.index)
                                                }
                                                TextButton(onClick = {
                                                    if (gated) onRecord()
                                                    else pendingConfirmation = task
                                                }) {
                                                    Text(if (gated) "Voice" else "Done",
                                                        color = DeepBlue,
                                                        fontWeight = FontWeight.Bold,
                                                        style = MaterialTheme.typography.labelSmall)
                                                }
                                            } else {
                                                Text(if (task.status == "queued") "Upcoming"
                                                    else task.status.replaceFirstChar { it.uppercase() },
                                                    color = Color(0xFF65778E),
                                                    style = MaterialTheme.typography.labelSmall)
                                            }
                                        }
                                    }
                                }
                                if (currentActive) {
                                    OutlinedButton(
                                        onClick = { stageConfirmation = true },
                                        modifier = Modifier.fillMaxWidth(),
                                        border = BorderStroke(1.dp, BrandBlue)
                                    ) {
                                        Text("Mark current stage complete",
                                            color = DeepBlue,
                                            style = MaterialTheme.typography.labelMedium)
                                    }
                                }
                            }
                        }
                    }
                    val nextAction = LocalGuidance.question(project.stage,
                        tasks.filter { it.stage == project.stage && it.status == "pending" }
                            .map { it.title })
                    if (nextAction != null) {
                        Surface(color = Color(0xFFE4F4FF),
                            shape = RoundedCornerShape(12.dp)) {
                            Column(Modifier.padding(12.dp)) {
                                Text("NEXT ACTION", color = BrandBlue,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold)
                                Text(nextAction, color = NavyBlue,
                                    style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    TextButton(
                        onClick = { historyExpanded = !historyExpanded },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (historyExpanded) "Hide activity history"
                            else "Activity history (" + updates.size + ")",
                            color = BrandBlue, fontWeight = FontWeight.Bold)
                    }
                    if (historyExpanded) {
                        updates.sortedByDescending { it.createdAt }.take(15).forEach { u ->
                            val date = remember(u.createdAt) {
                                SimpleDateFormat("dd MMM yyyy • HH:mm", Locale.ENGLISH)
                                    .format(Date(u.createdAt))
                            }
                            Column(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                                Text(date, color = BrandBlue,
                                    style = MaterialTheme.typography.labelSmall)
                                Text(u.transcript, color = NavyBlue,
                                    style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        if (updates.isEmpty()) {
                            Text("No updates recorded yet", color = Color.Gray)
                        }
                    }
                }
            }
        }
    }

    if (pendingConfirmation != null) {
        AlertDialog(
            onDismissRequest = { pendingConfirmation = null },
            title = { Text("Complete task?") },
            text = {
                Text("Earlier eligible tasks will also be marked complete. " +
                    "Order confirmation, PO, advance and JTS still need separate verification.")
            },
            confirmButton = { Button(onClick = {
                pendingConfirmation?.let { onCompleteTask(it.id) }
                pendingConfirmation = null
            }) { Text("Confirm") } },
            dismissButton = { TextButton(onClick = { pendingConfirmation = null }) {
                Text("Cancel")
            } }
        )
    }
    if (stageConfirmation) {
        AlertDialog(
            onDismissRequest = { stageConfirmation = false },
            title = { Text("Complete current stage?") },
            text = {
                Text("Earlier eligible tasks will be marked completed, but " +
                    "the fixed sales-stage transition conditions will still apply.")
            },
            confirmButton = { Button(onClick = {
                stageConfirmation = false
                onCompleteStage(project.id)
            }) { Text("Confirm stage") } },
            dismissButton = { TextButton(onClick = { stageConfirmation = false }) {
                Text("Cancel")
            } }
        )
    }
}

private fun stagesForDisplay(): List<String> =
    listOf(SalesWorkflow.LEAD, SalesWorkflow.OPPORTUNITY, SalesWorkflow.PROJECT)
