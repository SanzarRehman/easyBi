import { ComponentFixture, TestBed, fakeAsync, tick } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { SetupApi } from '@core/api/setup-api.service';
import { SetupOverview } from '@core/api/setup-models';
import { Role } from '@core/api/models';
import { AuthService } from '@core/auth/auth.service';
import { hasAnyRole } from '@core/auth/roles';
import { Observable, of, throwError } from 'rxjs';
import { SetupCalloutComponent, setupInvite } from './setup-callout.component';
import { overview, schema } from './setup-fixtures';

function notReady(): SetupOverview {
  const o = overview();
  o.connections[0].schemas = [schema({ id: 9, name: 'sales', requiredDone: 2 }), schema({ id: 10, name: 'archive', requiredDone: 4, next: 'REVIEW' })];
  return o;
}

describe('setupInvite', () => {
  it('says nothing when a schema is ready or nothing is known', () => {
    expect(setupInvite(null)).toBeNull();
    expect(setupInvite(overview())).toBeNull();
  });

  it('starts with Get data (admins) or the setup page (stewards) when nothing is connected', () => {
    expect(setupInvite(overview({ connections: [] }))).toEqual(jasmine.objectContaining({ kind: 'start', link: ['/data/get'], label: 'Get data' }));
    const steward = setupInvite(overview({ connections: [], permissions: { canManage: false, canConfigureAi: false } }))!;
    expect(steward.link).toEqual(['/setup']);
    expect(steward.message).toContain('An administrator');
  });

  it('continues with the schema furthest along', () => {
    const invite = setupInvite(notReady())!;
    expect(invite.kind).toBe('continue');
    expect(invite.link).toEqual(['/setup', 4, 10]);
    expect(invite.message).toContain('archive');
    expect(invite.message).toContain('4 of 5 steps done. Next: Review.');
  });

  it('a connection with nothing in the catalog goes to its setup', () => {
    const o = overview();
    o.connections[0].schemas = [];
    expect(setupInvite(o)).toEqual(jasmine.objectContaining({ link: ['/setup', 4] }));
  });
});

describe('SetupCalloutComponent', () => {
  let fixture: ComponentFixture<SetupCalloutComponent>;
  let connections: jasmine.Spy;

  function render(roles: Role[], result: Observable<SetupOverview>): HTMLElement {
    connections = jasmine.createSpy('connections').and.returnValue(result);
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: SetupApi, useValue: { connections } },
        { provide: AuthService, useValue: { hasAnyRole: (required: readonly Role[]) => hasAnyRole(roles, required) } },
      ],
    });
    fixture = TestBed.createComponent(SetupCalloutComponent);
    fixture.detectChanges();
    tick();
    fixture.detectChanges();
    return fixture.nativeElement;
  }

  it('shows the invite to stewards', fakeAsync(() => {
    const el = render(['DATA_STEWARD'], of(notReady()));
    expect(el.querySelector('[data-test="setup-callout"]')!.textContent).toContain('Continue setup');
    expect(el.querySelector('a')!.getAttribute('href')).toBe('/setup/4/10');
  }));

  it('stays hidden for other users and when the overview fails', fakeAsync(() => {
    let el = render(['ANALYST'], of(notReady()));
    expect(connections).not.toHaveBeenCalled();
    expect(el.querySelector('[data-test="setup-callout"]')).toBeNull();
    TestBed.resetTestingModule();
    el = render(['DATA_ADMIN'], throwError(() => new Error('down')));
    expect(el.querySelector('[data-test="setup-callout"]')).toBeNull();
  }));
});
