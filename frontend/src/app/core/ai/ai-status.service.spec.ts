import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { Router, UrlTree, provideRouter } from '@angular/router';
import { AiApi } from '@core/api/ai-api.service';
import { AiStatus, Me } from '@core/api/models';
import { AuthService } from '@core/auth/auth.service';
import { ApiError } from '@core/http/api-error';
import { Observable, Subject, of, throwError } from 'rxjs';
import { aiFeatureGuard } from './ai-guards';
import { AI_DISABLED, AiStatusService } from './ai-status.service';

const ON: AiStatus = { enabled: true, provider: 'OPENAI', model: 'm', features: ['ASK', 'EXPLAIN'] };

describe('AiStatusService', () => {
  let user: ReturnType<typeof signal<Me | null>>;
  let status: jasmine.Spy<() => Observable<AiStatus>>;

  function setup(answer: () => Observable<AiStatus>, me: Me | null = { id: 1, username: 'a', displayName: null, roles: [] }): AiStatusService {
    user = signal<Me | null>(me);
    status = jasmine.createSpy('status').and.callFake(answer);
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: AiApi, useValue: { status } },
        { provide: AuthService, useValue: { user } },
      ],
    });
    return TestBed.inject(AiStatusService);
  }

  it('exposes each AI channel, and builds a shared one from an older backend without channels', async () => {
    const meta = { name: 'METADATA', enabled: true, provider: 'OPENAI_COMPATIBLE', model: 'llama', embeddingModel: 'nomic', sharedWithInteractive: false, features: ['TABLE_DESCRIPTION'] };
    const ai = setup(() => of({ ...ON, enabled: true, features: ['TABLE_DESCRIPTIONS'], provider: null, model: null, channels: [meta] }));
    expect(ai.metadata()).toBeNull();
    TestBed.flushEffects();
    await ai.load();
    expect(ai.metadata()).toEqual(meta);
    expect(ai.channel('METADATA')!.model).toBe('llama');
    expect(ai.canDescribe()).toBeTrue();
    expect(ai.canAsk()).toBeFalse();
    const old = ai.channel('INTERACTIVE')!;
    expect(old.enabled).toBeTrue();
    expect(old.sharedWithInteractive).toBeFalse();
  });

  it('treats a status without channels as one shared channel', async () => {
    const ai = setup(() => of(ON));
    TestBed.flushEffects();
    await ai.load();
    expect(ai.metadata()).toEqual(jasmine.objectContaining({ name: 'METADATA', enabled: true, provider: 'OPENAI', model: 'm', sharedWithInteractive: true }));
  });

  it('loads once after sign-in and exposes the features', async () => {
    const ai = setup(() => of(ON));
    TestBed.flushEffects();
    await ai.load();
    expect(status).toHaveBeenCalledTimes(1);
    expect(ai.enabled()).toBeTrue();
    expect(ai.canAsk()).toBeTrue();
    expect(ai.canExplain()).toBeTrue();
    expect(ai.canDescribe()).toBeFalse();
    expect(ai.has('ASK')).toBeTrue();
  });

  it('asks again on refresh, after the AI settings changed', async () => {
    let answer: AiStatus = AI_DISABLED;
    const ai = setup(() => of(answer));
    TestBed.flushEffects();
    await ai.load();
    expect(ai.enabled()).toBeFalse();
    answer = ON;
    await ai.load();
    expect(status).toHaveBeenCalledTimes(1);
    await ai.refresh();
    expect(status).toHaveBeenCalledTimes(2);
    expect(ai.canAsk()).toBeTrue();
  });

  it('is disabled on 404, 503 or any error', async () => {
    const ai = setup(() => throwError(() => new ApiError(503, 'AI assistant is not configured')));
    expect(await ai.load()).toEqual(AI_DISABLED);
    expect(ai.enabled()).toBeFalse();
    expect(ai.loaded()).toBeTrue();
    expect(ai.canAsk()).toBeFalse();
  });

  it('treats a disabled answer and missing features as off', async () => {
    const ai = setup(() => of({ enabled: true } as AiStatus));
    await ai.load();
    expect(ai.enabled()).toBeTrue();
    expect(ai.canAsk()).toBeFalse();
  });

  it('forgets the status on sign-out and asks again for the next user', async () => {
    const answers = new Subject<AiStatus>();
    const ai = setup(() => answers);
    TestBed.flushEffects();
    answers.next(ON);
    await ai.load();
    expect(ai.enabled()).toBeTrue();
    user.set(null);
    TestBed.flushEffects();
    expect(ai.status()).toBeNull();
    user.set({ id: 2, username: 'b', displayName: null, roles: [] });
    TestBed.flushEffects();
    expect(status).toHaveBeenCalledTimes(2);
  });

  it('guards routes by feature', async () => {
    setup(() => of(ON));
    const router = TestBed.inject(Router);
    const allowed = await TestBed.runInInjectionContext(() => aiFeatureGuard('ASK')({} as never, {} as never));
    expect(allowed).toBeTrue();
    const denied = await TestBed.runInInjectionContext(() => aiFeatureGuard('TABLE_DESCRIPTIONS')({} as never, {} as never));
    expect(router.serializeUrl(denied as UrlTree)).toBe('/');
  });
});
