-- An inbox for two of the test learners user-service seeds, so the bell and the notification list are not empty. Written
-- after every Flyway migrate while DEMO_DATA_ENABLED is true (the default; production sets it to false). Idempotent by fixed
-- ids; a notice the learner deletes is written again at the next restart.
--
-- The community notices match the hearts, cheers and follows community-service seeds: the cards are ...c001 (premium,
-- COURSE_PASSED), ...c002 (premium, STREAK_30) and ...c004 (points, STREAK_7). They are stored directly, so no push or
-- mail is sent. As in the app, a notice from the system names the recipient as the actor.
INSERT INTO notifications (id, source_event_id, recipient_id, actor_id, event_type, post_id, created_at, read_at)
SELECT seed.id, seed.id, seed.recipient_id, seed.actor_id, seed.event_type, seed.post_id, now() - seed.age,
       CASE WHEN seed.is_read THEN now() - seed.age + INTERVAL '30 minutes' END
FROM (VALUES
          ('00000000-0000-0000-0000-00000000e001'::uuid, '00000000-0000-0000-0000-000000001013'::uuid, '00000000-0000-0000-0000-000000001011'::uuid,
           'community.post-reacted.v1', '00000000-0000-0000-0000-00000000c001'::uuid, INTERVAL '18 hours', FALSE),
          ('00000000-0000-0000-0000-00000000e002'::uuid, '00000000-0000-0000-0000-000000001013'::uuid, '00000000-0000-0000-0000-000000001012'::uuid,
           'community.post-reacted.v1', '00000000-0000-0000-0000-00000000c001'::uuid, INTERVAL '20 hours', FALSE),
          ('00000000-0000-0000-0000-00000000e003'::uuid, '00000000-0000-0000-0000-000000001013'::uuid, '00000000-0000-0000-0000-000000001013'::uuid,
           'library.vocabulary-review-due.v1', NULL, INTERVAL '1 day', TRUE),
          ('00000000-0000-0000-0000-00000000e004'::uuid, '00000000-0000-0000-0000-000000001013'::uuid, '00000000-0000-0000-0000-000000001011'::uuid,
           'community.post-reacted.v1', '00000000-0000-0000-0000-00000000c002'::uuid, INTERVAL '30 hours', TRUE),
          ('00000000-0000-0000-0000-00000000e005'::uuid, '00000000-0000-0000-0000-000000001013'::uuid, '00000000-0000-0000-0000-000000001012'::uuid,
           'community.post-reacted.v1', '00000000-0000-0000-0000-00000000c002'::uuid, INTERVAL '40 hours', TRUE),
          ('00000000-0000-0000-0000-00000000e006'::uuid, '00000000-0000-0000-0000-000000001013'::uuid, '00000000-0000-0000-0000-000000001012'::uuid,
           'community.user-followed.v1', NULL, INTERVAL '7 days', TRUE),
          ('00000000-0000-0000-0000-00000000e007'::uuid, '00000000-0000-0000-0000-000000001013'::uuid, '00000000-0000-0000-0000-000000001011'::uuid,
           'community.user-followed.v1', NULL, INTERVAL '7 days 1 hour', TRUE),
          ('00000000-0000-0000-0000-00000000e008'::uuid, '00000000-0000-0000-0000-000000001013'::uuid, '00000000-0000-0000-0000-000000001013'::uuid,
           'access.subscription-granted.v1', NULL, INTERVAL '8 days', TRUE),
          ('00000000-0000-0000-0000-00000000e011'::uuid, '00000000-0000-0000-0000-000000001012'::uuid, '00000000-0000-0000-0000-000000001011'::uuid,
           'community.post-reacted.v1', '00000000-0000-0000-0000-00000000c004'::uuid, INTERVAL '3 hours', FALSE),
          ('00000000-0000-0000-0000-00000000e012'::uuid, '00000000-0000-0000-0000-000000001012'::uuid, '00000000-0000-0000-0000-000000001013'::uuid,
           'community.post-reacted.v1', '00000000-0000-0000-0000-00000000c004'::uuid, INTERVAL '4 hours', TRUE),
          ('00000000-0000-0000-0000-00000000e013'::uuid, '00000000-0000-0000-0000-000000001012'::uuid, '00000000-0000-0000-0000-000000001013'::uuid,
           'community.user-followed.v1', NULL, INTERVAL '7 days', TRUE))
     AS seed(id, recipient_id, actor_id, event_type, post_id, age, is_read)
WHERE '${demoData}' = 'true'
  AND NOT EXISTS (SELECT 1 FROM deleted_users gone WHERE gone.user_id = seed.recipient_id)
ON CONFLICT DO NOTHING;
