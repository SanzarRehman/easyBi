-- Imported tables can also come from Google Sheets, Google BigQuery and Amazon Athena.
alter table data_import_table drop constraint data_import_table_source_kind_check;
alter table data_import_table add constraint data_import_table_source_kind_check
    check (source_kind in ('CSV', 'EXCEL', 'REST_API', 'DATABASE', 'GOOGLE_SHEETS', 'BIGQUERY', 'ATHENA'));
