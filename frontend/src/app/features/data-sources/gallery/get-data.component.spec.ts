import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { ConnectionApi } from '@core/api/connection-api.service';
import { ApiError } from '@core/http/api-error';
import { of, throwError } from 'rxjs';
import { TYPES } from '../testing/connection-fixtures';
import { GetDataComponent } from './get-data.component';

describe('GetDataComponent', () => {
  let fixture: ComponentFixture<GetDataComponent>;
  let el: HTMLElement;
  let navigate: jasmine.Spy;
  let types: jasmine.Spy;

  async function render(answer = of(TYPES)): Promise<void> {
    types = jasmine.createSpy('types').and.returnValue(answer);
    TestBed.configureTestingModule({ providers: [provideRouter([]), { provide: ConnectionApi, useValue: { types } }] });
    navigate = spyOn(TestBed.inject(Router), 'navigate').and.resolveTo(true);
    fixture = TestBed.createComponent(GetDataComponent);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    el = fixture.nativeElement;
  }

  const tiles = () => Array.from(el.querySelectorAll<HTMLButtonElement>('button.tile'));
  const tile = (type: string) => el.querySelector<HTMLButtonElement>(`button.tile[data-type="${type}"]`)!;

  function search(text: string): void {
    const input = el.querySelector<HTMLInputElement>('#get-data-search')!;
    input.value = text;
    input.dispatchEvent(new Event('input'));
    fixture.detectChanges();
  }

  it('shows tiles grouped by category with icon, name, description and capabilities', async () => {
    await render();
    expect(Array.from(el.querySelectorAll('h2')).map((h) => h.textContent!.trim())).toEqual(['Databases', 'Files', 'Online services']);
    expect(tiles().length).toBe(5);
    const pg = tile('POSTGRESQL');
    expect(pg.querySelector('.name')!.textContent).toBe('PostgreSQL');
    expect(pg.querySelector('.desc')!.textContent).toContain('Live queries');
    expect(pg.querySelector('eb-connector-icon svg')!.getAttribute('data-glyph')).toBe('cylinder');
    expect(pg.textContent).toContain('Live');
    expect(tile('REST_API').textContent).toContain('Scheduled refresh');
  });

  it('an unavailable type is disabled and explains why in a tooltip', async () => {
    await render();
    const excel = tile('EXCEL');
    expect(excel.getAttribute('aria-disabled')).toBe('true');
    expect(excel.getAttribute('aria-describedby')).toContain('tile-tip-EXCEL');
    expect(el.querySelector('#tile-tip-EXCEL')!.textContent).toContain('No data store is configured');
    expect(excel.textContent).toContain('Not available');
    excel.click();
    expect(navigate).not.toHaveBeenCalled();
  });

  it('choosing an available tile opens its wizard', async () => {
    await render();
    tile('CSV').click();
    expect(navigate).toHaveBeenCalledWith(['/data/connections/new', 'CSV']);
  });

  it('searches and shows an empty state', async () => {
    await render();
    search('api');
    expect(tiles().map((t) => t.dataset['type'])).toEqual(['REST_API']);
    search('zzz');
    expect(el.textContent).toContain('No source matches');
    Array.from(el.querySelectorAll('button')).find((b) => b.textContent!.includes('Show all sources'))!.click();
    fixture.detectChanges();
    expect(tiles().length).toBe(5);
  });

  it('shows an error with retry', async () => {
    await render(throwError(() => new ApiError(500, 'Boom')));
    expect(el.querySelector('[role="alert"]')!.textContent).toContain('Boom');
    types.and.returnValue(of(TYPES));
    Array.from(el.querySelectorAll('button')).find((b) => b.textContent!.includes('Try again'))!.click();
    for (let i = 0; i < 3; i++) {
      fixture.detectChanges();
      await fixture.whenStable();
    }
    fixture.detectChanges();
    expect(tiles().length).toBe(5);
  });
});
