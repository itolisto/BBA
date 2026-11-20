package com.bbacore.ledger.per

import com.bbacore.ledger.jrn.JournalApiTest
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

/** UC-PER-001: the number of entries of each period. Entries are posted and voided through the journal's own endpoints. */
class PeriodEntryCountApiTest : JournalApiTest() {
    @Test
    fun `TC-PER-001-09 entries of each period`() {
        val w = World("journal.post", "journal.read", "journal.void", "period.read", "period.close")
        val first = w.posted(date = "2026-03-10")
        w.posted(date = "2026-03-10")
        w.posted(date = "2026-04-05")
        w.void(first).andExpect(status().isOk) // its reversal is dated 10 March

        val periods = w.client.get("/api/v1/periods", "year" to "2026").andExpect(status().isOk)
        (1..12).forEach { month ->
            val expected = mapOf(3 to 3, 4 to 1)[month] ?: 0
            periods.andExpect(jsonPath("$.items[${month - 1}].month").value(month))
            periods.andExpect(jsonPath("$.items[${month - 1}].entryCount").value(expected))
        }
        w.client
            .post("/api/v1/periods/${w.periods.getValue(3)}/close", null, mapOf("If-Match" to "\"1\""))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.entryCount").value(3))
    }

    @Test
    fun `TC-PER-001-10 counts are the tenant's own`() {
        val a = World()
        a.posted(date = "2026-03-10")
        val b = World("period.read")

        val body = b.client.get("/api/v1/periods", "year" to "2026").andExpect(status().isOk)
        (0 until MONTHS).forEach { body.andExpect(jsonPath("$.items[$it].entryCount").value(0)) }
    }

    private companion object {
        const val MONTHS = 12
    }
}
