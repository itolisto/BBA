import { Routes } from '@angular/router';
import { requirePermission } from '@bba/core';
import { AuditPage } from './log/audit-page';

export const AUDIT_ROUTES: Routes = [{ path: '', component: AuditPage, canActivate: [requirePermission('audit.read')] }];
