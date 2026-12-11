import { ChangeDetectionStrategy, Component } from '@angular/core';
import { RouterLink } from '@angular/router';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';

@Component({
  selector: 'eb-not-found',
  imports: [EmptyStateComponent, RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<div class="eb-page">
    <eb-empty-state icon="search" title="Page not found" message="The address may be mistyped, or the page has moved.">
      <a class="eb-btn eb-btn--primary" routerLink="/">Go to home</a>
    </eb-empty-state>
  </div>`,
})
export class NotFoundComponent {}
