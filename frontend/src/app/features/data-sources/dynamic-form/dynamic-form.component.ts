import { NgTemplateOutlet } from '@angular/common';
import { ChangeDetectionStrategy, Component, ElementRef, computed, effect, inject, input, model, signal, untracked } from '@angular/core';
import { FieldDescriptor } from '@core/api/connection-models';
import { IconComponent } from '@shared/components/icon/icon.component';
import { FieldErrors, FieldValue, FormValues, KeyValueRow, SecretMode, SecretStates, visibleNames } from './field-rules';
import { KeyValueEditorComponent } from './keyvalue-editor.component';

/**
 * Generic settings form rendered from field descriptors: every kind (text, textarea, number, password, select,
 * boolean, list, keyvalue, file), `showWhen`, required marks, help, defaults and an "Advanced" fold. Stored
 * secrets show "Set" with Change / Clear and stay out of the request unless changed (see field-rules.ts).
 */
@Component({
  selector: 'eb-dynamic-form',
  imports: [NgTemplateOutlet, IconComponent, KeyValueEditorComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './dynamic-form.component.html',
  styleUrl: './dynamic-form.component.scss',
})
export class DynamicFormComponent {
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);

  readonly fields = input.required<readonly FieldDescriptor[]>();
  readonly values = model.required<FormValues>();
  readonly secrets = model<SecretStates>({});
  readonly errors = input<FieldErrors>({});
  /** Show errors of every field (after a save or test attempt); before that only of fields the user left. */
  readonly showErrors = input(false);
  readonly idPrefix = input('field');
  readonly disabled = input(false);

  protected readonly touched = signal<ReadonlySet<string>>(new Set());
  protected readonly advancedOpen = signal(false);
  private readonly visible = computed(() => visibleNames(this.fields(), this.values()));
  protected readonly basic = computed(() => this.fields().filter((f) => !f.advanced && this.visible().has(f.name)));
  protected readonly advanced = computed(() => this.fields().filter((f) => f.advanced && this.visible().has(f.name)));

  constructor() {
    // An error in a folded advanced field opens the fold, so it can be seen and fixed.
    effect(() => {
      const errors = this.errors();
      if (this.showErrors() && this.advanced().some((f) => errors[f.name])) untracked(() => this.advancedOpen.set(true));
    });
  }

  protected id(f: FieldDescriptor): string {
    return `${this.idPrefix()}-${f.name}`;
  }

  protected error(f: FieldDescriptor): string | null {
    const message = this.errors()[f.name];
    return message && (this.showErrors() || this.touched().has(f.name)) ? message : null;
  }

  protected describedBy(f: FieldDescriptor): string | null {
    const ids = [f.help ? `${this.id(f)}-help` : null, this.error(f) ? `${this.id(f)}-error` : null].filter(Boolean);
    return ids.length ? ids.join(' ') : null;
  }

  protected text(f: FieldDescriptor): string {
    const v = this.values()[f.name];
    return typeof v === 'string' ? v : '';
  }

  protected checked(f: FieldDescriptor): boolean {
    return this.values()[f.name] === true;
  }

  protected rows(f: FieldDescriptor): KeyValueRow[] {
    const v = this.values()[f.name];
    return Array.isArray(v) ? v : [];
  }

  protected fileName(f: FieldDescriptor): string | null {
    const v = this.values()[f.name];
    return v instanceof File ? v.name : null;
  }

  protected placeholder(f: FieldDescriptor): string {
    return f.defaultValue === null || f.defaultValue === undefined || typeof f.defaultValue === 'object' ? '' : String(f.defaultValue);
  }

  /** File extensions named in the help text (".csv, .tsv or .txt") become the picker's filter. */
  protected accept(f: FieldDescriptor): string | null {
    const found = (f.help ?? '').match(/\.[a-z0-9]{2,5}\b/gi);
    return found ? found.join(',') : null;
  }

  protected wide(f: FieldDescriptor): boolean {
    return f.kind === 'textarea' || f.kind === 'keyvalue' || f.kind === 'list' || f.kind === 'file';
  }

  protected secretMode(f: FieldDescriptor): SecretMode | null {
    const state = this.secrets()[f.name];
    return state?.stored ? state.mode : null;
  }

  protected showRequired(f: FieldDescriptor): boolean {
    return f.required && f.kind !== 'boolean' && this.secretMode(f) !== 'keep';
  }

  set(name: string, value: FieldValue): void {
    this.values.update((v) => ({ ...v, [name]: value }));
  }

  protected leave(name: string): void {
    if (!this.touched().has(name)) this.touched.update((s) => new Set(s).add(name));
  }

  protected pickFile(f: FieldDescriptor, input: HTMLInputElement): void {
    this.set(f.name, input.files?.[0] ?? null);
    this.leave(f.name);
  }

  /** Stored secret: keep it, type a new one (focus moves to the input) or remove it. */
  setSecretMode(f: FieldDescriptor, mode: SecretMode): void {
    this.secrets.update((s) => ({ ...s, [f.name]: { stored: true, mode } }));
    if (mode !== 'change') this.set(f.name, '');
    const target = mode === 'change' ? this.id(f) : `${this.id(f)}-change`;
    setTimeout(() => this.host.nativeElement.querySelector<HTMLElement>(`#${CSS.escape(target)}`)?.focus());
  }
}
