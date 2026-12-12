import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { KnowledgeApi } from '@core/api/knowledge-api.service';
import { KnowledgeChange } from '@core/api/knowledge-models';
import { of, throwError } from 'rxjs';
import { ChangesPanelComponent, changeHeadline, columnDelta } from './changes-panel.component';
import { knowledgeChange } from './knowledge-fixtures';
import { SchemaPrepareService } from './schema-prepare.service';

describe('changes helpers', () => {
  it('words the counts and column changes', () => {
    expect(changeHeadline({ newTables: 2, changedTables: 1, removedTables: 0 })).toBe('2 new tables, 1 changed table');
    expect(changeHeadline({ newTables: 0, changedTables: 0, removedTables: 3 })).toBe('3 removed tables');
    expect(changeHeadline({ newTables: 0, changedTables: 0, removedTables: 0 })).toBe('No change');
    expect(columnDelta({ id: 1, name: 't', addedColumns: ['a'], removedColumns: ['b', 'c'] })).toBe('+a −b −c');
    expect(columnDelta({ id: 1, name: 't' })).toBe('');
  });
});

describe('ChangesPanelComponent', () => {
  let fixture: ComponentFixture<ChangesPanelComponent>;
  let el: HTMLElement;
  let api: jasmine.SpyObj<KnowledgeApi>;
  let preparer: jasmine.SpyObj<SchemaPrepareService>;
  let emitted: number;

  async function settle(): Promise<void> {
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  async function setup(changes: KnowledgeChange[], canPrepare = true): Promise<void> {
    api = jasmine.createSpyObj<KnowledgeApi>('KnowledgeApi', ['changes', 'markChangeHandled']);
    api.changes.and.returnValue(of(changes));
    preparer = jasmine.createSpyObj<SchemaPrepareService>('SchemaPrepareService', ['prepare']);
    TestBed.configureTestingModule({
      providers: [provideRouter([]), { provide: KnowledgeApi, useValue: api }, { provide: SchemaPrepareService, useValue: preparer }],
    });
    fixture = TestBed.createComponent(ChangesPanelComponent);
    fixture.componentRef.setInput('schemaId', 3);
    fixture.componentRef.setInput('canPrepare', canPrepare);
    emitted = 0;
    fixture.componentInstance.changed.subscribe(() => emitted++);
    await settle();
    el = fixture.nativeElement;
  }

  const button = (test: string) => el.querySelector<HTMLButtonElement>(`[data-test="${test}"]`)!;

  it('lists the open changes of the schema with what changed', async () => {
    await setup([knowledgeChange()]);
    expect(api.changes).toHaveBeenCalledWith(3, 'OPEN');
    const card = el.querySelector('[data-test="change"]')!;
    expect(card.textContent).toContain('sales: 1 new table, 1 changed table, 1 removed table');
    expect(card.querySelector('[data-test="new-tables"]')!.textContent).toContain('refund');
    expect(card.querySelector('[data-test="changed-tables"]')!.textContent).toContain('+region −old_code');
    expect(card.querySelector('[data-test="removed-tables"]')!.textContent).toContain('old_bill');
    expect(card.querySelector('[data-test="affected-terms"] a')!.getAttribute('href')).toBe('/glossary/terms/5');
    expect(card.querySelector('[data-test="prepared"]')).toBeNull();
  });

  it('says how many more there are, marks returning tables and shows preparation', async () => {
    await setup([
      knowledgeChange({
        newTables: 3,
        changedTables: 2,
        removedTables: 4,
        details: {
          newTables: [{ id: 1, name: 'a', returned: true }],
          changedTables: [{ id: 2, name: 'b', addedColumns: ['x'] }],
          removedTables: [{ id: 3, name: 'c' }],
        },
        preparedBy: 'bi.admin',
        preparedAt: '2026-12-12T10:00:00Z',
        descriptionJobId: 9,
        joinCheckId: 4,
      }),
    ]);
    const text = el.textContent!;
    expect(text).toContain('and 2 more');
    expect(text).toContain('and 1 more');
    expect(text).toContain('and 3 more');
    expect(text).toContain('back');
    expect(el.querySelector('[data-test="prepared"]')!.textContent).toContain('Description job #9');
    expect(el.querySelector('[data-test="prepared"]')!.textContent).toContain('Join check #4');
  });

  it('shows handled changes without actions, and an empty state', async () => {
    await setup([knowledgeChange({ status: 'HANDLED', handledBy: 'bi.admin', details: null })]);
    expect(el.textContent).toContain('Handled');
    expect(el.querySelector('[data-test="handled"]')).toBeNull();
    api.changes.and.returnValue(of([]));
    const select = el.querySelector<HTMLSelectElement>('[data-test="changes-status"]')!;
    select.value = '';
    select.dispatchEvent(new Event('change'));
    await settle();
    expect(api.changes).toHaveBeenCalledWith(3, null);
    expect(el.querySelector('[data-test="no-changes"]')!.textContent).toContain('No change to show');
    select.value = 'HANDLED';
    select.dispatchEvent(new Event('change'));
    await settle();
    expect(api.changes).toHaveBeenCalledWith(3, 'HANDLED');
  });

  it('says nothing changed when no change is open, and offers a retry on errors', async () => {
    await setup([]);
    expect(el.querySelector('[data-test="no-changes"]')!.textContent).toContain('since the last change was handled');
    api.changes.and.returnValue(throwError(() => new Error('boom')));
    fixture.componentRef.setInput('schemaId', 4);
    await settle();
    expect(el.querySelector('eb-error-state')).not.toBeNull();
  });

  it('prepares the schema (admins) and reloads when something started', async () => {
    await setup([knowledgeChange()]);
    preparer.prepare.and.resolveTo(true);
    button('prepare').click();
    await settle();
    expect(preparer.prepare).toHaveBeenCalledWith(3, 'sales');
    expect(api.changes).toHaveBeenCalledTimes(2);
    expect(emitted).toBe(1);
    preparer.prepare.and.resolveTo(false);
    button('prepare').click();
    await fixture.whenStable();
    expect(emitted).toBe(1);
  });

  it('hides Prepare for stewards and for changes that only removed tables', async () => {
    await setup([knowledgeChange()], false);
    expect(el.querySelector('[data-test="prepare"]')).toBeNull();
    TestBed.resetTestingModule();
    await setup([knowledgeChange({ newTables: 0, changedTables: 0 })]);
    expect(el.querySelector('[data-test="prepare"]')).toBeNull();
  });

  it('marks a change handled', async () => {
    await setup([knowledgeChange()]);
    api.markChangeHandled.and.returnValue(of(knowledgeChange({ status: 'HANDLED' })));
    button('handled').click();
    expect(api.markChangeHandled).toHaveBeenCalledWith(1);
    expect(emitted).toBe(1);
    await settle();
    api.markChangeHandled.and.returnValue(throwError(() => new Error('x')));
    fixture.detectChanges();
    button('handled').click();
    fixture.detectChanges();
    expect(button('handled').disabled).toBeFalse();
  });
});
