import { Routes } from '@angular/router';
import { requirePermission } from '@bba/core';
import { ProfilesPage } from './profiles/profiles-page';
import { UsersLayout } from './users-layout';
import { UsersPage } from './users/users-page';

export const AUTH_ROUTES: Routes = [
  {
    path: '',
    component: UsersLayout,
    children: [
      { path: '', component: UsersPage, canActivate: [requirePermission('user.read')] },
      { path: 'perfiles', component: ProfilesPage, canActivate: [requirePermission('profile.read')] }
    ]
  }
];
