SELECT id, name
FROM members
ORDER BY name DESC, id DESC
LIMIT :size OFFSET :offset
