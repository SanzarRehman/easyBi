import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { VersionSummary } from '@core/api/models';
import { ReportApi } from '@core/api/report-api.service';
import { ToastService } from '@core/notify/toast.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { AgoPipe, DateTimePipe } from '@shared/pipes/format.pipes';

export interface ReportVersionsData {
  reportId: number;
  canRestore: boolean;
  canPublish: boolean;
}

/** Report version history: restore (copies a version into a new latest one) and publish a specific version. */
@Component({
  selector: 'eb-report-versions-dialog',
  imports: [IconComponent, ErrorStateComponent, SkeletonComponent, AgoPipe, DateTimePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<div class="eb-dialog" aria-labelledby="rv-title">
    <div class="eb-dialog__header"><eb-icon name="history" /><h2 id="rv-title">Version history</h2></div>
    <div class="eb-dialog__body">
      @if (versions.error()) {
        <eb-error-state [error]="versions.error()" title="Could not load versions" (retry)="versions.reload()" />
      } @else if (!versions.value()) {
        <eb-skeleton [rows]="4" />
      } @else {
        <ul class="list" role="list">
          @for (v of versions.value(); track v.id) {
            <li class="item">
              <div class="what">
                <strong>Version {{ v.versionNo }}</strong>
                @if (v.published) {
                  <span class="eb-badge eb-badge--success">Published</span>
                }
                @if (v.latest) {
                  <span class="eb-badge">Latest</span>
                }
                <div class="eb-subtle" [title]="v.createdAt | ebDateTime">{{ v.createdAt | ebAgo }} by {{ v.createdBy }}</div>
                @if (v.note) {
                  <div class="eb-muted">{{ v.note }}</div>
                }
              </div>
              <div class="acts">
                @if (data.canPublish && !v.published) {
                  <button type="button" class="eb-btn eb-btn--sm" (click)="publish(v)" [disabled]="busy()" [attr.aria-label]="'Publish version ' + v.versionNo">
                    <eb-icon name="upload" [size]="14" /> Publish
                  </button>
                }
                @if (data.canRestore && !v.latest) {
                  <button type="button" class="eb-btn eb-btn--sm" (click)="restore(v)" [disabled]="busy()" [attr.aria-label]="'Restore version ' + v.versionNo">
                    <eb-icon name="history" [size]="14" /> Restore
                  </button>
                }
              </div>
            </li>
          }
        </ul>
      }
    </div>
    <div class="eb-dialog__footer"><button type="button" class="eb-btn" (click)="ref.close(false)">Close</button></div>
  </div>`,
  styles: `
    .list {
      margin: 0;
      padding: 0;
      list-style: none;
    }
    .item {
      display: flex;
      align-items: flex-start;
      gap: var(--eb-space-3);
      padding: var(--eb-space-2) 0;
      border-bottom: 1px solid var(--eb-border-subtle);
    }
    .what {
      flex: 1;
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--eb-space-1) var(--eb-space-2);
      > div {
        flex-basis: 100%;
      }
    }
    .acts {
      display: flex;
      gap: var(--eb-space-1);
    }
  `,
})
export class ReportVersionsDialogComponent {
  protected readonly ref = inject<DialogRef<boolean>>(DialogRef);
  protected readonly data = inject<ReportVersionsData>(DIALOG_DATA);
  private readonly api = inject(ReportApi);
  private readonly toast = inject(ToastService);
  protected readonly busy = signal(false);
  protected readonly versions = rxResource({ loader: () => this.api.versions(this.data.reportId) });

  restore(v: VersionSummary): void {
    this.busy.set(true);
    this.api.restore(this.data.reportId, v.id).subscribe({
      next: (no) => {
        this.toast.success(`Version ${v.versionNo} restored as version ${no}.`);
        this.ref.close(true);
      },
      error: () => this.busy.set(false),
    });
  }

  publish(v: VersionSummary): void {
    this.busy.set(true);
    this.api.publish(this.data.reportId, v.id).subscribe({
      next: () => {
        this.toast.success(`Version ${v.versionNo} published.`);
        this.ref.close(true);
      },
      error: () => this.busy.set(false),
    });
  }
}
