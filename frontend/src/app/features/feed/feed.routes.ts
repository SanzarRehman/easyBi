import { Routes } from '@angular/router';

/** /feed */
export const FEED_ROUTES: Routes = [
  {
    path: '',
    title: 'Feed · EasyBI',
    loadComponent: () => import('./feed.component').then((m) => m.FeedComponent),
  },
];
