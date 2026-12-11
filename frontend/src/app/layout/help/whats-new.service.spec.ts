import { TestBed } from '@angular/core/testing';
import { PERSISTENT_STORAGE } from '@core/browser';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { MemoryStorage, memoryStorage } from '../testing/shell-fakes';
import { WhatsNewDialogComponent } from './whats-new-dialog.component';
import { WHATS_NEW_KEY, WHATS_NEW_RELEASE, WhatsNewService } from './whats-new.service';

describe('WhatsNewService', () => {
  let service: WhatsNewService;
  let storage: MemoryStorage;
  let open: jasmine.Spy;

  function setup(initial: Record<string, string> = {}): void {
    storage = memoryStorage(initial);
    open = jasmine.createSpy('open');
    TestBed.configureTestingModule({
      providers: [
        { provide: PERSISTENT_STORAGE, useValue: storage },
        { provide: DialogService, useValue: { open } },
      ],
    });
    service = TestBed.inject(WhatsNewService);
  }

  it('shows the dialog once per release and remembers it', async () => {
    setup();
    expect(WHATS_NEW_RELEASE).toBe('wave4');
    expect(service.seen).toBeFalse();
    await service.showOnce();
    expect(open).toHaveBeenCalledOnceWith(WhatsNewDialogComponent, undefined, jasmine.objectContaining({ ariaLabelledBy: 'whats-new-title' }));
    expect(storage.data[WHATS_NEW_KEY]).toBe('wave4');
    expect(service.seen).toBeTrue();
    await service.showOnce();
    expect(open).toHaveBeenCalledTimes(1);
  });

  it('does not show a release that was already seen', async () => {
    setup({ 'easybi.whatsNew': 'wave4' });
    await service.showOnce();
    expect(open).not.toHaveBeenCalled();
  });

  it('shows a new release even when an older one was seen', async () => {
    setup({ 'easybi.whatsNew': 'wave3' });
    await service.showOnce();
    expect(open).toHaveBeenCalledTimes(1);
  });

  it('does nothing while the dialog is already opening from Help', async () => {
    setup();
    const opening = service.open();
    await service.showOnce();
    await opening;
    expect(open).toHaveBeenCalledTimes(1);
    expect(storage.data[WHATS_NEW_KEY]).toBeUndefined();
  });

  it('is not marked as seen when the dialog could not be opened', async () => {
    setup();
    open.and.throwError('offline');
    await service.showOnce();
    expect(storage.data[WHATS_NEW_KEY]).toBeUndefined();
    expect(service.seen).toBeFalse();
  });

  it('open() always opens (from Help)', async () => {
    setup({ 'easybi.whatsNew': 'wave4' });
    await service.open();
    await service.open();
    expect(open).toHaveBeenCalledTimes(2);
  });
});
