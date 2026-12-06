SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '30s';

INSERT INTO cardio_activity_catalog (id, category, name, kind)
VALUES ('ca000000-0000-4000-8000-000000000009', 'WALKING', '계단', 'STAIRS');
