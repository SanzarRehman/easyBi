import { InjectionToken } from '@angular/core';

/** Hands a downloaded file to the browser (a temporary object URL and a link with `download`). */
export type SaveFile = (blob: Blob, fileName: string) => void;

export function saveWithLink(blob: Blob, fileName: string, doc: Document = document): void {
  const url = URL.createObjectURL(blob);
  const link = doc.createElement('a');
  link.href = url;
  link.download = fileName;
  link.rel = 'noopener';
  link.style.display = 'none';
  doc.body.appendChild(link);
  link.click();
  link.remove();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}

/** Behind a token so tests can see what would be saved without starting a download. */
export const SAVE_FILE = new InjectionToken<SaveFile>('SAVE_FILE', { providedIn: 'root', factory: () => saveWithLink });
