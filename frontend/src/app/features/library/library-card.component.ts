import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';
import { RouterLink } from '@angular/router';
import { LibraryItem } from '@core/api/models';
import { IconComponent } from '@shared/components/icon/icon.component';
import { AgoPipe, DateTimePipe } from '@shared/pipes/format.pipes';
import { FavoriteButtonComponent } from './favorite-button.component';
import { TYPE_LABELS, itemIcon, itemLink, itemStatus } from './library-items';

/** One Library item as a card: the whole card opens it, the star (above the link) toggles the favorite. */
@Component({
  selector: 'eb-library-card',
  imports: [RouterLink, IconComponent, FavoriteButtonComponent, AgoPipe, DateTimePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<article class="card" [attr.data-type]="item().type">
    <div class="top">
      <span class="tile" [attr.data-type]="item().type"><eb-icon [name]="icon()" [size]="20" /></span>
      <span class="kind">
        {{ typeLabel() }}
        @if (status(); as s) {
          <span class="eb-badge" [class.eb-badge--success]="s.published">{{ s.label }}</span>
        }
      </span>
      <eb-favorite-button class="fav" [name]="item().name" [favorite]="item().favorite" (toggled)="favoriteChange.emit($event)" />
    </div>
    <h3 class="name"><a class="open" [routerLink]="link()">{{ item().name }}</a></h3>
    @if (item().description) {
      <p class="desc">{{ item().description }}</p>
    }
    <div class="meta">
      @if (showSpace() && item().workspaceName && item().type !== 'SPACE') {
        <span class="space eb-truncate"><eb-icon name="spaces" [size]="13" /> {{ item().workspaceName }}</span>
      }
      @if (showViewed() && item().lastViewedAt) {
        <span class="when" [title]="item().lastViewedAt | ebDateTime">Viewed {{ item().lastViewedAt | ebAgo }}</span>
      } @else {
        <span class="when" [title]="item().updatedAt | ebDateTime">
          Updated {{ item().updatedAt | ebAgo }}
          @if (item().updatedBy) {
            by {{ item().updatedBy }}
          }
        </span>
      }
    </div>
  </article>`,
  styleUrl: './library-card.component.scss',
})
export class LibraryCardComponent {
  readonly item = input.required<LibraryItem>();
  /** "Viewed 2 h ago" instead of the last change (Recent tab). */
  readonly showViewed = input(false);
  /** Off inside a space page, where every item is in that space. */
  readonly showSpace = input(true);
  readonly favoriteChange = output<boolean>();

  protected readonly icon = computed(() => itemIcon(this.item()));
  protected readonly link = computed(() => itemLink(this.item()));
  protected readonly status = computed(() => itemStatus(this.item()));
  protected readonly typeLabel = computed(() => TYPE_LABELS[this.item().type]);
}
