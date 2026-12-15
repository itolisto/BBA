package com.bbacore.partners.export

import com.bbacore.platform.api.export.ExportPart
import org.springframework.stereotype.Component

/** The tables of `partners` in the company's data export (ADR-0026, UC-ORG-005). */
@Component
internal class PartnersExportPart : ExportPart {
    override val module = "partners"

    override val tables =
        setOf(
            "customer",
            "customer_batch",
            "customer_contract",
            "customer_contract_line",
            "customer_contract_rate",
            "employee",
            "store_credit_matrix",
            "store_credit_matrix_range",
            "supplier",
            "supplier_document",
        )

    /** An employee's bank account number is masked for most readers (BR-SUP-023): a holder of `company.export` does not get it whole. */
    override val excludedColumns = mapOf("employee" to setOf("bank_account_number"))
}
