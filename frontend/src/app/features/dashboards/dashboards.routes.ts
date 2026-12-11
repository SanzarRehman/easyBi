import { Routes } from '@angular/router';
import type { DashboardEditorComponent } from './dashboard-editor.component';

export const DASHBOARD_ROUTES: Routes = [
  {
    path: '',
    title: 'Dashboards · EasyBI',
    loadComponent: () => import('./dashboard-list.component').then((m) => m.DashboardListComponent),
  },
  {
    path: ':dashboardId/edit',
    title: 'Edit dashboard · EasyBI',
    data: { breadcrumb: 'Edit' },
    // Unsaved layout changes: ask before leaving.
    canDeactivate: [(editor: DashboardEditorComponent) => editor.canLeave()],
    loadComponent: () => import('./dashboard-editor.component').then((m) => m.DashboardEditorComponent),
  },
  {
    path: ':dashboardId',
    title: 'Dashboard · EasyBI',
    loadComponent: () => import('./dashboard-viewer.component').then((m) => m.DashboardViewerComponent),
  },
];
