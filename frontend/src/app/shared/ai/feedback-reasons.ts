import { FeedbackReason } from '@core/api/models';

/** What can be wrong with an Ask answer, in the words the rating form and the stewards' review use. */
export const FEEDBACK_REASONS: readonly { value: FeedbackReason; label: string }[] = [
  { value: 'WRONG_DATA', label: 'Wrong table or dataset' },
  { value: 'WRONG_JOIN', label: 'Tables joined the wrong way' },
  { value: 'WRONG_FILTER', label: 'Wrong filter or period' },
  { value: 'WRONG_CALCULATION', label: 'Wrong calculation' },
  { value: 'WRONG_CHART', label: 'Right numbers, wrong chart' },
  { value: 'UNCLEAR', label: 'Hard to understand' },
  { value: 'OTHER', label: 'Something else' },
];

export function reasonLabel(reason: FeedbackReason | null | undefined): string | null {
  return reason ? (FEEDBACK_REASONS.find((r) => r.value === reason)?.label ?? reason) : null;
}
