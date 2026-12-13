import { Routes } from '@angular/router';
import { authGuard, guestGuard, roleGuard } from '@core/auth/guards';
import { aiFeatureGuard } from '@core/ai/ai-guards';
import { ACCESS_ADMINS, AI_ADMINS, AI_DESCRIPTION_ADMINS, AI_SETTINGS_ADMINS, CATALOG_READERS, MAIL_SETTINGS_ADMINS, CONNECTION_ADMINS, EMBED_ADMINS, GLOSSARY_READERS, GLOSSARY_STEWARDS, SCAN_OPERATORS, SETUP_ROLES, USER_ADMINS } from '@core/auth/roles';
import { ShellComponent } from '@layout/shell.component';

export const routes: Routes = [
  {
    path: 'login',
    canActivate: [guestGuard],
    title: 'Sign in · EasyBI',
    loadComponent: () => import('@features/auth/login.component').then((m) => m.LoginComponent),
  },
  // Embeds: no shell (no rail or header) and no sign-in guard; a SECURE embed asks to sign in itself, a public one
  // (?token=) never needs it. /embed is the only path nginx lets other sites frame.
  {
    path: 'embed/signed-in',
    canActivate: [authGuard],
    title: 'Signed in · EasyBI',
    loadComponent: () => import('@features/embed/embed-signed-in.component').then((m) => m.EmbedSignedInComponent),
  },
  {
    path: 'embed/dashboards/:dashboardId',
    title: 'Dashboard · EasyBI',
    loadComponent: () => import('@features/embed/embed-dashboard.component').then((m) => m.EmbedDashboardComponent),
  },
  {
    path: 'embed/reports/:reportId',
    title: 'Report · EasyBI',
    loadComponent: () => import('@features/embed/embed-report.component').then((m) => m.EmbedReportComponent),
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
        path: 'share',
        title: 'Shared item · EasyBI',
        data: { breadcrumb: 'Shared item' },
        loadComponent: () => import('@features/share/share-redeem.component').then((m) => m.ShareRedeemComponent),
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
        path: 'admin/mail-settings',
        canActivate: [roleGuard(MAIL_SETTINGS_ADMINS)],
        title: 'Email settings · EasyBI',
        data: { breadcrumb: 'Email settings' },
        loadComponent: () => import('@features/admin/mail/mail-settings.component').then((m) => m.MailSettingsComponent),
      },
      {
        path: 'knowledge',
        canActivate: [roleGuard(GLOSSARY_STEWARDS)],
        title: 'Knowledge · EasyBI',
        data: { breadcrumb: 'Knowledge' },
        loadComponent: () => import('@features/knowledge/knowledge-page.component').then((m) => m.KnowledgePageComponent),
      },
      {
        path: 'setup',
        canActivate: [roleGuard(SETUP_ROLES)],
        data: { breadcrumb: 'Set up data' },
        loadChildren: () => import('@features/setup/setup.routes').then((m) => m.SETUP_ROUTES),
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
        path: 'admin/embed-tokens',
        canActivate: [roleGuard(EMBED_ADMINS)],
        title: 'Public embeds · EasyBI',
        data: { breadcrumb: 'Public embeds' },
        loadComponent: () => import('@features/share/embed-tokens-admin.component').then((m) => m.EmbedTokensAdminComponent),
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
