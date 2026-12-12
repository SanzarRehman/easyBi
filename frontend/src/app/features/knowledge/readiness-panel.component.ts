import { ChangeDetectionStrategy, Component, inject, input, output, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { KnowledgeApi } from '@core/api/knowledge-api.service';
import { KnowledgeAiUse, Readiness } from '@core/api/knowledge-models';
import { ToastService } from '@core/notify/toast.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { CountPipe } from '@shared/pipes/format.pipes';
import { meters, nextSteps, pct, scoreTone } from './readiness';
import { SchemaPrepareService } from './schema-prepare.service';

/** One card per schema: the readiness score, what is done, what to do next, and (admins) what Ask may read. */
@Component({
  selector: 'eb-readiness-panel',
  imports: [RouterLink, IconComponent, CountPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './readiness-panel.component.html',
  styleUrl: './readiness-panel.component.scss',
})
export class ReadinessPanelComponent {
  private readonly api = inject(KnowledgeApi);
  private readonly toast = inject(ToastService);
  private readonly preparer = inject(SchemaPrepareService);

  readonly schemas = input.required<Readiness[]>();
  readonly canManage = input(false);
  readonly changed = output<Readiness>();
  readonly openInbox = output<number>();
  /** Preparing started: the page reloads readiness. */
  readonly prepared = output<number>();

  protected readonly saving = signal<number | null>(null);
  protected readonly preparing = signal<number | null>(null);
  protected readonly meters = meters;
  protected readonly pct = pct;
  protected readonly tone = scoreTone;
  protected readonly nextSteps = nextSteps;

  setAiUse(r: Readiness, aiUse: KnowledgeAiUse): void {
    if (aiUse === r.aiUse) return;
    this.saving.set(r.schemaId);
    this.api.setAiUse(r.schemaId, aiUse).subscribe({
      next: (updated) => {
        this.saving.set(null);
        this.toast.success(aiUse === 'APPROVED_ONLY' ? `Ask now reads only reviewed text in ${r.schema}.` : `Ask may now read AI drafts in ${r.schema}, marked as drafts.`);
        this.changed.emit(updated);
      },
      error: () => this.saving.set(null),
    });
  }

  async prepare(r: Readiness): Promise<void> {
    this.preparing.set(r.schemaId);
    const started = await this.preparer.prepare(r.schemaId, r.schema);
    this.preparing.set(null);
    if (started) this.prepared.emit(r.schemaId);
  }
}
