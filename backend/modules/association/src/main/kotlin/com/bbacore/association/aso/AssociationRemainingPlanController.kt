package com.bbacore.association.aso

import com.bbacore.platform.api.security.RequiresPermission
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** UC-ASO-078 (BR-ASO-023): a loan's live plan, with what is unpaid. Nothing is written. */
@Service
internal class AssociationRemainingPlanService(
    private val gate: AssociationGate,
    private val store: LoanStore,
    private val plan: AsoRemainingPlan,
) {
    @Transactional(readOnly = true)
    fun get(id: java.util.UUID): AssociationRemainingPlanResponse {
        gate.require()
        return plan.of(store.require(id))
    }
}

@RestController
@RequestMapping("/api/v1/association/loans")
@Tag(name = "ASO")
internal class AssociationRemainingPlanController(
    private val plans: AssociationRemainingPlanService,
) {
    @RequiresPermission(AsoPermissions.LOAN_READ)
    @GetMapping("/{id}/remaining-plan")
    @Operation(operationId = "getAssociationLoanRemainingPlan", summary = "UC-ASO-078: The loan's live plan and what is owed")
    fun get(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
    ): AssociationRemainingPlanResponse = plans.get(AsoHttp.uuid(id))
}
