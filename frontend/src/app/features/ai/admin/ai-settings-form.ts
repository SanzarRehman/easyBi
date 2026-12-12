import { AiChannelSettings, AiEnabledMode, AiKeyAction, AiSettingsField, AiSettingsFieldName, AiSettingsUpdate } from '@core/api/ai-settings-models';

/** The form of one channel: '' (or null for numbers) means "use the environment value". */
export interface ChannelFormValue {
  enabled: string;
  provider: string;
  baseUrl: string;
  model: string;
  embeddingModel: string;
  timeoutSeconds: number | null;
  maxOutputTokens: number | null;
  temperature: string;
  tokenLimitParam: string;
  responseFormat: string;
  rateLimitPerMinute: number | null;
  geminiApiVersion: string;
  geminiApiRevision: string;
  geminiThinkingLevel: string;
}

const NUMBER_FIELDS = ['timeoutSeconds', 'maxOutputTokens', 'rateLimitPerMinute'] as const;
const TEXT_FIELDS = [
  'enabled',
  'provider',
  'baseUrl',
  'model',
  'embeddingModel',
  'temperature',
  'tokenLimitParam',
  'responseFormat',
  'geminiApiVersion',
  'geminiApiRevision',
  'geminiThinkingLevel',
] as const;

/** Limits the server checks too (it is the authority). */
export const LIMITS = {
  timeoutSeconds: { min: 1, max: 600 },
  maxOutputTokens: { min: 1, max: 200000 },
  rateLimitPerMinute: { min: 1, max: 10000 },
} as const;

export const PROVIDER_LABELS: Readonly<Record<string, string>> = {
  OPENAI: 'OpenAI',
  GEMINI: 'Google Gemini',
  OPENAI_COMPATIBLE: 'OpenAI-compatible server (vLLM, Ollama, LM Studio…)',
};

/** What is saved in the app, as form values ('' or null where the environment applies). */
export function formValueOf(channel: AiChannelSettings): ChannelFormValue {
  const v = {} as Record<string, string | number | null>;
  for (const name of TEXT_FIELDS) v[name] = saved(channel, name) === null ? '' : String(saved(channel, name));
  for (const name of NUMBER_FIELDS) {
    const s = saved(channel, name);
    v[name] = s === null || s === '' ? null : Number(s);
  }
  return v as unknown as ChannelFormValue;
}

/** The update to send: blanks become null (the environment); the key only when a new one was typed. */
export function toUpdate(value: ChannelFormValue, newKey: string, keyAction: AiKeyAction): AiSettingsUpdate {
  const text = (s: string | null | undefined) => (s === null || s === undefined || s.trim() === '' ? null : s.trim());
  const num = (n: number | string | null | undefined) => (n === null || n === undefined || n === '' || Number.isNaN(Number(n)) ? null : Number(n));
  const update: AiSettingsUpdate = {
    enabled: text(value.enabled) as AiEnabledMode | null,
    provider: text(value.provider),
    baseUrl: text(value.baseUrl),
    model: text(value.model),
    embeddingModel: text(value.embeddingModel),
    timeoutSeconds: num(value.timeoutSeconds),
    maxOutputTokens: num(value.maxOutputTokens),
    temperature: text(value.temperature),
    tokenLimitParam: text(value.tokenLimitParam),
    responseFormat: text(value.responseFormat),
    rateLimitPerMinute: num(value.rateLimitPerMinute),
    geminiApiVersion: text(value.geminiApiVersion),
    geminiApiRevision: text(value.geminiApiRevision),
    geminiThinkingLevel: text(value.geminiThinkingLevel),
  };
  const key = newKey.trim();
  if (key) update.apiKey = key;
  else update.keyAction = keyAction;
  return update;
}

/** The enabled state the form asks for: its own value, else the environment's. */
export function enabledMode(channel: AiChannelSettings, value: Pick<ChannelFormValue, 'enabled'>): AiEnabledMode {
  return (value.enabled || channel.fields.enabled.environment || 'OFF') as AiEnabledMode;
}

/**
 * True when saving would give the metadata channel another embedding model: the stored embeddings are then ignored
 * (REINDEX_REQUIRED) until a rebuild. The interactive channel's embedding model is the metadata channel's fallback.
 */
export function embeddingModelChanging(channel: AiChannelSettings, value: ChannelFormValue): boolean {
  const before = saved(channel, 'embeddingModel') ?? '';
  return String(before).trim() !== (value.embeddingModel ?? '').trim();
}

/** The placeholder of a field left blank: the environment value, or that the provider's default applies. */
export function environmentHint(field: AiSettingsField | undefined): string {
  const env = field?.environment;
  return env === null || env === undefined || env === '' ? 'Environment: provider default' : `Environment: ${env}`;
}

function saved(channel: AiChannelSettings, name: AiSettingsFieldName): string | number | null {
  return channel.fields[name]?.value ?? null;
}
