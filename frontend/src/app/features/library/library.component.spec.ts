import { TestBed } from '@angular/core/testing';
import { Router, provideRouter, withComponentInputBinding } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { LibraryApi } from '@core/api/library-api.service';
import { LibraryItem, LibraryQuery, Page } from '@core/api/models';
import { PERSISTENT_STORAGE } from '@core/browser';
import { ApiError } from '@core/http/api-error';
import { ToastService } from '@core/notify/toast.service';
import { Observable, of, throwError } from 'rxjs';
import { MemoryStorage, memoryStorage } from '../../layout/testing/shell-fakes';
import { LibraryComponent, SEARCH_DEBOUNCE_MS } from './library.component';
import { libraryItem, page } from './testing/library-fixtures';

describe('LibraryComponent', () => {
  let harness: RouterTestingHarness;
  let el: HTMLElement;
  let storage: MemoryStorage;
  let list: jasmine.Spy<(q: LibraryQuery) => Observable<Page<LibraryItem>>>;
  let setFavorite: jasmine.Spy;
  let toastError: jasmine.Spy;

  const report = libraryItem('REPORT', 2, 'Tasks', { visualType: 'KPI', lastViewedAt: '2026-01-05T00:00:00Z', description: 'Open tasks' });
  const dashboard = libraryItem('DASHBOARD', 1, 'Revenue', { status: 'DRAFT', published: false, favorite: true });

  interface Options {
    stored?: Record<string, string>;
    respond?: (q: LibraryQuery) => Observable<Page<LibraryItem>>;
    favorite?: () => Observable<void>;
  }

  async function render(url = '/library', options: Options = {}): Promise<void> {
    storage = memoryStorage(options.stored);
    list = jasmine.createSpy('list').and.callFake(options.respond ?? (() => of(page([report, dashboard]))));
    setFavorite = jasmine.createSpy('setFavorite').and.callFake(options.favorite ?? (() => of(undefined)));
    TestBed.configureTestingModule({
      providers: [
        provideRouter([{ path: 'library', component: LibraryComponent }], withComponentInputBinding()),
        { provide: PERSISTENT_STORAGE, useValue: storage },
        { provide: LibraryApi, useValue: { list, setFavorite } },
      ],
    });
    toastError = spyOn(TestBed.inject(ToastService), 'error');
    harness = await RouterTestingHarness.create(url);
    el = harness.routeNativeElement!;
    await settle();
  }

  /** Navigation → inputs → resource request → response → view takes a few rounds. */
  async function settle(): Promise<void> {
    for (let i = 0; i < 3; i++) {
      harness.detectChanges();
      await harness.fixture.whenStable();
    }
    harness.detectChanges();
  }

  const lastQuery = () => list.calls.mostRecent().args[0];
  const tab = (label: string) => Array.from(el.querySelectorAll<HTMLButtonElement>('[role="tab"]')).find((t) => t.textContent!.trim() === label)!;
  const chip = (label: string) => Array.from(el.querySelectorAll<HTMLButtonElement>('.chip')).find((c) => c.textContent!.trim() === label)!;
  const cardNames = () => Array.from(el.querySelectorAll('[data-test="library-grid"] .name')).map((n) => n.textContent!.trim());
  const star = (name: string) =>
    Array.from(el.querySelectorAll<HTMLButtonElement>('eb-favorite-button button')).find((b) => b.getAttribute('aria-label')!.includes(` ${name} `))!;
  const url = () => TestBed.inject(Router).url;

  it('opens on Recent with cards, viewed times and type icons', async () => {
    await render();
    expect(lastQuery()).toEqual({ tab: 'recent', type: null, q: null, size: 24, page: 0 });
    expect(tab('Recent').getAttribute('aria-selected')).toBe('true');
    expect(el.querySelector('[role="tabpanel"]')!.id).toBe('lib-panel-recent');
    expect(cardNames()).toEqual(['Tasks', 'Revenue']);
    const first = el.querySelector('eb-library-card')!;
    expect(first.querySelector('a')!.getAttribute('href')).toBe('/reports/2');
    expect(first.textContent).toContain('Viewed');
    expect(first.textContent).toContain('Published');
    expect(first.textContent).toContain('Open tasks');
    expect(el.querySelectorAll('eb-library-card')[1].textContent).toContain('Draft');
  });

  it('reads the tab and type from the URL', async () => {
    await render('/library?tab=favorites&type=dashboard');
    expect(lastQuery()).toEqual(jasmine.objectContaining({ tab: 'favorites', type: 'DASHBOARD' }));
    expect(tab('Favorites').getAttribute('aria-selected')).toBe('true');
    expect(chip('Dashboards').getAttribute('aria-pressed')).toBe('true');
    expect(chip('All').getAttribute('aria-pressed')).toBe('false');
    expect(el.querySelector('eb-library-card')!.textContent).toContain('Updated');
  });

  it('keeps the chosen tab and type in the URL and reloads', async () => {
    await render();
    tab('Shared with me').click();
    await settle();
    expect(url()).toBe('/library?tab=shared');
    expect(lastQuery().tab).toBe('shared');
    chip('Reports').click();
    await settle();
    expect(url()).toBe('/library?tab=shared&type=report');
    expect(lastQuery()).toEqual(jasmine.objectContaining({ tab: 'shared', type: 'REPORT' }));
    chip('All').click();
    await settle();
    expect(url()).toBe('/library?tab=shared');
  });

  it('filters by name after a pause', async () => {
    await render('/library?tab=all');
    const input = el.querySelector<HTMLInputElement>('#library-search')!;
    input.value = '  tasks ';
    input.dispatchEvent(new Event('input'));
    harness.detectChanges();
    expect(lastQuery().q).toBeNull();
    await new Promise((r) => setTimeout(r, SEARCH_DEBOUNCE_MS + 50));
    await settle();
    expect(lastQuery().q).toBe('tasks');
  });

  it('stars an item at once and saves it', async () => {
    await render();
    const button = star('Tasks');
    expect(button.getAttribute('aria-pressed')).toBe('false');
    expect(button.getAttribute('aria-label')).toBe('Add Tasks to favorites');
    button.click();
    await settle();
    expect(setFavorite).toHaveBeenCalledWith('REPORT', 2, true, { silent: true });
    expect(star('Tasks').getAttribute('aria-pressed')).toBe('true');
    expect(star('Tasks').getAttribute('aria-label')).toBe('Remove Tasks from favorites');
  });

  it('rolls the star back and says so when saving fails', async () => {
    await render('/library', { favorite: () => throwError(() => new ApiError(404, 'Not Found', { detail: 'Report not found' })) });
    star('Tasks').click();
    await settle();
    expect(star('Tasks').getAttribute('aria-pressed')).toBe('false');
    expect(toastError).toHaveBeenCalledWith(jasmine.stringContaining('add “Tasks” to favorites'));
  });

  it('drops an unstarred item from Favorites', async () => {
    await render('/library?tab=favorites', { respond: () => of(page([dashboard])) });
    star('Revenue').click();
    await settle();
    expect(setFavorite).toHaveBeenCalledWith('DASHBOARD', 1, false, { silent: true });
    expect(cardNames()).toEqual([]);
    expect(el.textContent).toContain('No favorites yet');
  });

  it('loads more pages until everything is shown', async () => {
    await render('/library?tab=all', {
      respond: (q) => of(q.page === 0 ? page([report], 2, 0, 1) : page([dashboard], 2, 1, 1)),
    });
    expect(el.textContent).toContain('Showing 1 of 2');
    const more = Array.from(el.querySelectorAll<HTMLButtonElement>('.more button')).find((b) => b.textContent!.includes('Load more'))!;
    more.click();
    await settle();
    expect(lastQuery()).toEqual(jasmine.objectContaining({ tab: 'all', page: 1, size: 1 }));
    expect(cardNames()).toEqual(['Tasks', 'Revenue']);
    expect(el.querySelector('.more')).toBeNull();
  });

  it('toasts when the next page fails and keeps what is shown', async () => {
    await render('/library?tab=all', {
      respond: (q) => (q.page === 0 ? of(page([report], 2, 0, 1)) : throwError(() => new ApiError(500, 'Server error'))),
    });
    el.querySelector<HTMLButtonElement>('.more button')!.click();
    await settle();
    expect(toastError).toHaveBeenCalledWith(jasmine.stringContaining("Couldn't load more"));
    expect(cardNames()).toEqual(['Tasks']);
  });

  it('switches to a list and remembers the choice', async () => {
    await render();
    const [cards, rows] = Array.from(el.querySelectorAll<HTMLButtonElement>('.view-toggle button'));
    rows.click();
    await settle();
    expect(rows.getAttribute('aria-pressed')).toBe('true');
    expect(el.querySelector('[data-test="library-grid"]')).toBeNull();
    const tr = Array.from(el.querySelectorAll('tbody tr'));
    expect(tr.length).toBe(2);
    expect(tr[0].textContent).toContain('Report');
    expect(tr[0].querySelector('a')!.getAttribute('href')).toBe('/reports/2');
    expect(storage.data['easybi.libraryView']).toBe('list');
    expect(el.querySelector('th:nth-child(4)')!.textContent).toBe('Viewed');
    // Stars work in rows too.
    star('Tasks').click();
    await settle();
    expect(setFavorite).toHaveBeenCalledWith('REPORT', 2, true, { silent: true });
    cards.click();
    await settle();
    expect(storage.data['easybi.libraryView']).toBe('grid');
  });

  it('restores the list view', async () => {
    await render('/library?tab=all', { stored: { 'easybi.libraryView': 'list' } });
    expect(el.querySelector('table')).not.toBeNull();
    expect(el.querySelector('th:nth-child(4)')!.textContent).toBe('Updated');
    expect(el.querySelector('tbody tr')!.textContent).toContain('by bob');
  });

  it('explains each empty tab', async () => {
    await render('/library', { respond: () => of(page([])) });
    expect(el.textContent).toContain('Items you open show up here');
    tab('Favorites').click();
    await settle();
    expect(el.textContent).toContain('Star dashboards and reports to keep them here');
    tab('All').click();
    await settle();
    expect(el.textContent).toContain('Your library is empty');
  });

  it('offers to clear filters when nothing matches', async () => {
    await render('/library?type=space', { respond: () => of(page([])) });
    expect(el.textContent).toContain('Nothing matches');
    Array.from(el.querySelectorAll<HTMLButtonElement>('eb-empty-state button')).find((b) => b.textContent!.includes('Clear filters'))!.click();
    await settle();
    expect(url()).toBe('/library');
  });

  it('shows an error with a retry when loading fails', async () => {
    let fail = true;
    await render('/library', { respond: () => (fail ? throwError(() => new ApiError(500, 'Server error')) : of(page([report]))) });
    expect(el.querySelector('eb-error-state')).not.toBeNull();
    fail = false;
    el.querySelector<HTMLButtonElement>('eb-error-state button')!.click();
    await settle();
    expect(cardNames()).toEqual(['Tasks']);
  });
});
