import { embeddingModelChanging, enabledMode, environmentHint, formValueOf, toUpdate } from './ai-settings-form';
import { interactiveChannel, metadataChannel, savedField } from './testing/ai-settings-fixtures';

describe('ai-settings-form', () => {
  it('fills the form with what is saved in the app, blank where the environment applies', () => {
    const value = formValueOf(interactiveChannel({ model: savedField('gpt-env', 'gpt-ui'), timeoutSeconds: savedField(60, 90) }));
    expect(value.model).toBe('gpt-ui');
    expect(value.timeoutSeconds).toBe(90);
    expect(value.provider).toBe('');
    expect(value.maxOutputTokens).toBeNull();
  });

  it('sends blanks as null (the environment) and the key only when one was typed', () => {
    const value = { ...formValueOf(interactiveChannel()), model: '  gpt-ui ', timeoutSeconds: 30, temperature: ' ' };
    const update = toUpdate(value, '', 'KEEP');
    expect(update.model).toBe('gpt-ui');
    expect(update.timeoutSeconds).toBe(30);
    expect(update.temperature).toBeNull();
    expect(update.provider).toBeNull();
    expect(update.apiKey).toBeUndefined();
    expect(update.keyAction).toBe('KEEP');

    const withKey = toUpdate(value, ' sk-new ', 'CLEAR');
    expect(withKey.apiKey).toBe('sk-new');
    expect(withKey.keyAction).toBeUndefined();
    expect(toUpdate(value, '', 'CLEAR').keyAction).toBe('CLEAR');
  });

  it('knows the enabled state the form asks for', () => {
    const meta = metadataChannel();
    expect(enabledMode(meta, { enabled: '' })).toBe('SHARED');
    expect(enabledMode(meta, { enabled: 'ON' })).toBe('ON');
    expect(enabledMode(interactiveChannel(), { enabled: '' })).toBe('ON');
  });

  it('flags a change of the embedding model', () => {
    const meta = metadataChannel({ embeddingModel: savedField(null, 'nomic') });
    expect(embeddingModelChanging(meta, formValueOf(meta))).toBeFalse();
    expect(embeddingModelChanging(meta, { ...formValueOf(meta), embeddingModel: 'other' })).toBeTrue();
    expect(embeddingModelChanging(meta, { ...formValueOf(meta), embeddingModel: '' })).toBeTrue();
  });

  it('describes the environment value of a blank field', () => {
    expect(environmentHint({ value: null, environment: 'gpt-env', source: 'ENVIRONMENT' })).toBe('Environment: gpt-env');
    expect(environmentHint({ value: null, environment: null, source: 'ENVIRONMENT' })).toBe('Environment: provider default');
    expect(environmentHint(undefined)).toBe('Environment: provider default');
  });
});
