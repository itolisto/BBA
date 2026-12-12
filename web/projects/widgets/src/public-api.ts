// Domain-aware pieces shared by several areas (account, partner and dimension pickers, approval timeline): web/CLAUDE.md,
// "Workspace layout". A piece moves here when a second area needs what the first one built.
export * from './lib/bank-institutions';
export * from './lib/dimension-options';
export * from './lib/reconciled-void';
// The supplier invoice form of UC-PAY-003 and what it fills from, shared by purchasing and integrations (UC-INT-004).
export * from './lib/purchasing/invoice-draft';
export * from './lib/purchasing/invoice-form';
export * from './lib/purchasing/purchase-choices';
