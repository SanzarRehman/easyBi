import { ChangeDetectionStrategy, Component, ElementRef, computed, input, model, output, viewChild } from '@angular/core';
import { ApiFieldError } from '@core/api/models';
import { IconComponent } from '@shared/components/icon/icon.component';
import { errorSegments, lineColumn } from '@shared/formula/formula-language';

let nextId = 0;

/** "line 2, column 5" for multi-line text, else "at character 6" (positions are 0-based offsets). */
export function sqlErrorPlace(text: string, position: number | null): string | null {
  if (position === null || position < 0) return null;
  if (!text.includes('\n')) return `at character ${position + 1}`;
  const { line, column } = lineColumn(text, position);
  return `line ${line}, column ${column}`;
}

/**
 * A monospace SQL editor on a plain textarea (no editor library). The server's error position is underlined: a
 * backdrop behind the transparent textarea renders the same text with the character at `position` marked (the
 * formula editor's approach). Errors are listed below with their code and place. Ctrl/Cmd + Enter asks for a check.
 * The parent validates and passes the errors in; this component never calls the API.
 */
@Component({
  selector: 'eb-sql-editor',
  imports: [IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<div class="editor" [class.has-error]="errors().length > 0" [class.readonly]="readonly()">
      <div class="backdrop" #backdrop aria-hidden="true">
        @for (s of segments(); track $index) {
          @if (s.error) {
            <mark class="err" data-test="sql-error-span" [title]="s.error">{{ s.text }}</mark>
          } @else {
            <span>{{ s.text }}</span>
          }
        }
        <span>{{ trailer() }}</span>
      </div>
      <textarea
        #area
        class="input"
        data-test="sql-input"
        [id]="inputId()"
        [rows]="rows()"
        spellcheck="false"
        autocomplete="off"
        autocapitalize="off"
        [attr.aria-label]="ariaLabel()"
        [attr.aria-invalid]="errors().length > 0"
        [attr.aria-describedby]="describedBy()"
        [attr.maxlength]="maxLength()"
        [placeholder]="placeholder()"
        [readOnly]="readonly()"
        [value]="value()"
        (input)="onInput()"
        (keydown)="onKeydown($event)"
        (scroll)="syncScroll()"
      ></textarea>
    </div>
    @if (errors().length) {
      <ul class="errors" [id]="errorsId" data-test="sql-errors" role="alert">
        @for (e of errors(); track $index) {
          <li data-test="sql-error">
            <eb-icon name="x-circle" [size]="12" />
            <span>
              @if (e.code) {
                <code class="code">{{ e.code }}</code>
              }
              {{ e.message }}@if (place(e); as p) {
                <span class="eb-subtle"> ({{ p }})</span>
              }
            </span>
          </li>
        }
      </ul>
    }`,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--eb-space-1);
    }
    .editor {
      position: relative;
      border: 1px solid var(--eb-border-strong);
      border-radius: var(--eb-radius);
      background: var(--eb-surface);
      &:focus-within {
        border-color: var(--eb-focus);
        box-shadow: 0 0 0 3px var(--eb-accent-subtle-2);
      }
      &.has-error {
        border-color: var(--eb-danger);
      }
      &.readonly {
        background: var(--eb-surface-2);
      }
    }
    .backdrop,
    .input {
      margin: 0;
      padding: var(--eb-space-3);
      font-family: var(--eb-font-mono);
      font-size: var(--eb-fs-sm);
      line-height: 1.6;
      letter-spacing: normal;
      white-space: pre-wrap;
      overflow-wrap: anywhere;
      tab-size: 2;
    }
    .backdrop {
      position: absolute;
      inset: 0;
      overflow: hidden;
      color: transparent;
      pointer-events: none;
    }
    .err {
      color: transparent;
      background: var(--eb-danger-bg);
      text-decoration: underline wavy var(--eb-danger);
      text-decoration-skip-ink: none;
      text-underline-offset: 3px;
      border-radius: 2px;
      box-shadow: inset 2px 0 0 var(--eb-danger);
    }
    .input {
      position: relative;
      display: block;
      width: 100%;
      min-height: 180px;
      border: 0;
      background: transparent;
      color: var(--eb-text);
      resize: vertical;
      outline: none;
      &:focus,
      &:focus-visible {
        box-shadow: none;
      }
    }
    .errors {
      display: flex;
      flex-direction: column;
      gap: var(--eb-space-1);
      margin: 0;
      padding: 0;
      list-style: none;
      color: var(--eb-danger);
      font-size: var(--eb-fs-sm);
      li {
        display: flex;
        align-items: baseline;
        gap: var(--eb-space-1);
        overflow-wrap: anywhere;
      }
    }
    .code {
      margin-right: var(--eb-space-1);
      padding: 0 var(--eb-space-1);
      border-radius: var(--eb-radius-sm);
      background: var(--eb-danger-bg);
      font-family: var(--eb-font-mono);
      font-size: var(--eb-fs-xs);
    }
  `,
})
export class SqlEditorComponent {
  readonly value = model('');
  /** Errors of the last check or save; the first one with a `position` is underlined. */
  readonly errors = input<readonly ApiFieldError[]>([]);
  readonly readonly = input(false);
  readonly placeholder = input('SELECT …');
  readonly ariaLabel = input<string | null>(null);
  readonly inputId = input(`eb-sql-${nextId}`);
  /** Ids of hints outside the editor that describe it. */
  readonly hintId = input<string | null>(null);
  readonly maxLength = input<number | null>(null);
  readonly rows = input(10);
  /** Ctrl/Cmd + Enter. */
  readonly check = output<void>();

  private readonly uid = nextId++;
  protected readonly errorsId = `eb-sql-errors-${this.uid}`;
  private readonly area = viewChild.required<ElementRef<HTMLTextAreaElement>>('area');
  private readonly backdrop = viewChild.required<ElementRef<HTMLElement>>('backdrop');

  protected readonly segments = computed(() => errorSegments(this.value(), this.errors()));
  /** Keeps the overlay as tall as the textarea when the text ends with a line break. */
  protected readonly trailer = computed(() => (this.value().endsWith('\n') ? ' ' : ''));
  protected readonly describedBy = computed(() => [this.hintId(), this.errors().length ? this.errorsId : null].filter(Boolean).join(' ') || null);

  protected place(e: ApiFieldError): string | null {
    return sqlErrorPlace(this.value(), e.position);
  }

  protected onInput(): void {
    this.value.set(this.area().nativeElement.value);
  }

  protected onKeydown(event: KeyboardEvent): void {
    if ((event.ctrlKey || event.metaKey) && event.key === 'Enter') {
      event.preventDefault();
      this.check.emit();
    }
  }

  protected syncScroll(): void {
    this.backdrop().nativeElement.scrollTop = this.area().nativeElement.scrollTop;
  }

  focus(): void {
    this.area().nativeElement.focus();
  }

  /** Puts the caret on the error position (after a failed check) so the user lands on it. */
  focusPosition(position: number): void {
    const el = this.area().nativeElement;
    el.focus();
    const at = Math.max(0, Math.min(position, el.value.length));
    el.setSelectionRange(at, at);
  }
}
