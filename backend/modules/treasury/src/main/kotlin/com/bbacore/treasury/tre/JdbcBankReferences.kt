package com.bbacore.treasury.tre

import com.bbacore.kernel.UuidV7
import com.bbacore.ledger.api.DocumentRef
import com.bbacore.ledger.api.DocumentType
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.treasury.api.BankReferences
import com.bbacore.treasury.api.VoucherKind
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.util.UUID

/**
 * `treasury.api.BankReferences` over `bank_reference` (migration `tre_bank_reference`), in the caller's transaction. The key is the
 * database's `bank_reference_key`, the one definition of BR-PAY-016's key. A claim inserts with `ON CONFLICT DO NOTHING` on the
 * partial unique index of live claims, so a concurrent claim of the same key waits for the other transaction and, once it commits,
 * finds its holder and refuses with a code, never a database error.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class JdbcBankReferences(
    private val jdbc: JdbcClient,
    private val clock: Clock,
) : BankReferences {
    override fun holder(
        bankAccountId: UUID,
        kind: VoucherKind,
        reference: String,
    ): DocumentRef? =
        jdbc
            .sql(
                "SELECT document_type, document_id FROM bank_reference WHERE tenant_id = :tenant AND bank_account_id = :bank " +
                    "AND voucher_kind = :kind AND reference_key = bank_reference_key(:kind, :reference) AND released_at IS NULL",
            ).param("tenant", TenantContext.require())
            .param("bank", bankAccountId)
            .param("kind", kind.name)
            .param("reference", reference)
            .query { rs, _ ->
                DocumentRef(DocumentType.valueOf(rs.getString("document_type")), rs.getObject("document_id", UUID::class.java))
            }.optional()
            .orElse(null)

    override fun claim(
        bankAccountId: UUID,
        kind: VoucherKind,
        reference: String,
        document: DocumentRef,
        actor: UUID,
    ) {
        holder(bankAccountId, kind, reference)?.let { if (it != document) throw duplicate(it) else return }
        val now = clock.instant()
        val inserted =
            jdbc
                .sql(
                    "INSERT INTO bank_reference (id, tenant_id, bank_account_id, voucher_kind, reference_key, document_type, " +
                        "document_id, created_at, created_by) VALUES (:id, :tenant, :bank, :kind, bank_reference_key(:kind, :reference), " +
                        ":type, :document, :now, :actor) " +
                        "ON CONFLICT (tenant_id, bank_account_id, voucher_kind, reference_key) WHERE released_at IS NULL DO NOTHING",
                ).param("id", UuidV7.generate(now))
                .param("tenant", TenantContext.require())
                .param("bank", bankAccountId)
                .param("kind", kind.name)
                .param("reference", reference)
                .param("type", document.type.name)
                .param("document", document.id)
                .param("now", now.toSqlTimestamp())
                .param("actor", actor)
                .update()
        if (inserted == 0) {
            // A claim of the same key committed while this one waited on the index.
            val other = holder(bankAccountId, kind, reference)
            if (other != document) throw duplicate(other)
        }
    }

    override fun release(
        document: DocumentRef,
        actor: UUID,
    ) {
        jdbc
            .sql(
                "UPDATE bank_reference SET released_at = :now, released_by = :actor WHERE tenant_id = :tenant " +
                    "AND document_type = :type AND document_id = :document AND released_at IS NULL",
            ).param("tenant", TenantContext.require())
            .param("type", document.type.name)
            .param("document", document.id)
            .param("now", clock.instant().toSqlTimestamp())
            .param("actor", actor)
            .update()
    }

    override fun release(
        document: DocumentRef,
        kind: VoucherKind,
        actor: UUID,
    ) {
        jdbc
            .sql(
                "UPDATE bank_reference SET released_at = :now, released_by = :actor WHERE tenant_id = :tenant " +
                    "AND document_type = :type AND document_id = :document AND voucher_kind = :kind AND released_at IS NULL",
            ).param("tenant", TenantContext.require())
            .param("type", document.type.name)
            .param("document", document.id)
            .param("kind", kind.name)
            .param("now", clock.instant().toSqlTimestamp())
            .param("actor", actor)
            .update()
    }

    override fun replace(
        bankAccountId: UUID,
        kind: VoucherKind,
        reference: String,
        document: DocumentRef,
        actor: UUID,
    ) {
        if (holder(bankAccountId, kind, reference) == document) return
        release(document, actor)
        claim(bankAccountId, kind, reference, document, actor)
    }

    private fun duplicate(holder: DocumentRef?) =
        ApiException(
            TreErrorCode.TRE_REFERENCE_DUPLICATE,
            if (holder == null) emptyMap() else mapOf("documentType" to holder.type.name, "documentId" to holder.id.toString()),
        )
}
