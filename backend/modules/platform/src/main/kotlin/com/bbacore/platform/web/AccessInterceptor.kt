package com.bbacore.platform.web

import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.security.AuthenticatedOnly
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.PermissionRegistry
import com.bbacore.platform.api.security.PublicEndpoint
import com.bbacore.platform.api.security.RequiresPermission
import com.bbacore.platform.api.security.SessionCookies
import jakarta.servlet.DispatcherType
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.beans.factory.SmartInitializingSingleton
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.context.annotation.Lazy
import org.springframework.core.MethodParameter
import org.springframework.http.HttpHeaders
import org.springframework.stereotype.Component
import org.springframework.util.AntPathMatcher
import org.springframework.web.bind.support.WebDataBinderFactory
import org.springframework.web.context.request.NativeWebRequest
import org.springframework.web.method.HandlerMethod
import org.springframework.web.method.support.HandlerMethodArgumentResolver
import org.springframework.web.method.support.ModelAndViewContainer
import org.springframework.web.servlet.HandlerInterceptor
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping
import java.security.MessageDigest

internal const val BASE_PACKAGE = "com.bbacore"

/** What a controller method declares with its access annotation. */
internal sealed interface Access {
    data object Public : Access

    data object Authenticated : Access

    data class Permission(
        val code: String,
    ) : Access

    companion object {
        /** The access of [handler], or null when it does not carry exactly one access annotation. */
        fun of(handler: HandlerMethod): Access? {
            val declared =
                listOfNotNull(
                    handler.getMethodAnnotation(PublicEndpoint::class.java)?.let { Public },
                    handler.getMethodAnnotation(AuthenticatedOnly::class.java)?.let { Authenticated },
                    handler.getMethodAnnotation(RequiresPermission::class.java)?.let { Permission(it.value) },
                )
            return declared.singleOrNull()
        }

        fun isOurs(handler: HandlerMethod) = handler.beanType.name.startsWith("$BASE_PACKAGE.")
    }
}

/**
 * Checks 3 and 5 of "Every authenticated request", and the order of all five: no session answers `401`
 * before anything else, then CSRF on a non-GET, then the permission. It runs before the body is read, so a
 * request that may not be made is never parsed.
 *
 * Denies by default: a handler of ours without an access annotation is refused (and stops the start-up, see
 * [AccessDeclarationCheck]); a handler of a library is served only on a configured open path.
 */
@Component
internal class AccessInterceptor(
    private val properties: HttpProperties,
) : HandlerInterceptor {
    private val paths = AntPathMatcher()
    private val safeMethods = setOf("GET", "HEAD", "OPTIONS", "TRACE")

    override fun preHandle(
        request: HttpServletRequest,
        response: HttpServletResponse,
        handler: Any,
    ): Boolean {
        // The error page is rendered for a request that was already refused or failed.
        if (request.dispatcherType == DispatcherType.ERROR) return true
        // Not a controller method: the static-resource handler, which has nothing to serve and answers 404.
        if (handler !is HandlerMethod) return true

        if (!Access.isOurs(handler)) {
            if (properties.openPaths.any { paths.match(it, request.requestURI) }) return true
            throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        }

        val session = SessionFilter.sessionOf(request)
        when (val access = Access.of(handler) ?: error("${handler.shortLogMessage} declares no access")) {
            Access.Public -> checkCsrf(request)
            Access.Authenticated -> {
                session ?: throw ApiException(AccessErrorCode.AUTH_UNAUTHENTICATED)
                checkCsrf(request)
            }
            is Access.Permission -> {
                session ?: throw ApiException(AccessErrorCode.AUTH_UNAUTHENTICATED)
                checkCsrf(request)
                if (access.code !in session.permissions) {
                    throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to access.code))
                }
            }
        }
        return true
    }

    /**
     * ADR-0006: on every non-GET, the `Origin` is the application's and the `X-XSRF-TOKEN` header equals the
     * `XSRF-TOKEN` cookie. Another site can make the browser send the cookies, but it can neither read the
     * cookie to copy it into a header nor change its own `Origin`.
     */
    private fun checkCsrf(request: HttpServletRequest) {
        if (request.method in safeMethods) return
        val origin = request.getHeader(HttpHeaders.ORIGIN)
        val header = request.getHeader(SessionCookies.XSRF_HEADER)
        val cookie = request.cookies?.firstOrNull { it.name == SessionCookies.XSRF }?.value
        val originAllowed = origin != null && origin in properties.allowedOrigins
        val tokenMatches =
            !header.isNullOrEmpty() &&
                !cookie.isNullOrEmpty() &&
                MessageDigest.isEqual(header.toByteArray(), cookie.toByteArray())
        if (!originAllowed || !tokenMatches) throw ApiException(GenericErrorCode.CSRF_TOKEN_INVALID)
    }
}

/**
 * Stops the application from starting when an endpoint of ours does not say who may call it, or asks for a
 * permission no module declares. An endpoint is therefore never open because someone forgot an annotation.
 */
@Component
internal class AccessDeclarationCheck(
    @param:Lazy @param:Qualifier("requestMappingHandlerMapping") private val mappings: RequestMappingHandlerMapping,
    private val permissions: PermissionRegistry,
) : SmartInitializingSingleton {
    override fun afterSingletonsInstantiated() {
        val problems =
            mappings.handlerMethods.values.filter { Access.isOurs(it) }.mapNotNull { handler ->
                when (val access = Access.of(handler)) {
                    null -> "${handler.shortLogMessage}: exactly one of @RequiresPermission, @AuthenticatedOnly, @PublicEndpoint"
                    is Access.Permission ->
                        "${handler.shortLogMessage}: permission '${access.code}' is declared by no PermissionCode enum"
                            .takeUnless { permissions.isDeclared(access.code) }
                    else -> null
                }
            }
        check(problems.isEmpty()) { "Endpoints without a valid access declaration:\n" + problems.sorted().joinToString("\n") }
    }
}

/** Lets a controller method take the request's [CurrentSession] as a parameter. */
@Component
internal class CurrentSessionArgumentResolver : HandlerMethodArgumentResolver {
    override fun supportsParameter(parameter: MethodParameter) = parameter.parameterType == CurrentSession::class.java

    override fun resolveArgument(
        parameter: MethodParameter,
        mavContainer: ModelAndViewContainer?,
        webRequest: NativeWebRequest,
        binderFactory: WebDataBinderFactory?,
    ): Any =
        webRequest.getNativeRequest(HttpServletRequest::class.java)?.let { SessionFilter.sessionOf(it) }
            ?: throw ApiException(AccessErrorCode.AUTH_UNAUTHENTICATED)
}
