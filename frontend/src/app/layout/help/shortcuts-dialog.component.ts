import { DialogRef } from '@angular/cdk/dialog';
import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { IconComponent } from '@shared/components/icon/icon.component';

/** Keyboard shortcuts, from Help. */
@Component({
  selector: 'eb-shortcuts-dialog',
  imports: [IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<div class="eb-dialog">
    <div class="eb-dialog__header">
      <eb-icon name="keyboard" />
      <h2 id="shortcuts-title">Keyboard shortcuts</h2>
    </div>
    <div class="eb-dialog__body">
      <dl class="eb-dl">
        <dt><span class="eb-kbd">/</span> or <span class="eb-kbd">{{ mod }}</span> <span class="eb-kbd">K</span></dt>
        <dd>Search tables and columns</dd>
        <dt><span class="eb-kbd">↑</span> <span class="eb-kbd">↓</span></dt>
        <dd>Move between items of the left rail</dd>
        <dt><span class="eb-kbd">Enter</span></dt>
        <dd>Send a question (<span class="eb-kbd">Shift</span> <span class="eb-kbd">Enter</span> for a new line)</dd>
        <dt><span class="eb-kbd">Esc</span></dt>
        <dd>Close a dialog, menu or side panel</dd>
      </dl>
    </div>
    <div class="eb-dialog__footer">
      <button type="button" class="eb-btn eb-btn--primary" (click)="ref.close()">Done</button>
    </div>
  </div>`,
})
export class ShortcutsDialogComponent {
  protected readonly ref = inject(DialogRef);
  protected readonly mod = /Mac|iPhone|iPad/.test(globalThis.navigator?.platform ?? '') ? '⌘' : 'Ctrl';
}
