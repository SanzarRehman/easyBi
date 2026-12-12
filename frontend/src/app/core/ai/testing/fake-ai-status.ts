// Test double of AiStatusService (imported by specs only).
import { computed, signal } from '@angular/core';
import { AiChannelName, AiChannelStatus, AiFeature, AiStatus } from '@core/api/models';
import { channelOf } from '../ai-status.service';

export type FakeAiStatus = ReturnType<typeof fakeAiStatus>;

/** AI on with the given features; no features = AI off. `set()` changes it during a test. */
export function fakeAiStatus(features: AiFeature[] = [], channels?: AiChannelStatus[]) {
  const state = signal<AiStatus | null>({ ...statusOf(features), ...(channels ? { channels } : {}) });
  const has = (f: AiFeature) => !!state()?.enabled && (state()?.features ?? []).includes(f);
  return {
    status: state.asReadonly(),
    loaded: computed(() => state() !== null),
    enabled: computed(() => state()?.enabled === true),
    canAsk: computed(() => has('ASK')),
    canExplain: computed(() => has('EXPLAIN')),
    canDescribe: computed(() => has('TABLE_DESCRIPTIONS')),
    metadata: computed(() => channelOf(state(), 'METADATA')),
    channel: (name: AiChannelName) => channelOf(state(), name),
    has,
    load: () => Promise.resolve(state() ?? statusOf([])),
    refresh: () => Promise.resolve(state() ?? statusOf([])),
    set: (next: AiFeature[]) => state.set(statusOf(next)),
  };
}

function statusOf(features: AiFeature[]): AiStatus {
  const enabled = features.length > 0;
  return { enabled, provider: enabled ? 'OPENAI' : null, model: enabled ? 'test-model' : null, features };
}
