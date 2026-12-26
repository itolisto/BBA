#!/usr/bin/env python3
"""Loads the demo story of "Empresa Demo, S.A." through the real API, as the demo users.

Local use only: run it once on a freshly seeded database (docker compose --profile seed up -d) with the API
running in the dev profile on http://localhost:8080. Every record goes through the real endpoints, so
approvals, segregation of duties, numbering and postings are the system's own.

    BBA_DEMO_PASSWORD=<from db/seeds/README.md> python3 -I scripts/demo-data.py

It builds a year of history and leaves live acts for the presenter (docs/demo/manual-demo.md, section 1.3 lists
the result):

  * January to the month before today: summary journal entries by month (sales by region and business line, cost,
    purchases of goods, expenses), as a migration of the earlier books would load them.
  * Supplier invoices and payments spread over the last months, three left unpaid so the payables aging has older
    buckets; the purchase orders at every approval level; one stock transfer.
  * The last days: credit sales and their receipts, two quotes (a prospect's left open, and the hotel's converted into
    one of those sales at its quoted prices, so no figure changes), two counter sessions (one closed, one waiting for
    review, with a sale to each customer segment at its discount, T-PRICE stage 5), a card settlement's gross, the bank statement of the
    previous month reconciled and closed.
  * Slices 12c to 19a: the three seeded opening fixed assets in the opening entry (so the asset book ties to the ledger),
    an adjustment entry naming a supplier, an entry voided with a later reversal date, a branch price changed, a supplier
    invoice waiting for the authorisation of its difference, and an order's revision waiting for its review.
  * T-PRICE: after the purchases, a price batch ("Modificar precios", series MP) at Escuintla, 30 % over each Abarrotes
    good's last net purchase; and in the practice company ("Empresa de práctica", N-4 b) one cash sale at the counter by
    its cashier, the session left open for the presenter.
  * T-PRICE stage 5: the segment discounts set after the story's credit sales (EMPLEADO 10 %, INSTITUCIONAL 3 %, SOCIO 5 % as
    it comes), then one sale per segment: a SOCIO's at the counter and on credit (counted in the cashier's session), an
    EMPLEADO's at the counter, an institutional customer's invoice, and the consumer final's (PUBLICO, no discount).
  * Slice 19b: the seeded pick-up transferred to Quetzaltenango, and a laptop bought today written off (stolen), its loss
    posted (BAJ); both requested by the accountant and approved by the finance manager.
  * Slice 12f: one opening load of stock per branch (0201, 0301, 0401) on the goods seed 090 gave no stock there, each
    with its AP entry, recorded by the logistics manager so another person may void one live.
  * Track T-AR: a roster batch of four invented associates waiting for its review, and one contract of the foundation
    beside the hotel's two seeded ones; the summary counts the customers by segment and the clean-up's proposal.
  * Slice 14a: the ISR withheld at payment: "Rivera y Asociados, Contadores" (seed 080: OPCIONAL_SIMPLIFICADO, withheld at
    payment, fiscal profile verified) invoiced and paid three times in the previous month (the third's base, Q2,000.00, is below
    Q2,500.00: nothing withheld, BR-TAX-009), its two withholdings paid to SAT in one payment prepared by the treasurer and
    approved by the finance manager, both with SAT's certificate recorded by the accountant; and two more payments this month, one with the ISR withheld adjusted down with its reason, left pending
    to SAT (live: "Pagar a SAT" on "Retenciones ISR").
  * Slice 17-adj: at Quetzaltenango, a damaged exit of three AB-003 requested by the purchasing assistant and approved by the
    logistics manager (its AJ entry), and a supplier change (two AB-004 out, two AB-003 in) left waiting for the presenter.
  * Slice 18c: the current year's budget, version 1 approved by the finance manager, and a modification raising December's
    messenger services waiting for the finance manager's decision (live, from "Por atender").
  * Slice 14f: the foundation's advance of Q5,600.00 with its own invoice (received on the BAC account), half of it applied
    by a later credit sale whose invoice is for the balance; and a new IVA withholding agent customer, requested by the sales
    assistant with the mark, validated and approved by two other people (BR-CLI-004), whose receipt withholds 15 % of its
    sale's IVA with the certificate (BR-SAL-035): a row of "Retenciones de IVA recibidas" (UC-REP-026).
  * Slices 20a-20d, 15d, 14c-2 and 14c-3 (release 0.200.53; RUN-1: no close step): September's payroll run prepared by `rrhh@` (after
    declaring and confirming the month's personnel control, BR-PRL-076), reviewed by `contador@` and approved by `finanzas@`, its first lot paid by `tesoreria@` (seed 180's validated period would
    otherwise hold September's close, PRL_PERIODS_UNPAID), a Q50.00 credit note
    requested by `ventas@` and left waiting for `finanzas@`, a petty-cash fund with one voucher by its custodian and an employee
    advance waiting for its payment.
  * V270 build, track T-AR, slices A1 to A3: the store-credit matrix (UC-CLI-026..030), version 1 prepared by `comercial@` and
    approved by `finanzas@`, then the month's batch to RR.HH. (UC-SAL-053) emitted by `comercial@` for seed 190's associate
    (DEMO-0001, a credit sale of November, so its first instalments fall due in December). RR.HH.'s return, a workbook with
    what the batch sent, is written to `docs/demo/out/` for `tesoreria@` to load and apply live (UC-SAL-055, UC-SAL-056;
    never the emitter). Nothing is deducted by the payroll run: slice 20f's payroll instalments are gone.
  * T-ASOC S5 (tenant `...0003`, the Asociación Solidarista; its own users, `operaciones3@` and the rest): seven invented members
    ("Asociado historia 1..7") and their loans, one in each stage (quote, in approval, approved, in release, authorised, and two
    disbursed by cheque today: one a single payment due this month, so the lot holds it, one an ordinary plan); the month's
    lot of descuentos for RR. HH. issued, sent, returned (one instalment deducted in part, with its reason) and applied through
    the API with a synthetic workbook, the lot's payment on the loan; and an instalment exception left pending for the Gerencia.
    The seeds' own eight savings records (September and October) are posted too, so those months close; the one movement left in the
    queue is dated today. The step skips itself when "Asociado historia 1" already exists, so a second run does not repeat it. The disbursements name the
    receivable account 1120102 (the seeds set no `LOAN_*` default).
  * `docs/demo/out/`: the December bank statement (CSV), the SAT received-DTE file (CSV) written from what was
    recorded, RR.HH.'s return of the store-credit batch (XLSX), and a sample product photo (PNG), for the presenter to import or
    upload live. No product has a photo
    after the load: the photo is a live act (manual, section 16).

  * V344 (at the end, so no earlier number moves): three collected credit sales to the withholding agent, all on Banco
    Industrial. A: by cheque, confirmed by treasury; a credit note with goods returned; one refund to the customer (RCL)
    approved and one left pending (live: `finanzas@` approves). B: by transfer, then voided by `finanzas@`, its money left
    "por devolver" (live: prepare and approve the refund). C: by cheque not yet confirmed, with a credit note (live:
    `tesoreria@` confirms the cheque, then refunds). The store-credit batch closed at zero is not loaded: the month's only
    batch is a live act, and "Cerrar sin descuentos" is its alternative (manual, section 19c.5). The association gets
    nothing new (its chart has no refund account, by decision).

Dates are computed from today (America/Guatemala): a sale can be dated at most five days back, stock never moves
back in time, and documents recorded from a bank statement line cannot be dated after today. For that reason the
script records sales first, and only then the purchases that bring stock in.

Nothing here is idempotent: a second run adds a second story (journal entries and invoices cannot be deleted).
Run it on the development stack once; rehearse on the throwaway stack of scripts/e2e.sh.
"""

import csv
import datetime
import io
import json
import os
import struct
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid
import zipfile
import zlib
from zoneinfo import ZoneInfo

BASE = os.environ.get("BBA_API", "http://localhost:8080/api/v1")
ORIGIN = os.environ.get("BBA_WEB_ORIGIN", "http://localhost:4200")
PASSWORD = os.environ.get("BBA_DEMO_PASSWORD", "")
DOMAIN = "@example.test"
OUT_DIR = os.path.normpath(os.environ.get("BBA_DEMO_OUT", os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "docs", "demo", "out")))
TODAY = datetime.datetime.now(ZoneInfo("America/Guatemala")).date()
SPANISH_MONTHS = ["enero", "febrero", "marzo", "abril", "mayo", "junio", "julio", "agosto", "septiembre", "octubre",
                  "noviembre", "diciembre"]


class Session:
    def __init__(self, user):
        self.user = user
        self.cookies = {}  # kept by hand: the standard cookie jar mishandles the host name localhost
        credentials = {"email": user + DOMAIN, "password": PASSWORD}
        # The server sets the XSRF cookie on its first answer (a 403 for a POST without it); the retry carries it.
        self.call("POST", "/auth/sign-in", credentials, ok=(200, 201, 204, 403))
        if not self.jar_has_session():
            self.call("POST", "/auth/sign-in", credentials)

    def jar_has_session(self):
        return any(name != "XSRF-TOKEN" for name in self.cookies)

    def xsrf(self):
        return self.cookies.get("XSRF-TOKEN", "")

    def call(self, method, path, body=None, etag=None, ok=(200, 201, 204)):
        data = json.dumps(body).encode() if body is not None else None
        req = urllib.request.Request(BASE + path, data=data, method=method)
        req.add_header("Content-Type", "application/json")
        req.add_header("Origin", ORIGIN)  # a non-GET from any other origin is refused (ADR-0006)
        req.add_header("X-XSRF-TOKEN", self.xsrf())
        if self.cookies:
            req.add_header("Cookie", "; ".join("%s=%s" % kv for kv in self.cookies.items()))
        if method != "GET":
            req.add_header("Idempotency-Key", str(uuid.uuid4()))
        if etag is not None:
            req.add_header("If-Match", '"%s"' % etag)
        try:
            with urllib.request.urlopen(req) as r:
                raw = r.read()
                status, headers = r.status, r.headers
        except urllib.error.HTTPError as e:
            raw, status, headers = e.read(), e.code, e.headers
        for header in headers.get_all("Set-Cookie") or []:
            name, _, rest = header.partition("=")
            value = rest.split(";", 1)[0]
            if "Max-Age=0" in header or not value:
                self.cookies.pop(name, None)
            else:
                self.cookies[name] = value
        parsed = json.loads(raw) if raw else None
        if status not in ok:
            sys.exit("FAILED %s %s %s as %s -> %s %s" % (method, path, json.dumps(body)[:400] if body else "", self.user, status, raw[:500]))
        return parsed, headers

    def get(self, path):
        return self.call("GET", path)[0]

    def post(self, path, body=None, version=None):
        return self.call("POST", path, body, etag=version)[0]

    def act(self, path, body=None, version=None):
        """A state change: reads the resource for its version (or takes the one given), then posts with If-Match."""
        if version is None:
            _, headers = self.call("GET", path.rsplit("/", 1)[0])
            version = (headers.get("ETag") or '""').strip('"')
        return self.call("POST", path, body or {}, etag=version)[0]

    def patch(self, path, body):
        _, headers = self.call("GET", path)
        return self.call("PATCH", path, body, etag=(headers.get("ETag") or '""').strip('"'))[0]


def money(quetzales):
    return round(quetzales * 100)


def q(cents):
    return "Q{:,.2f}".format(cents / 100)


def items(data):
    return data["items"] if isinstance(data, dict) and "items" in data else data


def free_terminal(session, branch_id):
    """Slice 15b (BR-POS-010, UC-POS-012 A1): the first free active terminal of a branch, by code; the seeds give three per branch."""
    found = items(session.get("/cash-terminals?branchId=%s&status=ACTIVA&free=true&size=1" % branch_id))
    if not found:
        raise SystemExit("no free cash terminal at branch %s: the seeds give three per branch (db/seeds/160_demo_cash.sql)" % branch_id)
    return found[0]["id"]


def demo_products(session):
    """090's products of the first company (AB-0nn, SV-0nn), found by code among the catalogue the 140 seed adds."""
    found = []
    for prefix in ("AB-0", "SV-0"):
        found += [p for p in items(session.get("/products?q=%s&size=50" % prefix)) if p["code"].startswith(prefix)]
    return sorted(found, key=lambda p: p["code"])


def ago(days):
    return (TODAY - datetime.timedelta(days=days)).isoformat()


def sample_photo(width=640, height=480):
    """A real PNG for the live photo upload (JPG, PNG or WebP up to 10 MB): left half blue, right half gold."""
    def chunk(kind, data):
        body = kind + data
        return struct.pack(">I", len(data)) + body + struct.pack(">I", zlib.crc32(body) & 0xFFFFFFFF)
    row = b"\x00" + b"".join(bytes((30, 58, 95) if x < width // 2 else (201, 162, 39)) for x in range(width))
    header = struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0)
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header) + chunk(b"IDAT", zlib.compress(row * height, 9))
            + chunk(b"IEND", b""))


def split(total, shares):
    """Splits integer cents by shares (floats summing to 1); the remainder goes to the last part."""
    parts = [int(total * s) for s in shares[:-1]]
    return parts + [total - sum(parts)]


def main():
    if not PASSWORD:
        sys.exit("Set BBA_DEMO_PASSWORD (the demo password is in db/seeds/README.md).")
    if TODAY.year != 2026 or TODAY.month < 7:
        sys.exit("The story is built for the months July to December 2026 (today is %s)." % TODAY)
    prev_year, prev_month = TODAY.year, TODAY.month - 1  # the month the bank statement is reconciled for
    pm = lambda day: datetime.date(prev_year, prev_month, day).isoformat()

    admin = Session("admin")
    contador = Session("contador")
    tesoreria = Session("tesoreria")
    finanzas = Session("finanzas")
    compras = Session("compras")
    revisor = Session("revisor")
    logistica = Session("logistica")
    ventas = Session("ventas")
    cajero = Session("cajero")
    supervisor = Session("supervisor")  # the store supervisor (slice 15b, D8): reviews the cashier's closes
    revisor_ventas = Session("revisorventas")  # validates a customer (VENTAS_REV, UC-CLI-005)
    comercial = Session("comercial")  # approves it (COM_GER, UC-CLI-006)

    accounts = {}
    page = 1
    while True:
        data = admin.get("/accounts?size=200&page=%d" % page)
        for a in data["items"]:
            accounts[a["code"]] = a["id"]
        if not data["page"]["hasNext"]:
            break
        page += 1
    branches = {b["code"]: b["id"] for b in items(admin.get("/dimensions/branches?size=200"))}
    cost_centres = {c["code"]: c["id"] for c in items(admin.get("/dimensions/cost-centers?size=50"))}
    lines_of_business = {c["code"]: c["id"] for c in items(admin.get("/dimensions/business-lines?size=50"))}
    bank = {b["name"]: b["id"] for b in items(admin.get("/bank-accounts?size=50"))}
    suppliers = {s["nit"]: s for s in items(admin.get("/suppliers?size=50"))}
    customers = {c["legalName"]: c for c in items(admin.get("/customers?size=50"))}
    # The demo's own products (090's AB-0nn and SV-0nn), looked up by code: since slice 12g the first company also holds the
    # client's item master (140), whose codes sort before them, so the list's first page no longer has them.
    products = {p["code"]: p["id"] for p in demo_products(admin)}
    sup_economica = suppliers["45871236"]["id"]
    sup_estudiante = suppliers["1234567K"]["id"]
    hotel = customers["Corporación Hotelera del Lago, S.A."]["id"]
    fundacion = customers["Fundación Educativa Maya"]["id"]
    consumer = next(c for c in customers.values() if c["nit"] == "CF")["id"]
    quetzal = customers["Lucía Morales Ejemplo"]["id"]  # an associate, segment SOCIO (seed 110, BR-SAL-024, BR-CLI-013)
    bi, bac = bank["BI Monetaria principal"], bank["BAC Monetaria quetzales"]
    made = {}  # what the summary prints

    # ---- 1. Opening of the books, by hand (the accountant) -----------------------------------------------------------
    def entry(date, concept, reference, lines, entry_class="DI", partner=None):
        """lines: (account code, debit, credit, extra) with amounts in cents; extra holds branch/cost centre/business line codes.
        entry_class: DI, AJ or AP (slice 12e, BR-NUM-001). partner: (kind, id), required when a line is on a partner-control
        account (BR-COA-008, BR-JRN-017; seed 130 gives the kinds), else None."""
        body_lines = []
        for code, debit, credit, extra in lines:
            line = {"accountId": accounts[code], "debit": debit, "credit": credit}
            if extra.get("branch"):
                line["branchId"] = branches[extra["branch"]]
            if extra.get("cc"):
                line["costCenterId"] = cost_centres[extra["cc"]]
            if extra.get("bl"):
                line["businessLineId"] = lines_of_business[extra["bl"]]
            body_lines.append(line)
        body = {"date": date, "type": entry_class, "concept": concept, "reference": reference, "lines": body_lines}
        if partner:
            body["partner"] = {"kind": partner[0], "id": partner[1]}
        return contador.post("/journal-entries", body)

    # The seeded stock posted nothing to the ledger (APERTURA moves stock only), so the books open with its value.
    # Seed 090: sum of quantity x cost over the seven goods of the first company.
    opening_stock = money(4066.40)
    opening_bank, opening_cash = money(80000), money(5000)
    # Seed 130's three opening fixed assets (slice 19a), cost and accumulated depreciation through December 2025, by class
    # account, so the asset book ties to the ledger (UC-AST-010): VEH, COMP and MOB.
    fixed_assets = [("121010108", 28500000, "121010192", 15675000), ("121010103", 4200000, "121010187", 2099790),
                    ("121010102", 1850000, "121010186", 369996)]
    asset_cost = sum(cost for _, cost, _, _ in fixed_assets)
    asset_accumulated = sum(acc for _, _, _, acc in fixed_assets)
    asset_lines = [line for asset, cost, accumulated_account, acc in fixed_assets
                   for line in ((asset, cost, 0, {}), (accumulated_account, 0, acc, {}))]
    entry("2026-01-02", "Saldos iniciales del ejercicio 2026", "APERTURA-2026", [
        ("111020101", opening_bank, 0, {}), ("111010101", opening_cash, 0, {}), ("113010201", opening_stock, 0, {})]
        + asset_lines
        + [("311010101", 0, opening_bank + opening_cash + opening_stock + asset_cost - asset_accumulated, {})], entry_class="AP")
    print("opening entry: bank %s, cash %s, stock %s, fixed assets %s less %s" % (q(opening_bank), q(opening_cash), q(opening_stock),
                                                                                 q(asset_cost), q(asset_accumulated)))

    # Slice 12f (UC-INV-021): one opening load per branch, by the logistics manager, on the goods seed 090 gave no stock there
    # (every good has stock at 0101, so 0101 gets none), at each good's seeded cost, dated like the seeded openings. Each load
    # posts its own AP entry against Socios. Recorded before any purchase or sale, so no good has moved at its branch yet.
    # Each quantity is above the good's minimum, so no load adds a "Bajo" tag; nothing later in the story moves these goods at these
    # branches, so the three loads add Q2,392.30 to Inventario (113010201, class AB's account) and to Socios, nothing else.
    opening_plan = {
        "0201": [("AB-003", 40, 620), ("AB-004", 30, 780), ("AB-009", 12, 2140), ("AB-010", 10, 2870)],
        "0301": [("AB-002", 30, 265), ("AB-004", 30, 780), ("AB-005", 15, 1850)],
        "0401": [("AB-001", 60, 240), ("AB-002", 40, 265), ("AB-003", 40, 620), ("AB-005", 15, 1850)],
    }
    made["openings"] = []
    for branch, goods in opening_plan.items():
        load = logistica.post("/stock-openings", {
            "branchId": branches[branch], "cutDate": "2026-01-02", "counterAccountId": accounts["311010101"], "source": "MANUAL",
            "lines": [{"productId": products[code], "quantity": units * 1000, "value": units * cost} for code, units, cost in goods]})
        made["openings"].append((load["number"], branch, q(load["total"]), load["entry"]["number"]))
    print("opening loads: %s" % ", ".join("%s at %s %s (entry %s)" % row for row in made["openings"]))

    # ---- 2. Monthly summary entries, January to the month before today ---------------------------------------------
    season = [0.85, 0.88, 0.95, 0.92, 1.00, 1.02, 1.05, 1.04, 1.08, 1.12, 1.20, 1.25]
    retail_base = 32000
    history = []
    for month in range(1, TODAY.month):
        name = "%s 2026" % SPANISH_MONTHS[month - 1]
        last_day = (datetime.date(2026, month % 12 + 1, 1) - datetime.timedelta(days=1)).day if month < 12 else 31
        date = datetime.date(2026, month, min(last_day, 28)).isoformat()
        retail = money(round(retail_base * season[month - 1]))
        mensajeria, transporte = money(round(retail_base * season[month - 1] * 0.26)), money(round(retail_base * season[month - 1] * 0.17))
        by_branch = dict(zip(["0101", "0201", "0301", "0401"], split(retail, [0.40, 0.25, 0.20, 0.15])))
        revenue_lines = [("411010101", 0, amount, {"branch": b, "cc": "02", "bl": "05"}) for b, amount in by_branch.items()]
        revenue_lines += [("411020105", 0, mensajeria, {"branch": "0101", "cc": "03", "bl": "02"}),
                          ("411020102", 0, transporte, {"branch": "0201", "cc": "03", "bl": "01"})]
        total = retail + mensajeria + transporte
        entry(date, "Resumen de ventas de %s" % name, "RES-VTA-%02d" % month,
              [("111020101", total, 0, {})] + revenue_lines)
        cost = {b: int(a * 0.60) for b, a in by_branch.items()}
        cost_mens, cost_transp = int(mensajeria * 0.55), int(transporte * 0.55)
        retail_cost = sum(cost.values())
        entry(date, "Costo de ventas de %s" % name, "RES-COS-%02d" % month,
              [("511010101", c, 0, {"branch": b, "cc": "02", "bl": "05"}) for b, c in cost.items()]
              + [("511020501", cost_mens, 0, {"branch": "0101", "cc": "03", "bl": "02"}),
                 ("511020301", cost_transp, 0, {"branch": "0201", "cc": "03", "bl": "01"}),
                 ("113010201", 0, retail_cost, {}), ("111020101", 0, cost_mens + cost_transp, {})])
        entry(date, "Compras de mercadería al contado de %s" % name, "RES-COM-%02d" % month,
              [("113010201", retail_cost, 0, {}), ("111020101", 0, retail_cost, {})])
        services = money(1250 + 40 * month)
        entry(date, "Gastos de operación de %s" % name, "RES-GAS-%02d" % month,
              [("612010125", money(4500), 0, {"branch": "0101", "cc": "01"}),
               # Slice 18b stage 3: the administrative cost no line owns goes to business line 08 Corporativo, so the matrix shows it.
               ("612010101", money(8200), 0, {"cc": "01", "bl": "08"}),
               ("612010121", services, 0, {"cc": "01", "bl": "08"}),
               ("111020101", 0, money(4500) + money(8200) + services, {})])
        history.append((month, total))
    print("monthly summaries: %d months, %d entries" % (len(history), 4 * len(history)))

    # Slice 12e: an adjustment (AJ) on a supplier's account names the supplier (BR-JRN-017), and an entry posted twice is voided
    # by another person with its reversal dated today, in a later open month (ADR-0021; the one who posted cannot void it).
    adjustment = entry(pm(27), "Flete de noviembre pendiente de factura de La Económica", "AJ-FLETE-%02d" % prev_month,
                       [("612010121", money(350), 0, {"cc": "01"}), ("211010102", 0, money(350), {})],
                       entry_class="AJ", partner=("SUPPLIER", sup_economica))
    twice = entry(pm(26), "Pago de energía eléctrica (registrado dos veces)", "ENERGIA-%02d" % prev_month,
                  [("612010121", money(480), 0, {"cc": "01"}), ("111020101", 0, money(480), {})])
    finanzas.act("/journal-entries/%s/void" % twice["id"],
                 {"reason": "Registrada dos veces: el pago ya está en el resumen de gastos del mes", "reversalDate": TODAY.isoformat()})
    made["adjustments"] = (adjustment["number"], "AJ La Económica Q350.00", twice["number"], "anulada con reversión de " + TODAY.isoformat())
    print("adjustments: %s (AJ, partner La Económica), %s voided with its reversal dated today" % (adjustment["number"], twice["number"]))

    # ---- 3. The last days: credit sales (stock leaves before any purchase brings it in) ----------------------------
    # Slice 12d: the finance manager sets a branch price (UC-INV-024; its history row comes with it). AB-009 is not sold below.
    finanzas.call("PUT", "/products/%s/branch-prices/%s" % (products["AB-009"], branches["0101"]),
                  {"unitPrice": 3250, "reason": "Precio de temporada en la sucursal Zona 12", "confirmBelowCost": False}, etag="0")
    made["price_change"] = ("AB-009", "0101", 3250)
    print("branch price: AB-009 at 0101 %s" % q(3250))

    def sale(session, customer, date, lines, condition="CREDITO", received=None, branch="0101", quote=None):
        body = {"customerId": customer, "saleDate": date, "branchId": branches[branch], "costCenterId": cost_centres["02"],
                "businessLineId": lines_of_business["05"], "condition": condition,
                "lines": [{"productId": products[code], "quantity": int(qty * 1000)} for code, qty in lines]}
        if received:
            body["receivedIn"] = received
        if quote:
            # Slice 15a (UC-SAL-003 A13): the sale converts the quote, at the quoted prices. They are the list prices at 0101 and
            # the quote has no discount, so no supervisor is asked (BR-SAL-023); a price off the list would need a co-signature.
            body["quoteId"] = quote["id"]
            body["lines"] = [{"productId": line["product"]["id"], "quantity": line["quantity"], "unitPrice": line["unitPrice"]}
                             for line in quote["lines"]]
        return session.post("/sales", body)

    def quote(session, date, lines, customer=None, prospect=None, discount=0):
        """Slice 15a (UC-SAL-022): a quote at 0101, priced at its list price there (no price sent, BR-INV-024), valid 15 days."""
        body = {"quoteDate": date, "validityDays": 15, "branchId": branches["0101"], "discount": discount,
                "lines": [{"productId": products[code], "quantity": int(qty * 1000)} for code, qty in lines]}
        if customer:
            body["customerId"] = customer
        else:
            body["prospect"] = prospect
        return session.post("/quotes", body)

    # Two quotes (slice 15a): a prospect's left open for the presenter to convert or cancel, and the hotel's converted into
    # s3 below at its list prices, the same lines s3 always had, so no balance of the story changes. The open one has a discount:
    # converted on screen, it asks the supervisor for it (BR-SAL-023), as any manual discount.
    q_open = quote(ventas, ago(3), [("AB-003", 50), ("SV-001", 40)],
                   prospect={"name": "Constructora Peñón, S.A.", "nit": "4455667", "contact": "Ana López, 5555-1234"}, discount=5000)
    q_hotel = quote(ventas, ago(2), [("AB-004", 30), ("AB-005", 10), ("SV-001", 180)], customer=hotel)

    s1 = sale(ventas, hotel, ago(4), [("AB-001", 30), ("AB-002", 40), ("AB-005", 6), ("SV-001", 120)])
    s5 = sale(ventas, fundacion, ago(3), [("AB-001", 20), ("SV-001", 60)])  # stays unpaid: a second customer in the aging
    s2 = sale(ventas, fundacion, ago(2), [("AB-003", 25), ("AB-004", 20), ("SV-001", 100)])
    # The voided sale is dated today: a sale is voided only within its own month (BR-SAL-001, a-12, SAL_VOID_WINDOW_CLOSED), and a
    # sale dated days back falls in the previous month when the story runs on the first days of one.
    s_void = sale(ventas, hotel, TODAY.isoformat(), [("AB-002", 10)])
    s3 = sale(contador, hotel, ago(1), [("AB-004", 30), ("AB-005", 10), ("SV-001", 180)], quote=q_hotel)
    # The sale voided by another person (the one who issued it cannot void it, BR-APR-007).
    finanzas.act("/sales/%s/void" % s_void["id"], {"reason": "Cliente equivocado: se emitió a nombre de otro cliente",
                                                  # The goods of the wrong customer's invoice never left (UC-SAL-004 E23).
                                                  "goodsOutcome": "NO_SALIO"})
    made["sales"] = [s["number"] for s in (s1, s5, s2, s_void, s3)]
    print("credit sales: %s (one voided)" % ", ".join(made["sales"]))
    made["quotes"] = [(q_open["number"], q_open["total"], "ABIERTA"), (q_hotel["number"], q_hotel["total"], "CONVERTIDA " + s3["number"])]
    print("quotes: %s" % ", ".join("%s %s %s" % (n, q(t), state) for n, t, state in made["quotes"]))

    # ---- 4. Two counter sessions (the cashier) ----------------------------------------------------------------------
    # T-PRICE stage 5 (UC-INV-028): the discount of each segment, set after the credit sales above (an institutional customer's
    # sale now takes its discount, so the story's figures before it stay as they were). SOCIO keeps its default, 5 %.
    for segment, rate in (("EMPLEADO", 1000), ("INSTITUCIONAL", 300)):
        current = admin.get("/price-settings")
        admin.call("PATCH", "/price-settings", {"segment": segment, "rateBp": rate, "reason": "Tasa de la demostración"},
                   etag=str(current["version"]))
    made["segment_rates"] = {k: v for k, v in admin.get("/price-settings").items() if k.endswith("Bp")}
    print("segment discounts: %s" % json.dumps(made["segment_rates"], sort_keys=True))

    def counter_session(branch, float_cents, cash_sales, card_sales, associate_sales=()):
        session = cajero.post("/cash-sessions", {"branchId": branches[branch], "terminalId": free_terminal(cajero, branches[branch]),
                                                   "openingFloat": float_cents})
        for lines in cash_sales:
            sale(cajero, consumer, TODAY.isoformat(), lines, "CONTADO", {"kind": "CASH"}, branch)
        for customer, lines in associate_sales:
            # At the till a SOCIO's sale takes the segment discount by itself (T-PRICE stage 5, BR-SAL-024).
            made["associate_sale"] = sale(cajero, customer, TODAY.isoformat(), lines, "CONTADO", {"kind": "CASH"}, branch)
        for lines in card_sales:
            sale(cajero, consumer, TODAY.isoformat(), lines, "CONTADO", {"kind": "CARD", "reference": "VOU-000412"}, branch)
        return session

    first = counter_session("0101", money(500), [[("AB-001", 12), ("AB-002", 6)], [("AB-003", 10)], [("AB-005", 3)]],
                            [[("AB-001", 20), ("AB-004", 5)], [("AB-005", 4)]])
    state = cajero.get("/cash-sessions/" + first["id"])
    cash_in = state["cashSales"]
    deposit = (cash_in // 100) * 100  # a round deposit; the float stays in the drawer
    cajero.post("/cash-sessions/%s/deposits" % first["id"], {"bankAccountId": bac, "amount": deposit, "slipReference": "BOL-%s" % TODAY.strftime("%d%m")})
    state = cajero.get("/cash-sessions/" + first["id"])
    expected = state["expectedCash"]
    cajero.act("/cash-sessions/%s/close" % first["id"], {"countedCash": expected - money(20), "expectedCash": expected,
                                                        "notes": "Faltante de Q20.00 en el cambio",
                                                        "costCenterId": cost_centres["02"], "businessLineId": lines_of_business["05"]})
    # Slice 15b (D6): the first company's limit is Q0.00 (seed 160), so even this Q20.00 shortage waits for a second person's
    # review (UC-POS-007); the store supervisor confirms it and puts it on the cashier (slice 15b stage 4, BR-POS-013): the shortage
    # posts to CASH_SHORTAGE_RECEIVABLE, a receivable from the cashier.
    supervisor.act("/cash-sessions/%s/review" % first["id"], {"decision": "CONFIRM",
                                                              "reason": "Recontado con la cajera: faltan Q20.00 del cambio.",
                                                              "bearer": "CASHIER"})
    closed = cajero.get("/cash-sessions/" + first["id"])
    first_cashier_id = closed["cashier"]["id"]  # `closed` is reused below for the old months' close (part 9)
    card_gross = closed["cardSales"]
    made["session1"] = (closed["number"], closed["status"], deposit, card_gross)

    second = counter_session("0201", money(300), [[("AB-001", 5)], [("AB-002", 8)]], [], [(quetzal, [("AB-001", 3)])])
    associate = cajero.get("/sales/" + made["associate_sale"]["id"])
    made["associate_sale"] = (associate["number"], associate["discountKind"], associate["discount"], associate["total"])
    print("associate sale: %s %s discount %s, total %s" % (made["associate_sale"][0], made["associate_sale"][1],
                                                           q(made["associate_sale"][2]), q(made["associate_sale"][3])))
    # One sale per segment (T-PRICE stage 5, the user's answer of 2026-12-08): the SOCIO's above, at the counter; the same
    # associate's on credit, counted in the cashier's open session (BR-POS-004); an EMPLEADO's at the counter; an institutional
    # customer's invoice; the consumer final's (PUBLICO), which takes none.
    employee = customers["Jorge Castillo Ejemplo"]["id"]
    segment_sales = {
        "SOCIO credit": sale(cajero, quetzal, TODAY.isoformat(), [("AB-002", 2)], "CREDITO", None, "0201"),
        "EMPLEADO": sale(cajero, employee, TODAY.isoformat(), [("AB-001", 2)], "CONTADO", {"kind": "CASH"}, "0201"),
        "INSTITUCIONAL": sale(ventas, fundacion, TODAY.isoformat(), [("AB-001", 4)]),
        "PUBLICO": sale(cajero, consumer, TODAY.isoformat(), [("AB-005", 1)], "CONTADO", {"kind": "CASH"}, "0201"),
    }
    made["segment_sales"] = [("SOCIO", made["associate_sale"][0], made["associate_sale"][1], "SOCIO", made["associate_sale"][2])]
    for name, made_sale in segment_sales.items():
        shown = cajero.get("/sales/" + made_sale["id"])
        made["segment_sales"].append((name, shown["number"], shown["discountKind"], shown.get("discountSegment"), shown["discount"]))
    print("segment sales: %s" % "; ".join("%s %s %s %s %s" % (n, num, kind, seg, q(d)) for n, num, kind, seg, d in made["segment_sales"]))
    state = cajero.get("/cash-sessions/" + second["id"])
    expected = state["expectedCash"]
    cajero.act("/cash-sessions/%s/close" % second["id"], {"countedCash": expected - money(350), "expectedCash": expected,
                                                         "notes": "Diferencia por cambio mal entregado",
                                                         "costCenterId": cost_centres["02"], "businessLineId": lines_of_business["05"]})
    review = cajero.get("/cash-sessions/" + second["id"])
    made["session2"] = (review["number"], review["status"])
    print("cash sessions: %s %s (deposit %s, card %s), %s %s" % (made["session1"][0], made["session1"][1], q(deposit), q(card_gross),
                                                                   made["session2"][0], made["session2"][1]))

    # ---- 5. Receipts into the BAC account (treasury) ---------------------------------------------------------------
    s1_total, s2_total = s1["total"], s2["total"]
    cheque_no = "48213"
    r1 = tesoreria.post("/receipts", {"customerId": hotel, "receiptDate": TODAY.isoformat(), "form": "TRANSFERENCIA", "bankAccountId": bac,
                                      "reference": "TRF-HL-%s" % TODAY.strftime("%d%m"), "amount": s1_total,
                                      "applications": [{"saleId": s1["id"], "amount": s1_total}]})
    r2 = tesoreria.post("/receipts", {"customerId": fundacion, "receiptDate": TODAY.isoformat(), "form": "CHEQUE", "bankAccountId": bac,
                                      "reference": cheque_no, "amount": s2_total,
                                      "applications": [{"saleId": s2["id"], "amount": s2_total}]})
    made["receipts"] = (r1["number"], s1_total, r2["number"], s2_total)
    print("receipts: %s %s, %s %s" % (r1["number"], q(s1_total), r2["number"], q(s2_total)))

    def certified(sale_id):
        """The simulated certifier answers after the commit (ADR-0018): an advance is applied, and a sale collected, once certified."""
        for _ in range(40):
            shown = ventas.get("/sales/" + sale_id)
            if shown["felStatus"] == "CERTIFICADO":
                return shown
            time.sleep(0.25)
        sys.exit("sale %s was not certified" % sale_id)

    # ---- 5b. Slice 14f: a customer's advance and its application (BR-SAL-033, BR-SAL-034) -----------------------------
    # The foundation pays Q5,600.00 ahead by transfer: an invoice of its own (kind ANTICIPO, one line, its base on
    # CUSTOMER_ADVANCES, seed 070; the foundation is IVA-exempt, so no IVA). A later credit sale (Q3,000.00 less its 3 %
    # segment discount) applies half of it: its invoice is for the balance only.
    # Issued by the administrator: a sale received on a bank account needs bank.read, which the sales assistant lacks (UC-SAL-003).
    customer_advance = admin.post("/sales", {
        "customerId": fundacion, "saleDate": TODAY.isoformat(), "branchId": branches["0101"], "costCenterId": cost_centres["02"],
        "businessLineId": lines_of_business["05"], "condition": "CONTADO", "kind": "ANTICIPO",
        "receivedIn": {"kind": "BANK_ACCOUNT", "bankAccountId": bac, "reference": "TRF-ANT-%s" % TODAY.strftime("%d%m")},
        "lines": [{"description": "Anticipo de servicios de limpieza, enero", "amount": money(5600)}]})
    certified(customer_advance["id"])
    advance_sale = ventas.post("/sales", {
        "customerId": fundacion, "saleDate": TODAY.isoformat(), "branchId": branches["0101"], "costCenterId": cost_centres["02"],
        "businessLineId": lines_of_business["05"], "condition": "CREDITO",
        "lines": [{"productId": products["SV-001"], "quantity": 120 * 1000}],
        "advanceApplications": [{"advanceSaleId": customer_advance["id"], "amount": money(2800)}]})
    balance = ventas.get("/sales/" + customer_advance["id"])["advanceBalance"]
    made["customer_advance"] = (customer_advance["number"], customer_advance["total"], advance_sale["number"],
                                advance_sale["advanceApplied"], advance_sale["total"], balance)
    print("advance: %s %s; %s applies %s, invoiced %s; advance balance %s" % (
        customer_advance["number"], q(customer_advance["total"]), advance_sale["number"], q(advance_sale["advanceApplied"]),
        q(advance_sale["total"]), q(balance)))

    # ---- 5c. Slice 14f: an IVA withholding agent's receipt (BR-CLI-017, BR-SAL-035) -------------------------------------
    # The mark is sensitive (BR-CLI-004): the customer is requested with it and approved by two other people before its receipt.
    agent = ventas.post("/customers", {"legalName": "Distribuidora Agente Ejemplo, S.A.", "nit": "9081726", "customerType": "EMPRESA",
                                       "fiscalVerified": True, "segment": "INSTITUCIONAL", "vatWithholdingAgent": True,
                                       "creditEnabled": True, "creditLimit": money(50000), "creditDays": 30})
    agent = revisor_ventas.act("/customers/%s/validate" % agent["id"], version=agent["version"])
    agent = comercial.act("/customers/%s/approve" % agent["id"], version=agent["version"])
    agent_sale = sale(ventas, agent["id"], TODAY.isoformat(), [("SV-001", 300)])
    agent_sale = certified(agent_sale["id"])
    vat_withheld = (agent_sale["vat"] * 1500 + 5000) // 10000  # 15 % of its IVA, half up: the agents' rate (BR-TAX-011, a-39 a)
    agent_receipt = tesoreria.post("/receipts", {
        "customerId": agent["id"], "receiptDate": TODAY.isoformat(), "form": "TRANSFERENCIA", "bankAccountId": bac,
        "reference": "TRF-AG-%s" % TODAY.strftime("%d%m"), "amount": agent_sale["total"] - vat_withheld,
        "applications": [{"saleId": agent_sale["id"], "amount": agent_sale["total"],
                          "vatWithheld": {"amount": vat_withheld, "certificateNumber": "CR-%s-0001" % TODAY.strftime("%Y%m"),
                                          "certificateDate": TODAY.isoformat()}}]})
    made["agent_receipt"] = (agent["code"], agent_sale["number"], agent_receipt["number"], vat_withheld)
    print("withholding agent %s: %s collected by %s, IVA withheld %s" % (agent["code"], agent_sale["number"], agent_receipt["number"], q(vat_withheld)))

    # ---- 6. Supplier invoices and payments over the last months ------------------------------------------------------
    price = {"AB-001": 2.69, "AB-002": 2.97, "AB-003": 6.94, "AB-004": 8.74, "AB-005": 20.72}  # unit price with IVA, from the costs
    serial = [1000]

    def next_dte():
        serial[0] += 1
        return "DM", str(serial[0])

    def invoice(supplier, date, lines, branch="0101", authorization=None, order=None, notes=None, dte_type="FACT", advance=None):
        series, number = next_dte()
        body = {"supplierId": supplier, "branchId": branches[branch], "invoiceDate": date, "dteType": dte_type,
                "dteSeries": series, "dteNumber": number, "vatCredit": True, "lines": lines}
        if authorization:
            body["dteAuthorization"] = authorization
        if order:
            body["purchaseOrderId"] = order
        if notes:
            body["notes"] = notes
        if advance:
            body["advanceId"] = advance  # BR-PAY-032: the supplier's open advance applied, at most its balance
        return contador.post("/supplier-invoices", body)

    def goods(target_cents):
        """Two goods lines worth about target_cents (IVA included): returns the request lines."""
        lines = []
        for code, share in (("AB-003", 0.5), ("AB-004", 0.3), ("AB-002", 0.2)):
            qty = max(1, round(target_cents / 100 * share / price[code]))
            lines.append({"kind": "INVENTARIO", "productId": products[code], "quantity": qty * 1000, "unitPrice": money(price[code])})
        return lines

    def expense(description, cents):
        return [{"kind": "GASTO", "description": description, "accountId": accounts["612010109"], "quantity": 1000, "unitPrice": cents}]

    cheque_seq = [20100]

    def pay(supplier, account, date, invoices, method=None):
        # Since slice 14b-5 a new payment is not by TRANSFERENCIA: the supplier's bank is the paying account's, so it is electronic.
        method = method or ("ELECTRONICO" if supplier == sup_economica else "CHEQUE")
        cheque_seq[0] += 1
        reference = str(cheque_seq[0]) if method == "CHEQUE" else "TRF-%d" % cheque_seq[0]
        payment = tesoreria.post("/supplier-payments", {
            "supplierId": supplier, "bankAccountId": account, "method": method, "reference": reference, "paymentDate": date,
            "lines": [{"invoiceId": inv["id"], "amount": inv["total"]} for inv in invoices]})
        return payment, reference

    #  (days ago, supplier, kind, target cents, paid) - the unpaid ones age into the 1-30, 31-60 and 61-90 buckets
    ledger_of_invoices = [
        (170, sup_economica, "goods", 420000, True), (150, sup_estudiante, "expense", 135000, True),
        (135, sup_economica, "goods", 510000, True), (120, sup_estudiante, "expense", 98000, True),
        (105, sup_estudiante, "expense", 164000, False), (95, sup_economica, "goods", 465000, True),
        (75, sup_economica, "goods", 390000, False), (60, sup_estudiante, "expense", 112000, True),
        (40, sup_estudiante, "expense", 148000, False), (38, sup_economica, "goods", 530000, True),
        (20, sup_economica, "goods", 480000, True)]
    unpaid = []
    branch_cycle = ["0101", "0201", "0301"]
    for position, (days, supplier, kind, target, paid) in enumerate(ledger_of_invoices):
        date = ago(days)
        if date < "2026-01-02":
            continue
        branch = branch_cycle[position % 3]
        lines = goods(target) if kind == "goods" else expense("Papelería y útiles", target)
        inv = invoice(supplier, date, lines, branch)
        if paid:
            payment_date = min(ago(max(days - 12, 0)), TODAY.isoformat())
            payment, _ = pay(supplier, bi, payment_date, [inv])
            finanzas.act("/supplier-payments/%s/approve" % payment["id"])
        else:
            unpaid.append((days, inv))
    pending_payment = None
    if unpaid:
        days, inv = unpaid[-1]  # the most recent unpaid: its payment waits for the finance manager's approval
        pending_payment, _ = pay(sup_estudiante, bi, TODAY.isoformat(), [inv])
        made["pending_payment"] = (pending_payment["number"], inv["number"], inv["total"])
    made["unpaid"] = [(d, i["number"], i["total"]) for d, i in unpaid]
    print("supplier invoices: %d (unpaid %s)" % (len(ledger_of_invoices), ", ".join("%s %s" % (n, q(t)) for _, n, t in made["unpaid"])))

    # ---- 7. Purchase orders through their approval chain, their invoices and a transfer -----------------------------
    def order(lines, quote=None, notes=None):
        body = {"supplierId": sup_economica, "branchId": branches["0101"], "orderDate": pm(17),
                "requiredDate": (TODAY + datetime.timedelta(days=14)).isoformat(), "quoteReference": quote, "notes": notes,
                "lines": [{"kind": "INVENTARIO", "productId": products[code], "quantity": int(qty * 1000),
                           "unitPrice": money(unit)} for code, qty, unit in lines]}
        return compras.post("/purchase-orders", body)

    # Level 1 (Q1,200.00): reviewed, approved and invoiced below.
    o1 = order([("AB-001", 500, 2.40)], notes="Reposición de agua pura")
    compras.act("/purchase-orders/%s/submit" % o1["id"])
    revisor.act("/purchase-orders/%s/review" % o1["id"])
    # Level 2 (Q12,000.00): authorised in one step (R3), left approved and not invoiced (the live invoice).
    o2 = order([("AB-003", 1500, 8.00)], quote="COT-2026-0142", notes="Arroz para la campaña de diciembre")
    compras.act("/purchase-orders/%s/submit" % o2["id"])
    logistica.act("/purchase-orders/%s/approve" % o2["id"])
    # Level 3 (Q28,800.00): reviewed, waits for the administrator (live).
    o3 = order([("AB-005", 1200, 24.00)], quote="COT-2026-0150", notes="Aceite, compra grande")
    compras.act("/purchase-orders/%s/submit" % o3["id"])
    revisor.act("/purchase-orders/%s/review" % o3["id"])
    # Level 1 (Q900.00): submitted, waits for the reviewer (live).
    o4 = order([("AB-004", 150, 6.00)], notes="Frijol")
    compras.act("/purchase-orders/%s/submit" % o4["id"])
    # A draft (Q420.00), for the buyer to finish live.
    o5 = order([("AB-002", 100, 4.20)], notes="Borrador de risitos")
    # Level 1 (Q2,240.00), approved: the order the received-DTE file points at (live).
    o6 = order([("AB-002", 800, 2.80)], notes="Risitos para diciembre")
    compras.act("/purchase-orders/%s/submit" % o6["id"])
    revisor.act("/purchase-orders/%s/review" % o6["id"])
    made["orders"] = [o["number"] for o in (o1, o2, o3, o4, o5, o6)]

    inv_o1 = invoice(sup_economica, pm(18), [{"kind": "INVENTARIO", "productId": products["AB-001"], "orderLineNo": 1,
                                              "quantity": 500000, "unitPrice": money(2.40)}],
                     authorization=str(uuid.uuid4()), order=o1["id"], notes="Factura de la orden " + o1["number"])
    inv_direct = invoice(sup_estudiante, pm(20), expense("Papelería y útiles", money(1500)), notes="Útiles de oficina")
    # The direct expense is paid by cheque from the BAC account (it appears on the reconciled statement).
    cheque_payment, cheque_reference = pay(sup_estudiante, bac, pm(24), [inv_direct], method="CHEQUE")
    finanzas.act("/supplier-payments/%s/approve" % cheque_payment["id"])
    made["story_invoices"] = [(inv_o1["number"], inv_o1["total"]), (inv_direct["number"], inv_direct["total"], cheque_reference)]

    # Slice 12c: a level-1 order (Q1,200.00) billed today at Q6.30 instead of Q6.00, so the invoice waits for the authorisation
    # of its difference (BR-PUR-009, live: the logistics manager authorises it or rejects it, then purchasing proposes the
    # order's revision and the accountant compares it again). Dated today: a waiting invoice holds its month open (BR-PER-005).
    o7 = order([("AB-004", 200, 6.00)], notes="Frijol, precio por confirmar")
    compras.act("/purchase-orders/%s/submit" % o7["id"])
    revisor.act("/purchase-orders/%s/review" % o7["id"])
    inv_waiting = invoice(sup_economica, TODAY.isoformat(), [{"kind": "INVENTARIO", "productId": products["AB-004"],
                                                             "orderLineNo": 1, "quantity": 200000, "unitPrice": money(6.30)}],
                          authorization=str(uuid.uuid4()), order=o7["id"], notes="Factura con precio distinto de la orden")
    made["orders"].append(o7["number"])
    made["waiting_invoice"] = (inv_waiting["number"], inv_waiting["status"], o7["number"])
    print("waiting invoice: %s %s on %s" % made["waiting_invoice"])

    # Slice 12c: an order whose invoice billed Q6.40 instead of Q6.00; the logistics manager rejects the difference, and the buyer
    # proposes the order's revision to the new price (UC-PUR-011), left waiting for the reviewer (live). Once it is approved the
    # accountant compares the invoice again (UC-PAY-015).
    o8 = order([("AB-004", 100, 6.00)], notes="Frijol, el proveedor anunció alza")
    compras.act("/purchase-orders/%s/submit" % o8["id"])
    revisor.act("/purchase-orders/%s/review" % o8["id"])
    inv_rejected = invoice(sup_economica, TODAY.isoformat(), [{"kind": "INVENTARIO", "productId": products["AB-004"],
                                                              "orderLineNo": 1, "quantity": 100000, "unitPrice": money(6.40)}],
                           authorization=str(uuid.uuid4()), order=o8["id"], notes="Factura con el precio nuevo del proveedor")
    logistica.act("/supplier-invoices/%s/reject-difference" % inv_rejected["id"],
                  {"reason": "El precio no es el de la orden; compras propondrá la revisión"})
    revised = compras.act("/purchase-orders/%s/revisions" % o8["id"], {
        "invoiceId": inv_rejected["id"], "reason": "El proveedor subió el precio del frijol; se acepta Q6.40 por unidad.",
        "lines": [{"lineNo": 1, "quantity": 100000, "unitPrice": money(6.40)}]})
    made["orders"].append(o8["number"])
    made["revision"] = (o8["number"], revised.get("pendingRevision"), inv_rejected["number"], "DIFERENCIA_RECHAZADA")
    print("order revision: %s revision %s pending, its invoice %s rejected" % made["revision"][:3])

    t = compras.post("/stock-transfers", {"originBranchId": branches["0101"], "destinationBranchId": branches["0301"],
                                         "lines": [{"productId": products["AB-003"], "quantity": 30000}]})
    logistica.act("/stock-transfers/%s/approve" % t["id"], version=t["version"])  # no read-by-id for transfers
    print("purchase orders: %s; story invoices: %s, %s; transfer: 1 completed" % (", ".join(made["orders"]), inv_o1["number"], inv_direct["number"]))

    # ---- 8. Bank movements (treasury) and the reconciled statement of the previous month -----------------------
    def movement(kind, account, date, amount_cents, ref, concept, counterpart=None, destination=None):
        body = {"kind": kind, "bankAccountId": account, "date": date, "amount": amount_cents, "bankReference": ref, "concept": concept}
        if counterpart:
            body["counterpartAccountId"] = accounts[counterpart]
        if destination:
            body["destinationBankAccountId"] = destination
        return tesoreria.post("/bank-movements", body)

    transfer_ref = "TRF-%s" % pm(10).replace("-", "")
    movement("TRANSFERENCIA", bi, pm(10), money(10000), transfer_ref, "Fondeo de la cuenta BAC", destination=bac)
    movement("NOTA_DEBITO_BANCARIA", bi, pm(15), money(75), "ND-5561", "Comisión por manejo de cuenta", counterpart="613010102")
    movement("NOTA_CREDITO_BANCARIA", bi, pm(16), money(120), "NC-2207", "Intereses del mes", counterpart="613010201")

    statement = tesoreria.post("/bank-accounts/%s/statements" % bac, {
        "year": prev_year, "month": prev_month, "source": "MANUAL", "openingBalance": 0,
        "lines": [{"date": pm(10), "amount": money(10000), "description": "TRANSFERENCIA RECIBIDA", "reference": transfer_ref},
                  {"date": pm(24), "amount": -inv_direct["total"], "description": "CHEQUE PAGADO %s" % cheque_reference,
                   "reference": cheque_reference}]})
    st_id = statement["id"]
    suggestions = tesoreria.get("/bank-statements/%s/suggestions" % st_id)
    for s in items(suggestions):
        tesoreria.post("/bank-statements/%s/matches" % st_id, {
            "lineIds": [s["line"]["id"]] if "line" in s else s["lineIds"],
            "items": [{"entryId": it["entryId"], "lineNo": it["lineNo"]} for it in (s["items"] if "items" in s else [s["item"]])]})
    closing = money(10000) - inv_direct["total"]
    st_version = tesoreria.call("GET", "/bank-statements/%s" % st_id)[1].get("ETag", '""').strip('"')
    tesoreria.post("/bank-statements/%s/close" % st_id, {"closingBalance": closing}, version=st_version)
    made["statement"] = (SPANISH_MONTHS[prev_month - 1], closing)
    print("bank statement of %s reconciled and closed: closing balance %s" % (made["statement"][0], q(closing)))

    # ---- 8b. Slice 19b: a fixed asset's transfer and a write-off (the accountant requests, the finance manager approves) -
    # The seeded pick-up (ANT-0001) moves to Quetzaltenango: a transfer posts nothing. The write-off is of a laptop bought
    # today on its own invoice and completed to start next month, so no month waits for its depreciation (BR-AST-018); its
    # approval posts the loss today (BAJ). The presenter may void it live as the administrator (UC-AST-015).
    pickup = next(a for a in items(contador.get("/fixed-assets?q=ANT-0001&status=ACTIVO")) if a["previousCode"] == "ANT-0001")
    transfer = contador.post("/fixed-asset-movements", {
        "assetId": pickup["id"], "kind": "TRASLADO", "reason": "Reasignado a la operación de occidente",
        "toBranchId": branches["0301"], "toCostCenterId": cost_centres["03"], "toCustodian": "Supervisor de Quetzaltenango"})
    finanzas.act("/fixed-asset-movements/%s/approve" % transfer["id"], version=transfer["version"])
    laptop_invoice = invoice(sup_estudiante, TODAY.isoformat(), [{
        "kind": "ACTIVO_FIJO", "description": "Laptop Lenovo ThinkPad", "accountId": accounts["121010103"], "quantity": 1000,
        "unitPrice": money(5600)}])
    laptop = items(contador.get("/fixed-assets?status=PENDIENTE&invoiceId=%s" % laptop_invoice["id"]))[0]
    laptop = contador.get("/fixed-assets/%s" % laptop["id"])
    next_month = "%d-%02d" % (TODAY.year + TODAY.month // 12, TODAY.month % 12 + 1)
    contador.post("/fixed-assets/%s/complete" % laptop["id"], {
        "classId": laptop["class"]["id"], "branchId": branches["0101"], "costCenterId": cost_centres["06"],
        "businessLineId": None, "startMonth": next_month}, version=laptop["version"])
    write_off = contador.post("/fixed-asset-movements", {
        "assetId": laptop["id"], "kind": "BAJA", "reason": "Robada del vehículo de reparto", "cause": "ROBO",
        "occurredOn": TODAY.isoformat(), "evidenceReference": "Denuncia MP-%s-1187" % TODAY.year})
    write_off = finanzas.act("/fixed-asset-movements/%s/approve" % write_off["id"], version=write_off["version"])
    made["asset_movements"] = (transfer["code"], write_off["code"], write_off["writeOff"]["entry"]["number"],
                               q(write_off["writeOff"]["bookValue"]))
    print("fixed assets: transfer %s approved, write-off %s posted as %s for %s" % made["asset_movements"])

    # ---- 8c. Slice 19c: the sale of a fixed asset (authorisation, then a back-office invoice) --------------------------
    # A second laptop, bought today and completed to start next month (nothing waits for its depreciation, BR-AST-018). The
    # accountant requests an authorisation to sell it at no less than Q4,500.00 and the finance manager approves it (BR-AST-017);
    # then the administrator invoices it to the foundation on credit at Q5,000.00: no discount, no cash session (the user's
    # decision of 2026-12-09). The invoice posts the sale and the disposal entry BAJ, and the asset is VENDIDO.
    sale_invoice = invoice(sup_estudiante, TODAY.isoformat(), [{
        "kind": "ACTIVO_FIJO", "description": "Laptop Dell Latitude", "accountId": accounts["121010103"], "quantity": 1000,
        "unitPrice": money(4800)}])
    sold_asset = items(contador.get("/fixed-assets?status=PENDIENTE&invoiceId=%s" % sale_invoice["id"]))[0]
    sold_asset = contador.get("/fixed-assets/%s" % sold_asset["id"])
    contador.post("/fixed-assets/%s/complete" % sold_asset["id"], {
        "classId": sold_asset["class"]["id"], "branchId": branches["0101"], "costCenterId": cost_centres["06"],
        "businessLineId": None, "startMonth": next_month}, version=sold_asset["version"])
    authorisation = contador.post("/fixed-asset-movements", {
        "assetId": sold_asset["id"], "kind": "VENTA", "reason": "Equipo de reemplazo: se vende a la fundación", "price": money(4500)})
    authorisation = finanzas.act("/fixed-asset-movements/%s/approve" % authorisation["id"], version=authorisation["version"])
    asset_sale = admin.post("/sales", {
        "customerId": fundacion, "saleDate": TODAY.isoformat(), "branchId": branches["0101"], "condition": "CREDITO",
        "lines": [{"fixedAssetId": sold_asset["id"], "unitPrice": money(5000)}]})
    made["asset_sale"] = (authorisation["code"], asset_sale["number"], q(asset_sale["total"]), sold_asset["code"])
    print("fixed asset sale: authorisation %s, invoice %s for %s, asset %s sold" % made["asset_sale"])

    # ---- 8d. Slice 14a: the ISR withheld at payment and its payment to SAT -------------------------------------------------
    # A supplier whose ISR is withheld when it is paid (BR-PAY-025): each payment of a whole invoice withholds 5 % of its base
    # without IVA (BR-TAX-009) and leaves a withholding pending to SAT; a base below Q2,500.00 withholds nothing (the third of the
    # previous month, Q2,000.00). The previous month's two withholdings are paid to SAT in one payment (prepared by the treasurer,
    # approved by the finance manager: BR-APR-002), the accountant recording SAT's certificate on both;
    # this month's two wait for the presenter's "Pagar a SAT", the second with its ISR adjusted down and the reason (BR-PAY-026).
    sup_rivera = suppliers["77665544"]["id"]

    def withheld(invoice_date, payment_date, cents, isr=None, reason=None):
        inv = invoice(sup_rivera, invoice_date, expense("Honorarios de asesoría contable", cents), notes="Honorarios con retención de ISR")
        cheque_seq[0] += 1
        line = {"invoiceId": inv["id"], "amount": inv["total"]}
        if isr is not None:
            line.update({"isrAmount": isr, "isrReason": reason})
        payment = tesoreria.post("/supplier-payments", {
            "supplierId": sup_rivera, "bankAccountId": bi, "method": "CHEQUE", "reference": str(cheque_seq[0]),
            "paymentDate": payment_date, "lines": [line]})
        return inv, finanzas.act("/supplier-payments/%s/approve" % payment["id"])

    for invoice_day, payment_day, cents in ((8, 10, 1_120_000), (15, 17, 560_000), (22, 24, 224_000)):
        withheld(pm(invoice_day), pm(payment_day), cents)
    previous_month = pm(1)[:7]
    pending = tesoreria.get("/isr-withholdings?status=PENDIENTE_SAT&size=1")["summary"]["months"]
    month_row = next(m for m in pending if m["month"].startswith(previous_month))
    sat_payment = tesoreria.post("/sat-payments", {
        "month": previous_month, "bankAccountId": bi, "paymentDate": TODAY.isoformat(), "total": month_row["total"],
        "count": month_row["count"], "method": "BANCASAT", "reference": "BS-%s" % TODAY.strftime("%d%m%y")})
    sat_payment = finanzas.act("/sat-payments/%s/approve" % sat_payment["id"], version=sat_payment["version"])
    paid = items(contador.get("/isr-withholdings?month=%s&sort=withholdingDate" % previous_month))
    for position, row in enumerate(paid[:2], start=1):
        contador.call("PATCH", "/isr-withholdings/%s" % row["id"], {
            "certificateNumber": "ISR-2026-%04d" % (4100 + position), "certificateDate": TODAY.isoformat()}, etag=row["version"])
    withheld(TODAY.isoformat(), TODAY.isoformat(), 336_000)
    withheld(TODAY.isoformat(), TODAY.isoformat(), 784_000, isr=30_000, reason="Constancia de exención parcial entregada por el proveedor")
    waiting = tesoreria.get("/isr-withholdings?status=PENDIENTE_SAT&size=1")["summary"]
    made["isr"] = (sat_payment["number"], q(sat_payment["total"]), sat_payment["status"], waiting["pendingCount"], q(waiting["pendingTotal"]),
                   len(waiting["months"]))
    print("ISR withheld: %s of %s paid to SAT (%s); pending %d for %s in %d month(s)" % (
        made["isr"][0], made["isr"][1], made["isr"][2], made["isr"][3], made["isr"][4], made["isr"][5]))

    # ---- 8e. Slice 14c-1: a supplier advance paid, applied by an invoice and its rest refunded -------------------------------
    # The purchasing assistant records an advance of Q5,000.00 to La Económica (UC-PAY-029), the treasurer pays it whole by a
    # transfer with its ANTICIPO line (as the script pays La Económica) and the finance manager approves (BR-PAY-045,
    # BR-APR-002); the accountant's invoice of Q3,360.00 applies it (BR-PAY-032), and the supplier gives back the Q1,640.00
    # left, deposited in BI (UC-PAY-033). The advance
    # ends "Liquidado" at balance 0: an open advance would make every later invoice of the supplier, the presenter's bulk record of
    # received DTEs among them, ask whether it applies it (UC-PAY-003 E24). The transfer's and the deposit's references are this
    # section's own.
    advance = compras.post("/advances", {
        "kind": "PROVEEDOR", "supplierId": sup_economica, "branchId": branches["0101"], "advanceDate": TODAY.isoformat(),
        "amount": money(5000), "purpose": "Anticipo para la compra de insumos de limpieza de diciembre"})
    cheque_seq[0] += 1
    advance_payment = tesoreria.post("/supplier-payments", {
        "supplierId": sup_economica, "bankAccountId": bi, "method": "ELECTRONICO", "reference": "TRF-%d" % cheque_seq[0],
        "paymentDate": TODAY.isoformat(), "lines": [{"kind": "ANTICIPO", "advanceId": advance["id"], "amount": advance["amount"]}]})
    advance_payment = finanzas.act("/supplier-payments/%s/approve" % advance_payment["id"])
    applying = invoice(sup_economica, TODAY.isoformat(), expense("Insumos de limpieza contra anticipo", money(3360)),
                       notes="Factura que aplica el anticipo %s" % advance["number"], advance=advance["id"])
    left = contador.get("/advances/" + advance["id"])["balance"]
    refund = tesoreria.post("/advance-refunds", {
        "advanceId": advance["id"], "bankAccountId": bi, "refundDate": TODAY.isoformat(), "amount": left,
        "reference": "DEP-ANT-%s" % TODAY.strftime("%d%m%y")})
    settled = contador.get("/advances/" + advance["id"])
    made["advance"] = (advance["number"], q(advance["amount"]), advance_payment["number"], applying["number"], q(left),
                       refund["number"], q(settled["balance"]))
    print("advance %s of %s: paid by %s, applied by invoice %s, %s refunded by %s; balance %s" % made["advance"])

    # ---- 9. Debit accounts for the received-DTE bulk record (admin; no new approval round) ---------------------------
    for supplier in (sup_economica, sup_estudiante):
        admin.patch("/suppliers/" + supplier, {"debitAccountId": accounts["612010109"]})

    # ---- 9a. Payroll: September's run (slices 20a to 20d) -----------------------------------------------------------------
    # Seed 180 leaves September's pay period validated for batch billing's demo. A validated period with labour files to pay holds
    # that month's close until an ordinary run of its frequency is approved (PRL_PERIODS_UNPAID, BR-PRL-037), so the story runs it:
    # human resources prepares the monthly run (the administrator's file, A-0001) and submits it; the accountant reviews it and the
    # finance manager approves it (BR-PRL-030, BR-PRL-040), which opens its first lot; treasury pays that lot (UC-PRL-026), posting
    # the entries NOM and PROV dated 30 September (the payer is none of the three, so `tesoreria@` pays).
    rrhh = Session("rrhh")
    # V338:Q5 (RUN-1): no run is closed. The approval opens the run's first payment lot; the lot's payment posts the NOM and PROV entries,
    # and September's close waits for it (PRL_PERIODS_UNPAID). A transfer recipient's bank details are verified when the run is sent
    # (PRL_BANK_NOT_VERIFIED), so `finanzas@` (employee.verify, not the person who set them) verifies the two files' employees first.
    for labour_file in items(rrhh.get("/payroll/employees?size=50")):
        if labour_file["employeeCode"] in ("A-0001", "A-0002"):
            employee_id = labour_file["employee"]["id"]
            employee = finanzas.get("/employees/%s" % employee_id)
            if not employee.get("bankVerified"):
                finanzas.act("/employees/%s/verify-bank" % employee_id, None, version=employee["version"])
    september = next(p for p in items(rrhh.get("/payroll/periods?size=50")) if p["month"] == "%d-09" % TODAY.year and p["kind"] == "MES")

    def pay_first_lot(run, tag):
        """Treasury pays the run's first lot from the BI account: a transfer reference, and a cheque number for each cheque line."""
        lot = tesoreria.get("/payroll/lots/%s" % run["lots"][0]["id"])
        lines = [line for line in lot["lines"] if line["net"] > 0]
        cheques = [{"employeeId": line["employeeId"], "number": str(910000 + n)}
                   for n, line in enumerate(l for l in lines if l["method"] == "CHEQUE")]
        body = {"bankAccountId": bi, "date": TODAY.isoformat(), "lotId": lot["id"], "cheques": cheques}
        if any(line["method"] == "TRANSFERENCIA" for line in lines):
            body["transferReference"] = "TRF-DEMO-%s" % tag
        tesoreria.post("/payroll/runs/%s/payment" % run["id"], body)
        return tesoreria.get("/payroll/lots/%s" % lot["id"])

    def confirm_control(period_id, frequency):
        """Declares each kind of movement and confirms the fortnight's roster as `rrhh@` (UC-PRL-109..111, BR-PRL-076): a run of an
        ordinary kind is not prepared without it. Each answer is the truthful one (Si when the control lists movements of the kind) and
        carries the fingerprint just read; a leftover draft or pending file change stops the confirmation with the API's own code."""
        base = "/payroll/periods/%s/personnel-control" % period_id
        control = rrhh.get("%s?frequency=%s" % (base, frequency))
        if control["gate"]["reason"] is None:
            return control
        for kind in ("ALTA", "BAJA", "SUSPENSION"):
            declaration = next(d for d in control["declarations"] if d["kind"] == kind)
            body = {"frequency": frequency, "answer": any(m["kind"] == kind for m in control["movements"]), "seen": declaration["seen"]}
            control = rrhh.call("PUT", "%s/declarations/%s" % (base, kind), body)[0]
        return rrhh.post("%s/confirm" % base, {"frequency": frequency, "seen": control["rosterFingerprint"]})

    def operator_check(run):
        """The operator's check before the send (UC-PRL-091, UC-PRL-092, UC-PRL-021): `rrhh@` saves the card of each employee of a run
        of a closing period (`Q2` or `MES`), generates the operator report, and returns the body that names it with the check; the
        one who sends the run is the one who generated the report."""
        current = rrhh.get("/payroll/runs/%s" % run["id"])
        if current["kind"] == "ORDINARIA" and current["periodKind"] != "Q1":
            for line in current["employees"]:
                rrhh.post("/payroll/runs/%s/cards/%s" % (run["id"], line["fileId"]), {"checked": True}, version=current["version"])
        report = rrhh.post("/payroll/runs/%s/operator-reports" % run["id"], None, version=current["version"])
        return {"operatorReportId": report["id"], "checked": True}

    confirm_control(september["id"], "MENSUAL")
    payroll_run = rrhh.post("/payroll/runs", {"periodId": september["id"], "kind": "ORDINARIA", "frequency": "MENSUAL"})
    payroll_run = rrhh.act("/payroll/runs/%s/submit" % payroll_run["id"], operator_check(payroll_run))
    payroll_run = contador.act("/payroll/runs/%s/review" % payroll_run["id"], {})
    payroll_run = finanzas.act("/payroll/runs/%s/approve" % payroll_run["id"], {})
    paid = pay_first_lot(payroll_run, "SEP-1")
    made["payroll"] = (payroll_run["number"], payroll_run["periodMonth"], q(payroll_run["gross"]), q(payroll_run["net"]),
                       paid["number"], paid["payment"]["entryNumber"])
    # T-PRL P2: seed 170's third file (A-0002) is paid in two halves, and the month holds its close until its settlement's first lot
    # is paid too (BR-PRL-037); the month has no advance, so it settles whole (BR-PRL-021).
    confirm_control(september["id"], "MENSUAL_ANTICIPO")
    settlement = rrhh.post("/payroll/runs", {"periodId": september["id"], "kind": "ORDINARIA", "frequency": "MENSUAL_ANTICIPO"})
    settlement = rrhh.act("/payroll/runs/%s/submit" % settlement["id"], operator_check(settlement))
    settlement = contador.act("/payroll/runs/%s/review" % settlement["id"], {})
    settlement = finanzas.act("/payroll/runs/%s/approve" % settlement["id"], {})
    pay_first_lot(settlement, "SEP-2")
    print("payroll run %s of %s: gross %s, net %s, reviewed by the accountant, approved by the finance manager (no close step), "
          "its first lot %s paid by treasury with the entry %s" % made["payroll"])

    # ---- 9a-2. Four smaller features, one step each, left for the presenter's live acts -------------------------------------
    new_features(admin, finanzas, tesoreria, contador, ventas, comercial, accounts, branches, cost_centres, lines_of_business,
                 s5, made)

    # ---- 9a-3. The Asociación Solidarista's story (tenant ...0003; T-ASOC S5), before 9b closes the old months -------------------
    association_story(made)

    # ---- 9b. The months before the previous one closed by a person (slice 13b; ADR-0023 amendment 2, point 5) --------------
    # Everything above has posted. January to two months back are closed the way a company closes them, every check passing:
    # the month's depreciation generated by the accountant, the BI account's statement of the month typed in by treasury (each line
    # mirroring a book item, matched with it and closed at its balance; BAC has no movement before the previous month), then the
    # close by the finance manager. The other two companies post nothing, so their months close as they are. Without this the
    # periods' nightly pass (on in the AWS demo once its seeding deploy is followed by a plain one) closes those months by force.
    closed = close_old_months(contador, tesoreria, finanzas, bi)
    for other in ("admin2", "admin3"):
        session = Session(other)
        closed += close_old_months(session, session, session, None)
    made["closed_months"] = closed
    print("months closed by a person: %d (January to %s, three companies)" % (closed, SPANISH_MONTHS[TODAY.month - 3]))
    # ---- 9c. Track T-AR: segments, a roster batch and a contract (the sales assistant) ---------------------------------
    # The segments come with seed 110 (BR-CLI-013); the summary counts them. The roster batch is invented: never an associate's
    # name or SAP code from the prototype (the client loads its own file live, UC-CLI-010). It is left waiting for its review,
    # so the presenter validates and approves it live as two people (UC-CLI-012, BR-CLI-014). The foundation gets one
    # institutional contract beside the hotel's two seeded ones (UC-CLI-015, BR-CLI-016).
    tag = uuid.uuid4().hex[:4].upper()
    roster = [("DEMO-%s-%d" % (tag, n), name, "9%012d" % (uuid.uuid4().int % 10**12), limit)
              for n, (name, limit) in enumerate([("Andrea Pérez Ejemplo", money(1500)), ("Mario López Ejemplo", None),
                                                 ("Sofía Ramírez Ejemplo", money(800)), ("Luis Herrera Ejemplo", None)], 1)]
    batch = ventas.post("/customer-batches", {"sourceLabel": "Padrón de asociados de ejemplo %s" % tag, "rows": [
        # A cash row omits the credit keys (they default to 0, BR-CLI-003): the body reader refuses an explicit null as REQUIRED.
        {"employeeCode": code, "legalName": name, "idKind": "CUI", "nit": cui, "fiscalVerified": True,
         **({"creditLimit": limit, "creditDays": 30} if limit else {})} for code, name, cui, limit in roster]})
    _, headers = ventas.call("GET", "/customers/" + fundacion)
    ventas.call("PUT", "/customers/%s/contracts" % fundacion, {"contracts": [
        {"reference": "CT-FUND-01", "businessLineId": lines_of_business["06"], "unit": "Sede central zona 1",
         "validFrom": "%d-01-01" % TODAY.year, "validTo": "%d-12-31" % TODAY.year}]},
        etag=(headers.get("ETag") or '""').strip('"'))
    made["tar"] = {"batch": batch["sourceLabel"], "members": len(roster), "contracts": "CT-FUND-01"}
    print("T-AR: roster batch %s (%d invented members) waiting for review; the foundation's contract CT-FUND-01"
          % (batch["sourceLabel"], len(roster)))

    # ---- 9b. The 2026 budget (slice 18c) --------------------------------------------------------------------------------
    # The administrator marks the story's income, cost and expense accounts budgetable (UC-COA-004; the seeded chart has none).
    # The accountant prepares version 1 with each annual amount in twelve equal parts, and the finance manager approves it
    # (UC-REP-012..015). Then the accountant prepares a modification raising December's messenger services by Q10,000.00, an
    # open month (BR-REP-018 keeps any closed one), and submits it: it waits for the finance manager live (Por atender).
    # Since V270 (T-BUD B1) a line is a cell: the messenger services' line names a cost centre and a business line, the others stay
    # "Sin asignar" (BR-REP-014).
    budget = [("411010101", 400000), ("411020105", 100000), ("411020102", 67000), ("511010101", 240000),
              ("612010101", 98400), ("612010121", 17000), ("612010125", 54000)]
    for code, _ in budget:
        admin.patch("/accounts/" + accounts[code], {"budgetable": True})
    v1 = contador.post("/budget-versions", {"year": TODAY.year})
    v1 = contador.call("PUT", "/budget-versions/%s/lines" % v1["id"],
                       {"lines": [dict({"accountId": accounts[code], "annual": money(annual)},
                                       **({"costCenterId": cost_centres["02"], "businessLineId": lines_of_business["05"]}
                                          if code == "411020105" else {})) for code, annual in budget]},
                       etag=v1["version"])[0]
    v1 = contador.act("/budget-versions/%s/submit" % v1["id"], version=v1["version"])
    v1 = finanzas.act("/budget-versions/%s/approve" % v1["id"], version=v1["version"])
    v2 = contador.post("/budget-versions", {"year": TODAY.year, "reason": "Mayor demanda de mensajería en diciembre"})
    raised = []
    for line in v2["lines"]:
        months = list(line["months"])
        annual = line["annual"]
        if line["account"]["code"] == "411020105":
            months[11] += money(10000)
            annual += money(10000)
        cell = {"accountId": line["account"]["id"], "annual": annual, "months": months}
        if line["costCenter"]:
            cell["costCenterId"] = line["costCenter"]["id"]
        if line["businessLine"]:
            cell["businessLineId"] = line["businessLine"]["id"]
        raised.append(cell)
    v2 = contador.call("PUT", "/budget-versions/%s/lines" % v2["id"], {"lines": raised}, etag=v2["version"])[0]
    v2 = contador.act("/budget-versions/%s/submit" % v2["id"], version=v2["version"])
    made["budget"] = ("versión %d %s" % (v1["number"], v1["status"]), "versión %d %s" % (v2["number"], v2["status"]))
    # V270 T-BUD B3 (UC-REP-042, BR-REP-033): the accountant reserves the rice order's amount (o2, approved, not yet invoiced) on the
    # cost-of-sales cell of this month, so Comprometido shows it beside the Real; it settles as its invoices post.
    reservation = contador.post("/budget-reservations", {
        "year": TODAY.year, "month": TODAY.month, "cell": {"accountId": accounts["511010101"]},
        "amount": money(12000), "reference": o2["number"], "document": {"type": "PURCHASE_ORDER", "id": o2["id"]}})
    made["budget_reservation"] = (reservation["reference"], q(reservation["amount"]))
    # V270 T-BUD B4 (UC-REP-044, UC-REP-045, UC-REP-013): next year's draft from this year's actual plus 5 %. The accountant reads the
    # base (the actual by cell of the budgetable accounts, December averaged while it is open), simulates +5 % (500 basis points) over
    # every month, stores nothing there, and saves the result as the lines of a new draft with the simulation's parameters beside it.
    next_year = TODAY.year + 1
    base = contador.get("/budget-years/%d/base" % next_year)
    if base["items"]:
        cells = [{k: item[k] for k in ("accountId", "costCenterId", "businessLineId", "months")} for item in base["items"]]
        adjustment = {"kind": "PERCENT", "value": 500}
        simulated = contador.post("/budget-simulations", {"year": next_year, "rows": cells, "adjustment": adjustment})
        draft = contador.post("/budget-versions", {"year": next_year})
        lines = []
        for item in simulated["items"]:
            line = {"accountId": item["accountId"], "annual": item["annual"], "months": item["months"]}
            if item["costCenterId"]:
                line["costCenterId"] = item["costCenterId"]
            if item["businessLineId"]:
                line["businessLineId"] = item["businessLineId"]
            lines.append(line)
        draft = contador.call("PUT", "/budget-versions/%s/lines" % draft["id"],
                              {"lines": lines, "simulation": {"year": next_year, "adjustment": adjustment, "base": "ACTUAL_PREVIOUS_YEAR"}},
                              etag=draft["version"])[0]
        made["budget_goal_draft"] = (next_year, len(lines), q(simulated["totals"]["annual"]))
        print("budget %d draft: %d cells from %d's actual plus 5%%, annual %s" % (next_year, len(lines), TODAY.year, q(simulated["totals"]["annual"])))
    print("budget %d: version %d approved, version %d waiting for the finance manager" % (TODAY.year, v1["number"], v2["number"]))

    # ---- 10. Files for the live imports -----------------------------------------------------------------------------
    os.makedirs(OUT_DIR, exist_ok=True)
    fee = money(35)
    payout_fee = round(card_gross * 0.035)
    payout = card_gross - payout_fee
    deposit_ref = "BOL-%s" % TODAY.strftime("%d%m")
    lines = [("CREDITO", deposit, "DEPOSITO EFECTIVO CAJA", deposit_ref),
             ("CREDITO", s1_total, "TRANSFERENCIA RECIBIDA HOTEL DEL LAGO", "TRF-HL-%s" % TODAY.strftime("%d%m")),
             ("CREDITO", s2_total, "DEPOSITO CHEQUE %s" % cheque_no, cheque_no),
             ("CREDITO", payout, "ABONO LIQUIDACION TARJETAS", "LIQ-%s" % TODAY.strftime("%d%m")),
             ("DEBITO", s2_total, "CHEQUE RECHAZADO %s" % cheque_no, "DEV-%s" % cheque_no),
             ("DEBITO", fee, "COMISION MANEJO DE CUENTA", "ND-9001")]
    statement_path = os.path.join(OUT_DIR, "estado-de-cuenta-bac-%s.csv" % SPANISH_MONTHS[TODAY.month - 1])

    def write_statement(opening):
        """The live CSV, its "Saldo" column running on from [opening]; answers the file's last balance."""
        balance = opening
        with open(statement_path, "w", newline="", encoding="utf-8") as f:
            w = csv.writer(f)
            w.writerow(["Fecha", "Descripción", "Referencia", "Débito", "Crédito", "Saldo"])
            for kind, amount, description, reference in lines:
                balance += amount if kind == "CREDITO" else -amount
                w.writerow([TODAY.strftime("%d/%m/%Y"), description, reference,
                            "" if kind == "CREDITO" else "%.2f" % (amount / 100), "%.2f" % (amount / 100) if kind == "CREDITO" else "",
                            "%.2f" % (balance / 100)])
        made["statement_file"] = (statement_path, [(k, a, d) for k, a, d, _ in lines], balance)
        return balance

    write_statement(closing)

    run = uuid.uuid4().hex[:6].upper()
    dte_rows = [
        ("1234567K", "Papelería y Suministros El Estudiante", "FACT", "SAT", "A-%s-1" % run, str(uuid.uuid4()), "Vigente", 224.00, 24.00),
        ("1234567K", "Papelería y Suministros El Estudiante", "FACT", "SAT", "A-%s-2" % run, str(uuid.uuid4()), "Vigente", 560.00, 60.00),
        ("45871236", "Distribuidora La Económica, S.A.", "FACT", "SAT", "B-%s-1" % run, str(uuid.uuid4()), "Vigente", 2240.00, 240.00),
        ("45871236", "Distribuidora La Económica, S.A.", "FACT", "SAT", "B-%s-2" % run, str(uuid.uuid4()), "Vigente", 896.00, 96.00),
        ("8899776K", "Ferretería El Tornillo", "FACT", "SAT", "C-%s-1" % run, str(uuid.uuid4()), "Vigente", 336.00, 36.00),
        ("1234567K", "Papelería y Suministros El Estudiante", "FACT", "SAT", "A-%s-3" % run, str(uuid.uuid4()), "Anulado", 112.00, 12.00)]
    dte_path = os.path.join(OUT_DIR, "dte-recibidos-sat.csv")
    with open(dte_path, "w", newline="", encoding="utf-8") as f:
        w = csv.writer(f, delimiter=";")
        w.writerow(["NIT emisor", "Nombre emisor", "Tipo de DTE", "Serie", "Número DTE", "Número de autorización", "Fecha emisión",
                    "Estado", "Moneda", "Total", "IVA", "IDP"])
        for nit, name, kind, series, number, auth, state, total, vat in dte_rows:
            w.writerow([nit, name, kind, series, number, auth, TODAY.strftime("%d/%m/%Y"), state, "GTQ", "%.2f" % total, "%.2f" % vat, ""])
    made["dte_file"] = dte_path
    photo_path = os.path.join(OUT_DIR, "foto-ejemplo.png")
    with open(photo_path, "wb") as f:
        f.write(sample_photo())
    print("files: %s, %s, %s" % (statement_path, dte_path, photo_path))

    # ---- 11. T-PRICE: a price batch, and the practice company's first sale ------------------------------------------
    # UC-INV-041/042: the finance manager previews 30 % over the last net purchase for the Abarrotes class at Escuintla, then
    # publishes the lines that have one and change a price, none below cost (a product never bought has no cost to price on).
    classes = {n["path"]: n["id"] for n in items(admin.get("/item-classes?size=200"))}
    batch_ask = {"branchId": branches["0201"], "method": "MARGIN", "marginBp": 3000, "costSource": "LAST_PURCHASE", "nodeId": classes["AB"]}
    preview = finanzas.post("/price-batches/preview", batch_ask)
    batch_lines = [{"productId": line["product"]["id"], "version": line["version"], "method": "MARGIN", "marginBp": 3000,
                    "costSource": "LAST_PURCHASE"} for line in preview["lines"]
                   if line.get("problem") is None and not line.get("belowCost") and line.get("proposedPrice") != line.get("currentPrice")]
    if batch_lines:
        batch = finanzas.post("/price-batches", {"branchId": branches["0201"], "reason": "Margen de 30 % sobre la última compra en Escuintla",
                                                 "confirmBelowCost": False, "lines": batch_lines})
        made["price_batch"] = (batch["number"], len(batch_lines), "0201")
        print("price batch: %s, %d lines at 0201" % (batch["number"], len(batch_lines)))
    # ---- 11b. Slice 17-adj: stock adjustments at Quetzaltenango (0301, no live act uses its stock) ----------------------
    # The purchasing assistant requests, the logistics manager decides (BR-APR-002, UC-INV-032/033). A damaged exit approved in
    # the load (its AJ entry at the average cost on the provisional 612010160, R-11 a); a supplier change left waiting (one line
    # out, one in, BR-INV-030), for the presenter to approve or reject live from "Por atender".
    damaged = compras.post("/stock-adjustments", {
        "branchId": branches["0301"], "reason": "PRODUCTO_DANADO", "notes": "Cajas mojadas en bodega",
        "lines": [{"productId": products["AB-003"], "quantity": 3000}]})
    # No body: an exit is valued from the branch's balance, and the body ({"lines": [...]}) is only for entries without a value.
    damaged = logistica.call("POST", "/stock-adjustments/%s/approve" % damaged["id"], None, etag=damaged["version"])[0]
    exchange = compras.post("/stock-adjustments", {
        "branchId": branches["0301"], "reason": "CAMBIO_PROVEEDOR", "supplierId": sup_economica,
        "notes": "Cambio de producto acordado con el proveedor",
        "lines": [{"productId": products["AB-004"], "direction": "SALIDA", "quantity": 2000},
                  {"productId": products["AB-003"], "direction": "ENTRADA", "quantity": 2000}]})
    made["stock_adjustments"] = (damaged["number"], damaged["status"], exchange["number"], exchange["status"])
    print("stock adjustments: %s %s (damaged, AB-003 x3 at 0301), %s %s (supplier change, waiting)" % made["stock_adjustments"])
    # ---- 11c. Slice 15b stage 5: a cashier's shortage repayment (after every numbered step of ASTRA's story, so no CAJ, IN or
    # EG number the manuals cite moves) ------------------------------------------------------------------------------------
    # UC-POS-017, BR-POS-014: of the Q20.00 shortage §4's review put on the cashier, the cashier hands the supervisor Q10.00 at
    # the till. The supervisor opens a session of their own on a free terminal of 0101 (CAJA-01 once the cashier's is closed; the
    # seeds' spare, CAJA-03, is there if the others are taken), records the partial repayment into it (Dr cash, Cr the cashier's
    # receivable, one IN entry, series RF), and closes it counting the Q10.00: the cashier still owes Q10.00 on "Faltantes de
    # cajeros".
    cashier_id = first_cashier_id
    till = supervisor.post("/cash-sessions", {"branchId": branches["0101"], "terminalId": free_terminal(supervisor, branches["0101"]),
                                               "openingFloat": 0})
    repayment = supervisor.post("/cash-shortage-repayments", {"cashierId": cashier_id, "sessionId": till["id"], "amount": money(10),
                                                                "reason": "Primer abono del faltante del cambio",
                                                                "costCenterId": cost_centres["02"],
                                                                "businessLineId": lines_of_business["05"]})
    till_state = supervisor.get("/cash-sessions/" + till["id"])
    supervisor.act("/cash-sessions/%s/close" % till["id"], {"countedCash": till_state["expectedCash"],
                                                            "expectedCash": till_state["expectedCash"]})
    owed = [row for row in supervisor.get("/cash-shortages")["items"] if row["cashier"]["id"] == cashier_id]
    made["repayment"] = (repayment["number"], q(repayment["amount"]), till["number"], q(owed[0]["balance"]) if owed else q(0))
    print("shortage repayment: %s of %s into %s; the cashier still owes %s" % made["repayment"])
    # Slice 15b stage 6 (the user's addition, 2026-12-11): a counter session at a terminal with one mixed sale, part in Caja and part
    # by card with the voucher's authorisation (BR-POS-012, UC-SAL-003 A15), closed balanced. The two parts must add up to the total
    # the server computes, so the script asks it first: a sale whose parts do not add up is refused with the total and takes no number
    # (UC-SAL-003 E27).
    mixed_till = cajero.post("/cash-sessions", {"branchId": branches["0101"], "terminalId": free_terminal(cajero, branches["0101"]),
                                                 "openingFloat": money(100)})

    def mixed_body(cash_part, card_part):
        return {"customerId": consumer, "saleDate": TODAY.isoformat(), "branchId": branches["0101"],
                "costCenterId": cost_centres["02"], "businessLineId": lines_of_business["05"], "condition": "CONTADO",
                "receivedIn": {"kind": "MIXED", "cashAmount": cash_part, "cardAmount": card_part, "reference": "VOU-000514"},
                "lines": [{"productId": products[code], "quantity": int(qty * 1000)} for code, qty in (("AB-001", 4), ("AB-005", 1))]}

    probe, _ = cajero.call("POST", "/sales", mixed_body(1, 1), ok=(422,))
    if probe.get("code") != "SAL_MIXED_SUM_MISMATCH":
        sys.exit("the mixed sale's probe answered %s" % json.dumps(probe)[:300])
    mixed_total = probe["params"]["total"]
    cash_part = (mixed_total * 6 // 10) // 100 * 100  # about six tenths in Caja, in whole quetzales; the card covers the rest
    mixed_sale = cajero.post("/sales", mixed_body(cash_part, mixed_total - cash_part))
    mixed_state = cajero.get("/cash-sessions/" + mixed_till["id"])
    cajero.act("/cash-sessions/%s/close" % mixed_till["id"], {"countedCash": mixed_state["expectedCash"],
                                                              "expectedCash": mixed_state["expectedCash"]})
    made["mixed_sale"] = (mixed_sale["number"], q(mixed_total), q(cash_part), q(mixed_total - cash_part), "VOU-000514",
                          mixed_till["number"])
    print("mixed sale: %s total %s (Caja %s, card %s, voucher %s) in %s, closed balanced" % made["mixed_sale"])
    # ---- 11d. Slice 14e: a deposit in transit confirmed with a small shortage put on the cashier (after every numbered step of
    # ASTRA's story, so no CAJ, IN or TB number the manuals cite moves) ------------------------------------------------------
    # BR-POS-015, BR-POS-016, UC-POS-021: the cashier sells in cash at 0101, deposits it whole into BAC (in transit, Dr 111020115)
    # and closes balanced; treasury types the bank's line of this month into BAC's statement, Q5.00 short, and confirms the
    # deposit from it, putting the shortage on the cashier: one TB entry (Dr BAC, Dr the cashier's receivable, Cr transit), the
    # line matched and the cashier owing Q5.00 more on "Faltantes de cajeros". §4's deposit stays in transit for the live demo
    # (the CSV's "DEPOSITO EFECTIVO CAJA" line, "Confirmar depósito"); the CSV's lines append to this statement (UC-TRE-009 A2).
    transit_till = cajero.post("/cash-sessions", {"branchId": branches["0101"], "terminalId": free_terminal(cajero, branches["0101"]),
                                                   "openingFloat": 0})
    sale(cajero, consumer, TODAY.isoformat(), [("AB-001", 6), ("AB-002", 2)], "CONTADO", {"kind": "CASH"}, "0101")
    transit_state = cajero.get("/cash-sessions/" + transit_till["id"])
    transit_amount = transit_state["cashSales"]
    transit_slip = "BOL-T%s" % TODAY.strftime("%d%m")
    cajero.post("/cash-sessions/%s/deposits" % transit_till["id"], {"bankAccountId": bac, "amount": transit_amount,
                                                                   "slipReference": transit_slip})
    transit_state = cajero.get("/cash-sessions/" + transit_till["id"])
    cajero.act("/cash-sessions/%s/close" % transit_till["id"], {"countedCash": transit_state["expectedCash"],
                                                                "expectedCash": transit_state["expectedCash"]})
    transit_deposit = next(d for d in cajero.get("/cash-sessions/" + transit_till["id"])["cashDeposits"]
                           if d["slipReference"] == transit_slip)
    credited = transit_amount - money(5)
    statement = tesoreria.post("/bank-accounts/%s/statements" % bac, {
        "year": TODAY.year, "month": TODAY.month, "source": "MANUAL",
        "lines": [{"date": TODAY.isoformat(), "amount": credited, "description": "DEPOSITO EFECTIVO CAJA", "reference": transit_slip}]})
    line_id = next(line["id"] for line in items(tesoreria.get("/bank-statements/%s/lines?size=200" % statement["id"]))
                   if line.get("reference") == transit_slip)
    confirmed = tesoreria.post("/cash-deposits/%s/confirmations" % transit_deposit["id"], {
        "kind": "ACREDITADO", "statementLineId": line_id, "shortageBearer": "CASHIER",
        "reason": "El banco acreditó Q5.00 menos: billete rechazado en el conteo del banco"})
    made["transit"] = (transit_slip, q(transit_amount), q(credited), confirmed["confirmation"]["entry"]["number"], transit_till["number"])
    # The bank's line typed above is the month's first, so the live CSV's balances run on from it: §14.4's close still types the
    # file's last "Saldo".
    write_statement(closing + credited)
    print("deposit in transit %s of %s confirmed from BAC's line of %s (%s, shortage on the cashier), session %s" % made["transit"])
    # N-4 b: the practice company's cashier opens a session at its store and sells two waters in cash; the session stays open.
    cajero4 = Session("cajero4")
    p_branches = {b["code"]: b["id"] for b in items(cajero4.get("/dimension-lookup/branches?size=200"))}
    p_products = {p["code"]: p["id"] for p in items(cajero4.get("/products?size=50"))}
    p_consumer = next(c for c in items(cajero4.get("/customers?size=50")) if c["nit"] == "CF")["id"]
    p_centres = {c["code"]: c["id"] for c in items(cajero4.get("/dimension-lookup/cost-centers?size=50"))}
    p_lines = {c["code"]: c["id"] for c in items(cajero4.get("/dimension-lookup/business-lines?size=50"))}
    practice_session = cajero4.post("/cash-sessions", {"branchId": p_branches["0101"],
                                                       "terminalId": free_terminal(cajero4, p_branches["0101"]),
                                                       "openingFloat": money(200)})
    practice_sale = cajero4.post("/sales", {"customerId": p_consumer, "saleDate": TODAY.isoformat(), "branchId": p_branches["0101"],
                                            "costCenterId": p_centres["02"], "businessLineId": p_lines["05"],
                                            "condition": "CONTADO", "receivedIn": {"kind": "CASH"},
                                            "lines": [{"productId": p_products["AB-001"], "quantity": 2000}]})
    made["practice"] = (practice_sale["number"], practice_sale["total"], practice_session["id"])
    print("practice company: sale %s %s, session left open" % (practice_sale["number"], q(practice_sale["total"])))

    # ---- 11e. V344 (after every numbered step of ASTRA's story, so no number the manuals cite moves) -----------------
    customer_refunds_story(ventas, tesoreria, finanzas, sale, certified, agent["id"], bi, made)

    summary(admin, made, TODAY)
    print("done")


def customer_refunds_story(ventas, tesoreria, finanzas, sale, certified, customer, bank_id, made):
    """V344 (T-REF, T-NOTE): money owed back to a customer and its refund (UC-SAL-036, UC-SAL-060..069, UC-SAL-004 A7 and E23).

    Three credit sales of AB-009 and AB-010 (goods nothing else in the story moves or counts) to the withholding agent, whose
    balance the story leaves at Q0.00; every one is collected, so no receivable, aging or credit figure moves, and every new
    bank movement is on Banco Industrial, which the live reconciliation does not use.

      A: paid by cheque, the cheque's funds confirmed by treasury; a credit note with half of the goods back in the warehouse,
         authorised, leaves the money owed; one refund (RCL) approved and one left pending for the presenter.
      B: paid by transfer, then voided by the finance manager (the goods never left): all of it left owed, for the presenter
         to refund live.
      C: paid by cheque, a credit note authorised, the cheque not confirmed: the money waits for treasury's live confirmation
         (BR-SAL-053) before a refund can be prepared."""
    today = TODAY.isoformat()

    def paid_sale(code, units, form, reference):
        made_sale = certified(sale(ventas, customer, today, [(code, units)])["id"])
        receipt = tesoreria.post("/receipts", {
            "customerId": customer, "receiptDate": today, "form": form, "bankAccountId": bank_id, "reference": reference,
            "amount": made_sale["total"], "applications": [{"saleId": made_sale["id"], "amount": made_sale["total"]}]})
        return made_sale, receipt

    def returned(made_sale, units, warehouse_receipt, reason):
        note = ventas.post("/sale-notes/credit", {
            "saleId": made_sale["id"], "reasonKind": "DEVOLUCION", "refundForm": "SALDO", "noteDate": today, "reason": reason,
            "goodsOutcome": "RECIBIDA", "goodsReference": warehouse_receipt,
            "lines": [{"saleLineNo": 1, "quantityReturned": units * 1000}]})
        finanzas.act("/sale-notes/%s/authorize" % note["id"], version=note["version"])
        for _ in range(40):  # a refund waits while a note of its sale is with the certifier (UC-SAL-063 E3)
            shown = ventas.get("/sale-notes/" + note["id"])
            if shown["fel"]["status"] == "CERTIFICADO":
                return shown
            time.sleep(0.25)
        sys.exit("credit note %s was not certified" % note["id"])

    def refund(made_sale, cents, method, reference):
        return tesoreria.post("/customer-refunds", {"saleId": made_sale["id"], "amount": cents, "refundDate": today,
                                                   "method": method, "bankAccountId": bank_id, "reference": reference})

    sale_a, receipt_a = paid_sale("AB-010", 10, "CHEQUE", "55102")
    tesoreria.act("/receipts/%s/confirm-cheque" % receipt_a["id"], {"fundsReleasedOn": today}, version=receipt_a["version"])
    note_a = returned(sale_a, 5, "REC-BOD-0001", "Cinco libras devueltas por el cliente: no cumplían lo pedido")
    refund_1 = refund(sale_a, money(100), "TRANSFERENCIA", "TRF-RCL-%s" % TODAY.strftime("%d%m"))
    refund_1 = finanzas.act("/customer-refunds/%s/approve" % refund_1["id"], version=refund_1["version"])
    refund_2 = refund(sale_a, note_a["total"] - money(100), "CHEQUE", "700101")

    sale_b, receipt_b = paid_sale("AB-009", 8, "TRANSFERENCIA", "TRF-DV-%s" % TODAY.strftime("%d%m"))
    finanzas.act("/sales/%s/void" % sale_b["id"], {"reason": "El cliente canceló el pedido antes de que saliera de bodega",
                                                   "goodsOutcome": "NO_SALIO"})
    for _ in range(40):
        voided = ventas.get("/sales/" + sale_b["id"])
        if voided["status"] == "ANULADA":
            break
        time.sleep(0.25)
    else:
        sys.exit("sale %s was not voided" % sale_b["number"])

    sale_c, receipt_c = paid_sale("AB-009", 4, "CHEQUE", "55117")
    note_c = returned(sale_c, 2, "REC-BOD-0002", "Dos libras devueltas: empaque dañado")

    owed = {row["sale"]["number"]: row for row in items(tesoreria.get("/customer-refund-payables?size=50"))}
    made["refunds"] = {
        "sale_a": (sale_a["number"], sale_a["total"], receipt_a["number"], note_a["number"], note_a["total"]),
        "refund_approved": (refund_1["number"], refund_1["amount"], refund_1["status"]),
        "refund_pending": (refund_2["number"], refund_2["amount"], refund_2["status"]),
        "voided_sale": (sale_b["number"], sale_b["total"], receipt_b["number"], voided["status"]),
        "cheque_waiting": (sale_c["number"], sale_c["total"], receipt_c["number"], note_c["number"], note_c["total"]),
        "payables": [(n, row["owed"], row["pending"], row["available"]) for n, row in sorted(owed.items())]}
    for key, value in made["refunds"].items():
        print("refunds %s = %s" % (key, value))


def new_features(admin, finanzas, tesoreria, contador, ventas, comercial, accounts, branches, cost_centres, lines_of_business,
                 credit_sale, made):
    """Slices 14c-2, 14c-3 and 15d, one short step each, each by a seeded user who holds its permission."""
    today = TODAY.isoformat()
    # A customer's credit note (UC-SAL-036, BR-SAL-040): the sales assistant (`sale_note.create`) asks for a Q50.00 discount on the
    # first line of the foundation's unpaid credit sale, to its balance. It waits for another person: the finance manager
    # (`sale_note.authorize`) authorises it live from "Notas de crédito y débito" (it is on no "Por atender" line), which posts it and certifies its NCRE. Nothing posts here.
    note = ventas.post("/sale-notes/credit", {
        "saleId": credit_sale["id"], "reasonKind": "DESCUENTO", "refundForm": "SALDO", "noteDate": today,
        "reason": "Descuento por volumen acordado después de la entrega", "lines": [{"saleLineNo": 1, "amount": money(50)}]})
    made["credit_note"] = (note["number"], credit_sale["number"], q(money(50)), note["status"])
    print("credit note %s on %s of %s: %s (waiting for the finance manager)" % made["credit_note"])
    # Petty cash (UC-TRE-034, UC-PAY-065, BR-TRE-019, BR-PAY-048): the finance manager (`petty_cash.configure`) opens a Q1,000.00
    # fund on 111010205 at 0101 with the treasurer as its custodian (`petty_cash.operate`, the fund's own custodian only), who
    # records one voucher of Q85.00. The fund's money would come from a payment to the custodian (not part of the load).
    custodian = next(u for u in items(admin.get("/users?size=200")) if u["email"] == "tesoreria" + DOMAIN)["id"]
    fund = finanzas.post("/petty-cash-funds", {"name": "Caja chica de la tienda", "accountId": accounts["111010205"],
                                                "branchId": branches["0101"], "custodianUserId": custodian, "amount": money(1000)})
    voucher = tesoreria.post("/petty-cash-vouchers", {
        "fundId": fund["id"], "voucherDate": today, "description": "Recibo del agua de la tienda", "documentKind": "RECIBO",
        "documentRef": "REC-%s" % TODAY.strftime("%d%m%y"), "accountId": accounts["612010121"], "branchId": branches["0101"],
        "costCenterId": cost_centres["02"], "businessLineId": lines_of_business["05"], "amount": money(85)})
    made["petty_cash"] = (fund["name"], q(money(1000)), voucher["voucherNo"], q(money(85)))
    print("petty-cash fund %s of %s: voucher no. %s of %s recorded by its custodian" % made["petty_cash"])
    # An employee advance (UC-PAY-047, BR-PAY-045): the accountant (`advance.create`) records Q500.00 for the first active seeded
    # employee ("Colaborador demo"), waiting for its payment (prepared and approved by two other people live, UC-PAY-060).
    employee = next(e for e in items(contador.get("/employees?size=50")) if e.get("status") == "ACTIVO")
    advance = contador.post("/employee-advances", {"employeeId": employee["id"], "branchId": branches["0101"], "advanceDate": today,
                                                   "amount": money(500), "purpose": "Viáticos de una visita a la sucursal"})
    made["employee_advance"] = (advance["number"], employee["name"], q(money(500)), advance["status"])
    print("employee advance %s for %s of %s: %s" % made["employee_advance"])
    # An extraordinary salary advance (V338:Q16, UC-PAY-071, BR-PAY-053, BR-PAY-054): the treasurer (`payment.prepare`) prepares Q300.00
    # by cheque for the first employee the payroll window offers (UC-PAY-073), to be discounted from this month's closing run, and the
    # finance manager (`payment.approve`, another person) approves it, so it is left PAGADO for the run to count. A month already in
    # process, or a database with no labour file, offers none: the story goes on without it.
    offered = tesoreria.get("/salary-advances/eligible-employees?date=%s" % today).get("items", [])
    if offered:
        salary_bank = next(b for b in items(tesoreria.get("/bank-accounts?size=50")) if b.get("active"))
        month_end = (TODAY.replace(day=28) + datetime.timedelta(days=4)).replace(day=1) - datetime.timedelta(days=1)
        prepared, _ = tesoreria.call("POST", "/salary-advances", {
            "employeeId": offered[0]["id"], "branchId": branches["0101"], "bankAccountId": salary_bank["id"], "method": "CHEQUE",
            "reference": "8%s901" % TODAY.strftime("%y%m%d"), "advanceDate": today, "discountDate": month_end.isoformat(),
            "amount": money(300), "purpose": "Anticipo extraordinario de sueldo"}, ok=(201, 422))
        if prepared.get("id"):
            paid = finanzas.act("/employee-payments/%s/approve" % prepared["id"], {})
            made["salary_advance"] = (paid["number"], offered[0]["name"], q(money(300)), paid["status"])
            print("salary advance payment %s for %s of %s: %s (discounted by the month's closing run)" % made["salary_advance"])
        else:
            print("salary advance skipped: %s" % prepared.get("code"))
    store_credit_batch(finanzas, comercial, made)


def store_credit_batch(finanzas, comercial, made):
    """V270 build, slices A1 to A3 (UC-CLI-026..030, UC-SAL-053, BR-CLI-019, BR-CLI-020, BR-SAL-048): the matrix's version 1 prepared
    by the commercial manager (`store_credit_matrix.prepare`) and approved by the finance manager (`store_credit_matrix.approve`,
    never the submitter), then the month's batch emitted by the commercial manager (`store_credit.prepare`). RR.HH.'s return is
    written to `docs/demo/out/` for the treasurer (`store_credit.post`, never the emitter) to load and apply live."""
    matrices = comercial.get("/store-credit-matrices")
    if not matrices.get("inForce"):
        draft = comercial.post("/store-credit-matrices")
        draft = comercial.act("/store-credit-matrices/%s/submit" % draft["id"], {})
        matrix = finanzas.act("/store-credit-matrices/%s/approve" % draft["id"], {})
        made["matrix"] = (matrix["number"], matrix["status"])
        print("store-credit matrix version %s: %s (prepared by the commercial manager, approved by the finance manager)" % made["matrix"])
    month = TODAY.strftime("%Y-%m")
    # Nothing falls due when the seed 190 sale is absent (a database seeded before slice A2): the story goes on without a batch.
    batch, _ = comercial.call("POST", "/store-credit-batches", {"month": month}, ok=(201, 409, 422))
    if not batch or "code" in batch:
        print("store-credit batch of %s not emitted: %s" % (month, (batch or {}).get("code")))
        return
    batch = comercial.get("/store-credit-batches/%s" % batch["id"])
    path = os.path.join(OUT_DIR, "retorno-rrhh-planilla-%s.xlsx" % month)
    os.makedirs(OUT_DIR, exist_ok=True)
    rows = [(a["employeeCode"], a["sentGroceries"], a["sentSouvenirs"]) for a in batch["associates"] if a.get("employeeCode")]
    with open(path, "wb") as f:
        f.write(returned_workbook(batch, rows))
    made["store_credit_batch"] = (month, q(batch["total"]), len(batch["associates"]), path)
    print("store-credit batch of %s: %s for %d associate(s) emitted by the commercial manager, RR.HH.'s return in %s" % (
        month, q(batch["total"]), len(batch["associates"]), path))


def returned_workbook(batch, rows):
    """RR.HH.'s return of a batch as a minimal workbook, sheet PLANILLA (UC-SAL-054's layout: the period in D5, the batch in L7,
    headers in row 9, rows from 10; Abarrotes in H and Souvenirs in I, in quetzales): the whole of what the batch sent."""
    def text(ref, value):
        return '<c r="%s" t="inlineStr"><is><t>%s</t></is></c>' % (ref, value.replace("&", "&amp;").replace("<", "&lt;"))

    def number(ref, cents):
        return '<c r="%s"><v>%d.%02d</v></c>' % (ref, cents // 100, cents % 100)

    sheet = {
        1: [text("A1", "Descuentos por planilla: tienda de crédito para asociados")],
        5: [text("B5", "Período"), text("D5", batch["month"])],
        7: [text("K7", "Planilla"), text("L7", batch["id"])],
        9: [text("B9", "Código SAP"), text("H9", "Abarrotes"), text("I9", "Souvenirs")],
    }
    for index, (sap, groceries, souvenirs) in enumerate(rows):
        at = 10 + index
        sheet[at] = [text("B%d" % at, sap), number("H%d" % at, groceries), number("I%d" % at, souvenirs)]
    data = "".join('<row r="%d">%s</row>' % (r, "".join(cells)) for r, cells in sorted(sheet.items()))
    return xlsx_of("PLANILLA", data)


def xlsx_of(sheet, data):
    """A minimal one-sheet workbook named [sheet]; [data] is the sheetData's rows as XML."""
    parts = {
        "[Content_Types].xml": '<?xml version="1.0" encoding="UTF-8"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/><Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/></Types>',
        "_rels/.rels": '<?xml version="1.0" encoding="UTF-8"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/></Relationships>',
        "xl/workbook.xml": '<?xml version="1.0" encoding="UTF-8"?><workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="%s" sheetId="1" r:id="rId1"/></sheets></workbook>' % sheet,
        "xl/_rels/workbook.xml.rels": '<?xml version="1.0" encoding="UTF-8"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/></Relationships>',
        "xl/worksheets/sheet1.xml": '<?xml version="1.0" encoding="UTF-8"?><worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>%s</sheetData></worksheet>' % data,
    }
    buffer = io.BytesIO()
    with zipfile.ZipFile(buffer, "w", zipfile.ZIP_DEFLATED) as archive:
        for name, content in parts.items():
            archive.writestr(name, content)
    return buffer.getvalue()


# ---- T-ASOC S5: the Asociación Solidarista's story (tenant ...0003) ------------------------------------------------------------

ASOC_FIRST = "Asociado historia 1"  # the story's mark: when this member exists the step has run
ASOC_RECEIVABLE = "1120102"  # a posting account of group 112; the seeds set no LOAN_* default, so each disbursement names it
ASOC_SAVINGS = "311"  # the members' savings (ordinary): the seeds set a default for the employer's account and the interest, not for this
ASOC_COUNTERPART = "1110101"  # Caja General, under 111: the counterpart of what HR deducted and the members paid (never a bank's ledger account, BR-ASO-029)


def put_to_store(target, content):
    """The presigned PUT of a file (the API gave the address and the headers it signed; no session or cookie goes along)."""
    req = urllib.request.Request(target["url"], data=content, method="PUT")
    for name, value in (target.get("headers") or {}).items():
        req.add_header(name, value)
    try:
        urllib.request.urlopen(req).read()
    except urllib.error.HTTPError as e:
        sys.exit("FAILED PUT of a file to the store -> %s %s" % (e.code, e.read()[:300]))


def asoc_cells(content):
    """The cells of a workbook's only sheet as {reference: (text, is_number)}, inline and shared strings both read."""
    import re
    archive = zipfile.ZipFile(io.BytesIO(content))
    shared = []
    if "xl/sharedStrings.xml" in archive.namelist():
        xml = archive.read("xl/sharedStrings.xml").decode()
        shared = [re.sub(r"<[^>]+>", "", m) for m in re.findall(r"<si>(.*?)</si>", xml, re.S)]
    cells = {}
    for ref, attrs, inner in re.findall(r'<c r="([A-Z]+\d+)"([^>]*)>(.*?)</c>', archive.read("xl/worksheets/sheet1.xml").decode(), re.S):
        value = re.search(r"<v>([^<]*)</v>", inner) or re.search(r"<t[^>]*>([^<]*)</t>", inner)
        text = value.group(1) if value else ""
        if 't="s"' in attrs:
            text = shared[int(text)]
        text = text.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", '"').replace("&amp;", "&")
        cells[ref] = (text, 't="' not in attrs)
    return cells


def lot_return(content, partial_loan):
    """HR's return of a lot: the lot's own file with the deducted column I (and the reason, J) filled, A to H as the file holds them
    (BR-ASO-025). Every loan is deducted in full but [partial_loan]'s, which is deducted Q10.00 short with its reason. Answers the
    workbook and the total deducted, in cents."""
    cells = asoc_cells(content)
    rows = {}
    for ref, (text, numeric) in cells.items():
        row = int(ref.lstrip("ABCDEFGHIJKLMNOPQRSTUVWXYZ"))
        rows.setdefault(row, {})[ref.rstrip("0123456789")] = (text, numeric)

    def text_cell(ref, value):
        return '<c r="%s" t="inlineStr"><is><t>%s</t></is></c>' % (ref, value.replace("&", "&amp;").replace("<", "&lt;"))

    out, total = [], 0
    for row in sorted(rows):
        columns = dict(rows[row])
        if row >= 6 and "D" in columns:
            asked = int(round(float(columns["H"][0]) * 100))
            taken = max(asked - 1000, 0) if columns["D"][0] == partial_loan else asked
            total += taken
            columns["I"] = ("%d.%02d" % (taken // 100, taken % 100), True)
            if taken < asked:
                columns["J"] = ("Descuento parcial de la planilla", False)
        written = []
        for column in sorted(columns, key=lambda c: (len(c), c)):
            value, numeric = columns[column]
            written.append('<c r="%s%d"><v>%s</v></c>' % (column, row, value) if numeric else text_cell("%s%d" % (column, row), value))
        out.append('<row r="%d">%s</row>' % (row, "".join(written)))
    return xlsx_of("Descuentos", "".join(out)), total


def association_story(made):
    """T-ASOC S5: seven invented members and their loans through every stage, the month's lot of descuentos for RR. HH. issued, sent,
    returned and applied, and an instalment exception left pending. Every step is by the person who holds its permission, and the
    people differ where the rules need it (BR-ASO-017, BR-ASO-020, BR-ASO-021, BR-ASO-027, BR-APR-007). Skips itself when its first
    member exists (the other steps of this script are not idempotent; this one can be, because its members are named)."""
    operaciones = Session("operaciones3")
    found = items(operaciones.get("/association/members?q=%s" % urllib.parse.quote(ASOC_FIRST)))
    if any(m["name"] == ASOC_FIRST for m in found):
        print("association story already loaded (%s exists): skipped" % ASOC_FIRST)
        return
    analista, gerencia = Session("analista3"), Session("gerencia3")
    presidencia, junta_tesoreria = Session("presidencia3"), Session("tesoreriajd3")
    tesoreria, contador = Session("tesoreria3"), Session("contador3")
    today = TODAY.isoformat()
    # A date the API checks is checked on the day it is acted on: a quote dated before today is refused when it is received or approved
    # (ASO_DATE_PASSED, UC-ASO-044/045), and a loan is paid out on its planned date and not before (UC-ASO-053), so every loan paid out
    # here is planned for today. The month's lot then needs a payment due this month: member 6's loan is a single payment (BONO14 from
    # December to June, AGUINALDO from July to November, BR-ASO-011) maturing on the month's last day. On that day itself nothing can
    # mature in the month (a maturity is after the disbursement), so member 6 takes the ordinary plan and the month's lot is skipped.
    month_end = (datetime.date(TODAY.year + TODAY.month // 12, TODAY.month % 12 + 1, 1) - datetime.timedelta(days=1)).isoformat()
    lot_possible = today < month_end

    def member(number, bank):
        created = operaciones.post("/association/members", {
            "employerCode": "ASD-9%02d" % number, "name": "Asociado historia %d" % number, "status": "ACTIVO",
            "hiredOn": "2020-01-01", "affiliatedOn": "2020-02-01"})
        if bank:
            created = operaciones.call("PUT", "/association/members/%s/bank" % created["id"], {
                "bankCode": "BI", "bankAccountType": "MONETARIA", "bankAccountNumber": "900-%06d-%d" % (number * 1111, number)},
                etag=created["version"])[0]
            gerencia.call("POST", "/association/members/%s/bank/verify" % created["id"], {}, etag=created["version"])
        return created

    def quote(who, disbursed_on, amount=1_000_000, maturity=None):
        spec = {"product": "FINANCIAMIENTO", "termMonths": 24, "method": "VENCIDA"}
        if maturity:  # a single payment: no term and no method (UC-ASO-030)
            spec = {"product": "AGUINALDO" if 7 <= TODAY.month <= 11 else "BONO14", "maturity": maturity}
        return operaciones.post("/association/loans", dict(spec, amount=amount, policy="TARIFARIO", disbursedOn=disbursed_on,
                                                            memberId=who["id"], purpose="Compra del hogar (historia de la demostración)"))

    def step(session, loan, path, body=None):
        """A write on the loan with the version it has now (If-Match); answers the loan as read after it."""
        current = session.get("/association/loans/%s" % loan["id"])
        session.call("POST", "/association/loans/%s/%s" % (loan["id"], path), body or {}, etag=current["version"])
        return session.get("/association/loans/%s" % loan["id"])

    def receive(loan):
        return step(analista, loan, "receive", {
            "requestReference": "SOL-H%s" % loan["folio"][-5:], "analysisResult": "FAVORABLE", "analysisText": "Análisis favorable de la historia"})

    def approve(loan, places):
        body = {"disbursementDate": loan["disbursedOn"]}
        if places:
            body.update({"issuePlace": "Ciudad de Guatemala", "paymentPlace": "Oficina de la Asociación"})
        return step(gerencia, loan, "approve", body)

    def file_signed_pagare(loan):
        pdf = ("%%PDF-1.4\n1 0 obj<</Type/Catalog/Pages 2 0 R>>endobj\n2 0 obj<</Type/Pages/Kids[3 0 R]/Count 1>>endobj\n"
               "3 0 obj<</Type/Page/Parent 2 0 R/MediaBox[0 0 200 200]>>endobj\ntrailer<</Root 1 0 R>>\n%%unique %s\n%%%%EOF\n" % uuid.uuid4()).encode("latin-1")
        asked = operaciones.post("/association/loans/%s/promissory-note/upload" % loan["id"], {"contentType": "application/pdf", "size": len(pdf)})
        put_to_store(asked["pagare"], pdf)
        return step(operaciones, loan, "promissory-note/confirm", {
            "uploadId": asked["uploadId"], "signedOn": today, "contractSignedReference": "FIRMA-H%s" % loan["folio"][-5:]})

    def authorise(loan):
        first = step(presidencia, loan, "release/sign")
        return step(junta_tesoreria, first, "release/sign")

    banks = {b["name"]: b["id"] for b in items(tesoreria.get("/bank-accounts?active=true&size=200"))}
    bank_id = banks["Monetaria principal de la asociación"]
    receivable = None
    page = 1
    while receivable is None:
        data = tesoreria.get("/accounts?family=ASSET&size=200&sort=code&page=%d" % page)
        receivable = next((a["id"] for a in data["items"] if a["code"] == ASOC_RECEIVABLE), None)
        if receivable is None and not data["page"]["hasNext"]:
            sys.exit("no account %s in the association's chart" % ASOC_RECEIVABLE)
        page += 1

    def disburse(loan, cheque):
        return tesoreria.post("/association/disbursements", {
            "loanId": loan["id"], "method": "CHEQUE", "bankAccountId": bank_id, "reference": cheque, "amount": loan["amount"],
            "disbursedOn": loan["disbursedOn"], "receivableAccountId": receivable})

    stamp = str(int(time.time() * 1000))  # a cheque number is 13 digits here; the suffix tells the two apart
    in_thirty = (TODAY + datetime.timedelta(days=30)).isoformat()
    stages = {}
    stages["quote"] = quote(member(1, False), in_thirty)
    stages["approval"] = receive(quote(member(2, False), in_thirty))
    stages["approved"] = approve(receive(quote(member(3, False), in_thirty)), False)
    stages["release"] = file_signed_pagare(approve(receive(quote(member(4, True), in_thirty)), True))
    stages["authorised"] = authorise(file_signed_pagare(approve(receive(quote(member(5, True), today)), True)))
    # Two loans paid out by cheque today: member 6's has its payment due this month (the lot's), member 7's has its first instalment next month.
    live = authorise(file_signed_pagare(approve(receive(quote(member(6, False), today, maturity=month_end if lot_possible else None)), True)))
    disburse(live, "%s1" % stamp)
    exception_loan = authorise(file_signed_pagare(approve(receive(quote(member(7, False), today)), True)))
    disburse(exception_loan, "%s2" % stamp)
    live = operaciones.get("/association/loans/%s" % live["id"])
    exception_loan = operaciones.get("/association/loans/%s" % exception_loan["id"])

    # The month's lot (UC-ASO-060..066): the operator issues what the month shows, sends it, uploads HR's return (the lot's own
    # file, one instalment deducted short with its reason) and applies it with the payroll entry's total; its payment is on the loan.
    # On the month's last day there is no payment due in the month, so no lot is issued.
    applied, total = None, 0
    if lot_possible:
        month = live["plan"]["instalments"][0]["dueOn"][:7]
        preview = operaciones.get("/association/deduction-lots/preview?month=%s" % month)
        lot = operaciones.post("/association/deduction-lots", {"month": month, "loans": [
            {"loanId": r["loanId"], "version": r["loanVersion"], "instalment": r["instalment"], "expected": r["expected"]} for r in preview["rows"]]})
        lot = operaciones.act("/association/deduction-lots/%s/send" % lot["id"], {"reference": "ENV-H%s" % month.replace("-", "")}, version=lot["version"])
        link = operaciones.get("/association/deduction-lots/%s/file" % lot["id"])
        with urllib.request.urlopen(link["url"]) as r:
            workbook, total = lot_return(r.read(), live["loanNumber"])
        asked = operaciones.post("/association/deduction-lots/%s/returns/upload" % lot["id"], {
            "contentType": "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "size": len(workbook)})
        put_to_store(asked["retorno"], workbook)
        operaciones.post("/association/deduction-lots/%s/returns" % lot["id"], {
            "uploadId": asked["uploadId"], "payrollEntryReference": "POL-H%s" % month.replace("-", ""), "payrollEntryDate": today,
            "payrollEntryTotal": total})
        current = operaciones.get("/association/deduction-lots/%s" % lot["id"])
        applied = operaciones.post("/association/deduction-lots/%s/apply" % lot["id"], {"confirmTotal": total}, version=current["version"])

    # An instalment exception (UC-ASO-071): the operator asks to pay less of the next instalment of member 7's loan; it waits for the
    # Gerencia (the loan is under its limit), which decides it live.
    exception = operaciones.post("/association/loans/%s/exceptions" % exception_loan["id"], {
        "amount": 100_00, "reason": "EMERGENCIA_FAMILIAR", "reference": "SOL-H-EXC-%s" % stamp[-6:]})
    posted = association_postings(operaciones, contador, [live["memberId"], exception_loan["memberId"]], today, applied["number"] if applied else None)
    made["association"] = {
        "members": 7, "quote": stages["quote"]["folio"], "in approval": stages["approval"]["folio"], "approved": stages["approved"]["folio"],
        "in release": stages["release"]["folio"], "authorised": stages["authorised"]["folio"], "disbursed": [live["loanNumber"], exception_loan["loanNumber"]],
        "lot": (applied["number"], applied["status"], q(total)) if applied else None, "exception": (exception["number"], exception["status"]),
        "postings": posted}
    print("association: seven members; loans quote %s, in approval %s, approved %s, in release %s, authorised %s, disbursed %s; "
          "lot %s; exception %s %s (waiting for the Gerencia)" % (
              stages["quote"]["folio"], stages["approval"]["folio"], stages["approved"]["folio"], stages["release"]["folio"],
              stages["authorised"]["folio"], ", ".join(made["association"]["disbursed"]),
              "%s %s (%s)" % (applied["number"], applied["status"], q(total)) if applied else "none (the month's last day)",
              exception["number"], exception["status"]))
    print("association ledger: %d movements posted, %d left in the queue (%s)" % (
        posted["posted"], posted["queued"], ", ".join(posted["left"])))


def asoc_account(session, code):
    """The id of the association's posting account with [code] (any family), read from its chart."""
    page = 1
    while True:
        data = session.get("/accounts?sort=code&size=200&page=%d" % page)
        found = next((a["id"] for a in data["items"] if a["code"] == code), None)
        if found:
            return found
        if not data["page"]["hasNext"]:
            sys.exit("no account %s in the association's chart" % code)
        page += 1


def association_postings(operaciones, contador, member_ids, today, lot_number):
    """T-ASOC S6 (UC-ASO-080..081): two payroll savings are recorded (the members need an instruction first), then the accountant posts
    the savings and the applied lot to the ledger, choosing the ordinary-savings account and the cash account as the counterpart (the
    seeds set only the employer's and the interest defaults). The seeds' own records (the payroll, deposit and withdrawal of September and
    October, 8 of them) are posted too: a month cannot close with a movement unposted (ASO_MOVEMENTS_UNPOSTED, UC-ASO-082), and the
    months the script closes include theirs. The one left in the queue is the story's last saving, dated today (the open month), so
    "Por contabilizar" has one."""
    for number, member_id in enumerate(member_ids, 1):
        operaciones.post("/association/members/%s/instructions" % member_id, {
            "effectiveMonth": "2020-03", "state": "HABILITADA", "baseSalary": 1_000_000, "ordinaryBps": 500,
            "extraMode": "NO_APLICA", "otherAmount": 0})
        operaciones.post("/association/members/%s/savings/payroll" % member_id, {
            "date": today, "reference": "PLA-H%d-%s" % (number, today.replace("-", "")), "salary": 1_000_000, "ordinary": 50_000,
            "extraordinary": 0, "employer": 30_000})
    savings, counterpart = asoc_account(contador, ASOC_SAVINGS), asoc_account(contador, ASOC_COUNTERPART)
    queue = items(contador.get("/association/postings?state=UNPOSTED&size=200"))
    ours = sorted(queue, key=lambda m: (m["kind"] != "LOT", m["date"], m["number"]))  # the whole queue: the tenant is the association's
    today_savings = [m for m in ours if m["kind"] == "SAVING" and m["date"] == today and m.get("memberId") in member_ids]
    left = today_savings[-1:]
    for movement in ours:
        if movement in left:
            continue
        # Accounts only (the amounts are the record's own): the account each editable line proposes, else the one chosen here.
        fields = {"SAVINGS_ORDINARY": ("ordinaryAccountId", savings), "COUNTERPART": ("counterpartAccountId", counterpart),
                  "SAVINGS_EXTRAORDINARY": ("extraordinaryAccountId", savings), "EMPLOYER_CONTRIBUTION": ("employerAccountId", None),
                  "INTEREST": ("interestAccountId", None)}
        body = {}
        for line in movement["lines"]:
            if line.get("fixed") or line.get("role") not in fields:
                continue
            field, chosen = fields[line["role"]]
            account = line.get("accountId") or chosen
            if account is None:
                sys.exit("movement %s: no account for its %s line" % (movement["number"], line["role"]))
            body[field] = account
        contador.post("/association/postings/%s/%s" % (movement["kind"], movement["id"]), body)
    return {"posted": len(ours) - len(left), "queued": len(left), "left": [m["number"] for m in left]}


def reconcile_month(tesoreria, bank_id, year, month, first):
    """The month's statement of a bank account typed in to mirror its book items, each line matched with its item, then closed."""
    last = (datetime.date(year, month % 12 + 1, 1) if month < 12 else datetime.date(year + 1, 1, 1)) - datetime.timedelta(days=1)
    # An empty statement first (UC-TRE-009 A5), so its book items can be read; the first one opens at 0 (the books' opening entry
    # is its first book item, and a line of the bank mirrors it).
    body = {"year": year, "month": month, "source": "MANUAL", "lines": []}
    if first:
        body["openingBalance"] = 0
    statement = tesoreria.post("/bank-accounts/%s/statements" % bank_id, body)
    st_id = statement["id"]
    wanted, page = [], 1
    while True:
        data = tesoreria.get("/bank-statements/%s/book-items?matched=false&to=%s&size=200&page=%d" % (st_id, last.isoformat(), page))
        wanted += [it for it in data["items"] if it["date"] <= last.isoformat()]
        if not data["page"]["hasNext"]:
            break
        page += 1
    if wanted:
        lines = [{"date": it["date"], "amount": it["amount"], "description": "MOVIMIENTO %s" % it["entryNumber"],
                  "reference": "DEMO-%s-%d" % (it["entryNumber"], it["lineNo"])} for it in wanted]
        tesoreria.post("/bank-accounts/%s/statements" % bank_id, {"year": year, "month": month, "source": "MANUAL", "lines": lines})
        by_reference = {}
        page = 1
        while True:
            data = tesoreria.get("/bank-statements/%s/lines?size=200&page=%d" % (st_id, page))
            by_reference.update({line.get("reference"): line["id"] for line in data["items"] if line.get("reference")})
            if not data["page"]["hasNext"]:
                break
            page += 1
        for it in wanted:
            tesoreria.post("/bank-statements/%s/matches" % st_id, {
                "lineIds": [by_reference["DEMO-%s-%d" % (it["entryNumber"], it["lineNo"])]],
                "items": [{"entryId": it["entryId"], "lineNo": it["lineNo"]}]})
    current = tesoreria.call("GET", "/bank-statements/%s" % st_id)
    closing = (current[0].get("openingBalance") or 0) + current[0]["linesTotal"]
    tesoreria.post("/bank-statements/%s/close" % st_id, {"closingBalance": closing}, version=current[1].get("ETag", '""').strip('"'))
    return len(wanted)


def close_old_months(depreciator, treasurer, closer, bank_id):
    """January to two months back of the signed-in company closed by a person, each month's checks passing (UC-PER-003)."""
    periods = {p["month"]: p for p in items(closer.get("/periods?year=%d" % TODAY.year))}
    runs = {(r["year"], r["month"]) for r in items(depreciator.get("/depreciation-runs?size=200")) if r["status"] == "CONTABILIZADA"}
    closed = 0
    for month in range(1, TODAY.month - 1):
        if periods[month]["status"] == "CLOSED":
            continue
        checks = closer.get("/periods/%s/checks" % periods[month]["id"])["items"]
        failing = {c["code"] for c in checks if c["count"] > 0 and c["severity"] == "BLOCKING"}
        if "AST_DEPRECIATION_MISSING" in failing and (TODAY.year, month) not in runs:
            depreciator.post("/depreciation-runs", {"year": TODAY.year, "month": month})
        if "TRE_RECONCILIATIONS_OPEN" in failing and bank_id is not None:
            reconcile_month(treasurer, bank_id, TODAY.year, month, first=(month == 1))
        checks = closer.get("/periods/%s/checks" % periods[month]["id"])["items"]
        still = [c for c in checks if c["count"] > 0 and c["severity"] == "BLOCKING"]
        if still:
            sys.exit("month %d of %s does not close: %s" % (month, closer.user, json.dumps(still)))
        fresh = next(p for p in items(closer.get("/periods?year=%d" % TODAY.year)) if p["month"] == month)
        closer.post("/periods/%s/close" % fresh["id"], {"confirmWarnings": True}, version=fresh["version"])
        closed += 1
    return closed


def summary(admin, made, today):
    """Prints what the manual quotes: balances, agings, documents."""
    print("\n==== SUMMARY (%s) ====" % today)
    tb = admin.get("/reports/trial-balance?from=%d-01-01&to=%s&level=6" % (today.year, today.isoformat()))
    wanted = {"111010101": "Caja Tienda", "111020101": "Banco Industrial", "111020102": "BAC", "111020115": "Depósitos en tránsito", "112010107": "Clientes",
              "112010103": "Clientes tarjetas", "112020101": "IVA crédito", "113010201": "Inventario", "211010101": "Proveedores",
              "211020114": "Reembolsos por pagar", "211020201": "IVA débito", "311010101": "Socios"}
    for row in tb["rows"]:
        if row["code"] in wanted:
            print("%-22s %-10s %s" % (wanted[row["code"]], row["code"], q(row["closingDebit"] - row["closingCredit"])))
    for key in ("sales", "quotes", "session1", "repayment", "mixed_sale", "transit", "session2", "associate_sale", "segment_rates", "segment_sales", "receipts", "unpaid", "pending_payment", "orders",
                "story_invoices", "waiting_invoice", "revision", "adjustments", "price_change", "statement", "openings",
                "price_batch", "practice", "tar", "asset_movements", "asset_sale", "isr", "advance", "customer_advance", "agent_receipt",
                "budget", "stock_adjustments", "matrix", "store_credit_batch", "association", "refunds"):
        print(key, "=", made.get(key))
    # Track T-AR: the customers by segment, and the clean-up's proposal (UC-CLI-013).
    by_segment = {}
    for c in items(admin.get("/customers?size=200")):
        by_segment[c.get("segment")] = by_segment.get(c.get("segment"), 0) + 1
    print("customers by segment:", json.dumps(by_segment, sort_keys=True))
    proposal = admin.get("/customers/cleanup-proposal?size=200")
    print("clean-up proposal: %d (%s)" % (proposal["page"]["total"], ", ".join(c["legalName"] for c in proposal["items"])))
    # The item catalogue and the item card (slices 12a to 12a-3): what manual section 16 quotes.
    nodes = items(admin.get("/item-classes?size=200"))
    print("catalogue: %d nodes, %d classes, %d inactive" % (len(nodes), sum(1 for n in nodes if "/" not in n["path"]),
                                                            sum(1 for n in nodes if not n["active"])))
    products = demo_products(admin)
    print("demo products: %d, with a photo: %d" % (len(products), sum(1 for p in products if p.get("photo"))))
    for p in products:
        history = items(admin.get("/products/%s/purchases?size=50" % p["id"]))
        print("  %-8s class %-8s purchases %d" % (p["code"], (p.get("itemClass") or {}).get("path", "-"), len(history)))
    receivables = admin.get("/receivables")
    print("receivables totals:", json.dumps(receivables["totals"]))
    for row in receivables["items"]:
        print("  %-45s %s" % (row["customer"]["legalName"], q(row["total"])))
    payables = admin.get("/payables")
    print("payables totals:", json.dumps(payables["totals"]))
    for row in payables["items"]:
        print("  %-45s %s current %s, 1-30 %s, 31-60 %s, 61-90 %s, 91-120 %s, over 120 %s" % (
            row["supplier"]["legalName"], q(row["total"]), q(row["current"]), q(row["due1To30"]), q(row["due31To60"]),
            q(row["due61To90"]), q(row["due91To120"]), q(row["dueOver120"])))
    # Slice 19a: the asset book at today, its ledger side and difference per class (UC-AST-010).
    book = admin.get("/fixed-assets/book?date=%s" % today.isoformat())
    print("asset book:", json.dumps(book)[:900])
    changes = items(admin.get("/price-changes?size=50"))
    print("price changes: %d" % len(changes))
    print("statement file lines:", made["statement_file"][1], "closing", q(made["statement_file"][2]))


if __name__ == "__main__":
    main()
