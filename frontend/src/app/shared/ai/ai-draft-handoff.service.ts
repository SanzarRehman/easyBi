import { Injectable } from '@angular/core';
import { AiReportDraft } from './ask-draft';

/**
 * Hands an AI answer to the report designer ("Open in designer"): the AI panel stores the draft under a token
 * and navigates to `/reports/new?datasetId=…&aiDraft=<token>`; the designer takes it (once). Nothing is saved:
 * after a reload the token is gone and the designer starts empty.
 */
@Injectable({ providedIn: 'root' })
export class AiDraftHandoff {
  private readonly drafts = new Map<string, AiReportDraft>();
  private next = 0;

  put(draft: AiReportDraft): string {
    const token = `${Date.now().toString(36)}-${++this.next}`;
    this.drafts.set(token, draft);
    return token;
  }

  take(token: string | null | undefined): AiReportDraft | null {
    if (!token) return null;
    const draft = this.drafts.get(token) ?? null;
    this.drafts.delete(token);
    return draft;
  }
}
