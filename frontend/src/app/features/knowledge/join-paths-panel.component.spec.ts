import { ComponentFixture, TestBed, fakeAsync, tick } from '@angular/core/testing';
import { KnowledgeApi } from '@core/api/knowledge-api.service';
import { JoinAmbiguity, JoinPreference } from '@core/api/knowledge-models';
import { ToastService } from '@core/notify/toast.service';
import { of, throwError } from 'rxjs';
import { JoinPathsPanelComponent } from './join-paths-panel.component';

const ASKED: JoinAmbiguity = {
  fromTableId: 1,
  fromTable: 's.shipment',
  toTableId: 2,
  toTable: 's.site',
  prompt: 'There is more than one way',
  options: [
    { description: 's.shipment.from_site → s.site.id', relationshipIds: [10] },
    { description: 's.shipment.to_site → s.site.id', relationshipIds: [11] },
  ],
  chosen: [0, 2],
  asked: 3,
  lastAskedAt: '2026-12-12T07:00:00Z',
  preferenceId: null,
  preferred: null,
};

const PREF: JoinPreference = {
  id: 5,
  tableA: 1,
  tableAName: 's.shipment',
  tableB: 2,
  tableBName: 's.site',
  path: { description: 's.shipment.to_site → s.site.id', relationshipIds: [11] },
  note: 'Deliveries count where they arrive',
  verified: false,
  createdBy: 'steward',
  createdAt: '2026-12-12T07:00:00Z',
};

describe('JoinPathsPanelComponent', () => {
  let fixture: ComponentFixture<JoinPathsPanelComponent>;
  let el: HTMLElement;
  let api: jasmine.SpyObj<KnowledgeApi>;
  let toast: jasmine.SpyObj<ToastService>;

  function setup(asked: JoinAmbiguity[], preferences: JoinPreference[]): void {
    api = jasmine.createSpyObj<KnowledgeApi>('KnowledgeApi', ['joinAmbiguities', 'joinPreferences', 'prefer', 'removePreference']);
    api.joinAmbiguities.and.returnValue(of(asked));
    api.joinPreferences.and.returnValue(of(preferences));
    toast = jasmine.createSpyObj<ToastService>('ToastService', ['success']);
    TestBed.configureTestingModule({ providers: [{ provide: KnowledgeApi, useValue: api }, { provide: ToastService, useValue: toast }] });
    fixture = TestBed.createComponent(JoinPathsPanelComponent);
    fixture.componentRef.setInput('schemaId', 3);
    el = fixture.nativeElement;
    fixture.detectChanges();
    tick();
    fixture.detectChanges();
  }

  const button = (text: string) => Array.from(el.querySelectorAll<HTMLButtonElement>('button')).find((b) => b.textContent!.includes(text))!;

  it('says when Ask never had to ask', fakeAsync(() => {
    setup([], []);
    expect(api.joinAmbiguities).toHaveBeenCalledWith(3);
    expect(el.querySelector('[data-test="no-ambiguities"]')).not.toBeNull();
    expect(el.querySelector('[data-test="preferences"]')).toBeNull();
  }));

  it('lists what Ask asked and what users picked, and makes an option the preferred path', fakeAsync(() => {
    setup([ASKED], []);
    const item = el.querySelector('[data-test="ambiguity"]')!;
    expect(item.textContent).toContain('asked 3 times');
    expect(item.textContent).toContain('not picked yet');
    expect(item.textContent).toContain('picked 2 times');
    api.prefer.and.returnValue(of(PREF));
    api.joinAmbiguities.and.returnValue(of([{ ...ASKED, preferred: 1, preferenceId: 5, chosen: [1, 1], asked: 1 }]));
    api.joinPreferences.and.returnValue(of([PREF]));
    Array.from(item.querySelectorAll<HTMLButtonElement>('button'))[1].click();
    tick();
    fixture.detectChanges();
    tick();
    fixture.detectChanges();
    expect(api.prefer).toHaveBeenCalledWith([11]);
    expect(toast.success).toHaveBeenCalledWith('Ask now joins s.shipment and s.site this way without asking.');
    expect(el.textContent).toContain('Ask uses this');
    expect(el.textContent).toContain('asked 1 time,');
    expect(el.textContent).toContain('picked 1 time');
    const prefs = el.querySelector('[data-test="preferences"]')!;
    expect(prefs.textContent).toContain('No longer verified');
    expect(prefs.textContent).toContain('Deliveries count where they arrive');
  }));

  it('removes a preference, and keeps buttons usable after a failure', fakeAsync(() => {
    setup([ASKED], [PREF]);
    api.removePreference.and.returnValue(of(undefined));
    button('Remove').click();
    tick();
    expect(api.removePreference).toHaveBeenCalledWith(5);
    expect(toast.success.calls.mostRecent().args[0]).toContain('will ask again');
    api.prefer.and.returnValue(throwError(() => new Error('no')));
    button('Use this one').click();
    tick();
    fixture.detectChanges();
    expect(button('Use this one').disabled).toBeFalse();
    api.removePreference.and.returnValue(throwError(() => new Error('no')));
    button('Remove').click();
    tick();
    fixture.detectChanges();
    expect(button('Remove').disabled).toBeFalse();
  }));

  it('shows a load error', fakeAsync(() => {
    TestBed.resetTestingModule();
    api = jasmine.createSpyObj<KnowledgeApi>('KnowledgeApi', ['joinAmbiguities', 'joinPreferences']);
    api.joinAmbiguities.and.returnValue(throwError(() => new Error('down')));
    api.joinPreferences.and.returnValue(of([]));
    TestBed.configureTestingModule({ providers: [{ provide: KnowledgeApi, useValue: api }, { provide: ToastService, useValue: {} }] });
    fixture = TestBed.createComponent(JoinPathsPanelComponent);
    fixture.detectChanges();
    tick();
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('eb-error-state')).not.toBeNull();
  }));
});
