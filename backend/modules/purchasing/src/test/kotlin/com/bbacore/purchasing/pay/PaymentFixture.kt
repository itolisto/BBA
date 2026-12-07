package com.bbacore.purchasing.pay

import com.bbacore.purchasing.pur.ifMatch
import com.bbacore.purchasing.pur.key
import com.bbacore.purchasing.pur.read
import com.bbacore.testsupport.TestClient
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

internal const val PAYMENTS = "/api/v1/supplier-payments"
internal const val PAY_PREPARE = "payment.prepare"
internal const val PAY_APPROVE = "payment.approve"
internal const val PAY_VOID = "payment.void"

private val referenceCounter = AtomicInteger()

/**
 * A payment reference unique to the run: 14 digits of a fixed width, so it is a cheque number (BR-PAY-016: digits only) and two of
 * them never differ only in leading zeros.
 */
internal fun reference(): String = "%09d%05d".format(System.nanoTime() % 1_000_000_000, referenceCounter.incrementAndGet() % 100_000)

/**
 * The supplier payments of a [PayCompany] (UC-PAY-006..011): its people, each signed in on first use, and the bodies and calls of
 * the payments' endpoints.
 */
internal class PaymentDesk(
    val c: PayCompany,
    private val signedIn: (UUID, Array<out String>) -> TestClient,
) {
    /** TESORERIA: prepares payments and reads what the payment page needs. */
    val treasurer by lazy { signedIn(c.tenant, arrayOf(PAY_READ, PAY_PREPARE, INV_READ, "supplier.read", "bank.read")) }

    /** FIN_GER: approves, rejects and voids payments, voids invoices. */
    val manager by lazy { signedIn(c.tenant, arrayOf(PAY_READ, PAY_APPROVE, PAY_VOID, INV_READ, INV_VOID)) }

    /** CONTADOR or AUDITOR: reads payments only. */
    val reader by lazy { signedIn(c.tenant, arrayOf(PAY_READ, INV_READ)) }

    fun person(vararg permissions: String): TestClient = signedIn(c.tenant, permissions)

    /** A preparation's body: [lines] are (invoice id, amount) pairs. */
    fun body(
        lines: List<Pair<String, Long>>,
        supplier: UUID = c.supplier,
        bank: UUID = c.bank,
        method: String = "CHEQUE",
        reference: String = reference(),
        date: LocalDate = c.today(),
        extra: String = "",
    ): String =
        """{"supplierId":"$supplier","bankAccountId":"$bank","method":"$method","reference":"$reference","paymentDate":"$date",""" +
            (if (extra.isEmpty()) "" else "$extra,") +
            """"lines":[${lines.joinToString(",") { (invoice, amount) -> """{"invoiceId":"$invoice","amount":$amount}""" }}]}"""

    fun prepare(
        body: String,
        by: TestClient = treasurer,
        key: Map<String, String> = key(),
    ): ResultActions = by.post(PAYMENTS, body, key)

    /** A prepared payment's id. */
    fun prepared(body: String): String = prepare(body).andExpect(status().isCreated).read("$.id")

    fun version(id: String): Long = reader.get("$PAYMENTS/$id").read<Number>("$.version").toLong()

    fun status(id: String): String = reader.get("$PAYMENTS/$id").read("$.status")

    fun approve(
        id: String,
        by: TestClient = manager,
        version: Long = version(id),
    ): ResultActions = by.post("$PAYMENTS/$id/approve", null, ifMatch(version))

    fun approved(id: String): ResultActions = approve(id).andExpect(status().isOk)

    /** A posted payment's id: prepared by the treasurer, approved by the manager. */
    fun posted(body: String): String = prepared(body).also { approved(it) }

    fun reject(
        id: String,
        reason: String = "Preparar de nuevo",
        by: TestClient = manager,
        version: Long = version(id),
    ): ResultActions = by.post("$PAYMENTS/$id/reject", """{"reason":"$reason"}""", ifMatch(version))

    fun void(
        id: String,
        reason: String = "Pagado desde la cuenta equivocada",
        by: TestClient = manager,
        version: Long = version(id),
    ): ResultActions = by.post("$PAYMENTS/$id/void", """{"reason":"$reason"}""", ifMatch(version))

    /** An invoice as UC-PAY-002 answers it to a payments reader. */
    fun invoice(id: String): ResultActions = reader.get("$INVOICES/$id")

    fun balanceOf(invoice: String): Long = invoice(invoice).read<Number>("$.balance").toLong()

    fun pendingOf(invoice: String): Long = invoice(invoice).read<Number>("$.pendingPayments").toLong()

    /**
     * A recorded invoice of [supplier] for [cents] (one expense line, no IVA credit), dated [date]; one dated before today is recorded
     * on its date (`recordedOn`), so the aging at a past date counts it (BR-PAY-007 as revised in slice 12c).
     */
    fun invoiceOf(
        cents: Long,
        supplier: UUID = c.supplier,
        date: LocalDate = c.today(),
        costCenter: UUID? = null,
    ): String {
        val body =
            c.body(
                listOf(c.expense(cents)),
                supplier = supplier,
                date = date,
                vatCredit = false,
                extra = costCenter?.let { """"costCenterId":"$it"""" } ?: "",
            )
        return if (date < c.today()) c.recordedOn(date, body) else c.recorded(body)
    }

    fun paymentRow(id: String): Map<String, Any?> = c.query("SELECT * FROM supplier_payment WHERE id = ?::uuid", id).single()

    fun entryOf(payment: String): Map<String, Any?> =
        c.query("SELECT * FROM journal_entry WHERE document_type = 'SUPPLIER_PAYMENT' AND document_id = ?::uuid", payment).single()

    fun hasMovements(bank: UUID): Boolean =
        c.query("SELECT has_movements FROM bank_account WHERE id = ?", bank).single()["has_movements"] as Boolean
}
