import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { AccessApi } from '@core/api/access-api.service';
import { Attribute } from '@core/api/models';
import { ToastService } from '@core/notify/toast.service';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { AgoPipe } from '@shared/pipes/format.pipes';
import { AttributeDialogComponent } from './attribute-dialog.component';

/** User attributes that row policies compare against (region, branch, ...). */
@Component({
  selector: 'eb-attributes',
  imports: [RouterLink, IconComponent, EmptyStateComponent, ErrorStateComponent, SkeletonComponent, AgoPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<div class="intro">
      <p class="eb-muted">
        An attribute is a property of a user, such as region or branch. Row policies show a user only the rows whose column value is one of
        the user's values for an attribute. Values come from the identity provider or are set here.
      </p>
      <button type="button" class="eb-btn eb-btn--primary" (click)="edit(null)"><eb-icon name="plus" [size]="14" /> New attribute</button>
    </div>
    <div class="eb-card eb-card--flush">
      <div class="eb-card__body">
        @if (attributes.error()) {
          <div class="pad"><eb-error-state [error]="attributes.error()" title="Could not load attributes" (retry)="attributes.reload()" /></div>
        } @else if (!attributes.value()) {
          <div class="pad"><eb-skeleton [rows]="3" /></div>
        } @else if (!attributes.value()!.length) {
          <eb-empty-state icon="user" title="No attributes yet" message="Create one, e.g. region from the Keycloak groups claim.">
            <button type="button" class="eb-btn eb-btn--primary" (click)="edit(null)">New attribute</button>
          </eb-empty-state>
        } @else {
          <div class="eb-table-wrap">
            <table class="eb-table">
              <caption class="eb-visually-hidden">User attributes</caption>
              <thead>
                <tr>
                  <th scope="col">Name</th>
                  <th scope="col">Values from</th>
                  <th scope="col">Description</th>
                  <th scope="col">Changed</th>
                  <th scope="col"><span class="eb-visually-hidden">Actions</span></th>
                </tr>
              </thead>
              <tbody>
                @for (a of attributes.value(); track a.id) {
                  <tr>
                    <td class="eb-mono strong">{{ a.name }}</td>
                    <td>
                      @if (a.sourceType === 'CLAIM') {
                        <span class="eb-badge eb-badge--info">Claim</span>
                        <code class="claim">{{ a.claimPath }}</code>
                        @if (a.valuePrefix) {
                          <span class="eb-subtle">prefix</span> <code>{{ a.valuePrefix }}</code>
                        }
                      } @else {
                        <span class="eb-badge">Set in EasyBI</span>
                        <a routerLink="../values" class="small">Edit values</a>
                      }
                    </td>
                    <td class="is-wrap eb-muted">{{ a.description }}</td>
                    <td>{{ a.updatedAt | ebAgo }}</td>
                    <td class="actions">
                      <button type="button" class="eb-btn eb-btn--ghost eb-btn--sm" (click)="edit(a)" [attr.aria-label]="'Edit ' + a.name"><eb-icon name="edit" [size]="13" /> Edit</button>
                      <button type="button" class="eb-btn eb-btn--danger-ghost eb-btn--sm" (click)="remove(a)" [attr.aria-label]="'Delete ' + a.name"><eb-icon name="trash" [size]="13" /></button>
                    </td>
                  </tr>
                }
              </tbody>
            </table>
          </div>
        }
      </div>
    </div>`,
  styles: `
    .intro {
      display: flex;
      align-items: flex-start;
      justify-content: space-between;
      gap: var(--eb-space-4);
      margin-bottom: var(--eb-space-4);
      p {
        max-width: 760px;
        margin: 0;
      }
    }
    .pad {
      padding: var(--eb-space-4);
    }
    .strong {
      font-weight: var(--eb-fw-semibold);
    }
    .claim {
      margin: 0 var(--eb-space-1);
    }
    .small {
      margin-left: var(--eb-space-2);
      font-size: var(--eb-fs-sm);
    }
    .actions {
      width: 1%;
      text-align: right;
    }
  `,
})
export class AttributesComponent {
  private readonly api = inject(AccessApi);
  private readonly dialogs = inject(DialogService);
  private readonly toast = inject(ToastService);
  protected readonly attributes = rxResource({ loader: () => this.api.attributes() });

  edit(attribute: Attribute | null): void {
    this.dialogs.open<boolean>(AttributeDialogComponent, attribute, { width: '560px' }).closed.subscribe((saved) => {
      if (saved) {
        this.toast.success(attribute ? 'Attribute saved.' : 'Attribute created.');
        this.attributes.reload();
      }
    });
  }

  async remove(attribute: Attribute): Promise<void> {
    const ok = await this.dialogs.confirm({
      title: `Delete attribute “${attribute.name}”?`,
      message: 'Values assigned to users are deleted too. Row policies that use it must be deleted first.',
      confirmLabel: 'Delete',
      danger: true,
    });
    if (!ok) return;
    this.api.deleteAttribute(attribute.id).subscribe(() => {
      this.toast.success('Attribute deleted.');
      this.attributes.reload();
    });
  }
}
