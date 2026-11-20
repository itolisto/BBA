package com.bbacore.ledger.coa

import com.bbacore.ledger.jrn.JournalApiTest
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

/** UC-COA-002 and UC-COA-003: the number of journal lines of an account. Entries are posted and voided through the journal's endpoints. */
class AccountLineCountApiTest : JournalApiTest() {
    @Test
    fun `TC-COA-003-09 lines of an account`() {
        val w = World("journal.post", "journal.read", "journal.void", "account.read")
        val first = w.posted()
        w.posted()
        w.void(first).andExpect(status().isOk)

        w.client
            .get("/api/v1/accounts/${w.cash}")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.lineCount").value(3))
        val list = w.client.get("/api/v1/accounts", "family" to "ASSET", "size" to "200").andExpect(status().isOk)
        list.andExpect(jsonPath("$.items[?(@.code == '111010101')].lineCount").value(3))
        list.andExpect(jsonPath("$.items[?(@.code == '111010102')].lineCount").value(0))
        list.andExpect(jsonPath("$.items[?(@.code == '1110101')].lineCount").value(0))
        w.client
            .get("/api/v1/accounts/${w.accounts.getValue("111010102")}")
            .andExpect(jsonPath("$.lineCount").value(0))
    }
}
