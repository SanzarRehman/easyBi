import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { WritableSignal } from '@angular/core';
import { ComponentFixture, TestBed, fakeAsync, flush } from '@angular/core/testing';
import { CatalogApi } from '@core/api/catalog-api.service';
import { RelationshipApi } from '@core/api/graph-api.service';
import { ApiError } from '@core/http/api-error';
import { PickedTable } from '@shared/catalog/table-picker.component';
import { of, throwError } from 'rxjs';
import { rel } from '../testing/graph-fixtures';
import { RelationshipDialogComponent, RelationshipDialogData } from './relationship-dialog.component';
import { ReviewNoteDialogComponent } from './review-note-dialog.component';

const COLUMNS: Record<number, string[]> = { 94: ['id_', 'proc_def_id_', 'manager_id'], 78: ['id_', 'key_'] };

describe('RelationshipDialogComponent', () => {
  let fixture: ComponentFixture<RelationshipDialogComponent>;
  let el: HTMLElement;
  let ref: jasmine.SpyObj<DialogRef>;
  let api: jasmine.SpyObj<RelationshipApi>;
  let table: jasmine.Spy;

  function setup(data: RelationshipDialogData): void {
    ref = jasmine.createSpyObj<DialogRef>('DialogRef', ['close']);
    api = jasmine.createSpyObj<RelationshipApi>('RelationshipApi', ['create', 'update']);
    api.create.and.returnValue(of(rel({ id: 70, method: 'HUMAN_DEFINED' })));
    api.update.and.returnValue(of(rel()));
    table = jasmine.createSpy('table').and.callFake((id: number) => of({ columns: (COLUMNS[id] ?? []).map((name) => ({ name })) }));
    TestBed.configureTestingModule({
      providers: [
        { provide: DIALOG_DATA, useValue: data },
        { provide: DialogRef, useValue: ref },
        { provide: RelationshipApi, useValue: api },
        { provide: CatalogApi, useValue: { table, search: () => of({ query: '', tables: [], columns: [] }) } },
      ],
    });
    fixture = TestBed.createComponent(RelationshipDialogComponent);
    el = fixture.nativeElement;
    settle();
  }
  function settle(): void {
    for (let i = 0; i < 3; i++) {
      fixture.detectChanges();
      flush();
    }
  }
  function pick(side: 'source' | 'target', t: PickedTable | null): void {
    (fixture.componentInstance as unknown as Record<string, WritableSignal<PickedTable | null>>)[side].set(t);
    settle();
  }
  function select(id: string, value: string): void {
    const s = el.querySelector<HTMLSelectElement>(id)!;
    s.value = value;
    s.dispatchEvent(new Event('change'));
    settle();
  }
  const submit = () => el.querySelector<HTMLButtonElement>('button[type="submit"]')!;

  it('creates a self-join on different columns with a note', fakeAsync(() => {
    setup({ source: { id: 94, schema: 's', name: 'act_ru_task' } });
    expect(submit().disabled).toBeTrue();
    pick('target', { id: 94, schema: 's', name: 'act_ru_task' });
    select('#rel-s0', 'manager_id');
    select('#rel-t0', 'manager_id');
    expect(el.querySelector('[data-test="rel-dialog-error"]')!.textContent).toContain('cannot join itself');
    expect(submit().disabled).toBeTrue();
    select('#rel-t0', 'id_');
    expect(el.querySelector('[data-test="rel-dialog-error"]')).toBeNull();
    select('#rel-card', 'ONE_TO_ONE');
    const note = el.querySelector<HTMLTextAreaElement>('#rel-note')!;
    note.value = ' manager ';
    note.dispatchEvent(new Event('input'));
    settle();
    submit().click();
    settle();
    expect(api.create).toHaveBeenCalledWith(
      { sourceTableId: 94, sourceColumns: ['manager_id'], targetTableId: 94, targetColumns: ['id_'], cardinality: 'ONE_TO_ONE', note: 'manager' },
      { silent: true },
    );
    expect(ref.close).toHaveBeenCalledWith(jasmine.objectContaining({ id: 70 }));
  }));

  it('adds and removes column pairs, flags duplicates and shows server errors inline', fakeAsync(() => {
    setup({});
    pick('source', { id: 94, schema: 's', name: 'act_ru_task' });
    pick('target', { id: 78, schema: 's', name: 'act_re_procdef' });
    select('#rel-s0', 'proc_def_id_');
    select('#rel-t0', 'id_');
    (Array.from(el.querySelectorAll<HTMLButtonElement>('button')).find((b) => b.textContent!.includes('Add column pair')))!.click();
    settle();
    select('#rel-s1', 'proc_def_id_');
    select('#rel-t1', 'id_');
    expect(el.querySelector('[data-test="rel-dialog-error"]')!.textContent).toContain('listed twice');
    el.querySelector<HTMLButtonElement>('[aria-label="Remove column pair 2"]')!.click();
    settle();
    expect(el.querySelector('#rel-s1')).toBeNull();
    api.create.and.returnValue(throwError(() => new ApiError(409, 'This relationship already exists')));
    submit().click();
    settle();
    expect(el.querySelector('[data-test="rel-dialog-server-error"]')!.textContent).toContain('already exists');
    expect(ref.close).not.toHaveBeenCalled();
  }));

  it('reports columns that cannot be read', fakeAsync(() => {
    setup({});
    table.and.returnValue(throwError(() => new ApiError(404, 'Not found.')));
    pick('source', { id: 5, schema: 's', name: 'gone' });
    expect(el.textContent).toContain('Could not read the columns of gone');
  }));

  it('edits the columns and cardinality of an inferred relationship', fakeAsync(() => {
    setup({ relationship: rel() });
    expect(el.querySelector('#rel-source')!.textContent).toContain('s.act_ru_task');
    expect(el.querySelector<HTMLSelectElement>('#rel-s0')!.value).toBe('proc_def_id_');
    select('#rel-t0', 'key_');
    submit().click();
    settle();
    expect(api.update).toHaveBeenCalledWith(48, { sourceColumns: ['proc_def_id_'], targetColumns: ['key_'], cardinality: 'MANY_TO_ONE' }, { silent: true });
    expect(ref.close).toHaveBeenCalled();
  }));

  it('only changes the cardinality of a declared key', fakeAsync(() => {
    setup({ relationship: rel({ method: 'DATABASE_CONSTRAINT', state: 'VERIFIED' }) });
    expect(el.textContent).toContain('only the cardinality can change');
    expect(el.querySelector<HTMLFieldSetElement>('fieldset')!.disabled).toBeTrue();
    select('#rel-card', 'ONE_TO_ONE');
    submit().click();
    settle();
    expect(api.update).toHaveBeenCalledWith(48, { cardinality: 'ONE_TO_ONE' }, { silent: true });
  }));
});

describe('ReviewNoteDialogComponent', () => {
  it('closes with the trimmed note, or undefined on cancel', () => {
    const ref = jasmine.createSpyObj<DialogRef>('DialogRef', ['close']);
    TestBed.configureTestingModule({
      providers: [
        { provide: DIALOG_DATA, useValue: { title: 'Reject?', message: 'Sure?', confirmLabel: 'Reject', danger: true } },
        { provide: DialogRef, useValue: ref },
      ],
    });
    const fixture = TestBed.createComponent(ReviewNoteDialogComponent);
    fixture.detectChanges();
    const el: HTMLElement = fixture.nativeElement;
    expect(el.textContent).toContain('Reject?');
    const box = el.querySelector<HTMLTextAreaElement>('textarea')!;
    box.value = ' no ';
    box.dispatchEvent(new Event('input'));
    el.querySelector<HTMLButtonElement>('button[type="submit"]')!.click();
    expect(ref.close).toHaveBeenCalledWith('no');
    el.querySelector<HTMLButtonElement>('button[type="button"]')!.click();
    expect(ref.close).toHaveBeenCalledWith(undefined);
  });
});
