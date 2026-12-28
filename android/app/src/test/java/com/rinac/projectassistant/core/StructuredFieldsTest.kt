package com.rinac.projectassistant.core

import org.junit.Assert.*
import org.junit.Test

class StructuredFieldsTest {
    @Test fun extractsLabeledNumbersAndQuotationValue() {
        val values = StructuredFields.extract(
            "Purchase order number PO-2026-88 received. ORIS number OR-5540 " +
            "and JTS number JTS-111. Quotation reference Q-24/9. " +
            "Offer value INR 2500000.")
        assertEquals("PO-2026-88", values["Purchase Order"])
        assertEquals("OR-5540", values["ORIS Number"])
        assertEquals("JTS-111", values["JTS Number"])
        assertEquals("Q-24/9", values["Offer Reference"])
        assertEquals("2500000", values["Quoted Value"])
    }
    @Test fun unknownNumbersAreNotInvented() {
        val values = StructuredFields.extract("Purchase order pending. ORIS not generated.")
        assertFalse(values.containsKey("Purchase Order"))
        assertFalse(values.containsKey("ORIS Number"))
    }
    @Test fun acceptsLakhsWithExplicitValue() {
        val values = StructuredFields.extract("quotation amount ₹ 12.5 lakh")
        assertEquals("12.5 lakh", values["Quoted Value"])
    }
}
