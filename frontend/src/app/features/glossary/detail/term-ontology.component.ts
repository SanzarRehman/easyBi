import { ChangeDetectionStrategy, Component, DestroyRef, computed, inject, input, signal } from '@angular/core';
import { rxResource, takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { CatalogApi } from '@core/api/catalog-api.service';
import { GlossaryApi } from '@core/api/glossary-api.service';
import { TermKind, TermOntology, TermRelation, TermRelationKind, TermRule, TermRuleCheck, TermRuleRequest } from '@core/api/glossary-models';
import { errorMessage } from '@core/http/api-error';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { AgoPipe } from '@shared/pipes/format.pipes';
import { ToastService } from '@core/notify/toast.service';
import { Observable, Subject, catchError, debounceTime, map, of, switchMap } from 'rxjs';
import { KIND_META, KINDS, RELATIONS, RELATION_LABELS, needsFormula, relationPhrase } from './ontology-meta';

/** A table or term a picker offers. */
export interface PickOption {
  id: number;
  label: string;
  detail: string;
}

/**
 * The term's meaning for Ask: what kind of thing it names, the table it lives on, and for metrics and filters the
 * formula Ask uses (checked against the table's columns). Plus typed links to other terms (Order HAS Line).
 * Stewards edit; everyone else reads.
 */
@Component({
  selector: 'eb-term-ontology',
  imports: [RouterLink, IconComponent, ErrorStateComponent, SkeletonComponent, AgoPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './term-ontology.component.html',
  styleUrl: './term-ontology.component.scss',
})
export class TermOntologyComponent {
  private readonly api = inject(GlossaryApi);
  private readonly catalog = inject(CatalogApi);
  private readonly dialogs = inject(DialogService);
  private readonly toast = inject(ToastService);

  readonly termId = input.required<number>();
  readonly termName = input.required<string>();
  readonly canEdit = input(false);

  protected readonly ontology = rxResource({ request: () => this.termId(), loader: ({ request }) => this.api.ontology(request) });
  protected readonly rule = computed(() => this.ontology.value()?.rule ?? null);
  protected readonly outgoing = computed(() => (this.ontology.value()?.relations ?? []).filter((r) => r.direction === 'OUT'));
  protected readonly incoming = computed(() => (this.ontology.value()?.relations ?? []).filter((r) => r.direction === 'IN'));

  protected readonly kinds = KINDS;
  protected readonly kindMeta = KIND_META;
  protected readonly relations = RELATIONS;
  protected readonly relationLabels = RELATION_LABELS;
  protected readonly phrase = relationPhrase;

  // ---- Rule editor
  protected readonly editing = signal(false);
  protected readonly kind = signal<TermKind>('CONCEPT');
  protected readonly table = signal<PickOption | null>(null);
  protected readonly expression = signal('');
  protected readonly filter = signal('');
  protected readonly unit = signal('');
  protected readonly check = signal<TermRuleCheck | null>(null);
  protected readonly error = signal<string | null>(null);
  protected readonly busy = signal(false);
  protected readonly tableOptions = signal<PickOption[]>([]);
  protected readonly formula = computed(() => needsFormula(this.kind()));

  // ---- Relation editor
  protected readonly relation = signal<TermRelationKind>('HAS');
  protected readonly other = signal<PickOption | null>(null);
  protected readonly termOptions = signal<PickOption[]>([]);

  private readonly tableQuery = new Subject<string>();
  private readonly termQuery = new Subject<string>();

  constructor() {
    const destroy = inject(DestroyRef);
    this.tableQuery
      .pipe(debounceTime(250), switchMap((q) => this.findTables(q)), takeUntilDestroyed(destroy))
      .subscribe((o) => this.tableOptions.set(o));
    this.termQuery
      .pipe(debounceTime(250), switchMap((q) => this.findTerms(q)), takeUntilDestroyed(destroy))
      .subscribe((o) => this.termOptions.set(o));
  }

  edit(): void {
    const r = this.rule();
    this.kind.set(r?.kind ?? 'CONCEPT');
    this.table.set(r?.tableId ? { id: r.tableId, label: r.table ?? `table ${r.tableId}`, detail: '' } : null);
    this.expression.set(r?.expression ?? '');
    this.filter.set(r?.filter ?? '');
    this.unit.set(r?.unit ?? '');
    this.check.set(null);
    this.error.set(null);
    this.tableOptions.set([]);
    this.editing.set(true);
  }

  cancel(): void {
    this.editing.set(false);
  }

  setKind(value: string): void {
    this.kind.set(value as TermKind);
    this.check.set(null);
  }

  searchTables(q: string): void {
    this.tableQuery.next(q.trim());
  }

  chooseTable(o: PickOption | null): void {
    this.table.set(o);
    this.tableOptions.set([]);
    this.check.set(null);
  }

  runCheck(): void {
    this.busy.set(true);
    this.api.checkRule(this.request()).subscribe({
      next: (c) => {
        this.busy.set(false);
        this.check.set(c);
      },
      error: (e: unknown) => {
        this.busy.set(false);
        this.check.set({ ok: false, message: errorMessage(e), type: null });
      },
    });
  }

  save(): void {
    this.busy.set(true);
    this.error.set(null);
    this.api.saveRule(this.termId(), this.request(), { silent: true }).subscribe({
      next: (rule) => {
        this.busy.set(false);
        this.editing.set(false);
        this.setRule(rule);
        this.toast.success('Meaning saved. Ask uses it once the term is approved.');
      },
      error: (e: unknown) => {
        this.busy.set(false);
        this.error.set(errorMessage(e));
      },
    });
  }

  async removeRule(): Promise<void> {
    const ok = await this.dialogs.confirm({
      title: 'Remove the meaning?',
      message: `Ask stops using the table and formula of “${this.termName()}”. Relations stay.`,
      confirmLabel: 'Remove',
      danger: true,
    });
    if (!ok) return;
    this.busy.set(true);
    this.api.deleteRule(this.termId()).subscribe({
      next: () => {
        this.busy.set(false);
        this.editing.set(false);
        this.setRule(null);
      },
      error: () => this.busy.set(false),
    });
  }

  setRelation(value: string): void {
    this.relation.set(value as TermRelationKind);
  }

  searchTerms(q: string): void {
    this.termQuery.next(q.trim());
  }

  chooseTerm(o: PickOption | null): void {
    this.other.set(o);
    this.termOptions.set([]);
  }

  relate(): void {
    const other = this.other();
    if (!other) return;
    this.busy.set(true);
    this.api.relate(this.termId(), other.id, this.relation()).subscribe({
      next: (r) => {
        this.busy.set(false);
        this.other.set(null);
        this.update((o) => ({ ...o, relations: [...o.relations, r] }));
      },
      error: () => this.busy.set(false),
    });
  }

  unrelate(r: TermRelation): void {
    this.busy.set(true);
    this.api.unrelate(r.id).subscribe({
      next: () => {
        this.busy.set(false);
        this.update((o) => ({ ...o, relations: o.relations.filter((x) => x.id !== r.id) }));
      },
      error: () => this.busy.set(false),
    });
  }

  protected request(): TermRuleRequest {
    const formula = this.formula();
    const kind = this.kind();
    return {
      kind,
      tableId: this.table()?.id ?? null,
      expression: formula ? this.expression().trim() || null : null,
      filter: kind === 'METRIC' ? this.filter().trim() || null : null,
      unit: kind === 'METRIC' ? this.unit().trim() || null : null,
    };
  }

  private setRule(rule: TermRule | null): void {
    this.update((o) => ({ ...o, rule }));
  }

  private update(change: (o: TermOntology) => TermOntology): void {
    const current = this.ontology.value() ?? { termId: this.termId(), rule: null, relations: [] };
    this.ontology.set(change(current));
  }

  private findTables(q: string): Observable<PickOption[]> {
    if (q.length < 2) return of([]);
    return this.catalog.search(q, 15).pipe(
      map((r) => r.tables.map((t) => ({ id: t.id, label: `${t.schema}.${t.name}`, detail: `${t.columnCount} columns` }))),
      catchError(() => of([])),
    );
  }

  private findTerms(q: string): Observable<PickOption[]> {
    if (q.length < 2) return of([]);
    return this.api.terms({ q, size: 10 }).pipe(
      map((p) => p.items.filter((t) => t.id !== this.termId()).map((t) => ({ id: t.id, label: t.name, detail: t.key }))),
      catchError(() => of([])),
    );
  }
}
