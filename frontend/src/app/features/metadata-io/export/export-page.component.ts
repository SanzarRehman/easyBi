import { AfterViewInit, ChangeDetectionStrategy, Component, ElementRef, computed, inject, input, signal } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { CatalogApi } from '@core/api/catalog-api.service';
import { MetadataIoApi } from '@core/api/metadata-io-api.service';
import { BundleExportRequest, DownloadedFile, MetadataArtifact, RelationshipExportState } from '@core/api/metadata-io-models';
import { WorkspaceApi } from '@core/api/workspace-api.service';
import { AuthService } from '@core/auth/auth.service';
import { ACCESS_EXPORTERS, KNOWLEDGE_EXPORTERS, METADATA_IMPORTERS, VIRTUAL_TABLE_EXPORTERS, importRoles } from '@core/metadata/metadata-roles';
import { ToastService } from '@core/notify/toast.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { Observable, catchError, of, switchMap, throwError } from 'rxjs';
import { ARTIFACT_META, artifactParam, exportErrorMessage } from '../metadata-meta';
import { SAVE_FILE } from '../save-file';
import { BundleExportComponent } from './bundle-export.component';
import { ConnectionScope, ConnectionScopeComponent, connectionOptions } from './connection-scope.component';

export const RELATIONSHIP_STATES: readonly { value: RelationshipExportState; label: string }[] = [
  { value: 'VERIFIED', label: 'Verified' },
  { value: 'PENDING_REVIEW', label: 'Pending review' },
  { value: 'INFERRED', label: 'Inferred' },
  { value: 'REJECTED', label: 'Rejected' },
  { value: 'ALL', label: 'Every state' },
];

/**
 * Export cards (/metadata/export[?artifact=]): glossary (XLSX or CSV), catalog annotations of one connection, the
 * relationships, a knowledge pack (stewards), and an environment bundle. Each download is saved with the server's file name. `?artifact=`
 * scrolls to that card and marks it.
 */
@Component({
  selector: 'eb-export-page',
  imports: [RouterLink, IconComponent, ErrorStateComponent, SpinnerComponent, ConnectionScopeComponent, BundleExportComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './export-page.component.html',
  styleUrl: './export-page.component.scss',
})
export class ExportPageComponent implements AfterViewInit {
  private readonly api = inject(MetadataIoApi);
  private readonly catalog = inject(CatalogApi);
  private readonly workspaceApi = inject(WorkspaceApi);
  private readonly auth = inject(AuthService);
  private readonly toast = inject(ToastService);
  private readonly save = inject(SAVE_FILE);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);

  readonly artifact = input<MetadataArtifact | null, unknown>(null, { transform: artifactParam });

  protected readonly meta = ARTIFACT_META;
  protected readonly states = RELATIONSHIP_STATES;
  protected readonly schemas = rxResource({ loader: () => this.catalog.schemas() });
  protected readonly workspaces = rxResource({ loader: () => this.workspaceApi.list() });
  protected readonly connections = computed(() => connectionOptions(this.schemas.value() ?? []));
  protected readonly canExportAccess = computed(() => this.auth.hasAnyRole(ACCESS_EXPORTERS));
  protected readonly canExportVirtualTables = computed(() => this.auth.hasAnyRole(VIRTUAL_TABLE_EXPORTERS));
  protected readonly canImport = computed(() => this.auth.hasAnyRole(METADATA_IMPORTERS));
  protected readonly canExportKnowledge = computed(() => this.auth.hasAnyRole(KNOWLEDGE_EXPORTERS));
  protected readonly canBundleImport = computed(() => this.auth.hasAnyRole(importRoles('BUNDLE')));

  protected readonly glossaryFormat = signal<'xlsx' | 'csv'>('xlsx');
  protected readonly catalogScope = signal<ConnectionScope>({ connectionId: null, schema: null });
  protected readonly relScope = signal<ConnectionScope>({ connectionId: null, schema: null });
  protected readonly relState = signal<RelationshipExportState>('VERIFIED');
  protected readonly knowledgeScope = signal<ConnectionScope>({ connectionId: null, schema: null });

  protected readonly busy = signal<MetadataArtifact | null>(null);
  protected readonly errors = signal<Partial<Record<MetadataArtifact, string>>>({});

  ngAfterViewInit(): void {
    const target = this.artifact();
    if (!target) return;
    setTimeout(() => {
      const card = this.host.nativeElement.querySelector<HTMLElement>(`#export-${target}`);
      card?.scrollIntoView?.({ block: 'start', behavior: 'smooth' });
      card?.focus({ preventScroll: true });
    });
  }

  exportGlossary(): void {
    this.run('GLOSSARY', this.api.exportGlossary(this.glossaryFormat()));
  }

  exportCatalog(): void {
    const scope = this.catalogScope();
    if (scope.connectionId === null) {
      this.fail('CATALOG', 'Choose a connection.');
      return;
    }
    this.run('CATALOG', this.keyOf(scope.connectionId).pipe(switchMap((key) => this.api.exportCatalog(key, scope.schema))));
  }

  exportRelationships(): void {
    const scope = this.relScope();
    const key$: Observable<string | null> = scope.connectionId === null ? of(null) : this.keyOf(scope.connectionId);
    this.run('RELATIONSHIPS', key$.pipe(switchMap((connection) => this.api.exportRelationships({ connection, schema: connection ? scope.schema : null, state: this.relState() }))));
  }

  exportKnowledge(): void {
    const scope = this.knowledgeScope();
    if (scope.connectionId === null) {
      this.fail('KNOWLEDGE', 'Choose a connection.');
      return;
    }
    this.run('KNOWLEDGE', this.keyOf(scope.connectionId).pipe(switchMap((key) => this.api.exportKnowledge(key, scope.schema))));
  }

  exportBundle(request: BundleExportRequest): void {
    this.run('BUNDLE', this.api.exportBundle(request));
  }

  protected setRelState(value: string): void {
    this.relState.set((RELATIONSHIP_STATES.find((s) => s.value === value)?.value ?? 'VERIFIED') as RelationshipExportState);
  }

  /** The connection's key (exports refer to connections by key), as the catalog schemas give it. */
  private keyOf(connectionId: number): Observable<string> {
    const key = this.connections().find((c) => c.id === connectionId)?.key;
    return key ? of(key) : throwError(() => new Error('This connection has no catalog to export yet.'));
  }

  private run(artifact: MetadataArtifact, download: Observable<DownloadedFile>): void {
    if (this.busy()) return;
    this.busy.set(artifact);
    this.fail(artifact, null);
    download.pipe(catchError((e: unknown) => of(exportErrorMessage(e)))).subscribe((result) => {
      this.busy.set(null);
      if (typeof result === 'string') {
        this.fail(artifact, result);
        return;
      }
      this.save(result.blob, result.fileName);
      this.toast.success(`Downloaded ${result.fileName}`);
    });
  }

  private fail(artifact: MetadataArtifact, message: string | null): void {
    this.errors.update((e) => ({ ...e, [artifact]: message ?? undefined }));
  }
}
