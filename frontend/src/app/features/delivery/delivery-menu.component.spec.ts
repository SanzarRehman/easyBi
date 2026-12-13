import { ComponentFixture, TestBed } from '@angular/core/testing';
import { ExportApi } from '@core/api/export-api.service';
import { SubscriptionView } from '@core/api/delivery-models';
import { ToastService } from '@core/notify/toast.service';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { SAVE_FILE } from '@shared/export/save-file';
import { of, throwError } from 'rxjs';
import { DeliveryMenuComponent } from './delivery-menu.component';
import { PageCaptureService } from './page-capture.service';
import { SubscribeDialogComponent } from './subscribe-dialog.component';

describe('DeliveryMenuComponent', () => {
  let fixture: ComponentFixture<DeliveryMenuComponent>;
  let exports: jasmine.SpyObj<ExportApi>;
  let capture: jasmine.SpyObj<PageCaptureService>;
  let toast: jasmine.SpyObj<ToastService>;
  let dialogs: { open: jasmine.Spy };
  let saved: { blob: Blob; name: string }[];
  let dialogAnswer: SubscriptionView | undefined;

  beforeEach(() => {
    saved = [];
    dialogAnswer = undefined;
    exports = jasmine.createSpyObj<ExportApi>('ExportApi', ['reportXlsx', 'dashboardXlsx']);
    exports.reportXlsx.and.returnValue(of({ fileName: 'r.xlsx', blob: new Blob(['r']) }));
    exports.dashboardXlsx.and.returnValue(of({ fileName: 'd.xlsx', blob: new Blob(['d']) }));
    capture = jasmine.createSpyObj<PageCaptureService>('PageCaptureService', ['png', 'pdf', 'print']);
    capture.png.and.resolveTo();
    capture.pdf.and.resolveTo();
    toast = jasmine.createSpyObj<ToastService>('ToastService', ['success', 'error']);
    dialogs = { open: jasmine.createSpy('open').and.callFake(() => ({ closed: of(dialogAnswer) })) };
    TestBed.configureTestingModule({
      providers: [
        { provide: ExportApi, useValue: exports },
        { provide: PageCaptureService, useValue: capture },
        { provide: ToastService, useValue: toast },
        { provide: DialogService, useValue: dialogs },
        { provide: SAVE_FILE, useValue: (blob: Blob, name: string) => saved.push({ blob, name }) },
      ],
    });
  });

  function render(kind: 'REPORT' | 'DASHBOARD', target: HTMLElement | null = document.createElement('div')): DeliveryMenuComponent {
    fixture = TestBed.createComponent(DeliveryMenuComponent);
    fixture.componentRef.setInput('kind', kind);
    fixture.componentRef.setInput('itemId', 3);
    fixture.componentRef.setInput('itemName', 'Sales by region');
    fixture.componentRef.setInput('target', target);
    fixture.componentRef.setInput('filters', ['Region is NORTH']);
    fixture.componentRef.setInput('request', { filters: [], tileId: null });
    fixture.componentRef.setInput('breakSelector', '.cell');
    fixture.detectChanges();
    return fixture.componentInstance;
  }

  it('opens a menu with every export, and Subscribe', () => {
    render('DASHBOARD');
    const el: HTMLElement = fixture.nativeElement;
    expect(el.querySelector('[data-test=subscribe]')).toBeTruthy();
    (el.querySelector('[data-test=export-menu]') as HTMLButtonElement).click();
    fixture.detectChanges();
    const items = Array.from(document.querySelectorAll('.eb-menu [cdkMenuItem], .eb-menu .eb-menu__item')).map((b) => b.textContent!.trim());
    expect(items).toEqual(['Excel (.xlsx)', 'PDF (A4 landscape)', 'PDF (Letter landscape)', 'PNG image', 'Print']);
    document.querySelectorAll('.cdk-overlay-container .eb-menu').forEach((m) => m.remove());
  });

  it('downloads Excel of a dashboard or a report with the current request', () => {
    const menu = render('DASHBOARD');
    void menu.run('XLSX');
    expect(exports.dashboardXlsx).toHaveBeenCalledWith(3, { filters: [], tileId: null });
    expect(saved[0].name).toBe('d.xlsx');
    expect(toast.success).toHaveBeenCalled();
    const report = render('REPORT');
    void report.run('XLSX');
    expect(exports.reportXlsx).toHaveBeenCalled();
    expect(saved[1].name).toBe('r.xlsx');
  });

  it('leaves Excel errors to the HTTP interceptor and is ready again', () => {
    exports.reportXlsx.and.returnValue(throwError(() => new Error('nope')));
    const menu = render('REPORT');
    void menu.run('XLSX');
    expect(saved.length).toBe(0);
    expect(toast.error).not.toHaveBeenCalled();
  });

  it('makes PDFs (A4 or Letter) and PNGs of the target with the title, time and filters', async () => {
    const target = document.createElement('div');
    const menu = render('DASHBOARD', target);
    await menu.run('PDF_A4');
    const [el, header, name, options] = capture.pdf.calls.mostRecent().args;
    expect(el).toBe(target);
    expect(header.title).toBe('Sales by region');
    expect(header.lines[1]).toBe('Filters: Region is NORTH');
    expect(name).toBe('sales-by-region.pdf');
    expect(options).toEqual({ paper: 'A4', breakSelector: '.cell' });
    await menu.run('PDF_LETTER');
    expect(capture.pdf.calls.mostRecent().args[3]!.paper).toBe('LETTER');
    await menu.run('PNG');
    expect(capture.png.calls.mostRecent().args[2]).toBe('sales-by-region.png');
  });

  it('prints, hands CSV to the host, and explains failures', async () => {
    const menu = render('REPORT', null);
    let csv = 0;
    menu.csvRequested.subscribe(() => csv++);
    await menu.run('PRINT');
    expect(capture.print).toHaveBeenCalled();
    await menu.run('CSV');
    expect(csv).toBe(1);
    await menu.run('PNG');
    expect(toast.error).toHaveBeenCalledWith('There is nothing on screen to export yet.');
    fixture.componentRef.setInput('target', document.createElement('div'));
    capture.pdf.and.rejectWith(new Error('canvas too big'));
    await menu.run('PDF_A4');
    expect(toast.error).toHaveBeenCalledWith('The PDF could not be made: canvas too big');
    capture.png.and.rejectWith('x');
    await menu.run('PNG');
    expect(toast.error).toHaveBeenCalledWith('The image could not be made.');
  });

  it('opens the subscribe dialog and confirms a saved subscription', () => {
    const menu = render('REPORT');
    let emitted: SubscriptionView | null = null;
    menu.subscribed.subscribe((s) => (emitted = s));
    menu.subscribe();
    expect(dialogs.open.calls.mostRecent().args[0]).toBe(SubscribeDialogComponent);
    expect(dialogs.open.calls.mostRecent().args[1]).toEqual({ itemType: 'REPORT', itemId: 3, itemName: 'Sales by region' });
    expect(toast.success).not.toHaveBeenCalled();
    dialogAnswer = { id: 1, name: 'Daily sales' } as SubscriptionView;
    menu.subscribe();
    expect(toast.success.calls.mostRecent().args[0]).toContain('Daily sales');
    expect(emitted!.id).toBe(1);
  });
});
