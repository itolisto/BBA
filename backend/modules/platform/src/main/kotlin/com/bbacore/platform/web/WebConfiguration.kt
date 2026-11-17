package com.bbacore.platform.web

import com.bbacore.platform.api.http.CookiePolicy
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.web.SecurityFilterChain
import org.springframework.web.method.support.HandlerMethodArgumentResolver
import org.springframework.web.servlet.config.annotation.InterceptorRegistry
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer
import java.time.Clock

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(HttpProperties::class)
internal class WebConfiguration(
    private val accessInterceptor: AccessInterceptor,
    private val currentSessionResolver: CurrentSessionArgumentResolver,
) : WebMvcConfigurer {
    override fun addInterceptors(registry: InterceptorRegistry) {
        registry.addInterceptor(accessInterceptor)
    }

    override fun addArgumentResolvers(resolvers: MutableList<HandlerMethodArgumentResolver>) {
        resolvers += currentSessionResolver
    }
}

@Configuration(proxyBeanMethods = false)
internal class PlatformBeans {
    @Bean
    fun cookiePolicy(properties: HttpProperties) = CookiePolicy(secure = properties.secureCookies)

    @Bean
    fun clientAddressResolver(properties: HttpProperties) = ClientAddressResolver.fromSetting(properties.trustedProxies)

    /** The one clock: every session, lock and audit time the application decides comes from it. */
    @Bean
    fun clock(): Clock = Clock.systemUTC()

    /**
     * Spring Security contributes the response headers (no caching, no sniffing, no framing) and its request
     * firewall, and nothing else: there is no HTTP session, no form or basic login and no logout page.
     *
     * Who may call what is decided per endpoint by its access annotation ([AccessInterceptor]), not by URL
     * patterns here: a central pattern list is a file every developer would edit (ADR-0013), and it cannot
     * express a permission code. CSRF is our own check for the same reason: it has to run after the session
     * check and before the permission check.
     */
    @Bean
    fun securityFilterChain(http: HttpSecurity): SecurityFilterChain =
        http
            .csrf { it.disable() }
            .sessionManagement { it.sessionCreationPolicy(SessionCreationPolicy.STATELESS) }
            .formLogin { it.disable() }
            .httpBasic { it.disable() }
            .logout { it.disable() }
            .requestCache { it.disable() }
            .authorizeHttpRequests { it.anyRequest().permitAll() }
            .build()
}
