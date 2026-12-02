-- V3__update_demo_passwords.sql: Ensure seeded demo accounts use BCrypt hash for 'password123'
UPDATE users
SET password_hash = '$2a$10$pJJYha9co9k5300QrdJ...RziOTE.kDE8tWRUMqFNHUUyB7n.b146'
WHERE username IN ('admin', 'operator', 'viewer');
