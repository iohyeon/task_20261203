INSERT INTO members (id, name, email, address, registered_at) VALUES
    ('m001', 'Alex', 'alex@example.invalid', 'Seoul, Demo Street', TIMESTAMP WITH TIME ZONE '2026-08-15 13:00:00+00:00'),
    ('m002', 'Alex', 'alex2@example.invalid', 'Seoul, Demo Street', TIMESTAMP WITH TIME ZONE '2026-08-15 14:00:00+00:00'),
    ('m003', 'Jamie', 'jamie@example.invalid', 'Seoul, Demo Street', TIMESTAMP WITH TIME ZONE '2026-08-15 15:00:00+00:00'),
    ('m004', 'Morgan', 'morgan@example.invalid', 'Seoul, Demo Street', TIMESTAMP WITH TIME ZONE '2026-08-15 16:00:00+00:00'),
    ('m005', 'Riley', 'riley@example.invalid', 'Seoul, Demo Street', TIMESTAMP WITH TIME ZONE '2026-08-15 17:00:00+00:00')
ON CONFLICT (id) DO NOTHING;
