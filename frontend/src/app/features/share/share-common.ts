import { InjectionToken } from '@angular/core';
import { ShareItemType } from '@core/api/share-models';

/** This app's origin (scheme, host, port), for share and embed URLs; a token so tests can fix it. */
export const APP_ORIGIN = new InjectionToken<string>('APP_ORIGIN', {
  providedIn: 'root',
  factory: () => window.location.origin,
});

/** What the Share dialog needs about the item. */
export interface ShareDialogData {
  type: ShareItemType;
  id: number;
  name: string;
  /** Workspace administrator (or platform administrator): may publish to the web. */
  canAdmin: boolean;
}

/** Puts text on the clipboard; false when the browser refuses (the caller tells the user to copy by hand). */
export async function copyText(text: string): Promise<boolean> {
  try {
    await navigator.clipboard.writeText(text);
    return true;
  } catch {
    return false;
  }
}

/** Origins typed one per line (or separated by spaces or commas). */
export function parseOrigins(text: string): string[] {
  return text
    .split(/[\s,]+/)
    .map((o) => o.trim())
    .filter((o) => o.length > 0);
}

export function personLabel(p: { displayName: string | null; username: string }): string {
  return p.displayName && p.displayName !== p.username ? `${p.displayName} (${p.username})` : p.username;
}
