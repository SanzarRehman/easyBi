import { ChangeDetectionStrategy, Component, inject, input } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { GlossaryApi } from '@core/api/glossary-api.service';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { AgoPipe, DateTimePipe } from '@shared/pipes/format.pipes';
import { CHANGE_LABELS } from '../glossary-meta';
import { TermStatusComponent } from '../term-status.component';

/** Every recorded change of a term, newest first (GET /versions): change, status after it, author, time, comment. */
@Component({
  selector: 'eb-term-history',
  imports: [EmptyStateComponent, ErrorStateComponent, SkeletonComponent, TermStatusComponent, AgoPipe, DateTimePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `@if (versions.error()) {
      <eb-error-state [error]="versions.error()" title="Could not load the history" (retry)="versions.reload()" />
    } @else if (!versions.value()) {
      <eb-skeleton [rows]="4" />
    } @else if (!versions.value()!.length) {
      <eb-empty-state [compact]="true" icon="history" title="No history yet" />
    } @else {
      <div class="eb-table-wrap">
        <table class="eb-table" aria-label="Term history">
          <thead>
            <tr>
              <th scope="col" class="is-num">Version</th>
              <th scope="col">Change</th>
              <th scope="col">Status</th>
              <th scope="col">By</th>
              <th scope="col">When</th>
              <th scope="col">Comment</th>
            </tr>
          </thead>
          <tbody>
            @for (v of versions.value(); track $index) {
              <tr data-test="version-row">
                <td class="is-num">{{ v.version }}</td>
                <td>{{ labels[v.changeType] }}</td>
                <td><eb-term-status [status]="v.status" /></td>
                <td>{{ v.author }}</td>
                <td><time [attr.datetime]="v.createdAt" [title]="v.createdAt | ebDateTime">{{ v.createdAt | ebAgo }}</time></td>
                <td class="is-wrap">{{ v.comment ?? '' }}</td>
              </tr>
            }
          </tbody>
        </table>
      </div>
    }`,
})
export class TermHistoryComponent {
  private readonly api = inject(GlossaryApi);
  readonly termId = input.required<number>();
  /** Changes whenever the term changes, to reload. */
  readonly revision = input(0);

  protected readonly labels = CHANGE_LABELS;
  protected readonly versions = rxResource({
    request: () => ({ id: this.termId(), revision: this.revision() }),
    loader: ({ request }) => this.api.versions(request.id),
  });
}
