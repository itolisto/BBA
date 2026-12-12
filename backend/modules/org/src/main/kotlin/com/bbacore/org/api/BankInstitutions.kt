package com.bbacore.org.api

/** One bank of [BankInstitutions]: its stable code and the name shown. */
data class BankInstitution(
    val code: String,
    val name: String,
)

/**
 * The banks a bank account or a payee may be at (BR-PAY-042, slice 14b-5): a list in code, not a table, so `partners`, `treasury`
 * and `purchasing` (which all depend on `org`) share one set. A payment by ACH needs the payee's bank code to differ from the paying
 * account's, a payment by ELECTRONICO needs the same code; a payee with no code can be paid by neither.
 *
 * Provisional (to the client's accountant): the codes are our own stable identifiers, not the Superintendencia de Bancos' (the
 * prototype's list has only four institutions, V231 `institution115`); the names are what `bank_code_of` of
 * `V20261212020000__pay_payment_adjustments` recognises in the names companies already typed.
 */
object BankInstitutions {
    val all: List<BankInstitution> =
        listOf(
            BankInstitution("BI", "Banco Industrial"),
            BankInstitution("BAC", "BAC Credomatic"),
            BankInstitution("GYT", "G&T Continental"),
            BankInstitution("INTERNACIONAL", "Banco Internacional"),
            BankInstitution("BANRURAL", "Banrural"),
            BankInstitution("BANTRAB", "Bantrab"),
            BankInstitution("PROMERICA", "Banco Promerica"),
            BankInstitution("AGROMERCANTIL", "Banco Agromercantil"),
            BankInstitution("VIVIBANCO", "Vivibanco"),
            BankInstitution("CITIBANK", "Citibank"),
            BankInstitution("INTERBANCO", "Interbanco"),
            BankInstitution("AZTECA", "Banco Azteca"),
        )

    private val byCode = all.associateBy { it.code }

    fun find(code: String): BankInstitution? = byCode[code]

    fun isKnown(code: String): Boolean = code in byCode
}
