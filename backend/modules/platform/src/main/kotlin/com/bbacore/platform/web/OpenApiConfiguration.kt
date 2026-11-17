package com.bbacore.platform.web

import io.swagger.v3.core.converter.ModelConverters
import io.swagger.v3.oas.models.Components
import io.swagger.v3.oas.models.OpenAPI
import io.swagger.v3.oas.models.info.Info
import org.springdoc.core.customizers.OpenApiCustomizer
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/**
 * The OpenAPI document (API_CONVENTIONS.md, section 13). It is generated from the controllers; the committed
 * snapshot `backend/openapi.json` is the contract, and the web generates its client from it, one service per
 * tag. A controller's tag is its use-case prefix (`AUTH`, `COA`).
 */
@Configuration(proxyBeanMethods = false)
internal class OpenApiConfiguration {
    @Bean
    fun openApi(): OpenAPI = OpenAPI().info(Info().title("BBA CORE API").version("v1")).components(Components())

    /**
     * Every error has the same body (section 11), so it is described once as a schema instead of on every
     * operation. Which codes an endpoint returns is in its use case.
     */
    @Bean
    fun errorEnvelopeSchema() =
        OpenApiCustomizer { api ->
            // `true` is the OpenAPI 3.1 resolver, the one springdoc itself uses; readAll also returns the schemas it refers to.
            ModelConverters.getInstance(true).readAll(ApiErrorBody::class.java).forEach { (name, schema) ->
                api.components.addSchemas(name, schema)
            }
        }
}
