-- Dataset hierarchies (drill paths) and dashboard pages.
--
-- A dataset's hierarchies are named, ordered lists of 2 to 6 dimension fields ([{"name": ..., "levels": [...]}]),
-- saved with the dataset like its fields. Reports and dashboard tiles grouped by a level drill down and up along them.
--
-- A dashboard layout is now {"pages": [{"id", "name", "tiles": [...]}]}. Stored layouts of the old shape
-- ({"tiles": [...]}) are read as one page, so they are not rewritten here; bi_layout_tiles() lists the tiles of a
-- layout of either shape for the queries that look into layouts (report in use, tile counts, lineage).

alter table bi_dataset add column hierarchies jsonb not null default '[]';

create or replace function bi_layout_tiles(layout jsonb) returns setof jsonb
    language sql immutable as
$$
select t
from jsonb_array_elements(case when jsonb_typeof(layout -> 'tiles') = 'array' then layout -> 'tiles'
                               else '[]'::jsonb end) t
union all
select t
from jsonb_array_elements(case when jsonb_typeof(layout -> 'pages') = 'array' then layout -> 'pages'
                               else '[]'::jsonb end) p
     cross join lateral jsonb_array_elements(case when jsonb_typeof(p -> 'tiles') = 'array' then p -> 'tiles'
                                                  else '[]'::jsonb end) t
$$;
