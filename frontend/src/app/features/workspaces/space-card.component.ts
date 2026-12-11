import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';
import { RouterLink } from '@angular/router';
import { WorkspaceView } from '@core/api/models';
import { FavoriteButtonComponent } from '@features/library/favorite-button.component';
import { IconComponent } from '@shared/components/icon/icon.component';
import { spaceCover, spaceIcon } from '@shared/spaces/space-style';
import { ROLE_LABELS, contentSummary, countOf, spaceInk } from './space-format';

/** A space as a cover card: colour band with its icon, name, description, what it holds, members, your role, star. */
@Component({
  selector: 'eb-space-card',
  imports: [RouterLink, IconComponent, FavoriteButtonComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<article class="space">
    <div class="cover" [style.background]="cover()">
      <span class="tile" [style.color]="ink()"><eb-icon [name]="icon()" [size]="22" [stroke]="2" /></span>
      <eb-favorite-button class="fav" [onCover]="true" [name]="space().name" [favorite]="!!space().favorite" (toggled)="favoriteChange.emit($event)" />
    </div>
    <div class="body">
      <h2 class="name"><a class="open" [routerLink]="['/workspaces', space().id]">{{ space().name }}</a></h2>
      @if (space().description) {
        <p class="desc">{{ space().description }}</p>
      }
      <p class="content">{{ summary() }}</p>
      <div class="foot">
        <span class="members"><eb-icon name="users" [size]="14" /> {{ members() }}</span>
        @if (space().myRole; as role) {
          <span class="eb-badge" [class.eb-badge--accent]="role === 'ADMIN'">{{ roleLabels[role] }}</span>
        } @else {
          <span class="eb-subtle" title="You see this space as a platform administrator">Not a member</span>
        }
      </div>
    </div>
  </article>`,
  styleUrl: './space-card.component.scss',
})
export class SpaceCardComponent {
  readonly space = input.required<WorkspaceView>();
  readonly favoriteChange = output<boolean>();

  protected readonly roleLabels = ROLE_LABELS;
  protected readonly cover = computed(() => spaceCover(this.space()));
  protected readonly icon = computed(() => spaceIcon(this.space()));
  protected readonly ink = computed(() => spaceInk(this.space()));
  protected readonly summary = computed(() => contentSummary(this.space()));
  protected readonly members = computed(() => countOf(this.space().memberCount, 'member'));
}
