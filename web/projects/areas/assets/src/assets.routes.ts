import { Routes } from '@angular/router';
import { requirePermission } from '@bba/core';
import { AssetPage } from './asset/asset-page';
import { BookPage } from './book/book-page';
import { DepreciationPage } from './depreciation/depreciation-page';
import { LoadPage } from './load/load-page';
import { MovementsPage } from './movements/movements-page';
import { AssetsPage } from './register/assets-page';

const canRead = [requirePermission('fixed_asset.read')];

// The master and the location view are one page in two views (UC-AST-002), told apart by the route's data. An asset's page sits
// under the master, so "carga-inicial", "libro", "depreciacion" and "ubicacion" are never read as an id. "Traslados y bajas" (slice
// 19b) is one page in two tabs, its route's data naming the tab.
export const ASSETS_ROUTES: Routes = [
  { path: '', pathMatch: 'full', redirectTo: 'maestro' },
  { path: 'maestro', component: AssetsPage, canActivate: canRead, data: { view: 'register' } },
  { path: 'maestro/:id', component: AssetPage, canActivate: canRead },
  { path: 'ubicacion', component: AssetsPage, canActivate: canRead, data: { view: 'location' } },
  { path: 'libro', component: BookPage, canActivate: canRead },
  { path: 'depreciacion', component: DepreciationPage, canActivate: canRead },
  { path: 'movimientos', component: MovementsPage, canActivate: canRead, data: { view: 'tray' } },
  { path: 'movimientos/historial', component: MovementsPage, canActivate: canRead, data: { view: 'history' } },
  { path: 'carga-inicial', component: LoadPage, canActivate: [...canRead, requirePermission('fixed_asset.import')] }
];
