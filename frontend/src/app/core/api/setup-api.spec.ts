import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { SILENT_ERRORS } from '../http/api-error';
import { SetupApi } from './setup-api.service';

describe('SetupApi', () => {
  let api: SetupApi;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    api = TestBed.inject(SetupApi);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('reads the overview silently', () => {
    api.connections().subscribe();
    const req = http.expectOne('/api/setup/connections');
    expect(req.request.method).toBe('GET');
    expect(req.request.context.get(SILENT_ERRORS)).toBeTrue();
    req.flush({ connections: [] });
  });

  it('reads the status of a connection, with or without a schema', () => {
    api.status(4).subscribe();
    http.expectOne('/api/setup/status?connection=4').flush({});
    api.status(4, 9).subscribe();
    http.expectOne('/api/setup/status?connection=4&schema=9').flush({});
    api.status(4, null).subscribe();
    http.expectOne('/api/setup/status?connection=4').flush({});
  });
});
