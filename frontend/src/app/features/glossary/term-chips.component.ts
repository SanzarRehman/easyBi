import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { GlossaryApi } from '@core/api/glossary-api.service';
import { TargetType, TermForObject } from '@core/api/glossary-models';
import { AuthService } from '@core/auth/auth.service';
import { GLOSSARY_READERS } from '@core/auth/roles';
import { IconComponent } from '@shared/components/icon/icon.component';
import { catchError, of } from 'rxjs';

export interface TermChip {
  termId: number;
  name: string;
  definition: string;
  certified: boolean;
  /** Parts of the object the term is mapped to (column or field names); empty when mapped to the object itself. */
  parts: string[];
}

let nextId = 0;

/** Approved terms once each, with the columns or fields they are mapped through. */
export function termChips(found: readonly TermForObject[]): TermChip[] {
  const chips = new Map<number, TermChip>();
  for (const t of found) {
    if (t.status !== 'APPROVED') continue;
    const chip = chips.get(t.termId) ?? { termId: t.termId, name: t.name, definition: t.definition, certified: t.certified, parts: [] };
    const m = t.mapping;
    const part = m.targetType === 'COLUMN' ? m.label.split('.').pop() : m.targetType === 'DATASET_FIELD' ? m.field : null;
    if (part && !chip.parts.includes(part)) chip.parts.push(part);
    chips.set(t.termId, chip);
  }
  return [...chips.values()].sort((a, b) => a.name.localeCompare(b.name));
}

/**
 * Business terms mapped to a catalog table or column, or a dataset or field (reverse lookup). Each chip links to the
 * term and shows its definition on hover or focus. Renders nothing for users who cannot read the glossary (VIEWER),
 * on any error, and when no approved term is mapped.
 */
@Component({
  selector: 'eb-term-chips',
  imports: [RouterLink, IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `@if (chips().length) {
    <div class="terms" role="group" aria-label="Business terms">
      <span class="label"><eb-icon name="book" [size]="13" /> Business terms</span>
      @for (c of chips(); track c.termId) {
        <span class="chip-wrap">
          <a class="chip" [routerLink]="['/glossary/terms', c.termId]" [attr.aria-describedby]="uid + '-' + c.termId" data-test="term-chip">
            @if (c.certified) {
              <eb-icon name="badge" [size]="12" label="Certified" />
            }
            {{ c.name }}
            @if (c.parts.length) {
              <span class="parts">· {{ c.parts.join(', ') }}</span>
            }
          </a>
          <span class="tip" role="tooltip" [id]="uid + '-' + c.termId">{{ c.definition }}</span>
        </span>
      }
    </div>
  }`,
  styles: `
    :host {
      display: block;
    }
    .terms {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--eb-space-1) var(--eb-space-2);
    }
    .label {
      display: inline-flex;
      align-items: center;
      gap: 4px;
      color: var(--eb-text-3);
      font-size: var(--eb-fs-xs);
      font-weight: var(--eb-fw-semibold);
    }
    .chip-wrap {
      position: relative;
    }
    .chip {
      display: inline-flex;
      align-items: center;
      gap: 4px;
      height: 22px;
      padding: 0 var(--eb-space-2);
      border-radius: var(--eb-radius-pill);
      background: var(--eb-accent-subtle);
      color: var(--eb-accent-text);
      font-size: var(--eb-fs-sm);
      font-weight: var(--eb-fw-medium);
      text-decoration: none;
      &:hover {
        background: var(--eb-accent-subtle-2);
      }
    }
    .parts {
      color: var(--eb-text-2);
      font-weight: var(--eb-fw-regular);
    }
    .tip {
      position: absolute;
      z-index: var(--eb-z-dropdown);
      top: calc(100% + 6px);
      left: 0;
      width: max-content;
      max-width: 320px;
      padding: var(--eb-space-2) var(--eb-space-3);
      border: 1px solid var(--eb-border);
      border-radius: var(--eb-radius);
      background: var(--eb-surface);
      box-shadow: var(--eb-shadow-md);
      color: var(--eb-text);
      font-size: var(--eb-fs-sm);
      line-height: 1.45;
      visibility: hidden;
      opacity: 0;
      transition: opacity var(--eb-duration) var(--eb-ease);
      pointer-events: none;
    }
    .chip-wrap:hover .tip,
    .chip:focus-visible + .tip {
      visibility: visible;
      opacity: 1;
    }
  `,
})
export class TermChipsComponent {
  private readonly api = inject(GlossaryApi);
  private readonly auth = inject(AuthService);

  readonly type = input.required<TargetType>();
  readonly targetId = input.required<number>();

  protected readonly uid = `eb-term-tip-${nextId++}`;
  private readonly canRead = computed(() => this.auth.hasAnyRole(GLOSSARY_READERS));
  private readonly found = rxResource({
    request: () => (this.canRead() ? { type: this.type(), id: this.targetId() } : undefined),
    loader: ({ request }) => this.api.termsFor(request!.type, request!.id).pipe(catchError(() => of<TermForObject[]>([]))),
  });
  protected readonly chips = computed(() => termChips(this.found.value() ?? []));
}
