import { ChangeDetectionStrategy, Component, ElementRef, computed, input, model, signal, viewChild } from '@angular/core';
import { ApiFieldError, FieldDataType } from '@core/api/models';
import { IconComponent } from '@shared/components/icon/icon.component';
import { IconName } from '@shared/components/icon/icons';
import {
  CompletionContext,
  FORMULA_FUNCTIONS,
  FormulaField,
  FormulaFunction,
  applyCompletion,
  completionContext,
  enclosingCall,
  errorSegments,
  lineColumn,
  matchFields,
  matchFunctions,
} from './formula-language';

interface Suggestion {
  kind: 'field' | 'function';
  value: string;
  label: string;
  detail: string;
  icon: IconName;
}

const TYPE_ICONS: Record<FieldDataType, IconName> = { NUMBER: 'hash', DATE: 'calendar', TIMESTAMP: 'calendar', BOOLEAN: 'check', TEXT: 'text' };

let nextId = 0;

/**
 * A formula editor on a plain textarea: monospace, field autocomplete after `[`, function autocomplete with the
 * signature and a short help while typing a word, signature help inside a call, and the server's error span
 * underlined (an overlay behind the transparent textarea renders the same text, with the span marked).
 * The parent validates (debounced) and passes the errors in; this component never calls the API.
 */
@Component({
  selector: 'eb-formula-editor',
  imports: [IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<div class="editor" [class.has-error]="errors().length > 0" [class.disabled]="disabled()">
      <div class="backdrop" #backdrop aria-hidden="true">
        @for (s of segments(); track $index) {
          @if (s.error) {
            <mark class="err" data-test="formula-error-span" [title]="s.error">{{ s.text }}</mark>
          } @else {
            <span>{{ s.text }}</span>
          }
        }
        <span>{{ trailer() }}</span>
      </div>
      <textarea
        #area
        class="input"
        data-test="formula-input"
        [id]="inputId()"
        rows="4"
        spellcheck="false"
        autocomplete="off"
        autocapitalize="off"
        role="combobox"
        aria-autocomplete="list"
        aria-haspopup="listbox"
        [attr.aria-label]="ariaLabel()"
        [attr.aria-expanded]="open()"
        [attr.aria-controls]="listId"
        [attr.aria-activedescendant]="open() ? listId + '-' + active() : null"
        [attr.aria-invalid]="errors().length > 0"
        [attr.aria-describedby]="describedBy()"
        [placeholder]="placeholder()"
        [disabled]="disabled()"
        [value]="value()"
        (input)="onInput()"
        (keydown)="onKeydown($event)"
        (keyup)="onKeyup($event)"
        (click)="refresh()"
        (scroll)="syncScroll()"
        (blur)="onBlur()"
      ></textarea>
    </div>
    @if (open()) {
      <ul class="suggestions" role="listbox" [id]="listId" data-test="formula-suggestions" [attr.aria-label]="context()?.kind === 'field' ? 'Fields' : 'Functions'">
        @for (s of suggestions(); track s.kind + s.value; let i = $index) {
          <li role="option" [id]="listId + '-' + i" [attr.aria-selected]="i === active()" [class.active]="i === active()" (mousedown)="$event.preventDefault(); accept(i)" (mouseenter)="active.set(i)">
            <eb-icon [name]="s.icon" [size]="13" />
            <span class="s-label">{{ s.label }}</span>
            <span class="s-detail eb-truncate">{{ s.detail }}</span>
          </li>
        }
      </ul>
    }
    <div class="help" [id]="helpId" aria-live="polite">
      @if (helpFunction(); as f) {
        <code class="sig">{{ f.signature }}</code> <span class="eb-subtle">{{ f.help }}</span>
      } @else {
        <span class="eb-subtle">Type <kbd class="eb-kbd">[</kbd> for fields; functions complete as you type (<kbd class="eb-kbd">Ctrl</kbd> + <kbd class="eb-kbd">Space</kbd> lists them).</span>
      }
    </div>
    @if (errors().length) {
      <ul class="errors" [id]="errorsId" data-test="formula-errors">
        @for (e of errors(); track $index) {
          <li data-test="formula-error"><eb-icon name="x-circle" [size]="12" /> {{ e.message }}@if (where(e); as w) { <span class="eb-subtle"> ({{ w }})</span> }</li>
        }
      </ul>
    }`,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--eb-space-1);
      position: relative;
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
      &.disabled {
        background: var(--eb-surface-2);
      }
    }
    .backdrop,
    .input {
      margin: 0;
      padding: var(--eb-space-2);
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
    }
    .input {
      position: relative;
      display: block;
      width: 100%;
      min-height: 96px;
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
    .suggestions {
      max-height: 220px;
      overflow: auto;
      margin: 0;
      padding: var(--eb-space-1);
      list-style: none;
      border: 1px solid var(--eb-border);
      border-radius: var(--eb-radius);
      background: var(--eb-surface);
      box-shadow: var(--eb-shadow-md);
      li {
        display: flex;
        align-items: center;
        gap: var(--eb-space-2);
        min-height: 28px;
        padding: 0 var(--eb-space-2);
        border-radius: var(--eb-radius-sm);
        cursor: pointer;
        &.active {
          background: var(--eb-accent-subtle);
          color: var(--eb-accent-text);
        }
      }
    }
    .s-label {
      font-family: var(--eb-font-mono);
      font-size: var(--eb-fs-sm);
      white-space: nowrap;
    }
    .s-detail {
      flex: 1;
      min-width: 0;
      font-size: var(--eb-fs-xs);
      color: var(--eb-text-3);
      text-align: right;
    }
    .help {
      min-height: 18px;
      font-size: var(--eb-fs-xs);
    }
    .sig {
      font-family: var(--eb-font-mono);
      color: var(--eb-accent-text);
    }
    .errors {
      margin: 0;
      padding: 0;
      list-style: none;
      color: var(--eb-danger);
      font-size: var(--eb-fs-sm);
      li {
        display: flex;
        align-items: baseline;
        gap: var(--eb-space-1);
      }
    }
  `,
})
export class FormulaEditorComponent {
  readonly value = model('');
  readonly fields = input<readonly FormulaField[]>([]);
  /** Problems of this formula (from the server); the first with a position is underlined. */
  readonly errors = input<readonly ApiFieldError[]>([]);
  readonly inputId = input(`eb-formula-${nextId}`);
  readonly ariaLabel = input<string | null>(null);
  readonly placeholder = input('e.g. SUM([revenue]) - SUM([cost])');
  readonly disabled = input(false);
  /** Extra ids for aria-describedby (a hint outside the editor). */
  readonly hintId = input<string | null>(null);

  private readonly uid = nextId++;
  protected readonly listId = `eb-formula-list-${this.uid}`;
  protected readonly helpId = `eb-formula-help-${this.uid}`;
  protected readonly errorsId = `eb-formula-errors-${this.uid}`;

  private readonly area = viewChild.required<ElementRef<HTMLTextAreaElement>>('area');
  private readonly backdrop = viewChild.required<ElementRef<HTMLElement>>('backdrop');

  protected readonly caret = signal(0);
  protected readonly context = signal<CompletionContext | null>(null);
  protected readonly active = signal(0);
  private readonly dismissed = signal(false);
  private readonly forced = signal(false);

  protected readonly segments = computed(() => errorSegments(this.value(), this.errors()));
  /** Keeps the overlay as tall as the textarea when the text ends with a line break. */
  protected readonly trailer = computed(() => (this.value().endsWith('\n') ? ' ' : ''));
  protected readonly describedBy = computed(() => [this.hintId(), this.helpId, this.errors().length ? this.errorsId : null].filter(Boolean).join(' '));

  protected readonly suggestions = computed<Suggestion[]>(() => {
    const ctx = this.context();
    if (ctx?.kind === 'field') {
      return matchFields(this.fields(), ctx.query).map((f) => ({
        kind: 'field',
        value: f.name,
        label: f.label,
        detail: f.calculated ? `fx ${f.name}` : f.name,
        icon: f.calculated ? 'formula' : f.dataType ? TYPE_ICONS[f.dataType] : 'text',
      }));
    }
    const functions = ctx ? matchFunctions(ctx.query) : this.forced() ? [...FORMULA_FUNCTIONS] : [];
    return functions.map((f) => ({ kind: 'function', value: f.name, label: f.signature, detail: f.aggregate ? 'aggregate' : '', icon: f.aggregate ? 'sigma' : 'formula' }));
  });
  protected readonly open = computed(() => !this.disabled() && !this.dismissed() && this.suggestions().length > 0);

  /** The function highlighted in the list, else the call the caret is in. */
  protected readonly helpFunction = computed<FormulaFunction | null>(() => {
    const list = this.suggestions();
    if (this.open() && list[this.active()]?.kind === 'function') {
      return FORMULA_FUNCTIONS.find((f) => f.name === list[this.active()].value) ?? null;
    }
    return enclosingCall(this.value(), this.caret());
  });

  protected where(e: ApiFieldError): string | null {
    if (e.position === null) return null;
    const { line, column } = lineColumn(this.value(), e.position);
    return this.value().includes('\n') ? `line ${line}, column ${column}` : `at character ${e.position + 1}`;
  }

  protected onInput(): void {
    this.value.set(this.area().nativeElement.value);
    this.dismissed.set(false);
    this.forced.set(false);
    this.refresh();
  }

  /** Recomputes the completion context from the caret. */
  refresh(): void {
    const el = this.area().nativeElement;
    const caret = el.selectionStart ?? el.value.length;
    this.caret.set(caret);
    const ctx = completionContext(el.value, caret);
    const before = this.context();
    this.context.set(ctx);
    if (!before || !ctx || before.kind !== ctx.kind || before.start !== ctx.start) this.active.set(0);
    else this.active.update((i) => Math.min(i, Math.max(0, this.suggestions().length - 1)));
  }

  protected onKeydown(event: KeyboardEvent): void {
    if ((event.ctrlKey || event.metaKey) && event.key === ' ') {
      event.preventDefault();
      this.dismissed.set(false);
      this.forced.set(true);
      this.refresh();
      return;
    }
    if (!this.open()) return;
    const count = this.suggestions().length;
    switch (event.key) {
      case 'ArrowDown':
        event.preventDefault();
        this.active.update((i) => (i + 1) % count);
        break;
      case 'ArrowUp':
        event.preventDefault();
        this.active.update((i) => (i - 1 + count) % count);
        break;
      case 'Enter':
      case 'Tab':
        event.preventDefault();
        this.accept(this.active());
        break;
      case 'Escape':
        event.preventDefault();
        event.stopPropagation(); // close the list, not the dialog around the editor
        this.dismissed.set(true);
        break;
    }
  }

  protected onKeyup(event: KeyboardEvent): void {
    if (['ArrowLeft', 'ArrowRight', 'Home', 'End'].includes(event.key)) this.refresh();
  }

  protected onBlur(): void {
    this.dismissed.set(true);
  }

  /** Inserts suggestion `index` at the caret's context. */
  accept(index: number): void {
    const s = this.suggestions()[index];
    if (!s) return;
    const el = this.area().nativeElement;
    const ctx = this.context() ?? { kind: 'function' as const, start: el.selectionStart ?? 0, end: el.selectionEnd ?? 0, query: '' };
    const edit = applyCompletion(el.value, ctx, s.value);
    el.value = edit.text;
    el.focus();
    el.setSelectionRange(edit.caret, edit.caret);
    this.value.set(edit.text);
    this.forced.set(false);
    this.refresh();
    // After a field or a completed call there is nothing more to suggest until the next keystroke.
    this.dismissed.set(true);
  }

  protected syncScroll(): void {
    this.backdrop().nativeElement.scrollTop = this.area().nativeElement.scrollTop;
  }

  focus(): void {
    this.area().nativeElement.focus();
  }
}
