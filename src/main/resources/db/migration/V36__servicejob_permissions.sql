-- ============================================================================
-- V36 — Separate service-job permissions from the service catalog.
--
-- servicejob.view (track) and servicejob.create (create/update jobs) let a role
-- (e.g. Technician) manage repair jobs without being able to edit the service
-- catalog. Back-filled for existing businesses and granted to any role that
-- already held the matching service.* permission, so nothing breaks.
-- ============================================================================

INSERT INTO permissions (business_id, permission_key, description, created_at, updated_at)
SELECT b.id, k.pkey, k.descr, now(), now()
FROM businesses b
CROSS JOIN (VALUES
    ('servicejob.view',   'Track service jobs'),
    ('servicejob.create', 'Create & update service jobs')
) AS k(pkey, descr)
ON CONFLICT (business_id, permission_key) DO NOTHING;

-- Roles that could view services can now track jobs.
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id
FROM roles r
JOIN permissions pc  ON pc.business_id = r.business_id AND pc.permission_key = 'service.view'
JOIN role_permissions rpc ON rpc.role_id = r.id AND rpc.permission_id = pc.id
JOIN permissions p   ON p.business_id = r.business_id AND p.permission_key = 'servicejob.view'
ON CONFLICT (role_id, permission_id) DO NOTHING;

-- Roles that could create services can now create/update jobs.
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id
FROM roles r
JOIN permissions pc  ON pc.business_id = r.business_id AND pc.permission_key = 'service.create'
JOIN role_permissions rpc ON rpc.role_id = r.id AND rpc.permission_id = pc.id
JOIN permissions p   ON p.business_id = r.business_id AND p.permission_key = 'servicejob.create'
ON CONFLICT (role_id, permission_id) DO NOTHING;
