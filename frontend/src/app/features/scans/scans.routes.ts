import { Routes } from '@angular/router';

export const SCAN_ROUTES: Routes = [
  {
    path: '',
    title: 'Metadata scans · EasyBI',
    loadComponent: () => import('./scans.component').then((m) => m.ScansComponent),
  },
  {
    path: ':scanId',
    title: 'Scan · EasyBI',
    data: { breadcrumb: 'Scan' },
    loadComponent: () => import('./scan-detail.component').then((m) => m.ScanDetailComponent),
  },
];
