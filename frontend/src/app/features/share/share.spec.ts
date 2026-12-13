import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { ActivatedRoute, Router, provideRouter } from '@angular/router';
import { ShareApi } from '@core/api/share-api.service';
import { EmbedConfig, EmbedToken, ShareEntry, SharesView } from '@core/api/share-models';
import { ApiError } from '@core/http/api-error';
import { ToastService } from '@core/notify/toast.service';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { of, throwError } from 'rxjs';
import { EmbedTokensAdminComponent } from './embed-tokens-admin.component';
import { ShareButtonComponent } from './share-button.component';
import { APP_ORIGIN, copyText, parseOrigins, personLabel } from './share-common';
import { ShareDialogComponent } from './share-dialog.component';
import { ShareEmbedComponent } from './share-embed.component';
import { ShareLinkComponent } from './share-link.component';
import { SharePeopleComponent } from './share-people.component';
import { ShareRedeemComponent } from './share-redeem.component';

const ORIGIN = 'https://bi.example.com';

function person(over: Partial<ShareEntry> = {}): ShareEntry {
  return { userId: 3, username: 'ana', displayName: 'Ana Lopez', level: 'VIEW', viaLink: false, workspaceMember: true, sharedBy: 'bi.admin', sharedAt: '2026-12-01T00:00:00Z', ...over };
}

function view(over: Partial<SharesView> = {}): SharesView {
  return { itemType: 'DASHBOARD', itemId: 4, people: [], link: null, ...over };
}

function token(over: Partial<EmbedToken> = {}): EmbedToken {
  return {
    id: 1, itemType: 'DASHBOARD', itemId: 4, itemName: 'Sales', label: 'Intranet', allowedOrigins: [], createdBy: 'bi.admin',
    createdAt: '2026-12-01T00:00:00Z', expiresAt: '2026-12-31T00:00:00Z', revokedAt: null, revokedBy: null, useCount: 2, lastUsedAt: null,
    status: 'ACTIVE', ...over,
  };
}

const CONFIG: EmbedConfig = { publicEnabled: true, allowedOrigins: [], defaultExpiryDays: 30, maxExpiryDays: 365 };

describe('share helpers', () => {
  it('parses origins and labels people', () => {
    expect(parseOrigins(' https://a.example.com\nhttps://b.example.com, https://c.example.com ')).toEqual([
      'https://a.example.com',
      'https://b.example.com',
      'https://c.example.com',
    ]);
    expect(parseOrigins('   ')).toEqual([]);
    expect(personLabel({ displayName: 'Ana', username: 'ana' })).toBe('Ana (ana)');
    expect(personLabel({ displayName: null, username: 'ana' })).toBe('ana');
    expect(personLabel({ displayName: 'ana', username: 'ana' })).toBe('ana');
  });

  it('copies text, and reports a refused clipboard', async () => {
    const write = spyOn(navigator.clipboard, 'writeText').and.returnValue(Promise.resolve());
    expect(await copyText('x')).toBeTrue();
    write.and.returnValue(Promise.reject(new Error('denied')));
    expect(await copyText('x')).toBeFalse();
  });
});

describe('share components', () => {
  let api: jasmine.SpyObj<ShareApi>;
  let toast: jasmine.SpyObj<ToastService>;
  let dialogs: jasmine.SpyObj<DialogService>;

  beforeEach(() => {
    api = jasmine.createSpyObj<ShareApi>('ShareApi', [
      'shares', 'share', 'unshare', 'createLink', 'revokeLink', 'redeem', 'embedConfig', 'embedTokens', 'createEmbedToken', 'revokeEmbedToken',
    ]);
    toast = jasmine.createSpyObj<ToastService>('ToastService', ['success', 'warning']);
    dialogs = jasmine.createSpyObj<DialogService>('DialogService', ['confirm', 'open']);
    dialogs.confirm.and.resolveTo(true);
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: ShareApi, useValue: api },
        { provide: ToastService, useValue: toast },
        { provide: DialogService, useValue: dialogs },
        { provide: APP_ORIGIN, useValue: ORIGIN },
      ],
    });
  });

  async function settle<T>(fixture: ComponentFixture<T>): Promise<HTMLElement> {
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    return fixture.nativeElement as HTMLElement;
  }

  function buttonByText(el: HTMLElement, text: string): HTMLButtonElement {
    const found = Array.from(el.querySelectorAll('button')).find((b) => b.textContent!.includes(text));
    if (!found) throw new Error(`no button "${text}"`);
    return found;
  }

  describe('people', () => {
    function create(v: SharesView) {
      const fixture = TestBed.createComponent(SharePeopleComponent);
      fixture.componentRef.setInput('type', 'DASHBOARD');
      fixture.componentRef.setInput('itemId', 4);
      fixture.componentRef.setInput('view', v);
      const changed = jasmine.createSpy('changed');
      fixture.componentInstance.changed.subscribe(changed);
      return { fixture, changed };
    }

    it('lists people with badges, and EDIT is not offered to guests', async () => {
      const { fixture } = create(view({ people: [person(), person({ userId: 5, username: 'guest', displayName: null, workspaceMember: false, viaLink: true })] }));
      const el = await settle(fixture);
      expect(el.querySelectorAll('.person').length).toBe(2);
      expect(el.textContent).toContain('Ana Lopez (ana)');
      expect(el.textContent).toContain('via link');
      expect(el.textContent).toContain('guest');
      const guestEdit = el.querySelector('#lvl-5 option[value="EDIT"]') as HTMLOptionElement;
      expect(guestEdit.disabled).toBeTrue();
    });

    it('says when nobody has access, and shares with the chosen person', async () => {
      api.share.and.returnValue(of(undefined));
      const { fixture, changed } = create(view());
      const el = await settle(fixture);
      expect(el.textContent).toContain('Not shared with anyone yet');
      const c = fixture.componentInstance as unknown as { userId: { set(v: number): void }; level: { set(v: string): void } };
      fixture.componentInstance.add(); // nobody chosen: nothing happens
      expect(api.share).not.toHaveBeenCalled();
      c.userId.set(7);
      c.level.set('EDIT');
      fixture.componentInstance.add();
      expect(api.share).toHaveBeenCalledWith('DASHBOARD', 4, 7, 'EDIT');
      expect(toast.success).toHaveBeenCalledWith('Shared.');
      expect(changed).toHaveBeenCalled();
    });

    it('changes a level and removes a person, and reloads after a failed change', async () => {
      const p = person();
      const { fixture, changed } = create(view({ people: [p] }));
      const el = await settle(fixture);
      api.share.and.returnValue(of(undefined));
      fixture.componentInstance.setLevel(p, 'VIEW'); // unchanged
      expect(api.share).not.toHaveBeenCalled();
      const select = el.querySelector('#lvl-3') as HTMLSelectElement;
      select.value = 'EDIT';
      select.dispatchEvent(new Event('change'));
      expect(api.share).toHaveBeenCalledWith('DASHBOARD', 4, 3, 'EDIT');
      expect(changed).toHaveBeenCalledTimes(1);

      api.share.and.returnValue(throwError(() => new ApiError(400, 'no')));
      fixture.componentInstance.setLevel(p, 'EDIT');
      expect(changed).toHaveBeenCalledTimes(2);

      api.unshare.and.returnValue(of(undefined));
      (el.querySelector('[aria-label="Remove Ana Lopez (ana)"]') as HTMLButtonElement).click();
      expect(api.unshare).toHaveBeenCalledWith('DASHBOARD', 4, 3);
      expect(toast.success).toHaveBeenCalledWith('Ana Lopez (ana) no longer has access.');

      api.unshare.and.returnValue(throwError(() => new ApiError(404, 'gone')));
      api.share.and.returnValue(throwError(() => new ApiError(404, 'gone')));
      fixture.componentInstance.remove(p);
      (fixture.componentInstance as unknown as { userId: { set(v: number): void } }).userId.set(9);
      fixture.componentInstance.add();
      expect(changed).toHaveBeenCalledTimes(3);
    });
  });

  describe('link', () => {
    function create(v: SharesView) {
      const fixture = TestBed.createComponent(ShareLinkComponent);
      fixture.componentRef.setInput('type', 'REPORT');
      fixture.componentRef.setInput('itemId', 9);
      fixture.componentRef.setInput('view', v);
      const changed = jasmine.createSpy('changed');
      fixture.componentInstance.changed.subscribe(changed);
      return { fixture, changed };
    }

    it('creates a link and shows it once, with the token in the fragment', async () => {
      api.createLink.and.returnValue(of({ id: 1, token: 'ebl_abc', createdAt: '' }));
      const { fixture, changed } = create(view());
      let el = await settle(fixture);
      buttonByText(el, 'Create link').click();
      el = await settle(fixture);
      expect(api.createLink).toHaveBeenCalledWith('REPORT', 9);
      expect((el.querySelector('#share-link-url') as HTMLInputElement).value).toBe(`${ORIGIN}/share#ebl_abc`);
      expect(changed).toHaveBeenCalled();

      spyOn(navigator.clipboard, 'writeText').and.returnValue(Promise.resolve());
      await fixture.componentInstance.copy('x');
      el = await settle(fixture);
      expect(el.textContent).toContain('Copied');
    });

    it('revokes the active link after confirming, and warns when copying is blocked', async () => {
      api.revokeLink.and.returnValue(of(undefined));
      const { fixture, changed } = create(view({ link: { id: 1, createdBy: 'bi.admin', createdAt: '2026-12-01T00:00:00Z', usedBy: 2 } }));
      const el = await settle(fixture);
      expect(el.textContent).toContain('A link is active');
      expect(el.textContent).toContain('opened by 2 people');
      await fixture.componentInstance.revoke();
      expect(dialogs.confirm.calls.mostRecent().args[0].message).toContain('the 2 people who opened it lose access');
      expect(api.revokeLink).toHaveBeenCalledWith('REPORT', 9);
      expect(toast.success).toHaveBeenCalledWith('Link revoked.');
      expect(changed).toHaveBeenCalled();

      dialogs.confirm.and.resolveTo(false);
      await fixture.componentInstance.revoke();
      expect(api.revokeLink).toHaveBeenCalledTimes(1);

      spyOn(navigator.clipboard, 'writeText').and.returnValue(Promise.reject(new Error('no')));
      await fixture.componentInstance.copy('x');
      expect(toast.warning).toHaveBeenCalled();
    });

    it('re-enables its buttons when a call fails', async () => {
      api.createLink.and.returnValue(throwError(() => new ApiError(409, 'exists')));
      api.revokeLink.and.returnValue(throwError(() => new ApiError(404, 'none')));
      const { fixture } = create(view());
      await settle(fixture);
      fixture.componentInstance.create();
      await fixture.componentInstance.revoke();
      const el = await settle(fixture);
      expect(buttonByText(el, 'Create link').disabled).toBeFalse();
      expect(el.querySelector('#share-link-url')).toBeNull();
    });
  });

  describe('embed', () => {
    function create(canAdmin: boolean) {
      const fixture = TestBed.createComponent(ShareEmbedComponent);
      fixture.componentRef.setInput('type', 'DASHBOARD');
      fixture.componentRef.setInput('itemId', 4);
      fixture.componentRef.setInput('name', 'Sales');
      fixture.componentRef.setInput('canAdmin', canAdmin);
      return fixture;
    }

    it('always offers the secure snippet, and only says why public embedding is unavailable', async () => {
      api.embedConfig.and.returnValue(of({ ...CONFIG, allowedOrigins: ['https://intranet.example.com'] }));
      const fixture = create(false);
      const el = await settle(fixture);
      expect(el.querySelector('[aria-label="Secure embed code"]')!.textContent).toContain(`src="${ORIGIN}/embed/dashboards/4"`);
      expect(el.textContent).toContain('and https://intranet.example.com');
      expect(el.textContent).toContain('Only administrators of this space can publish it to the web');
      expect(api.embedTokens).not.toHaveBeenCalled();
    });

    it('says when public embedding is off on the server', async () => {
      api.embedConfig.and.returnValue(of({ ...CONFIG, publicEnabled: false }));
      const el = await settle(create(true));
      expect(el.textContent).toContain('Public embedding is turned off on this server');
      expect(el.textContent).toContain('pages only');
      expect(api.embedTokens).not.toHaveBeenCalled();
    });

    it('shows an error state when the settings do not load', async () => {
      api.embedConfig.and.returnValue(throwError(() => new ApiError(500, 'down')));
      const el = await settle(create(true));
      expect(el.textContent).toContain('Could not load the embed settings');
    });

    it('creates a public token, shows its snippet once, lists and revokes tokens', async () => {
      api.embedConfig.and.returnValue(of(CONFIG));
      api.embedTokens.and.returnValue(of([token(), token({ id: 2, status: 'REVOKED', label: null })]));
      api.createEmbedToken.and.returnValue(of({ view: token({ id: 3 }), token: 'ebe_secret' }));
      api.revokeEmbedToken.and.returnValue(of(undefined));
      const fixture = create(true);
      await settle(fixture);
      let el = await settle(fixture); // the token list waits for the settings
      expect(api.embedTokens).toHaveBeenCalledWith('DASHBOARD', 4);
      expect(el.querySelectorAll('.token').length).toBe(2);
      expect(el.textContent).toContain('Public embed 2');
      expect(el.textContent).toContain('Revoked');
      expect((el.querySelector('#embed-days') as HTMLInputElement).value).toBe('30');

      const labelInput = el.querySelector('#embed-label') as HTMLInputElement;
      labelInput.value = ' Intranet ';
      labelInput.dispatchEvent(new Event('input'));
      const days = el.querySelector('#embed-days') as HTMLInputElement;
      days.value = '7';
      days.dispatchEvent(new Event('input'));
      const origins = el.querySelector('#embed-origins') as HTMLTextAreaElement;
      origins.value = 'https://intranet.example.com';
      origins.dispatchEvent(new Event('input'));
      el.querySelector('form')!.dispatchEvent(new Event('submit'));
      el = await settle(fixture);
      expect(api.createEmbedToken).toHaveBeenCalledWith({
        itemType: 'DASHBOARD', itemId: 4, label: 'Intranet', expiresInDays: 7, allowedOrigins: ['https://intranet.example.com'],
      });
      expect(el.querySelector('[aria-label="Public embed code"]')!.textContent).toContain(`${ORIGIN}/embed/dashboards/4?token=ebe_secret`);

      spyOn(navigator.clipboard, 'writeText').and.returnValue(Promise.resolve());
      await fixture.componentInstance.copy('x', 'public');
      el = await settle(fixture);
      expect(el.textContent).toContain('Copied');

      buttonByText(el, 'Revoke').click();
      await fixture.whenStable();
      expect(api.revokeEmbedToken).toHaveBeenCalledWith(1);
      expect(toast.success).toHaveBeenCalledWith('Public embed revoked.');
    });

    it('refuses an expiry outside the allowed range, and recovers from failures', async () => {
      api.embedConfig.and.returnValue(of(CONFIG));
      api.embedTokens.and.returnValue(of([]));
      const fixture = create(true);
      await settle(fixture);
      const c = fixture.componentInstance as unknown as { days: { set(v: number): void } };
      c.days.set(400);
      fixture.componentInstance.create(365);
      expect(toast.warning).toHaveBeenCalledWith('Choose an expiry of 1 to 365 days.');
      expect(api.createEmbedToken).not.toHaveBeenCalled();

      c.days.set(5);
      api.createEmbedToken.and.returnValue(throwError(() => new ApiError(403, 'no')));
      fixture.componentInstance.create(365);
      api.revokeEmbedToken.and.returnValue(throwError(() => new ApiError(404, 'no')));
      await fixture.componentInstance.revoke(token());
      dialogs.confirm.and.resolveTo(false);
      await fixture.componentInstance.revoke(token());
      expect(api.revokeEmbedToken).toHaveBeenCalledTimes(1);

      spyOn(navigator.clipboard, 'writeText').and.returnValue(Promise.reject(new Error('no')));
      await fixture.componentInstance.copy('x', 'secure');
      expect(toast.warning).toHaveBeenCalledTimes(2);
    });
  });

  describe('dialog and button', () => {
    it('loads the shares and switches between the tabs', async () => {
      api.shares.and.returnValue(of(view({ people: [person()] })));
      api.embedConfig.and.returnValue(of(CONFIG));
      api.embedTokens.and.returnValue(of([]));
      const ref = jasmine.createSpyObj<DialogRef>('DialogRef', ['close']);
      TestBed.overrideProvider(DIALOG_DATA, { useValue: { type: 'DASHBOARD', id: 4, name: 'Sales', canAdmin: true } });
      TestBed.overrideProvider(DialogRef, { useValue: ref });
      const fixture = TestBed.createComponent(ShareDialogComponent);
      let el = await settle(fixture);
      expect(el.textContent).toContain('Share “Sales”');
      expect(el.querySelector('eb-share-people')).not.toBeNull();

      (el.querySelector('#share-tab-link') as HTMLButtonElement).click();
      el = await settle(fixture);
      expect(el.querySelector('eb-share-link')).not.toBeNull();

      (el.querySelector('#share-tab-embed') as HTMLButtonElement).click();
      el = await settle(fixture);
      expect(el.querySelector('eb-share-embed')).not.toBeNull();

      buttonByText(el, 'Done').click();
      expect(ref.close).toHaveBeenCalled();
    });

    it('shows an error when the shares do not load', async () => {
      api.shares.and.returnValue(throwError(() => new ApiError(404, 'Dashboard not found')));
      TestBed.overrideProvider(DIALOG_DATA, { useValue: { type: 'DASHBOARD', id: 4, name: 'Sales', canAdmin: false } });
      TestBed.overrideProvider(DialogRef, { useValue: jasmine.createSpyObj('DialogRef', ['close']) });
      const el = await settle(TestBed.createComponent(ShareDialogComponent));
      expect(el.textContent).toContain('Could not load who has access');
    });

    it('opens the dialog with the item, and is disabled without an id', async () => {
      const fixture = TestBed.createComponent(ShareButtonComponent);
      fixture.componentRef.setInput('type', 'REPORT');
      fixture.componentRef.setInput('itemId', null);
      let el = await settle(fixture);
      expect((el.querySelector('button') as HTMLButtonElement).disabled).toBeTrue();
      fixture.componentInstance.open();
      expect(dialogs.open).not.toHaveBeenCalled();

      fixture.componentRef.setInput('itemId', 9);
      fixture.componentRef.setInput('name', 'Margin');
      fixture.componentRef.setInput('canAdmin', true);
      el = await settle(fixture);
      (el.querySelector('button') as HTMLButtonElement).click();
      expect(dialogs.open).toHaveBeenCalledWith(ShareDialogComponent, { type: 'REPORT', id: 9, name: 'Margin', canAdmin: true }, jasmine.any(Object));
    });
  });

  describe('redeem', () => {
    function create(fragment: string | null) {
      TestBed.overrideProvider(ActivatedRoute, { useValue: { snapshot: { fragment } } });
      const router = TestBed.inject(Router);
      const navigate = spyOn(router, 'navigateByUrl').and.resolveTo(true);
      return { fixture: TestBed.createComponent(ShareRedeemComponent), navigate };
    }

    it('redeems the token from the fragment and opens the item in place of the link', async () => {
      api.redeem.and.returnValue(of({ itemType: 'REPORT', itemId: 5 }));
      const { fixture, navigate } = create('ebl_tok');
      const el = await settle(fixture);
      expect(api.redeem).toHaveBeenCalledWith('ebl_tok');
      expect(navigate).toHaveBeenCalledWith('/reports/5', { replaceUrl: true });
      expect(el.textContent).toContain('Opening the shared item');
    });

    it('says the link does not work when it is missing or refused', async () => {
      const { fixture } = create(null);
      let el = await settle(fixture);
      expect(el.textContent).toContain('This link does not work');
      expect(api.redeem).not.toHaveBeenCalled();

      api.redeem.and.returnValue(throwError(() => new ApiError(404, 'not found')));
      const second = TestBed.createComponent(ShareRedeemComponent);
      // The same overridden route has no fragment; call with one through the instance's route snapshot.
      (TestBed.inject(ActivatedRoute) as unknown as { snapshot: { fragment: string } }).snapshot.fragment = 'ebl_bad';
      el = await settle(second);
      expect(el.textContent).toContain('This link does not work');
    });
  });

  describe('admin list', () => {
    it('lists active tokens by default, shows all on request, and revokes', async () => {
      api.embedTokens.and.returnValue(of([token(), token({ id: 2, status: 'EXPIRED', itemType: 'REPORT', itemName: null, allowedOrigins: ['https://a.example.com'] })]));
      api.revokeEmbedToken.and.returnValue(of(undefined));
      const fixture = TestBed.createComponent(EmbedTokensAdminComponent);
      let el = await settle(fixture);
      expect(api.embedTokens).toHaveBeenCalledWith();
      expect(el.querySelectorAll('tbody tr').length).toBe(1);
      expect(el.querySelector('tbody a')!.getAttribute('href')).toBe('/dashboards/4');

      const only = el.querySelector('input[type="checkbox"]') as HTMLInputElement;
      only.checked = false;
      only.dispatchEvent(new Event('change'));
      el = await settle(fixture);
      expect(el.querySelectorAll('tbody tr').length).toBe(2);
      expect(el.textContent).toContain('REPORT 4');
      expect(el.textContent).toContain('https://a.example.com');
      expect(el.textContent).toContain('Expired');

      buttonByText(el, 'Revoke').click();
      await fixture.whenStable();
      expect(api.revokeEmbedToken).toHaveBeenCalledWith(1);
      expect(toast.success).toHaveBeenCalledWith('Public embed revoked.');

      dialogs.confirm.and.resolveTo(false);
      await fixture.componentInstance.revoke(token());
      api.revokeEmbedToken.and.returnValue(throwError(() => new ApiError(404, 'no')));
      dialogs.confirm.and.resolveTo(true);
      await fixture.componentInstance.revoke(token());
      expect(api.revokeEmbedToken).toHaveBeenCalledTimes(2);
    });

    it('shows the empty and error states', async () => {
      api.embedTokens.and.returnValue(of([]));
      let el = await settle(TestBed.createComponent(EmbedTokensAdminComponent));
      expect(el.textContent).toContain('No public embeds');

      api.embedTokens.and.returnValue(throwError(() => new ApiError(403, 'no')));
      el = await settle(TestBed.createComponent(EmbedTokensAdminComponent));
      expect(el.textContent).toContain('Could not load the public embeds');
    });
  });
});
