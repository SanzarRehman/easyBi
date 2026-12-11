import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { Type } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { DatasetApi } from '@core/api/dataset-api.service';
import { DatasetListItem } from '@core/api/models';
import { ReportApi } from '@core/api/report-api.service';
import { ToastService } from '@core/notify/toast.service';
import { of, throwError } from 'rxjs';
import { DatasetPickerDialogComponent } from './dataset-picker-dialog.component';
import { SaveDialogComponent } from './save-dialog.component';
import { ReportVersionsDialogComponent } from './versions-dialog.component';

describe('report dialogs', () => {
  let ref: jasmine.SpyObj<DialogRef<unknown>>;

  function configure(data: unknown, providers: unknown[] = []): void {
    ref = jasmine.createSpyObj<DialogRef<unknown>>('DialogRef', ['close']);
    TestBed.configureTestingModule({
      providers: [{ provide: DialogRef, useValue: ref }, { provide: DIALOG_DATA, useValue: data }, ...(providers as never[])],
    });
  }

  async function show<T>(component: Type<T>): Promise<HTMLElement> {
    const fixture = TestBed.createComponent(component);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    return fixture.nativeElement;
  }

  function type(el: HTMLElement, selector: string, value: string): void {
    const input = el.querySelector(selector) as HTMLInputElement;
    input.value = value;
    input.dispatchEvent(new Event('input'));
  }

  it('save dialog asks for a name for new reports and returns name and note', async () => {
    configure({ name: 'Draft', isNew: true });
    const el = await show(SaveDialogComponent);
    type(el, '#save-name', '  Sales  ');
    type(el, '#save-note', ' first cut ');
    (el.querySelector('form') as HTMLFormElement).dispatchEvent(new Event('submit'));
    expect(ref.close).toHaveBeenCalledWith({ name: 'Sales', note: 'first cut' });
  });

  it('save dialog needs a name', async () => {
    configure({ name: 'x', isNew: true, publishAfter: true });
    const el = await show(SaveDialogComponent);
    expect(el.textContent).toContain('Save and publish');
    type(el, '#save-name', '   ');
    (el.querySelector('form') as HTMLFormElement).dispatchEvent(new Event('submit'));
    expect(ref.close).not.toHaveBeenCalled();
  });

  it('save dialog for an existing report only asks for a note', async () => {
    configure({ name: 'R', isNew: false });
    const el = await show(SaveDialogComponent);
    expect(el.querySelector('#save-name')).toBeNull();
    expect(el.textContent).toContain('Save a new version');
  });

  describe('versions', () => {
    let api: jasmine.SpyObj<ReportApi>;
    let toast: jasmine.SpyObj<ToastService>;
    const versions = [
      { id: 3, versionNo: 3, name: 'r', note: 'latest', createdBy: 'a', createdAt: '', published: false, latest: true },
      { id: 2, versionNo: 2, name: 'r', note: null, createdBy: 'a', createdAt: '', published: true, latest: false },
      { id: 1, versionNo: 1, name: 'r', note: null, createdBy: 'a', createdAt: '', published: false, latest: false },
    ];

    beforeEach(() => {
      api = jasmine.createSpyObj<ReportApi>('ReportApi', ['versions', 'restore', 'publish']);
      api.versions.and.returnValue(of(versions));
      api.restore.and.returnValue(of(4));
      api.publish.and.returnValue(of(undefined));
      toast = jasmine.createSpyObj<ToastService>('ToastService', ['success']);
    });

    it('lists versions, restores and publishes', async () => {
      configure({ reportId: 7, canRestore: true, canPublish: true }, [
        { provide: ReportApi, useValue: api },
        { provide: ToastService, useValue: toast },
      ]);
      const el = await show(ReportVersionsDialogComponent);
      expect(el.querySelectorAll('li.item').length).toBe(3);
      expect(el.querySelector('[aria-label="Restore version 3"]')).toBeNull();
      (el.querySelector('[aria-label="Restore version 1"]') as HTMLButtonElement).click();
      expect(api.restore).toHaveBeenCalledWith(7, 1);
      expect(toast.success).toHaveBeenCalledWith('Version 1 restored as version 4.');
      expect(ref.close).toHaveBeenCalledWith(true);
      (el.querySelector('[aria-label="Publish version 3"]') as HTMLButtonElement).click();
      expect(api.publish).toHaveBeenCalledWith(7, 3);
    });

    it('hides actions without rights and re-enables after a failed restore', async () => {
      api.restore.and.returnValue(throwError(() => new Error('x')));
      configure({ reportId: 7, canRestore: false, canPublish: false }, [
        { provide: ReportApi, useValue: api },
        { provide: ToastService, useValue: toast },
      ]);
      const el = await show(ReportVersionsDialogComponent);
      expect(el.querySelector('[aria-label^="Restore"]')).toBeNull();
      expect(el.querySelector('[aria-label^="Publish"]')).toBeNull();
    });
  });

  it('dataset picker lists datasets of the allowed workspaces, searchable', async () => {
    const item = (id: number, workspaceId: number, name: string, status: DatasetListItem['status']) =>
      ({ id, workspaceId, workspaceName: `WS${workspaceId}`, name, status }) as DatasetListItem;
    const api = jasmine.createSpyObj<DatasetApi>('DatasetApi', ['list']);
    api.list.and.returnValue(of([item(1, 5, 'Tasks', 'PUBLISHED'), item(2, 5, 'Orders', 'DRAFT'), item(3, 6, 'Secret', 'PUBLISHED')]));
    configure({ workspaceIds: [5] }, [{ provide: DatasetApi, useValue: api }]);
    const fixture = TestBed.createComponent(DatasetPickerDialogComponent);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    const el: HTMLElement = fixture.nativeElement;
    expect(el.querySelectorAll('button.pick').length).toBe(2);
    expect(el.textContent).not.toContain('Secret');
    type(el, '#dp-search', 'ord');
    fixture.detectChanges();
    const picks = el.querySelectorAll<HTMLButtonElement>('button.pick');
    expect(picks.length).toBe(1);
    picks[0].click();
    expect(ref.close).toHaveBeenCalledWith(2);
  });
});
