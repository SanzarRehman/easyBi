import { Injectable, effect, inject, signal } from '@angular/core';
import { PERSISTENT_STORAGE } from '../browser';

const PANEL_KEY = 'easybi.sectionPanel';

/**
 * Shell layout state shared by the shell and pages. `sectionPanelOpen` is the remembered state of the section
 * panel next to the rail (Library, Data, Admin destinations); it is open unless the user closed it.
 */
@Injectable({ providedIn: 'root' })
export class LayoutService {
  private readonly storage = inject(PERSISTENT_STORAGE);
  readonly sectionPanelOpen = signal(this.storage.getItem(PANEL_KEY) !== 'closed');

  constructor() {
    effect(() => this.storage.setItem(PANEL_KEY, this.sectionPanelOpen() ? 'open' : 'closed'));
  }

  toggleSectionPanel(): void {
    this.sectionPanelOpen.update((v) => !v);
  }
}
