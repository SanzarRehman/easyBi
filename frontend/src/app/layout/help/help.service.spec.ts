import { TestBed } from '@angular/core/testing';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { HelpService } from './help.service';
import { ShortcutsDialogComponent } from './shortcuts-dialog.component';
import { WhatsNewService } from './whats-new.service';

describe('HelpService', () => {
  let help: HelpService;
  let open: jasmine.Spy;
  let news: jasmine.SpyObj<WhatsNewService>;

  beforeEach(() => {
    open = jasmine.createSpy('open');
    news = jasmine.createSpyObj<WhatsNewService>('WhatsNewService', ['open']);
    news.open.and.resolveTo();
    TestBed.configureTestingModule({
      providers: [
        { provide: DialogService, useValue: { open } },
        { provide: WhatsNewService, useValue: news },
      ],
    });
    help = TestBed.inject(HelpService);
  });

  it("What's new opens the dialog even when it was seen", () => {
    help.whatsNew();
    expect(news.open).toHaveBeenCalled();
  });

  it('opens the keyboard shortcuts', async () => {
    await help.shortcuts();
    expect(open).toHaveBeenCalledWith(ShortcutsDialogComponent, undefined, jasmine.objectContaining({ ariaLabelledBy: 'shortcuts-title' }));
  });
});
