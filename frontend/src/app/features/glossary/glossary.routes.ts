import { Routes } from '@angular/router';

export const GLOSSARY_ROUTES: Routes = [
  {
    path: '',
    title: 'Glossary · EasyBI',
    loadComponent: () => import('./home/glossary-home.component').then((m) => m.GlossaryHomeComponent),
  },
  {
    path: 'terms/:id',
    title: 'Term · EasyBI',
    loadComponent: () => import('./detail/term-detail.component').then((m) => m.TermDetailComponent),
  },
];
