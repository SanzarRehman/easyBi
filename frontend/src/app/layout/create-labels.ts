import { IconName } from '@shared/components/icon/icons';
import type { CreateKind } from './create.service';

export const CREATE_LABELS: Record<CreateKind, string> = {
  report: 'Report',
  dashboard: 'Dashboard',
  dataset: 'Dataset',
  space: 'Space',
  data: 'Get data',
};

export const CREATE_ICONS: Record<CreateKind, IconName> = {
  report: 'chart',
  dashboard: 'dashboard',
  dataset: 'layers',
  space: 'spaces',
  data: 'plug',
};
