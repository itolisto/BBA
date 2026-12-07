import { Routes } from '@angular/router';
import { requirePermission } from '@bba/core';
import { ApprovalPlansPage } from './plans/approval-plans-page';
import { ProfilesPage } from './profiles/profiles-page';
import { UsersLayout } from './users-layout';
import { UsersPage } from './users/users-page';

export const AUTH_ROUTES: Routes = [
  {
    path: '',
    component: UsersLayout,
    children: [
      { path: '', component: UsersPage, canActivate: [requirePermission('user.read')] },
      { path: 'perfiles', component: ProfilesPage, canActivate: [requirePermission('profile.read')] },
      // UC-APR-001: the plans and their segregation, one answer, two tabs.
      {
        path: 'planes',
        component: ApprovalPlansPage,
        canActivate: [requirePermission('approval_plan.read')],
        data: { view: 'plans' }
      },
      {
        path: 'segregacion',
        component: ApprovalPlansPage,
        canActivate: [requirePermission('approval_plan.read')],
        data: { view: 'segregation' }
      }
    ]
  }
];
