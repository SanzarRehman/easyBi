import { WritableSignal } from '@angular/core';
import { ComponentFixture, TestBed, fakeAsync, flush } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { CatalogApi } from '@core/api/catalog-api.service';
import { GraphApi } from '@core/api/graph-api.service';
import { Role } from '@core/api/models';
import { AuthService } from '@core/auth/auth.service';
import { ApiError } from '@core/http/api-error';
import { shellAuth } from '@layout/testing/shell-fakes';
import { PickedTable } from '@shared/catalog/table-picker.component';
import { of, throwError } from 'rxjs';
import { hop, joinResult } from '../testing/graph-fixtures';
import { JoinPathComponent } from './join-path.component';

describe('JoinPathComponent', () => {
  let fixture: ComponentFixture<JoinPathComponent>;
  let el: HTMLElement;
  let joinPath: jasmine.Spy;
  let table: jasmine.Spy;

  function setup(roles: Role[] = ['ANALYST'], inputs: Record<string, unknown> = {}): void {
    joinPath = jasmine.createSpy('joinPath').and.returnValue(of(joinResult()));
    table = jasmine.createSpy('table').and.callFake((id: number) => of({ table: { id, schema: 's', name: `t${id}` } }));
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: GraphApi, useValue: { joinPath } },
        { provide: CatalogApi, useValue: { table, search: () => of({ query: '', tables: [], columns: [] }) } },
        { provide: AuthService, useValue: shellAuth(roles) },
      ],
    });
    fixture = TestBed.createComponent(JoinPathComponent);
    for (const [k, v] of Object.entries(inputs)) fixture.componentRef.setInput(k, v);
    el = fixture.nativeElement;
    settle();
  }
  function settle(): void {
    for (let i = 0; i < 3; i++) {
      fixture.detectChanges();
      flush();
    }
  }
  function pick(side: 'from' | 'to', t: PickedTable): void {
    (fixture.componentInstance as unknown as Record<string, WritableSignal<PickedTable | null>>)[side].set(t);
    settle();
  }
  const find = () => {
    el.querySelector<HTMLButtonElement>('[data-test="jp-find"]')!.click();
    settle();
  };

  it('shows the hops as a chain with columns, cardinality and verified marks', fakeAsync(() => {
    setup();
    expect(el.querySelector<HTMLButtonElement>('[data-test="jp-find"]')!.disabled).toBeTrue();
    pick('from', { id: 9, schema: 's', name: 'appdef' });
    pick('to', { id: 11, schema: 's', name: 'resource' });
    find();
    expect(joinPath).toHaveBeenCalledWith(9, 11, false);
    const result = el.querySelector('[data-test="jp-result"]')!;
    expect(result.textContent).toContain('2 joins');
    expect(result.textContent).toContain('All verified');
    expect(result.querySelectorAll('li.table').length).toBe(3);
    expect(result.querySelector('[data-test="hop-0"]')!.textContent).toContain('deployment_id_ = id_');
    expect(result.querySelector('[data-test="hop-1"]')!.textContent).toContain('1:N');
    expect(result.querySelector('a[href="/catalog/tables/10"]')).not.toBeNull();
    expect(el.querySelector('[data-test="jp-ambiguous"]')).toBeNull();
    expect(el.querySelector('[data-test="jp-source"]')).toBeNull();
  }));

  it('includes pending relationships, marks unverified hops, lists alternatives and the fallback source', fakeAsync(() => {
    setup();
    const pendingHop = hop({ verified: false, state: 'PENDING_REVIEW', method: 'NAME_INFERENCE', confidence: 0.75 });
    joinPath.and.returnValue(
      of(joinResult({ path: { hops: [pendingHop], verified: false }, ambiguous: true, alternatives: [{ hops: [hop({ toTable: 's.other' })], verified: true }], includesPending: true, source: 'POSTGRES' })),
    );
    pick('from', { id: 9, schema: 's', name: 'appdef' });
    pick('to', { id: 10, schema: 's', name: 'deployment' });
    el.querySelector<HTMLInputElement>('[data-test="jp-pending"]')!.click();
    find();
    expect(joinPath).toHaveBeenCalledWith(9, 10, true);
    expect(el.textContent).toContain('Uses unverified relationships');
    expect(el.querySelector('[data-test="hop-0"]')!.textContent).toContain('Pending review');
    expect(el.querySelector('[data-test="jp-ambiguous"]')).not.toBeNull();
    expect(el.textContent).toContain('s.other');
    expect(el.querySelector('[data-test="jp-source"]')).not.toBeNull();
  }));

  it('offers pending relationships and the relationships page when nothing is found', fakeAsync(() => {
    setup(['DATA_STEWARD']);
    joinPath.and.returnValue(of(joinResult({ found: false, path: null })));
    pick('from', { id: 9, schema: 's', name: 'appdef' });
    pick('to', { id: 1, schema: 's', name: 'actor' });
    find();
    expect(el.querySelector('[data-test="jp-none"]')!.textContent).toContain('No join path');
    expect(el.querySelector('a[href*="/catalog/relationships"]')).not.toBeNull();
    joinPath.and.returnValue(of(joinResult({ found: false, path: null, includesPending: true })));
    Array.from(el.querySelectorAll<HTMLButtonElement>('button')).find((b) => b.textContent!.includes('Include pending'))!.click();
    settle();
    expect(joinPath).toHaveBeenCalledWith(9, 1, true);
    expect(el.textContent).toContain('Not even through pending relationships');
  }));

  it('explains the same table twice, missing tables and other errors', fakeAsync(() => {
    setup(['ANALYST'], { fromId: 9, toId: 9 });
    expect(table).toHaveBeenCalledWith(9);
    find();
    expect(joinPath).not.toHaveBeenCalled();
    expect(el.querySelector('[data-test="jp-error"]')!.textContent).toContain('two different tables');
    pick('to', { id: 2, schema: 's', name: 'b' });
    joinPath.and.returnValue(throwError(() => new ApiError(404, 'Not found.')));
    find();
    expect(el.textContent).toContain('no longer in the catalog');
    joinPath.and.returnValue(throwError(() => new ApiError(500, 'Boom')));
    find();
    expect(el.querySelector('[data-test="jp-error"]')!.textContent).toContain('Boom');
  }));

  it('ignores preset tables that cannot be read', fakeAsync(() => {
    setup(['ANALYST']);
    TestBed.resetTestingModule();
    setup(['ANALYST'], { fromId: 3 });
    table.and.returnValue(throwError(() => new ApiError(404, 'x')));
    fixture.componentRef.setInput('fromId', 4);
    settle();
    expect(el.querySelector<HTMLButtonElement>('[data-test="jp-find"]')!.disabled).toBeTrue();
  }));
});
