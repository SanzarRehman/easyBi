import { Routes } from '@angular/router';
import { roleGuard } from '@core/auth/guards';
import { METADATA_IMPORTERS } from '@core/metadata/metadata-roles';

/** /metadata: Export (catalog readers), Import and History (stewards), as routed tabs. */
export const METADATA_IO_ROUTES: Routes = [
  {
    path: '',
    loadComponent: () => import('./metadata-shell.component').then((m) => m.MetadataShellComponent),
    children: [
      { path: '', pathMatch: 'full', redirectTo: 'export' },
      {
        path: 'export',
        title: 'Export · Import & export · EasyBI',
        data: { breadcrumb: 'Export' },
        loadComponent: () => import('./export/export-page.component').then((m) => m.ExportPageComponent),
      },
      {
        path: 'import',
        canActivate: [roleGuard(METADATA_IMPORTERS)],
        title: 'Import · Import & export · EasyBI',
        data: { breadcrumb: 'Import' },
        loadComponent: () => import('./import/import-wizard.component').then((m) => m.ImportWizardComponent),
      },
      {
        path: 'history',
        canActivate: [roleGuard(METADATA_IMPORTERS)],
        title: 'Import history · Import & export · EasyBI',
        data: { breadcrumb: 'History' },
        loadComponent: () => import('./history/import-history.component').then((m) => m.ImportHistoryComponent),
      },
      {
        path: 'history/:id',
        canActivate: [roleGuard(METADATA_IMPORTERS)],
        title: 'Import · Import & export · EasyBI',
        data: { breadcrumb: 'Import' },
        loadComponent: () => import('./history/import-job.component').then((m) => m.ImportJobComponent),
      },
    ],
  },
];
