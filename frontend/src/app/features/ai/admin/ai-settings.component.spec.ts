import { ComponentFixture, TestBed, fakeAsync, flush } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { AiStatusService } from '@core/ai/ai-status.service';
import { fakeAiStatus } from '@core/ai/testing/fake-ai-status';
import { AiSettingsApi } from '@core/api/ai-settings-api.service';
import { ApiError } from '@core/http/api-error';
import { ToastService } from '@core/notify/toast.service';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { of, throwError } from 'rxjs';
import { AiSettingsComponent } from './ai-settings.component';
import { interactiveChannel, metadataChannel, savedField, settingsView } from './testing/ai-settings-fixtures';

describe('AiSettingsComponent', () => {
  let fixture: ComponentFixture<AiSettingsComponent>;
  let el: HTMLElement;
  let api: jasmine.SpyObj<AiSettingsApi>;
  let status: ReturnType<typeof fakeAiStatus>;

  beforeEach(() => {
    api = jasmine.createSpyObj<AiSettingsApi>('AiSettingsApi', ['get', 'save', 'reset', 'test']);
    api.get.and.returnValue(of(settingsView()));
    status = fakeAiStatus(['ASK']);
    spyOn(status, 'refresh').and.callThrough();
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: AiSettingsApi, useValue: api },
        { provide: AiStatusService, useValue: status },
        { provide: DialogService, useValue: jasmine.createSpyObj<DialogService>('DialogService', ['confirm']) },
        { provide: ToastService, useValue: jasmine.createSpyObj<ToastService>('ToastService', ['success', 'error', 'info']) },
      ],
    });
  });

  function render(): void {
    fixture = TestBed.createComponent(AiSettingsComponent);
    fixture.detectChanges();
    flush();
    fixture.detectChanges();
    el = fixture.nativeElement;
  }
  const q = (s: string) => el.querySelector<HTMLElement>(s);

  it('shows both channels and explains the precedence', fakeAsync(() => {
    render();
    expect(q('[data-test="ai-channel-interactive"]')).not.toBeNull();
    expect(q('[data-test="ai-channel-metadata"]')).not.toBeNull();
    expect(q('[data-test="precedence"]')!.textContent).toContain('environment');
    expect(el.textContent).not.toContain('sk-');
  }));

  it('after a save shows the new settings, refreshes the AI status and points to a rebuild', fakeAsync(() => {
    render();
    const changed = settingsView([{ ...interactiveChannel({ model: savedField('gpt-env', 'gpt-ui') }), savedInUi: true, updatedBy: 'root', updatedAt: new Date().toISOString() }, metadataChannel()]);
    fixture.componentInstance.onSaved({ settings: changed, embeddingModelChanged: true, previousEmbeddingModel: 'a', embeddingModel: 'b' });
    flush();
    fixture.detectChanges();
    expect(status.refresh).toHaveBeenCalled();
    expect(q('[data-test="ai-channel-interactive"] [data-test="saved-in-ui"]')!.textContent).toContain('Saved in app');
    expect(q('[data-test="reindex-banner"]')!.textContent).toContain('a → b');
  }));

  it('shows an error when the settings cannot be loaded (for example 403)', fakeAsync(() => {
    api.get.and.returnValue(throwError(() => new ApiError(403, 'Forbidden')));
    render();
    expect(q('[data-test="ai-channel-interactive"]')).toBeNull();
    expect(el.textContent).toContain('Could not load the AI settings');
  }));
});
