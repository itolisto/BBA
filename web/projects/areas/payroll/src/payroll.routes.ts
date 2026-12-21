import { Routes } from '@angular/router';
import { requireAnyPermission, requirePermission } from '@bba/core';
import { PayrollApprovalsPage } from './approvals/approvals-page';
import { AttendancePage } from './attendance/attendance-page';
import { PayrollChangesPage } from './changes/changes-page';
import { SalaryBookPage } from './benefits/salary-book/salary-book-page';
import { PayrollBatchesPage } from './batches/batches-page';
import { PayrollCasesPage } from './cases/cases-page';
import { ControlPage } from './control/control-page';
import { PayrollLotPage } from './lots/lot-page';
import { ContributionsPage } from './contributions/contributions-page';
import { FilePage } from './files/file-page';
import { PayrollReportsPage } from './reports/reports-page';
import { FilesPage } from './files/files-page';
import { PayrollRunPage } from './runs/run-page';
import { PayslipsPage } from './runs/payslips-page';
import { MovementsPage } from './movements/movements-page';
import { PayrollRunsPage } from './runs/runs-page';
import { RulesPage } from './rules/rules-page';
import { SettlementsPage } from './settlements/settlements-page';

const canRead = [requirePermission('payroll.read')];
// A run's page opens for who reads payroll and for who takes a step of its flow (the API's own rule, UC-PRL-019): treasury pays without reading salaries.
const canOpenRun = [requireAnyPermission('payroll.read', 'payroll.review', 'payroll.approve', 'payroll.pay')];

// Slice 20a: "Expedientes" (UC-PRL-003..009) and "Reglas Guatemala" (UC-PRL-001, UC-PRL-002, UC-PRL-041); slice 20c: "Asistencia y
// novedades" (UC-PRL-010..016, UC-PRL-047) for human resources or the operations head; slice 20d: "Planillas" (UC-PRL-017..025); slice 20e: the payment, the bank file and "Boletas" (UC-PRL-026..029).
export const PAYROLL_ROUTES: Routes = [
  { path: '', pathMatch: 'full', redirectTo: 'expedientes' },
  { path: 'expedientes', component: FilesPage, canActivate: canRead },
  { path: 'expedientes/:id', component: FilePage, canActivate: canRead },
  // V338 HR-3: "Cambios de sueldo y prestaciones" (UC-PRL-115, UC-PRL-052, UC-PRL-057: the pay changes, file changes and documents together).
  { path: 'cambios', component: PayrollChangesPage, canActivate: canRead },
  // V338 HR-5: "Liquidaciones y finiquitos" (UC-PRL-036..038: the finiquito draft, computed and printed; saving needs `payroll.employee`, the server decides).
  { path: 'liquidaciones', component: SettlementsPage, canActivate: canRead },
  // V338 HR-2: "Control de personal" (UC-PRL-109..111), declared BEFORE `personal/:kind` so that route never swallows it; `payroll.read` sees it,
  // `payroll.employee` declares and confirms (the API decides).
  { path: 'personal/control', component: ControlPage, canActivate: [requireAnyPermission('payroll.read', 'payroll.employee')] },
  // V338 HR-1: "Altas", "Bajas" and "Suspensiones del IGSS" (UC-PRL-100..108): `:kind` is `altas`, `bajas` or `suspensiones`, any other value is the page's own
  // not-found.
  { path: 'personal/:kind', component: MovementsPage, canActivate: canRead },
  { path: 'reglas', component: RulesPage, canActivate: canRead },
  // Slice 20g: "Pagos de cuotas" (UC-PRL-030..032, UC-PRL-043) and "Reportes de nómina" (UC-PRL-033..035, UC-PRL-044).
  { path: 'cuotas', component: ContributionsPage, canActivate: [requireAnyPermission('payroll.read', 'payroll.pay')] },
  // Gerencia's payment control (UC-PRL-094) opens with its own code, which does not imply `payroll.read`; the page lists only the reports the person's codes open.
  { path: 'reportes', component: PayrollReportsPage, canActivate: [requireAnyPermission('payroll.read', 'payroll.payment_control')] },
  // T-PRL P4: the yearly page of the salary book (UC-PRL-033), its own menu entry `salary-book`.
  { path: 'libro-de-salarios', component: SalaryBookPage, canActivate: canRead },
  { path: 'planillas', component: PayrollRunsPage, canActivate: canRead },
  { path: 'planillas/:id', component: PayrollRunPage, canActivate: canOpenRun },
  { path: 'planillas/:id/boletas', component: PayslipsPage, canActivate: canRead },
  // T-PRL P1: "Autorizaciones" (the runs waiting for the person, UC-PRL-048, UC-PRL-022, UC-PRL-026) and "Lotes de nómina" (UC-PRL-050); RUN-1: a lot (UC-PRL-074) and "Casos retenidos" (UC-PRL-080).
  {
    path: 'autorizaciones',
    component: PayrollApprovalsPage,
    canActivate: [requireAnyPermission('payroll.read', 'payroll.review', 'payroll.approve', 'payroll_change.approve')]
  },
  { path: 'lotes', component: PayrollBatchesPage, canActivate: [requireAnyPermission('payroll.pay', 'payroll.read')] },
  { path: 'lotes/:id', component: PayrollLotPage, canActivate: [requireAnyPermission('payroll.pay', 'payroll.read')] },
  { path: 'casos', component: PayrollCasesPage, canActivate: [requireAnyPermission('payroll.read', 'payroll.review', 'payroll.approve')] },
  { path: 'asistencia', component: AttendancePage, canActivate: [requireAnyPermission('payroll.attendance', 'payroll.validate')] }
];
