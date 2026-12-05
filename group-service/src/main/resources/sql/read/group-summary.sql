SELECT mg.id AS group_id, mg.name AS group_name, c.total_member_count,
       m.member_id, m.permission
FROM group_memberships m
JOIN member_groups mg ON mg.id = m.group_id
JOIN (
    SELECT gm.group_id, COUNT(*) AS total_member_count
    FROM group_memberships gm
    JOIN (
        SELECT DISTINCT group_id
        FROM group_memberships
        WHERE member_id IN (:memberIds)
    ) requested_groups ON requested_groups.group_id = gm.group_id
    GROUP BY gm.group_id
) c ON c.group_id = m.group_id
WHERE m.member_id IN (:memberIds)
ORDER BY mg.id, m.member_id
