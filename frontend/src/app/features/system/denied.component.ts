import { ChangeDetectionStrategy, Component } from '@angular/core';
import { RouterLink } from '@angular/router';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';

@Component({
  selector: 'eb-denied',
  imports: [EmptyStateComponent, RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<div class="eb-page">
    <eb-empty-state
      icon="lock"
      title="You don't have access to this page"
      message="Your roles don't include this part of EasyBI. If you need it, ask a platform administrator."
    >
      <a class="eb-btn eb-btn--primary" routerLink="/">Go to home</a>
    </eb-empty-state>
  </div>`,
})
export class DeniedComponent {}
