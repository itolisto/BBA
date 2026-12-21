import { type BrowserContext, type Page, expect } from '@playwright/test';

/** Demo users of db/seeds/README.md ("Demo users"); they share one generated password, read from BBA_DEMO_PASSWORD. */
export const USERS = {
  admin: 'admin@example.test',
  contador: 'contador@example.test',
  /** Holds account.read without account.update: the read-only user. */
  auditor: 'auditor@example.test',
  noProfile: 'sinperfil@example.test',
  /** A user of both demo companies (BR-AUTH-005). */
  external: 'externo@example.test',
  /** The administrator of the second demo company, where specs create what cannot be undone and no count is asserted. */
  admin2: 'admin2@example.test',
  /** The three people a supplier's approval needs (BR-APR-002), in the second demo company, where specs create suppliers. */
  purchasing2: 'compras2@example.test',
  reviewer2: 'revisor2@example.test',
  logistics2: 'logistica2@example.test',
  /**
   * The first company's purchasing assistant (COMPRAS_AUX), purchasing reviewer (COMPRAS_REV) and logistics manager (LOG_GER):
   * the three people of a purchase order's approval (BR-PUR-001, BR-APR-002); they only read inventory and transfers there.
   */
  purchasing: 'compras@example.test',
  reviewer: 'revisor@example.test',
  logistics: 'logistica@example.test',
  /** The first company's treasurer (TESORERIA): records bank movements, cannot void them nor read the journal. */
  treasury: 'tesoreria@example.test',
  /** The first company's finance manager (FIN_GER): also voids bank movements and reads and voids journal entries. */
  finance: 'finanzas@example.test',
  /**
   * The three people a customer's approval needs (BR-APR-002): the sales assistant (VENTAS_AUX), the sales reviewer (VENTAS_REV)
   * and the commercial manager (COM_GER) of the first company, who requested, validated and approved its seeded customers.
   */
  sales: 'ventas@example.test',
  salesReviewer: 'revisorventas@example.test',
  commercial: 'comercial@example.test',
  /**
   * The seeded cashiers (CAJERO, increment 7d): `cash.operate`, `sale.create`, `receipt.create`, and since 2026-12-21 `account.lookup`
   * and `dimension.lookup` (BR-AUTH-017) in place of `account.read` and `dimension.read`: no `cash.read` nor `bank.read`, and no chart
   * or dimension screen, so a helper that runs as the cashier reads `/account-lookup` and `/dimension-lookup/*`, never `/accounts`
   * or `/dimensions/*`; one per demo company. The session screens' specs use them, so "open a session" never meets a session another spec's helper left open
   * for the seller, the accountant or the treasurer (support/sales.ts, `ensureCashSession`).
   */
  cashier: 'cajero@example.test',
  cashier2: 'cajero2@example.test',
  /**
   * The first company's store supervisor (SUPERVISOR_TIENDA, slice 15b, D8): `cash.read` with `cash.operate` and
   * `price_override.approve`, and the lookup codes (no `account.read` nor `dimension.read` since 2026-12-21); co-signs a price or a discount at the seller's screen and reviews another person's close.
   */
  supervisor: 'supervisor@example.test',
  /**
   * The first company's human resources (RRHH, slice 20a): opens and changes labour files, sets salaries and the payroll policy,
   * registers employees; and its operations head (OPE_JEF), who validates a period's novedades and sees no salary.
   */
  hr: 'rrhh@example.test',
  operations: 'operaciones@example.test',
  /** Their twins in the second demo company, where specs create customers (a customer is never deleted). */
  sales2: 'ventas2@example.test',
  salesReviewer2: 'revisorventas2@example.test',
  commercial2: 'comercial2@example.test',
  /**
   * The Asociación Solidarista's people (third company, db/seeds/README.md "Demo users"): the operator (register and change members,
   * bank details, instructions; reads the whole account number), the manager (verifies bank details), the Board (rate agreements and
   * the Gerencia's limit), the accountant (reads, sees the account masked), and the administrator, who holds no association code.
   */
  asoOperations: 'operaciones3@example.test',
  asoManager: 'gerencia3@example.test',
  asoBoard: 'junta3@example.test',
  asoAccountant: 'contador3@example.test',
  asoAdmin: 'admin3@example.test',
  /** The auditor of the association (T-ASOC S6): reads the posting queue and the reports, posts and voids nothing. */
  asoAuditor: 'auditor3@example.test',
  /**
   * The rest of a credit's people (db/seeds/README.md, "Demo users"): the analyst (`ASO_OPERACIONES` like the operator, another
   * person: whoever wrote the quote never analyses it), the Board's three seats that sign a release (Presidencia, Vicepresidencia,
   * Tesorería de la Junta) and the association's treasurer, who records disbursements.
   */
  asoAnalyst: 'analista3@example.test',
  asoPresidency: 'presidencia3@example.test',
  asoVicePresidency: 'vicepresidencia3@example.test',
  asoBoardTreasury: 'tesoreriajd3@example.test',
  asoTreasury: 'tesoreria3@example.test'
} as const;

export const password = (): string => process.env['BBA_DEMO_PASSWORD'] ?? '';

export async function fillSignIn(page: Page, email: string, secret = password()): Promise<void> {
  await page.getByLabel('Correo electrónico').fill(email);
  await page.getByLabel('Contraseña').fill(secret);
  await page.getByRole('button', { name: 'Ingresar' }).click();
}

/** Signs in from the sign-in screen and waits for the shell. */
export async function signIn(page: Page, email: string): Promise<void> {
  await page.goto('/ingresar');
  await fillSignIn(page, email);
  await expect(page.getByTestId('user-name')).toBeVisible();
}

/** Signs in a user of several companies (externo@) and chooses [company] by its name on the chooser (UC-AUTH-001 A1). */
export async function signInTo(page: Page, email: string, company: string): Promise<void> {
  await page.goto('/ingresar');
  await fillSignIn(page, email);
  await page.getByTestId('company-chooser').getByRole('button', { name: company, exact: true }).click();
  await expect(page.getByTestId('company-name')).toHaveText(company);
}

/** Drops the access cookie, as if its 15 minutes were over; the refresh cookie stays (UC-AUTH-002). */
export async function expireAccessToken(context: BrowserContext): Promise<void> {
  const cookies = await context.cookies();
  await context.clearCookies();
  await context.addCookies(cookies.filter((cookie) => cookie.name !== 'bba_access'));
}
