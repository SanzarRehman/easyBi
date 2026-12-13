import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { SetupApi } from '@core/api/setup-api.service';
import { SetupOverview } from '@core/api/setup-models';
import { AuthService } from '@core/auth/auth.service';
import { SETUP_ROLES } from '@core/auth/roles';
import { IconComponent } from '@shared/components/icon/icon.component';
import { catchError, of } from 'rxjs';
import { STEP_META } from './setup-steps';

/** What the callout offers: start (nothing connected) or continue with the schema furthest along. */
export interface SetupInvite {
  kind: 'start' | 'continue';
  title: string;
  message: string;
  label: string;
  link: (string | number)[];
}

/** Null when some schema is ready (or there is nothing to say). */
export function setupInvite(o: SetupOverview | null | undefined): SetupInvite | null {
  if (!o) return null;
  const schemas = o.connections.flatMap((c) => c.schemas.map((s) => ({ connection: c.connection, schema: s })));
  if (schemas.some((x) => x.schema.ready)) return null;
  if (o.connections.length === 0) {
    return {
      kind: 'start',
      title: 'Connect your data to start asking questions',
      message: o.permissions.canManage
        ? 'Nothing is connected yet. Connect a database, upload a file or import from an API; the setup then guides you to your first question.'
        : 'Nothing is connected yet. An administrator adds a connection; you can then prepare it for questions here.',
      label: o.permissions.canManage ? 'Get data' : 'Open setup',
      link: o.permissions.canManage ? ['/data/get'] : ['/setup'],
    };
  }
  const best = [...schemas]
    .filter((x) => x.schema.tables > 0)
    .sort((a, b) => b.schema.requiredDone / (b.schema.requiredTotal || 1) - a.schema.requiredDone / (a.schema.requiredTotal || 1))[0];
  if (!best) {
    const first = o.connections[0].connection;
    return {
      kind: 'continue',
      title: 'Your data is not ready for questions yet',
      message: `“${first.name}” is connected but nothing is in the catalog yet. Scan it to continue.`,
      label: 'Continue setup',
      link: ['/setup', first.id],
    };
  }
  return {
    kind: 'continue',
    title: 'Your data is not ready for questions yet',
    message: `${best.schema.name} in “${best.connection.name}”: ${best.schema.requiredDone} of ${best.schema.requiredTotal} steps done. Next: ${STEP_META[best.schema.next].title}.`,
    label: 'Continue setup',
    link: ['/setup', best.connection.id, best.schema.id],
  };
}

/**
 * Home, for stewards and administrators: when no schema is ready for questions yet, says so and links to the step to
 * do next. Shows nothing for other users, when something is ready, or when the overview cannot be read.
 */
@Component({
  selector: 'eb-setup-callout',
  imports: [RouterLink, IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (invite(); as i) {
      <section class="eb-banner eb-banner--ai callout" aria-labelledby="setup-callout-title" data-test="setup-callout">
        <eb-icon name="rocket" />
        <div class="eb-banner__body">
          <div class="eb-banner__title" id="setup-callout-title">{{ i.title }}</div>
          <div>{{ i.message }}</div>
        </div>
        <a class="eb-btn eb-btn--sm eb-btn--primary" [routerLink]="i.link">{{ i.label }} <eb-icon name="arrow-right" [size]="14" /></a>
      </section>
    }
  `,
  styles: `
    .callout {
      align-items: center;
      margin-bottom: var(--eb-space-5);
    }
  `,
})
export class SetupCalloutComponent {
  private readonly api = inject(SetupApi);
  private readonly auth = inject(AuthService);

  private readonly overview = rxResource({
    request: () => this.auth.hasAnyRole(SETUP_ROLES),
    loader: ({ request }) => (request ? this.api.connections().pipe(catchError(() => of(null))) : of(null)),
  });
  protected readonly invite = computed(() => setupInvite(this.overview.value()));
}
