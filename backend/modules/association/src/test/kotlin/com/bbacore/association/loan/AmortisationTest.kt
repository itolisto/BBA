package com.bbacore.association.loan

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.LocalDate
import java.util.Random

/**
 * The exact amortisation (BR-ASO-013, BR-ASO-014, ADR-0030 "Loan math"). The golden plans were computed outside this code, by a
 * script on Python's `fractions.Fraction` (the annuity as the exact rational P·r / (1 − (1 + r)^−n), rounded half-up once), on
 * synthetic amounts; the properties run seeded random plans, so a failure repeats. No figure here is a member's.
 */
class AmortisationTest {
    private class Golden(
        val name: String,
        val principal: Long,
        val rateBps: Int,
        val instalments: Int,
        val disbursedOn: LocalDate,
        val method: LoanMethod,
        val fee: Long?,
        val overrides: Map<Int, Long>,
        val dayBase: Int,
        val maturity: LocalDate?,
        /** `due:opening:interest:capital:payment` per instalment. */
        val rows: List<String>,
    ) {
        fun spec() = PlanSpec(principal, rateBps, disbursedOn, method, instalments, fee, overrides, maturity, dayBase)
    }

    private fun line(row: Instalment) = "${row.dueOn}:${row.opening}:${row.interest}:${row.capital}:${row.payment}"

    /** TC-ASO-030-01: the four instalment methods and the single payment equal the independent computation, row by row. */
    @Test
    fun `TC-ASO-030-01 the plans equal the independent exact computation row by row`() {
        for (case in GOLDEN) {
            val plan = Amortisation.plan(case.spec())
            assertEquals(case.rows, plan.map(::line), "plan ${case.name}")
        }
    }

    /** TC-ASO-030-02: the same single payment on a 360 and a 365 day base differs by the days over the base. */
    @Test
    fun `TC-ASO-030-02 the day base 365 and 360 change a single payment's interest`() {
        val on365 = Amortisation.plan(GOLDEN.single { it.name == "U1" }.spec()).single()
        val on360 = Amortisation.plan(GOLDEN.single { it.name == "U2" }.spec()).single()
        assertEquals(556_164, on365.interest)
        assertEquals(563_889, on360.interest)
        assertTrue(on360.interest > on365.interest)
        assertEquals(on365.capital, on360.capital)
    }

    /** TC-ASO-030-03: for every method and many seeded plans the capital sums to the principal and every figure is an exact cent. */
    @Test
    fun `TC-ASO-030-03 the capital sums to the principal and the books balance on seeded random plans`() {
        val random = Random(SEED)
        var checked = 0
        repeat(RANDOM_PLANS) {
            val spec = randomSpec(random)
            val plan =
                try {
                    Amortisation.plan(spec)
                } catch (refused: PlanRefused) {
                    // A random override may be refused; the engine never answers with a plan that breaks the rules instead.
                    assertTrue(refused.reason != PlanRefused.Reason.SPEC_INVALID, "a spec this test builds is well formed: $spec")
                    return@repeat
                }
            checked++
            assertEquals(spec.principal, plan.sumOf { it.capital }, "capital sums to the principal: $spec")
            assertEquals(
                plan.sumOf { it.payment },
                plan.sumOf { it.interest } + spec.principal,
                "payments are interest plus principal: $spec",
            )
            assertEquals(0L, plan.last().closing, "the loan is settled by the last instalment: $spec")
            var balance = spec.principal
            plan.forEachIndexed { index, row ->
                assertEquals(index + 1, row.number)
                assertEquals(balance, row.opening, "each opens at the previous closing: $spec")
                assertEquals(row.interest + row.capital, row.payment, "payment is interest plus capital: $spec")
                assertEquals(row.opening - row.capital, row.closing)
                assertTrue(row.interest >= 0 && row.capital >= 0 && row.payment > 0, "no negative figure: $spec")
                if (index < plan.size - 1) assertTrue(row.closing > 0, "no instalment settles the loan before its term: $spec")
                balance = row.closing
            }
            assertTrue(plan.zipWithNext().all { (before, after) -> after.dueOn.isAfter(before.dueOn) }, "dates increase: $spec")
        }
        assertTrue(checked > RANDOM_PLANS * 9 / 10, "most random plans are valid: $checked of $RANDOM_PLANS")
    }

    /** TC-ASO-030-04: the last instalment is the balance plus its interest, and it differs from the level one by only the rounding. */
    @Test
    fun `TC-ASO-030-04 the last instalment absorbs the difference and stays within the rounding of the level one`() {
        val random = Random(SEED + 1)
        repeat(RANDOM_PLANS) {
            val n = 13 + random.nextInt(48)
            val principal = 100_000L + random.nextInt(50_000_000)
            val bps = 600 + random.nextInt(2_400)
            val method = if (random.nextBoolean()) LoanMethod.VENCIDA else LoanMethod.ANTICIPADA
            val plan = Amortisation.plan(PlanSpec(principal, bps, LocalDate.of(2026, 1, 1), method, n))
            val last = plan.last()
            assertEquals(last.opening + last.interest, last.payment)
            // The level instalment is rounded once (up to half a cent off) and each period's interest too; an error e in the instalment
            // grows to e·((1 + r)^n − 1) / r in the closing balance, which the last instalment pays: half a cent times that, plus a cent a period.
            val r = bps / 120_000.0
            val growth = (Math.pow(1 + r, n.toDouble()) - 1) / r
            val bound = Math.ceil(growth / 2) + n
            assertTrue(
                Math.abs(last.payment - plan.first().payment) <= bound,
                "drift of the last instalment: n=$n principal=$principal bps=$bps",
            )
        }
    }

    /** TC-ASO-030-05: an instalment falls on the disbursement day of its month, counted from the start; a month-end start stays on month-ends. */
    @Test
    fun `TC-ASO-030-05 due dates are the disbursement day each month and month-ends stay month-ends`() {
        assertEquals(LocalDate.of(2026, 2, 28), Amortisation.dueDate(LocalDate.of(2026, 1, 31), 1))
        assertEquals(LocalDate.of(2026, 3, 31), Amortisation.dueDate(LocalDate.of(2026, 1, 31), 2))
        assertEquals(LocalDate.of(2028, 2, 29), Amortisation.dueDate(LocalDate.of(2026, 8, 30), 18))
        assertEquals(LocalDate.of(2026, 9, 30), Amortisation.dueDate(LocalDate.of(2026, 8, 30), 1))
        assertEquals(LocalDate.of(2026, 10, 30), Amortisation.dueDate(LocalDate.of(2026, 8, 30), 2))
        // February's end in a leap year is a month-end too, so the following months end on their last day.
        assertEquals(LocalDate.of(2028, 3, 31), Amortisation.dueDate(LocalDate.of(2028, 2, 29), 1))
        assertEquals(LocalDate.of(2027, 1, 1), Amortisation.dueDate(LocalDate.of(2026, 1, 1), 12))
    }

    /** TC-ASO-030-06: BR-ASO-014: an instalment under its interest, a plan that settles early, an amount under one cent an instalment. */
    @Test
    fun `TC-ASO-030-06 the plans BR-ASO-014 refuses`() {
        val base = PlanSpec(1_000_000, 1450, LocalDate.of(2026, 1, 15), LoanMethod.VENCIDA, 24)
        val below = assertThrows<PlanRefused> { Amortisation.plan(base.copy(overrides = mapOf(2 to 10_000L))) }
        assertEquals(PlanRefused.Reason.INSTALMENT_BELOW_INTEREST, below.reason)
        assertEquals(2, below.params["number"])
        val interest = below.params["interest"] as Long
        assertTrue(interest in 10_000..12_083, "the second period's interest on a balance a little under the principal: $interest")
        val early = assertThrows<PlanRefused> { Amortisation.plan(base.copy(overrides = mapOf(1 to 1_100_000L))) }
        assertEquals(PlanRefused.Reason.PLAN_SETTLES_EARLY, early.reason)
        val fee = assertThrows<PlanRefused> { Amortisation.plan(base.copy(method = LoanMethod.PLAN_VARIABLE, fee = 5_000_000L)) }
        assertEquals(PlanRefused.Reason.PLAN_SETTLES_EARLY, fee.reason)
        val tiny = assertThrows<PlanRefused> { Amortisation.plan(base.copy(principal = 23)) }
        assertEquals(PlanRefused.Reason.AMOUNT_BELOW_TERM, tiny.reason)
        assertEquals(24, Amortisation.plan(base.copy(principal = 24)).size)
    }

    /** TC-ASO-030-07: a spec the method does not take is refused as malformed, never computed. */
    @Test
    fun `TC-ASO-030-07 malformed specs are refused`() {
        val vencida = PlanSpec(1_000_000, 1450, LocalDate.of(2026, 1, 15), LoanMethod.VENCIDA, 12)
        val single = PlanSpec(1_000_000, 1450, LocalDate.of(2026, 1, 15), LoanMethod.UNICO, 1, maturity = LocalDate.of(2026, 7, 14))
        val malformed =
            listOf(
                vencida.copy(principal = 0),
                vencida.copy(rateBps = -1),
                vencida.copy(instalments = 0),
                vencida.copy(fee = 5L),
                vencida.copy(maturity = LocalDate.of(2026, 7, 14)),
                vencida.copy(overrides = mapOf(12 to 90_000L)),
                vencida.copy(overrides = mapOf(0 to 90_000L)),
                vencida.copy(overrides = mapOf(3 to 0L)),
                vencida.copy(method = LoanMethod.PLAN_VARIABLE),
                single.copy(maturity = null),
                single.copy(maturity = LocalDate.of(2026, 1, 15)),
                single.copy(maturity = LocalDate.of(2026, 1, 14)),
                single.copy(dayBase = 366),
                single.copy(instalments = 2),
                single.copy(fee = 1L),
            )
        malformed.forEach { spec ->
            assertEquals(PlanRefused.Reason.SPEC_INVALID, assertThrows<PlanRefused> { Amortisation.plan(spec) }.reason, "$spec")
        }
    }

    /** TC-ASO-030-08: at a rate of zero a level plan is the principal over the term and costs no interest. */
    @Test
    fun `TC-ASO-030-08 a rate of zero costs no interest`() {
        val plan = Amortisation.plan(GOLDEN.single { it.name == "A10" }.spec())
        assertEquals(0L, plan.sumOf { it.interest })
        assertEquals(999_999L, plan.sumOf { it.payment })
    }

    private fun randomSpec(random: Random): PlanSpec {
        val method = LoanMethod.entries[random.nextInt(LoanMethod.entries.size)]
        val principal = 1_000L + random.nextInt(100_000_000)
        val bps = random.nextInt(3_001)
        val disbursed = LocalDate.of(2026, 1, 1).plusDays(random.nextInt(1_500).toLong())
        if (method == LoanMethod.UNICO) {
            val base = if (random.nextBoolean()) 365 else 360
            return PlanSpec(principal, bps, disbursed, method, 1, maturity = disbursed.plusDays(1L + random.nextInt(400)), dayBase = base)
        }
        val n = 1 + random.nextInt(60)
        val fee =
            if (method == LoanMethod.PLAN_VARIABLE) {
                // About the level payment, a little under so that the plan does not settle early.
                maxOf(1L, principal / n)
            } else {
                null
            }
        val overrides =
            if (n > 2 && random.nextInt(3) == 0) {
                mapOf(1 + random.nextInt(n - 1) to maxOf(1L, principal / n))
            } else {
                emptyMap()
            }
        return PlanSpec(principal, bps, disbursed, method, n, fee, overrides)
    }

    private companion object {
        const val SEED = 20_261_219L
        const val RANDOM_PLANS = 2_000
        val GOLDEN: List<Golden> =
            listOf(
                Golden(
                    "A1",
                    5000000L,
                    1450,
                    24,
                    LocalDate.of(2026, 3, 15),
                    LoanMethod.VENCIDA,
                    null,
                    emptyMap(),
                    365,
                    null,
                    listOf(
                        "2026-04-15:5000000:60417:180830:241247",
                        "2026-05-15:4819170:58232:183015:241247",
                        "2026-06-15:4636155:56020:185227:241247",
                        "2026-07-15:4450928:53782:187465:241247",
                        "2026-08-15:4263463:51517:189730:241247",
                        "2026-09-15:4073733:49224:192023:241247",
                        "2026-10-15:3881710:46904:194343:241247",
                        "2026-11-15:3687367:44556:196691:241247",
                        "2026-12-15:3490676:42179:199068:241247",
                        "2027-01-15:3291608:39774:201473:241247",
                        "2027-02-15:3090135:37339:203908:241247",
                        "2027-03-15:2886227:34875:206372:241247",
                        "2027-04-15:2679855:32382:208865:241247",
                        "2027-05-15:2470990:29858:211389:241247",
                        "2027-06-15:2259601:27304:213943:241247",
                        "2027-07-15:2045658:24718:216529:241247",
                        "2027-08-15:1829129:22102:219145:241247",
                        "2027-09-15:1609984:19454:221793:241247",
                        "2027-10-15:1388191:16774:224473:241247",
                        "2027-11-15:1163718:14062:227185:241247",
                        "2027-12-15:936533:11316:229931:241247",
                        "2028-01-15:706602:8538:232709:241247",
                        "2028-02-15:473893:5726:235521:241247",
                        "2028-03-15:238372:2880:238372:241252",
                    ),
                ),
                Golden(
                    "A2",
                    5000000L,
                    1450,
                    24,
                    LocalDate.of(2026, 3, 15),
                    LoanMethod.ANTICIPADA,
                    null,
                    emptyMap(),
                    365,
                    null,
                    listOf(
                        "2026-03-15:5000000:0:238367:238367",
                        "2026-04-15:4761633:57536:180831:238367",
                        "2026-05-15:4580802:55351:183016:238367",
                        "2026-06-15:4397786:53140:185227:238367",
                        "2026-07-15:4212559:50902:187465:238367",
                        "2026-08-15:4025094:48637:189730:238367",
                        "2026-09-15:3835364:46344:192023:238367",
                        "2026-10-15:3643341:44024:194343:238367",
                        "2026-11-15:3448998:41675:196692:238367",
                        "2026-12-15:3252306:39299:199068:238367",
                        "2027-01-15:3053238:36893:201474:238367",
                        "2027-02-15:2851764:34459:203908:238367",
                        "2027-03-15:2647856:31995:206372:238367",
                        "2027-04-15:2441484:29501:208866:238367",
                        "2027-05-15:2232618:26977:211390:238367",
                        "2027-06-15:2021228:24423:213944:238367",
                        "2027-07-15:1807284:21838:216529:238367",
                        "2027-08-15:1590755:19222:219145:238367",
                        "2027-09-15:1371610:16574:221793:238367",
                        "2027-10-15:1149817:13894:224473:238367",
                        "2027-11-15:925344:11181:227186:238367",
                        "2027-12-15:698158:8436:229931:238367",
                        "2028-01-15:468227:5658:232709:238367",
                        "2028-02-15:235518:2846:235518:238364",
                    ),
                ),
                Golden(
                    "A3",
                    5000000L,
                    1450,
                    24,
                    LocalDate.of(2026, 3, 15),
                    LoanMethod.CAPITAL_UNIFORME,
                    null,
                    emptyMap(),
                    365,
                    null,
                    listOf(
                        "2026-04-15:5000000:60417:208333:268750",
                        "2026-05-15:4791667:57899:208333:266232",
                        "2026-06-15:4583334:55382:208333:263715",
                        "2026-07-15:4375001:52865:208333:261198",
                        "2026-08-15:4166668:50347:208333:258680",
                        "2026-09-15:3958335:47830:208333:256163",
                        "2026-10-15:3750002:45313:208333:253646",
                        "2026-11-15:3541669:42795:208333:251128",
                        "2026-12-15:3333336:40278:208333:248611",
                        "2027-01-15:3125003:37760:208333:246093",
                        "2027-02-15:2916670:35243:208333:243576",
                        "2027-03-15:2708337:32726:208333:241059",
                        "2027-04-15:2500004:30208:208333:238541",
                        "2027-05-15:2291671:27691:208333:236024",
                        "2027-06-15:2083338:25174:208333:233507",
                        "2027-07-15:1875005:22656:208333:230989",
                        "2027-08-15:1666672:20139:208333:228472",
                        "2027-09-15:1458339:17622:208333:225955",
                        "2027-10-15:1250006:15104:208333:223437",
                        "2027-11-15:1041673:12587:208333:220920",
                        "2027-12-15:833340:10070:208333:218403",
                        "2028-01-15:625007:7552:208333:215885",
                        "2028-02-15:416674:5035:208333:213368",
                        "2028-03-15:208341:2517:208341:210858",
                    ),
                ),
                Golden(
                    "A4",
                    1200000L,
                    1350,
                    12,
                    LocalDate.of(2026, 1, 31),
                    LoanMethod.VENCIDA,
                    null,
                    emptyMap(),
                    365,
                    null,
                    listOf(
                        "2026-02-28:1200000:13500:93962:107462",
                        "2026-03-31:1106038:12443:95019:107462",
                        "2026-04-30:1011019:11374:96088:107462",
                        "2026-05-31:914931:10293:97169:107462",
                        "2026-06-30:817762:9200:98262:107462",
                        "2026-07-31:719500:8094:99368:107462",
                        "2026-08-31:620132:6976:100486:107462",
                        "2026-09-30:519646:5846:101616:107462",
                        "2026-10-31:418030:4703:102759:107462",
                        "2026-11-30:315271:3547:103915:107462",
                        "2026-12-31:211356:2378:105084:107462",
                        "2027-01-31:106272:1196:106272:107468",
                    ),
                ),
                Golden(
                    "A5",
                    1200000L,
                    1350,
                    12,
                    LocalDate.of(2026, 1, 31),
                    LoanMethod.ANTICIPADA,
                    null,
                    emptyMap(),
                    365,
                    null,
                    listOf(
                        "2026-01-31:1200000:0:106267:106267",
                        "2026-02-28:1093733:12304:93963:106267",
                        "2026-03-31:999770:11247:95020:106267",
                        "2026-04-30:904750:10178:96089:106267",
                        "2026-05-31:808661:9097:97170:106267",
                        "2026-06-30:711491:8004:98263:106267",
                        "2026-07-31:613228:6899:99368:106267",
                        "2026-08-31:513860:5781:100486:106267",
                        "2026-09-30:413374:4650:101617:106267",
                        "2026-10-31:311757:3507:102760:106267",
                        "2026-11-30:208997:2351:103916:106267",
                        "2026-12-31:105081:1182:105081:106263",
                    ),
                ),
                Golden(
                    "A6",
                    3000000L,
                    1200,
                    18,
                    LocalDate.of(2026, 8, 30),
                    LoanMethod.PLAN_VARIABLE,
                    180000L,
                    emptyMap(),
                    365,
                    null,
                    listOf(
                        "2026-09-30:3000000:30000:150000:180000",
                        "2026-10-30:2850000:28500:151500:180000",
                        "2026-11-30:2698500:26985:153015:180000",
                        "2026-12-30:2545485:25455:154545:180000",
                        "2027-01-30:2390940:23909:156091:180000",
                        "2027-02-28:2234849:22348:157652:180000",
                        "2027-03-30:2077197:20772:159228:180000",
                        "2027-04-30:1917969:19180:160820:180000",
                        "2027-05-30:1757149:17571:162429:180000",
                        "2027-06-30:1594720:15947:164053:180000",
                        "2027-07-30:1430667:14307:165693:180000",
                        "2027-08-30:1264974:12650:167350:180000",
                        "2027-09-30:1097624:10976:169024:180000",
                        "2027-10-30:928600:9286:170714:180000",
                        "2027-11-30:757886:7579:172421:180000",
                        "2027-12-30:585465:5855:174145:180000",
                        "2028-01-30:411320:4113:175887:180000",
                        "2028-02-29:235433:2354:235433:237787",
                    ),
                ),
                Golden(
                    "A7",
                    3000000L,
                    1200,
                    18,
                    LocalDate.of(2026, 8, 30),
                    LoanMethod.VENCIDA,
                    null,
                    mapOf(3 to 190000L, 7 to 150000L),
                    365,
                    null,
                    listOf(
                        "2026-09-30:3000000:30000:152946:182946",
                        "2026-10-30:2847054:28471:154475:182946",
                        "2026-11-30:2692579:26926:163074:190000",
                        "2026-12-30:2529505:25295:157651:182946",
                        "2027-01-30:2371854:23719:159227:182946",
                        "2027-02-28:2212627:22126:160820:182946",
                        "2027-03-30:2051807:20518:129482:150000",
                        "2027-04-30:1922325:19223:163723:182946",
                        "2027-05-30:1758602:17586:165360:182946",
                        "2027-06-30:1593242:15932:167014:182946",
                        "2027-07-30:1426228:14262:168684:182946",
                        "2027-08-30:1257544:12575:170371:182946",
                        "2027-09-30:1087173:10872:172074:182946",
                        "2027-10-30:915099:9151:173795:182946",
                        "2027-11-30:741304:7413:175533:182946",
                        "2027-12-30:565771:5658:177288:182946",
                        "2028-01-30:388483:3885:179061:182946",
                        "2028-02-29:209422:2094:209422:211516",
                    ),
                ),
                Golden(
                    "A8",
                    10000000L,
                    1450,
                    60,
                    LocalDate.of(2026, 2, 28),
                    LoanMethod.VENCIDA,
                    null,
                    emptyMap(),
                    365,
                    null,
                    listOf(
                        "2026-03-31:10000000:120833:114450:235283",
                        "2026-04-30:9885550:119450:115833:235283",
                        "2026-05-31:9769717:118051:117232:235283",
                        "2026-06-30:9652485:116634:118649:235283",
                        "2026-07-31:9533836:115201:120082:235283",
                        "2026-08-31:9413754:113750:121533:235283",
                        "2026-09-30:9292221:112281:123002:235283",
                        "2026-10-31:9169219:110795:124488:235283",
                        "2026-11-30:9044731:109290:125993:235283",
                        "2026-12-31:8918738:107768:127515:235283",
                        "2027-01-31:8791223:106227:129056:235283",
                        "2027-02-28:8662167:104668:130615:235283",
                        "2027-03-31:8531552:103090:132193:235283",
                        "2027-04-30:8399359:101492:133791:235283",
                        "2027-05-31:8265568:99876:135407:235283",
                        "2027-06-30:8130161:98239:137044:235283",
                        "2027-07-31:7993117:96583:138700:235283",
                        "2027-08-31:7854417:94908:140375:235283",
                        "2027-09-30:7714042:93211:142072:235283",
                        "2027-10-31:7571970:91495:143788:235283",
                        "2027-11-30:7428182:89757:145526:235283",
                        "2027-12-31:7282656:87999:147284:235283",
                        "2028-01-31:7135372:86219:149064:235283",
                        "2028-02-29:6986308:84418:150865:235283",
                        "2028-03-31:6835443:82595:152688:235283",
                        "2028-04-30:6682755:80750:154533:235283",
                        "2028-05-31:6528222:78883:156400:235283",
                        "2028-06-30:6371822:76993:158290:235283",
                        "2028-07-31:6213532:75080:160203:235283",
                        "2028-08-31:6053329:73144:162139:235283",
                        "2028-09-30:5891190:71185:164098:235283",
                        "2028-10-31:5727092:69202:166081:235283",
                        "2028-11-30:5561011:67196:168087:235283",
                        "2028-12-31:5392924:65164:170119:235283",
                        "2029-01-31:5222805:63109:172174:235283",
                        "2029-02-28:5050631:61028:174255:235283",
                        "2029-03-31:4876376:58923:176360:235283",
                        "2029-04-30:4700016:56792:178491:235283",
                        "2029-05-31:4521525:54635:180648:235283",
                        "2029-06-30:4340877:52452:182831:235283",
                        "2029-07-31:4158046:50243:185040:235283",
                        "2029-08-31:3973006:48007:187276:235283",
                        "2029-09-30:3785730:45744:189539:235283",
                        "2029-10-31:3596191:43454:191829:235283",
                        "2029-11-30:3404362:41136:194147:235283",
                        "2029-12-31:3210215:38790:196493:235283",
                        "2030-01-31:3013722:36416:198867:235283",
                        "2030-02-28:2814855:34013:201270:235283",
                        "2030-03-31:2613585:31581:203702:235283",
                        "2030-04-30:2409883:29119:206164:235283",
                        "2030-05-31:2203719:26628:208655:235283",
                        "2030-06-30:1995064:24107:211176:235283",
                        "2030-07-31:1783888:21555:213728:235283",
                        "2030-08-31:1570160:18973:216310:235283",
                        "2030-09-30:1353850:16359:218924:235283",
                        "2030-10-31:1134926:13714:221569:235283",
                        "2030-11-30:913357:11036:224247:235283",
                        "2030-12-31:689110:8327:226956:235283",
                        "2031-01-31:462154:5584:229699:235283",
                        "2031-02-28:232455:2809:232455:235264",
                    ),
                ),
                Golden(
                    "A9",
                    7777777L,
                    1333,
                    13,
                    LocalDate.of(2027, 1, 1),
                    LoanMethod.CAPITAL_UNIFORME,
                    null,
                    emptyMap(),
                    365,
                    null,
                    listOf(
                        "2027-02-01:7777777:86398:598291:684689",
                        "2027-03-01:7179486:79752:598291:678043",
                        "2027-04-01:6581195:73106:598291:671397",
                        "2027-05-01:5982904:66460:598291:664751",
                        "2027-06-01:5384613:59814:598291:658105",
                        "2027-07-01:4786322:53168:598291:651459",
                        "2027-08-01:4188031:46522:598291:644813",
                        "2027-09-01:3589740:39876:598291:638167",
                        "2027-10-01:2991449:33230:598291:631521",
                        "2027-11-01:2393158:26584:598291:624875",
                        "2027-12-01:1794867:19938:598291:618229",
                        "2028-01-01:1196576:13292:598291:611583",
                        "2028-02-01:598285:6646:598285:604931",
                    ),
                ),
                Golden(
                    "A10",
                    999999L,
                    0,
                    7,
                    LocalDate.of(2026, 5, 20),
                    LoanMethod.VENCIDA,
                    null,
                    emptyMap(),
                    365,
                    null,
                    listOf(
                        "2026-06-20:999999:0:142857:142857",
                        "2026-07-20:857142:0:142857:142857",
                        "2026-08-20:714285:0:142857:142857",
                        "2026-09-20:571428:0:142857:142857",
                        "2026-10-20:428571:0:142857:142857",
                        "2026-11-20:285714:0:142857:142857",
                        "2026-12-20:142857:0:142857:142857",
                    ),
                ),
                Golden(
                    "U1",
                    8000000L,
                    1450,
                    1,
                    LocalDate.of(2026, 1, 20),
                    LoanMethod.UNICO,
                    null,
                    emptyMap(),
                    365,
                    LocalDate.of(2026, 7, 14),
                    listOf(
                        "2026-07-14:8000000:556164:8000000:8556164",
                    ),
                ),
                Golden(
                    "U2",
                    8000000L,
                    1450,
                    1,
                    LocalDate.of(2026, 1, 20),
                    LoanMethod.UNICO,
                    null,
                    emptyMap(),
                    360,
                    LocalDate.of(2026, 7, 14),
                    listOf(
                        "2026-07-14:8000000:563889:8000000:8563889",
                    ),
                ),
                Golden(
                    "U3",
                    2500000L,
                    1200,
                    1,
                    LocalDate.of(2026, 7, 6),
                    LoanMethod.UNICO,
                    null,
                    emptyMap(),
                    365,
                    LocalDate.of(2026, 12, 15),
                    listOf(
                        "2026-12-15:2500000:133151:2500000:2633151",
                    ),
                ),
                Golden(
                    "U4",
                    2500000L,
                    1200,
                    1,
                    LocalDate.of(2026, 7, 6),
                    LoanMethod.UNICO,
                    null,
                    emptyMap(),
                    360,
                    LocalDate.of(2026, 12, 15),
                    listOf(
                        "2026-12-15:2500000:135000:2500000:2635000",
                    ),
                ),
            )
    }

    @Test
    fun `the remaining plan keeps the instalment and runs the balance out`() {
        val spec = PlanSpec(1_200_000, 1200, LocalDate.of(2027, 1, 1), LoanMethod.CAPITAL_UNIFORME, 12)
        val original = Amortisation.plan(spec)
        // Three instalments taken, then 300,000 extra: 600,000 left over instalments 4 to 9.
        val rest = Amortisation.remaining(spec, original, 4, 600_000)
        assertEquals((4..9).toList(), rest.map { it.number })
        assertEquals(original[3].dueOn, rest.first().dueOn)
        assertEquals(600_000, rest.first().opening)
        assertEquals(6_000, rest.first().interest)
        assertEquals(100_000, rest.first().capital)
        assertEquals(0, rest.last().closing)
        assertEquals(600_000, rest.sumOf { it.capital })
        for (row in rest) assertEquals(row.opening - row.capital, row.closing)
    }
}
