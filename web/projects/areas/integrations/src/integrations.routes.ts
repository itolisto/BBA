import { Routes } from '@angular/router';
import { requirePermission } from '@bba/core';
import { BatchPage } from './batch/batch-page';
import { BatchesPage } from './batches/batches-page';
import { IntegrationsCentrePage } from './centre/centre-page';
import { FelQueuePage } from './centre/fel-queue-page';
import { ImportPage } from './import/import-page';
import { EquivalencesPage } from './map/equivalences-page';
import { RecordPage } from './record/record-page';

const canRead = [requirePermission('dte_import.read')];

// `dte-recibidos/importar` before `dte-recibidos/:id`, so "importar" is never read as an id. Recording a row also needs
// `supplier_invoice.post` (UC-INT-004 E1), so its route asks both, as the batch's page shows "Registrar" only to a holder of both.
export const INTEGRATIONS_ROUTES: Routes = [
  { path: '', pathMatch: 'full', redirectTo: 'dte-recibidos' },
  { path: 'dte-recibidos', component: BatchesPage, canActivate: canRead },
  { path: 'dte-recibidos/importar', component: ImportPage, canActivate: [requirePermission('dte_import.create')] },
  { path: 'dte-recibidos/:id', component: BatchPage, canActivate: canRead },
  {
    path: 'dte-recibidos/:id/filas/:rowId/registrar',
    component: RecordPage,
    canActivate: [requirePermission('dte_import.create'), requirePermission('supplier_invoice.post')]
  },
  // UC-INT-013: the items are inventory's, so the list also needs `product.read` (the API's E1).
  // UC-INT-015: any session reads the centre (each card by its own code, the API's); UC-INT-016: the queue needs `sale.read`.
  { path: 'centro', component: IntegrationsCentrePage },
  { path: 'cola-fel', component: FelQueuePage, canActivate: [requirePermission('sale.read')] },
  { path: 'equivalencias', component: EquivalencesPage, canActivate: [...canRead, requirePermission('product.read')] }
];
