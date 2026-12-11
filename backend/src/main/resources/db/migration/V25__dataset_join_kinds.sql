-- Dataset joins beyond key equality: FULL (outer) and CROSS join types, and range conditions (a parent column
-- compared with child columns, e.g. a date within a validity period). A CROSS join has no join columns; a range
-- join may have none besides its range conditions.

alter table bi_dataset_table add column range_conditions jsonb not null default '[]'
    check (jsonb_typeof(range_conditions) = 'array');

-- Replace V5's unnamed checks on join_type and the join columns.
do $$
declare
    c record;
begin
    for c in select con.conname
             from pg_constraint con
             where con.conrelid = 'bi_dataset_table'::regclass and con.contype = 'c'
               and (pg_get_constraintdef(con.oid) like '%join_type%'
                    or pg_get_constraintdef(con.oid) like '%parent_columns%')
    loop
        execute format('alter table bi_dataset_table drop constraint %I', c.conname);
    end loop;
end
$$;

alter table bi_dataset_table add constraint bi_dataset_table_join_type_check
    check (join_type in ('INNER', 'LEFT', 'FULL', 'CROSS'));
alter table bi_dataset_table add constraint bi_dataset_table_parent_join_check
    check ((parent_alias is null) = (join_type is null));
alter table bi_dataset_table add constraint bi_dataset_table_join_condition_check
    check (parent_alias is null or (cardinality is not null and relationship is not null
           and coalesce(cardinality(parent_columns), 0) = coalesce(cardinality(child_columns), 0)
           and (join_type = 'CROSS' or coalesce(cardinality(parent_columns), 0) > 0
                or jsonb_array_length(range_conditions) > 0)));
