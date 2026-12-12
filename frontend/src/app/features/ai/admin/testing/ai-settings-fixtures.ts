// Test data for the AI settings page (imported by specs only).
import { AiChannelSettings, AiSettingsField, AiSettingsFieldName, AiSettingsView } from '@core/api/ai-settings-models';

const env = (environment: string | number | null, value: string | number | null = null): AiSettingsField => ({
  value,
  environment,
  source: value === null ? 'ENVIRONMENT' : 'UI',
});

export function interactiveChannel(overrides: Partial<Record<AiSettingsFieldName, AiSettingsField>> = {}): AiChannelSettings {
  return {
    channel: 'INTERACTIVE',
    fields: {
      enabled: env('ON'),
      provider: env('OPENAI'),
      baseUrl: env(null),
      model: env('gpt-env'),
      embeddingModel: env('text-embedding-3-small'),
      timeoutSeconds: env(60),
      maxOutputTokens: env(2048),
      temperature: env(null),
      tokenLimitParam: env(null),
      responseFormat: env(null),
      rateLimitPerMinute: env(30),
      geminiApiVersion: env('v1'),
      geminiApiRevision: env(null),
      geminiThinkingLevel: env(null),
      ...overrides,
    },
    apiKey: { apiKeySet: true, last4: 'ab12', source: 'ENVIRONMENT', environmentKeySet: true },
    effective: {
      enabled: true,
      sharedWithInteractive: false,
      provider: 'OPENAI',
      baseUrl: 'https://api.openai.com/v1',
      model: 'gpt-env',
      embeddingModel: null,
      timeoutSeconds: 60,
      maxOutputTokens: 2048,
      temperature: null,
      tokenLimitParam: 'MAX_COMPLETION_TOKENS',
      responseFormat: 'JSON_OBJECT',
      rateLimitPerMinute: 30,
      geminiApiVersion: 'v1',
      geminiApiRevision: null,
      geminiThinkingLevel: null,
    },
    savedInUi: false,
    updatedBy: null,
    updatedAt: null,
  };
}

export function metadataChannel(overrides: Partial<Record<AiSettingsFieldName, AiSettingsField>> = {}): AiChannelSettings {
  const base = interactiveChannel();
  return {
    ...base,
    channel: 'METADATA',
    fields: {
      ...base.fields,
      enabled: env('SHARED'),
      provider: env('OPENAI_COMPATIBLE'),
      model: env(null),
      embeddingModel: env(null),
      timeoutSeconds: env(null),
      rateLimitPerMinute: env(null),
      ...overrides,
    },
    apiKey: { apiKeySet: true, last4: 'ab12', source: 'ENVIRONMENT', environmentKeySet: false },
    effective: { ...base.effective, sharedWithInteractive: true, embeddingModel: 'text-embedding-3-small' },
  };
}

export function settingsView(channels: AiChannelSettings[] = [interactiveChannel(), metadataChannel()]): AiSettingsView {
  return {
    channels,
    providers: ['OPENAI', 'GEMINI', 'OPENAI_COMPATIBLE'],
    tokenLimitParams: ['MAX_TOKENS', 'MAX_COMPLETION_TOKENS', 'NONE'],
    responseFormats: ['NONE', 'JSON_OBJECT', 'JSON_SCHEMA'],
    thinkingLevels: ['high', 'low', 'medium', 'minimal', 'xhigh'],
    secretKeyConfigured: true,
  };
}

export const savedField = (environment: string | number | null, value: string | number): AiSettingsField => env(environment, value);
