import { Routes } from '@angular/router';

export const WORKSPACE_ROUTES: Routes = [
  {
    path: '',
    title: 'Spaces · EasyBI',
    loadComponent: () => import('./workspace-list.component').then((m) => m.WorkspaceListComponent),
  },
  {
    path: ':workspaceId',
    title: 'Workspace · EasyBI',
    loadComponent: () => import('./workspace-detail.component').then((m) => m.WorkspaceDetailComponent),
  },
];
