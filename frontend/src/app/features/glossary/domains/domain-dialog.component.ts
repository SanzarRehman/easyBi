import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { GlossaryApi } from '@core/api/glossary-api.service';
import { DomainRequest, DomainView } from '@core/api/glossary-models';
import { errorMessage } from '@core/http/api-error';
import { IconComponent } from '@shared/components/icon/icon.component';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { descendantIds, domainTree, flattenTree } from '../glossary-meta';

export type DomainDialogMode = 'create' | 'rename' | 'move';

export interface DomainDialogData {
  mode: DomainDialogMode;
  domains: DomainView[];
  /** The domain to rename or move. */
  domain?: DomainView;
  /** Pre-selected parent of a new domain. */
  parentId?: number | null;
}

const TITLES: Record<DomainDialogMode, string> = { create: 'New domain', rename: 'Rename domain', move: 'Move domain' };

/** Create, rename or move a glossary domain. Closes with the saved domain; 400 and 409 messages show inline. */
@Component({
  selector: 'eb-domain-dialog',
  imports: [IconComponent, SpinnerComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<form class="eb-dialog" (submit)="$event.preventDefault(); save()" aria-labelledby="domain-dialog-title" novalidate>
    <div class="eb-dialog__header"><h2 id="domain-dialog-title">{{ title }}{{ data.domain ? ' “' + data.domain.name + '”' : '' }}</h2></div>
    <div class="eb-dialog__body eb-stack">
      @if (data.mode !== 'move') {
        <div class="eb-field">
          <label for="domain-name">Name</label>
          <input id="domain-name" class="eb-input" maxlength="200" required [value]="name()" (input)="name.set($any($event.target).value)" />
        </div>
        @if (data.mode === 'create') {
          <div class="eb-field">
            <label for="domain-key">Key <span class="eb-subtle">(optional)</span></label>
            <input id="domain-key" class="eb-input eb-mono" maxlength="80" placeholder="Derived from the name" [value]="key()" (input)="key.set($any($event.target).value)" />
            <span class="eb-field__hint">A stable id for import and export; it cannot change later.</span>
          </div>
        }
        <div class="eb-field">
          <label for="domain-description">Description <span class="eb-subtle">(optional)</span></label>
          <textarea id="domain-description" class="eb-textarea" rows="3" maxlength="2000" [value]="description()" (input)="description.set($any($event.target).value)"></textarea>
        </div>
      }
      @if (data.mode !== 'rename') {
        <div class="eb-field">
          <label for="domain-parent">Parent domain</label>
          <select id="domain-parent" class="eb-select" (change)="parentId.set(toId($any($event.target).value))">
            <option value="" [selected]="parentId() === null">None (top level)</option>
            @for (o of parentOptions(); track o.id) {
              <option [value]="o.id" [selected]="o.id === parentId()">{{ o.label }}</option>
            }
          </select>
        </div>
      }
      @if (error(); as message) {
        <div class="eb-banner eb-banner--danger" role="alert">
          <eb-icon name="alert" />
          <div class="eb-banner__body">{{ message }}</div>
        </div>
      }
    </div>
    <div class="eb-dialog__footer">
      <button type="button" class="eb-btn" (click)="ref.close()">Cancel</button>
      <button type="submit" class="eb-btn eb-btn--primary" [disabled]="saving()">
        @if (saving()) {
          <eb-spinner [size]="12" />
        }
        {{ data.mode === 'create' ? 'Create domain' : data.mode === 'move' ? 'Move' : 'Save' }}
      </button>
    </div>
  </form>`,
})
export class DomainDialogComponent {
  protected readonly ref = inject<DialogRef<DomainView>>(DialogRef);
  protected readonly data = inject<DomainDialogData>(DIALOG_DATA);
  private readonly api = inject(GlossaryApi);

  protected readonly title = TITLES[this.data.mode];
  protected readonly name = signal(this.data.domain?.name ?? '');
  protected readonly key = signal('');
  protected readonly description = signal(this.data.domain?.description ?? '');
  protected readonly parentId = signal<number | null>(this.data.domain ? (this.data.domain.parent?.id ?? null) : (this.data.parentId ?? null));
  protected readonly saving = signal(false);
  protected readonly error = signal<string | null>(null);

  /** Every domain, indented, except the one being moved and its sub-domains. */
  protected readonly parentOptions = computed(() => {
    const excluded = this.data.domain ? descendantIds(this.data.domains, this.data.domain.id) : new Set<number>();
    return flattenTree(domainTree(this.data.domains))
      .filter((n) => !excluded.has(n.domain.id))
      .map((n) => ({ id: n.domain.id, label: `${' '.repeat(n.depth)}${n.domain.name}` }));
  });

  protected toId(value: string): number | null {
    return value ? Number(value) : null;
  }

  save(): void {
    const name = this.name().trim();
    if (!name) {
      this.error.set('Give the domain a name.');
      return;
    }
    const request: DomainRequest = {
      name,
      description: this.description().trim() || null,
      ownerId: this.data.domain?.owner?.id ?? null,
      parentId: this.parentId(),
    };
    const key = this.key().trim();
    if (key) request.key = key;
    this.saving.set(true);
    this.error.set(null);
    const call = this.data.domain
      ? this.api.updateDomain(this.data.domain.id, request, { silent: true })
      : this.api.createDomain(request, { silent: true });
    call.subscribe({
      next: (saved) => this.ref.close(saved),
      error: (e: unknown) => {
        this.saving.set(false);
        this.error.set(errorMessage(e));
      },
    });
  }
}
