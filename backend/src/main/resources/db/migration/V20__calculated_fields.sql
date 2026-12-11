-- Calculated fields of datasets (query engine, wave 7a).
--
-- A calculated field is a formula in EasyBi's own expression language over the dataset's fields, written as
-- [field name]. The formula is stored as text and parsed, type-checked and compiled to SQL (with bound parameters)
-- for every query, under the caller's column policies: it is never executed as SQL. Calculated fields share the
-- name space of the dataset's column fields. Their type is derived from the formula, so it is not stored.

create table bi_dataset_calculated_field (
    dataset_id  bigint        not null references bi_dataset (id) on delete cascade,
    name        varchar(63)   not null check (name ~ '^[a-z][a-z0-9_]{0,62}$'),
    ordinal     integer       not null,
    label       varchar(200)  not null,
    description varchar(2000),
    expression  varchar(4000) not null,
    role        varchar(20)   not null check (role in ('DIMENSION', 'MEASURE')),
    aggregation varchar(20)   not null check (aggregation in ('NONE', 'SUM', 'AVG', 'MIN', 'MAX', 'COUNT',
                                                              'COUNT_DISTINCT')),
    format      varchar(20)   not null check (format in ('NUMBER', 'CURRENCY', 'PERCENT', 'DATE', 'TEXT')),
    primary key (dataset_id, name)
);
