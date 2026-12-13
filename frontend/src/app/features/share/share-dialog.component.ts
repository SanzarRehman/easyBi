import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { ShareApi } from '@core/api/share-api.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { TabItem, TabsComponent } from '@shared/components/tabs/tabs.component';
import { ShareDialogData } from './share-common';
import { ShareEmbedComponent } from './share-embed.component';
import { ShareLinkComponent } from './share-link.component';
import { SharePeopleComponent } from './share-people.component';

/** Share one dashboard or report: people, the organisation link, and embed codes. */
@Component({
  selector: 'eb-share-dialog',
  imports: [IconComponent, ErrorStateComponent, SkeletonComponent, TabsComponent, SharePeopleComponent, ShareLinkComponent, ShareEmbedComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<div class="eb-dialog" aria-labelledby="share-title">
    <div class="eb-dialog__header"><eb-icon name="users" /><h2 id="share-title">Share “{{ data.name }}”</h2></div>
    <div class="eb-dialog__body">
      <eb-tabs [tabs]="tabs" [(selected)]="tab" label="Ways to share" idPrefix="share" />
      <div class="panel" role="tabpanel" [id]="'share-panel-' + tab()" [attr.aria-labelledby]="'share-tab-' + tab()">
        @if (tab() === 'embed') {
          <eb-share-embed [type]="data.type" [itemId]="data.id" [name]="data.name" [canAdmin]="data.canAdmin" />
        } @else if (shares.error()) {
          <eb-error-state [error]="shares.error()" title="Could not load who has access" (retry)="shares.reload()" />
        } @else if (shares.value()) {
          @let view = shares.value()!;
          @if (tab() === 'people') {
            <eb-share-people [type]="data.type" [itemId]="data.id" [view]="view" (changed)="shares.reload()" />
          } @else {
            <eb-share-link [type]="data.type" [itemId]="data.id" [view]="view" (changed)="shares.reload()" />
          }
        } @else {
          <eb-skeleton [rows]="3" />
        }
      </div>
    </div>
    <div class="eb-dialog__footer"><button type="button" class="eb-btn" (click)="ref.close()">Done</button></div>
  </div>`,
  styles: `
    .panel {
      padding-top: var(--eb-space-4);
      min-height: 160px;
    }
  `,
})
export class ShareDialogComponent {
  protected readonly data = inject<ShareDialogData>(DIALOG_DATA);
  protected readonly ref = inject(DialogRef);
  private readonly api = inject(ShareApi);

  protected readonly tabs: TabItem[] = [
    { id: 'people', label: 'People' },
    { id: 'link', label: 'Link' },
    { id: 'embed', label: 'Embed' },
  ];
  protected readonly tab = signal('people');
  protected readonly shares = rxResource({ loader: () => this.api.shares(this.data.type, this.data.id) });
}
