import { Routes } from '@angular/router';
import { authGuard, guestGuard, roleGuard } from '@core/auth/guards';
import { aiFeatureGuard } from '@core/ai/ai-guards';
import { ACCESS_ADMINS, AI_ADMINS, AI_DESCRIPTION_ADMINS, AI_SETTINGS_ADMINS, CATALOG_READERS, CONNECTION_ADMINS, GLOSSARY_READERS, GLOSSARY_STEWARDS, SCAN_OPERATORS, USER_ADMINS } from '@core/auth/roles';
import { ShellComponent } from '@layout/shell.component';

export const routes: Routes = [
  {
    path: 'login',
    canActivate: [guestGuard],
    title: 'Sign in · EasyBI',
    loadComponent: () => import('@features/auth/login.component').then((m) => m.LoginComponent),
  },
  {
    path: '',
    component: ShellComponent,
    canActivate: [authGuard],
    canActivateChild: [authGuard],
    children: [
      {
        path: '',
        pathMatch: 'full',
        title: 'Home · EasyBI',
        data: { breadcrumb: 'Home' },
        loadComponent: () => import('@features/home/home.component').then((m) => m.HomeComponent),
      },
      {
        path: 'library',
        title: 'Library · EasyBI',
        data: { breadcrumb: 'Library' },
        loadComponent: () => import('@features/library/library.component').then((m) => m.LibraryComponent),
      },
      {
        path: 'feed',
        data: { breadcrumb: 'Feed' },
        loadChildren: () => import('@features/feed/feed.routes').then((m) => m.FEED_ROUTES),
      },
      {
        path: 'routines',
        data: { breadcrumb: 'Routines' },
        loadChildren: () => import('@features/routines/routines.routes').then((m) => m.ROUTINE_ROUTES),
      },
      {
        path: 'dashboards',
        data: { breadcrumb: 'Dashboards' },
        loadChildren: () => import('@features/dashboards/dashboards.routes').then((m) => m.DASHBOARD_ROUTES),
      },
      {
        path: 'reports',
        data: { breadcrumb: 'Reports' },
        loadChildren: () => import('@features/reports/reports.routes').then((m) => m.REPORT_ROUTES),
      },
      {
        path: 'datasets',
        data: { breadcrumb: 'Datasets' },
        loadChildren: () => import('@features/datasets/datasets.routes').then((m) => m.DATASET_ROUTES),
      },
      {
        path: 'catalog',
        canActivate: [roleGuard(CATALOG_READERS)],
        data: { breadcrumb: 'Data catalog' },
        loadChildren: () => import('@features/catalog/catalog.routes').then((m) => m.CATALOG_ROUTES),
      },
      {
        path: 'scans',
        canActivate: [roleGuard(SCAN_OPERATORS)],
        data: { breadcrumb: 'Metadata scans' },
        loadChildren: () => import('@features/scans/scans.routes').then((m) => m.SCAN_ROUTES),
      },
      {
        path: 'data',
        canActivate: [roleGuard(CONNECTION_ADMINS)],
        data: { breadcrumb: 'Data sources' },
        loadChildren: () => import('@features/data-sources/data-sources.routes').then((m) => m.DATA_SOURCE_ROUTES),
      },
      {
        path: 'glossary',
        canActivate: [roleGuard(GLOSSARY_READERS)],
        data: { breadcrumb: 'Glossary' },
        loadChildren: () => import('@features/glossary/glossary.routes').then((m) => m.GLOSSARY_ROUTES),
      },
      {
        path: 'metadata',
        canActivate: [roleGuard(CATALOG_READERS)],
        data: { breadcrumb: 'Import & export' },
        loadChildren: () => import('@features/metadata-io/metadata-io.routes').then((m) => m.METADATA_IO_ROUTES),
      },
      {
        path: 'workspaces',
        data: { breadcrumb: 'Spaces' },
        loadChildren: () => import('@features/workspaces/workspaces.routes').then((m) => m.WORKSPACE_ROUTES),
      },
      {
        path: 'admin/users',
        canActivate: [roleGuard(USER_ADMINS)],
        title: 'Users · EasyBI',
        data: { breadcrumb: 'Users' },
        loadComponent: () => import('@features/admin/users/users.component').then((m) => m.UsersComponent),
      },
      {
        path: 'admin/access',
        canActivate: [roleGuard(ACCESS_ADMINS)],
        data: { breadcrumb: 'Data access' },
        loadChildren: () => import('@features/admin/access/access.routes').then((m) => m.ACCESS_ROUTES),
      },
      {
        path: 'ask',
        canActivate: [aiFeatureGuard('ASK')],
        title: 'Ask AI · EasyBI',
        data: { breadcrumb: 'Ask AI' },
        loadComponent: () => import('@features/ai/ask/conversation-page.component').then((m) => m.ConversationPageComponent),
      },
      {
        path: 'ask/:conversationId',
        canActivate: [aiFeatureGuard('ASK')],
        title: 'Conversation · EasyBI',
        data: { breadcrumb: 'Ask AI' },
        loadComponent: () => import('@features/ai/ask/conversation-page.component').then((m) => m.ConversationPageComponent),
      },
      {
        path: 'admin/ai-settings',
        canActivate: [roleGuard(AI_SETTINGS_ADMINS)],
        title: 'AI settings · EasyBI',
        data: { breadcrumb: 'AI settings' },
        loadComponent: () => import('@features/ai/admin/ai-settings.component').then((m) => m.AiSettingsComponent),
      },
      {
        path: 'knowledge',
        canActivate: [roleGuard(GLOSSARY_STEWARDS)],
        title: 'Knowledge · EasyBI',
        data: { breadcrumb: 'Knowledge' },
        loadComponent: () => import('@features/knowledge/knowledge-page.component').then((m) => m.KnowledgePageComponent),
      },
      {
        path: 'admin/ai-descriptions',
        canActivate: [roleGuard(AI_DESCRIPTION_ADMINS)],
        title: 'AI descriptions · EasyBI',
        data: { breadcrumb: 'AI descriptions' },
        loadComponent: () => import('@features/ai/descriptions/ai-descriptions.component').then((m) => m.AiDescriptionsComponent),
      },
      {
        path: 'admin/ai-search',
        canActivate: [roleGuard(AI_ADMINS)],
        title: 'Search & embeddings · EasyBI',
        data: { breadcrumb: 'Search & embeddings' },
        loadComponent: () => import('@features/ai/admin/embeddings.component').then((m) => m.EmbeddingsComponent),
      },
      {
        path: 'admin/ai-accuracy',
        canActivate: [roleGuard(AI_ADMINS)],
        data: { breadcrumb: 'Accuracy' },
        loadChildren: () => import('@features/ai/admin/ai-admin.routes').then((m) => m.ACCURACY_ROUTES),
      },
      {
        path: 'denied',
        title: 'No access · EasyBI',
        data: { breadcrumb: 'No access' },
        loadComponent: () => import('@features/system/denied.component').then((m) => m.DeniedComponent),
      },
      {
        path: '**',
        title: 'Not found · EasyBI',
        data: { breadcrumb: 'Not found' },
        loadComponent: () => import('@features/system/not-found.component').then((m) => m.NotFoundComponent),
      },
    ],
  },
];
