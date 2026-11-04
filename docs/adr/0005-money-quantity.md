# ADR-0005: Money and quantity representation

- **Status:** Accepted
- **Date:** 2026-11-03
- **Deciders:** Mauricio Flores

## Context
The prototype stores money as integer cents and quantities as integer thousandths (`cent()`, `Q()`, `mil()`), and `arquitectura-tecnica.md` §2 states the same. Floating point is unacceptable in an accounting system.

## Decision
Money is a 64-bit integer in minor units (cents of GTQ or of the document currency); quantities are 64-bit integers in thousandths. Database: `bigint`. API: integers, never decimals or strings with decimals. Rounding happens only where a rule says so (for example IVA), and that rule is a business rule in `backend/rules/`.

## Consequences
Multi-currency documents must carry their currency and the rate used (Banguat FX). The rate is not money: it is stored as `numeric(18,6)` (taken from BIA-cxp, `db/CLAUDE.md`); the FX use case may refine the scale if Banguat publishes more decimals.
