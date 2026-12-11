import { ComponentFixture, TestBed, fakeAsync, tick } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { CatalogApi } from '@core/api/catalog-api.service';
import { SearchResult } from '@core/api/models';
import { of } from 'rxjs';
import { GlobalSearchComponent } from './global-search.component';

describe('GlobalSearchComponent', () => {
  let fixture: ComponentFixture<GlobalSearchComponent>;
  let router: Router;
  const result: SearchResult = {
    query: 'branch',
    tables: [{ id: 21, schema: 's', name: 'calendar', objectType: 'TABLE', description: null, rowEstimate: null, columnCount: 9, score: 1 }],
    columns: [{ id: 5, name: 'branch', dataType: 'text', tableId: 21, schema: 's', table: 'calendar' }],
  };

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideRouter([]), { provide: CatalogApi, useValue: { search: () => of(result) } }],
    });
    router = TestBed.inject(Router);
    spyOn(router, 'navigate').and.resolveTo(true);
    fixture = TestBed.createComponent(GlobalSearchComponent);
    fixture.detectChanges();
  });

  const input = () => fixture.nativeElement.querySelector('input') as HTMLInputElement;
  const key = (k: string) => {
    input().dispatchEvent(new KeyboardEvent('keydown', { key: k }));
    fixture.detectChanges();
  };

  function type(text: string): void {
    input().value = text;
    input().dispatchEvent(new Event('input'));
    tick(250);
    fixture.detectChanges();
  }

  it('suggests tables and columns, then "see all"', fakeAsync(() => {
    type('branch');
    const options = Array.from(fixture.nativeElement.querySelectorAll('[role="option"]')).map((o) => (o as HTMLElement).textContent!.trim());
    expect(options.length).toBe(3);
    expect(options[0]).toContain('calendar');
    expect(options[1]).toContain('branch');
    expect(options[2]).toContain('See all results');
  }));

  it('Enter without a highlighted suggestion opens the full results', fakeAsync(() => {
    type('branch');
    key('Enter');
    expect(router.navigate).toHaveBeenCalledWith(['/catalog/search'], { queryParams: { q: 'branch' } });
  }));

  it('arrow keys pick a suggestion; a column opens its table at that column', fakeAsync(() => {
    type('branch');
    key('ArrowDown');
    key('ArrowDown');
    key('Enter');
    expect(router.navigate).toHaveBeenCalledWith(['/catalog/tables', '21'], { queryParams: { tab: 'columns', column: 'branch' } });
    expect(input().value).toBe('');
  }));

  it('"/" focuses the search box, but not while typing elsewhere', () => {
    document.dispatchEvent(new KeyboardEvent('keydown', { key: '/' }));
    expect(document.activeElement).toBe(input());
    input().blur();
    const other = document.createElement('input');
    document.body.appendChild(other);
    other.focus();
    other.dispatchEvent(new KeyboardEvent('keydown', { key: '/', bubbles: true }));
    expect(document.activeElement).toBe(other);
    other.remove();
  });

  it('Escape closes the suggestions', fakeAsync(() => {
    type('branch');
    key('Escape');
    expect(fixture.nativeElement.querySelector('[role="listbox"]')).toBeNull();
  }));

  it('Cmd+K or Ctrl+K focuses the search box, even while typing elsewhere', () => {
    const other = document.createElement('input');
    document.body.appendChild(other);
    other.focus();
    const event = new KeyboardEvent('keydown', { key: 'k', metaKey: true, bubbles: true, cancelable: true });
    other.dispatchEvent(event);
    expect(event.defaultPrevented).toBeTrue();
    expect(document.activeElement).toBe(input());
    other.focus();
    document.dispatchEvent(new KeyboardEvent('keydown', { key: 'K', ctrlKey: true }));
    expect(document.activeElement).toBe(input());
    other.focus();
    document.dispatchEvent(new KeyboardEvent('keydown', { key: 'k', ctrlKey: true, altKey: true }));
    expect(document.activeElement).toBe(other);
    other.remove();
  });
});
