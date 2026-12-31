package com.rinac.projectassistant.data

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream

class ProjectExcelExporterTest {
    @Test fun workbookContainsProjectsTasksAndHistory() {
        val project = ProjectRow("internal-uuid", "Sun Pharma", "Sun Pharma", "Quotation")
        val task = TaskRow("task-1", project.id, "Call customer", "Quotation",
            "2026-12-08", "pending")
        val update = UpdateRow("update-1", project.id, "Quotation sent",
            "2026-12-08", "Call customer", createdAt = 1766912400000L, // 2025-12-28 14:30 IST
            factsJson = """{"PO Number":"PO-101"}""")
        val out = ByteArrayOutputStream()
        ProjectExcelExporter.export(out, listOf(project), listOf(task), listOf(update))
        assertTrue(out.size() > 1000)
        val files = mutableMapOf<String, String>()
        ZipInputStream(out.toByteArray().inputStream()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                files[entry.name] = zip.readBytes().toString(Charsets.UTF_8)
            }
        }
        assertTrue(files.containsKey("xl/workbook.xml"))
        assertTrue(files.containsKey("xl/worksheets/sheet1.xml"))
        assertTrue(files.containsKey("xl/worksheets/sheet2.xml"))
        assertTrue(files.containsKey("xl/worksheets/sheet3.xml"))
        assertTrue(files.containsKey("xl/worksheets/sheet4.xml"))
        assertTrue(files.getValue("xl/worksheets/sheet1.xml").contains("Sun Pharma"))
        assertTrue(files.getValue("xl/worksheets/sheet2.xml").contains("Call customer"))
        assertTrue(files.getValue("xl/worksheets/sheet3.xml").contains("Quotation sent"))
        assertTrue(files.getValue("xl/worksheets/sheet3.xml").contains("IST"))
        assertFalse(files.getValue("xl/worksheets/sheet3.xml").contains("1766912400000"))
        assertTrue(files.getValue("xl/worksheets/sheet4.xml").contains("PO-101"))
    }

    @Test fun handlesEmptyListsXmlEscapingZeroTimestampAndBadJson() {
        val emptyOut = ByteArrayOutputStream()
        ProjectExcelExporter.export(emptyOut, emptyList(), emptyList(), emptyList())
        assertTrue(emptyOut.size() > 500)

        val project = ProjectRow("id-xml", "A & B <Co>", "Quote \"Test\"", "Lead")
        val update = UpdateRow(
            "upd-xml", project.id, "Check <PO> & 'advance'",
            null, null, createdAt = 0L, factsJson = "{not-valid-json"
        )
        val out = ByteArrayOutputStream()
        ProjectExcelExporter.export(out, listOf(project), emptyList(), listOf(update))
        val files = mutableMapOf<String, String>()
        ZipInputStream(out.toByteArray().inputStream()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                files[entry.name] = zip.readBytes().toString(Charsets.UTF_8)
            }
        }
        val history = files.getValue("xl/worksheets/sheet3.xml")
        assertTrue(history.contains("A &amp; B &lt;Co&gt;"))
        assertTrue(history.contains("&lt;PO&gt; &amp; &apos;advance&apos;"))
        assertFalse(history.contains("1970"))
    }
}
