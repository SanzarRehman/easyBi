import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { ALLOW_ANONYMOUS, SILENT_ERRORS } from '../http/api-error';
import { EMBED_TOKEN_HEADER, ShareApi } from './share-api.service';
import { embedUrl, iframeSnippet, itemPath, shareLinkUrl } from './share-models';

describe('ShareApi', () => {
  let api: ShareApi;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    api = TestBed.inject(ShareApi);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('reads, adds and removes the shares of one item', () => {
    api.shares('DASHBOARD', 4).subscribe();
    http.expectOne({ method: 'GET', url: '/api/shares/dashboards/4' }).flush({ people: [], link: null });

    api.share('REPORT', 9, 3, 'EDIT').subscribe();
    const put = http.expectOne({ method: 'PUT', url: '/api/shares/reports/9/users/3' });
    expect(put.request.body).toEqual({ level: 'EDIT' });
    put.flush(null);

    api.unshare('REPORT', 9, 3).subscribe();
    http.expectOne({ method: 'DELETE', url: '/api/shares/reports/9/users/3' }).flush(null);
  });

  it('creates and revokes the organisation link, and redeems a token in the body', () => {
    api.createLink('DASHBOARD', 2).subscribe();
    http.expectOne({ method: 'POST', url: '/api/shares/dashboards/2/link' }).flush({ id: 1, token: 'ebl_x', createdAt: '' });
    api.revokeLink('DASHBOARD', 2).subscribe();
    http.expectOne({ method: 'DELETE', url: '/api/shares/dashboards/2/link' }).flush(null);

    api.redeem('ebl_secret').subscribe();
    const redeem = http.expectOne({ method: 'POST', url: '/api/shares/redeem' });
    expect(redeem.request.body).toEqual({ token: 'ebl_secret' });
    expect(redeem.request.context.get(SILENT_ERRORS)).toBeTrue();
    redeem.flush({ itemType: 'REPORT', itemId: 5 });

    api.sharedWithMe().subscribe();
    http.expectOne('/api/shares/with-me').flush([]);
  });

  it('manages embed tokens', () => {
    api.embedConfig().subscribe();
    http.expectOne('/api/embed/config').flush({});
    api.embedTokens().subscribe();
    http.expectOne('/api/embed/tokens').flush([]);
    api.embedTokens('DASHBOARD', 7).subscribe();
    http.expectOne('/api/embed/tokens?type=dashboard&id=7').flush([]);
    api.createEmbedToken({ itemType: 'REPORT', itemId: 3, expiresInDays: 10 }).subscribe();
    const create = http.expectOne({ method: 'POST', url: '/api/embed/tokens' });
    expect(create.request.body.expiresInDays).toBe(10);
    create.flush({ view: {}, token: 'ebe_x' });
    api.revokeEmbedToken(8).subscribe();
    http.expectOne({ method: 'DELETE', url: '/api/embed/tokens/8' }).flush(null);
  });

  it('sends the public token as a header, never in the URL, and never redirects to sign-in', () => {
    api.publicDashboard(4, 'ebe_tok').subscribe();
    const detail = http.expectOne('/api/embed/public/dashboards/4');
    expect(detail.request.headers.get(EMBED_TOKEN_HEADER)).toBe('ebe_tok');
    expect(detail.request.urlWithParams).not.toContain('ebe_tok');
    expect(detail.request.context.get(SILENT_ERRORS)).toBeTrue();
    expect(detail.request.context.get(ALLOW_ANONYMOUS)).toBeTrue();
    detail.flush({});

    api.runPublicDashboard(4, 'ebe_tok', { filters: [] }).subscribe();
    const run = http.expectOne({ method: 'POST', url: '/api/embed/public/dashboards/4/run' });
    expect(run.request.headers.get(EMBED_TOKEN_HEADER)).toBe('ebe_tok');
    run.flush({});

    api.publicReport(6, 'ebe_r').subscribe();
    http.expectOne('/api/embed/public/reports/6').flush({});
    api.runPublicReport(6, 'ebe_r', { filters: [] }).subscribe();
    const reportRun = http.expectOne({ method: 'POST', url: '/api/embed/public/reports/6/run' });
    expect(reportRun.request.headers.get(EMBED_TOKEN_HEADER)).toBe('ebe_r');
    reportRun.flush({});
  });
});

describe('share URLs', () => {
  it('builds item paths, links in the fragment, and embed URLs', () => {
    expect(itemPath('DASHBOARD', 3)).toBe('dashboards/3');
    expect(itemPath('REPORT', 3)).toBe('reports/3');
    expect(shareLinkUrl('https://bi.example.com', 'ebl_a')).toBe('https://bi.example.com/share#ebl_a');
    expect(embedUrl('https://bi.example.com', 'REPORT', 2)).toBe('https://bi.example.com/embed/reports/2');
    expect(embedUrl('https://bi.example.com', 'DASHBOARD', 2, 'a+b')).toBe('https://bi.example.com/embed/dashboards/2?token=a%2Bb');
  });

  it('escapes the title of an iframe snippet', () => {
    const html = iframeSnippet('https://x/embed/reports/1', 'Sales "Q1" <b>&');
    expect(html).toContain('title="Sales &quot;Q1&quot; &lt;b>&amp;"');
    expect(html).toContain('referrerpolicy="no-referrer"');
  });
});
