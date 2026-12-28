package com.rinac.projectassistant.data

import java.io.OutputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.json.JSONObject

/** Writes a genuine Office Open XML workbook without network or dependencies. */
object ProjectExcelExporter {
    private val istZone: ZoneId = ZoneId.of("Asia/Kolkata")
    private val timestampFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'IST'").withZone(istZone)

    private fun formatTimestamp(epochMillis: Long): String =
        if (epochMillis <= 0L) "" else timestampFormatter.format(Instant.ofEpochMilli(epochMillis))

    private fun safe(value: String): String = value.replace("&", "&amp;")
        .replace("<", "&lt;").replace(">", "&gt;")
        .replace("\"", "&quot;").replace("'", "&apos;")
        .filter { it == '\n' || it == '\r' || it == '\t' || it.code >= 32 }

    private fun colName(position: Int): String {
        var number = position + 1
        var result = ""
        while (number > 0) {
            number--
            result = ('A'.code + number % 26).toChar() + result
            number /= 26
        }
        return result
    }

    private fun sheetXml(rows: List<List<String>>): String =
        "<?xml version=\"1.0\" encoding=\"UTF-8\"?>" +
        "<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"><sheetData>" +
        rows.mapIndexed { i, row ->
            "<row r=\"" + (i + 1) + "\">" +
            row.mapIndexed { j, item ->
                "<c r=\"" + colName(j) + (i + 1) +
                "\" t=\"inlineStr\"><is><t>" + safe(item) + "</t></is></c>"
            }.joinToString("") + "</row>"
        }.joinToString("") + "</sheetData></worksheet>"

    fun export(output: OutputStream, projects: List<ProjectRow>,
               tasks: List<TaskRow>, updates: List<UpdateRow>) {
        fun display(id: String): String =
            projects.firstOrNull { it.id == id }?.client ?: id
        val projectRows = listOf(listOf("Project", "Current Stage", "Outstanding Tasks", "Next Task", "Internal ID")) +
            projects.map { p -> listOf(p.client.ifBlank { p.name },
                p.stage.ifBlank { "Not specified" },
                tasks.count { it.projectId == p.id && it.status in setOf("pending", "queued") }.toString(),
                tasks.firstOrNull { it.projectId == p.id && it.status == "pending" }?.title.orEmpty(), p.id) }
        val taskRows = listOf(listOf("Project", "Stage", "Task", "Due Date", "Status")) +
            tasks.map { t -> listOf(display(t.projectId), t.stage, t.title,
                t.dueDate.orEmpty(), t.status) }
        val updateRows = listOf(listOf("Project", "Update", "Next Action", "Next Due", "Created At")) +
            updates.map { u -> listOf(display(u.projectId), u.transcript,
                u.proposedAction.orEmpty(), u.proposedDue.orEmpty(), formatTimestamp(u.createdAt)) }
        val fieldRows = listOf(listOf("Project", "Field", "Extracted Value", "Recorded At")) +
            updates.flatMap { u ->
                val json = try { JSONObject(u.factsJson) } catch (_: Exception) { JSONObject() }
                json.keys().asSequence().map { key ->
                    listOf(display(u.projectId), key, json.optString(key), formatTimestamp(u.createdAt))
                }.toList()
            }
        val sheets = listOf("Projects" to projectRows, "Tasks" to taskRows,
            "History" to updateRows, "Extracted Fields" to fieldRows)
        ZipOutputStream(output).use { zip ->
            fun add(path: String, xml: String) {
                zip.putNextEntry(ZipEntry(path))
                zip.write(xml.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            add("[Content_Types].xml", "<?xml version=\"1.0\" encoding=\"UTF-8\"?>" +
                "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">" +
                "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>" +
                "<Default Extension=\"xml\" ContentType=\"application/xml\"/>" +
                "<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>" +
                sheets.indices.joinToString("") { i -> "<Override PartName=\"/xl/worksheets/sheet" + (i + 1) +
                    ".xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>" } +
                "</Types>")
            add("_rels/.rels", "<?xml version=\"1.0\" encoding=\"UTF-8\"?>" +
                "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
                "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/></Relationships>")
            add("xl/workbook.xml", "<?xml version=\"1.0\" encoding=\"UTF-8\"?>" +
                "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"><sheets>" +
                sheets.mapIndexed { i, pair -> "<sheet name=\"" + pair.first + "\" sheetId=\"" +
                    (i + 1) + "\" r:id=\"rId" + (i + 1) + "\"/>" }.joinToString("") +
                "</sheets></workbook>")
            add("xl/_rels/workbook.xml.rels", "<?xml version=\"1.0\" encoding=\"UTF-8\"?>" +
                "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
                sheets.indices.joinToString("") { i ->
                    "<Relationship Id=\"rId" + (i + 1) +
                        "\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet" +
                        (i + 1) + ".xml\"/>" } + "</Relationships>")
            sheets.forEachIndexed { i, pair ->
                add("xl/worksheets/sheet" + (i + 1) + ".xml", sheetXml(pair.second))
            }
        }
    }
}
