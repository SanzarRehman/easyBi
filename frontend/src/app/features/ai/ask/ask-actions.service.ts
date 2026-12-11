import { Injectable, inject } from '@angular/core';
import { Router } from '@angular/router';
import { QueryApi } from '@core/api/query-api.service';
import { ReportApi } from '@core/api/report-api.service';
import { errorMessage } from '@core/http/api-error';
import { ToastService } from '@core/notify/toast.service';
import { AiDraftHandoff } from '@shared/ai/ai-draft-handoff.service';
import { AI_REPORT_NOTE, AiReportDraft, askToDraft, draftQueryOf, draftToRequest, withCreatedDataset } from '@shared/ai/ask-draft';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { SaveDialogComponent, SaveDialogData, SaveDialogResult } from '@features/reports/dialogs/save-dialog.component';
import { firstValueFrom } from 'rxjs';
import { AskSession, AskTurn } from './ask-session.service';
import { CreateDatasetDialogComponent, CreateDatasetData, CreatedDataset } from './create-dataset-dialog.component';

/**
 * What the user can do with an answer. Nothing happens without a click: the designer gets an unsaved draft,
 * "Save as report" and "Create dataset" ask in a dialog first.
 */
@Injectable({ providedIn: 'root' })
export class AskActions {
  private readonly session = inject(AskSession);
  private readonly handoff = inject(AiDraftHandoff);
  private readonly router = inject(Router);
  private readonly dialogs = inject(DialogService);
  private readonly reports = inject(ReportApi);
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

  /** Asks for a name, saves a new report; resolves to its id (null when cancelled or failed). */
  async saveAsReport(turn: AskTurn): Promise<number | null> {
    const draft = this.draft(turn);
    if (!draft || turn.busy) return null;
    const ref = this.dialogs.open<SaveDialogResult, SaveDialogData>(SaveDialogComponent, { name: draft.name, isNew: true });
    const answer = await firstValueFrom(ref.closed, { defaultValue: undefined });
    if (!answer) return null;
    this.session.patch(turn.id, { busy: 'save', actionError: null });
    try {
      const id = await firstValueFrom(this.reports.create(draftToRequest(draft, answer.name, answer.note || AI_REPORT_NOTE), { silent: true }));
      this.session.patch(turn.id, { busy: null, savedReport: { id, name: answer.name } });
      this.toast.success(`Report “${answer.name}” saved.`);
      return id;
    } catch (e) {
      this.session.patch(turn.id, { busy: null, actionError: `Could not save the report: ${errorMessage(e)}` });
      return null;
    }
  }

  /** Saves the answer as a report (or reuses the one saved already) and hands it to the dashboard editor. */
  async addToDashboard(turn: AskTurn, add: (reportId: number) => void): Promise<void> {
    const id = turn.savedReport?.id ?? (await this.saveAsReport(turn));
    if (id === null) return;
    add(id);
    this.toast.info('Report added to the dashboard. Save the dashboard to keep it.');
  }

  /** Reviews and saves the proposed dataset, then runs the answer's query on it for the preview. */
  async createDataset(turn: AskTurn): Promise<void> {
    const proposal = turn.answer?.proposedDataset;
    if (!proposal || turn.busy) return;
    const ref = this.dialogs.open<CreatedDataset, CreateDatasetData>(
      CreateDatasetDialogComponent,
      { proposal: { ...proposal, workspaceId: proposal.workspaceId ?? turn.workspaceId } },
      { width: '720px', ariaLabelledBy: 'cds-title' },
    );
    const created = await firstValueFrom(ref.closed, { defaultValue: undefined });
    if (!created || !turn.answer) return;
    const answer = withCreatedDataset(turn.answer, created.id, created.name);
    this.session.patch(turn.id, { answer, createdDataset: true, busy: 'rerun', actionError: null });
    this.toast.success(`Dataset “${created.name}” created as a draft.`);
    const draft = askToDraft(answer, created.id, turn.workspaceId);
    try {
      const result = await firstValueFrom(this.queries.run(draftQueryOf(draft)));
      this.session.patch(turn.id, { answer: { ...answer, result }, busy: null });
    } catch (e) {
      this.session.patch(turn.id, { busy: null, actionError: `The dataset was created, but the query failed: ${errorMessage(e)}` });
    }
  }
}
