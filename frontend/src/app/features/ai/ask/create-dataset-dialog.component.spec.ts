import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { TestBed } from '@angular/core/testing';
import { DatasetApi } from '@core/api/dataset-api.service';
import { DatasetValidation } from '@core/api/models';
import { ApiError } from '@core/http/api-error';
import { dataset } from '@features/reports/testing/report-fixtures';
import { of, throwError } from 'rxjs';
import { proposedAnswer } from '../testing/ai-fixtures';
import { CreateDatasetDialogComponent } from './create-dataset-dialog.component';

describe('CreateDatasetDialogComponent', () => {
  const proposal = proposedAnswer().proposedDataset!;
  const ds = dataset();
  const validation: DatasetValidation = {
    tables: [
      ds.tables[0],
      { ...ds.tables[0], alias: 'proc', tableId: 95, table: 'act_re_procdef', parentAlias: 'task', joinType: 'LEFT', cardinality: 'MANY_TO_ONE', joinColumns: [{ parentColumn: 'proc_def_id_', childColumn: 'id_' }] },
    ],
    fields: ds.fields,
    warnings: ['A warning'],
  };
  let api: jasmine.SpyObj<DatasetApi>;
  let ref: { close: jasmine.Spy };

  function render(valid = true) {
    api = jasmine.createSpyObj<DatasetApi>('DatasetApi', ['validate', 'create']);
    api.validate.and.returnValue(valid ? of(validation) : throwError(() => new ApiError(400, 'Unknown table 95')));
    api.create.and.returnValue(of(44));
    ref = { close: jasmine.createSpy('close') };
    TestBed.configureTestingModule({
      providers: [
        { provide: DatasetApi, useValue: api },
        { provide: DialogRef, useValue: ref },
        { provide: DIALOG_DATA, useValue: { proposal } },
      ],
    });
    const fixture = TestBed.createComponent(CreateDatasetDialogComponent);
    fixture.detectChanges();
    return fixture;
  }

  it('lists the resolved tables, joins, fields and warnings, labelled as AI', async () => {
    const fixture = render();
    await fixture.whenStable();
    fixture.detectChanges();
    const text = fixture.nativeElement.textContent;
    expect(api.validate).toHaveBeenCalledWith(proposal);
    expect(text).toContain('Proposed by AI');
    expect(text).toContain('s.act_ru_task');
    expect(text).toContain('left join to task on task.proc_def_id_ = proc.id_, many to one');
    expect(text).toContain('Process');
    expect(text).toContain('Masked');
    expect(text).toContain('A warning');
  });

  it('creates the dataset with the edited name and closes with its id', async () => {
    const fixture = render();
    await fixture.whenStable();
    fixture.detectChanges();
    const name = fixture.nativeElement.querySelector('#cds-name') as HTMLInputElement;
    name.value = '  My dataset ';
    name.dispatchEvent(new Event('input'));
    fixture.detectChanges();
    (fixture.nativeElement.querySelector('form') as HTMLFormElement).dispatchEvent(new Event('submit'));
    expect(api.create.calls.mostRecent().args[0]).toEqual(jasmine.objectContaining({ name: 'My dataset', workspaceId: 5, tables: proposal.tables }));
    expect(ref.close).toHaveBeenCalledWith({ id: 44, name: 'My dataset' });
  });

  it('shows why it cannot be created', async () => {
    const fixture = render(false);
    await fixture.whenStable();
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('This dataset is not valid: Unknown table 95');
    const submit = fixture.nativeElement.querySelector('button[type="submit"]') as HTMLButtonElement;
    expect(submit.disabled).toBeTrue();
  });

  it('keeps the dialog open when saving fails', async () => {
    const fixture = render();
    api.create.and.returnValue(throwError(() => new ApiError(403, 'Not allowed')));
    await fixture.whenStable();
    fixture.detectChanges();
    (fixture.nativeElement.querySelector('form') as HTMLFormElement).dispatchEvent(new Event('submit'));
    fixture.detectChanges();
    expect(ref.close).not.toHaveBeenCalled();
    expect(fixture.nativeElement.textContent).toContain('Could not create the dataset: Not allowed');
  });
});
