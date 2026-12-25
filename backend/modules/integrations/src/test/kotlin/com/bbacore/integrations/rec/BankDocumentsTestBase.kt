package com.bbacore.integrations.rec

import com.bbacore.integrations.pos.PosDesk
import com.bbacore.integrations.sal.SaleTestBase
import com.bbacore.integrations.sal.SalesCompany
import com.bbacore.integrations.sal.body
import com.bbacore.integrations.sal.ifMatch
import com.bbacore.integrations.sal.key
import com.bbacore.integrations.sal.read
import com.bbacore.testsupport.TestClient
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDate
import java.util.UUID

/**
 * The documents of `purchasing`, `sales` and `treasury` that touch the company's bank account, and its reconciliation, for the tests
 * above both modules: the reconciliation's (`ReconciliationDocumentsApiTest`) and the closed month's (`ClosedMonthDocumentsApiTest`,
 * slice 13b). A [Bank]'s people are signed in when it is built: after the clock moves past their session, build another over the
 * same company.
 */
abstract class BankDocumentsTestBase : SaleTestBase() {
    /** A company of the sales fixture with the people and the documents of the reconciliation. */
    internal inner class Bank(
        val c: SalesCompany = company(),
        supplierId: UUID? = null,
    ) {
        val till: PosDesk = till(c)
        val desk = desk(c)
        val reconciler: TestClient = signedIn(c.tenant, "bank.read", "bank.reconcile", "bank_movement.create")
        val approver: TestClient = signedIn(c.tenant, "bank.read", "bank.approve", "bank_movement.void")
        val accountant: TestClient = signedIn(c.tenant, "journal.post", "journal.read")
        val journalVoider: TestClient = signedIn(c.tenant, "journal.read", "journal.void")
        val payer: TestClient = signedIn(c.tenant, "payment.read", "payment.prepare", "supplier_invoice.read", "supplier.read", "bank.read")
        val payApprover: TestClient = signedIn(c.tenant, "payment.read", "payment.approve", "payment.void", "supplier_invoice.read")
        val buyer: TestClient = signedIn(c.tenant, "supplier_invoice.read", "supplier_invoice.post")
        val supplier: UUID by lazy { supplierId ?: supplier() }

        fun day(n: Int): LocalDate = LocalDate.of(2026, 11, n)

        fun entryOf(
            type: String,
            id: Any,
        ): UUID =
            c
                .query(
                    "SELECT id FROM journal_entry WHERE document_type = ? AND document_id = ?::uuid AND document_purpose = 'MAIN'",
                    type,
                    id.toString(),
                ).single()["id"] as UUID

        // ---- documents ----------------------------------------------------------------------------------------------------------

        fun movement(
            amount: Long,
            date: LocalDate,
            reference: String = "MOV-${UUID.randomUUID().toString().take(6)}",
        ): UUID {
            val kind = if (amount > 0) "DEPOSITO" else "NOTA_DEBITO_BANCARIA"
            val other = if (amount > 0) "111020115" else "613010102"
            val body =
                """{"kind":"$kind","bankAccountId":"${c.bank}","date":"$date","amount":${kotlin.math.abs(
                    amount,
                )},"bankReference":"$reference",""" +
                    """"concept":"Movimiento","counterpartAccountId":"${c.account(other)}"}"""
            return UUID.fromString(reconciler.post("/api/v1/bank-movements", body, key()).andExpect(status().isCreated).read("$.id"))
        }

        fun manual(
            amount: Long,
            date: LocalDate,
        ): UUID {
            val bank = """{"accountId":"${c.account("111020101")}","debit":${maxOf(amount, 0)},"credit":${maxOf(-amount, 0)}}"""
            val other = """{"accountId":"${c.account("311010101")}","debit":${maxOf(-amount, 0)},"credit":${maxOf(amount, 0)}}"""
            return UUID.fromString(
                accountant
                    .post("/api/v1/journal-entries", """{"date":"$date","concept":"Manual","lines":[$bank,$other]}""", key())
                    .andExpect(status().isCreated)
                    .read("$.id"),
            )
        }

        /** A posted supplier invoice of one expense line of [amount] cents, dated [date]; answers its id. */
        fun invoice(
            amount: Long,
            date: LocalDate = day(1),
        ): String {
            c.role("SUPPLIERS", "211010101")
            return buyer
                .post(
                    "/api/v1/supplier-invoices",
                    """{"supplierId":"$supplier","dteType":"FACT","dteSeries":"A1","dteNumber":"D${UUID.randomUUID().toString().take(
                        8,
                    )}",""" +
                        """"invoiceDate":"$date","branchId":"${c.b1}","vatCredit":false,""" +
                        """"lines":[{"kind":"GASTO","description":"Servicio","accountId":"${c.account("612010109")}",""" +
                        """"quantity":1000,"unitPrice":$amount}]}""",
                    key(),
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        }

        /** A posted payment of [amount] cents by cheque [cheque], dated [date], of an invoice dated [invoiceDate]; answers its id. */
        fun payment(
            amount: Long,
            cheque: String,
            date: LocalDate = c.today(),
            invoiceDate: LocalDate = day(1),
        ): String {
            val invoice = invoice(amount, invoiceDate)
            val id =
                payer
                    .post(
                        "/api/v1/supplier-payments",
                        """{"supplierId":"$supplier","bankAccountId":"${c.bank}","method":"CHEQUE","reference":"$cheque",""" +
                            """"paymentDate":"$date","lines":[{"invoiceId":"$invoice","amount":$amount}]}""",
                        key(),
                    ).andExpect(status().isCreated)
                    .read<String>("$.id")
            payApprover.post("/api/v1/supplier-payments/$id/approve", null, ifMatch(paymentVersion(id))).andExpect(status().isOk)
            return id
        }

        fun paymentVersion(id: String): Long = payApprover.get("/api/v1/supplier-payments/$id").read<Number>("$.version").toLong()

        /** A cash sale of [amount] to [customer], received on the bank account; answers its id. */
        fun bankSale(
            amount: Long,
            customer: UUID,
        ): String =
            c.issued(
                c.body(
                    listOf(c.line(c.service, 1000, amount)),
                    customer = customer,
                    condition = "CONTADO",
                    extra = """"receivedIn":{"kind":"BANK_ACCOUNT","bankAccountId":"${c.bank}","reference":"TRF-15B"}""",
                ),
            )

        /** A receipt by transfer into the bank account collecting a credit sale of [amount]; answers its id. */
        fun receipt(amount: Long): String {
            val sale = desk.sale(amount)
            return desk.recorded(
                desk.body(listOf(sale to amount), form = "TRANSFERENCIA", bank = c.bank, reference = "TRF-${(100_000..999_999).random()}"),
            )
        }

        // ---- the reconciliation -------------------------------------------------------------------------------------------------

        fun import(
            lines: List<Pair<LocalDate, Long>>,
            opening: Long? = 0,
            references: List<String?> = lines.map { null },
            month: Int = 11,
        ): UUID {
            val body =
                """{"year":2026,"month":$month,"source":"MANUAL",""" + (opening?.let { """"openingBalance":$it,""" } ?: "") +
                    """"lines":[${lines.mapIndexed { i, (d, a) ->
                        """{"date":"$d","amount":$a""" + (references[i]?.let { ""","reference":"$it"""" } ?: "") + "}"
                    }.joinToString(",")}]}"""
            val result = reconciler.post("/api/v1/bank-accounts/${c.bank}/statements", body, key())
            check(result.andReturn().response.status in setOf(200, 201)) { result.body() }
            return UUID.fromString(result.read("$.id"))
        }

        fun lineId(
            statement: UUID,
            amount: Long,
        ): UUID =
            c
                .query(
                    "SELECT id FROM bank_statement_line WHERE statement_id = ? AND amount = ? AND status = 'PENDIENTE' ORDER BY id LIMIT 1",
                    statement,
                    amount,
                ).single()["id"] as UUID

        fun match(
            statement: UUID,
            line: UUID,
            entry: UUID,
        ): ResultActions =
            reconciler.post(
                "/api/v1/bank-statements/$statement/matches",
                """{"lineIds":["$line"],"items":[{"entryId":"$entry","lineNo":${bankLineNo(entry)}}]}""",
                key(),
            )

        fun matched(
            statement: UUID,
            amount: Long,
            entry: UUID,
        ): UUID = UUID.fromString(match(statement, lineId(statement, amount), entry).andExpect(status().isCreated).read("$.id"))

        /** The line of [entry] on the bank's ledger account. */
        fun bankLineNo(entry: UUID): Int =
            c
                .query("SELECT line_no FROM journal_entry_line WHERE entry_id = ? AND account_id = ?", entry, c.account("111020101"))
                .single()["line_no"] as Int

        fun statementVersion(statement: UUID): Long =
            (c.query("SELECT version FROM bank_statement WHERE id = ?", statement).single()["version"] as Number).toLong()

        fun close(
            statement: UUID,
            closing: Long,
        ): ResultActions =
            reconciler.post(
                "/api/v1/bank-statements/$statement/close",
                """{"closingBalance":$closing}""",
                ifMatch(statementVersion(statement)),
            )

        fun reopen(statement: UUID): ResultActions =
            approver.post("/api/v1/bank-statements/$statement/reopen", """{"reason":"Corregir"}""", ifMatch(statementVersion(statement)))

        /** An active supplier taken through its round, as the owner role (`SalePurchaseVoidApiTest`'s fixture). */
        private fun supplier(): UUID {
            val id = UUID.randomUUID()
            val round = UUID.randomUUID()

            fun step(kind: String) =
                "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) VALUES ('${c.tenant}', '$round', '$kind', " +
                    "'${UUID.randomUUID()}', now())"
            c.owner(
                "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) " +
                    "VALUES ('$round', '${c.tenant}', 'SUPPLIER', '$id', 1, now())",
                step("SUBMIT"),
                "INSERT INTO supplier (id, tenant_id, code, status, current_round_id, legal_name, nit, isr_regime, " +
                    "vat_regime, isr_withholding_mode, isr_paid_directly, usual_purchase_type, currency, payment_method, " +
                    "bank_account_type, credit_limit, credit_days, fiscal_verified, legal_docs_reviewed, due_diligence_done, " +
                    "conflict_of_interest_reviewed, created_by, updated_by) VALUES ('$id', '${c.tenant}', 'PRV-2026-000901', " +
                    "'PENDIENTE_VALIDACION', '$round', 'Distribuidora La Fe, S.A.', '7300001', 'UTILIDADES', 'GENERAL_12', 'NO_APLICA', " +
                    "false, 'INVENTARIO', 'GTQ', 'CHEQUE', 'MONETARIA', 0, 30, true, true, true, true, " +
                    "'${UUID.randomUUID()}', '${UUID.randomUUID()}')",
                step("VALIDATE"),
                "UPDATE supplier SET status = 'PENDIENTE_APROBACION', version = version + 1 WHERE id = '$id'",
                step("APPROVE"),
                "UPDATE supplier SET status = 'ACTIVO', version = version + 1 WHERE id = '$id'",
            )
            return id
        }
    }
}
