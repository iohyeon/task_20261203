SELECT id, name
FROM members
ORDER BY name ASC, id ASC
LIMIT :size OFFSET :offset
