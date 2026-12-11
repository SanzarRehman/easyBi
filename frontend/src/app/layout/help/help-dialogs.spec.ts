import { DialogRef } from '@angular/cdk/dialog';
import { Type } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { FEATURES } from '@core/features';
import { ShortcutsDialogComponent } from './shortcuts-dialog.component';
import { WhatsNewDialogComponent } from './whats-new-dialog.component';

describe('Help dialogs', () => {
  let ref: { close: jasmine.Spy };

  function render<T>(component: Type<T>): { fixture: ComponentFixture<T>; el: HTMLElement } {
    ref = { close: jasmine.createSpy('close') };
    TestBed.configureTestingModule({ providers: [{ provide: DialogRef, useValue: ref }] });
    const fixture = TestBed.createComponent(component);
    fixture.detectChanges();
    return { fixture, el: fixture.nativeElement };
  }

  const button = (el: HTMLElement, text: string) => Array.from(el.querySelectorAll<HTMLButtonElement>('button')).find((b) => b.textContent!.includes(text))!;

  describe('WhatsNewDialogComponent', () => {
    it('shows six tiles, marking flagged features as coming soon', () => {
      const { el } = render(WhatsNewDialogComponent);
      expect(el.querySelector('#whats-new-title')!.textContent).toBe("What's new in EasyBI");
      const tiles = Array.from(el.querySelectorAll('.tile'));
      expect(tiles.length).toBe(6);
      const soon = tiles.filter((t) => t.textContent!.includes('Coming soon')).map((t) => t.querySelector('h3')!.textContent!.replace('Coming soon', '').trim());
      const expected = (['feed', 'routines'] as const).filter((f) => FEATURES[f] !== 'on').map((f) => (f === 'feed' ? 'Feed' : 'Routines'));
      expect(soon).toEqual(expected);
    });

    it('Get started and the close button close it', () => {
      const { el } = render(WhatsNewDialogComponent);
      button(el, 'Get started').click();
      el.querySelector<HTMLButtonElement>('[aria-label="Close"]')!.click();
      expect(ref.close).toHaveBeenCalledTimes(2);
    });
  });

  describe('ShortcutsDialogComponent', () => {
    it('lists the shortcuts with the platform modifier and closes with Done', () => {
      const { el } = render(ShortcutsDialogComponent);
      expect(el.querySelector('#shortcuts-title')!.textContent).toBe('Keyboard shortcuts');
      expect(el.querySelectorAll('dt').length).toBe(4);
      expect(el.textContent).toMatch(/⌘|Ctrl/);
      button(el, 'Done').click();
      expect(ref.close).toHaveBeenCalled();
    });
  });
});
