import { Routes } from '@angular/router';
import { requirePermission } from '@bba/core';
import { InventoryBookPage } from './book/inventory-book-page';
import { OpeningFormPage } from './openings/opening-form-page';
import { OpeningPage } from './openings/opening-page';
import { OpeningsPage } from './openings/openings-page';
import { PricingPage } from './pricing/pricing-page';
import { ProductImportPage } from './imports/product-import-page';
import { CataloguePage } from './catalogue/catalogue-page';
import { ProductPage } from './products/product-page';
import { ProductsPage } from './products/products-page';
import { StockPage } from './stock/stock-page';
import { TransfersPage } from './transfers/transfers-page';

export const INVENTORY_ROUTES: Routes = [
  { path: '', pathMatch: 'full', redirectTo: 'articulos' },
  { path: 'articulos', component: ProductsPage, canActivate: [requirePermission('product.read')] },
  // Slice 12g (UC-INV-035, UC-INV-036): the item import, before `articulos/:id` so its path is not read as an id.
  { path: 'articulos/importar', component: ProductImportPage, canActivate: [requirePermission('product.import')] },
  { path: 'clases', component: CataloguePage, canActivate: [requirePermission('product.read')] },
  { path: 'articulos/:id', component: ProductPage, canActivate: [requirePermission('product.read')] },
  { path: 'precios', component: PricingPage, canActivate: [requirePermission('product.read')] },
  { path: 'existencias', component: StockPage, canActivate: [requirePermission('stock.read')] },
  { path: 'libro', component: InventoryBookPage, canActivate: [requirePermission('report.read')] },
  { path: 'traslados', component: TransfersPage, canActivate: [requirePermission('stock_transfer.read')] },
  // Slice 12f (UC-INV-019..022): the opening loads; the list and a load show values at cost, the new load posts its entry.
  { path: 'carga-inicial', component: OpeningsPage, canActivate: [requirePermission('stock_cost.read')] },
  { path: 'carga-inicial/nueva', component: OpeningFormPage, canActivate: [requirePermission('stock_opening.create')] },
  { path: 'carga-inicial/:id', component: OpeningPage, canActivate: [requirePermission('stock_cost.read')] }
];
