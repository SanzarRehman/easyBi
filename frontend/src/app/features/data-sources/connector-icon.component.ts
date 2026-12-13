import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';
import { ConnectorCategory } from '@core/api/connection-models';

type Glyph = 'cylinder' | 'sheet' | 'grid' | 'braces' | 'cloud';

interface IconSpec {
  glyph: Glyph;
  label: string;
  /** Categorical palette token: the accent of the tile. */
  color: string;
}

/** Generic pictograms (not vendor logos): a shape for the kind of source, a short label and a colour accent. */
const SPECS: Readonly<Record<string, IconSpec>> = {
  POSTGRESQL: { glyph: 'cylinder', label: 'PG', color: 'var(--eb-chart-7)' },
  MYSQL: { glyph: 'cylinder', label: 'MySQL', color: 'var(--eb-chart-2)' },
  SQLSERVER: { glyph: 'cylinder', label: 'MSSQL', color: 'var(--eb-chart-8)' },
  CSV: { glyph: 'sheet', label: 'CSV', color: 'var(--eb-chart-3)' },
  EXCEL: { glyph: 'grid', label: 'XLSX', color: 'var(--eb-chart-6)' },
  REST_API: { glyph: 'braces', label: 'API', color: 'var(--eb-chart-1)' },
  DATABASE_COPY: { glyph: 'cylinder', label: 'Copy', color: 'var(--eb-chart-5)' },
  ORACLE: { glyph: 'cylinder', label: 'ORA', color: 'var(--eb-chart-4)' },
  REDSHIFT: { glyph: 'cylinder', label: 'RS', color: 'var(--eb-chart-5)' },
  SNOWFLAKE: { glyph: 'cylinder', label: 'SNOW', color: 'var(--eb-chart-1)' },
  BIGQUERY: { glyph: 'cloud', label: 'BQ', color: 'var(--eb-chart-7)' },
  ATHENA: { glyph: 'cloud', label: 'ATH', color: 'var(--eb-chart-2)' },
  GOOGLE_SHEETS: { glyph: 'grid', label: 'Sheet', color: 'var(--eb-chart-3)' },
};

const FALLBACK: Readonly<Record<ConnectorCategory, IconSpec>> = {
  DATABASE: { glyph: 'cylinder', label: 'DB', color: 'var(--eb-chart-7)' },
  FILE: { glyph: 'sheet', label: 'FILE', color: 'var(--eb-chart-3)' },
  ONLINE: { glyph: 'cloud', label: 'WEB', color: 'var(--eb-chart-1)' },
};

export function connectorIconSpec(type: string | null | undefined, category: ConnectorCategory | null | undefined): IconSpec {
  return SPECS[type ?? ''] ?? FALLBACK[category ?? 'DATABASE'] ?? FALLBACK.DATABASE;
}

/** Connector type pictogram for gallery tiles, list rows and catalog chips. Decorative unless `label` is set. */
@Component({
  selector: 'eb-connector-icon',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<svg
    xmlns="http://www.w3.org/2000/svg"
    viewBox="0 0 40 40"
    [attr.width]="size()"
    [attr.height]="size()"
    [style.color]="spec().color"
    [attr.aria-hidden]="label() ? null : 'true'"
    [attr.role]="label() ? 'img' : null"
    [attr.aria-label]="label()"
    focusable="false"
    [attr.data-glyph]="spec().glyph"
  >
    <rect width="40" height="40" rx="10" fill="currentColor" fill-opacity="0.13" />
    <g fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
      @switch (spec().glyph) {
        @case ('cylinder') {
          <ellipse cx="20" cy="8.5" rx="9" ry="3.2" />
          <path d="M11 8.5v14a9 3.2 0 0 0 18 0v-14" />
          <path d="M11 15.5a9 3.2 0 0 0 18 0" />
        }
        @case ('sheet') {
          <path d="M13 4.5h9.5l5.5 5.5v14a1.5 1.5 0 0 1-1.5 1.5h-13.5a1.5 1.5 0 0 1-1.5-1.5v-18a1.5 1.5 0 0 1 1.5-1.5z" />
          <path d="M22.5 4.5v5.5h5.5" />
          <path d="M15 15h10M15 18.5h10M15 22h6" stroke-width="1.6" />
        }
        @case ('grid') {
          <rect x="9" y="5" width="22" height="20" rx="2" />
          <path d="M9 11.5h22M9 18h22M16 5v20M23.5 5v20" stroke-width="1.5" />
        }
        @case ('braces') {
          <path d="M15 5c-2.6 0-3.6 1.3-3.6 3.6v2.6c0 1.6-.9 2.6-2.4 2.8 1.5.2 2.4 1.2 2.4 2.8v2.6c0 2.3 1 3.6 3.6 3.6" />
          <path d="M25 5c2.6 0 3.6 1.3 3.6 3.6v2.6c0 1.6.9 2.6 2.4 2.8-1.5.2-2.4 1.2-2.4 2.8v2.6c0 2.3-1 3.6-3.6 3.6" />
          <circle cx="16.5" cy="14" r="0.6" fill="currentColor" stroke-width="1.6" />
          <circle cx="20" cy="14" r="0.6" fill="currentColor" stroke-width="1.6" />
          <circle cx="23.5" cy="14" r="0.6" fill="currentColor" stroke-width="1.6" />
        }
        @default {
          <path d="M27.5 23H15a6.5 6.5 0 1 1 6.2-8.4h1.6a4.2 4.2 0 1 1 4.7 8.4z" />
        }
      }
    </g>
    <text x="20" y="35" text-anchor="middle" fill="currentColor" font-family="var(--eb-font-sans)" font-weight="760" [attr.font-size]="spec().label.length > 4 ? 6.4 : 7.4" letter-spacing="0.2">
      {{ spec().label }}
    </text>
  </svg>`,
  styles: `
    :host {
      display: inline-flex;
      flex: none;
      line-height: 0;
    }
  `,
})
export class ConnectorIconComponent {
  readonly type = input<string | null | undefined>(null);
  readonly category = input<ConnectorCategory | null | undefined>(null);
  readonly size = input(40);
  readonly label = input<string | null>(null);
  protected readonly spec = computed(() => connectorIconSpec(this.type(), this.category()));
}
