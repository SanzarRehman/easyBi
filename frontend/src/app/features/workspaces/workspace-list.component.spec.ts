import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { LibraryApi } from '@core/api/library-api.service';
import { WorkspaceView } from '@core/api/models';
import { WorkspaceApi } from '@core/api/workspace-api.service';
import { AuthService } from '@core/auth/auth.service';
import { ApiError } from '@core/http/api-error';
import { ToastService } from '@core/notify/toast.service';
import { workspace } from '@features/library/testing/library-fixtures';
import { Observable, of, throwError } from 'rxjs';
import { shellAuth } from '../../layout/testing/shell-fakes';
import { WorkspaceListComponent } from './workspace-list.component';

describe('WorkspaceListComponent', () => {
  let setFavorite: jasmine.Spy;
  let toastError: jasmine.Spy;

  const sales: WorkspaceView = { ...workspace(1, 'Sales', 'ADMIN', 4), color: 'TEAL', icon: 'CART', dashboardCount: 1, reportCount: 3, description: 'Pipeline and bookings' };
  const ops: WorkspaceView = { ...workspace(2, 'Ops', 'VIEWER', 1), favorite: true };
  const audit: WorkspaceView = { ...workspace(3, 'Audit', null, 2) };

  async function render(spaces: WorkspaceView[], favorite: () => Observable<void> = () => of(undefined), roles: Parameters<typeof shellAuth>[0] = ['PLATFORM_ADMIN']) {
    setFavorite = jasmine.createSpy('setFavorite').and.callFake(favorite);
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: AuthService, useValue: shellAuth(roles) },
        { provide: WorkspaceApi, useValue: { list: () => of(spaces) } },
        { provide: LibraryApi, useValue: { setFavorite } },
      ],
    });
    toastError = spyOn(TestBed.inject(ToastService), 'error');
    const fixture = TestBed.createComponent(WorkspaceListComponent);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    return { fixture, el: fixture.nativeElement as HTMLElement };
  }

  const names = (el: HTMLElement) => Array.from(el.querySelectorAll('eb-space-card .name')).map((n) => n.textContent!.trim());
  const card = (el: HTMLElement, name: string) => Array.from(el.querySelectorAll('eb-space-card')).find((c) => c.querySelector('.name')!.textContent!.trim() === name)!;
  const star = (el: HTMLElement, name: string) => card(el, name).querySelector<HTMLButtonElement>('eb-favorite-button button')!;

  it('shows spaces as cards, favorites first, with cover, content, members and role', async () => {
    const { el } = await render([sales, ops, audit]);
    expect(names(el)).toEqual(['Ops', 'Audit', 'Sales']);
    const s = card(el, 'Sales');
    expect(s.querySelector('a')!.getAttribute('href')).toBe('/workspaces/1');
    expect(s.querySelector<HTMLElement>('.cover')!.style.background).toContain('linear-gradient');
    expect(s.textContent).toContain('Pipeline and bookings');
    expect(s.textContent).toContain('1 dashboard, 3 reports');
    expect(s.textContent).toContain('4 members');
    expect(s.textContent).toContain('Admin');
    expect(card(el, 'Audit').textContent).toContain('No content yet');
    expect(card(el, 'Audit').textContent).toContain('Not a member');
    expect(star(el, 'Ops').getAttribute('aria-pressed')).toBe('true');
    expect(el.querySelector('[data-test="space-grid"]')!.getAttribute('aria-label')).toBe('Spaces');
  });

  it('stars a space in place and keeps the order', async () => {
    const { fixture, el } = await render([sales, audit]);
    expect(names(el)).toEqual(['Audit', 'Sales']);
    star(el, 'Sales').click();
    fixture.detectChanges();
    expect(setFavorite).toHaveBeenCalledWith('SPACE', 1, true, { silent: true });
    expect(star(el, 'Sales').getAttribute('aria-pressed')).toBe('true');
    expect(names(el)).toEqual(['Audit', 'Sales']);
  });

  it('rolls a star back and says so when saving fails', async () => {
    const { fixture, el } = await render([ops], () => throwError(() => new ApiError(500, 'Server error')));
    star(el, 'Ops').click();
    fixture.detectChanges();
    expect(star(el, 'Ops').getAttribute('aria-pressed')).toBe('true');
    expect(toastError).toHaveBeenCalledWith(jasmine.stringContaining('remove “Ops” from favorites'));
  });

  it('offers "New workspace" to space creators only', async () => {
    let { el } = await render([]);
    expect(el.textContent).toContain('No spaces yet');
    expect(Array.from(el.querySelectorAll('button')).filter((b) => b.textContent!.includes('New workspace')).length).toBe(2);
    TestBed.resetTestingModule();
    ({ el } = await render([], undefined, ['VIEWER']));
    expect(el.textContent).toContain('When someone adds you to a space it appears here.');
    expect(Array.from(el.querySelectorAll('button')).some((b) => b.textContent!.includes('New workspace'))).toBeFalse();
  });
});
