import { ComponentFixture, TestBed, fakeAsync, tick } from '@angular/core/testing';
import { KnowledgeApi } from '@core/api/knowledge-api.service';
import { ColumnName } from '@core/api/knowledge-models';
import { ToastService } from '@core/notify/toast.service';
import { of, throwError } from 'rxjs';
import { ColumnNamesPanelComponent, NAMES_PAGE_SIZE } from './column-names-panel.component';

const STATUS: ColumnName = {
  name: 'status',
  columns: 4,
  described: 3,
  reviewed: 1,
  meanings: [
    { description: 'Where the record stands', role: 'CODE', columns: 2 },
    { description: 'State', role: null, columns: 1 },
  ],
};
const TENANT: ColumnName = { name: 'tenant_id', columns: 3, described: 0, reviewed: 0, meanings: [] };

describe('ColumnNamesPanelComponent', () => {
  let fixture: ComponentFixture<ColumnNamesPanelComponent>;
  let el: HTMLElement;
  let api: jasmine.SpyObj<KnowledgeApi>;
  let toast: jasmine.SpyObj<ToastService>;

  const button = (text: string) => Array.from(el.querySelectorAll<HTMLButtonElement>('button')).find((b) => b.textContent!.trim().startsWith(text))!;

  function setup(canApply: boolean, items = [STATUS, TENANT], total = items.length): void {
    api = jasmine.createSpyObj<KnowledgeApi>('KnowledgeApi', ['columnNames', 'applyName']);
    api.columnNames.and.returnValue(of({ items, page: 0, size: NAMES_PAGE_SIZE, total }));
    toast = jasmine.createSpyObj<ToastService>('ToastService', ['success']);
    TestBed.configureTestingModule({ providers: [{ provide: KnowledgeApi, useValue: api }, { provide: ToastService, useValue: toast }] });
    fixture = TestBed.createComponent(ColumnNamesPanelComponent);
    fixture.componentRef.setInput('schemaId', 1);
    fixture.componentRef.setInput('canApply', canApply);
    el = fixture.nativeElement;
  }

  function settle(): void {
    fixture.detectChanges();
    tick();
    fixture.detectChanges();
  }

  function type(selector: string, value: string, event = 'input'): void {
    const field = el.querySelector<HTMLInputElement | HTMLTextAreaElement | HTMLSelectElement>(selector)!;
    field.value = value;
    field.dispatchEvent(new Event(event));
    fixture.detectChanges();
  }

  it('lists shared names with their meanings, and searches', fakeAsync(() => {
    setup(false);
    settle();
    expect(api.columnNames).toHaveBeenCalledWith({ schemaId: 1, q: '', page: 0, size: NAMES_PAGE_SIZE });
    const rows = el.querySelectorAll('[data-test="column-name"]');
    expect(rows.length).toBe(2);
    expect(rows[0].textContent).toContain('Code or category');
    expect(rows[0].textContent).toContain('Where the record stands');
    expect(rows[1].textContent).toContain('None yet');
    expect(el.textContent).not.toContain('Set meaning');
    type('#names-q', ' stat ');
    el.querySelector<HTMLFormElement>('form[role="search"]')!.dispatchEvent(new Event('submit'));
    settle();
    expect(api.columnNames.calls.mostRecent().args[0]).toEqual(jasmine.objectContaining({ q: 'stat' }));
  }));

  it('applies one meaning with a role and codes to every column of a name', fakeAsync(() => {
    setup(true);
    settle();
    button('Set meaning').click();
    fixture.detectChanges();
    const editor = el.querySelector('[data-test="name-editor"]')!;
    expect(editor.querySelector<HTMLTextAreaElement>('#name-desc')!.value).toBe('Where the record stands');
    expect(editor.querySelector<HTMLSelectElement>('#name-role')!.value).toBe('CODE');
    button('State').click();
    fixture.detectChanges();
    expect(el.querySelector<HTMLTextAreaElement>('#name-desc')!.value).toBe('State');
    type('#name-desc', ' Lifecycle state ');
    type('#name-codes', 'open = Not done\nclosed = Done');
    type('#name-role', 'MEASURE', 'change');
    type('#name-unit', ' days ');
    type('#name-role', 'FLAG', 'change');
    el.querySelector<HTMLInputElement>('[data-test="name-editor"] input[type="checkbox"]')!.click();
    api.applyName.and.returnValue(of({ columns: 3 }));
    let changed = 0;
    fixture.componentInstance.changed.subscribe(() => changed++);
    button('Apply to all 4 columns').click();
    settle();
    expect(api.applyName).toHaveBeenCalledWith({
      schemaId: 1,
      name: 'status',
      description: 'Lifecycle state',
      role: 'FLAG',
      unit: null,
      values: [
        { value: 'open', meaning: 'Not done' },
        { value: 'closed', meaning: 'Done' },
      ],
      overwriteReviewed: true,
    });
    expect(toast.success).toHaveBeenCalledWith('status: 3 columns now carry this meaning.');
    expect(changed).toBe(1);
    expect(el.querySelector('[data-test="name-editor"]')).toBeNull();
  }));

  it('keeps each role when none is chosen, and says when nothing changed', fakeAsync(() => {
    setup(true);
    settle();
    const buttons = Array.from(el.querySelectorAll<HTMLButtonElement>('button')).filter((b) => b.textContent!.includes('Set meaning'));
    buttons[1].click();
    fixture.detectChanges();
    const apply = button('Apply to all 3 columns');
    expect(apply.disabled).toBeTrue();
    type('#name-desc', 'The tenant');
    api.applyName.and.returnValue(of({ columns: 0 }));
    apply.click();
    settle();
    expect(api.applyName.calls.mostRecent().args[0]).toEqual(jasmine.objectContaining({ role: null, unit: null, values: null, overwriteReviewed: false }));
    expect(toast.success.calls.mostRecent().args[0]).toContain('nothing changed');
  }));

  it('sends a unit for measures', fakeAsync(() => {
    setup(true);
    settle();
    button('Set meaning').click();
    fixture.detectChanges();
    type('#name-role', 'MEASURE', 'change');
    type('#name-unit', ' days ');
    api.applyName.and.returnValue(of({ columns: 1 }));
    button('Apply to all').click();
    settle();
    expect(api.applyName.calls.mostRecent().args[0]).toEqual(jasmine.objectContaining({ role: 'MEASURE', unit: 'days', values: null }));
    expect(toast.success).toHaveBeenCalledWith('status: 1 column now carries this meaning.');
  }));

  it('closes the editor on cancel and keeps it open when applying fails', fakeAsync(() => {
    setup(true);
    settle();
    button('Set meaning').click();
    fixture.detectChanges();
    button('Cancel').click();
    fixture.detectChanges();
    expect(el.querySelector('[data-test="name-editor"]')).toBeNull();
    button('Set meaning').click();
    fixture.detectChanges();
    api.applyName.and.returnValue(throwError(() => new Error('no')));
    button('Apply to all').click();
    settle();
    expect(el.querySelector('[data-test="name-editor"]')).not.toBeNull();
    expect(button('Apply to all').disabled).toBeFalse();
  }));

  it('pages, and shows empty and error states', fakeAsync(() => {
    setup(false, [STATUS], 70);
    settle();
    expect(el.textContent).toContain('Page 1 of 3');
    button('Next').click();
    settle();
    expect(api.columnNames.calls.mostRecent().args[0]).toEqual(jasmine.objectContaining({ page: 1 }));
    button('Previous').click();
    settle();
    api.columnNames.and.returnValue(of({ items: [], page: 0, size: NAMES_PAGE_SIZE, total: 0 }));
    fixture.componentRef.setInput('schemaId', 2);
    settle();
    expect(el.textContent).toContain('No shared column names');
    api.columnNames.and.returnValue(throwError(() => new Error('down')));
    fixture.componentRef.setInput('schemaId', 3);
    settle();
    expect(el.querySelector('eb-error-state')).not.toBeNull();
  }));
});
