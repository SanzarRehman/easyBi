import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { TileType } from '@core/api/models';
import { renderMarkdown } from '@shared/text/markdown';

export interface TileDialogData {
  type: TileType;
  titleOverride: string | null;
  markdown: string | null;
  /** Report name, shown as the title placeholder. */
  defaultTitle?: string;
}

export interface TileDialogResult {
  titleOverride: string | null;
  markdown: string | null;
}

/** Tile settings: title override; for text tiles the Markdown with a live (sanitized) preview. */
@Component({
  selector: 'eb-tile-dialog',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<form class="eb-dialog" (submit)="$event.preventDefault(); done()" aria-labelledby="tile-dialog-title">
    <div class="eb-dialog__header"><h2 id="tile-dialog-title">{{ data.type === 'TEXT' ? 'Text tile' : 'Tile settings' }}</h2></div>
    <div class="eb-dialog__body eb-stack">
      <div class="eb-field">
        <label for="tile-title">Title <span class="eb-subtle">(optional)</span></label>
        <input id="tile-title" class="eb-input" maxlength="200" [placeholder]="data.defaultTitle ?? ''" [value]="title()" (input)="title.set($any($event.target).value)" />
      </div>
      @if (data.type === 'TEXT') {
        <div class="split">
          <div class="eb-field">
            <label for="tile-markdown">Text (Markdown: # heading, **bold**, *italic*, - lists, [link](https://…))</label>
            <textarea id="tile-markdown" class="eb-textarea md" rows="10" maxlength="20000" [value]="markdown()" (input)="markdown.set($any($event.target).value)"></textarea>
          </div>
          <div class="eb-field">
            <span class="eb-field__label" id="tile-preview-label">Preview</span>
            <div class="preview" aria-labelledby="tile-preview-label" [innerHTML]="preview()"></div>
          </div>
        </div>
      }
    </div>
    <div class="eb-dialog__footer">
      <button type="button" class="eb-btn" (click)="ref.close()">Cancel</button>
      <button type="submit" class="eb-btn eb-btn--primary">Done</button>
    </div>
  </form>`,
  styles: `
    .split {
      display: grid;
      grid-template-columns: 1fr 1fr;
      gap: var(--eb-space-3);
    }
    .md {
      font-family: var(--eb-font-mono);
      font-size: var(--eb-fs-sm);
    }
    .preview {
      min-height: 100%;
      padding: var(--eb-space-2) var(--eb-space-3);
      border: 1px dashed var(--eb-border);
      border-radius: var(--eb-radius);
      overflow: auto;
    }
    @media (max-width: 700px) {
      .split {
        grid-template-columns: 1fr;
      }
    }
  `,
})
export class TileDialogComponent {
  protected readonly ref = inject<DialogRef<TileDialogResult>>(DialogRef);
  protected readonly data = inject<TileDialogData>(DIALOG_DATA);
  protected readonly title = signal(this.data.titleOverride ?? '');
  protected readonly markdown = signal(this.data.markdown ?? '');
  protected readonly preview = computed(() => renderMarkdown(this.markdown()));

  done(): void {
    this.ref.close({
      titleOverride: this.title().trim() || null,
      markdown: this.data.type === 'TEXT' ? this.markdown() : null,
    });
  }
}
