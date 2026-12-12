package com.bbacore.integrations.fel

import com.bbacore.sales.api.FelCancellation
import com.bbacore.sales.api.FelCertification
import com.bbacore.sales.api.FelCertifier
import com.bbacore.sales.api.FelDocument
import com.bbacore.sales.api.FelLookup
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import java.util.UUID

/**
 * The switch of the real FEL certifier, INFILE (ADR-0018 amendment 3, BR-INT-013): `bba.fel.certifier=infile` selects this bean.
 * Until the contract gives the request and answer mapping of `certify`, `cancel` and `find`, **the application refuses to start
 * whenever it is selected**, in every profile: a bean that answered at call time would leave every sale pending for ever. The
 * configuration it will read is already named here (`bba.fel.infile.*`, the base URLs and the timeout under ADR-0018's 10-second
 * fence); each company's credentials are never in a property or in the database, only a reference to the secret store in
 * `fel_certifier_setting.secret_ref`, resolved at call time. With the property unset, production still fails closed (BR-INT-006).
 */
@Component
@ConditionalOnProperty(prefix = "bba.fel", name = ["certifier"], havingValue = "infile")
internal class InfileFelCertifier(
    @Value("\${bba.fel.infile.base-url:}") val baseUrl: String,
    @Value("\${bba.fel.infile.timeout:PT10S}") val timeout: String,
) : FelCertifier {
    init {
        error(
            "bba.fel.certifier=infile is not available yet: INFILE's request and answer mapping waits for the contract (a-11, " +
                "ADR-0018 amendment 3, BR-INT-013). Use `simulated` under dev or test, or leave it unset to fail closed (BR-INT-006).",
        )
    }

    override val real: Boolean get() = true

    override fun certify(document: FelDocument): FelCertification = throw UnsupportedOperationException(NOT_BUILT)

    override fun cancel(
        reference: UUID,
        reason: String,
    ): FelCancellation = throw UnsupportedOperationException(NOT_BUILT)

    override fun find(reference: UUID): FelLookup = throw UnsupportedOperationException(NOT_BUILT)

    private companion object {
        const val NOT_BUILT = "INFILE's mapping is not built (a-11)"
    }
}
