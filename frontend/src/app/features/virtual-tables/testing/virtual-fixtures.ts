// Test data for the custom SQL table specs (imported by specs only). Shapes follow backend VirtualTableApi.
import { ApiError } from '@core/http/api-error';
import { VirtualTableView, VirtualValidation } from '@core/api/virtual-table-models';
import { Role } from '@core/api/models';
import { hasAnyRole } from '@core/auth/roles';

export function virtualTable(patch: Partial<VirtualTableView> = {}): VirtualTableView {
  return {
    id: 5,
    connectionId: 7,
    connectionKey: 'sales_dw',
    connectionName: 'Sales DW',
    name: 'open_tasks',
    description: 'Tasks still open',
    sql: 'select id_, name_ from bpa_final_1.act_ru_task',
    status: 'OK',
    columns: [
      { name: 'id_', dataType: 'text', nullable: false },
      { name: 'name_', dataType: 'text', nullable: true },
    ],
    drift: null,
    lastError: null,
    checkedAt: '2026-12-10T09:00:00Z',
    catalogTableId: 900,
    schema: 'easybi_virtual',
    datasetCount: 0,
    warnings: [],
    createdBy: 'bi.admin',
    createdAt: '2026-12-10T08:00:00Z',
    updatedBy: 'bi.admin',
    updatedAt: '2026-12-10T09:00:00Z',
    ...patch,
  };
}

export function validation(patch: Partial<VirtualValidation> = {}): VirtualValidation {
  return {
    columns: [
      { name: 'id_', dataType: 'text', nullable: false },
      { name: 'name_', dataType: 'text', nullable: true },
    ],
    tables: ['bpa_final_1.act_ru_task'],
    warnings: [],
    ...patch,
  };
}

/** A 400 with `errors[]` as the backend sends for bad SQL. */
export function sqlError(code: string, message: string, position: number | null, path = 'sql'): ApiError {
  return new ApiError(400, message, { title: 'Bad Request', status: 400, detail: message, errors: [{ code, message, path, position }] } as never);
}

/** An AuthService stand-in with fixed roles. */
export function fakeAuth(roles: Role[]): { hasAnyRole: (required: readonly Role[]) => boolean } {
  return { hasAnyRole: (required) => hasAnyRole(roles, required) };
}
