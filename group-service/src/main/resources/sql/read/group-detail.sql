SELECT gm.member_id, g.id AS group_id, g.name AS group_name,
       gm.joined_at AS registered_date, g.pricing, gm.permission
FROM group_memberships gm
JOIN member_groups g ON g.id = gm.group_id
WHERE gm.member_id = :memberId
