import { ColumnAction } from '@core/api/models';

export const ACTION_LABELS: Record<ColumnAction, string> = {
  HIDE: 'Hide column',
  MASK_FULL: 'Mask fully',
  MASK_LAST4: 'Mask all but last 4',
};

export const ACTION_HELP: Record<ColumnAction, string> = {
  HIDE: 'The column is left out entirely; users are told it is hidden.',
  MASK_FULL: 'The column is shown but every value is replaced.',
  MASK_LAST4: 'Only the last four characters are shown (e.g. card or account numbers).',
};
