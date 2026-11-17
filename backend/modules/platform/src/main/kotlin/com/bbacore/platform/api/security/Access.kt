package com.bbacore.platform.api.security

/*
 * Who may call an endpoint. Every controller method carries exactly one of these three annotations; the
 * application does not start otherwise, so an endpoint can never be open by omission.
 *
 * The checks run in the order of UseCase-AUTH.md, "Every authenticated request": session, CSRF on a non-GET,
 * then the permission.
 */

/** A session whose profile grants [value], a code of PERMISSIONS.md declared by a module's `PermissionCode` enum. */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
annotation class RequiresPermission(
    val value: String,
)

/** Any session, whatever the profile. */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
annotation class AuthenticatedOnly

/** No session needed. A non-GET is still checked for CSRF. Each use is justified in its use case. */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
annotation class PublicEndpoint
