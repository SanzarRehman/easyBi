import { ConversationApi } from '@core/api/conversation-api.service';
import { TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { AiApi } from '@core/api/ai-api.service';
import { QueryApi } from '@core/api/query-api.service';
import { ReportApi } from '@core/api/report-api.service';
import { ApiError } from '@core/http/api-error';
import { ToastService } from '@core/notify/toast.service';
import { AiDraftHandoff } from '@shared/ai/ai-draft-handoff.service';
import { AI_REPORT_NOTE } from '@shared/ai/ask-draft';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { SaveDialogComponent } from '@features/reports/dialogs/save-dialog.component';
import { fakeDialogs } from '@features/reports/testing/report-fixtures';
import { NEVER, of, throwError } from 'rxjs';
import { AI_RESULT, askAnswer, proposedAnswer } from '../testing/ai-fixtures';
import { AskActions } from './ask-actions.service';
import { AskSession, AskTurn } from './ask-session.service';
import { CreateDatasetDialogComponent } from './create-dataset-dialog.component';

describe('AskActions', () => {
  let actions: AskActions;
  let session: AskSession;
  let dialogs: ReturnType<typeof fakeDialogs>;
  let reports: jasmine.SpyObj<ReportApi>;
  let queries: jasmine.SpyObj<QueryApi>;
  let toast: jasmine.SpyObj<ToastService>;
  let router: Router;

  beforeEach(() => {
    dialogs = fakeDialogs();
    reports = jasmine.createSpyObj<ReportApi>('ReportApi', ['create']);
    reports.create.and.returnValue(of(31));
    queries = jasmine.createSpyObj<QueryApi>('QueryApi', ['run']);
    queries.run.and.returnValue(of(AI_RESULT));
    toast = jasmine.createSpyObj<ToastService>('ToastService', ['success', 'info']);
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: ConversationApi, useValue: {} },
        { provide: AiApi, useValue: { ask: () => NEVER } },
        { provide: DialogService, useValue: dialogs },
        { provide: ReportApi, useValue: reports },
        { provide: QueryApi, useValue: queries },
        { provide: ToastService, useValue: toast },
      ],
    });
    actions = TestBed.inject(AskActions);
    session = TestBed.inject(AskSession);
    router = TestBed.inject(Router);
    spyOn(router, 'navigate').and.resolveTo(true);
  });

  function turnWith(answer = askAnswer()): AskTurn {
    const id = session.ask(5, 'q');
    session.patch(id, { state: 'done', answer });
    return session.find(id)!;
  }

  it('opens the designer with an unsaved draft handed over by token', () => {
    actions.openInDesigner(turnWith());
    const [commands, extras] = (router.navigate as jasmine.Spy).calls.mostRecent().args;
    expect(commands).toEqual(['/reports/new']);
    expect(extras.queryParams.datasetId).toBe(2);
    const draft = TestBed.inject(AiDraftHandoff).take(extras.queryParams.aiDraft);
    expect(draft?.name).toBe('Tasks per month');
    expect(reports.create).not.toHaveBeenCalled();
  });

  it('does nothing for an answer without a dataset', () => {
    actions.openInDesigner(turnWith(proposedAnswer()));
    expect(router.navigate).not.toHaveBeenCalled();
  });

  it('saves as a report only after the dialog, with the AI note', async () => {
    const turn = turnWith();
    expect(await actions.saveAsReport(turn)).toBeNull(); // dialog cancelled
    expect(reports.create).not.toHaveBeenCalled();
    dialogs.answers.set(SaveDialogComponent, { name: 'Monthly tasks', note: '' });
    expect(await actions.saveAsReport(turn)).toBe(31);
    const request = reports.create.calls.mostRecent().args[0];
    expect(request.name).toBe('Monthly tasks');
    expect(request.note).toBe(AI_REPORT_NOTE);
    expect(request.query.datasetId).toBe(2);
    expect(session.find(turn.id)?.savedReport).toEqual({ id: 31, name: 'Monthly tasks' });
  });

  it('shows a save failure on the answer', async () => {
    dialogs.answers.set(SaveDialogComponent, { name: 'X', note: 'n' });
    reports.create.and.returnValue(throwError(() => new ApiError(403, 'No permission')));
    const turn = turnWith();
    expect(await actions.saveAsReport(turn)).toBeNull();
    expect(session.find(turn.id)?.actionError).toContain('No permission');
    expect(session.find(turn.id)?.busy).toBeNull();
  });

  it('adds to the dashboard, saving first or reusing the saved report', async () => {
    dialogs.answers.set(SaveDialogComponent, { name: 'X', note: '' });
    const add = jasmine.createSpy('add');
    const turn = turnWith();
    await actions.addToDashboard(turn, add);
    expect(add).toHaveBeenCalledWith(31);
    await actions.addToDashboard(session.find(turn.id)!, add);
    expect(reports.create).toHaveBeenCalledTimes(1);
    expect(add).toHaveBeenCalledTimes(2);
  });

  it('creates the proposed dataset, then runs the query on it', async () => {
    const turn = turnWith(proposedAnswer());
    await actions.createDataset(turn); // cancelled
    expect(queries.run).not.toHaveBeenCalled();
    dialogs.answers.set(CreateDatasetDialogComponent, { id: 44, name: 'Tasks and processes' });
    await actions.createDataset(session.find(turn.id)!);
    expect(queries.run.calls.mostRecent().args[0].datasetId).toBe(44);
    const after = session.find(turn.id)!;
    expect(after.answer?.datasetId).toBe(44);
    expect(after.answer?.proposedDataset).toBeNull();
    expect(after.answer?.result).toEqual(AI_RESULT);
    expect(after.createdDataset).toBeTrue();
    expect(after.busy).toBeNull();
  });

  it('reports a failed run after the dataset was created', async () => {
    dialogs.answers.set(CreateDatasetDialogComponent, { id: 44, name: 'D' });
    queries.run.and.returnValue(throwError(() => new ApiError(400, 'Unknown field')));
    const turn = turnWith(proposedAnswer());
    await actions.createDataset(turn);
    expect(session.find(turn.id)?.actionError).toContain('Unknown field');
  });
});
