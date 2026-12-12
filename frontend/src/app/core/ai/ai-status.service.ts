import { Injectable, computed, effect, inject, signal, untracked } from '@angular/core';
import { AiApi } from '@core/api/ai-api.service';
import { AiChannelName, AiChannelStatus, AiFeature, AiStatus } from '@core/api/models';
import { AuthService } from '@core/auth/auth.service';
import { firstValueFrom } from 'rxjs';

export const AI_DISABLED: AiStatus = { enabled: false, provider: null, model: null, features: [] };

/**
 * Whether the AI assistant is on, and which features this user may use. Loaded once after sign-in (and again
 * when another user signs in). Any error, including a 404 from an older backend or a 503, means "disabled":
 * every AI control stays hidden.
 */
@Injectable({ providedIn: 'root' })
export class AiStatusService {
  private readonly api = inject(AiApi);
  private readonly auth = inject(AuthService);
  private readonly state = signal<AiStatus | null>(null);
  private loadedFor: number | null = null;
  private pending: Promise<AiStatus> | null = null;

  /** null until the first answer. */
  readonly status = this.state.asReadonly();
  readonly loaded = computed(() => this.state() !== null);
  readonly enabled = computed(() => this.state()?.enabled === true);
  readonly canAsk = computed(() => this.has('ASK'));
  readonly canExplain = computed(() => this.has('EXPLAIN'));
  readonly canDescribe = computed(() => this.has('TABLE_DESCRIPTIONS'));
  /** The metadata channel (descriptions, glossary drafts, embeddings); null until loaded. */
  readonly metadata = computed(() => channelOf(this.state(), 'METADATA'));

  constructor() {
    effect(() => {
      const id = this.auth.user()?.id ?? null;
      untracked(() => {
        if (id === null) {
          this.loadedFor = null;
          this.pending = null;
          this.state.set(null);
        } else if (id !== this.loadedFor) {
          this.loadedFor = id;
          this.pending = null;
          void this.load();
        }
      });
    });
  }

  has(feature: AiFeature): boolean {
    const s = this.state();
    return !!s?.enabled && (s.features ?? []).includes(feature);
  }

  /** The status, asked once per signed-in user; resolves to "disabled" on any error. */
  load(): Promise<AiStatus> {
    this.pending ??= firstValueFrom(this.api.status()).then(
      (s) => this.settle(s && typeof s === 'object' ? { ...AI_DISABLED, ...s, features: s.features ?? [] } : AI_DISABLED),
      () => this.settle(AI_DISABLED),
    );
    return this.pending;
  }

  /** Asks again (after an administrator changed the AI settings); resolves to "disabled" on any error. */
  refresh(): Promise<AiStatus> {
    this.pending = null;
    return this.load();
  }

  channel(name: AiChannelName): AiChannelStatus | null {
    return channelOf(this.state(), name);
  }

  private settle(status: AiStatus): AiStatus {
    this.state.set(status);
    return status;
  }
}

/** The named channel; an older backend without `channels` has one shared channel, built from the top level. */
export function channelOf(status: AiStatus | null, name: AiChannelName): AiChannelStatus | null {
  if (!status) return null;
  const found = status.channels?.find((c) => c.name === name);
  if (found) return found;
  return {
    name,
    enabled: status.enabled,
    provider: status.provider,
    model: status.model,
    embeddingModel: null,
    sharedWithInteractive: name === 'METADATA',
    features: [],
  };
}
