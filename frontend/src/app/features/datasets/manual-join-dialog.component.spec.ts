import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { WritableSignal } from '@angular/core';
import { ComponentFixture, TestBed, fakeAsync, tick } from '@angular/core/testing';
import { CatalogApi } from '@core/api/catalog-api.service';
import { DatasetApi } from '@core/api/dataset-api.service';
import { ApiError } from '@core/http/api-error';
import { PickedTable } from '@shared/catalog/table-picker.component';
import { of, throwError } from 'rxjs';
import { TASK, sf } from './dataset-fixtures.spec-helper';
import { ManualJoinData, ManualJoinDialogComponent } from './manual-join-dialog.component';

describe('ManualJoinDialogComponent', () => {
  let fixture: ComponentFixture<ManualJoinDialogComponent>;
  let ref: jasmine.SpyObj<DialogRef>;
  let suggest: jasmine.Spy;
  let el: HTMLElement;
  const data: ManualJoinData = {
    parentAlias: 'task',
    parents: [
      { alias: 'task', label: 'task (s.task)', columns: ['id_', 'name_'] },
      { alias: 'proc', label: 'proc (s.procdef)', columns: ['key_'] },
    ],
  };

  function select(id: string, value: string): void {
    const s = el.querySelector(id) as HTMLSelectElement;
    s.value = value;
    s.dispatchEvent(new Event('change'));
    fixture.detectChanges();
  }

  function pick(table: PickedTable): void {
    (fixture.componentInstance as unknown as { picked: WritableSignal<PickedTable | null> }).picked.set(table);
    fixture.detectChanges();
    tick();
    fixture.detectChanges();
  }

  beforeEach(() => {
    ref = jasmine.createSpyObj<DialogRef>('DialogRef', ['close']);
    suggest = jasmine.createSpy('suggest').and.returnValue(of({ ...TASK, tableId: 21, table: 'calendar', alias: 'calendar', fields: [sf('day'), sf('code')] }));
    TestBed.configureTestingModule({
      providers: [
        { provide: DIALOG_DATA, useValue: data },
        { provide: DialogRef, useValue: ref },
        { provide: DatasetApi, useValue: { suggest } },
        { provide: CatalogApi, useValue: { search: () => of({ query: '', tables: [], columns: [] }) } },
      ],
    });
    fixture = TestBed.createComponent(ManualJoinDialogComponent);
    el = fixture.nativeElement as HTMLElement;
    fixture.detectChanges();
  });

  it('builds a join from column pairs, type and cardinality', fakeAsync(() => {
    const submit = el.querySelector('button[type="submit"]') as HTMLButtonElement;
    expect(submit.disabled).toBeTrue();
    pick({ id: 21, schema: 's', name: 'calendar' });
    expect(suggest).toHaveBeenCalledWith(21);
    select('#mj-p0', 'name_');
    select('#mj-c0', 'day_');
    expect(submit.disabled).toBeFalse();
    // A second, incomplete pair blocks the join until removed.
    (Array.from(el.querySelectorAll('button')).find((b) => b.textContent!.includes('Add column pair')) as HTMLButtonElement).click();
    fixture.detectChanges();
    expect(submit.disabled).toBeTrue();
    (el.querySelector('button[aria-label="Remove column pair 2"]') as HTMLButtonElement).click();
    fixture.detectChanges();
    select('#mj-type', 'INNER');
    select('#mj-card', 'ONE_TO_ONE');
    submit.click();
    expect(ref.close).toHaveBeenCalledWith(
      jasmine.objectContaining({ parentAlias: 'task', joinColumns: [{ parentColumn: 'name_', childColumn: 'day_' }], joinType: 'INNER', cardinality: 'ONE_TO_ONE' }),
    );
  }));

  it('offers the columns of the chosen parent', fakeAsync(() => {
    pick({ id: 21, schema: 's', name: 'calendar' });
    select('#mj-parent', 'proc');
    const options = Array.from((el.querySelector('#mj-p0') as HTMLSelectElement).options).map((o) => o.value);
    expect(options).toContain('key_');
    expect(options).not.toContain('name_');
  }));

  it('shows why the table could not be loaded', fakeAsync(() => {
    suggest.and.returnValue(throwError(() => new ApiError(404, 'Table not found')));
    pick({ id: 99, schema: 's', name: 'gone' });
    expect(el.querySelector('[role="alert"]')!.textContent).toContain('Table not found');
    fixture.componentInstance.submit();
    expect(ref.close).not.toHaveBeenCalled();
  }));

  it('cancels', () => {
    (Array.from(el.querySelectorAll('button')).find((b) => b.textContent!.trim() === 'Cancel') as HTMLButtonElement).click();
    expect(ref.close).toHaveBeenCalledWith();
  });
});
