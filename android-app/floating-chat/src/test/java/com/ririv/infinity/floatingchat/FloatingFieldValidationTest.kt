package com.ririv.infinity.floatingchat

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FloatingFieldValidationTest {
    private val integer = FloatingField.parse(JSONObject("""
        {"type":"text","id":"copies","label":"份数","style":"integer","initial":"","required":"nonblank",
         "placeholder":"请输入整数","invalidMessage":"必须是整数"}
    """.trimIndent())) as FloatingField.Text

    @Test fun requiredIntegerEnablesSubmissionOnlyForAnInteger() {
        assertEquals(
            FloatingField.Style.Numeric(FloatingField.Style.Numeric.Kind.INTEGER, "请输入整数", "必须是整数"),
            integer.style,
        )
        for (value in listOf(null, "", " ", "1.5", "1e999")) {
            assertFalse(integer.isComplete(value, null))
        }
        assertTrue(integer.isComplete("0", null))
        assertTrue(integer.isComplete("2", null))
    }

    @Test fun numericEditsKeepDraftsButRejectWholeInvalidReplacements() {
        for (draft in listOf("", "-", "1.", "-.5", "1e-", "2e3", "1.5")) {
            assertTrue(draft, integer.allowsEdit(draft))
        }
        for (invalid in listOf("abc12", "2 3", "2.3.4", "2eQ")) {
            assertFalse(invalid, integer.allowsEdit(invalid))
        }
        val numeric = integer.style as FloatingField.Style.Numeric
        val decimal = integer.copy(style = numeric.copy(kind = FloatingField.Style.Numeric.Kind.NUMBER))
        assertFalse(integer.isComplete("-", null))
        assertTrue(integer.isComplete("-2", null))
        assertTrue(decimal.isComplete("1.5", null))
    }

    @Test fun choosingAndClearingRequiredOptionsChangesCompleteness() {
        val options = listOf(FloatingOption("pdf", "PDF", null))
        val choice = FloatingField.Choice("format", "格式", null, options, required = true)
        val multiple = FloatingField.Multiple("formats", "格式", null, options, required = true)
        for (field in listOf(choice, multiple)) {
            assertFalse(field.isComplete(null, null))
            assertTrue(field.isComplete(null, setOf("pdf")))
            assertFalse(field.isComplete(null, emptySet()))
        }
        assertTrue(choice.copy(required = false).isComplete(null, null))
    }
}
