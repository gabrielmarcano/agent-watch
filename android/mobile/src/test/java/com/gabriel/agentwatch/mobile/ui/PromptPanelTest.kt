package com.gabriel.agentwatch.mobile.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PromptPanelTest {

    @Test
    fun parsePromptSummaryRowsParsesReviewLines() {
        val detail = """
            Stack:     Go
            Features:  Metrics, Tracing
            Deploy:    VPS
        """.trimIndent()

        val rows = parsePromptSummaryRows(detail)
        assertEquals(
            listOf(
                PromptSummaryRow("Stack", "Go"),
                PromptSummaryRow("Features", "Metrics, Tracing"),
                PromptSummaryRow("Deploy", "VPS")
            ),
            rows
        )
    }

    @Test
    fun parsePromptSummaryRowsRejectsPlainQuestionProse() {
        assertNull(parsePromptSummaryRows("¿Qué color prefieres?"))
        assertNull(parsePromptSummaryRows("Avisos de fianzas (con la lógica que ya tenemos de vencimientos y multas): ¿qué tiene que avisar?"))
    }
}
