INSERT INTO member_groups (id, name, pricing) VALUES
    ('g001', 'Design', 'Premium'),
    ('g002', 'Review', 'Advanced'),
    ('g003', 'Sandbox', 'Free')
ON CONFLICT (id) DO NOTHING;

INSERT INTO group_memberships (member_id, group_id, permission, joined_at) VALUES
    ('m001', 'g001', 'Editor', TIMESTAMP WITH TIME ZONE '2026-08-16 09:30:00+00:00'),
    ('m002', 'g001', 'Viewer', TIMESTAMP WITH TIME ZONE '2026-08-17 10:00:00+00:00'),
    ('m003', 'g002', 'Admin', TIMESTAMP WITH TIME ZONE '2026-08-17 11:00:00+00:00'),
    ('m004', 'g001', 'Viewer', TIMESTAMP WITH TIME ZONE '2026-08-17 12:00:00+00:00'),
    ('m005', 'g003', 'Editor', TIMESTAMP WITH TIME ZONE '2026-08-17 13:00:00+00:00')
ON CONFLICT (member_id) DO NOTHING;
