package com.bbacore.platform.api.persistence

import java.sql.ResultSet
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset

/** `timestamptz` in and out of JDBC: the PostgreSQL driver takes `OffsetDateTime`, not `Instant`. */
fun Instant.toSqlTimestamp(): OffsetDateTime = atOffset(ZoneOffset.UTC)

fun ResultSet.instantOrNull(column: String): Instant? = getObject(column, OffsetDateTime::class.java)?.toInstant()

fun ResultSet.instant(column: String): Instant = checkNotNull(instantOrNull(column)) { "$column is null" }
