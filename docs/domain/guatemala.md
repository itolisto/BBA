# Guatemala context

Facts the prototype assumes. Rates and limits live as rules in `backend/rules/BR-TAX.md`; this file only orients. Verify against current law before confirming any rule.

- Tax authority: SAT. Electronic invoicing: FEL, documents are DTE, issued through a certifier (INFILE appears in the prototype, stubbed). Taxpayer id: NIT.
- Currency: GTQ (quetzal), shown `Q1,234.56`, locale `es-GT`. Exchange rate source: Banguat (SOAP `TipoCambio.asmx`).
- Taxes: IVA (BR-TAX-001), ISR with regimes (BR-TAX-005), ISR withholding, IDP on fuel (columns in purchase/sales books).
- Social security: IGSS employee share (BR-TAX-002).
- Books required: purchases and sales books, inventory book, fixed-asset book; printable with folios.
- Dates: ISO in storage, `DD/MM/YYYY` in UI. Fiscal year is the calendar year in the prototype (to confirm per tenant).
