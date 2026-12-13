# Payroll 20a-20c, taken under the standing decision of 2026-12-11 (provisional)
- Import bound 2,500 rows per file (the platform's 1 MB body limit), not V231's 10,000: a launch quincena of ~9,000 rows is ~4 files. Alternatives (per-endpoint body limit, chunked import) left for later.
- The unpaged quincena attendance read measured 77-85 ms against the 60 ms budget: accepted provisionally (like 'Inicio' at 76 ms, 2026-12-09), to report.
- BR-INV-010 (Confirmed): nothing keeps a contract line's item SERVICIO after the line's insert (db-reviewer W1 of 20b): backlog.
- Slice 21 calls VerifiedHours before locking a customer (UC-BIL-004, UC-BIL-012 to say so).
- legal_parameter has no tenant, outside RLS like the identity data: ADR-0004 note owed.
- BR-NUM-002 gains NOM, PCS, FM; PL as an entry type (the list's conflicts 1, 2, 2b), recorded decided.
