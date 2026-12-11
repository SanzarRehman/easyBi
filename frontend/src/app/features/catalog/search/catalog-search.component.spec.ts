import { ComponentFixture, TestBed, fakeAsync, flush } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { CatalogApi } from '@core/api/catalog-api.service';
import { SearchResult } from '@core/api/models';
import { of } from 'rxjs';
import { CatalogSearchComponent } from './catalog-search.component';

const RESULT: SearchResult = {
  query: 'revenue',
  terms: [{ id: 7, key: 'net_revenue', name: 'Net revenue' }],
  tables: [
    { id: 85, schema: 'sales', name: 'orders', objectType: 'TABLE', description: null, rowEstimate: 10, columnCount: 4, score: 1, matchedTerm: { id: 7, key: 'net_revenue', name: 'Net revenue' } },
    { id: 86, schema: 'sales', name: 'revenue_daily', objectType: 'VIEW', description: 'Daily', rowEstimate: null, columnCount: 2, score: 0.5 },
  ],
  columns: [{ id: 901, name: 'net_amount', dataType: 'numeric', tableId: 85, schema: 'sales', table: 'orders', matchedTerm: { id: 7, key: 'net_revenue', name: 'Net revenue' } }],
};

describe('CatalogSearchComponent', () => {
  let fixture: ComponentFixture<CatalogSearchComponent>;

  function render(result: SearchResult, q = 'revenue'): HTMLElement {
    TestBed.configureTestingModule({ providers: [provideRouter([]), { provide: CatalogApi, useValue: { search: () => of(result) } }] });
    fixture = TestBed.createComponent(CatalogSearchComponent);
    fixture.componentRef.setInput('q', q);
    fixture.detectChanges();
    flush();
    fixture.detectChanges();
    return fixture.nativeElement;
  }

  it('suggests business terms and marks hits found through a term', fakeAsync(() => {
    const el = render(RESULT);
    const term = el.querySelector<HTMLAnchorElement>('[data-test="search-term"]')!;
    expect(term.textContent!.trim()).toBe('Net revenue');
    expect(term.getAttribute('href')).toBe('/glossary/terms/7');
    const via = Array.from(el.querySelectorAll('[data-test="via-term"]')).map((v) => v.textContent!.trim());
    expect(via).toEqual(['via term Net revenue', 'via term Net revenue']);
    expect(el.textContent).toContain('revenue_daily');
  }));

  it('shows no term section when the result has none (older servers)', fakeAsync(() => {
    const el = render({ ...RESULT, terms: undefined, tables: [], columns: [] });
    expect(el.querySelector('[data-test="search-term"]')).toBeNull();
    expect(el.textContent).toContain('Nothing matches');
  }));

  it('asks for two characters first', fakeAsync(() => {
    expect(render(RESULT, 'r').textContent).toContain('Type at least two characters');
  }));
});
