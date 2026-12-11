import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { ChangeDetectionStrategy, Component, DestroyRef, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { CatalogApi } from '@core/api/catalog-api.service';
import { DatasetApi } from '@core/api/dataset-api.service';
import { GlossaryApi } from '@core/api/glossary-api.service';
import { TargetType, TermView } from '@core/api/glossary-models';
import { errorMessage } from '@core/http/api-error';
import { IconComponent } from '@shared/components/icon/icon.component';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { Observable, Subject, catchError, debounceTime, map, of, switchMap, tap } from 'rxjs';
import { TARGET_META } from '../glossary-meta';

export interface MappingDialogData {
  term: TermView;
}

/** One thing a mapping can point at. */
export interface MappingOption {
  id: number;
  label: string;
  detail: string;
}

const TYPES: readonly TargetType[] = ['TABLE', 'COLUMN', 'DATASET', 'DATASET_FIELD'];

/**
 * Maps a term to a catalog table or column (catalog search) or to a dataset or one of its fields (datasets API).
 * Closes with the updated term; 400 / 404 / 409 messages show inline.
 */
@Component({
  selector: 'eb-mapping-dialog',
  imports: [IconComponent, SpinnerComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './mapping-dialog.component.html',
  styleUrl: './mapping-dialog.component.scss',
})
export class MappingDialogComponent {
  protected readonly ref = inject<DialogRef<TermView>>(DialogRef);
  protected readonly data = inject<MappingDialogData>(DIALOG_DATA);
  private readonly api = inject(GlossaryApi);
  private readonly catalog = inject(CatalogApi);
  private readonly datasets = inject(DatasetApi);

  protected readonly types = TYPES;
  protected readonly meta = TARGET_META;
  protected readonly type = signal<TargetType>('TABLE');
  protected readonly query = signal('');
  protected readonly options = signal<MappingOption[]>([]);
  protected readonly searching = signal(false);
  protected readonly chosen = signal<MappingOption | null>(null);
  /** DATASET_FIELD: the fields of the chosen dataset. */
  protected readonly fields = signal<{ name: string; label: string }[] | null>(null);
  protected readonly field = signal<string | null>(null);
  protected readonly saving = signal(false);
  protected readonly error = signal<string | null>(null);

  private readonly search$ = new Subject<void>();

  constructor() {
    this.search$
      .pipe(
        debounceTime(250),
        tap(() => this.searching.set(true)),
        switchMap(() => this.find(this.type(), this.query().trim())),
        takeUntilDestroyed(inject(DestroyRef)),
      )
      .subscribe((options) => {
        this.searching.set(false);
        this.options.set(options);
      });
  }

  setType(type: TargetType): void {
    this.type.set(type);
    this.reset();
    this.search$.next();
  }

  onQuery(text: string): void {
    this.query.set(text);
    this.search$.next();
  }

  choose(option: MappingOption): void {
    this.chosen.set(option);
    this.error.set(null);
    if (this.type() === 'DATASET_FIELD') {
      this.fields.set(null);
      this.datasets.get(option.id).subscribe({
        next: (d) => this.fields.set(d.fields.map((f) => ({ name: f.name, label: f.label }))),
        error: (e: unknown) => this.error.set(errorMessage(e)),
      });
    }
  }

  clearChoice(): void {
    this.chosen.set(null);
    this.fields.set(null);
    this.field.set(null);
  }

  save(): void {
    const chosen = this.chosen();
    if (!chosen) {
      this.error.set('Choose what the term maps to.');
      return;
    }
    const type = this.type();
    if (type === 'DATASET_FIELD' && !this.field()) {
      this.error.set('Choose a field of the dataset.');
      return;
    }
    this.saving.set(true);
    this.error.set(null);
    const field = type === 'DATASET_FIELD' ? this.field() : null;
    this.api.addMapping(this.data.term.id, { targetType: type, targetId: chosen.id, ...(field ? { field } : {}) }, { silent: true }).subscribe({
      next: (term) => this.ref.close(term),
      error: (e: unknown) => {
        this.saving.set(false);
        this.error.set(errorMessage(e));
      },
    });
  }

  private reset(): void {
    this.options.set([]);
    this.clearChoice();
    this.error.set(null);
  }

  private find(type: TargetType, q: string): Observable<MappingOption[]> {
    if (type === 'TABLE' || type === 'COLUMN') {
      if (q.length < 2) return of([]);
      return this.catalog.search(q, 20).pipe(
        map((r) =>
          type === 'TABLE'
            ? r.tables.map((t) => ({ id: t.id, label: `${t.schema}.${t.name}`, detail: `${t.columnCount} columns` }))
            : r.columns.map((c) => ({ id: c.id, label: `${c.schema}.${c.table}.${c.name}`, detail: c.dataType })),
        ),
        catchError(() => of([])),
      );
    }
    return this.datasets.list(null, q || null).pipe(
      map((list) => list.slice(0, 30).map((d) => ({ id: d.id, label: d.name, detail: d.workspaceName }))),
      catchError(() => of([])),
    );
  }
}
