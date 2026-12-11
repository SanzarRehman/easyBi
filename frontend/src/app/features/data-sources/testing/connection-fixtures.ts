// Test data for the data source specs (imported by specs only). Shapes follow backend ConnectionApi / ImportApi.
import {
  ConnectionView,
  ConnectorType,
  CopiedTable,
  CopyOverview,
  FieldDescriptor,
  ImportPreview,
  ImportRun,
  ImportedTable,
  UploadView,
} from '@core/api/connection-models';

export function field(patch: Partial<FieldDescriptor> & { name: string }): FieldDescriptor {
  return {
    label: patch.name.charAt(0).toUpperCase() + patch.name.slice(1),
    kind: 'text',
    required: false,
    defaultValue: null,
    help: null,
    options: [],
    secret: false,
    showWhen: null,
    advanced: false,
    min: null,
    max: null,
    ...patch,
  };
}

const opts = (...pairs: string[]) => {
  const result = [];
  for (let i = 0; i < pairs.length; i += 2) result.push({ value: pairs[i], label: pairs[i + 1] });
  return result;
};

export const POSTGRES_FIELDS: FieldDescriptor[] = [
  field({ name: 'host', label: 'Host', required: true, help: 'Server name or IP address' }),
  field({ name: 'port', label: 'Port', kind: 'number', defaultValue: 5432, min: 1, max: 65535 }),
  field({ name: 'database', label: 'Database', required: true }),
  field({ name: 'username', label: 'Username', required: true }),
  field({ name: 'password', label: 'Password', kind: 'password', secret: true }),
  field({ name: 'sslMode', label: 'SSL mode', kind: 'select', required: true, defaultValue: 'prefer', options: opts('disable', 'Disable', 'prefer', 'Prefer', 'require', 'Require') }),
  field({ name: 'includeSchemas', label: 'Include schemas', kind: 'list', advanced: true }),
  field({ name: 'maxConnections', label: 'Max connections', kind: 'number', defaultValue: 4, min: 1, max: 32, advanced: true }),
];

export const CSV_TABLE_FIELDS: FieldDescriptor[] = [
  field({ name: 'file', label: 'File', kind: 'file', required: true, help: '.csv, .tsv or .txt' }),
  field({ name: 'delimiter', label: 'Delimiter', kind: 'select', required: true, defaultValue: 'auto', options: opts('auto', 'Detect', ',', 'Comma', ';', 'Semicolon') }),
  field({ name: 'hasHeader', label: 'First row has column names', kind: 'boolean', defaultValue: true }),
  field({ name: 'encoding', label: 'Encoding', kind: 'select', required: true, defaultValue: 'UTF-8', options: opts('UTF-8', 'UTF-8', 'windows-1252', 'Windows-1252') }),
  field({ name: 'dateFormats', label: 'Date formats', kind: 'list', advanced: true }),
];

export const EXCEL_TABLE_FIELDS: FieldDescriptor[] = [
  field({ name: 'file', label: 'File', kind: 'file', required: true, help: '.xlsx (Excel 2007 or later)' }),
  field({ name: 'sheet', label: 'Sheet', help: 'Empty: the first sheet.' }),
  field({ name: 'hasHeader', label: 'First row has column names', kind: 'boolean', defaultValue: true }),
];

export const REST_FIELDS: FieldDescriptor[] = [
  field({ name: 'baseUrl', label: 'Base URL', required: true, help: 'https://api.example.com/v1' }),
  field({ name: 'authType', label: 'Authentication', kind: 'select', required: true, defaultValue: 'NONE', options: opts('NONE', 'None', 'BEARER', 'Bearer token', 'API_KEY', 'API key') }),
  field({ name: 'token', label: 'Token', kind: 'password', secret: true, required: true, showWhen: { field: 'authType', equals: ['BEARER'] } }),
  field({ name: 'apiKey', label: 'API key', kind: 'password', secret: true, required: true, showWhen: { field: 'authType', equals: ['API_KEY'] } }),
  field({ name: 'headers', label: 'Headers', kind: 'keyvalue' }),
];

export const REST_TABLE_FIELDS: FieldDescriptor[] = [
  field({ name: 'path', label: 'Path', help: 'Appended to the base URL, e.g. /orders' }),
  field({ name: 'method', label: 'Method', kind: 'select', required: true, defaultValue: 'GET', options: opts('GET', 'GET', 'POST', 'POST') }),
  field({ name: 'body', label: 'JSON body', kind: 'textarea', showWhen: { field: 'method', equals: ['POST'] } }),
  field({ name: 'queryParams', label: 'Query parameters', kind: 'keyvalue' }),
  field({ name: 'recordsPath', label: 'Records', defaultValue: '$' }),
];

export function connectorType(patch: Partial<ConnectorType> & { type: string }): ConnectorType {
  return {
    displayName: patch.type,
    description: `Connect to ${patch.type}.`,
    category: 'DATABASE',
    capabilities: ['LIVE_QUERY'],
    available: true,
    unavailableReason: null,
    fields: [],
    tableFields: [],
    ...patch,
  };
}

export const TYPES: ConnectorType[] = [
  connectorType({ type: 'POSTGRESQL', displayName: 'PostgreSQL', description: 'Live queries on PostgreSQL.', fields: POSTGRES_FIELDS }),
  connectorType({ type: 'MYSQL', displayName: 'MySQL / MariaDB', description: 'Live queries on MySQL or MariaDB.' }),
  connectorType({ type: 'CSV', displayName: 'CSV file', description: 'Upload comma-separated text.', category: 'FILE', capabilities: ['IMPORT'], tableFields: CSV_TABLE_FIELDS }),
  connectorType({
    type: 'EXCEL',
    displayName: 'Excel workbook',
    description: 'Upload .xlsx files.',
    category: 'FILE',
    capabilities: ['IMPORT'],
    available: false,
    unavailableReason: 'No data store is configured (EASYBI_DATASTORE_URL).',
    tableFields: EXCEL_TABLE_FIELDS,
  }),
  connectorType({
    type: 'REST_API',
    displayName: 'REST API',
    description: 'Fetch JSON over HTTP.',
    category: 'ONLINE',
    capabilities: ['IMPORT', 'REFRESH_SCHEDULE'],
    fields: REST_FIELDS,
    tableFields: REST_TABLE_FIELDS,
  }),
];

export function connection(patch: Partial<ConnectionView> = {}): ConnectionView {
  return {
    id: 7,
    key: 'sales_dw',
    name: 'Sales DW',
    type: 'POSTGRESQL',
    typeDisplayName: 'PostgreSQL',
    category: 'DATABASE',
    capabilities: ['LIVE_QUERY'],
    status: 'ACTIVE',
    origin: 'API',
    editable: true,
    config: { host: 'db.local', port: 5432, database: 'sales', username: 'bi', sslMode: 'prefer' },
    secretsSet: { password: true },
    tableCount: 12,
    datasetCount: 0,
    lastScan: null,
    lastTestedAt: '2026-12-10T10:00:00Z',
    lastTestOk: true,
    lastError: null,
    createdBy: 'bi.admin',
    createdAt: '2026-12-01T09:00:00Z',
    updatedBy: 'bi.admin',
    updatedAt: '2026-12-09T09:00:00Z',
    ...patch,
  };
}

export const csvConnection = (patch: Partial<ConnectionView> = {}) =>
  connection({ id: 8, key: 'budgets', name: 'Budgets', type: 'CSV', typeDisplayName: 'CSV file', category: 'FILE', capabilities: ['IMPORT'], config: {}, secretsSet: {}, ...patch });

export const restConnection = (patch: Partial<ConnectionView> = {}) =>
  connection({
    id: 9,
    key: 'shop_api',
    name: 'Shop API',
    type: 'REST_API',
    typeDisplayName: 'REST API',
    category: 'ONLINE',
    capabilities: ['IMPORT', 'REFRESH_SCHEDULE'],
    config: { baseUrl: 'https://shop.example.com/api', authType: 'BEARER' },
    secretsSet: { token: true },
    ...patch,
  });

export function preview(patch: Partial<ImportPreview> = {}): ImportPreview {
  return {
    columns: [
      { name: 'region', sourceName: 'Region', type: 'TEXT', format: null, nullable: false },
      { name: 'amount', sourceName: 'Amount', type: 'NUMBER', format: null, nullable: true },
      { name: 'booked_on', sourceName: 'Booked on', type: 'DATE', format: 'dd.MM.yyyy', nullable: true },
    ],
    rows: [
      ['North', '12.5', '01.02.2026'],
      ['South', '', '02.02.2026'],
    ],
    detected: { delimiter: ';', encoding: 'UTF-8' },
    ...patch,
  };
}

export function uploadView(patch: Partial<UploadView> = {}): UploadView {
  return { uploadId: 'up-1', fileName: 'Budget 2026.csv', sizeBytes: 2048, sheets: null, preview: preview(), previewError: null, ...patch };
}

export function importRun(patch: Partial<ImportRun> = {}): ImportRun {
  return {
    id: 31,
    connectionId: 8,
    tableName: 'budget_2026',
    trigger: 'UPLOAD',
    status: 'RUNNING',
    rowsLoaded: null,
    millis: null,
    error: null,
    startedBy: 'bi.admin',
    startedAt: '2026-12-11T08:00:00Z',
    finishedAt: null,
    ...patch,
  };
}

export function importedTable(patch: Partial<ImportedTable> = {}): ImportedTable {
  return {
    id: 1,
    tableName: 'budget_2026',
    sourceKind: 'CSV',
    sourceName: 'Budget 2026.csv',
    rowCount: 1200,
    columns: [{ sourceName: 'Region', name: 'region', type: 'TEXT', format: null }],
    options: {},
    schedule: null,
    lastRefreshAt: '2026-12-10T08:00:00Z',
    lastStatus: 'SUCCEEDED',
    lastError: null,
    canonicalId: 'budgets/conn_budgets/budget_2026',
    catalogTableId: 501,
    createdAt: '2026-12-10T08:00:00Z',
    updatedAt: '2026-12-10T08:00:00Z',
    ...patch,
  };
}

/** The DATABASE_COPY companion of the live connection `connection()` (id 7). */
export const copyConnection = (patch: Partial<ConnectionView> = {}) =>
  connection({
    id: 12,
    key: 'sales_dw_copy',
    name: 'Sales DW (copy)',
    type: 'DATABASE_COPY',
    typeDisplayName: 'DATABASE_COPY',
    category: 'DATABASE',
    capabilities: ['IMPORT', 'REFRESH_SCHEDULE'],
    origin: 'API',
    config: {},
    secretsSet: {},
    tableCount: 1,
    ...patch,
  });

export function copiedTable(patch: Partial<CopiedTable> = {}): CopiedTable {
  return {
    tableName: 'orders',
    sourceTableId: 21,
    sourceSchema: 'sales',
    sourceTable: 'orders',
    rowLimit: 100000,
    truncated: false,
    sizeBytes: 2_097_152,
    rowCount: 5400,
    lastRefreshAt: '2026-12-10T08:00:00Z',
    lastStatus: 'SUCCEEDED',
    lastError: null,
    schedule: null,
    canonicalId: 'sales_dw_copy/conn_sales_dw_copy/orders',
    catalogTableId: 601,
    ...patch,
  } as CopiedTable;
}

export function copyOverview(patch: Partial<CopyOverview> = {}): CopyOverview {
  return {
    connectionId: 7,
    copyConnectionId: 12,
    copyConnectionKey: 'sales_dw_copy',
    tables: [copiedTable(), copiedTable({ tableName: 'customers', sourceTableId: 22, sourceTable: 'customers', truncated: true, lastStatus: 'FAILED', lastError: 'timeout', catalogTableId: null })],
    limits: { defaultRowLimit: 100000, maxRowLimit: 1000000, maxTotalMb: 2048, usedMb: 512 },
    ...patch,
  };
}
