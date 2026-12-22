// Domain-aware pieces shared by several areas (account, partner and dimension pickers, approval timeline): web/CLAUDE.md,
// "Workspace layout". A piece moves here when a second area needs what the first one built.
export * from './lib/bank-institutions';
export * from './lib/dimension-options';
// The form pickers' account lookup (UC-COA-010) and the gates of the lookups (BR-AUTH-017).
export * from './lib/lookups';
// The company's legal name and NIT heading a printed document (the reports' paper and the entry's voucher).
export * from './lib/print-issuer';
export * from './lib/reconciled-void';
export * from './lib/run-from-trigger';
// The supplier invoice form of UC-PAY-003 and what it fills from, shared by purchasing and integrations (UC-INT-004).
export * from './lib/purchasing/invoice-draft';
export * from './lib/purchasing/invoice-form';
export * from './lib/purchasing/purchase-choices';
// The budget hint beside a document's line (V270 T-BUD B3, BR-REP-034): UC-PUR-033 for the draft lines' cells, then UC-REP-040.
export * from './lib/purchasing/budget-hint';
export * from './lib/purchasing/budget-hint-rules';
export * from './lib/purchasing/line-accounts';
// The one formatter of audit and history events: a Spanish label and formatted values for an action code and its payload (UX-6).
export * from './lib/events/event-fields';
export * from './lib/events/event-format';
export * from './lib/events/event-formatter';
export * from './lib/events/event-actions';
