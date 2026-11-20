package com.bbacore.auth

import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestMail
import com.bbacore.testsupport.TestPerson
import com.bbacore.testsupport.TestTenants
import com.bbacore.testsupport.TestUsers
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/** What the tests of UC-AUTH-005..014 share: a company with an administrator, invitations, and the links in their emails. */
abstract class UserApiTest : AuthApiTest() {
    /** A company with an administrator signed in, whose profile grants the four codes of users and profiles. */
    protected inner class Company(
        name: String = "Empresa ${UUID.randomUUID()}",
    ) {
        val tenant: UUID = TestTenants.create(name)
        val adminProfile: UUID = TestUsers.createProfile(tenant, "ADMIN_${suffix()}", *ADMIN_CODES)
        val viewerProfile: UUID = TestUsers.createProfile(tenant, "VER_${suffix()}", "account.read")
        val adminPerson: TestPerson = TestUsers.createPerson()
        val adminId: UUID = TestUsers.addUser(adminPerson, tenant, adminProfile, name = "Administradora")
        val admin: TestClient = client().also { it.signIn(adminPerson.email).andExpect(status().isOk) }

        /** `POST /users` as the administrator. */
        fun invite(
            email: String,
            name: String = "Persona Invitada",
            profileId: UUID = viewerProfile,
            key: String = UUID.randomUUID().toString(),
        ): ResultActions =
            admin.post(
                "/api/v1/users",
                """{"name":"$name","email":"$email","profileId":"$profileId"}""",
                mapOf("Idempotency-Key" to key),
            )

        /** Invites [email] and answers the new user's id. */
        fun invited(
            email: String = newEmail(),
            name: String = "Persona Invitada",
            profileId: UUID = viewerProfile,
        ): UUID = UUID.fromString(invite(email, name, profileId).andExpect(status().isCreated).read<String>("$.id"))

        fun version(user: UUID): String = "\"" + admin.get("/api/v1/users/$user").read<Int>("$.version") + "\""
    }

    protected fun newEmail(): String = "persona-${UUID.randomUUID()}@example.test"

    /** The token of the last invitation emailed to [email]. */
    protected fun invitationToken(email: String): String = TestMail.last(email).token(UserService.INVITATION_PATH)

    /** The token of the last reset link emailed to [email]. */
    protected fun resetToken(email: String): String = TestMail.last(email).token("/restablecer")

    /** `POST /auth/invitations/accept` from a browser with no session. */
    protected fun accept(
        body: String,
        browser: TestClient = client(),
    ): ResultActions = browser.post("/api/v1/auth/invitations/accept", body)

    protected fun suffix() =
        UUID
            .randomUUID()
            .toString()
            .take(8)
            .uppercase()

    protected companion object {
        val ADMIN_CODES = arrayOf("user.read", "user.create", "user.update", "profile.read")
        const val NEW_PASSWORD = "una frase nueva y larga"
    }
}
