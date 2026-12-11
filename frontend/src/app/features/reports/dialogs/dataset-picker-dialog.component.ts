import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { DatasetApi } from '@core/api/dataset-api.service';
import { DatasetListItem } from '@core/api/models';
import { IconComponent } from '@shared/components/icon/icon.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';

export interface DatasetPickerData {
  /** Workspaces the user may create reports in. */
  workspaceIds: number[];
}

/** Choose the dataset a new report is built on. Closes with the dataset id. */
@Component({
  selector: 'eb-dataset-picker-dialog',
  imports: [IconComponent, EmptyStateComponent, ErrorStateComponent, SkeletonComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<div class="eb-dialog" aria-labelledby="dp-title">
    <div class="eb-dialog__header"><eb-icon name="layers" /><h2 id="dp-title">New report — choose a dataset</h2></div>
    <div class="eb-dialog__body eb-stack">
      <label for="dp-search" class="eb-visually-hidden">Search datasets</label>
      <input id="dp-search" class="eb-input" type="search" placeholder="Search datasets" [value]="query()" (input)="query.set($any($event.target).value)" />
      @if (datasets.error()) {
        <eb-error-state [error]="datasets.error()" title="Could not load datasets" (retry)="datasets.reload()" />
      } @else if (!datasets.value()) {
        <eb-skeleton [rows]="4" />
      } @else {
        <ul class="list" role="listbox" aria-label="Datasets">
          @for (d of shown(); track d.id) {
            <li role="option" [attr.aria-selected]="false">
              <button type="button" class="pick" (click)="ref.close(d.id)">
                <eb-icon name="layers" />
                <span class="eb-truncate"><strong>{{ d.name }}</strong> <span class="eb-subtle">· {{ d.workspaceName }}</span></span>
                @if (d.status === 'PUBLISHED') {
                  <span class="eb-badge eb-badge--success">Published</span>
                } @else {
                  <span class="eb-badge">Draft</span>
                }
              </button>
            </li>
          } @empty {
            <li><eb-empty-state [compact]="true" icon="layers" title="No datasets" message="Create a dataset in a workspace where you can contribute." /></li>
          }
        </ul>
      }
    </div>
    <div class="eb-dialog__footer"><button type="button" class="eb-btn" (click)="ref.close()">Cancel</button></div>
  </div>`,
  styles: `
    .list {
      max-height: 340px;
      overflow: auto;
      margin: 0;
      padding: 0;
      list-style: none;
    }
    .pick {
      display: flex;
      align-items: center;
      gap: var(--eb-space-2);
      width: 100%;
      padding: var(--eb-space-2);
      border: 0;
      border-radius: var(--eb-radius-sm);
      background: none;
      color: inherit;
      text-align: left;
      cursor: pointer;
      &:hover,
      &:focus-visible {
        background: var(--eb-accent-subtle);
      }
      > span:first-of-type {
        flex: 1;
      }
    }
  `,
})
export class DatasetPickerDialogComponent {
  protected readonly ref = inject<DialogRef<number>>(DialogRef);
  private readonly data = inject<DatasetPickerData>(DIALOG_DATA);
  private readonly api = inject(DatasetApi);
  protected readonly query = signal('');
  protected readonly datasets = rxResource({ loader: () => this.api.list(null) });
  protected readonly shown = computed(() => {
    const q = this.query().trim().toLowerCase();
    const allowed = new Set(this.data.workspaceIds);
    return (this.datasets.value() ?? []).filter(
      (d: DatasetListItem) => allowed.has(d.workspaceId) && (!q || d.name.toLowerCase().includes(q) || d.workspaceName.toLowerCase().includes(q)),
    );
  });
}
