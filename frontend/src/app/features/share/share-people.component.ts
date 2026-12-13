import { ChangeDetectionStrategy, Component, computed, inject, input, output, signal } from '@angular/core';
import { ShareApi } from '@core/api/share-api.service';
import { ShareEntry, ShareItemType, ShareLevel, SharesView } from '@core/api/share-models';
import { ToastService } from '@core/notify/toast.service';
import { UserPickerComponent } from '@shared/catalog/user-picker.component';
import { IconComponent } from '@shared/components/icon/icon.component';
import { personLabel } from './share-common';

/** People with a share of the item: change the level, remove, add someone. */
@Component({
  selector: 'eb-share-people',
  imports: [UserPickerComponent, IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <p class="eb-subtle intro">
      VIEW opens the published version of this {{ noun() }} only. EDIT lets members of its space edit it. Row and column
      security always apply as the person viewing.
    </p>
    @if (view().people.length) {
      <ul class="people" role="list" aria-label="People with access">
        @for (p of view().people; track p.userId) {
          <li class="person">
            <div class="who">
              <eb-icon name="user" [size]="14" />
              <span class="eb-truncate">{{ label(p) }}</span>
              @if (p.viaLink) {
                <span class="eb-badge eb-badge--outline" title="Opened the organisation link">via link</span>
              }
              @if (!p.workspaceMember) {
                <span class="eb-badge eb-badge--outline" title="Not a member of the space: VIEW only">guest</span>
              }
            </div>
            <label class="eb-visually-hidden" [for]="'lvl-' + p.userId">Access of {{ label(p) }}</label>
            <select class="eb-select eb-input--sm level" [id]="'lvl-' + p.userId" [value]="p.level" [disabled]="busy()"
              (change)="setLevel(p, $any($event.target).value)">
              <option value="VIEW" [selected]="p.level === 'VIEW'">Can view</option>
              <option value="EDIT" [selected]="p.level === 'EDIT'" [disabled]="!p.workspaceMember">Can edit</option>
            </select>
            <button type="button" class="eb-btn eb-btn--sm eb-btn--ghost" [disabled]="busy()" (click)="remove(p)" [attr.aria-label]="'Remove ' + label(p)">
              <eb-icon name="x" [size]="14" />
            </button>
          </li>
        }
      </ul>
    } @else {
      <p class="eb-muted empty">Not shared with anyone yet.</p>
    }
    <form class="add" (submit)="$event.preventDefault(); add()" aria-label="Share with a person">
      <div class="eb-field grow">
        <label for="share-add-user">Add a person</label>
        <eb-user-picker inputId="share-add-user" [(value)]="userId" [excludeIds]="taken()" placeholder="Choose a person…" />
      </div>
      <div class="eb-field">
        <label for="share-add-level">Access</label>
        <select id="share-add-level" class="eb-select" [value]="level()" (change)="level.set($any($event.target).value)">
          <option value="VIEW">Can view</option>
          <option value="EDIT">Can edit</option>
        </select>
      </div>
      <button type="submit" class="eb-btn eb-btn--primary" [disabled]="userId() === null || busy()">Share</button>
    </form>
  `,
  styles: `
    .intro {
      margin: 0 0 var(--eb-space-3);
    }
    .people {
      margin: 0 0 var(--eb-space-3);
      padding: 0;
      list-style: none;
    }
    .person {
      display: flex;
      align-items: center;
      gap: var(--eb-space-2);
      padding: var(--eb-space-2) 0;
      border-bottom: 1px solid var(--eb-border-subtle);
    }
    .who {
      flex: 1;
      min-width: 0;
      display: flex;
      align-items: center;
      gap: var(--eb-space-2);
    }
    .level {
      width: auto;
    }
    .empty {
      margin: 0 0 var(--eb-space-3);
    }
    .add {
      display: flex;
      align-items: flex-end;
      gap: var(--eb-space-2);
      flex-wrap: wrap;
    }
    .grow {
      flex: 1;
      min-width: 200px;
    }
  `,
})
export class SharePeopleComponent {
  private readonly api = inject(ShareApi);
  private readonly toast = inject(ToastService);

  readonly type = input.required<ShareItemType>();
  readonly itemId = input.required<number>();
  readonly view = input.required<SharesView>();
  readonly changed = output<void>();

  protected readonly userId = signal<number | null>(null);
  protected readonly level = signal<ShareLevel>('VIEW');
  protected readonly busy = signal(false);
  protected readonly taken = computed(() => this.view().people.map((p) => p.userId));
  protected readonly noun = computed(() => (this.type() === 'DASHBOARD' ? 'dashboard' : 'report'));
  protected readonly label = personLabel;

  add(): void {
    const userId = this.userId();
    if (userId === null) return;
    this.busy.set(true);
    this.api.share(this.type(), this.itemId(), userId, this.level()).subscribe({
      next: () => {
        this.busy.set(false);
        this.userId.set(null);
        this.toast.success('Shared.');
        this.changed.emit();
      },
      error: () => this.busy.set(false),
    });
  }

  setLevel(p: ShareEntry, level: ShareLevel): void {
    if (level === p.level) return;
    this.busy.set(true);
    this.api.share(this.type(), this.itemId(), p.userId, level).subscribe({
      next: () => {
        this.busy.set(false);
        this.changed.emit();
      },
      error: () => {
        this.busy.set(false);
        this.changed.emit();
      },
    });
  }

  remove(p: ShareEntry): void {
    this.busy.set(true);
    this.api.unshare(this.type(), this.itemId(), p.userId).subscribe({
      next: () => {
        this.busy.set(false);
        this.toast.success(`${personLabel(p)} no longer has access.`);
        this.changed.emit();
      },
      error: () => this.busy.set(false),
    });
  }
}
