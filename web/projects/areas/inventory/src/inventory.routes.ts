import { Routes } from '@angular/router';
import { requirePermission } from '@bba/core';
import { InventoryBookPage } from './book/inventory-book-page';
import { PricingPage } from './pricing/pricing-page';
import { CataloguePage } from './catalogue/catalogue-page';
import { ProductPage } from './products/product-page';
import { ProductsPage } from './products/products-page';
import { StockPage } from './stock/stock-page';
import { TransfersPage } from './transfers/transfers-page';

export const INVENTORY_ROUTES: Routes = [
  { path: '', pathMatch: 'full', redirectTo: 'articulos' },
  { path: 'articulos', component: ProductsPage, canActivate: [requirePermission('product.read')] },
  { path: 'clases', component: CataloguePage, canActivate: [requirePermission('product.read')] },
  { path: 'articulos/:id', component: ProductPage, canActivate: [requirePermission('product.read')] },
  { path: 'precios', component: PricingPage, canActivate: [requirePermission('product.read')] },
  { path: 'existencias', component: StockPage, canActivate: [requirePermission('stock.read')] },
  { path: 'libro', component: InventoryBookPage, canActivate: [requirePermission('report.read')] },
  { path: 'traslados', component: TransfersPage, canActivate: [requirePermission('stock_transfer.read')] }
];
