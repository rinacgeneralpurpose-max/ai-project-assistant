package com.rinac.projectassistant.data

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import org.json.JSONArray
import org.json.JSONObject
import java.nio.charset.StandardCharsets

/**
 * Export/import through user-selected Android document URI.
 * NEVER sends records over network. Backup is plain JSON: users must protect the file.
 */
object LocalBackup {
    data class ImportResult(val projects: Int, val tasks: Int, val updates: Int)
    private const val VERSION = 1
    private const val MAX_BYTES = 8 * 1024 * 1024
    private const val MAX_ITEMS = 20_000

    suspend fun export(context: Context, uri: Uri) {
        val dao = LocalDb.get(context).dao()
        val root = JSONObject()
        root.put("format", "rinac-assistant-local-backup")
        root.put("schema", VERSION)
        root.put("projects", JSONArray().also { array ->
            dao.getProjectsSnapshot().forEach { row ->
                array.put(JSONObject().apply {
                    put("id", row.id); put("client", row.client); put("name", row.name)
                    put("stage", row.stage); put("source", row.source)
                    put("updatedAt", row.updatedAt)
                })
            }
        })
        root.put("tasks", JSONArray().also { array ->
            dao.getTasksSnapshot().forEach { row ->
                array.put(JSONObject().apply {
                    put("id", row.id); put("projectId", row.projectId)
                    put("title", row.title); put("stage", row.stage)
                    put("status", row.status); put("fromServer", row.fromServer)
                    put("updatedAt", row.updatedAt)
                    put("dueDate", row.dueDate ?: JSONObject.NULL)
                })
            }
        })
        root.put("updates", JSONArray().also { array ->
            dao.getUpdatesSnapshot().forEach { row ->
                array.put(JSONObject().apply {
                    put("id", row.id); put("projectId", row.projectId)
                    put("transcript", row.transcript)
                    put("proposedAction", row.proposedAction ?: JSONObject.NULL)
                    put("proposedDue", row.proposedDue ?: JSONObject.NULL)
                    put("createdAt", row.createdAt)
                    put("rawSpeech", row.rawSpeech)
                    put("factsJson", row.factsJson)
                })
            }
        })
        val bytes = root.toString(2).toByteArray(StandardCharsets.UTF_8)
        require(bytes.size <= MAX_BYTES) { "Backup exceeds 8 MB. Export Excel instead." }
        context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
            ?: error("Cannot write the selected backup file")
    }

    suspend fun import(context: Context, uri: Uri): ImportResult {
        val bytes = context.contentResolver.openInputStream(uri)?.use { stream ->
            val buffer = java.io.ByteArrayOutputStream()
            val chunk = ByteArray(8192)
            while (true) {
                val count = stream.read(chunk)
                if (count < 0) break
                buffer.write(chunk, 0, count)
                require(buffer.size() <= MAX_BYTES) { "Backup file too large" }
            }
            buffer.toByteArray()
        } ?: error("Cannot read the selected backup file")
        val root = JSONObject(String(bytes, StandardCharsets.UTF_8))
        require(root.optString("format") == "rinac-assistant-local-backup" &&
            root.optInt("schema") == VERSION) { "Invalid or unsupported backup format" }
        val projects = root.getJSONArray("projects")
        val tasks = root.getJSONArray("tasks")
        val updates = root.getJSONArray("updates")
        require(projects.length() + tasks.length() + updates.length() <= MAX_ITEMS) {
            "Too many backup records"
        }
        val parsedProjects = (0 until projects.length()).map { i ->
            val item = projects.getJSONObject(i)
            val source = item.optString("source", "local")
                .takeIf { it in setOf("local", "server") } ?: "local"
            ProjectRow(
                id = item.getString("id").also { require(it.length in 1..150) },
                client = item.getString("client").also { require(it.length <= 200) },
                name = item.getString("name").also { require(it.length <= 200) },
                stage = item.optString("stage").also { require(it.length <= 100) },
                source = source,
                updatedAt = item.optLong("updatedAt")
            )
        }
        val parsedTasks = (0 until tasks.length()).map { i ->
            val item = tasks.getJSONObject(i)
            val status = item.getString("status")
            require(status in setOf("pending", "locked", "complete",
                "not_applicable", "queued", "closed")) { "Invalid task status" }
            TaskRow(
                id = item.getString("id").also { require(it.length in 1..200) },
                projectId = item.getString("projectId").also { require(it.length in 1..150) },
                title = item.getString("title").also { require(it.length in 1..300) },
                stage = item.optString("stage").also { require(it.length <= 100) },
                dueDate = item.optString("dueDate").takeUnless { it == "null" || it.isBlank() },
                status = status, updatedAt = item.optLong("updatedAt")
            )
        }
        val parsedUpdates = (0 until updates.length()).map { i ->
            val item = updates.getJSONObject(i)
            UpdateRow(
                id = item.getString("id").also { require(it.length in 1..150) },
                projectId = item.getString("projectId").also { require(it.length in 1..150) },
                transcript = item.getString("transcript").also { require(it.length <= 4000) },
                proposedDue = item.optString("proposedDue").takeUnless { it == "null" || it.isBlank() },
                proposedAction = item.optString("proposedAction").takeUnless { it == "null" || it.isBlank() },
                createdAt = item.optLong("createdAt"),
                rawSpeech = item.optString("rawSpeech").also { require(it.length <= 4000) },
                factsJson = item.optString("factsJson", "{}").also { require(it.length <= 4000) }
            )
        }
        val db = LocalDb.get(context)
        val dao = db.dao()
        return db.withTransaction {
            val knownProjects = dao.getProjectsSnapshot().map { it.id }.toMutableSet()
            val knownTasks = dao.getTasksSnapshot().map { it.id }.toMutableSet()
            val knownUpdates = dao.getUpdatesSnapshot().map { it.id }.toMutableSet()
            var p = 0
            var t = 0
            var u = 0
            for (row in parsedProjects) {
                if (knownProjects.add(row.id)) { dao.putProject(row); p++ }
            }
            for (row in parsedTasks) {
                require(row.projectId in knownProjects) {
                    "Backup contains a task without its project"
                }
                if (knownTasks.add(row.id)) { dao.putTask(row); t++ }
            }
            for (row in parsedUpdates) {
                require(row.projectId in knownProjects) {
                    "Backup contains an update without its project"
                }
                if (knownUpdates.add(row.id)) { dao.putUpdate(row); u++ }
            }
            ImportResult(p, t, u)
        }
    }
}
