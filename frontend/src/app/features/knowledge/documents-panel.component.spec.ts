import { ComponentFixture, TestBed, fakeAsync, flush } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { KnowledgeApi } from '@core/api/knowledge-api.service';
import { ApiError } from '@core/http/api-error';
import { ToastService } from '@core/notify/toast.service';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { of, throwError } from 'rxjs';
import { DocumentsPanelComponent } from './documents-panel.component';
import { knowledgeDocument } from './knowledge-fixtures';

describe('DocumentsPanelComponent', () => {
  let fixture: ComponentFixture<DocumentsPanelComponent>;
  let el: HTMLElement;
  let api: jasmine.SpyObj<KnowledgeApi>;
  let toast: jasmine.SpyObj<ToastService>;
  let dialogs: jasmine.SpyObj<DialogService>;

  beforeEach(() => {
    api = jasmine.createSpyObj<KnowledgeApi>('KnowledgeApi', ['documents', 'uploadDocument', 'deleteDocument', 'document', 'facts', 'documentImpact']);
    api.document.and.returnValue(of(knowledgeDocument()));
    api.facts.and.returnValue(of({ items: [], page: 0, size: 50, total: 0 }));
    toast = jasmine.createSpyObj<ToastService>('ToastService', ['success', 'error']);
    dialogs = jasmine.createSpyObj<DialogService>('DialogService', ['confirm']);
  });

  function render(schemaId: number | null = 3, list = [knowledgeDocument(), knowledgeDocument({ id: 5, title: 'Spec', kind: 'SPEC', readStatus: 'RUNNING', pages: null, approved: 1 })]): void {
    api.documents.and.returnValue(of(list));
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: KnowledgeApi, useValue: api },
        { provide: ToastService, useValue: toast },
        { provide: DialogService, useValue: dialogs },
      ],
    });
    fixture = TestBed.createComponent(DocumentsPanelComponent);
    fixture.componentRef.setInput('schemaId', schemaId);
    fixture.componentRef.setInput('schemas', [
      { schemaId: 3, schema: 'sales' },
      { schemaId: 6, schema: 'hr' },
    ]);
    fixture.componentRef.setInput('canRead', true);
    settle();
    el = fixture.nativeElement;
  }
  function settle(): void {
    for (let i = 0; i < 3; i++) {
      fixture.detectChanges();
      flush();
    }
  }
  const q = <T extends Element = HTMLElement>(sel: string) => el.querySelector(sel) as T | null;
  function pick(file: File): void {
    const input = q<HTMLInputElement>('[data-test="file"]')!;
    const files = new DataTransfer();
    files.items.add(file);
    input.files = files.files;
    input.dispatchEvent(new Event('change'));
    settle();
  }

  it('lists the documents of the schema with their reading state', fakeAsync(() => {
    render();
    expect(api.documents).toHaveBeenCalledWith(3);
    const rows = Array.from(el.querySelectorAll('[data-test="document"]')).map((r) => r.textContent!.replace(/\s+/g, ' '));
    expect(rows[0]).toContain('CR 42');
    expect(rows[0]).toContain('3 pages');
    expect(rows[0]).toContain('2 facts to review');
    expect(rows[1]).toContain('Reading: 2 of 2 parts');
    expect(rows[1]).toContain('1 approved');
    expect(q('[data-test="upload-schema"]')).toBeNull();
  }));

  it('shows empty and error states', fakeAsync(() => {
    render(3, []);
    expect(el.textContent).toContain('No documents yet');
    TestBed.resetTestingModule();
    api.documents.and.returnValue(throwError(() => new ApiError(500, 'boom')));
    TestBed.configureTestingModule({
      providers: [provideRouter([]), { provide: KnowledgeApi, useValue: api }, { provide: ToastService, useValue: toast }, { provide: DialogService, useValue: dialogs }],
    });
    fixture = TestBed.createComponent(DocumentsPanelComponent);
    settle();
    expect(fixture.nativeElement.textContent).toContain('Could not load the documents');
  }));

  it('uploads a document and opens it', fakeAsync(() => {
    render(null);
    expect(api.documents).toHaveBeenCalledWith(null);
    expect(q<HTMLButtonElement>('[data-test="upload-button"]')!.disabled).toBeTrue();
    pick(new File(['text'], 'cr.md'));
    q<HTMLFormElement>('.upload-form')!.dispatchEvent(new Event('submit'));
    settle();
    expect(q('[data-test="upload-error"]')!.textContent).toContain('Choose the schema');

    const schema = q<HTMLSelectElement>('[data-test="upload-schema"]')!;
    schema.value = '6';
    schema.dispatchEvent(new Event('change'));
    const kind = q<HTMLSelectElement>('[data-test="kind"]')!;
    kind.value = 'CR';
    kind.dispatchEvent(new Event('change'));
    const title = q<HTMLInputElement>('[data-test="title"]')!;
    title.value = 'CR 42';
    title.dispatchEvent(new Event('input'));
    api.uploadDocument.and.returnValue(throwError(() => new ApiError(409, 'This file was uploaded already')));
    q<HTMLButtonElement>('[data-test="upload-button"]')!.click();
    settle();
    expect(q('[data-test="upload-error"]')!.textContent).toContain('uploaded already');

    api.uploadDocument.and.returnValue(of(knowledgeDocument({ id: 9, chunks: 1 })));
    q<HTMLButtonElement>('[data-test="upload-button"]')!.click();
    settle();
    expect(api.uploadDocument).toHaveBeenCalledWith(6, jasmine.any(File), 'CR 42', 'CR');
    expect(toast.success).toHaveBeenCalledWith('“CR 42” uploaded: 1 part of text.');
    expect(q('eb-document-review')).not.toBeNull();
    expect(api.document).toHaveBeenCalledWith(9);

    q<HTMLButtonElement>('[data-test="back"]')!.click();
    settle();
    expect(q('eb-document-review')).toBeNull();
  }));

  it('says when no file is chosen', fakeAsync(() => {
    render();
    q<HTMLFormElement>('.upload-form')!.dispatchEvent(new Event('submit'));
    settle();
    expect(q('[data-test="upload-error"]')!.textContent).toContain('Choose a file');
  }));

  it('opens and deletes documents after confirming', fakeAsync(() => {
    render();
    const first = q('[data-test="document"]')!;
    first.querySelector<HTMLButtonElement>('.title')!.click();
    settle();
    expect(q('eb-document-review')).not.toBeNull();
    q<HTMLButtonElement>('[data-test="back"]')!.click();
    settle();

    dialogs.confirm.and.resolveTo(false);
    q<HTMLButtonElement>('[data-test="document"] .actions .eb-btn--icon')!.click();
    settle();
    expect(api.deleteDocument).not.toHaveBeenCalled();
    dialogs.confirm.and.resolveTo(true);
    api.deleteDocument.and.returnValue(of(undefined));
    q<HTMLButtonElement>('[data-test="document"] .actions .eb-btn--icon')!.click();
    settle();
    expect(api.deleteDocument).toHaveBeenCalledWith(4);
    expect(toast.success).toHaveBeenCalledWith('“CR 42” deleted.');
  }));
});
