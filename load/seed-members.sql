INSERT INTO members (id, name, email, address, registered_at)
SELECT 'bench-m' || lpad(n::text, 6, '0'),
       'Bench ' || lpad(((n - 1) / 100)::text, 4, '0'),
       'load@example.invalid',
       'Demo',
       TIMESTAMPTZ '2026-08-15 13:00:00+00:00'
FROM generate_series(1, :'row_count'::integer) AS n;

ANALYZE members;
