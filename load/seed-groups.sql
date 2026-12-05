BEGIN;

INSERT INTO member_groups (id, name, pricing)
SELECT 'bench-g' || lpad(n::text, 4, '0'), 'Bench Group ' || n, 'Free'
FROM generate_series(1, :'group_count'::integer) AS n;

INSERT INTO group_memberships (member_id, group_id, permission, joined_at)
SELECT 'bench-m' || lpad(n::text, 6, '0'),
       'bench-g' || lpad(
           CASE
               WHEN :'skew'::boolean AND n <= (:'row_count'::integer / 10) THEN '1'
               WHEN :'skew'::boolean THEN (((n - 1) % (:'group_count'::integer - 1)) + 2)::text
               ELSE (((n - 1) % :'group_count'::integer) + 1)::text
           END,
           4, '0'
       ),
       'Viewer',
       TIMESTAMPTZ '2026-08-16 09:30:00+00:00'
FROM generate_series(1, :'row_count'::integer) AS n;

ANALYZE member_groups;
ANALYZE group_memberships;
COMMIT;
