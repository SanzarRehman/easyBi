import { ObjectType } from '@core/api/models';
import { IconName } from '@shared/components/icon/icons';

export function objectTypeLabel(type: ObjectType): string {
  switch (type) {
    case 'TABLE':
      return 'Table';
    case 'VIEW':
      return 'View';
    case 'MATERIALIZED_VIEW':
      return 'Materialized view';
    case 'FOREIGN_TABLE':
      return 'Foreign table';
    case 'PARTITIONED_TABLE':
      return 'Partitioned table';
    case 'VIRTUAL':
      return 'Custom SQL';
    default:
      return type.charAt(0) + type.slice(1).toLowerCase().replace(/_/g, ' ');
  }
}

export function objectTypeIcon(type: ObjectType): IconName {
  if (type === 'VIRTUAL') return 'code';
  return type === 'VIEW' || type === 'MATERIALIZED_VIEW' ? 'view' : 'table';
}
