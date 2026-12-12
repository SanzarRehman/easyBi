import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { SILENT_ERRORS } from '../http/api-error';
import { ConversationApi } from './conversation-api.service';

describe('ConversationApi', () => {
  let backend: HttpTestingController;
  let api: ConversationApi;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    backend = TestBed.inject(HttpTestingController);
    api = TestBed.inject(ConversationApi);
  });

  afterEach(() => backend.verify());

  it('answers a clarification by its id and the option index, silently', () => {
    api.choose(9, 31, 1).subscribe();
    const req = backend.expectOne((r) => r.method === 'POST' && r.url === '/api/conversations/9/messages');
    expect(req.request.body).toEqual({ clarificationId: 31, choice: 1, run: true });
    expect(req.request.context.get(SILENT_ERRORS)).toBeTrue();
    req.flush({});
  });
});
