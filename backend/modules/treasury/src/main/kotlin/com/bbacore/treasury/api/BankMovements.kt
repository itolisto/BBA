package com.bbacore.treasury.api

import java.time.LocalDate
import java.util.UUID

/**
 * One bank movement as other modules see it (UC-TRE-012): the bank account it is recorded on, its kind (`DEPOSITO`,
 * `NOTA_CREDITO_BANCARIA`, `NOTA_DEBITO_BANCARIA`, `TRANSFERENCIA`), its amount in cents, the other account of the entry (null for a
 * transfer between bank accounts), its date and its status (`REGISTRADO` or `ANULADO`).
 */
data class BankMovementRef(
    val id: UUID,
    val bankAccountId: UUID,
    val kind: String,
    val amount: Long,
    val counterpartAccountId: UUID?,
    val date: LocalDate,
    val status: String,
    val concept: String,
)

/**
 * The bank movements of the request's tenant, for the modules whose documents name one (`sales`: a returned cheque's fee is charged for
 * exactly the bank's debit note it links, UC-SAL-029 A1, BR-SAL-037). It joins the caller's transaction; `treasury` writes its own table.
 */
interface BankMovements {
    /**
     * The movement [id], or null when it is not a movement of the tenant. With [forShare] the row is locked `FOR SHARE` until the end of
     * the caller's transaction, so its void waits: the caller locks the document that names it first, as the lock order of its use case
     * says.
     */
    fun find(
        id: UUID,
        forShare: Boolean = false,
    ): BankMovementRef?
}

/**
 * Since slice 15c (BR-SAL-037): implemented by an upper module that holds a bank movement, `sales`' returned-cheque fee notes. Asked by
 * the void of a movement (UC-TRE-008) once it has the movement locked; it throws its own `ApiException` to refuse. The database refuses
 * it as well (`bank_movement_fee_hold_tg`).
 */
interface BankMovementHolds {
    fun refuseVoid(movementId: UUID)
}
