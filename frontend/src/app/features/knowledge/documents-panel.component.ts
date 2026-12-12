import { ChangeDetectionStrategy, Component, computed, inject, input, signal } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { KnowledgeApi } from '@core/api/knowledge-api.service';
import { DocumentKind, KnowledgeDocument } from '@core/api/knowledge-models';
import { errorMessage } from '@core/http/api-error';
import { ToastService } from '@core/notify/toast.service';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { AgoPipe } from '@shared/pipes/format.pipes';
import { ACCEPTED_FILES, DOCUMENT_KINDS, documentKindLabel, formatBytes, readLabel } from './document-facts';
import { DocumentReviewComponent } from './document-review.component';

/**
 * Documents that describe the data (specs, change requests, policies): upload, list, and open one to review the
 * facts the AI read from it. Stewards upload and review; reading with the AI is for administrators.
 */
@Component({
  selector: 'eb-documents-panel',
  imports: [IconComponent, EmptyStateComponent, ErrorStateComponent, SkeletonComponent, AgoPipe, DocumentReviewComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './documents-panel.component.html',
  styleUrl: './documents-panel.component.scss',
})
export class DocumentsPanelComponent {
  private readonly api = inject(KnowledgeApi);
  private readonly toast = inject(ToastService);
  private readonly dialogs = inject(DialogService);

  /** The schema chosen on the page; uploads need one. */
  readonly schemaId = input<number | null>(null);
  readonly schemas = input<{ schemaId: number; schema: string }[]>([]);
  readonly canRead = input(false);

  protected readonly documents = rxResource({ request: () => ({ schemaId: this.schemaId() }), loader: ({ request }) => this.api.documents(request.schemaId) });
  protected readonly openId = signal<number | null>(null);

  protected readonly kinds = DOCUMENT_KINDS;
  protected readonly accept = ACCEPTED_FILES;
  protected readonly kindLabel = documentKindLabel;
  protected readonly readLabel = readLabel;
  protected readonly size = formatBytes;

  // ---- upload form
  protected readonly file = signal<File | null>(null);
  protected readonly title = signal('');
  protected readonly kind = signal<DocumentKind>('SPEC');
  protected readonly uploadSchema = signal<number | null>(null);
  protected readonly uploading = signal(false);
  protected readonly error = signal<string | null>(null);
  /** The page's schema, else the one picked in the form. */
  protected readonly targetSchema = computed(() => this.schemaId() ?? this.uploadSchema());

  protected chooseFile(input: HTMLInputElement): void {
    this.file.set(input.files?.[0] ?? null);
    this.error.set(null);
  }

  protected setKind(value: string): void {
    this.kind.set(value as DocumentKind);
  }

  protected setUploadSchema(value: string): void {
    this.uploadSchema.set(value ? Number(value) : null);
  }

  protected upload(input: HTMLInputElement): void {
    const file = this.file();
    const schemaId = this.targetSchema();
    if (!file || schemaId === null) {
      this.error.set(file ? 'Choose the schema the document is about.' : 'Choose a file.');
      return;
    }
    this.uploading.set(true);
    this.error.set(null);
    this.api.uploadDocument(schemaId, file, this.title(), this.kind()).subscribe({
      next: (doc) => {
        this.uploading.set(false);
        this.file.set(null);
        this.title.set('');
        input.value = '';
        this.toast.success(`“${doc.title}” uploaded: ${doc.chunks} ${doc.chunks === 1 ? 'part' : 'parts'} of text.`);
        this.documents.reload();
        this.openId.set(doc.id);
      },
      error: (e: unknown) => {
        this.uploading.set(false);
        this.error.set(errorMessage(e));
      },
    });
  }

  protected open(doc: KnowledgeDocument): void {
    this.openId.set(doc.id);
  }

  protected back(): void {
    this.openId.set(null);
    this.documents.reload();
  }

  protected async remove(doc: KnowledgeDocument): Promise<void> {
    const ok = await this.dialogs.confirm({
      title: `Delete “${doc.title}”?`,
      message: 'Its text and facts are deleted. What approved facts created (terms, descriptions, joins) stays.',
      confirmLabel: 'Delete',
      danger: true,
    });
    if (!ok) return;
    this.api.deleteDocument(doc.id).subscribe(() => {
      this.toast.success(`“${doc.title}” deleted.`);
      if (this.openId() === doc.id) this.openId.set(null);
      this.documents.reload();
    });
  }
}
