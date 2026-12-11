import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  ElementRef,
  HostListener,
  computed,
  inject,
  signal,
  viewChild,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Router } from '@angular/router';
import { CatalogApi } from '@core/api/catalog-api.service';
import { SearchResult } from '@core/api/models';
import { IconComponent } from '@shared/components/icon/icon.component';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { Subject, catchError, debounceTime, of, switchMap, tap } from 'rxjs';

interface Option {
  kind: 'table' | 'column' | 'all';
  label: string;
  context: string;
  url: string[];
  query?: Record<string, string>;
}

/**
 * Catalog search in the top bar: suggestions as you type (tables, then columns), Enter opens the full results
 * page. Press ⌘K / Ctrl+K, or "/" anywhere, to focus it.
 */
@Component({
  selector: 'eb-global-search',
  imports: [IconComponent, SpinnerComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<div class="search" [class.is-open]="open()">
    <eb-icon name="search" class="lead" />
    <label for="eb-global-search" class="eb-visually-hidden">Search the data catalog</label>
    <input
      #input
      id="eb-global-search"
      type="search"
      role="combobox"
      autocomplete="off"
      spellcheck="false"
      placeholder="Search tables and columns…"
      aria-autocomplete="list"
      aria-controls="eb-global-search-list"
      [attr.aria-expanded]="open()"
      [attr.aria-activedescendant]="active() >= 0 ? 'eb-gs-opt-' + active() : null"
      [value]="query()"
      (input)="onInput(input.value)"
      (keydown)="onKey($event)"
      (focus)="open.set(query().trim().length >= 2)"
      (blur)="open.set(false)"
    />
    @if (loading()) {
      <eb-spinner class="trail" [size]="14" />
    } @else if (!query()) {
      <span class="trail eb-kbd" aria-hidden="true">{{ shortcut }}</span>
    }
    @if (open()) {
      <ul id="eb-global-search-list" class="panel" role="listbox" aria-label="Search suggestions">
        @for (option of options(); track $index; let i = $index) {
          @if (i === 0 && option.kind === 'table') {
            <li class="group" role="presentation">Tables</li>
          }
          @if (option.kind === 'column' && (i === 0 || options()[i - 1].kind !== 'column')) {
            <li class="group" role="presentation">Columns</li>
          }
          <li
            role="option"
            [id]="'eb-gs-opt-' + i"
            [class.is-active]="i === active()"
            [class.all]="option.kind === 'all'"
            [attr.aria-selected]="i === active()"
            (mousedown)="$event.preventDefault()"
            (click)="go(option)"
          >
            <eb-icon [name]="option.kind === 'table' ? 'table' : option.kind === 'column' ? 'columns' : 'search'" [size]="14" />
            <span class="eb-truncate label">{{ option.label }}</span>
            <span class="eb-truncate eb-subtle ctx">{{ option.context }}</span>
          </li>
        }
      </ul>
    }
  </div>`,
  styles: `
    :host {
      display: block;
      width: min(520px, 100%);
    }
    .search {
      position: relative;
    }
    input {
      width: 100%;
      height: 34px;
      padding: 0 56px 0 34px;
      border: 1px solid transparent;
      border-radius: var(--eb-radius-pill);
      background: var(--eb-surface-3);
      font-size: var(--eb-fs-base);
      transition: background var(--eb-duration) var(--eb-ease), border-color var(--eb-duration) var(--eb-ease);
      &::placeholder {
        color: var(--eb-text-3);
      }
      &:hover {
        border-color: var(--eb-border);
      }
      &:focus {
        border-radius: var(--eb-radius-pill);
        background: var(--eb-surface);
        border-color: var(--eb-focus);
        box-shadow: 0 0 0 3px var(--eb-accent-subtle-2);
      }
      &::-webkit-search-cancel-button {
        display: none;
      }
    }
    .lead {
      position: absolute;
      left: 12px;
      top: 9px;
      color: var(--eb-text-3);
      pointer-events: none;
    }
    .trail {
      position: absolute;
      right: 10px;
      top: 8px;
      padding: 0 5px;
      font-family: var(--eb-font-sans);
      color: var(--eb-text-3);
    }
    @media (max-width: 600px) {
      .trail.eb-kbd {
        display: none;
      }
      input {
        padding-right: 12px;
      }
    }
    .panel {
      position: absolute;
      z-index: var(--eb-z-dropdown);
      top: calc(100% + 4px);
      left: 0;
      right: 0;
      max-height: min(440px, 70vh);
      overflow: auto;
      margin: 0;
      padding: var(--eb-space-1);
      list-style: none;
      background: var(--eb-surface);
      border: 1px solid var(--eb-border);
      border-radius: var(--eb-radius-lg);
      box-shadow: var(--eb-shadow-lg);
    }
    .group {
      padding: 6px 8px 2px;
      font-size: var(--eb-fs-xs);
      font-weight: var(--eb-fw-semibold);
      color: var(--eb-text-3);
    }
    li[role='option'] {
      display: flex;
      align-items: center;
      gap: var(--eb-space-2);
      height: 30px;
      padding: 0 var(--eb-space-2);
      border-radius: var(--eb-radius-sm);
      cursor: pointer;
      color: var(--eb-text);
      > eb-icon {
        color: var(--eb-text-3);
      }
    }
    li.is-active,
    li[role='option']:hover {
      background: var(--eb-accent-subtle);
    }
    .label {
      flex: 0 1 auto;
    }
    .ctx {
      flex: 1 1 auto;
      text-align: right;
      font-size: var(--eb-fs-sm);
    }
    li.all {
      margin-top: var(--eb-space-1);
      border-top: 1px solid var(--eb-border-subtle);
      color: var(--eb-accent-text);
      font-weight: var(--eb-fw-medium);
    }
  `,
})
export class GlobalSearchComponent {
  private readonly api = inject(CatalogApi);
  private readonly router = inject(Router);
  private readonly input = viewChild.required<ElementRef<HTMLInputElement>>('input');

  protected readonly query = signal('');
  protected readonly open = signal(false);
  protected readonly loading = signal(false);
  protected readonly active = signal(-1);
  private readonly result = signal<SearchResult | null>(null);
  private readonly queries = new Subject<string>();

  protected readonly options = computed<Option[]>(() => {
    const q = this.query().trim();
    const result = this.result();
    const tables: Option[] = (result?.tables ?? []).slice(0, 6).map((t) => ({
      kind: 'table',
      label: t.name,
      context: t.schema,
      url: ['/catalog/tables', String(t.id)],
    }));
    const columns: Option[] = (result?.columns ?? []).slice(0, 4).map((c) => ({
      kind: 'column',
      label: c.name,
      context: `${c.schema}.${c.table}`,
      url: ['/catalog/tables', String(c.tableId)],
      query: { tab: 'columns', column: c.name },
    }));
    const all: Option = { kind: 'all', label: `See all results for “${q}”`, context: '', url: ['/catalog/search'], query: { q } };
    return [...tables, ...columns, all];
  });

  constructor() {
    this.queries
      .pipe(
        debounceTime(200),
        tap(() => this.loading.set(true)),
        switchMap((q) => (q.length < 2 ? of(null) : this.api.search(q, 10).pipe(catchError(() => of(null))))),
        takeUntilDestroyed(inject(DestroyRef)),
      )
      .subscribe((result) => {
        this.loading.set(false);
        this.result.set(result);
        this.active.set(-1);
      });
  }

  protected readonly shortcut = /Mac|iPhone|iPad/.test(globalThis.navigator?.platform ?? '') ? '⌘K' : 'Ctrl K';

  /** ⌘K / Ctrl+K, or "/" when the user is not typing somewhere, focuses the search. */
  @HostListener('document:keydown', ['$event'])
  onDocumentKey(event: KeyboardEvent): void {
    const target = event.target as HTMLElement | null;
    const typing = !!target && (/^(INPUT|TEXTAREA|SELECT)$/.test(target.tagName) || target.isContentEditable);
    const slash = event.key === '/' && !typing && !event.metaKey && !event.ctrlKey;
    const commandK = event.key.toLowerCase() === 'k' && (event.metaKey || event.ctrlKey) && !event.altKey;
    if (slash || commandK) {
      event.preventDefault();
      this.input().nativeElement.focus();
      this.input().nativeElement.select();
    }
  }

  onInput(text: string): void {
    this.query.set(text);
    this.open.set(text.trim().length >= 2);
    this.queries.next(text.trim());
  }

  onKey(event: KeyboardEvent): void {
    const count = this.options().length;
    switch (event.key) {
      case 'ArrowDown':
        event.preventDefault();
        this.open.set(this.query().trim().length >= 2);
        this.active.update((i) => (i + 1) % count);
        break;
      case 'ArrowUp':
        event.preventDefault();
        this.active.update((i) => (i <= 0 ? count - 1 : i - 1));
        break;
      case 'Enter': {
        event.preventDefault();
        const q = this.query().trim();
        if (this.open() && this.active() >= 0) {
          this.go(this.options()[this.active()]);
        } else if (q) {
          this.go({ kind: 'all', label: '', context: '', url: ['/catalog/search'], query: { q } });
        }
        break;
      }
      case 'Escape':
        if (this.open()) {
          event.preventDefault();
          this.open.set(false);
        } else {
          this.input().nativeElement.blur();
        }
        break;
    }
  }

  go(option: Option): void {
    this.open.set(false);
    this.active.set(-1);
    void this.router.navigate(option.url, { queryParams: option.query });
    if (option.kind !== 'all') {
      this.query.set('');
      this.result.set(null);
    }
    this.input().nativeElement.blur();
  }
}
