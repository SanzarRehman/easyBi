import { Dialog, DialogConfig, DialogRef } from '@angular/cdk/dialog';
import { ComponentType } from '@angular/cdk/portal';
import { Injectable, inject } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import { ConfirmDialogComponent, ConfirmDialogData } from './confirm-dialog.component';

/**
 * Opens modal dialogs on the CDK Dialog with EasyBI styling (focus trap, Escape to close, focus returns to the
 * trigger). Dialog components put their markup in `.eb-dialog` (header / body / footer).
 */
@Injectable({ providedIn: 'root' })
export class DialogService {
  private readonly dialog = inject(Dialog);

  open<R, D = unknown, C = unknown>(
    component: ComponentType<C>,
    data?: D,
    config: Partial<DialogConfig<D, DialogRef<R, C>>> = {},
  ): DialogRef<R, C> {
    return this.dialog.open<R, D, C>(component, {
      data,
      width: '480px',
      backdropClass: 'eb-dialog-backdrop',
      panelClass: 'eb-dialog-panel',
      autoFocus: 'first-tabbable',
      restoreFocus: true,
      ...config,
    });
  }

  /** Resolves true when the user confirms, false on cancel / Escape / backdrop. */
  async confirm(data: ConfirmDialogData): Promise<boolean> {
    const ref = this.open<boolean, ConfirmDialogData, ConfirmDialogComponent>(ConfirmDialogComponent, data, {
      width: '420px',
      role: 'alertdialog',
    });
    return (await firstValueFrom(ref.closed)) === true;
  }
}
