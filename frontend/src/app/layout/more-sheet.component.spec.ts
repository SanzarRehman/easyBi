import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { AiStatusService } from '@core/ai/ai-status.service';
import { fakeAiStatus } from '@core/ai/testing/fake-ai-status';
import { AuthService } from '@core/auth/auth.service';
import { PERSISTENT_STORAGE } from '@core/browser';
import { CreateService } from './create.service';
import { HelpService } from './help/help.service';
import { MoreSheetComponent } from './more-sheet.component';
import { memoryStorage, shellAuth, shellDataFakes } from './testing/shell-fakes';

describe('MoreSheetComponent', () => {
  let fixture: ComponentFixture<MoreSheetComponent>;
  let el: HTMLElement;
  let ref: { close: jasmine.Spy };
  let create: { kinds: jasmine.Spy; create: jasmine.Spy };
  let help: jasmine.SpyObj<HelpService>;

  beforeEach(() => {
    ref = { close: jasmine.createSpy('close') };
    create = { kinds: jasmine.createSpy('kinds').and.returnValue(['report', 'dashboard', 'space']), create: jasmine.createSpy('create').and.resolveTo() };
    help = jasmine.createSpyObj<HelpService>('HelpService', ['whatsNew', 'shortcuts']);
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        ...shellDataFakes(),
        { provide: AuthService, useValue: shellAuth(['PLATFORM_ADMIN']) },
        { provide: AiStatusService, useValue: fakeAiStatus(['ASK']) },
        { provide: PERSISTENT_STORAGE, useValue: memoryStorage() },
        { provide: DialogRef, useValue: ref },
        { provide: DIALOG_DATA, useValue: { exclude: ['home', 'ask', 'library', 'spaces'] } },
        { provide: CreateService, useValue: create },
        { provide: HelpService, useValue: help },
      ],
    });
    fixture = TestBed.createComponent(MoreSheetComponent);
    fixture.detectChanges();
    el = fixture.nativeElement;
  });

  const cells = (group: number) => Array.from(el.querySelectorAll('.grid')[group].querySelectorAll<HTMLElement>('.cell'));
  const labels = (group: number) => cells(group).map((c) => c.querySelector('span')!.textContent!.trim());

  it('lists the rail items not in the tab bar, sections expanded to their pages', () => {
    expect(labels(0)).toEqual(['Feed', 'Routines', 'Set up data', 'Get data', 'Connections', 'Data catalog', 'Search', 'Relationships', 'Graph', 'Custom SQL', 'Metadata scans', 'Import & export', 'Glossary', 'Knowledge', 'Users', 'Data access', 'AI settings', 'Email settings', 'AI descriptions', 'Search & embeddings', 'Accuracy', 'Public embeds']);
    expect(cells(0)[2].getAttribute('href')).toBe('/setup');
    expect(cells(0).some((c) => c.textContent!.includes('Soon'))).toBeFalse();
    expect(cells(0)[7].getAttribute('href')).toBe('/catalog/relationships');
    expect(cells(0)[9].getAttribute('href')).toBe('/catalog/custom-sql');
    expect(cells(0)[11].getAttribute('href')).toBe('/metadata');
    expect(cells(0)[12].getAttribute('href')).toBe('/glossary');
    expect(cells(0)[13].getAttribute('href')).toBe('/knowledge');
    expect(cells(0)[14].getAttribute('href')).toBe('/admin/users');
  });

  it('closes when a destination is chosen', () => {
    cells(0)[2].click();
    expect(ref.close).toHaveBeenCalled();
  });

  it('creates what the user may create, closing first', () => {
    expect(labels(1)).toEqual(['Report', 'Dashboard', 'Space']);
    cells(1)[2].click();
    expect(ref.close).toHaveBeenCalled();
    expect(create.create).toHaveBeenCalledWith('space');
  });

  it('offers the Help actions', () => {
    expect(labels(2)).toEqual(["What's new", 'Shortcuts']);
    cells(2)[0].click();
    expect(help.whatsNew).toHaveBeenCalled();
    cells(2)[1].click();
    expect(help.shortcuts).toHaveBeenCalled();
    expect(ref.close).toHaveBeenCalledTimes(2);
  });

  it('has a close button', () => {
    el.querySelector<HTMLButtonElement>('[aria-label="Close"]')!.click();
    expect(ref.close).toHaveBeenCalled();
  });
});
