import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { RelationshipItem } from '@core/api/graph-models';
import { KnowledgeApi } from '@core/api/knowledge-api.service';
import { ApiError } from '@core/http/api-error';
import { ToastService } from '@core/notify/toast.service';
import { of, throwError } from 'rxjs';
import { JOIN_EXAMPLES, TypedJoinPanelComponent } from './typed-join-panel.component';

function rel(sourceColumns: string[], targetColumns: string[]): RelationshipItem {
  const end = (table: string, columns: string[]) => ({ tableId: 1, canonicalId: 'x', schema: 'bpa', table, columns, active: true });
  return {
    id: 9,
    key: 'k',
    connectionKey: 'c',
    source: end('orders', sourceColumns),
    target: end('customer', targetColumns),
    cardinality: 'MANY_TO_ONE',
    method: 'HUMAN_DEFINED',
    confidence: 1,
    state: 'VERIFIED',
    evidence: null,
    constraintName: null,
    note: null,
    reviewedBy: null,
    reviewedAt: null,
    createdBy: 'u',
    createdAt: '',
    updatedAt: '',
  } as RelationshipItem;
}

describe('TypedJoinPanelComponent', () => {
  let fixture: ComponentFixture<TypedJoinPanelComponent>;
  let el: HTMLElement;
  let api: jasmine.SpyObj<KnowledgeApi>;
  let toast: jasmine.SpyObj<ToastService>;

  beforeEach(() => {
    api = jasmine.createSpyObj<KnowledgeApi>('KnowledgeApi', ['typeJoin', 'joinChecks', 'joinAmbiguities', 'joinPreferences']);
    api.joinChecks.and.returnValue(of([]));
    api.joinAmbiguities.and.returnValue(of([]));
    api.joinPreferences.and.returnValue(of([]));
    toast = jasmine.createSpyObj<ToastService>('ToastService', ['success']);
    TestBed.configureTestingModule({ providers: [provideRouter([]), { provide: KnowledgeApi, useValue: api }, { provide: ToastService, useValue: toast }] });
    fixture = TestBed.createComponent(TypedJoinPanelComponent);
    fixture.componentRef.setInput('schemaId', 1);
    fixture.componentRef.setInput('schemaName', 'bpa');
    fixture.detectChanges();
    el = fixture.nativeElement;
  });

  const input = (id: string) => el.querySelector<HTMLInputElement>(id)!;
  const save = () => el.querySelector<HTMLButtonElement>('button[type="submit"]')!;

  function type(id: string, value: string): void {
    input(id).value = value;
    input(id).dispatchEvent(new Event('input'));
    fixture.detectChanges();
  }

  it('saves a typed join and lists it as verified', () => {
    expect(el.textContent).toContain('bpa');
    expect(save().disabled).toBeTrue();
    type('#join-text', ' orders.customer_id = customer.id ');
    type('#join-note', ' From the model ');
    api.typeJoin.and.returnValue(of(rel(['customer_id'], ['id'])));
    let changed = 0;
    fixture.componentInstance.changed.subscribe(() => changed++);
    save().click();
    fixture.detectChanges();
    expect(api.typeJoin).toHaveBeenCalledWith({ schemaId: 1, text: 'orders.customer_id = customer.id', note: 'From the model' });
    expect(toast.success).toHaveBeenCalledWith('Join saved: bpa.orders.customer_id = bpa.customer.id.');
    expect(el.querySelector('[data-test="saved-joins"]')!.textContent).toContain('verified');
    expect(input('#join-text').value).toBe('');
    expect(changed).toBe(1);
  });

  it('labels joins on several columns', () => {
    type('#join-text', 'x');
    api.typeJoin.and.returnValue(of(rel(['a', 'b'], ['c', 'd'])));
    save().click();
    fixture.detectChanges();
    expect(el.querySelector('[data-test="saved-joins"]')!.textContent).toContain('bpa.orders.(a, b) = bpa.customer.(c, d)');
  });

  it('shows the parser message next to the box, and clears it on typing', () => {
    type('#join-text', 'orders');
    api.typeJoin.and.returnValue(throwError(() => new ApiError(400, 'Write the join as table.column = table.column')));
    save().click();
    fixture.detectChanges();
    expect(el.querySelector('[role="alert"]')!.textContent).toContain('Write the join as');
    expect(input('#join-text').getAttribute('aria-invalid')).toBe('true');
    type('#join-text', 'orders.');
    expect(el.querySelector('[role="alert"]')).toBeNull();
  });

  it('fills an example, and explains schemas when none is chosen', () => {
    Array.from(el.querySelectorAll<HTMLButtonElement>('button')).find((b) => b.textContent!.trim() === JOIN_EXAMPLES[1])!.click();
    fixture.detectChanges();
    expect(input('#join-text').value).toBe(JOIN_EXAMPLES[1]);
    fixture.componentRef.setInput('schemaName', null);
    fixture.detectChanges();
    expect(el.textContent).toContain('write the schema too');
  });
});
