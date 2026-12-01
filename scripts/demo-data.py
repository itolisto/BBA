#!/usr/bin/env python3
"""Loads the demo story of "Empresa Demo, S.A." through the real API, as the demo users.

Local use only: run it once on a freshly seeded database (docker compose --profile seed up -d) with the API
running in the dev profile on http://localhost:8080. Every record goes through the real endpoints, so
approvals, segregation of duties, numbering and postings are the system's own.

    BBA_DEMO_PASSWORD=<from db/seeds/README.md> python3 -I scripts/demo-data.py

What it leaves for the presenter to do live is listed in docs/demo/manual-demo.md ("Data the script leaves").
Nothing here is idempotent: a second run adds a second story (journal entries and invoices cannot be deleted).
"""

import json
import os
import sys
import urllib.error
import urllib.request
import uuid

BASE = os.environ.get("BBA_API", "http://localhost:8080/api/v1")
ORIGIN = os.environ.get("BBA_WEB_ORIGIN", "http://localhost:4200")
PASSWORD = os.environ.get("BBA_DEMO_PASSWORD", "")
DOMAIN = "@example.test"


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
            sys.exit("FAILED %s %s %s as %s -> %s %s" % (method, path, json.dumps(body)[:300] if body else "", self.user, status, raw[:400]))
        return parsed, headers

    def get(self, path):
        return self.call("GET", path)[0]

    def post(self, path, body=None):
        return self.call("POST", path, body)[0]

    def act(self, path, body=None, version=None):
        """A state change: reads the resource for its version (or takes the one given), then posts with If-Match."""
        if version is None:
            _, headers = self.call("GET", path.rsplit("/", 1)[0])
            version = (headers.get("ETag") or '""').strip('"')
        return self.call("POST", path, body or {}, etag=version)[0]


def money(quetzales):
    return round(quetzales * 100)


def items(data):
    return data["items"] if isinstance(data, dict) and "items" in data else data


def main():
    if not PASSWORD:
        sys.exit("Set BBA_DEMO_PASSWORD (the demo password is in db/seeds/README.md).")
    admin = Session("admin")
    contador = Session("contador")
    tesoreria = Session("tesoreria")
    compras = Session("compras")
    revisor = Session("revisor")
    logistica = Session("logistica")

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
    bank = {b["name"]: b["id"] for b in items(admin.get("/bank-accounts?size=50"))}
    suppliers = {s["code"]: s for s in items(admin.get("/suppliers?size=50"))}
    products = {p["code"]: p["id"] for p in items(admin.get("/products?size=50"))}
    year = "2026"
    sup_economica = next(s for s in suppliers.values() if s["legalName"].startswith("Distribuidora La Econ"))["id"]
    sup_estudiante = next(s for s in suppliers.values() if s["legalName"].startswith("Papeler"))["id"]

    def entry(date, concept, reference, lines):
        return contador.post("/journal-entries", {
            "date": date, "concept": concept, "reference": reference,
            "lines": [{"accountId": accounts[code], "debit": money(d), "credit": money(c), "description": desc}
                      for code, d, c, desc in lines]})

    # 1. Opening of the company's books, by hand (the accountant).
    entry("2026-11-02", "Aporte inicial de los socios", "APORTE-001", [
        ("111010101", 60000, 0, "Efectivo recibido en caja"), ("311010101", 0, 60000, "Aporte de capital")])
    entry("2026-11-05", "Pago de alquiler de noviembre", "ALQ-1105", [
        ("612010125", 4500, 0, "Alquiler de la oficina"), ("111010101", 0, 4500, "Pago en efectivo")])
    entry("2026-11-09", "Compra de papelería de oficina", "CAJA-0911", [
        ("612010109", 350, 0, "Resmas y folders"), ("111010101", 0, 350, "Pago en efectivo")])
    print("journal entries: 3")

    # 2. Bank movements (treasury).
    bi, bac = bank["BI Monetaria principal"], bank["BAC Monetaria quetzales"]

    def movement(kind, account, date, amount, ref, concept, counterpart=None, destination=None):
        body = {"kind": kind, "bankAccountId": account, "date": date, "amount": money(amount),
                "bankReference": ref, "concept": concept}
        if counterpart:
            body["counterpartAccountId"] = accounts[counterpart]
        if destination:
            body["destinationBankAccountId"] = destination
        return tesoreria.post("/bank-movements", body)

    movement("DEPOSITO", bi, "2026-11-03", 45000, "BOL-884512", "Depósito del efectivo de caja", counterpart="111010101")
    movement("TRANSFERENCIA", bi, "2026-11-10", 10000, "TRF-20261110", "Fondeo de la cuenta BAC", destination=bac)
    movement("NOTA_DEBITO_BANCARIA", bi, "2026-11-15", 75, "ND-5561", "Comisión por manejo de cuenta", counterpart="613010102")
    movement("NOTA_CREDITO_BANCARIA", bi, "2026-11-16", 120, "NC-2207", "Intereses del mes", counterpart="613010201")
    print("bank movements: 4")

    # 3. Purchase orders through their approval chain (compras -> revisor -> logistica / admin).
    def order(supplier, lines, quote=None, notes=None, order_date="2026-11-17"):
        body = {"supplierId": supplier, "branchId": branches["0101"], "orderDate": order_date,
                "requiredDate": "2026-12-05", "quoteReference": quote, "notes": notes,
                "lines": [{"kind": "INVENTARIO", "productId": products[code], "quantity": int(qty * 1000),
                           "unitPrice": money(price)} for code, qty, price in lines]}
        return compras.post("/purchase-orders", body)

    # Level 1 (Q1,200.00): reviewed -> approved, then invoiced below.
    o1 = order(sup_economica, [("AB-001", 500, 2.40)], notes="Reposición de agua pura")
    compras.act("/purchase-orders/%s/submit" % o1["id"])
    revisor.act("/purchase-orders/%s/review" % o1["id"])
    # Level 2 (Q12,000.00): reviewed and authorised, left approved and not invoiced.
    o2 = order(sup_economica, [("AB-003", 1500, 8.00)], quote="COT-2026-0142", notes="Arroz para la campaña de diciembre")
    compras.act("/purchase-orders/%s/submit" % o2["id"])
    revisor.act("/purchase-orders/%s/review" % o2["id"])
    logistica.act("/purchase-orders/%s/approve" % o2["id"])
    # Level 3 (Q28,800.00): reviewed, waits for the director (admin) to authorise live.
    o3 = order(sup_economica, [("AB-005", 1200, 24.00)], quote="COT-2026-0150", notes="Aceite, compra grande")
    compras.act("/purchase-orders/%s/submit" % o3["id"])
    revisor.act("/purchase-orders/%s/review" % o3["id"])
    # Level 1 (Q900.00): submitted, waits for the reviewer live.
    o4 = order(sup_economica, [("AB-004", 150, 6.00)], notes="Frijol")
    compras.act("/purchase-orders/%s/submit" % o4["id"])
    # A draft (Q420.00), for the buyer to finish live.
    order(sup_economica, [("AB-002", 100, 4.20)], notes="Borrador de risitos")
    print("purchase orders: 5")

    # 4. Supplier invoices (accountant): one against order 1, one direct expense.
    contador.post("/supplier-invoices", {
        "supplierId": sup_economica, "branchId": branches["0101"], "invoiceDate": "2026-11-18",
        "dteSeries": "A1B2", "dteNumber": "1234567890", "dteAuthorization": "3f2504e0-4f89-41d3-9a0c-0305e82c3301",
        "purchaseOrderId": o1["id"], "vatCredit": True, "notes": "Factura de la orden " + o1.get("number", ""),
        "lines": [{"kind": "INVENTARIO", "productId": products["AB-001"], "orderLineNo": 1,
                   "quantity": 500000, "unitPrice": money(2.40)}]})
    contador.post("/supplier-invoices", {
        "supplierId": sup_estudiante, "branchId": branches["0101"], "invoiceDate": "2026-11-20",
        "dteSeries": "C7D8", "dteNumber": "55120", "vatCredit": True, "notes": "Útiles de oficina",
        "lines": [{"kind": "GASTO", "description": "Papelería y útiles", "accountId": accounts["612010109"],
                   "quantity": 1000, "unitPrice": money(1500)}]})
    print("supplier invoices: 2")

    # 5. A completed transfer between branches (the seed leaves one pending).
    t = compras.post("/stock-transfers", {"originBranchId": branches["0101"], "destinationBranchId": branches["0301"],
                                         "productId": products["AB-003"], "quantity": 30000})
    logistica.act("/stock-transfers/%s/approve" % t["id"], version=t["version"])  # no read-by-id for transfers
    print("stock transfers: 1 completed")
    print("done")


if __name__ == "__main__":
    main()
