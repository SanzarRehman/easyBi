import { Routes } from '@angular/router';

/** /data: Get data (gallery), connections, the connection wizard and the import flows (admins only, see app.routes). */
export const DATA_SOURCE_ROUTES: Routes = [
  { path: '', pathMatch: 'full', redirectTo: 'connections' },
  {
    path: 'get',
    title: 'Get data · EasyBI',
    data: { breadcrumb: 'Get data' },
    loadComponent: () => import('./gallery/get-data.component').then((m) => m.GetDataComponent),
  },
  {
    path: 'connections',
    title: 'Connections · EasyBI',
    data: { breadcrumb: 'Connections' },
    loadComponent: () => import('./list/connection-list.component').then((m) => m.ConnectionListComponent),
  },
  {
    path: 'connections/new/:type',
    title: 'New connection · EasyBI',
    data: { breadcrumb: 'New connection' },
    loadComponent: () => import('./wizard/connection-wizard.component').then((m) => m.ConnectionWizardComponent),
  },
  {
    path: 'connections/:id',
    title: 'Connection · EasyBI',
    loadComponent: () => import('./detail/connection-detail.component').then((m) => m.ConnectionDetailComponent),
  },
  {
    path: 'connections/:id/edit',
    title: 'Edit connection · EasyBI',
    loadComponent: () => import('./wizard/connection-wizard.component').then((m) => m.ConnectionWizardComponent),
  },
  {
    path: 'connections/:id/upload',
    title: 'Upload a file · EasyBI',
    loadComponent: () => import('./import/file-import.component').then((m) => m.FileImportComponent),
  },
  {
    path: 'connections/:id/api-import',
    title: 'Import from an API · EasyBI',
    loadComponent: () => import('./import/api-import.component').then((m) => m.ApiImportComponent),
  },
];
