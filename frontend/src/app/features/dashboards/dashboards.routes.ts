import { Routes } from '@angular/router';
import { aiFeatureGuard } from '@core/ai/ai-guards';
import type { DashboardEditorComponent } from './dashboard-editor.component';

export const DASHBOARD_ROUTES: Routes = [
  {
    path: '',
    title: 'Dashboards · EasyBI',
    loadComponent: () => import('./dashboard-list.component').then((m) => m.DashboardListComponent),
  },
  {
    path: 'ai',
    title: 'Create a dashboard with AI · EasyBI',
    data: { breadcrumb: 'Create with AI' },
    canActivate: [aiFeatureGuard('ASK')],
    loadComponent: () => import('./ai/dashboard-ai-page.component').then((m) => m.DashboardAiPageComponent),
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
