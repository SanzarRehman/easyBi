import { Injectable, inject } from '@angular/core';
import { Router } from '@angular/router';
import { AskSaveResponse } from '@core/api/models';
import { QueryApi } from '@core/api/query-api.service';
import { errorMessage } from '@core/http/api-error';
import { ToastService } from '@core/notify/toast.service';
import { AiDraftHandoff } from '@shared/ai/ai-draft-handoff.service';
import { AiReportDraft, askToDraft, draftQueryOf, withCreatedDataset } from '@shared/ai/ask-draft';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { firstValueFrom } from 'rxjs';
import { AskSession, AskTurn } from './ask-session.service';
import { SaveAnswerData, SaveAnswerDialogComponent } from './save-answer-dialog.component';

/**
 * What the user can do with an answer. Nothing happens without a click: the designer gets an unsaved draft, and
 * "Save report" asks in one dialog, then saves the proposed dataset (if any) and the report in one step.
 */
@Injectable({ providedIn: 'root' })
export class AskActions {
  private readonly session = inject(AskSession);
  private readonly handoff = inject(AiDraftHandoff);
  private readonly router = inject(Router);
  private readonly dialogs = inject(DialogService);
  private readonly queries = inject(QueryApi);
  private readonly toast = inject(ToastService);

  /** The designer draft of a turn whose answer uses an existing dataset. */
  draft(turn: AskTurn): AiReportDraft | null {
    const a = turn.answer;
    return a && a.datasetId ? askToDraft(a, a.datasetId, turn.workspaceId) : null;
  }

  openInDesigner(turn: AskTurn): void {
    const draft = this.draft(turn);
    if (!draft) return;
    const token = this.handoff.put(draft);
    void this.router.navigate(['/reports/new'], { queryParams: { datasetId: draft.datasetId, aiDraft: token } });
  }

  /**
   * Asks for the names, then saves the report (and first the proposed dataset, when the answer has one); resolves
   * to the report id (null when cancelled). A saved proposal becomes the answer's dataset and the preview is run.
   */
  async save(turn: AskTurn): Promise<number | null> {
    const answer = turn.answer;
    if (!answer || (!answer.datasetId && !answer.proposedDataset) || turn.busy) return null;
    const ref = this.dialogs.open<AskSaveResponse, SaveAnswerData>(
      SaveAnswerDialogComponent,
      { answer, workspaceId: turn.workspaceId, conversationId: turn.conversationId ?? null },
      { width: '560px', ariaLabelledBy: 'sad-title' },
    );
    const saved = await firstValueFrom(ref.closed, { defaultValue: undefined });
    if (!saved) return null;
    this.session.patch(turn.id, { savedReport: { id: saved.reportId, name: saved.reportName }, actionError: null });
    if (saved.dataset === 'EXISTING') {
      this.toast.success(`Report “${saved.reportName}” saved.`);
      return saved.reportId;
    }
    this.toast.success(
      saved.dataset === 'CREATED'
        ? `Dataset “${saved.datasetName}” and report “${saved.reportName}” saved.`
        : `Report “${saved.reportName}” saved on the dataset “${saved.datasetName}” you saved earlier.`,
    );
    await this.preview(turn, saved);
    return saved.reportId;
  }

  /** The answer now uses the saved dataset: run its query for the preview. */
  private async preview(turn: AskTurn, saved: AskSaveResponse): Promise<void> {
    const current = this.session.find(turn.id)?.answer ?? turn.answer!;
    const answer = withCreatedDataset(current, saved.datasetId, saved.datasetName);
    this.session.patch(turn.id, { answer, createdDataset: true, busy: 'rerun' });
    try {
      const result = await firstValueFrom(this.queries.run(draftQueryOf(askToDraft(answer, saved.datasetId, turn.workspaceId))));
      this.session.patch(turn.id, { answer: { ...answer, result }, busy: null });
    } catch (e) {
      this.session.patch(turn.id, { busy: null, actionError: `The report was saved, but the preview failed: ${errorMessage(e)}` });
    }
  }

  /** Saves the answer (or reuses the report saved already) and hands it to the dashboard editor. */
  async addToDashboard(turn: AskTurn, add: (reportId: number) => void): Promise<void> {
    const id = turn.savedReport?.id ?? (await this.save(turn));
    if (id === null) return;
    add(id);
    this.toast.info('Report added to the dashboard. Save the dashboard to keep it.');
  }
}
