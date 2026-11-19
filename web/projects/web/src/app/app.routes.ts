import { Routes } from '@angular/router';
import { signedIn, signedOut, withNamespace } from '@bba/core';
import { ShellLayout } from './shell/shell-layout';

// One loadChildren line per area (web/CLAUDE.md, "Workspace layout"); an area's own routes live in the area.
export const routes: Routes = [
  {
    path: 'ingresar',
    loadComponent: () => import('./sign-in/sign-in-page').then((page) => page.SignInPage),
    canActivate: [signedOut],
    title: 'BBA CORE'
  },
  {
    path: '',
    component: ShellLayout,
    canActivate: [signedIn],
    children: [
      { path: '', pathMatch: 'full', loadComponent: () => import('./home/home-page').then((page) => page.HomePage) },
      { path: 'sin-acceso', loadComponent: () => import('./no-access/no-access-page').then((page) => page.NoAccessPage) },
      { path: 'contabilidad', loadChildren: withNamespace('areas/ledger', () => import('@bba/ledger').then((area) => area.LEDGER_ROUTES)) },
      {
        path: 'reportes',
        loadChildren: withNamespace('areas/reporting', () => import('@bba/reporting').then((area) => area.REPORTING_ROUTES))
      },
      { path: 'organizacion', loadChildren: withNamespace('areas/org', () => import('@bba/org').then((area) => area.ORG_ROUTES)) }
    ]
  },
  { path: '**', redirectTo: '' }
];
