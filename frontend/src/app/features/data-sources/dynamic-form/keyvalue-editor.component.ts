import { ChangeDetectionStrategy, Component, ElementRef, inject, input, model } from '@angular/core';
import { IconComponent } from '@shared/components/icon/icon.component';
import { KeyValueRow } from './field-rules';

/** Name/value pairs (headers, query parameters): one row per entry, add and remove buttons. */
@Component({
  selector: 'eb-keyvalue-editor',
  imports: [IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<div class="kv" role="group" [attr.aria-labelledby]="labelledBy()" [attr.aria-describedby]="describedBy()">
    @for (row of rows(); track $index; let i = $index) {
      <div class="row">
        <input
          class="eb-input eb-input--sm"
          [id]="idPrefix() + '-key-' + i"
          [value]="row.key"
          [disabled]="disabled()"
          [attr.aria-label]="label() + ' name ' + (i + 1)"
          placeholder="Name"
          autocomplete="off"
          spellcheck="false"
          (input)="edit(i, 'key', $any($event.target).value)"
        />
        <input
          class="eb-input eb-input--sm"
          [value]="row.value"
          [disabled]="disabled()"
          [attr.aria-label]="label() + ' value ' + (i + 1)"
          placeholder="Value"
          autocomplete="off"
          spellcheck="false"
          (input)="edit(i, 'value', $any($event.target).value)"
        />
        <button type="button" class="eb-btn eb-btn--ghost eb-btn--sm eb-btn--icon" [disabled]="disabled()" [attr.aria-label]="'Remove ' + label() + ' ' + (row.key || i + 1)" (click)="remove(i)">
          <eb-icon name="x" [size]="14" />
        </button>
      </div>
    }
    <button type="button" class="eb-btn eb-btn--ghost eb-btn--sm add" [disabled]="disabled()" (click)="add()"><eb-icon name="plus" [size]="14" /> Add {{ noun() }}</button>
  </div>`,
  styles: `
    .kv {
      display: flex;
      flex-direction: column;
      gap: var(--eb-space-1);
    }
    .row {
      display: grid;
      grid-template-columns: minmax(0, 1fr) minmax(0, 1.4fr) auto;
      gap: var(--eb-space-1);
    }
    .add {
      align-self: flex-start;
    }
  `,
})
export class KeyValueEditorComponent {
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  readonly rows = model<KeyValueRow[]>([]);
  readonly label = input('Entry');
  readonly idPrefix = input('kv');
  readonly labelledBy = input<string | null>(null);
  readonly describedBy = input<string | null>(null);
  readonly disabled = input(false);

  protected noun(): string {
    return this.label().toLowerCase().replace(/s$/, '') || 'entry';
  }

  edit(index: number, part: keyof KeyValueRow, value: string): void {
    this.rows.update((rows) => rows.map((r, i) => (i === index ? { ...r, [part]: value } : r)));
  }

  add(): void {
    const index = this.rows().length;
    this.rows.update((rows) => [...rows, { key: '', value: '' }]);
    setTimeout(() => this.host.nativeElement.querySelector<HTMLInputElement>(`#${CSS.escape(this.idPrefix())}-key-${index}`)?.focus());
  }

  remove(index: number): void {
    this.rows.update((rows) => rows.filter((_, i) => i !== index));
  }
}
