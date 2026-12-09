import { Routes } from '@angular/router';
import { requirePermission } from '@bba/core';
import { BoardPage } from './board/board-page';
import { ExecutiveHomePage } from './home/executive-home-page';
import { ManagementPage } from './management/management-page';
import { MatrixPage } from './matrix/matrix-page';
import { PanelPage } from './panel/panel-page';

/**
 * The boards (ADR-0024, 1d): the shell loads them under `/tableros` inside its full-screen frame, with no rail. "Inicio ejecutivo"
 * (UC-REP-003) is every signed-in user's, its tiles each by its own code (BR-REP-008); the other four boards need `report.read`:
 * "Panel de control" (UC-REP-008), "Junta directiva" (UC-REP-005, `/reportes/junta-directiva` redirects here), "Gerencia"
 * (UC-REP-009) and "Rentabilidad por línea de negocio" (UC-REP-018), V231's five in its order (slice 18b).
 */
export const BOARD_ROUTES: Routes = [
  { path: '', pathMatch: 'full', redirectTo: 'inicio-ejecutivo' },
  { path: 'inicio-ejecutivo', component: ExecutiveHomePage },
  { path: 'panel-de-control', component: PanelPage, canActivate: [requirePermission('report.read')] },
  { path: 'junta-directiva', component: BoardPage, canActivate: [requirePermission('report.read')] },
  { path: 'gerencia', component: ManagementPage, canActivate: [requirePermission('report.read')] },
  { path: 'lineas-de-negocio', component: MatrixPage, canActivate: [requirePermission('report.read')] }
];
