package com.bbacore.payroll.prl.hr

import com.bbacore.payroll.prl.PrlErrorCode
import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.security.CurrentSession

/** The checks every correction, withdrawal and discard of a movement makes on the row it reads (BR-PRL-071, BR-PRL-078). */
internal object MovementChecks {
    /** Only whoever first saved the movement changes it: `AUTH_FORBIDDEN` with `params.reason` `NOT_RECORDER`. */
    fun recorder(
        row: MovementRow,
        session: CurrentSession,
    ) {
        if (row.recordedBy != session.userId) throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("reason" to "NOT_RECORDER"))
    }

    /** A draft or a registered movement: any other status is `PRL_MOVEMENT_STATUS_INVALID` with `params.status`. */
    fun editable(row: MovementRow) {
        if (row.status != MovementStatus.BORRADOR && row.status != MovementStatus.REGISTRADA) {
            throw ApiException(PrlErrorCode.PRL_MOVEMENT_STATUS_INVALID, mapOf("status" to row.status.name))
        }
    }

    /** `VERSION_CONFLICT` with `params.current` when the row is not at the version the caller read. */
    fun version(
        row: MovementRow,
        expected: Long,
    ) {
        if (row.version != expected) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version))
    }

    fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    /** `AUTH_FORBIDDEN` with `params.permission` unless the session holds [code]. */
    fun permission(
        session: CurrentSession,
        code: String,
    ) {
        if (code !in session.permissions) throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to code))
    }
}
