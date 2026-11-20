package com.bbacore.platform.tenant

import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.tenant.TenantSteps
import com.bbacore.platform.api.tenant.TenantTransaction
import jakarta.persistence.EntityManager
import jakarta.persistence.EntityManagerFactory
import org.hibernate.Session
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.orm.jpa.JpaTransactionManager
import org.springframework.orm.jpa.vendor.HibernateJpaDialect
import org.springframework.stereotype.Component
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import java.util.UUID

/**
 * Binds the thread's tenant to every transaction at the moment it begins (ADR-0004).
 *
 * `set_config(..., true)` is the `SET LOCAL` form: the value ends with the transaction, so a pooled
 * connection never carries a tenant to its next user. JPA and JdbcClient share the transaction's connection,
 * so both are bound.
 *
 * If binding fails, the transaction manager rolls back and closes what it opened (the exception leaves
 * `beginTransaction`, which is inside its own failure handling), so no half-bound transaction is left.
 */
internal class TenantBindingJpaDialect : HibernateJpaDialect() {
    override fun beginTransaction(
        entityManager: EntityManager,
        definition: TransactionDefinition,
    ): Any {
        val transactionData = super.beginTransaction(entityManager, definition)
        val tenantId = TenantContext.currentOrNull() ?: return transactionData
        entityManager.unwrap(Session::class.java).doWork { connection ->
            connection.prepareStatement("SELECT set_config('app.tenant_id', ?, true)").use { statement ->
                statement.setString(1, tenantId.toString())
                statement.execute()
            }
        }
        return transactionData
    }
}

/** The application's transaction manager: the standard JPA one with the tenant-binding dialect. */
internal class TenantBindingTransactionManager(
    entityManagerFactory: EntityManagerFactory,
) : JpaTransactionManager(entityManagerFactory) {
    override fun afterPropertiesSet() {
        // The parent copies the dialect of the EntityManagerFactory here, so ours is set after it.
        super.afterPropertiesSet()
        setJpaDialect(TenantBindingJpaDialect())
    }
}

@Configuration(proxyBeanMethods = false)
internal class TenantBindingConfiguration {
    // Declaring a transaction manager makes Spring Boot's own step back.
    @Bean
    fun transactionManager(entityManagerFactory: EntityManagerFactory): PlatformTransactionManager =
        TenantBindingTransactionManager(entityManagerFactory)
}

@Component
internal class TenantTransactionRunner(
    transactionManager: PlatformTransactionManager,
    private val jdbc: JdbcClient,
    private val entityManager: EntityManager,
) : TenantTransaction {
    private val template =
        TransactionTemplate(transactionManager).apply {
            propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW
        }

    override fun <T> execute(
        tenantId: UUID,
        block: () -> T,
    ): T =
        TenantContext.runAs(tenantId) {
            var result: Result<T>? = null
            template.executeWithoutResult { result = Result.success(block()) }
            result!!.getOrThrow()
        }

    override fun <T> executeAcross(block: (TenantSteps) -> T): T =
        TenantContext.runWithout {
            var result: Result<T>? = null
            template.executeWithoutResult { result = Result.success(block(steps)) }
            result!!.getOrThrow()
        }

    private val steps =
        object : TenantSteps {
            override fun <R> within(
                tenantId: UUID,
                step: () -> R,
            ): R =
                TenantContext.runAs(tenantId) {
                    bind(tenantId.toString())
                    // A step that throws is not unbound: its transaction rolls back, which ends the binding, and an unbind on an
                    // aborted transaction would fail and hide the step's own error. So a block must not catch a step's failure
                    // and go on.
                    val result = step().also { entityManager.flush() }
                    bind("")
                    result
                }
        }

    private fun bind(value: String) {
        jdbc
            .sql("SELECT set_config('app.tenant_id', :value, true)")
            .param("value", value)
            .query { _, _ -> Unit }
            .list()
    }
}
