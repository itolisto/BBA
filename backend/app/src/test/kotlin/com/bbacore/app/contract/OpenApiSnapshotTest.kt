package com.bbacore.app.contract

import com.bbacore.app.BbaApplication
import com.bbacore.testsupport.AbstractIntegrationTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import tools.jackson.databind.SerializationFeature
import tools.jackson.databind.json.JsonMapper
import java.io.File

/**
 * `backend/openapi.json` is the contract the web generates its client from (API_CONVENTIONS.md, section 13).
 * This test fails when the committed file differs from what the controllers produce.
 *
 * The file is never edited or merged by hand (ADR-0013, "Shared files"). After changing an endpoint, or to
 * settle a merge conflict in the file, regenerate it:
 *
 *     ./gradlew :app:test --tests '*OpenApiSnapshotTest' -PupdateApiSnapshot
 *
 * Object keys are sorted, so two people adding endpoints change different lines.
 */
@SpringBootTest(classes = [BbaApplication::class])
@AutoConfigureMockMvc
class OpenApiSnapshotTest : AbstractIntegrationTest() {
    @Autowired
    private lateinit var mockMvc: MockMvc

    private val snapshot = File("openapi.json")
    private val json =
        JsonMapper
            .builder()
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .enable(SerializationFeature.INDENT_OUTPUT)
            .build()

    @Test
    fun `the committed OpenAPI snapshot is what the build produces`() {
        val served =
            mockMvc
                .perform(get("/v3/api-docs"))
                .andExpect(status().isOk)
                .andReturn()
                .response.contentAsString
        val document = json.readValue(served, LinkedHashMap::class.java)
        // Where the document was served from is not part of the contract.
        document.remove("servers")
        val current = json.writeValueAsString(document).replace("\r\n", "\n") + "\n"

        if (System.getProperty("updateApiSnapshot") != null) {
            snapshot.writeText(current)
            return
        }
        assertEquals(
            if (snapshot.exists()) snapshot.readText() else "",
            current,
            "backend/openapi.json is out of date: run ./gradlew :app:test --tests '*OpenApiSnapshotTest' -PupdateApiSnapshot",
        )
    }
}
