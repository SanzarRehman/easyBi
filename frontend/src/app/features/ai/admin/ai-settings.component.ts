import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { AiStatusService } from '@core/ai/ai-status.service';
import { AiSettingsApi } from '@core/api/ai-settings-api.service';
import { AiSettingsSaveResult } from '@core/api/ai-settings-models';
import { IconComponent } from '@shared/components/icon/icon.component';
import { PageHeaderComponent } from '@shared/components/page-header/page-header.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { AiChannelSettingsComponent } from './ai-channel-settings.component';

/**
 * Admin → AI settings (/admin/ai-settings, platform administrators only): the two AI channels, interactive and
 * metadata. What is saved here overrides the server's environment (deploy/.env) and applies at once; blank fields
 * keep using the environment. After a save the rest of the app sees the change (AiStatusService is refreshed).
 */
@Component({
  selector: 'eb-ai-settings',
  imports: [RouterLink, IconComponent, PageHeaderComponent, ErrorStateComponent, SkeletonComponent, AiChannelSettingsComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './ai-settings.component.html',
  styleUrl: './ai-settings.component.scss',
})
export class AiSettingsComponent {
  private readonly api = inject(AiSettingsApi);
  private readonly aiStatus = inject(AiStatusService);

  protected readonly view = rxResource({ loader: () => this.api.get() });
  /** Set after a save that gave the metadata channel another embedding model. */
  protected readonly embeddingChange = signal<{ from: string | null; to: string | null } | null>(null);

  onSaved(result: AiSettingsSaveResult): void {
    this.view.set(result.settings);
    if (result.embeddingModelChanged) {
      this.embeddingChange.set({ from: result.previousEmbeddingModel, to: result.embeddingModel });
    }
    void this.aiStatus.refresh();
  }
}
