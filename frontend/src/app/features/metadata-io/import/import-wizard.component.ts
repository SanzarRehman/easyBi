import { ChangeDetectionStrategy, Component, DestroyRef, ElementRef, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { RouterLink } from '@angular/router';
import { MetadataIoApi } from '@core/api/metadata-io-api.service';
import { ImportMode, METADATA_ARTIFACTS, MetadataArtifact } from '@core/api/metadata-io-models';
import { AuthService } from '@core/auth/auth.service';
import { importRoles } from '@core/metadata/metadata-roles';
import { IconComponent } from '@shared/components/icon/icon.component';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { BytesPipe, CountPipe } from '@shared/pipes/format.pipes';
import { Subscription, catchError, of } from 'rxjs';
import { toSignal } from '@angular/core/rxjs-interop';
import { ARTIFACT_META, DEFAULT_MAX_IMPORT_MB, DEFAULT_MAX_IMPORT_ROWS, artifactParam, blockingRows, countsSentence, importErrorMessage, nothingToChange } from '../metadata-meta';
import { PlanTableComponent } from '../plan/plan-table.component';
import {
  WIZARD_STEPS,
  WizardOptions,
  WizardState,
  applyBlockedReason,
  canApply,
  canDryRun,
  chooseArtifact,
  chooseFile,
  clearFile,
  dryRunAgain,
  failed,
  finished,
  initialState,
  percent,
  progressed,
  setConnection,
  setOption,
  started,
  stepOf,
} from './import-wizard-state';

/**
 * Import wizard (/metadata/import[?artifact=]): choose what to import, drop the file, set the options, dry run,
 * review the plan (counts as chips, errors first), apply, see the result. Apply stays disabled while rows have
 * conflicts or errors (unless they are skipped) and when nothing would change. Bundles are for platform
 * administrators only.
 */
@Component({
  selector: 'eb-import-wizard',
  imports: [RouterLink, IconComponent, SpinnerComponent, BytesPipe, CountPipe, PlanTableComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './import-wizard.component.html',
  styleUrl: './import-wizard.component.scss',
})
export class ImportWizardComponent {
  private readonly api = inject(MetadataIoApi);
  private readonly auth = inject(AuthService);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);

  readonly artifact = input<MetadataArtifact | null, unknown>(null, { transform: artifactParam });

  protected readonly meta = ARTIFACT_META;
  protected readonly steps = WIZARD_STEPS;
  /** The configured limits; the server defaults until they load (or when they cannot be read). */
  private readonly limits = toSignal(this.api.limits().pipe(catchError(() => of(null))), { initialValue: null });
  protected readonly maxMb = computed(() => this.limits()?.maxImportMb ?? DEFAULT_MAX_IMPORT_MB);
  protected readonly maxRows = computed(() => this.limits()?.maxImportRows ?? DEFAULT_MAX_IMPORT_ROWS);
  protected readonly artifacts = computed(() => METADATA_ARTIFACTS.filter((a) => this.auth.hasAnyRole(importRoles(a))));

  readonly state = signal<WizardState>(initialState());
  protected readonly dragging = signal(false);
  protected readonly step = computed(() => stepOf(this.state()));
  protected readonly stepIndex = computed(() => WIZARD_STEPS.findIndex((s) => s.id === this.step()));
  protected readonly canDryRun = computed(() => canDryRun(this.state()));
  protected readonly canApply = computed(() => canApply(this.state()));
  protected readonly applyBlocked = computed(() => applyBlockedReason(this.state()));
  protected readonly nothingToChange = computed(() => nothingToChange(this.state().plan?.counts));
  protected readonly blocking = computed(() => blockingRows(this.state().plan?.counts));
  protected readonly accept = computed(() => {
    const a = this.state().artifact;
    return a ? ARTIFACT_META[a].extensions.join(',') : '';
  });
  protected readonly sentence = countsSentence;

  private request: Subscription | null = null;

  constructor() {
    // ?artifact= preselects (when the user may import it).
    effect(() => {
      const wanted = this.artifact();
      untracked(() => {
        if (wanted && this.artifacts().includes(wanted) && this.state().artifact !== wanted) this.pick(wanted);
      });
    });
    inject(DestroyRef).onDestroy(() => this.request?.unsubscribe());
  }

  pick(artifact: MetadataArtifact): void {
    this.cancel();
    this.state.update((s) => chooseArtifact(s, artifact));
  }

  protected onDragOver(event: DragEvent): void {
    event.preventDefault();
    this.dragging.set(true);
  }

  protected onDrop(event: DragEvent): void {
    event.preventDefault();
    this.dragging.set(false);
    const file = event.dataTransfer?.files?.[0];
    if (file) this.choose(file);
  }

  protected onPick(picker: HTMLInputElement): void {
    const file = picker.files?.[0];
    picker.value = '';
    if (file) this.choose(file);
  }

  choose(file: File): void {
    this.cancel();
    this.state.update((s) => chooseFile(s, file));
  }

  clearFile(): void {
    this.cancel();
    this.state.update(clearFile);
  }

  setOption(key: Exclude<keyof WizardOptions, 'connection'>, value: boolean): void {
    this.state.update((s) => setOption(s, key, value));
  }

  setConnection(value: string): void {
    this.state.update((s) => setConnection(s, value.trim()));
  }

  dryRun(): void {
    if (this.canDryRun()) this.send('DRY_RUN');
  }

  apply(): void {
    if (this.canApply()) this.send('APPLY');
  }

  /** The same file once more as a dry run (after an apply: shows whether anything is left to change). */
  again(): void {
    this.state.update(dryRunAgain);
    this.send('DRY_RUN');
  }

  /** Another file of the same kind. */
  another(): void {
    this.clearFile();
    setTimeout(() => this.host.nativeElement.querySelector<HTMLElement>('[data-test="dropzone"]')?.focus());
  }

  private send(mode: ImportMode): void {
    const s = this.state();
    if (!s.artifact || !s.file || s.running) return;
    const artifact = s.artifact;
    this.state.update((x) => started(x, mode));
    this.request = this.api.import(artifact, s.file, { mode, ...s.options }).subscribe({
      next: (event) => {
        if (event.kind === 'progress') {
          const p = percent(event.loaded, event.total);
          if (p !== null) this.state.update((x) => progressed(x, p));
          return;
        }
        this.state.update((x) => finished(x, event.job));
        this.focus(mode === 'DRY_RUN' ? '#import-review-heading' : '#import-result-heading');
      },
      error: (e: unknown) => this.state.update((x) => failed(x, importErrorMessage(e, artifact, this.limits()?.maxImportMb ?? null))),
    });
  }

  private cancel(): void {
    this.request?.unsubscribe();
    this.request = null;
  }

  private focus(selector: string): void {
    setTimeout(() => this.host.nativeElement.querySelector<HTMLElement>(selector)?.focus());
  }
}
