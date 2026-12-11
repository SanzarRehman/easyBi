import { Routes } from '@angular/router';
import { roleGuard } from '@core/auth/guards';
import { CATALOG_READERS } from '@core/auth/roles';

export const DATASET_ROUTES: Routes = [
  {
    path: '',
    title: 'Datasets · EasyBI',
    loadComponent: () => import('./dataset-list.component').then((m) => m.DatasetListComponent),
  },
  {
    path: 'new',
    title: 'New dataset · EasyBI',
    canActivate: [roleGuard(CATALOG_READERS)],
    data: { breadcrumb: 'New dataset' },
    loadComponent: () => import('./dataset-builder.component').then((m) => m.DatasetBuilderComponent),
  },
  {
    path: ':datasetId',
    title: 'Dataset · EasyBI',
    loadComponent: () => import('./dataset-builder.component').then((m) => m.DatasetBuilderComponent),
  },
];
