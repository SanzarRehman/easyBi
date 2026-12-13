import { ConversationApi } from '@core/api/conversation-api.service';
import { TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { AiApi } from '@core/api/ai-api.service';
import { AskSaveResponse } from '@core/api/models';
import { QueryApi } from '@core/api/query-api.service';
import { ApiError } from '@core/http/api-error';
import { ToastService } from '@core/notify/toast.service';
import { AiDraftHandoff } from '@shared/ai/ai-draft-handoff.service';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { fakeDialogs } from '@features/reports/testing/report-fixtures';
import { NEVER, of, throwError } from 'rxjs';
import { AI_RESULT, askAnswer, proposedAnswer } from '../testing/ai-fixtures';
import { AskActions } from './ask-actions.service';
import { AskSession, AskTurn } from './ask-session.service';
import { SaveAnswerDialogComponent } from './save-answer-dialog.component';

describe('AskActions', () => {
  let actions: AskActions;
  let session: AskSession;
  let dialogs: ReturnType<typeof fakeDialogs>;
  let queries: jasmine.SpyObj<QueryApi>;
  let toast: jasmine.SpyObj<ToastService>;
  let router: Router;

  const existing: AskSaveResponse = { reportId: 31, reportName: 'Monthly tasks', datasetId: 2, datasetName: 'Tasks', dataset: 'EXISTING' };
  const created: AskSaveResponse = { reportId: 32, reportName: 'Per process', datasetId: 44, datasetName: 'Tasks and processes', dataset: 'CREATED' };

  beforeEach(() => {
    dialogs = fakeDialogs();
    queries = jasmine.createSpyObj<QueryApi>('QueryApi', ['run']);
    queries.run.and.returnValue(of(AI_RESULT));
    toast = jasmine.createSpyObj<ToastService>('ToastService', ['success', 'info']);
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: ConversationApi, useValue: {} },
        { provide: AiApi, useValue: { ask: () => NEVER } },
        { provide: DialogService, useValue: dialogs },
        { provide: QueryApi, useValue: queries },
        { provide: ToastService, useValue: toast },
      ],
    });
    actions = TestBed.inject(AskActions);
    session = TestBed.inject(AskSession);
    router = TestBed.inject(Router);
    spyOn(router, 'navigate').and.resolveTo(true);
  });

  function turnWith(answer = askAnswer(), conversationId: number | null = null): AskTurn {
    const id = session.ask(5, 'q');
    session.patch(id, { state: 'done', answer, conversationId });
    return session.find(id)!;
  }

  it('opens the designer with an unsaved draft handed over by token', () => {
    actions.openInDesigner(turnWith());
    const [commands, extras] = (router.navigate as jasmine.Spy).calls.mostRecent().args;
    expect(commands).toEqual(['/reports/new']);
    expect(extras.queryParams.datasetId).toBe(2);
    const draft = TestBed.inject(AiDraftHandoff).take(extras.queryParams.aiDraft);
    expect(draft?.name).toBe('Tasks per month');
  });

  it('does nothing for an answer without a dataset', () => {
    actions.openInDesigner(turnWith(proposedAnswer()));
    expect(router.navigate).not.toHaveBeenCalled();
  });

  it('saves an answer on its dataset only after the dialog', async () => {
    const turn = turnWith(askAnswer(), 12);
    expect(await actions.save(turn)).toBeNull(); // dialog cancelled
    expect(session.find(turn.id)?.savedReport).toBeNull();
    dialogs.answers.set(SaveAnswerDialogComponent, existing);
    expect(await actions.save(session.find(turn.id)!)).toBe(31);
    const data = dialogs.open.calls.mostRecent().args[1];
    expect(data).toEqual(jasmine.objectContaining({ workspaceId: 5, conversationId: 12 }));
    expect(session.find(turn.id)?.savedReport).toEqual({ id: 31, name: 'Monthly tasks' });
    expect(queries.run).not.toHaveBeenCalled();
    expect(toast.success).toHaveBeenCalledWith('Report “Monthly tasks” saved.');
  });

  it('saves a proposed dataset and the report in one step, then runs the preview on the new dataset', async () => {
    dialogs.answers.set(SaveAnswerDialogComponent, created);
    const turn = turnWith(proposedAnswer());
    expect(await actions.save(turn)).toBe(32);
    expect(queries.run.calls.mostRecent().args[0].datasetId).toBe(44);
    const after = session.find(turn.id)!;
    expect(after.answer?.datasetId).toBe(44);
    expect(after.answer?.proposedDataset).toBeNull();
    expect(after.answer?.result).toEqual(AI_RESULT);
    expect(after.createdDataset).toBeTrue();
    expect(after.savedReport).toEqual({ id: 32, name: 'Per process' });
    expect(after.busy).toBeNull();
    expect(toast.success.calls.mostRecent().args[0]).toContain('Dataset “Tasks and processes” and report');
  });

  it('says when an earlier saved dataset was reused, and shows a failed preview on the answer', async () => {
    dialogs.answers.set(SaveAnswerDialogComponent, { ...created, dataset: 'REUSED' });
    queries.run.and.returnValue(throwError(() => new ApiError(400, 'Unknown field')));
    const turn = turnWith(proposedAnswer());
    expect(await actions.save(turn)).toBe(32);
    expect(toast.success.calls.mostRecent().args[0]).toContain('saved earlier');
    expect(session.find(turn.id)?.actionError).toContain('Unknown field');
    expect(session.find(turn.id)?.busy).toBeNull();
  });

  it('does not save while busy or without an answer', async () => {
    const turn = turnWith();
    session.patch(turn.id, { busy: 'rerun' });
    expect(await actions.save(session.find(turn.id)!)).toBeNull();
    session.patch(turn.id, { busy: null, answer: null });
    expect(await actions.save(session.find(turn.id)!)).toBeNull();
    expect(dialogs.open).not.toHaveBeenCalled();
  });

  it('adds to the dashboard, saving first (a proposed dataset too) or reusing the saved report', async () => {
    dialogs.answers.set(SaveAnswerDialogComponent, created);
    const add = jasmine.createSpy('add');
    const turn = turnWith(proposedAnswer());
    await actions.addToDashboard(turn, add);
    expect(add).toHaveBeenCalledWith(32);
    await actions.addToDashboard(session.find(turn.id)!, add);
    expect(dialogs.open).toHaveBeenCalledTimes(1);
    expect(add).toHaveBeenCalledTimes(2);
    expect(toast.info).toHaveBeenCalled();
  });

  it('adds nothing when the save is cancelled', async () => {
    const add = jasmine.createSpy('add');
    await actions.addToDashboard(turnWith(), add);
    expect(add).not.toHaveBeenCalled();
  });
});
