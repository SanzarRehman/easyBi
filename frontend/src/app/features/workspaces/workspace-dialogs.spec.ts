import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { TestBed } from '@angular/core/testing';
import { WorkspaceApi } from '@core/api/workspace-api.service';
import { ApiError } from '@core/http/api-error';
import { workspace } from '@features/library/testing/library-fixtures';
import { of, throwError } from 'rxjs';
import { WorkspaceCreateDialogComponent } from './workspace-create-dialog.component';
import { WorkspaceEditDialogComponent } from './workspace-edit-dialog.component';

describe('Space dialogs', () => {
  let close: jasmine.Spy;
  let api: { create: jasmine.Spy; update: jasmine.Spy; appearance: jasmine.Spy };

  function setup(data: unknown = null): void {
    close = jasmine.createSpy('close');
    api = {
      create: jasmine.createSpy('create').and.returnValue(of(42)),
      update: jasmine.createSpy('update').and.returnValue(of(undefined)),
      appearance: jasmine.createSpy('appearance').and.returnValue(of({ colors: ['BLUE', 'TEAL'], icons: ['CHART', 'GLOBE'] })),
    };
    TestBed.configureTestingModule({
      providers: [
        { provide: DialogRef, useValue: { close } },
        { provide: DIALOG_DATA, useValue: data },
        { provide: WorkspaceApi, useValue: api },
      ],
    });
  }

  const type = (el: HTMLElement, selector: string, value: string) => {
    const input = el.querySelector<HTMLInputElement | HTMLTextAreaElement>(selector)!;
    input.value = value;
    input.dispatchEvent(new Event('input'));
  };
  const pick = (el: HTMLElement, group: string, value: string) =>
    el.querySelector<HTMLInputElement>(`input[name="${group}"][value="${value}"]`)!.click();
  const submit = (el: HTMLElement) => el.querySelector<HTMLButtonElement>('button[type="submit"]')!.click();

  describe('create', () => {
    it('creates with name, description, colour and icon and closes with the id', () => {
      setup();
      const fixture = TestBed.createComponent(WorkspaceCreateDialogComponent);
      fixture.detectChanges();
      const el = fixture.nativeElement as HTMLElement;
      type(el, '#ws-name', '  Finance  ');
      type(el, '#ws-description', 'Money');
      pick(el, 'ws-create-color', 'TEAL');
      pick(el, 'ws-create-icon', 'GLOBE');
      fixture.detectChanges();
      expect(el.querySelector('.preview')!.textContent).toContain('Finance');
      submit(el);
      expect(api.create).toHaveBeenCalledWith('Finance', 'Money', { silent: true }, { color: 'TEAL', icon: 'GLOBE' });
      expect(close).toHaveBeenCalledWith(42);
    });

    it('sends no colour or icon by default and needs a name', () => {
      setup();
      const fixture = TestBed.createComponent(WorkspaceCreateDialogComponent);
      fixture.detectChanges();
      const el = fixture.nativeElement as HTMLElement;
      submit(el);
      fixture.detectChanges();
      expect(api.create).not.toHaveBeenCalled();
      expect(el.textContent).toContain('Give the workspace a name.');
      type(el, '#ws-name', 'Ops');
      submit(el);
      expect(api.create).toHaveBeenCalledWith('Ops', null, { silent: true }, { color: null, icon: null });
    });
  });

  describe('edit', () => {
    const space = { ...workspace(5, 'Sales', 'ADMIN'), description: 'Pipeline', color: 'BLUE' as const, icon: 'CHART' as const };

    it('starts from the current values and saves the change', () => {
      setup(space);
      const fixture = TestBed.createComponent(WorkspaceEditDialogComponent);
      fixture.detectChanges();
      const el = fixture.nativeElement as HTMLElement;
      expect(el.querySelector<HTMLInputElement>('#ws-edit-name')!.value).toBe('Sales');
      expect(el.querySelector<HTMLInputElement>('input[name="ws-edit-color"][value="BLUE"]')!.checked).toBeTrue();
      expect(el.querySelector<HTMLInputElement>('input[name="ws-edit-icon"][value="CHART"]')!.checked).toBeTrue();

      type(el, '#ws-edit-description', '');
      el.querySelectorAll<HTMLInputElement>('input[name="ws-edit-icon"]')[0].click(); // Default
      submit(el);
      expect(api.update).toHaveBeenCalledWith(5, { name: 'Sales', description: null, color: 'BLUE', icon: null }, { silent: true });
      expect(close).toHaveBeenCalledWith(true);
    });

    it('shows a refusal in the dialog and stays open', () => {
      setup(space);
      api.update.and.returnValue(throwError(() => new ApiError(409, 'A workspace with this name already exists')));
      const fixture = TestBed.createComponent(WorkspaceEditDialogComponent);
      fixture.detectChanges();
      const el = fixture.nativeElement as HTMLElement;
      submit(el);
      fixture.detectChanges();
      expect(el.querySelector('[role="alert"]')!.textContent).toContain('A workspace with this name already exists');
      expect(close).not.toHaveBeenCalled();
      expect(el.querySelector<HTMLButtonElement>('button[type="submit"]')!.disabled).toBeFalse();
    });
  });
});
