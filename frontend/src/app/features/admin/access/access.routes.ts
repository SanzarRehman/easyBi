import { Routes } from '@angular/router';

export const ACCESS_ROUTES: Routes = [
  {
    path: '',
    loadComponent: () => import('./access-shell.component').then((m) => m.AccessShellComponent),
    children: [
      { path: '', pathMatch: 'full', redirectTo: 'attributes' },
      {
        path: 'attributes',
        title: 'User attributes · Data access · EasyBI',
        data: { breadcrumb: 'User attributes' },
        loadComponent: () => import('./attributes/attributes.component').then((m) => m.AttributesComponent),
      },
      {
        path: 'values',
        title: 'User values · Data access · EasyBI',
        data: { breadcrumb: 'User values' },
        loadComponent: () => import('./user-values/user-values.component').then((m) => m.UserValuesComponent),
      },
      {
        path: 'row-policies',
        title: 'Row policies · Data access · EasyBI',
        data: { breadcrumb: 'Row policies', kind: 'row' },
        loadComponent: () => import('./policies/policies.component').then((m) => m.PoliciesComponent),
      },
      {
        path: 'column-policies',
        title: 'Column policies · Data access · EasyBI',
        data: { breadcrumb: 'Column policies', kind: 'column' },
        loadComponent: () => import('./policies/policies.component').then((m) => m.PoliciesComponent),
      },
      {
        path: 'effective',
        title: 'Effective access · Data access · EasyBI',
        data: { breadcrumb: 'Effective access' },
        loadComponent: () => import('./effective/effective-access.component').then((m) => m.EffectiveAccessComponent),
      },
    ],
  },
];
