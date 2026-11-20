package com.bbacore.platform.api.persistence

import org.postgresql.util.PSQLException
import java.sql.SQLException

/** What a refused write tells about the constraint that refused it, for a service that answers each one with its own code. */
object Constraints {
    private val name = Regex("constraint \"([a-z0-9_]+)\"")

    /**
     * The name of the constraint a database error in [error]'s causes names, or null: from the server's error fields, whatever the
     * server's language; failing that, from an English message ("... violates foreign key constraint \"x\" ...").
     */
    fun violated(error: Throwable): String? =
        generateSequence(error) { it.cause }
            .filterIsInstance<SQLException>()
            .firstNotNullOfOrNull { cause ->
                (cause as? PSQLException)?.serverErrorMessage?.constraint
                    ?: cause.message?.let { name.find(it)?.groupValues?.get(1) }
            }
}
