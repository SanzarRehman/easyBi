import { ChangeDetectionStrategy, Component, inject, input } from '@angular/core';
import { ShareItemType } from '@core/api/share-models';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { ShareDialogComponent } from './share-dialog.component';
import { ShareDialogData } from './share-common';

/** The "Share" toolbar button of dashboards and reports; show it to those who may edit the item. */
@Component({
  selector: 'eb-share-button',
  imports: [IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<button type="button" class="eb-btn eb-btn--sm" (click)="open()" [disabled]="!itemId()"><eb-icon name="users" [size]="14" /> Share</button>`,
})
export class ShareButtonComponent {
  private readonly dialogs = inject(DialogService);

  readonly type = input.required<ShareItemType>();
  readonly itemId = input.required<number | null>();
  readonly name = input('');
  readonly canAdmin = input(false);

  open(): void {
    const id = this.itemId();
    if (!id) return;
    const data: ShareDialogData = { type: this.type(), id, name: this.name(), canAdmin: this.canAdmin() };
    this.dialogs.open(ShareDialogComponent, data, { width: '640px', maxWidth: '94vw' });
  }
}
