import { Routes } from '@angular/router';
import { requireAnyPermission, requirePermission } from '@bba/core';
import { AttendancePage } from './attendance/attendance-page';
import { ContributionsPage } from './contributions/contributions-page';
import { FilePage } from './files/file-page';
import { PayrollReportsPage } from './reports/reports-page';
import { FilesPage } from './files/files-page';
import { PayrollRunPage } from './runs/run-page';
import { PayslipsPage } from './runs/payslips-page';
import { PayrollRunsPage } from './runs/runs-page';
import { RulesPage } from './rules/rules-page';

const canRead = [requirePermission('payroll.read')];

// Slice 20a: "Expedientes" (UC-PRL-003..009) and "Reglas Guatemala" (UC-PRL-001, UC-PRL-002, UC-PRL-041); slice 20c: "Asistencia y
// novedades" (UC-PRL-010..016, UC-PRL-047) for human resources or the operations head; slice 20d: "Planillas" (UC-PRL-017..025); slice 20e: the payment, the bank file and "Boletas" (UC-PRL-026..029).
export const PAYROLL_ROUTES: Routes = [
  { path: '', pathMatch: 'full', redirectTo: 'expedientes' },
  { path: 'expedientes', component: FilesPage, canActivate: canRead },
  { path: 'expedientes/:id', component: FilePage, canActivate: canRead },
  { path: 'reglas', component: RulesPage, canActivate: canRead },
  // Slice 20g: "Pagos de cuotas" (UC-PRL-030..032, UC-PRL-043) and "Reportes de nómina" (UC-PRL-033..035, UC-PRL-044).
  { path: 'cuotas', component: ContributionsPage, canActivate: [requireAnyPermission('payroll.read', 'payroll.pay')] },
  { path: 'reportes', component: PayrollReportsPage, canActivate: canRead },
  { path: 'planillas', component: PayrollRunsPage, canActivate: canRead },
  { path: 'planillas/:id', component: PayrollRunPage, canActivate: canRead },
  { path: 'planillas/:id/boletas', component: PayslipsPage, canActivate: canRead },
  { path: 'asistencia', component: AttendancePage, canActivate: [requireAnyPermission('payroll.attendance', 'payroll.validate')] }
];
