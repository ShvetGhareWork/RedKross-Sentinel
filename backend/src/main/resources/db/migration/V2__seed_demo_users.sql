-- V2__seed_demo_users.sql: Seed Default Role-Based Accounts
-- Passwords below are all BCrypt-hashed 'password123'

INSERT INTO users (id, username, password_hash, role, is_active, created_at)
VALUES 
    ('00000000-0000-0000-0000-000000000001', 'admin', '$2a$10$GRLdNijSQMUvl/au9ofL.eDwmoohzzS7.rmNSJZ.StQBw4C1TueOm', 'ADMIN', true, NOW()),
    ('00000000-0000-0000-0000-000000000002', 'operator', '$2a$10$GRLdNijSQMUvl/au9ofL.eDwmoohzzS7.rmNSJZ.StQBw4C1TueOm', 'OPERATOR', true, NOW()),
    ('00000000-0000-0000-0000-000000000003', 'viewer', '$2a$10$GRLdNijSQMUvl/au9ofL.eDwmoohzzS7.rmNSJZ.StQBw4C1TueOm', 'VIEWER', true, NOW())
ON CONFLICT (username) DO NOTHING;
