import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { RouterLink } from '@angular/router';
import { ToastKind, ToastService } from '@core/notify/toast.service';
import { IconComponent } from '../icon/icon.component';
import { IconName } from '../icon/icons';

const ICON: Record<ToastKind, IconName> = {
  info: 'info',
  success: 'check-circle',
  warning: 'alert',
  danger: 'x-circle',
};

/** Renders ToastService messages bottom-right. Errors are announced assertively, the rest politely. */
@Component({
  selector: 'eb-toast-host',
  imports: [IconComponent, RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<div class="host" aria-live="polite" aria-relevant="additions">
    @for (toast of toasts.toasts(); track toast.id) {
      <div class="toast" [class]="'toast toast--' + toast.kind" [attr.role]="toast.kind === 'danger' ? 'alert' : 'status'">
        <eb-icon [name]="icon[toast.kind]" />
        <div class="text">
          @if (toast.title) {
            <strong>{{ toast.title }}</strong>
          }
          <span>{{ toast.message }}</span>
          @if (toast.link; as link) {
            <a class="link" [routerLink]="link.url" [queryParams]="link.queryParams ?? null" (click)="toasts.dismiss(toast.id)">{{ link.label }}</a>
          }
        </div>
        <button type="button" class="eb-btn eb-btn--ghost eb-btn--sm eb-btn--icon" (click)="toasts.dismiss(toast.id)" aria-label="Dismiss notification">
          <eb-icon name="x" [size]="14" />
        </button>
      </div>
    }
  </div>`,
  styles: `
    .host {
      position: fixed;
      right: var(--eb-space-4);
      bottom: var(--eb-space-4);
      z-index: var(--eb-z-toast);
      display: flex;
      flex-direction: column;
      gap: var(--eb-space-2);
      width: min(400px, calc(100vw - 32px));
      pointer-events: none;
    }
    .toast {
      display: flex;
      align-items: flex-start;
      gap: var(--eb-space-2);
      padding: var(--eb-space-2) var(--eb-space-2) var(--eb-space-2) var(--eb-space-3);
      border: 1px solid var(--eb-border);
      border-left: 3px solid var(--_c);
      border-radius: var(--eb-radius);
      background: var(--eb-surface);
      box-shadow: var(--eb-shadow-2);
      pointer-events: auto;
      animation: in var(--eb-duration-slow) var(--eb-ease);
      > eb-icon {
        color: var(--_c);
        margin-top: 5px;
      }
    }
    .toast--info { --_c: var(--eb-accent); }
    .toast--success { --_c: var(--eb-success); }
    .toast--warning { --_c: var(--eb-warning); }
    .toast--danger { --_c: var(--eb-danger); }
    .text {
      flex: 1;
      display: flex;
      flex-direction: column;
      padding: 3px 0;
      overflow-wrap: anywhere;
    }
    .link {
      align-self: flex-start;
      margin-top: 2px;
      font-weight: 600;
    }
    @keyframes in {
      from {
        opacity: 0;
        transform: translateY(6px);
      }
    }
  `,
})
export class ToastHostComponent {
  protected readonly toasts = inject(ToastService);
  protected readonly icon = ICON;
}
