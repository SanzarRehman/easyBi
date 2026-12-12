/** AI channel settings (/api/admin/ai/settings, PLATFORM_ADMIN only). No response ever carries an API key. */

export type AiSettingsChannel = 'INTERACTIVE' | 'METADATA';
/** ON, OFF, or (metadata only) SHARED: use the interactive channel's settings. */
export type AiEnabledMode = 'ON' | 'OFF' | 'SHARED';
export type AiKeyAction = 'KEEP' | 'CLEAR' | 'ENVIRONMENT';

export type AiSettingsFieldName =
  | 'enabled'
  | 'provider'
  | 'baseUrl'
  | 'model'
  | 'embeddingModel'
  | 'timeoutSeconds'
  | 'maxOutputTokens'
  | 'temperature'
  | 'tokenLimitParam'
  | 'responseFormat'
  | 'rateLimitPerMinute'
  | 'geminiApiVersion'
  | 'geminiApiRevision'
  | 'geminiThinkingLevel';

/** One setting: the value saved in the app (null: none), the environment's value, and which one applies. */
export interface AiSettingsField {
  value: string | number | null;
  environment: string | number | null;
  source: 'UI' | 'ENVIRONMENT';
}

export interface AiKeyView {
  apiKeySet: boolean;
  /** Only for long keys. */
  last4: string | null;
  /** UI: saved in the app; ENVIRONMENT: from the server's settings; NONE: removed in the app. */
  source: 'UI' | 'ENVIRONMENT' | 'NONE';
  environmentKeySet: boolean;
}

/** What the channel runs with now, after precedence and provider defaults. */
export interface AiEffectiveSettings {
  enabled: boolean;
  sharedWithInteractive: boolean;
  provider: string;
  baseUrl: string | null;
  model: string | null;
  embeddingModel: string | null;
  timeoutSeconds: number;
  maxOutputTokens: number;
  temperature: number | null;
  tokenLimitParam: string;
  responseFormat: string;
  rateLimitPerMinute: number;
  geminiApiVersion: string;
  geminiApiRevision: string | null;
  geminiThinkingLevel: string | null;
}

export interface AiChannelSettings {
  channel: AiSettingsChannel;
  fields: Record<AiSettingsFieldName, AiSettingsField>;
  apiKey: AiKeyView;
  effective: AiEffectiveSettings;
  savedInUi: boolean;
  updatedBy: string | null;
  updatedAt: string | null;
}

export interface AiSettingsView {
  channels: AiChannelSettings[];
  providers: string[];
  tokenLimitParams: string[];
  responseFormats: string[];
  thinkingLevels: string[];
  /** False: the server has no EASYBI_SECRET_KEY, so a key cannot be saved in the app. */
  secretKeyConfigured: boolean;
}

/** Replaces what was saved for the channel; null or blank fields use the environment value. */
export interface AiSettingsUpdate {
  enabled: AiEnabledMode | null;
  provider: string | null;
  baseUrl: string | null;
  /** A new key; absent or blank keeps the saved one. */
  apiKey?: string | null;
  keyAction?: AiKeyAction;
  model: string | null;
  embeddingModel: string | null;
  timeoutSeconds: number | null;
  maxOutputTokens: number | null;
  temperature: string | null;
  tokenLimitParam: string | null;
  responseFormat: string | null;
  rateLimitPerMinute: number | null;
  geminiApiVersion: string | null;
  geminiApiRevision: string | null;
  geminiThinkingLevel: string | null;
}

export interface AiSettingsSaveResult {
  settings: AiSettingsView;
  /** The metadata channel embeds with another model now: stored embeddings are ignored until rebuilt. */
  embeddingModelChanged: boolean;
  previousEmbeddingModel: string | null;
  embeddingModel: string | null;
}

export type AiTestKind = 'COMPLETION' | 'EMBEDDING';

export interface AiTestResult {
  ok: boolean;
  channel: AiSettingsChannel;
  kind: AiTestKind;
  provider: string | null;
  model: string | null;
  millis: number;
  message: string;
}
