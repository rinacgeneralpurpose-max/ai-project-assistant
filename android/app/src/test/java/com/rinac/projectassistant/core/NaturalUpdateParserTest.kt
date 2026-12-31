package com.rinac.projectassistant.core

import org.junit.Assert.*
import org.junit.Test

class NaturalUpdateParserTest {
    @Test fun englishAndHindiDates() {
        assertEquals("20/12/2026", NaturalUpdateParser.parse(
            "Sun Pharma project ID 1, reschedule meeting 20 December 2026").dueDate)
        assertEquals("20/12/2026", NaturalUpdateParser.parse(
            "प्रोजेक्ट 1 की मीटिंग २० दिसंबर २०२६ रखो").dueDate)
    }
    @Test fun findsExplicitIdAndAction() {
        val parsed = NaturalUpdateParser.parse(
            "Project ID one, next action send revised offer to client")
        assertEquals("1", parsed.projectId)
        assertEquals("send revised offer to client", parsed.nextAction)
        assertTrue(parsed.readyForLocalSave)
    }
    @Test fun clientNameMustBeUnique() {
        val projects = listOf(KnownProject("1","Sun Pharma","Expansion"),
            KnownProject("2","Sun Pharma","Warehouse"))
        assertNull(NaturalUpdateParser.parse("Sun Pharma update", projects).projectId)
        assertEquals("3", NaturalUpdateParser.parse("Makson follow up",
            projects + KnownProject("3","Makson","Factory")).projectId)
    }
    @Test fun rejectsRangesAndTwoDates() {
        assertTrue(SpokenDateParser.extract("15-16 December 2026").ambiguous)
        assertTrue(SpokenDateParser.extract(
            "20 December 2026 then 21 December 2026").ambiguous)
        assertNull(SpokenDateParser.extract("31 February 2026").value)
        assertNull(SpokenDateParser.extract("someday soon").value)
    }
    @Test fun resolvesRelativeDatesAgainstReferenceDate() {
        val thursday = java.time.LocalDate.of(2026, 12, 31)
        val tomorrow = SpokenDateParser.extract("Follow up tomorrow", thursday)
        assertEquals("01/01/2027", tomorrow.value)
        assertTrue(tomorrow.relativeDate)
        assertEquals("31/12/2026", SpokenDateParser.extract("Meeting aaj", thursday).value)
        assertEquals("02/01/2027", SpokenDateParser.extract("Site visit parso", thursday).value)
        assertEquals("04/01/2027", SpokenDateParser.extract("Call next Monday", thursday).value)
        assertTrue(SpokenDateParser.extract("Call tomorrow or today", thursday).ambiguous)
    }
    @Test fun recognizesCompletionWithoutFakingField() {
        val update = NaturalUpdateParser.parse(
            "Project 1 mark quotation follow-up complete")
        assertTrue(update.taskCompletion)
        assertNull(update.dueDate)
        assertNull(update.nextAction)
        assertEquals("Project 1 mark quotation follow-up complete",
            update.suggestedChanges["Latest Update"])
    }
    @Test fun nonDateNumericRangeDoesNotHideValidDate() {
        val result = SpokenDateParser.extract("10 to 12 units required, follow up on 20th December 2026")
        assertFalse(result.ambiguous)
        assertEquals("20/12/2026", result.value)
    }
    @Test fun supportsOrdinalDaysAndRejectsMonthQualifiedRanges() {
        assertEquals("03/01/2027", SpokenDateParser.extract("January 3rd, 2027").value)
        assertEquals("01/02/2027", SpokenDateParser.extract("1st February 2027").value)
        assertTrue(SpokenDateParser.extract("15 to 16 December 2026").ambiguous)
        assertTrue(SpokenDateParser.extract("December 15-16").ambiguous)
    }
    @Test fun explicitDateWinsAndHindiRelativeDatesWork() {
        val thursday = java.time.LocalDate.of(2026, 12, 31)
        val explicit = SpokenDateParser.extract("Meet tomorrow on 25 December 2026", thursday)
        assertEquals("25/12/2026", explicit.value)
        assertFalse(explicit.relativeDate)
        assertEquals("07/01/2027", SpokenDateParser.extract("Review next Thursday", thursday).value)
        assertEquals("31/12/2026", SpokenDateParser.extract("मीटिंग आज है", thursday).value)
        assertEquals("01/01/2027", SpokenDateParser.extract("फॉलोअप कल", thursday).value)
        assertEquals("02/01/2027", SpokenDateParser.extract("साइट विजिट परसों", thursday).value)
    }
}
