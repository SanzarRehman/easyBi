import { ComponentFixture, TestBed, fakeAsync, flush, tick } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { CatalogApi } from '@core/api/catalog-api.service';
import { GlossaryApi } from '@core/api/glossary-api.service';
import { TermOntology, TermRelation, TermRule } from '@core/api/glossary-models';
import { SearchResult } from '@core/api/models';
import { ApiError } from '@core/http/api-error';
import { ToastService } from '@core/notify/toast.service';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { of, throwError } from 'rxjs';
import { page, summary } from '../testing/glossary-fixtures';
import { relationPhrase } from './ontology-meta';
import { TermOntologyComponent } from './term-ontology.component';

function rule(patch: Partial<TermRule> = {}): TermRule {
  return { termId: 7, kind: 'METRIC', tableId: 3, table: 'sales.sales_order', expression: 'SUM([total_amount])', filter: "[status] = 'COMPLETED'", unit: 'USD', updatedBy: 'sam', updatedAt: '2026-12-10T10:00:00Z', ...patch };
}

function relation(patch: Partial<TermRelation> = {}): TermRelation {
  return { id: 1, relation: 'HAS', direction: 'OUT', termId: 9, termKey: 'order_line', termName: 'Order line', termStatus: 'APPROVED', ...patch };
}

describe('TermOntologyComponent', () => {
  let fixture: ComponentFixture<TermOntologyComponent>;
  let el: HTMLElement;
  let api: jasmine.SpyObj<GlossaryApi>;
  let catalog: jasmine.SpyObj<CatalogApi>;
  let dialogs: jasmine.SpyObj<DialogService>;
  let toast: jasmine.SpyObj<ToastService>;

  beforeEach(() => {
    api = jasmine.createSpyObj<GlossaryApi>('GlossaryApi', ['ontology', 'saveRule', 'deleteRule', 'checkRule', 'relate', 'unrelate', 'terms']);
    catalog = jasmine.createSpyObj<CatalogApi>('CatalogApi', ['search']);
    dialogs = jasmine.createSpyObj<DialogService>('DialogService', ['confirm']);
    toast = jasmine.createSpyObj<ToastService>('ToastService', ['success', 'error']);
  });

  function render(ontology: TermOntology | Error, canEdit = true): void {
    api.ontology.and.returnValue(ontology instanceof Error ? throwError(() => ontology) : of(ontology));
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: GlossaryApi, useValue: api },
        { provide: CatalogApi, useValue: catalog },
        { provide: DialogService, useValue: dialogs },
        { provide: ToastService, useValue: toast },
      ],
    });
    fixture = TestBed.createComponent(TermOntologyComponent);
    fixture.componentRef.setInput('termId', 7);
    fixture.componentRef.setInput('termName', 'Revenue');
    fixture.componentRef.setInput('canEdit', canEdit);
    settle();
    el = fixture.nativeElement;
  }
  function settle(): void {
    for (let i = 0; i < 3; i++) {
      fixture.detectChanges();
      flush();
    }
  }
  const q = <T extends Element = HTMLElement>(sel: string) => el.querySelector(sel) as T | null;
  const qa = (sel: string) => Array.from(el.querySelectorAll<HTMLElement>(sel));
  function type(sel: string, value: string): void {
    const input = q<HTMLInputElement>(sel)!;
    input.value = value;
    input.dispatchEvent(new Event('input'));
  }

  it('shows a saved metric and its relations to readers, without edit controls', fakeAsync(() => {
    render({ termId: 7, rule: rule(), relations: [relation(), relation({ id: 2, relation: 'MEASURES', direction: 'IN', termId: 11, termName: 'Sales KPI', termStatus: 'DRAFT' })] }, false);
    const text = q('[data-test="rule"]')!.textContent!;
    expect(text).toContain('Metric');
    expect(text).toContain('sales.sales_order');
    expect(text).toContain('SUM([total_amount])');
    expect(text).toContain("[status] = 'COMPLETED'");
    expect(text).toContain('USD');
    const rows = qa('[data-test="relation"]').map((r) => r.textContent!.replace(/\s+/g, ' ').trim());
    expect(rows[0]).toContain('Revenue has Order line');
    expect(rows[1]).toContain('Sales KPI measures Revenue');
    expect(rows[1]).toContain('draft');
    expect(q('[data-test="edit-rule"]')).toBeNull();
    expect(q('[data-test="relate-form"]')).toBeNull();
  }));

  it('explains an empty meaning and shows load errors', fakeAsync(() => {
    render({ termId: 7, rule: null, relations: [] }, false);
    expect(q('[data-test="no-rule"]')!.textContent).toContain('name, synonyms and mappings only');
    expect(q('[data-test="no-relations"]')).not.toBeNull();
    TestBed.resetTestingModule();
    render(new ApiError(500, 'boom', null));
    expect(el.textContent).toContain('Could not load the meaning');
  }));

  it('sets a metric: picks a table, checks the formula and saves', fakeAsync(() => {
    render({ termId: 7, rule: null, relations: [] });
    q<HTMLButtonElement>('[data-test="edit-rule"]')!.click();
    settle();
    expect(q('[data-test="expression"]')).toBeNull();
    q<HTMLInputElement>('[data-kind="METRIC"]')!.dispatchEvent(new Event('change'));
    settle();
    catalog.search.and.returnValue(of({ tables: [{ id: 3, schema: 'sales', name: 'sales_order', columnCount: 5 }], columns: [] } as unknown as SearchResult));
    type('[data-test="table-search"]', 's');
    tick(300);
    expect(catalog.search).not.toHaveBeenCalled();
    type('[data-test="table-search"]', 'sales');
    tick(300);
    settle();
    q<HTMLButtonElement>('[data-test="table-option"]')!.click();
    settle();
    expect(q('[data-test="chosen-table"]')!.textContent).toContain('sales.sales_order');
    type('[data-test="expression"]', ' SUM([total_amount]) ');
    type('[data-test="filter"]', '');
    type('[data-test="unit"]', 'USD');
    api.checkRule.and.returnValue(of({ ok: true, message: 'An aggregate giving number', type: 'NUMBER' }));
    q<HTMLButtonElement>('[data-test="check-rule"]')!.click();
    settle();
    const request = { kind: 'METRIC' as const, tableId: 3, expression: 'SUM([total_amount])', filter: null, unit: 'USD' };
    expect(api.checkRule).toHaveBeenCalledWith(request);
    expect(q('[data-test="check"]')!.classList).toContain('is-ok');
    api.saveRule.and.returnValue(of(rule({ filter: null })));
    q<HTMLButtonElement>('[data-test="save-rule"]')!.click();
    settle();
    expect(api.saveRule).toHaveBeenCalledWith(7, request, { silent: true });
    expect(toast.success).toHaveBeenCalled();
    expect(q('[data-test="rule-form"]')).toBeNull();
    expect(q('[data-test="rule"]')!.textContent).toContain('SUM([total_amount])');
  }));

  it('shows check failures and save errors inline', fakeAsync(() => {
    render({ termId: 7, rule: rule({ kind: 'FILTER', expression: '[x]', filter: null, unit: null }), relations: [] });
    q<HTMLButtonElement>('[data-test="edit-rule"]')!.click();
    settle();
    expect(q('[data-test="filter"]')).toBeNull();
    api.checkRule.and.returnValue(of({ ok: false, message: 'The filter must be a condition on each row', type: null }));
    q<HTMLButtonElement>('[data-test="check-rule"]')!.click();
    settle();
    expect(q('[data-test="check"]')!.classList).toContain('is-bad');
    api.checkRule.and.returnValue(throwError(() => new ApiError(500, 'Server down', null)));
    q<HTMLButtonElement>('[data-test="check-rule"]')!.click();
    settle();
    expect(q('[data-test="check"]')!.textContent).toContain('Server down');
    api.saveRule.and.returnValue(throwError(() => new ApiError(400, 'Choose the table', null)));
    q<HTMLButtonElement>('[data-test="save-rule"]')!.click();
    settle();
    expect(q('[data-test="rule-error"]')!.textContent).toContain('Choose the table');
    expect(q('[data-test="rule-form"]')).not.toBeNull();
  }));

  it('a concept sends no formula, and the table can be cleared or the edit cancelled', fakeAsync(() => {
    render({ termId: 7, rule: rule({ kind: 'CONCEPT', expression: null, filter: null, unit: null }), relations: [] });
    q<HTMLButtonElement>('[data-test="edit-rule"]')!.click();
    settle();
    expect(q('[data-test="check-rule"]')).toBeNull();
    q<HTMLButtonElement>('[data-test="chosen-table"] button')!.click();
    settle();
    expect(q('[data-test="table-search"]')).not.toBeNull();
    api.saveRule.and.returnValue(of(rule({ kind: 'CONCEPT', tableId: null, table: null, expression: null, filter: null, unit: null })));
    q<HTMLButtonElement>('[data-test="save-rule"]')!.click();
    settle();
    expect(api.saveRule).toHaveBeenCalledWith(7, { kind: 'CONCEPT', tableId: null, expression: null, filter: null, unit: null }, { silent: true });
    expect(q('[data-test="rule"]')!.textContent).toContain('—');
    q<HTMLButtonElement>('[data-test="edit-rule"]')!.click();
    settle();
    el.querySelectorAll<HTMLButtonElement>('.form-actions button')[1].click();
    settle();
    expect(q('[data-test="rule-form"]')).toBeNull();
  }));

  it('removes the rule after confirming', fakeAsync(() => {
    render({ termId: 7, rule: rule(), relations: [] });
    q<HTMLButtonElement>('[data-test="edit-rule"]')!.click();
    settle();
    dialogs.confirm.and.resolveTo(false);
    q<HTMLButtonElement>('[data-test="remove-rule"]')!.click();
    settle();
    expect(api.deleteRule).not.toHaveBeenCalled();
    dialogs.confirm.and.resolveTo(true);
    api.deleteRule.and.returnValue(throwError(() => new ApiError(404, 'gone', null)));
    q<HTMLButtonElement>('[data-test="remove-rule"]')!.click();
    settle();
    expect(q('[data-test="rule-form"]')).not.toBeNull();
    api.deleteRule.and.returnValue(of(undefined));
    q<HTMLButtonElement>('[data-test="remove-rule"]')!.click();
    settle();
    expect(api.deleteRule).toHaveBeenCalledWith(7);
    expect(q('[data-test="no-rule"]')).not.toBeNull();
  }));

  it('relates the term to another one and removes relations', fakeAsync(() => {
    render({ termId: 7, rule: null, relations: [] });
    expect(q<HTMLButtonElement>('[data-test="add-relation"]')!.disabled).toBeTrue();
    const select = q<HTMLSelectElement>('#relation-kind')!;
    select.value = 'PART_OF';
    select.dispatchEvent(new Event('change'));
    api.terms.and.returnValue(of(page([summary({ id: 7, name: 'Revenue' }), summary({ id: 12, name: 'Order', key: 'order' })])));
    type('[data-test="term-search"]', 'or');
    tick(300);
    settle();
    expect(api.terms).toHaveBeenCalledWith({ q: 'or', size: 10 });
    const options = qa('[data-test="term-option"]');
    expect(options.length).withContext('the term itself is not offered').toBe(1);
    options[0].click();
    settle();
    expect(q('[data-test="chosen-term"]')!.textContent).toContain('Order');
    api.relate.and.returnValue(throwError(() => new ApiError(409, 'exists', null)));
    q<HTMLButtonElement>('[data-test="add-relation"]')!.click();
    settle();
    expect(qa('[data-test="relation"]').length).toBe(0);
    api.relate.and.returnValue(of(relation({ id: 5, relation: 'PART_OF', termId: 12, termName: 'Order' })));
    q<HTMLButtonElement>('[data-test="add-relation"]')!.click();
    settle();
    expect(api.relate).toHaveBeenCalledWith(7, 12, 'PART_OF');
    expect(qa('[data-test="relation"]')[0].textContent).toContain('is part of');
    expect(q('[data-test="term-search"]')).not.toBeNull();

    api.unrelate.and.returnValue(throwError(() => new ApiError(404, 'gone', null)));
    q<HTMLButtonElement>('[data-test="relation"] button')!.click();
    settle();
    expect(qa('[data-test="relation"]').length).toBe(1);
    api.unrelate.and.returnValue(of(undefined));
    q<HTMLButtonElement>('[data-test="relation"] button')!.click();
    settle();
    expect(api.unrelate).toHaveBeenCalledWith(5);
    expect(q('[data-test="no-relations"]')).not.toBeNull();
  }));

  it('term search ignores short queries and failures', fakeAsync(() => {
    render({ termId: 7, rule: null, relations: [] });
    type('[data-test="term-search"]', 'o');
    tick(300);
    expect(api.terms).not.toHaveBeenCalled();
    api.terms.and.returnValue(throwError(() => new Error('x')));
    type('[data-test="term-search"]', 'order');
    tick(300);
    settle();
    expect(qa('[data-test="term-option"]').length).toBe(0);
    catalog.search.and.returnValue(throwError(() => new Error('x')));
    q<HTMLButtonElement>('[data-test="edit-rule"]')!.click();
    settle();
    type('[data-test="table-search"]', 'sales');
    tick(300);
    settle();
    expect(qa('[data-test="table-option"]').length).toBe(0);
  }));

  it('phrases relations from either side', () => {
    expect(relationPhrase(relation(), 'Order')).toEqual({ from: 'Order', verb: 'has', to: 'Order line' });
    expect(relationPhrase(relation({ direction: 'IN', relation: 'IS_A', termName: 'Invoice' }), 'Document')).toEqual({ from: 'Invoice', verb: 'is a kind of', to: 'Document' });
  });
});
