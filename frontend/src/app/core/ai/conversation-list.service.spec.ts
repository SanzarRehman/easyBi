import { TestBed } from '@angular/core/testing';
import { ConversationApi } from '@core/api/conversation-api.service';
import { ConversationSummary, Page } from '@core/api/models';
import { ApiError } from '@core/http/api-error';
import { of, throwError } from 'rxjs';
import { ConversationList } from './conversation-list.service';

describe('ConversationList', () => {
  const summary = { id: 1, title: 'Tasks', workspaceId: 1, workspaceName: 'Sales' } as ConversationSummary;

  function setup(list: jasmine.Spy): ConversationList {
    TestBed.configureTestingModule({ providers: [{ provide: ConversationApi, useValue: { list } }] });
    return TestBed.inject(ConversationList);
  }

  it('loads the latest conversations', () => {
    const list = jasmine.createSpy('list').and.returnValue(of({ items: [summary], page: 0, size: 30, total: 1 } as Page<ConversationSummary>));
    const service = setup(list);
    service.reload();
    expect(list).toHaveBeenCalledWith({ size: 30 });
    expect(service.items()).toEqual([summary]);
    expect(service.loading()).toBeFalse();
    expect(service.failed()).toBeFalse();
  });

  it('remembers a failure and keeps what it had', () => {
    const list = jasmine.createSpy('list').and.returnValue(throwError(() => new ApiError(500, 'Boom')));
    const service = setup(list);
    service.reload();
    expect(service.failed()).toBeTrue();
    expect(service.loading()).toBeFalse();
    expect(service.items()).toEqual([]);
  });
});
