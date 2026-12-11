// Pure helpers of the AI description review: which review request a button sends.
import { ColumnReview, DescriptionView, ReviewRequest, ReviewStatus } from '@core/api/models';

/** Text the reviewer typed, or null when it is the suggestion unchanged (the server keeps the suggestion). */
export function editedText(original: string | null, current: string | null | undefined): string | null {
  const text = (current ?? '').trim();
  return text && text !== (original ?? '').trim() ? text : null;
}

/** One column: approve (with an edit when given) or reject. Leaves the table description alone. */
export function columnReview(view: DescriptionView, name: string, status: ReviewStatus, text?: string | null): ReviewRequest {
  const column = view.columns.find((c) => c.name === name);
  const edit = status === 'APPROVED' ? editedText(column?.aiDescription ?? null, text) : null;
  return { status: null, columns: [{ name, status, ...(edit ? { description: edit } : {}) }] };
}

/** The table description only (columns untouched: empty list). */
export function tableReview(view: DescriptionView, status: ReviewStatus, text?: string | null): ReviewRequest {
  const edit = status === 'APPROVED' ? editedText(view.aiDescription, text) : null;
  return { status, ...(edit ? { description: edit } : {}), columns: [] };
}

/**
 * Everything pending at once: the table when its suggestion is pending, and every SUGGESTED column, with the
 * reviewer's edits. Null when nothing is pending.
 */
export function reviewAll(view: DescriptionView, status: ReviewStatus, tableText: string | null, columnTexts: Record<string, string>): ReviewRequest | null {
  const pending = view.columns.filter((c) => c.aiStatus === 'SUGGESTED');
  const tablePending = view.aiStatus === 'SUGGESTED';
  if (!tablePending && !pending.length) return null;
  const columns: ColumnReview[] = pending.map((c) => {
    const edit = status === 'APPROVED' ? editedText(c.aiDescription, columnTexts[c.name]) : null;
    return { name: c.name, status, ...(edit ? { description: edit } : {}) };
  });
  const edit = tablePending && status === 'APPROVED' ? editedText(view.aiDescription, tableText) : null;
  return { status: tablePending ? status : null, ...(edit ? { description: edit } : {}), columns };
}

export function pendingCount(view: DescriptionView): number {
  return (view.aiStatus === 'SUGGESTED' ? 1 : 0) + view.columns.filter((c) => c.aiStatus === 'SUGGESTED').length;
}
