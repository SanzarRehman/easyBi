import { TestBed } from '@angular/core/testing';
import { KnowledgeApi } from '@core/api/knowledge-api.service';
import { PrepareResult } from '@core/api/knowledge-models';
import { ToastService } from '@core/notify/toast.service';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { of, throwError } from 'rxjs';
import { SchemaPrepareService, prepareSummary } from './schema-prepare.service';

function result(overrides: Partial<PrepareResult> = {}): PrepareResult {
  return { schemaId: 3, descriptionJobId: 9, joinCheckId: 4, tablesToDescribe: 2, notes: [], ...overrides };
}

describe('prepareSummary', () => {
  it('says what started and what did not', () => {
    expect(prepareSummary('sales', result())).toEqual({ started: true, message: 'Preparing sales: describing 2 tables and checking its joins against the data.' });
    expect(prepareSummary('sales', result({ joinCheckId: null, tablesToDescribe: 1, notes: ['Joins: A check is running'] })).message).toBe(
      'Preparing sales: describing 1 table. Joins: A check is running.',
    );
    expect(prepareSummary('sales', result({ descriptionJobId: null, joinCheckId: null, notes: ['Descriptions: AI is off.'] }))).toEqual({
      started: false,
      message: 'Nothing started for sales. Descriptions: AI is off.',
    });
  });
});

describe('SchemaPrepareService', () => {
  let service: SchemaPrepareService;
  let api: jasmine.SpyObj<KnowledgeApi>;
  let toast: jasmine.SpyObj<ToastService>;
  let dialogs: jasmine.SpyObj<DialogService>;

  beforeEach(() => {
    api = jasmine.createSpyObj<KnowledgeApi>('KnowledgeApi', ['prepare']);
    toast = jasmine.createSpyObj<ToastService>('ToastService', ['success', 'warning']);
    dialogs = jasmine.createSpyObj<DialogService>('DialogService', ['confirm']);
    TestBed.configureTestingModule({
      providers: [
        { provide: KnowledgeApi, useValue: api },
        { provide: ToastService, useValue: toast },
        { provide: DialogService, useValue: dialogs },
      ],
    });
    service = TestBed.inject(SchemaPrepareService);
  });

  it('asks first and does nothing when cancelled', async () => {
    dialogs.confirm.and.resolveTo(false);
    expect(await service.prepare(3, 'sales')).toBeFalse();
    expect(api.prepare).not.toHaveBeenCalled();
  });

  it('prepares and reports what started', async () => {
    dialogs.confirm.and.resolveTo(true);
    api.prepare.and.returnValue(of(result()));
    expect(await service.prepare(3, 'sales')).toBeTrue();
    expect(api.prepare).toHaveBeenCalledWith(3);
    expect(toast.success).toHaveBeenCalledWith(jasmine.stringContaining('describing 2 tables'));
  });

  it('warns when nothing started, and swallows errors the HTTP layer showed', async () => {
    dialogs.confirm.and.resolveTo(true);
    api.prepare.and.returnValue(of(result({ descriptionJobId: null, joinCheckId: null, notes: ['x'] })));
    expect(await service.prepare(3, 'sales')).toBeFalse();
    expect(toast.warning).toHaveBeenCalled();
    api.prepare.and.returnValue(throwError(() => new Error('503')));
    expect(await service.prepare(3, 'sales')).toBeFalse();
  });
});
