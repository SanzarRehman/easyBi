import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { ComponentFixture, TestBed, fakeAsync, flush } from '@angular/core/testing';
import { ConnectionApi } from '@core/api/connection-api.service';
import { ConnectionView } from '@core/api/connection-models';
import { ApiError } from '@core/http/api-error';
import { of, throwError } from 'rxjs';
import { connection, csvConnection } from '../testing/connection-fixtures';
import { DeleteConnectionDialogComponent } from './delete-connection-dialog.component';

describe('DeleteConnectionDialogComponent', () => {
  let fixture: ComponentFixture<DeleteConnectionDialogComponent>;
  let el: HTMLElement;
  let api: jasmine.SpyObj<ConnectionApi>;
  let ref: { close: jasmine.Spy };

  function render(c: ConnectionView): void {
    api = jasmine.createSpyObj<ConnectionApi>('ConnectionApi', ['delete']);
    api.delete.and.returnValue(of(undefined));
    ref = { close: jasmine.createSpy('close') };
    TestBed.configureTestingModule({
      providers: [
        { provide: ConnectionApi, useValue: api },
        { provide: DialogRef, useValue: ref },
        { provide: DIALOG_DATA, useValue: { connection: c } },
      ],
    });
    fixture = TestBed.createComponent(DeleteConnectionDialogComponent);
    fixture.detectChanges();
    el = fixture.nativeElement;
  }

  const confirmButton = () => el.querySelector<HTMLButtonElement>('[data-test="confirm-delete"]')!;
  function typeName(value: string): void {
    const input = el.querySelector<HTMLInputElement>('#delete-conn-confirm')!;
    input.value = value;
    input.dispatchEvent(new Event('input'));
    fixture.detectChanges();
  }

  it('deletes an unused connection after one confirmation', () => {
    render(connection());
    expect(el.textContent).toContain('Delete “Sales DW”?');
    expect(el.textContent).toContain('The database itself is not changed');
    expect(el.querySelector('[data-test="delete-in-use"]')).toBeNull();
    confirmButton().click();
    expect(api.delete).toHaveBeenCalledWith(7, false, { silent: true });
    expect(ref.close).toHaveBeenCalledWith(true);
  });

  it('a connection in use needs its name typed and is force-deleted', () => {
    render(csvConnection({ datasetCount: 3 }));
    expect(el.textContent).toContain('Imported tables and their data are deleted');
    expect(el.querySelector('[data-test="delete-in-use"]')!.textContent).toContain('3 datasets use this connection');
    expect(confirmButton().disabled).toBeTrue();
    expect(confirmButton().textContent).toContain('Delete anyway');
    typeName('budgets');
    expect(confirmButton().disabled).toBeTrue();
    typeName(' Budgets ');
    expect(confirmButton().disabled).toBeFalse();
    el.querySelector('form')!.dispatchEvent(new Event('submit'));
    expect(api.delete).toHaveBeenCalledWith(8, true, { silent: true });
  });

  it('a 409 switches to the typed confirmation; other errors are shown', fakeAsync(() => {
    render(connection({ datasetCount: 0 }));
    api.delete.and.returnValue(throwError(() => new ApiError(409, 'In use')));
    confirmButton().click();
    fixture.detectChanges();
    flush();
    expect(el.querySelector('[data-test="delete-in-use"]')!.textContent).toContain('Datasets use this connection');
    expect(document.activeElement).toBe(el.querySelector('#delete-conn-confirm'));
    expect(ref.close).not.toHaveBeenCalled();
    typeName('Sales DW');
    api.delete.and.returnValue(throwError(() => new ApiError(500, 'Database unavailable')));
    confirmButton().click();
    fixture.detectChanges();
    expect(el.querySelector('[role="alert"]')!.textContent).toContain('Database unavailable');
    Array.from(el.querySelectorAll('button')).find((b) => b.textContent!.trim() === 'Cancel')!.click();
    expect(ref.close).toHaveBeenCalledWith(false);
  }));

  it('one dataset reads in the singular', () => {
    render(connection({ datasetCount: 1 }));
    expect(el.textContent).toContain('1 dataset uses this connection');
  });
});
