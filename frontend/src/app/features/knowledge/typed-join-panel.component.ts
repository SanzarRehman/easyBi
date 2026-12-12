import { ChangeDetectionStrategy, Component, inject, input, output, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { RelationshipItem } from '@core/api/graph-models';
import { KnowledgeApi } from '@core/api/knowledge-api.service';
import { errorMessage } from '@core/http/api-error';
import { ToastService } from '@core/notify/toast.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { JoinCheckCardComponent } from './join-check-card.component';
import { JoinPathsPanelComponent } from './join-paths-panel.component';

export const JOIN_EXAMPLES: readonly string[] = [
  'orders.customer_id = customer.id',
  'sales.orders.customer_id = crm.customer.id',
  'order_line.(order_id, line_no) = shipment_line.(order_id, line_no)',
];

/**
 * The Joins tab: check joins against the data, type a join as text (saved as a verified, human-defined relationship
 * Ask may join along), and choose the path Ask uses where tables join in several ways.
 */
@Component({
  selector: 'eb-typed-join-panel',
  imports: [RouterLink, IconComponent, JoinCheckCardComponent, JoinPathsPanelComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './typed-join-panel.component.html',
  styleUrl: './typed-join-panel.component.scss',
})
export class TypedJoinPanelComponent {
  private readonly api = inject(KnowledgeApi);
  private readonly toast = inject(ToastService);

  readonly schemaId = input<number | null>(null);
  readonly schemaName = input<string | null>(null);
  /** Administrators may start a join check (it reads source data). */
  readonly canCheck = input(false);
  readonly changed = output<void>();

  protected readonly examples = JOIN_EXAMPLES;
  protected readonly text = signal('');
  protected readonly note = signal('');
  protected readonly saving = signal(false);
  protected readonly error = signal<string | null>(null);
  /** Joins saved while the page is open, newest first. */
  protected readonly saved = signal<RelationshipItem[]>([]);

  protected save(): void {
    const text = this.text().trim();
    if (!text || this.saving()) return;
    this.saving.set(true);
    this.error.set(null);
    this.api.typeJoin({ schemaId: this.schemaId(), text, note: this.note().trim() || null }).subscribe({
      next: (rel) => {
        this.saving.set(false);
        this.saved.set([rel, ...this.saved()]);
        this.text.set('');
        this.note.set('');
        this.toast.success(`Join saved: ${this.label(rel)}.`);
        this.changed.emit();
      },
      error: (e: unknown) => {
        this.saving.set(false);
        this.error.set(errorMessage(e));
      },
    });
  }

  protected label(rel: RelationshipItem): string {
    const side = (e: RelationshipItem['source']) => `${e.schema}.${e.table}.${e.columns.length > 1 ? `(${e.columns.join(', ')})` : e.columns[0]}`;
    return `${side(rel.source)} = ${side(rel.target)}`;
  }
}
