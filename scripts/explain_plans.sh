#!/usr/bin/env bash
# 실행 중인 Compose 스택의 두 DB에서 프로젝트가 쓰는 SQL에 실제 바인딩으로 EXPLAIN (ANALYZE, BUFFERS)를 남긴다.
# 사용: scripts/explain_plans.sh [compose project] [member ids for summary, comma separated]
set -euo pipefail
PROJECT="${1:-member-group-query}"
IDS="${2:-m001,m003}"
SIZE="${PAGE_SIZE:-20}"
OFFSET="${PAGE_OFFSET:-0}"
DETAIL_ID="${DETAIL_ID:-m001}"
IN_LIST=$(printf "'%s'," ${IDS//,/ }); IN_LIST=${IN_LIST%,}

member_psql() { docker compose -p "$PROJECT" exec -T member-db psql -X -q -U member_demo -d member_query "$@"; }
group_psql()  { docker compose -p "$PROJECT" exec -T group-db  psql -X -q -U group_demo  -d group_query  "$@"; }

echo "== versions"; member_psql -tAc "SELECT version()"; member_psql -tAc "SELECT count(*) AS members FROM members"
group_psql -tAc "SELECT count(*) AS memberships FROM group_memberships"
echo; echo "== member page asc (size=$SIZE offset=$OFFSET)"
member_psql -c "EXPLAIN (ANALYZE, BUFFERS) SELECT id, name FROM members ORDER BY name ASC, id ASC LIMIT $SIZE OFFSET $OFFSET"
echo; echo "== member page desc (size=$SIZE offset=$OFFSET)"
member_psql -c "EXPLAIN (ANALYZE, BUFFERS) SELECT id, name FROM members ORDER BY name DESC, id DESC LIMIT $SIZE OFFSET $OFFSET"
echo; echo "== member detail ($DETAIL_ID)"
member_psql -c "EXPLAIN (ANALYZE, BUFFERS) SELECT id, name, email, address, registered_at FROM members WHERE id = '$DETAIL_ID'"
echo; echo "== group summary (memberIds=$IDS)"
group_psql -c "EXPLAIN (ANALYZE, BUFFERS)
SELECT mg.id AS group_id, mg.name AS group_name, c.total_member_count, m.member_id, m.permission
FROM group_memberships m
JOIN member_groups mg ON mg.id = m.group_id
JOIN (
    SELECT gm.group_id, COUNT(*) AS total_member_count
    FROM group_memberships gm
    JOIN (SELECT DISTINCT group_id FROM group_memberships WHERE member_id IN ($IN_LIST)) requested_groups
      ON requested_groups.group_id = gm.group_id
    GROUP BY gm.group_id
) c ON c.group_id = m.group_id
WHERE m.member_id IN ($IN_LIST)
ORDER BY mg.id, m.member_id"
echo; echo "== group detail ($DETAIL_ID)"
group_psql -c "EXPLAIN (ANALYZE, BUFFERS) SELECT gm.member_id, g.id AS group_id, g.name AS group_name, gm.joined_at AS registered_date, g.pricing, gm.permission
FROM group_memberships gm JOIN member_groups g ON g.id = gm.group_id WHERE gm.member_id = '$DETAIL_ID'"
