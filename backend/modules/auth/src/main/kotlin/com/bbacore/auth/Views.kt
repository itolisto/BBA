package com.bbacore.auth

import java.time.Instant
import java.util.UUID

/** The current user as the web needs it (UC-AUTH-004). `user.id` is the user of the company, not the person. */
internal data class MeResponse(
    val user: UserView,
    val tenant: TenantView,
    /** Null for a user without a profile, who then has no permissions (BR-APR-006). */
    val profile: ProfileView?,
    /** Effective permission codes, sorted. They only drive what the web shows; every endpoint decides for itself. */
    val permissions: List<String>,
    val session: SessionView,
    /** The companies where the person is an active user, the current one included, by name then id (BR-AUTH-014). */
    val companies: List<TenantView>,
)

internal data class UserView(
    val id: UUID,
    val email: String,
    val name: String,
)

internal data class TenantView(
    val id: UUID,
    val name: String,
)

internal data class ProfileView(
    val id: UUID,
    val code: String,
    val name: String,
)

internal data class SessionView(
    val idleExpiresAt: Instant,
    val absoluteExpiresAt: Instant,
)

internal enum class SignInStatus { SIGNED_IN, TENANT_SELECTION_REQUIRED }

/** UC-AUTH-001: either the signed-in user in [me], or the companies to choose from in [tenants]. Never both. */
internal data class SignInResponse(
    val status: SignInStatus,
    val me: MeResponse?,
    val tenants: List<TenantView>?,
)

/** The body of `POST /auth/sign-in`, for the OpenAPI document. The controller reads the JSON itself (`JsonBody`). */
internal data class SignInRequest(
    val email: String,
    val password: String,
    /** Only for a person with several companies: the one to enter (BR-AUTH-005). */
    val tenantId: UUID?,
)

/** The body of `POST /auth/switch`, for the OpenAPI document (UC-AUTH-020). The controller reads the JSON itself (`JsonBody`). */
internal data class SwitchRequest(
    /** Another company where the person is an active user (BR-AUTH-014). */
    val tenantId: UUID,
    /** The person's password, typed again (V338:Q12; BR-AUTH-008). */
    val password: String,
)
