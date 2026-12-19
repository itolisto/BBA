import { Routes } from '@angular/router';
import { signedIn, signedOut, withNamespace } from '@bba/core';
import { BoardLayout } from './boards/board-layout';
import { ShellLayout } from './shell/shell-layout';

// One loadChildren line per area (web/CLAUDE.md, "Workspace layout"); an area's own routes live in the area.
export const routes: Routes = [
  {
    path: 'ingresar',
    loadComponent: () => import('./sign-in/sign-in-page').then((page) => page.SignInPage),
    canActivate: [signedOut],
    title: 'BBA CORE'
  },
  // The pages of an emailed link and of a forgotten password (UC-AUTH-010..012) open whether or not a session exists.
  {
    path: 'invitacion',
    loadComponent: () => import('./credentials/invitation-page').then((page) => page.InvitationPage),
    title: 'BBA CORE'
  },
  { path: 'recuperar', loadComponent: () => import('./credentials/recover-page').then((page) => page.RecoverPage), title: 'BBA CORE' },
  { path: 'restablecer', loadComponent: () => import('./credentials/reset-page').then((page) => page.ResetPage), title: 'BBA CORE' },
  // The boards, full screen in a frame of their own with no rail (ADR-0024, 1d): reporting's pages, a second parent beside the shell.
  {
    path: 'tableros',
    component: BoardLayout,
    canActivate: [signedIn],
    loadChildren: withNamespace('areas/reporting', () => import('@bba/reporting').then((area) => area.BOARD_ROUTES))
  },
  {
    path: '',
    component: ShellLayout,
    canActivate: [signedIn],
    children: [
      // The landing is V231's splash (ADR-0024, 1a): figure-free, the shell's own.
      { path: '', pathMatch: 'full', loadComponent: () => import('./splash/splash-page').then((page) => page.SplashPage) },
      // "Por atender" (UC-REP-004): reporting's page on a path of the shell's (ADR-0024).
      {
        path: 'por-atender',
        loadComponent: withNamespace('areas/reporting', () => import('@bba/reporting').then((area) => area.PendingPage))
      },
      { path: 'sin-acceso', loadComponent: () => import('./no-access/no-access-page').then((page) => page.NoAccessPage) },
      // "Mi cuenta" (ADR-0024, 1c): every signed-in user's, no permission; the password change, the theme and the version.
      { path: 'mi-cuenta', loadComponent: () => import('./my-account/my-account-page').then((page) => page.MyAccountPage) },
      { path: 'contabilidad', loadChildren: withNamespace('areas/ledger', () => import('@bba/ledger').then((area) => area.LEDGER_ROUTES)) },
      {
        path: 'reportes',
        loadChildren: withNamespace('areas/reporting', () => import('@bba/reporting').then((area) => area.REPORTING_ROUTES))
      },
      {
        path: 'socios',
        loadChildren: withNamespace('areas/partners', () => import('@bba/partners').then((area) => area.PARTNERS_ROUTES))
      },
      {
        path: 'compras',
        loadChildren: withNamespace('areas/purchasing', () => import('@bba/purchasing').then((area) => area.PURCHASING_ROUTES))
      },
      {
        path: 'ventas',
        loadChildren: withNamespace('areas/sales', () => import('@bba/sales').then((area) => area.SALES_ROUTES))
      },
      {
        path: 'tesoreria',
        loadChildren: withNamespace('areas/treasury', () => import('@bba/treasury').then((area) => area.TREASURY_ROUTES))
      },
      {
        path: 'integraciones',
        loadChildren: withNamespace('areas/integrations', () => import('@bba/integrations').then((area) => area.INTEGRATIONS_ROUTES))
      },
      {
        path: 'inventario',
        loadChildren: withNamespace('areas/inventory', () => import('@bba/inventory').then((area) => area.INVENTORY_ROUTES))
      },
      {
        path: 'activos-fijos',
        loadChildren: withNamespace('areas/assets', () => import('@bba/assets').then((area) => area.ASSETS_ROUTES))
      },
      {
        path: 'nomina',
        loadChildren: withNamespace('areas/payroll', () => import('@bba/payroll').then((area) => area.PAYROLL_ROUTES))
      },
      { path: 'organizacion', loadChildren: withNamespace('areas/org', () => import('@bba/org').then((area) => area.ORG_ROUTES)) },
      { path: 'usuarios', loadChildren: withNamespace('areas/auth', () => import('@bba/auth').then((area) => area.AUTH_ROUTES)) },
      {
        path: 'asociacion',
        loadChildren: withNamespace('areas/association', () => import('@bba/association').then((area) => area.ASSOCIATION_ROUTES))
      },
      { path: 'bitacora', loadChildren: withNamespace('areas/audit', () => import('@bba/audit').then((area) => area.AUDIT_ROUTES)) }
    ]
  },
  { path: '**', redirectTo: '' }
];
