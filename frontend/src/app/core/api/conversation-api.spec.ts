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

  it('rates an answer and withdraws the rating, silently', () => {
    api.rate(9, 2, 'DOWN', 'WRONG_FILTER', 'year').subscribe();
    const rate = backend.expectOne((r) => r.method === 'PUT' && r.url === '/api/conversations/9/messages/2/feedback');
    expect(rate.request.body).toEqual({ rating: 'DOWN', reason: 'WRONG_FILTER', comment: 'year' });
    expect(rate.request.context.get(SILENT_ERRORS)).toBeTrue();
    rate.flush({});
    api.rate(9, 2, 'UP').subscribe();
    expect(backend.expectOne('/api/conversations/9/messages/2/feedback').request.body).toEqual({ rating: 'UP', reason: null, comment: null });
    api.unrate(9, 2).subscribe();
    expect(backend.expectOne('/api/conversations/9/messages/2/feedback').request.method).toBe('DELETE');
  });
});
