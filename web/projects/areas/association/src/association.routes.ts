import { Routes } from '@angular/router';
import { requirePermission } from '@bba/core';
import { MatrixPage } from './matrix/matrix-page';
import { DocumentPage } from './loans/document-page';
import { RequestPage } from './loans/request-page';
import { RequestsPage } from './loans/requests-page';
import { SimulatorPage } from './loans/simulator-page';
import { MemberPage } from './members/member-page';
import { MembersPage } from './members/members-page';
import { RatesPage } from './rates/rates-page';
import { MovementsPage } from './savings/movements-page';
import { SavingsPage } from './savings/savings-page';

export const ASSOCIATION_ROUTES: Routes = [
  { path: '', pathMatch: 'full', redirectTo: 'socios' },
  { path: 'socios', component: MembersPage, canActivate: [requirePermission('association_member.read')] },
  { path: 'socios/:id', component: MemberPage, canActivate: [requirePermission('association_member.read')] },
  { path: 'tasas', component: RatesPage, canActivate: [requirePermission('association_member.read')] },
  { path: 'matriz', component: MatrixPage, canActivate: [requirePermission('association_member.read')] },
  { path: 'ahorro', component: SavingsPage, canActivate: [requirePermission('association_member.read')] },
  { path: 'movimientos', component: MovementsPage, canActivate: [requirePermission('association_member.read')] },
  { path: 'simulador', component: SimulatorPage, canActivate: [requirePermission('association_member.read')] },
  { path: 'solicitudes', component: RequestsPage, canActivate: [requirePermission('association_loan.read')] },
  { path: 'solicitudes/:id', component: RequestPage, canActivate: [requirePermission('association_loan.read')] },
  { path: 'solicitudes/:id/documento/:kind', component: DocumentPage, canActivate: [requirePermission('association_loan.read')] }
];
