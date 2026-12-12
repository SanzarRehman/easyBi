-- Knowledge preparation, ontology: what kind of thing a glossary term names, the exact rule behind metrics and
-- filters (in the formula language, over the columns of one table), and how terms relate to each other. Ask reads
-- them for APPROVED terms only.

create table glossary_term_rule (
    term_id    bigint        primary key references glossary_term (id) on delete cascade,
    kind       varchar(20)   not null check (kind in ('CONCEPT', 'ATTRIBUTE', 'METRIC', 'FILTER')),
    -- The table the rule is written over (METRIC and FILTER), or the main table of a concept.
    table_id   bigint        references bi_table (id) on delete set null,
    -- METRIC: an aggregate formula; FILTER: a row-level condition. Field names are the table's column names.
    expression varchar(4000),
    -- METRIC only: a row-level condition the rows must meet first.
    filter     varchar(4000),
    unit       varchar(40),
    updated_by varchar(200)  not null,
    updated_at timestamptz   not null default now(),
    check (kind in ('METRIC', 'FILTER') or (expression is null and filter is null)),
    check (kind = 'METRIC' or filter is null)
);
create index ix_glossary_term_rule_table on glossary_term_rule (table_id) where table_id is not null;

create table glossary_term_relation (
    id           bigint generated always as identity primary key,
    from_term_id bigint        not null references glossary_term (id) on delete cascade,
    to_term_id   bigint        not null references glossary_term (id) on delete cascade,
    relation     varchar(20)   not null
                     check (relation in ('HAS', 'PART_OF', 'IS_A', 'ATTRIBUTE_OF', 'MEASURES', 'RELATED_TO')),
    created_by   varchar(200)  not null,
    created_at   timestamptz   not null default now(),
    unique (from_term_id, to_term_id, relation),
    check (from_term_id <> to_term_id)
);
create index ix_glossary_term_relation_to on glossary_term_relation (to_term_id);
