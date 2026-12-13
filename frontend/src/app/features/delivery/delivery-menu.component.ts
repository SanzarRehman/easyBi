import { CdkMenu, CdkMenuItem, CdkMenuTrigger } from '@angular/cdk/menu';
import { ChangeDetectionStrategy, Component, inject, input, output, signal } from '@angular/core';
import { DashboardExportRequest, DownloadedFile, ReportExportRequest, SubscriptionItemType, SubscriptionView } from '@core/api/delivery-models';
import { ExportApi } from '@core/api/export-api.service';
import { ToastService } from '@core/notify/toast.service';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { SAVE_FILE } from '@shared/export/save-file';
import { Observable } from 'rxjs';
import { fileName, headerLines } from './delivery-text';
import { PageCaptureService } from './page-capture.service';
import { Paper } from './pdf-writer';
import { SubscribeDialogComponent, SubscribeDialogData } from './subscribe-dialog.component';

export type DeliveryAction = 'CSV' | 'XLSX' | 'PDF_A4' | 'PDF_LETTER' | 'PNG' | 'PRINT';

/**
 * "Export" and "Subscribe" for a dashboard or report viewer. Excel comes from the server (the caller's security, the
 * current filters, every row up to the export cap); PDF, PNG and print picture what is on screen, with the title,
 * the export time and the filters on top. Subscribe opens the subscription dialog.
 */
@Component({
  selector: 'eb-delivery-menu',
  imports: [CdkMenu, CdkMenuItem, CdkMenuTrigger, IconComponent, SpinnerComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <button type="button" class="eb-btn eb-btn--sm" [cdkMenuTriggerFor]="menu" [disabled]="busy() !== null" aria-label="Export" data-test="export-menu">
      @if (busy()) {
        <eb-spinner [size]="12" />
      } @else {
        <eb-icon name="download" [size]="14" />
      }
      Export
    </button>
    <ng-template #menu>
      <div class="eb-menu" cdkMenu>
        @if (csv()) {
          <button type="button" class="eb-menu__item" cdkMenuItem (cdkMenuItemTriggered)="run('CSV')" data-test="export-csv"><eb-icon name="download" /> CSV (shown rows)</button>
        }
        <button type="button" class="eb-menu__item" cdkMenuItem (cdkMenuItemTriggered)="run('XLSX')" data-test="export-xlsx"><eb-icon name="table" /> Excel (.xlsx)</button>
        <div class="eb-menu__sep" role="separator"></div>
        <button type="button" class="eb-menu__item" cdkMenuItem (cdkMenuItemTriggered)="run('PDF_A4')" data-test="export-pdf"><eb-icon name="file" /> PDF (A4 landscape)</button>
        <button type="button" class="eb-menu__item" cdkMenuItem (cdkMenuItemTriggered)="run('PDF_LETTER')" data-test="export-pdf-letter"><eb-icon name="file" /> PDF (Letter landscape)</button>
        <button type="button" class="eb-menu__item" cdkMenuItem (cdkMenuItemTriggered)="run('PNG')" data-test="export-png"><eb-icon name="image" /> PNG image</button>
        <button type="button" class="eb-menu__item" cdkMenuItem (cdkMenuItemTriggered)="run('PRINT')" data-test="export-print"><eb-icon name="printer" /> Print</button>
      </div>
    </ng-template>
    @if (subscribable()) {
      <button type="button" class="eb-btn eb-btn--sm" (click)="subscribe()" data-test="subscribe"><eb-icon name="mail" [size]="14" /> Subscribe</button>
    }
  `,
  styles: `
    :host {
      display: inline-flex;
      gap: var(--eb-space-2);
      flex-wrap: wrap;
    }
  `,
})
export class DeliveryMenuComponent {
  private readonly exports = inject(ExportApi);
  private readonly capture = inject(PageCaptureService);
  private readonly save = inject(SAVE_FILE);
  private readonly toast = inject(ToastService);
  private readonly dialogs = inject(DialogService);

  readonly kind = input.required<SubscriptionItemType>();
  readonly itemId = input.required<number>();
  readonly itemName = input.required<string>();
  /** The element PDF, PNG and print show (the dashboard grid, the report's visual). */
  readonly target = input<HTMLElement | null>(null);
  /** The filters in effect, in words, for the header. */
  readonly filters = input<readonly string[]>([]);
  /** The current run request; the Excel export uses the same filters, selections and drills. */
  readonly request = input<DashboardExportRequest | ReportExportRequest>({});
  /** Elements a PDF page may break below (so visuals are not cut). */
  readonly breakSelector = input<string | null>(null);
  /** Offer "CSV (shown rows)"; the host does it on (csvRequested). */
  readonly csv = input(false);
  readonly subscribable = input(true);
  readonly csvRequested = output<void>();
  readonly subscribed = output<SubscriptionView>();

  protected readonly busy = signal<DeliveryAction | null>(null);

  async run(action: DeliveryAction): Promise<void> {
    if (action === 'CSV') {
      this.csvRequested.emit();
      return;
    }
    if (action === 'PRINT') {
      this.capture.print();
      return;
    }
    if (action === 'XLSX') {
      this.excel();
      return;
    }
    const target = this.target();
    if (!target) {
      this.toast.error('There is nothing on screen to export yet.');
      return;
    }
    const header = { title: this.itemName(), lines: headerLines(this.filters()) };
    this.busy.set(action);
    try {
      if (action === 'PNG') {
        await this.capture.png(target, header, fileName(this.itemName(), 'png'));
      } else {
        const paper: Paper = action === 'PDF_LETTER' ? 'LETTER' : 'A4';
        await this.capture.pdf(target, header, fileName(this.itemName(), 'pdf'), { paper, breakSelector: this.breakSelector() ?? undefined });
      }
    } catch (e: unknown) {
      this.toast.error(`The ${action === 'PNG' ? 'image' : 'PDF'} could not be made${e instanceof Error && e.message ? ': ' + e.message : '.'}`);
    } finally {
      this.busy.set(null);
    }
  }

  private excel(): void {
    this.busy.set('XLSX');
    const id = this.itemId();
    const call: Observable<DownloadedFile> =
      this.kind() === 'DASHBOARD' ? this.exports.dashboardXlsx(id, this.request() as DashboardExportRequest) : this.exports.reportXlsx(id, this.request() as ReportExportRequest);
    call.subscribe({
      next: (file) => {
        this.busy.set(null);
        this.save(file.blob, file.fileName);
        this.toast.success('Excel file downloaded.');
      },
      // The error toast comes from the HTTP interceptor.
      error: () => this.busy.set(null),
    });
  }

  subscribe(): void {
    const data: SubscribeDialogData = { itemType: this.kind(), itemId: this.itemId(), itemName: this.itemName() };
    this.dialogs
      .open<SubscriptionView, SubscribeDialogData>(SubscribeDialogComponent, data, { width: '560px', maxWidth: '94vw' })
      .closed.subscribe((saved) => {
        if (!saved) return;
        this.toast.success(`Subscribed: “${saved.name}”. Manage it under Routines, My subscriptions.`);
        this.subscribed.emit(saved);
      });
  }
}
