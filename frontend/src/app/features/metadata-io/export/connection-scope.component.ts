import { ChangeDetectionStrategy, Component, computed, input, model } from '@angular/core';
import { SchemaView } from '@core/api/models';

/** A connection and optionally one of its schemas. */
export interface ConnectionScope {
  connectionId: number | null;
  schema: string | null;
}

export interface ConnectionOption {
  id: number;
  name: string;
  /** The connection key (exports refer to connections by key); null if the server did not send one. */
  key: string | null;
  schemas: string[];
}

/** The connections behind the catalog schemas, each with its schema names, in name order. */
export function connectionOptions(schemas: readonly SchemaView[]): ConnectionOption[] {
  const byId = new Map<number, ConnectionOption>();
  for (const s of schemas) {
    if (s.connectionId === null || s.connectionId === undefined) continue;
    const option = byId.get(s.connectionId) ?? { id: s.connectionId, name: s.connectionName || `Connection ${s.connectionId}`, key: null, schemas: [] };
    option.key = option.key ?? s.connectionKey ?? null;
    option.schemas.push(s.name);
    byId.set(s.connectionId, option);
  }
  return [...byId.values()]
    .map((o) => ({ ...o, schemas: [...new Set(o.schemas)].sort((a, b) => a.localeCompare(b)) }))
    .sort((a, b) => a.name.localeCompare(b.name));
}

/** Connection and schema pickers for an export. `required`: no "All connections" choice. */
@Component({
  selector: 'eb-connection-scope',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<div class="eb-field">
      <label [for]="idPrefix() + '-connection'">Connection</label>
      <select [id]="idPrefix() + '-connection'" class="eb-select" [value]="scope().connectionId ?? ''" (change)="pickConnection($any($event.target).value)" [attr.aria-required]="required()">
        <option value="">{{ required() ? 'Choose a connection…' : 'All connections' }}</option>
        @for (c of connections(); track c.id) {
          <option [value]="c.id" [selected]="c.id === scope().connectionId">{{ c.name }}</option>
        }
      </select>
    </div>
    <div class="eb-field">
      <label [for]="idPrefix() + '-schema'">Schema</label>
      <select [id]="idPrefix() + '-schema'" class="eb-select" [value]="scope().schema ?? ''" [disabled]="!selected()" (change)="pickSchema($any($event.target).value)">
        <option value="">All schemas</option>
        @for (s of selected()?.schemas ?? []; track s) {
          <option [value]="s" [selected]="s === scope().schema">{{ s }}</option>
        }
      </select>
    </div>`,
  styles: `
    :host {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(160px, 1fr));
      gap: var(--eb-space-3);
    }
  `,
})
export class ConnectionScopeComponent {
  readonly connections = input.required<ConnectionOption[]>();
  readonly scope = model.required<ConnectionScope>();
  readonly required = input(false);
  readonly idPrefix = input('scope');

  protected readonly selected = computed(() => this.connections().find((c) => c.id === this.scope().connectionId) ?? null);

  pickConnection(value: string): void {
    this.scope.set({ connectionId: value ? Number(value) : null, schema: null });
  }

  pickSchema(value: string): void {
    this.scope.update((s) => ({ ...s, schema: value || null }));
  }
}
