package com.bbacore.association.aso

import java.time.LocalDate
import java.time.ZoneId

/** The year the association's numbers (`TIPO-YYYY-NNNNNN`, BR-NUM-002) carry when a test gives them on today's date. */
internal val NUM_YEAR: Int = LocalDate.now(ZoneId.of("America/Guatemala")).year
