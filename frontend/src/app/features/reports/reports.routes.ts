import { inject } from '@angular/core';
import { CanDeactivateFn, Routes } from '@angular/router';
import { DialogService } from '@shared/components/dialog/dialog.service';
import type { ReportDesignerComponent } from './report-designer.component';

/** Asks before leaving the designer with unsaved changes. */
export const unsavedReportGuard: CanDeactivateFn<ReportDesignerComponent> = (component) =>
  !component?.hasUnsavedChanges()
    ? true
    : inject(DialogService).confirm({
        title: 'Leave without saving?',
        message: 'Your changes to this report are not saved.',
        confirmLabel: 'Leave',
        cancelLabel: 'Stay',
        danger: true,
      });

export const REPORT_ROUTES: Routes = [
  {
    path: '',
    title: 'Reports · EasyBI',
    loadComponent: () => import('./report-list.component').then((m) => m.ReportListComponent),
  },
  {
    path: 'new',
    title: 'New report · EasyBI',
    data: { breadcrumb: 'New report' },
    canDeactivate: [unsavedReportGuard],
    loadComponent: () => import('./report-designer.component').then((m) => m.ReportDesignerComponent),
  },
  {
    path: ':reportId/edit',
    title: 'Edit report · EasyBI',
    data: { breadcrumb: 'Edit' },
    canDeactivate: [unsavedReportGuard],
    loadComponent: () => import('./report-designer.component').then((m) => m.ReportDesignerComponent),
  },
  {
    path: ':reportId',
    title: 'Report · EasyBI',
    loadComponent: () => import('./report-viewer.component').then((m) => m.ReportViewerComponent),
  },
];
