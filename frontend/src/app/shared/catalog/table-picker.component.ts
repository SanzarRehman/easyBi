import { ChangeDetectionStrategy, Component, DestroyRef, ElementRef, inject, input, model, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { CatalogApi } from '@core/api/catalog-api.service';
import { TableHit } from '@core/api/models';
import { Subject, catchError, debounceTime, distinctUntilChanged, map, of, switchMap, tap } from 'rxjs';
import { IconComponent } from '../components/icon/icon.component';
import { SpinnerComponent } from '../components/states/spinner.component';

export interface PickedTable {
  id: number;
  schema: string;
  name: string;
}

let nextId = 0;

/**
 * Catalog table chooser: type to search (server-side, typo tolerant), arrow keys + Enter to pick. ARIA combobox
 * with a listbox popup. Value is the picked table or null.
 */
@Component({
  selector: 'eb-table-picker',
  imports: [IconComponent, SpinnerComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (value(); as picked) {
      <div class="picked">
        <eb-icon name="table" [size]="14" />
        <span class="eb-truncate"><span class="eb-subtle">{{ picked.schema }}.</span>{{ picked.name }}</span>
        @if (!disabled()) {
          <button type="button" class="eb-btn eb-btn--ghost eb-btn--sm eb-btn--icon" (click)="clear()" [attr.aria-label]="'Clear table ' + picked.name">
            <eb-icon name="x" [size]="14" />
          </button>
        }
      </div>
    } @else {
      <div class="box">
        <input
          #input
          class="eb-input"
          type="text"
          role="combobox"
          autocomplete="off"
          [id]="inputId()"
          [disabled]="disabled()"
          [attr.aria-expanded]="open()"
          [attr.aria-controls]="listId"
          [attr.aria-activedescendant]="active() >= 0 ? listId + '-' + active() : null"
          aria-autocomplete="list"
          [placeholder]="placeholder()"
          [value]="query()"
          (input)="onInput(input.value)"
          (keydown)="onKey($event)"
          (blur)="onBlur()"
        />
        @if (loading()) {
          <eb-spinner class="spin" [size]="14" />
        }
        @if (open()) {
          <ul class="list" role="listbox" [id]="listId" aria-label="Matching tables">
            @for (hit of hits(); track hit.id; let i = $index) {
              <li
                role="option"
                [id]="listId + '-' + i"
                [attr.aria-selected]="i === active()"
                [class.is-active]="i === active()"
                (mousedown)="$event.preventDefault()"
                (click)="pick(hit)"
              >
                <eb-icon name="table" [size]="14" />
                <span class="eb-truncate"><span class="eb-subtle">{{ hit.schema }}.</span>{{ hit.name }}</span>
                <span class="eb-subtle eb-num cols">{{ hit.columnCount }} cols</span>
              </li>
            } @empty {
              <li class="none" role="presentation">{{ loading() ? 'Searching…' : 'No tables match' }}</li>
            }
          </ul>
        }
      </div>
    }
  `,
  styles: `
    :host {
      display: block;
      min-width: 0;
    }
    .box {
      position: relative;
    }
    .spin {
      position: absolute;
      right: 8px;
      top: 9px;
      color: var(--eb-text-3);
    }
    .list {
      position: absolute;
      z-index: var(--eb-z-dropdown);
      top: calc(100% + 4px);
      left: 0;
      right: 0;
      max-height: 280px;
      overflow: auto;
      margin: 0;
      padding: var(--eb-space-1);
      list-style: none;
      background: var(--eb-surface);
      border: 1px solid var(--eb-border);
      border-radius: var(--eb-radius);
      box-shadow: var(--eb-shadow-2);
    }
    li {
      display: flex;
      align-items: center;
      gap: var(--eb-space-2);
      height: 30px;
      padding: 0 var(--eb-space-2);
      border-radius: var(--eb-radius-sm);
      cursor: pointer;
    }
    li.is-active,
    li[role='option']:hover {
      background: var(--eb-accent-subtle);
    }
    .cols {
      margin-left: auto;
      font-size: var(--eb-fs-xs);
      flex: none;
    }
    .none {
      color: var(--eb-text-3);
      cursor: default;
    }
    .picked {
      display: flex;
      align-items: center;
      gap: var(--eb-space-2);
      height: var(--eb-control-h);
      padding: 0 var(--eb-space-1) 0 var(--eb-space-2);
      border: 1px solid var(--eb-border-strong);
      border-radius: var(--eb-radius);
      background: var(--eb-surface-2);
      > span {
        flex: 1;
      }
    }
  `,
})
export class TablePickerComponent {
  private readonly api = inject(CatalogApi);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  readonly value = model<PickedTable | null>(null);
  readonly placeholder = input('Search tables by name…');
  readonly disabled = input(false);
  readonly inputId = input(`eb-table-picker-${nextId}`);
  /** Only tables of this connection. */
  readonly connectionId = input<number | null>(null);
  /** Object types left out of the results (for example VIRTUAL). */
  readonly excludeTypes = input<readonly string[]>([]);
  protected readonly listId = `eb-table-picker-list-${nextId++}`;

  protected readonly query = signal('');
  protected readonly hits = signal<TableHit[]>([]);
  protected readonly open = signal(false);
  protected readonly loading = signal(false);
  protected readonly active = signal(-1);
  private readonly queries = new Subject<string>();

  constructor() {
    this.queries
      .pipe(
        debounceTime(220),
        distinctUntilChanged(),
        tap(() => this.loading.set(true)),
        switchMap((q) =>
          q.trim().length < 2
            ? of([] as TableHit[])
            : this.api.search(q, 20, this.connectionId()).pipe(
                map((r) => r.tables.filter((t) => !this.excludeTypes().includes(t.objectType))),
                catchError(() => of([] as TableHit[])),
              ),
        ),
        takeUntilDestroyed(inject(DestroyRef)),
      )
      .subscribe((tables) => {
        this.loading.set(false);
        this.hits.set(tables);
        this.active.set(tables.length ? 0 : -1);
      });
  }

  onInput(text: string): void {
    this.query.set(text);
    this.open.set(text.trim().length >= 2);
    this.queries.next(text);
  }

  onKey(event: KeyboardEvent): void {
    const hits = this.hits();
    if (event.key === 'ArrowDown' && hits.length) {
      event.preventDefault();
      this.open.set(true);
      this.active.update((i) => (i + 1) % hits.length);
    } else if (event.key === 'ArrowUp' && hits.length) {
      event.preventDefault();
      this.active.update((i) => (i <= 0 ? hits.length - 1 : i - 1));
    } else if (event.key === 'Enter' && this.open() && this.active() >= 0) {
      event.preventDefault();
      this.pick(hits[this.active()]);
    } else if (event.key === 'Escape' && this.open()) {
      event.preventDefault();
      this.open.set(false);
    }
  }

  onBlur(): void {
    this.open.set(false);
  }

  pick(hit: TableHit): void {
    this.value.set({ id: hit.id, schema: hit.schema, name: hit.name });
    this.open.set(false);
    this.query.set('');
    this.hits.set([]);
  }

  clear(): void {
    this.value.set(null);
    setTimeout(() => this.host.nativeElement.querySelector('input')?.focus());
  }
}
