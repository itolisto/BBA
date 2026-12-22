import { Routes } from '@angular/router';
import { requirePermission } from '@bba/core';
import { AdjustmentFormPage } from './adjustments/adjustment-form-page';
import { AdjustmentPage } from './adjustments/adjustment-page';
import { AdjustmentsPage } from './adjustments/adjustments-page';
import { InventoryBookPage } from './book/inventory-book-page';
import { OpeningFormPage } from './openings/opening-form-page';
import { OpeningPage } from './openings/opening-page';
import { OpeningsPage } from './openings/openings-page';
import { PricingPage } from './pricing/pricing-page';
import { SegmentDiscountsPage } from './pricing/segment-discounts-page';
import { ProductImportPage } from './imports/product-import-page';
import { CataloguePage } from './catalogue/catalogue-page';
import { ProductPage } from './products/product-page';
import { ProductsPage } from './products/products-page';
import { StockPage } from './stock/stock-page';
import { TransferFormPage } from './transfers/transfer-form-page';
import { TransferPage } from './transfers/transfer-page';
import { TransfersPage } from './transfers/transfers-page';

export const INVENTORY_ROUTES: Routes = [
  { path: '', pathMatch: 'full', redirectTo: 'articulos' },
  { path: 'articulos', component: ProductsPage, canActivate: [requirePermission('product.read')] },
  // Slice 12g (UC-INV-035, UC-INV-036): the item import, before `articulos/:id` so its path is not read as an id.
  { path: 'articulos/importar', component: ProductImportPage, canActivate: [requirePermission('product.import')] },
  { path: 'clases', component: CataloguePage, canActivate: [requirePermission('product.read')] },
  { path: 'articulos/:id', component: ProductPage, canActivate: [requirePermission('product.read')] },
  { path: 'precios', component: PricingPage, canActivate: [requirePermission('product.read')] },
  // T-PRICE stage 5 (UC-INV-027, UC-INV-028): the discount rate of each customer segment, with its history.
  { path: 'descuentos', component: SegmentDiscountsPage, canActivate: [requirePermission('product.read')] },
  { path: 'existencias', component: StockPage, canActivate: [requirePermission('stock.read')] },
  { path: 'libro', component: InventoryBookPage, canActivate: [requirePermission('report.read')] },
  { path: 'traslados', component: TransfersPage, canActivate: [requirePermission('stock_transfer.read')] },
  // UC-INV-009 (the request's form, 1 to 100 lines) and UC-INV-044 (a transfer's page), BR-INV-043.
  { path: 'traslados/nuevo', component: TransferFormPage, canActivate: [requirePermission('stock_transfer.create')] },
  { path: 'traslados/:id', component: TransferPage, canActivate: [requirePermission('stock_transfer.read')] },
  // Slice 12f (UC-INV-019..022): the opening loads; the list and a load show values at cost, the new load posts its entry.
  { path: 'carga-inicial', component: OpeningsPage, canActivate: [requirePermission('stock_cost.read')] },
  { path: 'carga-inicial/nueva', component: OpeningFormPage, canActivate: [requirePermission('stock_opening.create')] },
  { path: 'carga-inicial/:id', component: OpeningPage, canActivate: [requirePermission('stock_cost.read')] },
  // Slice 17-adj (UC-INV-030..034): the stock adjustments; `?estado=PENDIENTE` opens "Autorizaciones" (the control centre's link).
  { path: 'ajustes', component: AdjustmentsPage, canActivate: [requirePermission('stock_adjustment.read')] },
  { path: 'ajustes/nuevo', component: AdjustmentFormPage, canActivate: [requirePermission('stock_adjustment.create')] },
  { path: 'ajustes/:id', component: AdjustmentPage, canActivate: [requirePermission('stock_adjustment.read')] }
];
