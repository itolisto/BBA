package com.bbacore.auth

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import java.util.HexFormat
import java.util.UUID

/** UC-AUTH-001, E1: what the security log says about a failed sign-in that has no company to be recorded in. */
@ExtendWith(OutputCaptureExtension::class)
class SignInLogApiTest : AuthApiTest() {
    @Test
    fun `TC-AUTH-001-32 the security log never holds the email of a failed sign-in, not even hashed`(output: CapturedOutput) {
        val email = "nadie-${UUID.randomUUID()}@example.test"
        val client = client()

        client.signIn(email, wrongPassword).expectError(401, "AUTH_INVALID_CREDENTIALS")

        val line = output.all.lines().single { it.contains("com.bbacore.security") && it.contains("auth.sign_in_failed") }
        assertTrue(line.contains("address=${client.address}"), line)
        assertFalse(line.contains(email.substringBefore("@")), line)
        assertFalse(line.contains("emailHash"), line)
        val digest = HexFormat.of().formatHex(sha256(email))
        assertFalse((8..digest.length).any { line.contains(digest.take(it)) }, "no prefix of the email's SHA-256 is logged: $line")
    }
}
