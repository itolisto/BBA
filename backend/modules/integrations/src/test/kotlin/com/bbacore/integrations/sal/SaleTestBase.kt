package com.bbacore.integrations.sal

import com.bbacore.integrations.api.SimulatedMode
import com.bbacore.integrations.fel.SimulatedFelCertifier
import com.bbacore.sales.api.FelOutboxJob
import com.bbacore.testsupport.AbstractApiTest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.springframework.beans.factory.annotation.Autowired
import java.time.Duration

/**
 * The sale invoices' api tests (UC-SAL-001..004 and the 7b-1 changes they cause). They live in `integrations`, where the simulated
 * certifier is: a `sales` test cannot reach a module above it (`ModuleDependencyTest`), and an issue needs a certifier (BR-INT-006).
 */
abstract class SaleTestBase : AbstractApiTest() {
    @Autowired
    internal lateinit var certifier: SimulatedFelCertifier

    @Autowired
    internal lateinit var worker: FelOutboxJob

    @BeforeEach
    fun readyCertifier() {
        certifier.ready()
    }

    @AfterEach
    fun resetCertifier() {
        certifier.ready()
    }

    internal fun company(
        roles: Boolean = true,
        years: List<Int>? = null,
    ): SalesCompany {
        val signer = { tenant: java.util.UUID, permissions: Array<out String> -> signedIn(tenant, *permissions) }
        return if (years == null) SalesCompany(clock, signer, roles) else SalesCompany(clock, signer, roles, years)
    }

    /** The receipts of [company] (UC-SAL-006..010): its collectors, finance manager and reader, each signed in on first use. */
    internal fun desk(company: SalesCompany): ReceiptDesk = ReceiptDesk(company) { permissions -> signedIn(company.tenant, *permissions) }

    /** The cash sessions of [company] (UC-POS-001..006, 7d): the till's people, each signed in on first use; no session opened for it. */
    internal fun till(company: SalesCompany): com.bbacore.integrations.pos.PosDesk =
        com.bbacore.integrations.pos
            .PosDesk(company) { permissions -> signedIn(company.tenant, *permissions) }

    internal fun mode(mode: SimulatedMode) {
        certifier.mode = mode
    }

    /** How far each worker run has moved the clock so far: each run sees a later time than the last one's backoff. */
    private var shift: Duration = Duration.ZERO

    @BeforeEach
    fun resetShift() {
        shift = Duration.ZERO
    }

    /**
     * One run of the worker for [company] only (the other tests' companies are left alone), [after] later than the previous run, past
     * any backoff and claim. The clock goes back afterwards, so the signed-in clients' tokens stay valid.
     */
    internal fun runWorkerFor(
        company: SalesCompany,
        after: Duration = Duration.ofMinutes(61),
    ): Int {
        shift = shift.plus(after)
        clock.advance(shift)
        try {
            return worker.runFor(company.tenant)
        } finally {
            clock.advance(shift.negated())
        }
    }
}
