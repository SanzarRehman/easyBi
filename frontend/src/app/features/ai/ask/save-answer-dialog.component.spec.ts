import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { AiApi } from '@core/api/ai-api.service';
import { AskResponse, AskSaveResponse, WorkspaceView } from '@core/api/models';
import { WorkspaceApi } from '@core/api/workspace-api.service';
import { AuthService } from '@core/auth/auth.service';
import { ApiError } from '@core/http/api-error';
import { fakeAuth } from '@features/reports/testing/report-fixtures';
import { of, throwError } from 'rxjs';
import { askAnswer, proposedAnswer } from '../testing/ai-fixtures';
import { SaveAnswerDialogComponent } from './save-answer-dialog.component';

describe('SaveAnswerDialogComponent', () => {
  const saved: AskSaveResponse = { reportId: 32, reportName: 'Per process', datasetId: 44, datasetName: 'Tasks and processes', dataset: 'CREATED' };
  const space = (id: number, name: string, myRole: WorkspaceView['myRole']): WorkspaceView => ({
    id,
    name,
    description: null,
    createdBy: 'a',
    createdAt: '2026-01-01T00:00:00Z',
    myRole,
    memberCount: 1,
  });
  let api: jasmine.SpyObj<AiApi>;
  let ref: { close: jasmine.Spy };
  let fixture: ComponentFixture<SaveAnswerDialogComponent>;
  let el: HTMLElement;

  function render(answer: AskResponse, spaces = [space(5, 'Ops', 'CONTRIBUTOR'), space(6, 'Finance', 'VIEWER'), space(7, 'Sales', 'ADMIN')]) {
    api = jasmine.createSpyObj<AiApi>('AiApi', ['saveAnswer']);
    api.saveAnswer.and.returnValue(of(saved));
    ref = { close: jasmine.createSpy('close') };
    TestBed.configureTestingModule({
      providers: [
        { provide: AiApi, useValue: api },
        { provide: WorkspaceApi, useValue: { list: () => of(spaces) } },
        { provide: AuthService, useValue: fakeAuth(['ANALYST']) },
        { provide: DialogRef, useValue: ref },
        { provide: DIALOG_DATA, useValue: { answer, workspaceId: 5, conversationId: 12 } },
      ],
    });
    fixture = TestBed.createComponent(SaveAnswerDialogComponent);
    fixture.detectChanges();
    el = fixture.nativeElement;
  }

  function input(id: string): HTMLInputElement {
    return el.querySelector<HTMLInputElement>(`#${id}`)!;
  }

  function submit(): void {
    el.querySelector<HTMLButtonElement>('[data-test="save-answer"]')!.click();
    fixture.detectChanges();
  }

  it('saves a proposed dataset and the report in one request, in a workspace the user can edit', async () => {
    render(proposedAnswer());
    await fixture.whenStable();
    fixture.detectChanges();
    expect(el.textContent).toContain('Saving creates it as a draft dataset (2 tables)');
    expect(input('sad-report').value).toBe('Tasks per month');
    expect(input('sad-dataset').value).toBe('Tasks and processes');
    const options = Array.from(el.querySelectorAll<HTMLOptionElement>('#sad-workspace option')).map((o) => o.textContent!.trim());
    expect(options).toEqual(['Ops', 'Sales']);
    input('sad-dataset').value = 'Tasks by process';
    input('sad-dataset').dispatchEvent(new Event('input'));
    const select = el.querySelector<HTMLSelectElement>('#sad-workspace')!;
    select.value = '7';
    select.dispatchEvent(new Event('change'));
    fixture.detectChanges();
    expect(el.querySelector('[data-test="save-answer"]')!.textContent).toContain('Save dataset and report');
    submit();
    const request = api.saveAnswer.calls.mostRecent().args[0];
    expect(request).toEqual(
      jasmine.objectContaining({ workspaceId: 7, datasetId: null, datasetName: 'Tasks by process', conversationId: 12, reportName: 'Tasks per month', note: 'Created from an AI answer' }),
    );
    expect(request.proposedDataset?.workspaceId).toBe(7);
    expect(request.proposedDataset?.tables.length).toBe(2);
    expect(request.query.dimensions[0].field).toBe('proc_name');
    expect(request.visual.type).toBe('COLUMN');
    expect(ref.close).toHaveBeenCalledWith(saved);
  });

  it('saves on the existing dataset without dataset fields', () => {
    render(askAnswer());
    expect(input('sad-dataset')).toBeNull();
    expect(el.querySelector('#sad-workspace')).toBeNull();
    expect(el.textContent).toContain('on the dataset Tasks');
    input('sad-report').value = '  Monthly tasks ';
    input('sad-report').dispatchEvent(new Event('input'));
    fixture.detectChanges();
    submit();
    const request = api.saveAnswer.calls.mostRecent().args[0];
    expect(request).toEqual(jasmine.objectContaining({ workspaceId: 5, datasetId: 2, proposedDataset: null, datasetName: null, reportName: 'Monthly tasks' }));
    expect(request.visual.type).toBe('COLUMN');
  });

  it('keeps the dialog open with the error, and needs a name', () => {
    render(proposedAnswer(), []);
    api.saveAnswer.and.returnValue(throwError(() => new ApiError(409, 'A dataset with that name already exists in the workspace')));
    input('sad-report').value = ' ';
    input('sad-report').dispatchEvent(new Event('input'));
    fixture.detectChanges();
    expect(el.querySelector<HTMLButtonElement>('[data-test="save-answer"]')!.disabled).toBeTrue();
    input('sad-report').value = 'R';
    input('sad-report').dispatchEvent(new Event('input'));
    fixture.detectChanges();
    submit();
    expect(el.querySelector('[role="alert"]')!.textContent).toContain('already exists');
    expect(ref.close).not.toHaveBeenCalled();
    // No workspace list: the asked-in workspace is used.
    expect(api.saveAnswer.calls.mostRecent().args[0].workspaceId).toBe(5);
  });

  it('falls back to the asked-in workspace when the user may edit none of the listed ones', async () => {
    render(proposedAnswer(), [space(5, 'Ops', 'VIEWER'), space(9, 'Other', null)]);
    await fixture.whenStable();
    fixture.detectChanges();
    const options = Array.from(el.querySelectorAll<HTMLOptionElement>('#sad-workspace option')).map((o) => o.textContent!.trim());
    expect(options).toEqual(['Ops']);
  });

  it('moves the choice to an editable workspace when the asked-in one is not editable', async () => {
    render(proposedAnswer(), [space(5, 'Ops', 'VIEWER'), space(8, 'Plans', 'CONTRIBUTOR')]);
    await fixture.whenStable();
    fixture.detectChanges();
    submit();
    expect(api.saveAnswer.calls.mostRecent().args[0].workspaceId).toBe(8);
  });
});
