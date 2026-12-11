import { TestBed } from '@angular/core/testing';
import { MemoryStorage, memoryStorage } from '../../layout/testing/shell-fakes';
import { PERSISTENT_STORAGE } from '../browser';
import { LayoutService } from './layout.service';

describe('LayoutService', () => {
  let storage: MemoryStorage;

  function create(initial: Record<string, string> = {}): LayoutService {
    storage = memoryStorage(initial);
    TestBed.configureTestingModule({ providers: [{ provide: PERSISTENT_STORAGE, useValue: storage }] });
    return TestBed.inject(LayoutService);
  }

  it('opens the section panel by default and remembers it', () => {
    const layout = create();
    TestBed.flushEffects();
    expect(layout.sectionPanelOpen()).toBeTrue();
    expect(storage.data['easybi.sectionPanel']).toBe('open');
  });

  it('restores a closed panel', () => {
    expect(create({ 'easybi.sectionPanel': 'closed' }).sectionPanelOpen()).toBeFalse();
  });

  it('toggles and persists the choice', () => {
    const layout = create();
    layout.toggleSectionPanel();
    TestBed.flushEffects();
    expect(layout.sectionPanelOpen()).toBeFalse();
    expect(storage.data['easybi.sectionPanel']).toBe('closed');
    layout.toggleSectionPanel();
    TestBed.flushEffects();
    expect(storage.data['easybi.sectionPanel']).toBe('open');
  });
});
