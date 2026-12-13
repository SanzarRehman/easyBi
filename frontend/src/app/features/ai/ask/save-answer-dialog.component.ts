import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { ChangeDetectionStrategy, Component, computed, effect, inject, signal, untracked } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { AiApi } from '@core/api/ai-api.service';
import { AskResponse, AskSaveRequest, AskSaveResponse } from '@core/api/models';
import { WorkspaceApi } from '@core/api/workspace-api.service';
import { AuthService } from '@core/auth/auth.service';
import { errorMessage } from '@core/http/api-error';
import { AI_REPORT_NOTE, askToDraft, draftToRequest } from '@shared/ai/ask-draft';
import { IconComponent } from '@shared/components/icon/icon.component';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { isContributor } from '@features/datasets/dataset-permissions';

export interface SaveAnswerData {
  answer: AskResponse;
  /** The workspace the question was asked in. */
  workspaceId: number;
  /** The saved conversation of the answer: a proposed dataset saved from it before is reused. */
  conversationId: number | null;
}

/**
 * "Save report" for an Ask answer, in one step: the report name, and when the answer proposes a dataset, its name and
 * the workspace to create both in. POST /api/ai/ask/save creates the dataset (as a draft) and the report together;
 * the dialog closes with the server's answer, or stays open with the error.
 */
@Component({
  selector: 'eb-save-answer-dialog',
  imports: [IconComponent, SpinnerComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<form class="eb-dialog" (submit)="$event.preventDefault(); save()" aria-labelledby="sad-title" aria-describedby="sad-intro">
    <div class="eb-dialog__header">
      <h2 id="sad-title">Save report</h2>
      <span class="eb-badge eb-badge--ai"><eb-icon name="sparkles" [size]="11" /> From an AI answer</span>
    </div>
    <div class="eb-dialog__body eb-stack">
      <p id="sad-intro" class="eb-muted">
        @if (proposal) {
          The answer uses a new dataset. Saving creates it as a draft dataset ({{ tableCount }} {{ tableCount === 1 ? 'table' : 'tables' }}) and saves the report on it.
        } @else {
          The report is saved as a draft on the dataset {{ data.answer.datasetName }}.
        }
      </p>
      <div class="eb-field">
        <label for="sad-report">Report name</label>
        <input id="sad-report" class="eb-input" required maxlength="200" [value]="reportName()" (input)="reportName.set($any($event.target).value)" />
      </div>
      @if (proposal) {
        <div class="eb-field">
          <label for="sad-dataset">Dataset name</label>
          <input id="sad-dataset" class="eb-input" required maxlength="200" [value]="datasetName()" (input)="datasetName.set($any($event.target).value)" />
        </div>
        <div class="eb-field">
          <label for="sad-workspace">Workspace</label>
          <select id="sad-workspace" class="eb-select" [value]="workspaceId()" (change)="workspaceId.set(+$any($event.target).value)" [disabled]="!editable().length">
            @for (ws of editable(); track ws.id) {
              <option [value]="ws.id" [selected]="ws.id === workspaceId()">{{ ws.name }}</option>
            }
          </select>
        </div>
      }
      @if (error()) {
        <div class="eb-banner eb-banner--danger" role="alert"><eb-icon name="alert" /><div class="eb-banner__body">{{ error() }}</div></div>
      }
    </div>
    <div class="eb-dialog__footer">
      <button type="button" class="eb-btn" (click)="ref.close()">Cancel</button>
      <button type="submit" class="eb-btn eb-btn--primary" [disabled]="!canSave()" data-test="save-answer">
        @if (saving()) {
          <eb-spinner [size]="12" />
        }
        {{ proposal ? 'Save dataset and report' : 'Save report' }}
      </button>
    </div>
  </form>`,
})
export class SaveAnswerDialogComponent {
  protected readonly ref = inject<DialogRef<AskSaveResponse>>(DialogRef);
  protected readonly data = inject<SaveAnswerData>(DIALOG_DATA);
  private readonly api = inject(AiApi);
  private readonly workspaces = inject(WorkspaceApi);
  private readonly auth = inject(AuthService);

  protected readonly proposal = this.data.answer.proposedDataset;
  protected readonly tableCount = this.proposal?.tables.length ?? 0;
  protected readonly reportName = signal((this.data.answer.title ?? '').trim().slice(0, 200) || 'AI report');
  protected readonly datasetName = signal((this.proposal?.name ?? '').trim().slice(0, 200) || 'AI dataset');
  protected readonly workspaceId = signal(this.data.workspaceId);
  protected readonly saving = signal(false);
  protected readonly error = signal<string | null>(null);
  private readonly list = rxResource({ loader: () => this.workspaces.list() });
  /** Workspaces the user may save into (contributor or more); the asked-in one while they load. */
  protected readonly editable = computed(() => {
    const all = this.list.value() ?? [];
    const allowed = all.filter((w) => isContributor(w.myRole, this.auth.roles()));
    return allowed.length ? allowed : all.filter((w) => w.id === this.data.workspaceId);
  });
  protected readonly canSave = computed(
    () => !!this.reportName().trim() && (!this.proposal || !!this.datasetName().trim()) && !this.saving(),
  );

  constructor() {
    // Keep the choice valid once the list arrives: the asked-in workspace when allowed, else the first allowed.
    effect(() => {
      const allowed = this.editable();
      untracked(() => {
        if (allowed.length && !allowed.some((w) => w.id === this.workspaceId())) this.workspaceId.set(allowed[0].id);
      });
    });
  }

  /** The request: the report built from the answer as the designer would, and the proposal when there is one. */
  request(): AskSaveRequest {
    const answer = this.data.answer;
    const workspaceId = this.proposal ? this.workspaceId() : this.data.workspaceId;
    const draft = askToDraft(answer, answer.datasetId ?? 0, workspaceId);
    const report = draftToRequest(draft, this.reportName(), AI_REPORT_NOTE);
    return {
      workspaceId,
      datasetId: this.proposal ? null : answer.datasetId,
      proposedDataset: this.proposal ? { ...this.proposal, workspaceId } : null,
      datasetName: this.proposal ? this.datasetName().trim() : null,
      conversationId: this.data.conversationId,
      reportName: report.name,
      description: null,
      visual: report.visual,
      query: report.query,
      note: AI_REPORT_NOTE,
    };
  }

  save(): void {
    if (!this.canSave()) return;
    this.saving.set(true);
    this.error.set(null);
    this.api.saveAnswer(this.request()).subscribe({
      next: (saved) => this.ref.close(saved),
      error: (e: unknown) => {
        this.saving.set(false);
        this.error.set(`Could not save: ${errorMessage(e)}`);
      },
    });
  }
}
