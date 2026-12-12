import { ComponentFixture, TestBed, fakeAsync, flush } from '@angular/core/testing';
import { AiSettingsApi } from '@core/api/ai-settings-api.service';
import { AiChannelSettings, AiSettingsSaveResult } from '@core/api/ai-settings-models';
import { ApiError } from '@core/http/api-error';
import { ToastService } from '@core/notify/toast.service';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { of, throwError } from 'rxjs';
import { AiChannelSettingsComponent } from './ai-channel-settings.component';
import { interactiveChannel, metadataChannel, savedField, settingsView } from './testing/ai-settings-fixtures';

describe('AiChannelSettingsComponent', () => {
  let fixture: ComponentFixture<AiChannelSettingsComponent>;
  let el: HTMLElement;
  let api: jasmine.SpyObj<AiSettingsApi>;
  let dialogs: jasmine.SpyObj<DialogService>;
  let toast: jasmine.SpyObj<ToastService>;
  let emitted: AiSettingsSaveResult[];
  const result: AiSettingsSaveResult = { settings: settingsView(), embeddingModelChanged: false, previousEmbeddingModel: null, embeddingModel: null };

  beforeEach(() => {
    api = jasmine.createSpyObj<AiSettingsApi>('AiSettingsApi', ['get', 'save', 'reset', 'test']);
    api.save.and.returnValue(of(result));
    api.reset.and.returnValue(of(result));
    dialogs = jasmine.createSpyObj<DialogService>('DialogService', ['confirm']);
    dialogs.confirm.and.resolveTo(true);
    toast = jasmine.createSpyObj<ToastService>('ToastService', ['success', 'error', 'info']);
    TestBed.configureTestingModule({
      providers: [
        { provide: AiSettingsApi, useValue: api },
        { provide: DialogService, useValue: dialogs },
        { provide: ToastService, useValue: toast },
      ],
    });
  });

  function render(channel: AiChannelSettings = interactiveChannel()): void {
    fixture = TestBed.createComponent(AiChannelSettingsComponent);
    fixture.componentRef.setInput('channel', channel);
    fixture.componentRef.setInput('options', settingsView());
    emitted = [];
    fixture.componentInstance.saved.subscribe((r) => emitted.push(r));
    fixture.detectChanges();
    el = fixture.nativeElement;
  }
  const q = <T extends HTMLElement = HTMLElement>(s: string) => el.querySelector<T>(s);
  function type(selector: string, value: string): void {
    const input = q<HTMLInputElement>(selector)!;
    input.value = value;
    input.dispatchEvent(new Event('input'));
    fixture.detectChanges();
  }
  function click(selector: string): void {
    q(selector)!.click();
    fixture.detectChanges();
  }
  function submit(): void {
    q<HTMLFormElement>('form')!.dispatchEvent(new Event('submit'));
    flush();
    fixture.detectChanges();
  }

  it('shows where each value comes from, with environment values as placeholders, and never a key', () => {
    render(interactiveChannel({ model: savedField('gpt-env', 'gpt-ui') }));
    expect(q('[data-test="saved-in-ui"]')!.textContent).toContain('Environment only');
    expect(q<HTMLInputElement>('[data-test="field-model"]')!.value).toBe('gpt-ui');
    expect(q('label[for$="-model"] .src')!.textContent).toContain('App');
    expect(q('label[for$="-embed"] .src')!.textContent).toContain('Env');
    expect(q<HTMLInputElement>('[data-test="field-embeddingModel"]')!.placeholder).toBe('Environment: text-embedding-3-small');
    expect(q('[data-test="key-status"]')!.textContent).toContain('Key is set');
    expect(q('[data-test="key-status"]')!.textContent).toContain('…ab12');
    expect(q('[data-test="key-status"]')!.textContent).toContain('from the environment');
    expect(q('[data-test="advanced"]')!.hasAttribute('open')).toBeFalse();
    expect(q<HTMLButtonElement>('[data-test="save"]')!.disabled).toBeTrue();
    expect(q<HTMLButtonElement>('[data-test="reset"]')!.disabled).toBeTrue();
  });

  it('saves the changes, blanks meaning the environment, and reports them', fakeAsync(() => {
    render();
    type('[data-test="field-model"]', 'gpt-new');
    submit();
    expect(api.save).toHaveBeenCalledTimes(1);
    const [channel, update] = api.save.calls.mostRecent().args;
    expect(channel).toBe('INTERACTIVE');
    expect(update.model).toBe('gpt-new');
    expect(update.provider).toBeNull();
    expect(update.apiKey).toBeUndefined();
    expect(update.keyAction).toBe('KEEP');
    expect(emitted).toEqual([result]);
    expect(toast.success).toHaveBeenCalled();
    expect(dialogs.confirm).not.toHaveBeenCalled();
  }));

  it('replaces the key only when a new one is typed, and can remove it', fakeAsync(() => {
    render();
    click('[data-test="key-replace"]');
    type('[data-test="key-input"]', 'sk-brand-new');
    expect(q<HTMLInputElement>('[data-test="key-input"]')!.type).toBe('password');
    submit();
    expect(api.save.calls.mostRecent().args[1].apiKey).toBe('sk-brand-new');

    render();
    click('[data-test="key-clear"]');
    expect(q('[data-test="key-status"]')!.textContent).toContain('No key will be used');
    submit();
    expect(api.save.calls.mostRecent().args[1].keyAction).toBe('CLEAR');
  }));

  it('warns before changing the embedding model, and does not save when cancelled', fakeAsync(() => {
    render(metadataChannel({ embeddingModel: savedField(null, 'nomic') }));
    expect(q('[data-test="embedding-warning"]')).toBeNull();
    type('[data-test="field-embeddingModel"]', 'other-embed');
    expect(q('[data-test="embedding-warning"]')).not.toBeNull();
    dialogs.confirm.and.resolveTo(false);
    submit();
    expect(dialogs.confirm).toHaveBeenCalled();
    expect(api.save).not.toHaveBeenCalled();
    dialogs.confirm.and.resolveTo(true);
    submit();
    expect(api.save.calls.mostRecent().args[1].embeddingModel).toBe('other-embed');
  }));

  it('metadata "Same as interactive" hides the channel settings; switching it off gives the channel its own', fakeAsync(() => {
    render(metadataChannel());
    const toggle = q<HTMLInputElement>('[data-test="shared-toggle"]')!;
    expect(toggle.checked).toBeTrue();
    expect(q('[data-test="field-provider"]')).toBeNull();
    expect(q('[data-test="field-embeddingModel"]')).not.toBeNull();
    toggle.click();
    fixture.detectChanges();
    expect(q('[data-test="field-provider"]')).not.toBeNull();
    type('[data-test="field-baseUrl"]', 'http://host.docker.internal:11434/v1');
    type('[data-test="field-model"]', 'llama3');
    submit();
    const update = api.save.calls.mostRecent().args[1];
    expect(update.enabled).toBe('ON');
    expect(update.baseUrl).toBe('http://host.docker.internal:11434/v1');
  }));

  it('refuses a base URL that is not http or https', () => {
    render();
    type('[data-test="field-baseUrl"]', 'ftp://example.com');
    expect(q('[data-test="url-error"]')).not.toBeNull();
    expect(q<HTMLButtonElement>('[data-test="save"]')!.disabled).toBeTrue();
  });

  it('shows the server error of a failed save', fakeAsync(() => {
    api.save.and.returnValue(throwError(() => new ApiError(400, 'Invalid AI settings: model is longer than 200 characters')));
    render();
    type('[data-test="field-model"]', 'x');
    submit();
    expect(q('[data-test="save-error"]')!.textContent).toContain('model is longer');
    expect(emitted).toEqual([]);
  }));

  it('resets to the environment after confirmation', fakeAsync(() => {
    const saved = { ...interactiveChannel(), savedInUi: true };
    render(saved);
    click('[data-test="reset"]');
    flush();
    expect(dialogs.confirm).toHaveBeenCalledWith(jasmine.objectContaining({ danger: true }));
    expect(api.reset).toHaveBeenCalledWith('INTERACTIVE');
    expect(emitted).toEqual([result]);
  }));

  it('tests the connection and shows the outcome', fakeAsync(() => {
    api.test.and.returnValue(of({ ok: true, channel: 'METADATA', kind: 'EMBEDDING', provider: 'OPENAI', model: 'nomic', millis: 42, message: 'The provider returned an embedding' }));
    render(metadataChannel());
    click('[data-test="test-embedding"]');
    flush();
    fixture.detectChanges();
    expect(api.test).toHaveBeenCalledWith('METADATA', 'EMBEDDING');
    expect(q('[data-test="test-result"]')!.textContent).toContain('Connection works');

    api.test.and.returnValue(throwError(() => new ApiError(403, 'Forbidden')));
    click('[data-test="test"]');
    flush();
    fixture.detectChanges();
    expect(q('[data-test="test-result"]')!.textContent).toContain('Connection failed');
  }));
});
