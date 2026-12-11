import { inject } from '@angular/core';
import { CanActivateFn, Router } from '@angular/router';
import { AiFeature } from '@core/api/models';
import { AiStatusService } from './ai-status.service';

/** Lets the route open only when the AI assistant offers `feature` to this user; otherwise goes home. */
export function aiFeatureGuard(feature: AiFeature): CanActivateFn {
  return async () => {
    const ai = inject(AiStatusService);
    const router = inject(Router);
    await ai.load();
    return ai.has(feature) ? true : router.createUrlTree(['/']);
  };
}
