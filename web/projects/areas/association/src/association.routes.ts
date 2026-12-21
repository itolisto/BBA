import { Routes } from '@angular/router';
import { requireAnyPermission, requirePermission } from '@bba/core';
import { DECIDING_CODES } from './approvals/approvals-rules';
import { BoardPage } from './board/board-page';
import { PostingsPage } from './ledger/postings-page';
import { StatementPage } from './statement/statement-page';
import { ExceptionsPage } from './exceptions/exceptions-page';
import { LotPage } from './lots/lot-page';
import { LotsPage } from './lots/lots-page';
import { ApprovalsPage } from './approvals/approvals-page';
import { DisbursementsPage } from './disbursements/disbursements-page';
import { OrderPage } from './disbursements/order-page';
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
  { path: 'solicitudes/:id/documento/:kind', component: DocumentPage, canActivate: [requirePermission('association_loan.read')] },
  // UC-ASO-055: open to the two credit codes and the three seat codes; the page shows each row what the caller may take.
  { path: 'autorizaciones', component: ApprovalsPage, canActivate: [requireAnyPermission(...DECIDING_CODES)] },
  // UC-ASO-052, UC-ASO-056: Treasury's "Desembolso de préstamos" and the printable order.
  { path: 'desembolsos', component: DisbursementsPage, canActivate: [requirePermission('association_disbursement.read')] },
  { path: 'desembolsos/:loanId/orden', component: OrderPage, canActivate: [requirePermission('association_disbursement.read')] },
  // T-ASOC S5: HR's lots of discounts (UC-ASO-060..068, 075, 076) and the instalment exceptions' queue (UC-ASO-073).
  { path: 'descuentos', component: LotsPage, canActivate: [requirePermission('association_lot.read')] },
  { path: 'descuentos/:id', component: LotPage, canActivate: [requirePermission('association_lot.read')] },
  { path: 'excepciones', component: ExceptionsPage, canActivate: [requirePermission('association_loan.read')] },
  // T-ASOC S6: the ledger integration (UC-ASO-080..082), the member's statement and its phone-width view (UC-ASO-083, 084) and the Board's
  // report with the association's log (UC-ASO-085, 087). The statement's route takes the member as a path segment, so the picker's choice is in the address.
  { path: 'integracion-contable', component: PostingsPage, canActivate: [requirePermission('association_entry.read')] },
  { path: 'estado-de-cuenta', component: StatementPage, canActivate: [requirePermission('association_member.read')] },
  { path: 'estado-de-cuenta/:id', component: StatementPage, canActivate: [requirePermission('association_member.read')] },
  {
    path: 'consulta-movil',
    component: StatementPage,
    data: { layout: 'phone' },
    canActivate: [requirePermission('association_member.read')]
  },
  {
    path: 'consulta-movil/:id',
    component: StatementPage,
    data: { layout: 'phone' },
    canActivate: [requirePermission('association_member.read')]
  },
  { path: 'junta-directiva', component: BoardPage, canActivate: [requirePermission('association_report.read')] }
];
