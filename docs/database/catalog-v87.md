# V87 현재 DB 카탈로그 · 읽기 전용 확인

2026-12-23 공통 검수 PostgreSQL 18.7·Flyway V87의 `public` 기본/분할 테이블 카탈로그를 읽기 전용 트랜잭션에서 조회했다. 64개 테이블, 576개 컬럼의 실제 형식·NULL·기본값/생성식·제약·색인 정의를 제공한다. 사용자 행·실제 운동 기록·세션 데이터를 조회하거나 포함하지 않았다. 도메인 의미와 이력은 [DB 설계서](schema.md), 관계 개요는 [ERD](erd.md), 변경 원본은 [Flyway migration](../../src/main/resources/db/migration/)을 적용한다. 실제 환경의 적용 판단은 재확인한다.

## 테이블 목록

- [account_login_boundary](#account_login_boundary)
- [account_notice_reads](#account_notice_reads)
- [account_signup_documents](#account_signup_documents)
- [admin_activity](#admin_activity)
- [admin_delete_receipt](#admin_delete_receipt)
- [admin_demo_reset](#admin_demo_reset)
- [admin_demo_worker](#admin_demo_worker)
- [admin_invitation](#admin_invitation)
- [auth_device_sessions](#auth_device_sessions)
- [auth_identities](#auth_identities)
- [cardio_activity_catalog](#cardio_activity_catalog)
- [cardio_results](#cardio_results)
- [daily_training_assessments](#daily_training_assessments)
- [deload_analysis_versions](#deload_analysis_versions)
- [deload_periods](#deload_periods)
- [deload_policies](#deload_policies)
- [deload_routines](#deload_routines)
- [deload_temporary_plans](#deload_temporary_plans)
- [deload_weekly_assessments](#deload_weekly_assessments)
- [email_key_configuration](#email_key_configuration)
- [email_otp_challenges](#email_otp_challenges)
- [email_otp_limits](#email_otp_limits)
- [email_otp_login_claims](#email_otp_login_claims)
- [email_otp_rate_limits](#email_otp_rate_limits)
- [exercise_alias](#exercise_alias)
- [exercise_combination_memo_writers](#exercise_combination_memo_writers)
- [exercise_combination_memos](#exercise_combination_memos)
- [exercise_db_v1_candidate](#exercise_db_v1_candidate)
- [exercise_muscle](#exercise_muscle)
- [exercise_source](#exercise_source)
- [exercise_video_access](#exercise_video_access)
- [exercise_video_grant_guard](#exercise_video_grant_guard)
- [exercise_video_usage](#exercise_video_usage)
- [flyway_schema_history](#flyway_schema_history)
- [google_identity_change_versions](#google_identity_change_versions)
- [google_signup_attempts](#google_signup_attempts)
- [manufacturer](#manufacturer)
- [muscle](#muscle)
- [notices](#notices)
- [performed_sets](#performed_sets)
- [progress_change_events](#progress_change_events)
- [public_demo_baseline](#public_demo_baseline)
- [record_change_events](#record_change_events)
- [recovery_binding](#recovery_binding)
- [recovery_receipts](#recovery_receipts)
- [routine_cardio_placements](#routine_cardio_placements)
- [routine_plan_history](#routine_plan_history)
- [routine_weight_placements](#routine_weight_placements)
- [routines](#routines)
- [session_exercises](#session_exercises)
- [session_weight_approval_requests](#session_weight_approval_requests)
- [spring_session](#spring_session)
- [spring_session_attributes](#spring_session_attributes)
- [standard_exercise](#standard_exercise)
- [user_manufacturer_preferences](#user_manufacturer_preferences)
- [user_selected_manufacturers](#user_selected_manufacturers)
- [user_workout_settings](#user_workout_settings)
- [users](#users)
- [weekly_schedule_presets](#weekly_schedule_presets)
- [weekly_schedule_state](#weekly_schedule_state)
- [weekly_schedule_versions](#weekly_schedule_versions)
- [workout_assessment_benchmarks](#workout_assessment_benchmarks)
- [workout_calendar_control](#workout_calendar_control)
- [workout_sessions](#workout_sessions)

## account_login_boundary

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `singleton` | `boolean` | YES | — |
| `generation` | `bigint` | YES | — |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `account_login_boundary_generation_check` | `CHECK ((generation >= 0))` |
| `account_login_boundary_pkey` | `PRIMARY KEY (singleton)` |
| `account_login_boundary_singleton_check` | `CHECK (singleton)` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `account_login_boundary_pkey` | `CREATE UNIQUE INDEX account_login_boundary_pkey ON public.account_login_boundary USING btree (singleton)` |

## account_notice_reads

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `user_id` | `uuid` | YES | — |
| `notice_id` | `uuid` | YES | — |
| `read_revision` | `integer` | YES | — |
| `read_at` | `timestamp with time zone` | YES | `statement_timestamp()` |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `account_notice_reads_notice_id_fkey` | `FOREIGN KEY (notice_id) REFERENCES notices(id) ON DELETE CASCADE` |
| `account_notice_reads_pkey` | `PRIMARY KEY (user_id, notice_id)` |
| `account_notice_reads_read_revision_check` | `CHECK ((read_revision > 0))` |
| `account_notice_reads_user_id_fkey` | `FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `account_notice_reads_pkey` | `CREATE UNIQUE INDEX account_notice_reads_pkey ON public.account_notice_reads USING btree (user_id, notice_id)` |

## account_signup_documents

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `user_id` | `uuid` | YES | — |
| `terms_version` | `text` | YES | — |
| `terms_agreed_at` | `timestamp with time zone` | YES | — |
| `privacy_notice_version` | `text` | YES | — |
| `privacy_notified_at` | `timestamp with time zone` | YES | — |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `account_signup_documents_pkey` | `PRIMARY KEY (user_id)` |
| `account_signup_documents_user_id_fkey` | `FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `account_signup_documents_pkey` | `CREATE UNIQUE INDEX account_signup_documents_pkey ON public.account_signup_documents USING btree (user_id)` |

## admin_activity

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `id` | `uuid` | YES | `gen_random_uuid()` |
| `actor_id` | `uuid` | YES | — |
| `target_id` | `uuid` | NO | — |
| `occurred_at` | `timestamp with time zone` | YES | `clock_timestamp()` |
| `client_address` | `inet` | NO | — |
| `action` | `text` | YES | — |
| `result` | `text` | YES | — |
| `request_id` | `uuid` | YES | — |
| `reason` | `text` | NO | — |
| `before_value` | `text` | NO | — |
| `after_value` | `text` | NO | — |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `admin_activity_pkey` | `PRIMARY KEY (id)` |
| `admin_activity_result_check` | `CHECK ((result = ANY (ARRAY['SUCCESS'::text, 'FAILED'::text, 'DENIED'::text, 'ACCEPTED'::text])))` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `admin_activity_actor_time` | `CREATE INDEX admin_activity_actor_time ON public.admin_activity USING btree (actor_id, occurred_at DESC, id)` |
| `admin_activity_pkey` | `CREATE UNIQUE INDEX admin_activity_pkey ON public.admin_activity USING btree (id)` |
| `admin_activity_target` | `CREATE INDEX admin_activity_target ON public.admin_activity USING btree (target_id, occurred_at DESC)` |
| `admin_activity_time` | `CREATE INDEX admin_activity_time ON public.admin_activity USING btree (occurred_at DESC, id)` |

## admin_delete_receipt

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `request_id` | `uuid` | YES | — |
| `actor_id` | `uuid` | YES | — |
| `target_id` | `uuid` | YES | — |
| `expected_generation` | `bigint` | YES | — |
| `expected_version` | `bigint` | YES | — |
| `created_at` | `timestamp with time zone` | YES | `clock_timestamp()` |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `admin_delete_receipt_pkey` | `PRIMARY KEY (request_id)` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `admin_delete_receipt_pkey` | `CREATE UNIQUE INDEX admin_delete_receipt_pkey ON public.admin_delete_receipt USING btree (request_id)` |

## admin_demo_reset

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `request_id` | `uuid` | YES | — |
| `actor_id` | `uuid` | YES | — |
| `expected_generation` | `bigint` | YES | — |
| `reason` | `text` | YES | — |
| `requested_at` | `timestamp with time zone` | YES | `clock_timestamp()` |
| `completed_at` | `timestamp with time zone` | NO | — |
| `result` | `text` | YES | `'PENDING'::text` |
| `applied_generation` | `bigint` | NO | — |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `admin_demo_reset_expected_generation_check` | `CHECK ((expected_generation >= 0))` |
| `admin_demo_reset_pkey` | `PRIMARY KEY (request_id)` |
| `admin_demo_reset_result_check` | `CHECK ((result = ANY (ARRAY['PENDING'::text, 'SUCCESS'::text, 'FAILED'::text, 'STALE'::text])))` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `admin_demo_reset_pkey` | `CREATE UNIQUE INDEX admin_demo_reset_pkey ON public.admin_demo_reset USING btree (request_id)` |
| `admin_demo_single_pending` | `CREATE UNIQUE INDEX admin_demo_single_pending ON public.admin_demo_reset USING btree ((true)) WHERE (result = 'PENDING'::text)` |

## admin_demo_worker

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `singleton` | `boolean` | YES | `true` |
| `checked_at` | `timestamp with time zone` | YES | — |
| `result` | `text` | YES | — |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `admin_demo_worker_pkey` | `PRIMARY KEY (singleton)` |
| `admin_demo_worker_result_check` | `CHECK ((result = ANY (ARRAY['SUCCESS'::text, 'FAILED'::text])))` |
| `admin_demo_worker_singleton_check` | `CHECK (singleton)` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `admin_demo_worker_pkey` | `CREATE UNIQUE INDEX admin_demo_worker_pkey ON public.admin_demo_worker USING btree (singleton)` |

## admin_invitation

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `request_id` | `uuid` | YES | — |
| `actor_id` | `uuid` | YES | — |
| `email_lookup` | `text` | YES | — |
| `created_at` | `timestamp with time zone` | YES | `clock_timestamp()` |
| `result` | `text` | YES | — |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `admin_invitation_pkey` | `PRIMARY KEY (request_id)` |
| `admin_invitation_result_check` | `CHECK ((result = ANY (ARRAY['PENDING'::text, 'ACCEPTED'::text, 'FAILED'::text])))` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `admin_invitation_pkey` | `CREATE UNIQUE INDEX admin_invitation_pkey ON public.admin_invitation USING btree (request_id)` |
| `admin_invitation_recipient` | `CREATE INDEX admin_invitation_recipient ON public.admin_invitation USING btree (email_lookup, created_at DESC)` |

## auth_device_sessions

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `id` | `uuid` | YES | — |
| `user_id` | `uuid` | YES | — |
| `device_id` | `uuid` | YES | — |
| `spring_session_primary_id` | `character(36)` | YES | — |
| `login_started_at` | `timestamp with time zone` | YES | — |
| `last_authenticated_at` | `timestamp with time zone` | YES | — |
| `os` | `text` | NO | — |
| `browser` | `text` | NO | — |
| `device_type` | `text` | NO | — |
| `execution_environment` | `text` | NO | — |
| `admin_scope` | `boolean` | YES | `false` |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `auth_device_sessions_device_type_check` | `CHECK ((device_type = ANY (ARRAY['DESKTOP'::text, 'MOBILE'::text, 'TABLET'::text])))` |
| `auth_device_sessions_execution_environment_check` | `CHECK ((execution_environment = ANY (ARRAY['BROWSER'::text, 'STANDALONE'::text])))` |
| `auth_device_sessions_pkey` | `PRIMARY KEY (id)` |
| `auth_device_sessions_spring_session_primary_id_fkey` | `FOREIGN KEY (spring_session_primary_id) REFERENCES spring_session(primary_id) ON DELETE CASCADE` |
| `auth_device_sessions_spring_session_primary_id_key` | `UNIQUE (spring_session_primary_id)` |
| `auth_device_sessions_user_id_fkey` | `FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `auth_device_sessions_pkey` | `CREATE UNIQUE INDEX auth_device_sessions_pkey ON public.auth_device_sessions USING btree (id)` |
| `auth_device_sessions_spring_session_primary_id_key` | `CREATE UNIQUE INDEX auth_device_sessions_spring_session_primary_id_key ON public.auth_device_sessions USING btree (spring_session_primary_id)` |
| `auth_device_sessions_user_device_activity_idx` | `CREATE INDEX auth_device_sessions_user_device_activity_idx ON public.auth_device_sessions USING btree (user_id, device_id, last_authenticated_at DESC)` |

## auth_identities

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `id` | `uuid` | YES | — |
| `user_id` | `uuid` | YES | — |
| `provider` | `text` | YES | — |
| `issuer` | `text` | YES | — |
| `subject` | `text` | YES | — |
| `created_at` | `timestamp with time zone` | YES | `CURRENT_TIMESTAMP` |
| `login_generation` | `bigint` | YES | `0` |
| `email_ciphertext` | `bytea` | NO | — |
| `proof_id` | `uuid` | NO | — |
| `masked_email` | `text` | NO | — |
| `verified_at` | `timestamp with time zone` | NO | — |
| `local_test` | `boolean` | YES | `false` |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `auth_identities_credential_unique` | `UNIQUE (provider, issuer, subject)` |
| `auth_identities_email_storage_check` | `CHECK ((((provider = 'email'::text) AND (email_ciphertext IS NOT NULL) AND (subject ~ '^[0-9a-f]{64}$'::text)) OR ((provider <> 'email'::text) AND (email_ciphertext IS NULL))))` |
| `auth_identities_issuer_check` | `CHECK ((issuer !~ '^[[:space:]]*$'::text))` |
| `auth_identities_login_generation_check` | `CHECK ((login_generation >= 0))` |
| `auth_identities_owner_id_unique` | `UNIQUE (user_id, id)` |
| `auth_identities_pkey` | `PRIMARY KEY (id)` |
| `auth_identities_proof_id_key` | `UNIQUE (proof_id)` |
| `auth_identities_provider_issuer` | `CHECK ((((provider = 'google'::text) AND (issuer = 'https://accounts.google.com'::text)) OR ((provider = 'email'::text) AND (issuer = 'overload:email'::text))))` |
| `auth_identities_subject_check` | `CHECK ((subject !~ '^[[:space:]]*$'::text))` |
| `auth_identities_user_id_fkey` | `FOREIGN KEY (user_id) REFERENCES users(id)` |
| `auth_identities_user_id_provider_key` | `UNIQUE (user_id, provider)` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `auth_identities_credential_unique` | `CREATE UNIQUE INDEX auth_identities_credential_unique ON public.auth_identities USING btree (provider, issuer, subject)` |
| `auth_identities_owner_id_unique` | `CREATE UNIQUE INDEX auth_identities_owner_id_unique ON public.auth_identities USING btree (user_id, id)` |
| `auth_identities_pkey` | `CREATE UNIQUE INDEX auth_identities_pkey ON public.auth_identities USING btree (id)` |
| `auth_identities_proof_id_key` | `CREATE UNIQUE INDEX auth_identities_proof_id_key ON public.auth_identities USING btree (proof_id)` |
| `auth_identities_user_id_index` | `CREATE INDEX auth_identities_user_id_index ON public.auth_identities USING btree (user_id)` |
| `auth_identities_user_id_provider_key` | `CREATE UNIQUE INDEX auth_identities_user_id_provider_key ON public.auth_identities USING btree (user_id, provider)` |

## cardio_activity_catalog

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `id` | `uuid` | YES | — |
| `category` | `text` | YES | — |
| `name` | `text` | YES | — |
| `kind` | `text` | YES | — |
| `active` | `boolean` | YES | `true` |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `cardio_activity_catalog_category_check` | `CHECK ((category = ANY (ARRAY['RUNNING'::text, 'WALKING'::text, 'CYCLING'::text])))` |
| `cardio_activity_catalog_kind_check` | `CHECK ((kind = ANY (ARRAY['TREADMILL'::text, 'BIKE'::text, 'OUTDOOR'::text, 'STAIRS'::text, 'OTHER'::text])))` |
| `cardio_activity_catalog_pkey` | `PRIMARY KEY (id)` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `cardio_activity_catalog_pkey` | `CREATE UNIQUE INDEX cardio_activity_catalog_pkey ON public.cardio_activity_catalog USING btree (id)` |

## cardio_results

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `id` | `uuid` | YES | — |
| `session_id` | `uuid` | YES | — |
| `session_activity_id` | `uuid` | NO | — |
| `kind` | `text` | YES | `'CARDIO'::text` |
| `status` | `text` | YES | — |
| `started_at` | `timestamp with time zone` | NO | — |
| `occurred_at` | `timestamp with time zone` | YES | — |
| `timer_ms` | `bigint` | NO | — |
| `active_ms` | `bigint` | NO | — |
| `corrected` | `boolean` | NO | — |
| `distance` | `numeric(20,6)` | NO | — |
| `average_bpm` | `integer` | NO | — |
| `deleted_at` | `timestamp with time zone` | NO | — |
| `measurement` | `jsonb` | NO | — |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `cardio_measurement_shape` | `CHECK (((measurement IS NULL) OR ((status = 'COMPLETED'::text) AND (jsonb_typeof(measurement) = 'object'::text) AND (measurement ?& ARRAY['actualSpeedKmh'::text, 'distanceSource'::text]) AND ((measurement - ARRAY['actualSpeedKmh'::text, 'distanceSource'::text, 'actualInclinePercent'::text]) = '{}'::jsonb) AND CASE     WHEN ((measurement -> 'actualSpeedKmh'::text) = 'null'::jsonb) THEN true     WHEN ((jsonb_typeof((measurement -> 'actualSpeedKmh'::text)) = 'string'::text) AND ((measurement ->> 'actualSpeedKmh'::text) ~ '^(0\|[1-9][0-9]{0,2})([.][0-9]{0,5}[1-9])?$'::text)) THEN (((measurement ->> 'actualSpeedKmh'::text))::numeric <= (100)::numeric)     ELSE false END AND CASE     WHEN ((measurement ->> 'actualInclinePercent'::text) IS NULL) THEN true     WHEN ((jsonb_typeof((measurement -> 'actualInclinePercent'::text)) = 'string'::text) AND ((measurement ->> 'actualInclinePercent'::text) ~ '^(0\|[1-9][0-9]?)([.][0-9]{0,5}[1-9])?$'::text)) THEN (((measurement ->> 'actualInclinePercent'::text))::numeric <= (50)::numeric)     ELSE false END AND (((measurement ->> 'distanceSource'::text) IS NULL) OR (((measurement ->> 'distanceSource'::text) = ANY (ARRAY['MANUAL'::text, 'CALCULATED'::text])) AND (distance IS NOT NULL))))))` |
| `cardio_result_live_placement` | `CHECK (((deleted_at IS NOT NULL) OR (session_activity_id IS NOT NULL)))` |
| `cardio_result_session` | `FOREIGN KEY (session_id) REFERENCES workout_sessions(id)` |
| `cardio_results_active_ms_check` | `CHECK (((active_ms >= 1) AND (active_ms <= 86400000)))` |
| `cardio_results_average_bpm_check` | `CHECK (((average_bpm >= 20) AND (average_bpm <= 300)))` |
| `cardio_results_bpm_limit` | `CHECK (((average_bpm >= 20) AND (average_bpm <= 250)))` |
| `cardio_results_check` | `CHECK (((started_at IS NULL) OR (occurred_at >= started_at)))` |
| `cardio_results_completion_check` | `CHECK ((((status = 'COMPLETED'::text) AND (started_at IS NOT NULL) AND (timer_ms IS NOT NULL) AND (active_ms IS NOT NULL) AND (corrected IS NOT NULL) AND ((active_ms % (1000)::bigint) = 0) AND (corrected OR ((timer_ms <= 86400000) AND (active_ms = (((timer_ms + 500) / 1000) * 1000))))) OR ((status = 'SKIPPED'::text) AND (timer_ms IS NULL) AND (active_ms IS NULL) AND (corrected IS NULL) AND (distance IS NULL) AND (average_bpm IS NULL))))` |
| `cardio_results_distance_check` | `CHECK ( CASE     WHEN ((measurement ->> 'distanceSource'::text) = 'CALCULATED'::text) THEN (((measurement ->> 'actualSpeedKmh'::text) IS NOT NULL) AND (distance IS NOT NULL) AND ((distance >= (0)::numeric) AND (distance <= (500)::numeric)) AND (distance = round(((((measurement ->> 'actualSpeedKmh'::text))::numeric * (active_ms)::numeric) / (3600000)::numeric), 6)))     ELSE ((distance IS NULL) OR ((distance >= 0.001) AND (distance <= (500)::numeric))) END)` |
| `cardio_results_kind_check` | `CHECK ((kind = 'CARDIO'::text))` |
| `cardio_results_pkey` | `PRIMARY KEY (id)` |
| `cardio_results_session_id_session_activity_id_kind_fkey` | `FOREIGN KEY (session_id, session_activity_id, kind) REFERENCES session_exercises(session_id, id, kind)` |
| `cardio_results_status_check` | `CHECK ((status = ANY (ARRAY['COMPLETED'::text, 'SKIPPED'::text])))` |
| `cardio_results_timer_ms_check` | `CHECK (((timer_ms >= 0) AND (timer_ms <= '9007199254740991'::bigint)))` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `cardio_results_active_activity` | `CREATE UNIQUE INDEX cardio_results_active_activity ON public.cardio_results USING btree (session_activity_id) WHERE (deleted_at IS NULL)` |
| `cardio_results_pkey` | `CREATE UNIQUE INDEX cardio_results_pkey ON public.cardio_results USING btree (id)` |
| `cardio_results_session` | `CREATE INDEX cardio_results_session ON public.cardio_results USING btree (session_id)` |

## daily_training_assessments

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `user_id` | `uuid` | YES | — |
| `data_generation` | `bigint` | YES | — |
| `workout_date` | `date` | YES | — |
| `first_session_id` | `uuid` | NO | — |
| `first_missed_at` | `timestamp with time zone` | NO | — |
| `missed_schedule_version` | `bigint` | NO | — |
| `missed_routine_id` | `uuid` | NO | — |
| `missed_plan_version` | `bigint` | NO | — |
| `state` | `text` | YES | `'UNKNOWN'::text` |
| `revision` | `bigint` | YES | `0` |
| `needs_recheck` | `boolean` | YES | `true` |
| `next_check_at` | `timestamp with time zone` | NO | — |
| `reviewed_at` | `timestamp with time zone` | NO | — |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `daily_training_assessments_check` | `CHECK (((first_missed_at IS NULL) OR ((missed_schedule_version IS NOT NULL) AND (missed_routine_id IS NOT NULL))))` |
| `daily_training_assessments_pkey` | `PRIMARY KEY (user_id, data_generation, workout_date)` |
| `daily_training_assessments_revision_check` | `CHECK ((revision >= 0))` |
| `daily_training_assessments_state_check` | `CHECK ((state = ANY (ARRAY['UNKNOWN'::text, 'PENDING_ACTIVE'::text, 'PERFORMED'::text, 'MISSED'::text, 'EMPTY'::text])))` |
| `daily_training_assessments_user_id_data_generation_first_s_fkey` | `FOREIGN KEY (user_id, data_generation, first_session_id) REFERENCES workout_sessions(user_id, data_generation, id)` |
| `daily_training_assessments_user_id_data_generation_fkey` | `FOREIGN KEY (user_id, data_generation) REFERENCES users(id, data_generation)` |
| `daily_training_assessments_user_id_data_generation_missed__fkey` | `FOREIGN KEY (user_id, data_generation, missed_schedule_version) REFERENCES weekly_schedule_versions(user_id, data_generation, version)` |
| `daily_training_assessments_user_id_data_generation_missed_fkey1` | `FOREIGN KEY (user_id, data_generation, missed_routine_id) REFERENCES routines(user_id, data_generation, id)` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `daily_training_assessments_pkey` | `CREATE UNIQUE INDEX daily_training_assessments_pkey ON public.daily_training_assessments USING btree (user_id, data_generation, workout_date)` |
| `daily_training_recheck` | `CREATE INDEX daily_training_recheck ON public.daily_training_assessments USING btree (user_id, data_generation, workout_date) WHERE needs_recheck` |

## deload_analysis_versions

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `user_id` | `uuid` | YES | — |
| `data_generation` | `bigint` | YES | — |
| `version` | `bigint` | YES | — |
| `enabled` | `boolean` | YES | — |
| `epoch` | `bigint` | YES | — |
| `recorded_at` | `timestamp with time zone` | YES | — |
| `epoch_started_at` | `timestamp with time zone` | YES | — |
| `time_zone` | `text` | NO | — |
| `reason` | `text` | YES | — |
| `completed_period_id` | `uuid` | NO | — |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `deload_analysis_completed_period_fk` | `FOREIGN KEY (user_id, data_generation, completed_period_id) REFERENCES deload_periods(user_id, data_generation, id)` |
| `deload_analysis_completion_origin` | `CHECK (((reason = 'DELOAD_COMPLETED'::text) = (completed_period_id IS NOT NULL)))` |
| `deload_analysis_one_epoch_per_period` | `UNIQUE (completed_period_id)` |
| `deload_analysis_versions_check` | `CHECK (((epoch >= 0) AND (epoch <= version)))` |
| `deload_analysis_versions_check1` | `CHECK ((isfinite(epoch_started_at) AND (epoch_started_at <= recorded_at)))` |
| `deload_analysis_versions_pkey` | `PRIMARY KEY (user_id, data_generation, version)` |
| `deload_analysis_versions_reason_check` | `CHECK ((reason = ANY (ARRAY['INITIAL'::text, 'ADOPTED_INITIAL'::text, 'TIME_ZONE_SET'::text, 'DISABLED'::text, 'ENABLED'::text, 'DELOAD_COMPLETED'::text])))` |
| `deload_analysis_versions_recorded_at_check` | `CHECK (isfinite(recorded_at))` |
| `deload_analysis_versions_time_zone_check` | `CHECK (deload_time_zone_valid(time_zone))` |
| `deload_analysis_versions_user_id_data_generation_epoch_fkey` | `FOREIGN KEY (user_id, data_generation, epoch) REFERENCES deload_analysis_versions(user_id, data_generation, version)` |
| `deload_analysis_versions_user_id_data_generation_fkey` | `FOREIGN KEY (user_id, data_generation) REFERENCES users(id, data_generation)` |
| `deload_analysis_versions_version_check` | `CHECK ((version >= 0))` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `deload_analysis_one_epoch_per_period` | `CREATE UNIQUE INDEX deload_analysis_one_epoch_per_period ON public.deload_analysis_versions USING btree (completed_period_id)` |
| `deload_analysis_versions_pkey` | `CREATE UNIQUE INDEX deload_analysis_versions_pkey ON public.deload_analysis_versions USING btree (user_id, data_generation, version)` |

## deload_periods

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `id` | `uuid` | YES | — |
| `user_id` | `uuid` | YES | — |
| `data_generation` | `bigint` | YES | — |
| `request_id` | `uuid` | YES | — |
| `request_hash` | `text` | YES | — |
| `source_hash` | `text` | YES | — |
| `started_at` | `timestamp with time zone` | YES | — |
| `start_date` | `date` | YES | — |
| `time_zone` | `text` | YES | — |
| `recommended_end_date` | `date` | NO | `(start_date + 6)` (생성식) |
| `maximum_end_date` | `date` | NO | `(start_date + 9)` (생성식) |
| `status` | `text` | YES | — |
| `version` | `bigint` | YES | — |
| `method` | `text` | YES | — |
| `split` | `text` | YES | — |
| `source_snapshot` | `jsonb` | YES | — |
| `closed_at` | `timestamp with time zone` | NO | — |
| `closed_date` | `date` | NO | — |
| `updated_at` | `timestamp with time zone` | YES | — |
| `current_method` | `text` | YES | — |
| `current_split` | `text` | YES | — |
| `last_change_id` | `uuid` | NO | — |
| `last_change_hash` | `text` | NO | — |
| `end_reason` | `text` | NO | — |
| `end_request_id` | `uuid` | NO | — |
| `completion_notice_request_id` | `uuid` | NO | — |
| `returned_to_general` | `boolean` | YES | `false` |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `deload_current_method_split` | `CHECK ((((((((((current_method = 'KEEP'::text) AND (current_split = 'ORIGINAL'::text)) OR ((current_method = 'THREE'::text) AND (current_split = 'PPL'::text))) OR ((current_method = 'THREE'::text) AND (current_split = 'EQUAL'::text))) OR ((current_method = 'TWO'::text) AND (current_split = 'FRONT_BACK'::text))) OR ((current_method = 'TWO'::text) AND (current_split = 'UPPER_LOWER'::text))) OR ((current_method = 'TWO'::text) AND (current_split = 'EQUAL'::text))) OR ((current_method = 'FREE'::text) AND (current_split = 'FREE'::text))) OR ((current_method = 'REST'::text) AND (current_split = 'REST'::text))))` |
| `deload_initial_method_split` | `CHECK ((((((((((method = 'KEEP'::text) AND (split = 'ORIGINAL'::text)) OR ((method = 'THREE'::text) AND (split = 'PPL'::text))) OR ((method = 'THREE'::text) AND (split = 'EQUAL'::text))) OR ((method = 'TWO'::text) AND (split = 'FRONT_BACK'::text))) OR ((method = 'TWO'::text) AND (split = 'UPPER_LOWER'::text))) OR ((method = 'TWO'::text) AND (split = 'EQUAL'::text))) OR ((method = 'FREE'::text) AND (split = 'FREE'::text))) OR ((method = 'REST'::text) AND (split = 'REST'::text))))` |
| `deload_manual_return_requires_completion` | `CHECK (((NOT returned_to_general) OR ((status = 'COMPLETED'::text) AND (NOT (end_reason IS DISTINCT FROM 'MANUAL_COMPLETION'::text)))))` |
| `deload_period_end_metadata` | `CHECK ((((end_reason IS NULL) AND (end_request_id IS NULL)) OR ((end_reason IS NOT NULL) AND (((status = 'COMPLETED'::text) AND (end_reason = 'MANUAL_COMPLETION'::text) AND (end_request_id IS NOT NULL)) OR ((status = 'COMPLETED'::text) AND (end_reason = 'AUTOMATIC_COMPLETION'::text) AND (closed_date = maximum_end_date)) OR ((status = 'CANCELLED'::text) AND (end_reason = 'USER_CANCELLED'::text) AND (end_request_id IS NOT NULL))))))` |
| `deload_period_end_request` | `UNIQUE (user_id, data_generation, end_request_id)` |
| `deload_periods_check` | `CHECK (((start_date = ((started_at AT TIME ZONE time_zone))::date) AND (started_at <= updated_at)))` |
| `deload_periods_check2` | `CHECK ((((status = 'ACTIVE'::text) AND (closed_at IS NULL) AND (closed_date IS NULL)) OR ((status <> 'ACTIVE'::text) AND (closed_at IS NOT NULL) AND isfinite(closed_at) AND (closed_at >= started_at) AND (closed_at <= updated_at) AND (closed_date IS NOT NULL) AND isfinite(closed_date) AND ((closed_date >= start_date) AND (closed_date <= maximum_end_date)) AND (closed_date = ((closed_at AT TIME ZONE time_zone))::date))))` |
| `deload_periods_check3` | `CHECK (((last_change_id IS NULL) = (last_change_hash IS NULL)))` |
| `deload_periods_last_change_hash_check` | `CHECK (((last_change_hash IS NULL) OR (last_change_hash ~ '^[0-9a-f]{64}$'::text)))` |
| `deload_periods_pkey` | `PRIMARY KEY (id)` |
| `deload_periods_request_hash_check` | `CHECK ((request_hash ~ '^[0-9a-f]{64}$'::text))` |
| `deload_periods_source_hash_check` | `CHECK ((source_hash ~ '^[0-9a-f]{64}$'::text))` |
| `deload_periods_source_snapshot_check` | `CHECK ((jsonb_typeof(source_snapshot) = 'object'::text))` |
| `deload_periods_start_date_check` | `CHECK (isfinite(start_date))` |
| `deload_periods_started_at_check` | `CHECK (isfinite(started_at))` |
| `deload_periods_status_check` | `CHECK ((status = ANY (ARRAY['ACTIVE'::text, 'COMPLETED'::text, 'CANCELLED'::text])))` |
| `deload_periods_time_zone_check` | `CHECK (deload_time_zone_valid(time_zone))` |
| `deload_periods_updated_at_check` | `CHECK (isfinite(updated_at))` |
| `deload_periods_user_id_data_generation_fkey` | `FOREIGN KEY (user_id, data_generation) REFERENCES users(id, data_generation)` |
| `deload_periods_user_id_data_generation_id_key` | `UNIQUE (user_id, data_generation, id)` |
| `deload_periods_user_id_data_generation_request_id_key` | `UNIQUE (user_id, data_generation, request_id)` |
| `deload_periods_version_check` | `CHECK ((version >= 0))` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `deload_one_active_period` | `CREATE UNIQUE INDEX deload_one_active_period ON public.deload_periods USING btree (user_id, data_generation) WHERE (status = 'ACTIVE'::text)` |
| `deload_period_end_request` | `CREATE UNIQUE INDEX deload_period_end_request ON public.deload_periods USING btree (user_id, data_generation, end_request_id)` |
| `deload_periods_pkey` | `CREATE UNIQUE INDEX deload_periods_pkey ON public.deload_periods USING btree (id)` |
| `deload_periods_user_id_data_generation_id_key` | `CREATE UNIQUE INDEX deload_periods_user_id_data_generation_id_key ON public.deload_periods USING btree (user_id, data_generation, id)` |
| `deload_periods_user_id_data_generation_request_id_key` | `CREATE UNIQUE INDEX deload_periods_user_id_data_generation_request_id_key ON public.deload_periods USING btree (user_id, data_generation, request_id)` |

## deload_policies

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `user_id` | `uuid` | YES | — |
| `data_generation` | `bigint` | YES | — |
| `version` | `bigint` | YES | — |
| `target_weeks` | `integer` | YES | — |
| `weight_percent` | `integer` | YES | — |
| `cardio_time_percent` | `integer` | YES | — |
| `cardio_speed_percent` | `integer` | YES | — |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `deload_policies_cardio_speed_percent_check` | `CHECK ((((cardio_speed_percent >= 50) AND (cardio_speed_percent <= 95)) AND ((cardio_speed_percent % 5) = 0)))` |
| `deload_policies_cardio_time_percent_check` | `CHECK ((((cardio_time_percent >= 25) AND (cardio_time_percent <= 75)) AND ((cardio_time_percent % 5) = 0)))` |
| `deload_policies_pkey` | `PRIMARY KEY (user_id, data_generation)` |
| `deload_policies_target_weeks_check` | `CHECK (((target_weeks >= 4) AND (target_weeks <= 12)))` |
| `deload_policies_user_id_data_generation_fkey` | `FOREIGN KEY (user_id, data_generation) REFERENCES users(id, data_generation) ON DELETE CASCADE` |
| `deload_policies_version_check` | `CHECK ((version > 0))` |
| `deload_policies_weight_percent_check` | `CHECK ((((weight_percent >= 50) AND (weight_percent <= 95)) AND ((weight_percent % 5) = 0)))` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `deload_policies_pkey` | `CREATE UNIQUE INDEX deload_policies_pkey ON public.deload_policies USING btree (user_id, data_generation)` |

## deload_routines

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `id` | `uuid` | YES | — |
| `user_id` | `uuid` | YES | — |
| `data_generation` | `bigint` | YES | — |
| `content` | `jsonb` | YES | — |
| `retained` | `boolean` | YES | — |
| `version` | `bigint` | YES | `0` |
| `created_at` | `timestamp with time zone` | YES | — |
| `updated_at` | `timestamp with time zone` | YES | — |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `deload_routines_check` | `CHECK ((isfinite(updated_at) AND (updated_at >= created_at)))` |
| `deload_routines_content_check` | `CHECK ((jsonb_typeof(content) = 'object'::text))` |
| `deload_routines_created_at_check` | `CHECK (isfinite(created_at))` |
| `deload_routines_pkey` | `PRIMARY KEY (id)` |
| `deload_routines_user_id_data_generation_fkey` | `FOREIGN KEY (user_id, data_generation) REFERENCES users(id, data_generation)` |
| `deload_routines_user_id_data_generation_id_key` | `UNIQUE (user_id, data_generation, id)` |
| `deload_routines_version_check` | `CHECK ((version >= 0))` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `deload_routines_pkey` | `CREATE UNIQUE INDEX deload_routines_pkey ON public.deload_routines USING btree (id)` |
| `deload_routines_user_id_data_generation_id_key` | `CREATE UNIQUE INDEX deload_routines_user_id_data_generation_id_key ON public.deload_routines USING btree (user_id, data_generation, id)` |

## deload_temporary_plans

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `id` | `uuid` | YES | — |
| `user_id` | `uuid` | YES | — |
| `data_generation` | `bigint` | YES | — |
| `period_id` | `uuid` | YES | — |
| `position` | `integer` | YES | — |
| `planned_date` | `date` | YES | — |
| `version` | `bigint` | YES | `0` |
| `initial_plan` | `jsonb` | YES | — |
| `current_plan` | `jsonb` | YES | — |
| `deleted_at` | `timestamp with time zone` | NO | — |
| `live_date` | `date` | NO | ` CASE     WHEN (deleted_at IS NULL) THEN planned_date     ELSE NULL::date END` (생성식) |
| `routine_id` | `uuid` | NO | — |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `deload_assignment_routine_scope` | `FOREIGN KEY (user_id, data_generation, routine_id) REFERENCES deload_routines(user_id, data_generation, id) ON DELETE SET NULL (routine_id)` |
| `deload_live_date` | `UNIQUE (period_id, live_date) DEFERRABLE INITIALLY DEFERRED` |
| `deload_temporary_plans_current_plan_check` | `CHECK ((jsonb_typeof(current_plan) = 'object'::text))` |
| `deload_temporary_plans_deleted_at_check` | `CHECK (((deleted_at IS NULL) OR isfinite(deleted_at)))` |
| `deload_temporary_plans_initial_plan_check` | `CHECK ((jsonb_typeof(initial_plan) = 'object'::text))` |
| `deload_temporary_plans_pkey` | `PRIMARY KEY (id)` |
| `deload_temporary_plans_planned_date_check` | `CHECK (isfinite(planned_date))` |
| `deload_temporary_plans_position_check` | `CHECK ((("position" >= 0) AND ("position" <= 9)))` |
| `deload_temporary_plans_user_id_data_generation_period_id_fkey` | `FOREIGN KEY (user_id, data_generation, period_id) REFERENCES deload_periods(user_id, data_generation, id)` |
| `deload_temporary_plans_user_id_data_generation_period_id_id_key` | `UNIQUE (user_id, data_generation, period_id, id)` |
| `deload_temporary_plans_version_check` | `CHECK ((version >= 0))` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `deload_assignment_routine` | `CREATE INDEX deload_assignment_routine ON public.deload_temporary_plans USING btree (routine_id) WHERE (routine_id IS NOT NULL)` |
| `deload_live_date` | `CREATE UNIQUE INDEX deload_live_date ON public.deload_temporary_plans USING btree (period_id, live_date)` |
| `deload_live_position` | `CREATE UNIQUE INDEX deload_live_position ON public.deload_temporary_plans USING btree (period_id, "position") WHERE (deleted_at IS NULL)` |
| `deload_temporary_plans_pkey` | `CREATE UNIQUE INDEX deload_temporary_plans_pkey ON public.deload_temporary_plans USING btree (id)` |
| `deload_temporary_plans_user_id_data_generation_period_id_id_key` | `CREATE UNIQUE INDEX deload_temporary_plans_user_id_data_generation_period_id_id_key ON public.deload_temporary_plans USING btree (user_id, data_generation, period_id, id)` |

## deload_weekly_assessments

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `user_id` | `uuid` | YES | — |
| `data_generation` | `bigint` | YES | — |
| `epoch` | `bigint` | YES | — |
| `week_start` | `date` | YES | — |
| `status` | `text` | YES | — |
| `e_numerator` | `numeric` | NO | — |
| `e_denominator` | `numeric` | NO | — |
| `n` | `integer` | NO | — |
| `operation` | `text` | NO | — |
| `contribution_numerator` | `numeric` | NO | — |
| `contribution_denominator` | `numeric` | NO | — |
| `rule_version` | `integer` | YES | — |
| `revision` | `bigint` | YES | — |
| `input_revision` | `text` | YES | — |
| `needs_recheck` | `boolean` | YES | `false` |
| `confirmed_at` | `timestamp with time zone` | NO | — |
| `updated_at` | `timestamp with time zone` | YES | — |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `deload_weekly_assessments_check` | `CHECK ((((status = 'PENDING'::text) AND (e_numerator IS NULL) AND (e_denominator IS NULL) AND (n IS NULL) AND (operation IS NULL) AND (contribution_numerator IS NULL) AND (contribution_denominator IS NULL) AND (confirmed_at IS NULL)) OR ((status = 'CONFIRMED'::text) AND (e_numerator IS NOT NULL) AND (e_denominator IS NOT NULL) AND (n IS NOT NULL) AND (operation IS NOT NULL) AND (contribution_numerator IS NOT NULL) AND (contribution_denominator IS NOT NULL) AND (confirmed_at IS NOT NULL) AND isfinite(confirmed_at) AND (confirmed_at <= updated_at) AND (e_numerator <= ((n)::numeric * e_denominator)) AND (((operation = 'RESET'::text) AND (e_numerator <= e_denominator) AND (contribution_numerator = (0)::numeric)) OR ((operation = 'ADD'::text) AND (e_numerator > e_denominator) AND (n > 0) AND (contribution_numerator <= contribution_denominator) AND (((contribution_numerator * e_denominator) * (n)::numeric) = (e_numerator * contribution_denominator))))) OR ((status = 'EXCLUDED'::text) AND (e_numerator IS NULL) AND (e_denominator IS NULL) AND (n IS NULL) AND (operation IS NULL) AND (contribution_numerator IS NULL) AND (contribution_denominator IS NULL) AND (confirmed_at IS NOT NULL) AND isfinite(confirmed_at) AND (confirmed_at <= updated_at))))` |
| `deload_weekly_assessments_contribution_denominator_check` | `CHECK (((contribution_denominator > (0)::numeric) AND (scale(contribution_denominator) = 0) AND ((contribution_denominator)::text <> ALL (ARRAY['NaN'::text, 'Infinity'::text, '-Infinity'::text]))))` |
| `deload_weekly_assessments_contribution_numerator_check` | `CHECK (((contribution_numerator >= (0)::numeric) AND (scale(contribution_numerator) = 0) AND ((contribution_numerator)::text <> ALL (ARRAY['NaN'::text, 'Infinity'::text, '-Infinity'::text]))))` |
| `deload_weekly_assessments_e_denominator_check` | `CHECK (((e_denominator > (0)::numeric) AND (scale(e_denominator) = 0) AND ((e_denominator)::text <> ALL (ARRAY['NaN'::text, 'Infinity'::text, '-Infinity'::text]))))` |
| `deload_weekly_assessments_e_numerator_check` | `CHECK (((e_numerator >= (0)::numeric) AND (scale(e_numerator) = 0) AND ((e_numerator)::text <> ALL (ARRAY['NaN'::text, 'Infinity'::text, '-Infinity'::text]))))` |
| `deload_weekly_assessments_input_revision_check` | `CHECK ((input_revision !~ '^[[:space:]]*$'::text))` |
| `deload_weekly_assessments_n_check` | `CHECK (((n >= 0) AND (n <= 7)))` |
| `deload_weekly_assessments_operation_check` | `CHECK ((operation = ANY (ARRAY['RESET'::text, 'ADD'::text])))` |
| `deload_weekly_assessments_pkey` | `PRIMARY KEY (user_id, data_generation, epoch, week_start)` |
| `deload_weekly_assessments_revision_check` | `CHECK ((revision >= 0))` |
| `deload_weekly_assessments_rule_version_check` | `CHECK ((rule_version > 0))` |
| `deload_weekly_assessments_status_check` | `CHECK ((status = ANY (ARRAY['PENDING'::text, 'CONFIRMED'::text, 'EXCLUDED'::text])))` |
| `deload_weekly_assessments_updated_at_check` | `CHECK (isfinite(updated_at))` |
| `deload_weekly_assessments_user_id_data_generation_epoch_fkey` | `FOREIGN KEY (user_id, data_generation, epoch) REFERENCES deload_analysis_versions(user_id, data_generation, version)` |
| `deload_weekly_assessments_week_start_check` | `CHECK ((isfinite(week_start) AND (EXTRACT(isodow FROM week_start) = (1)::numeric)))` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `deload_weekly_assessments_pkey` | `CREATE UNIQUE INDEX deload_weekly_assessments_pkey ON public.deload_weekly_assessments USING btree (user_id, data_generation, epoch, week_start)` |
| `deload_weekly_recheck` | `CREATE INDEX deload_weekly_recheck ON public.deload_weekly_assessments USING btree (user_id, data_generation, epoch, week_start) WHERE needs_recheck` |

## email_key_configuration

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `singleton` | `boolean` | YES | `true` |
| `key_check` | `bytea` | YES | — |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `email_key_configuration_pkey` | `PRIMARY KEY (singleton)` |
| `email_key_configuration_singleton_check` | `CHECK (singleton)` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `email_key_configuration_pkey` | `CREATE UNIQUE INDEX email_key_configuration_pkey ON public.email_key_configuration USING btree (singleton)` |

## email_otp_challenges

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `id` | `uuid` | YES | — |
| `email_key` | `character(64)` | YES | — |
| `purpose` | `text` | YES | — |
| `binding_hash` | `character(64)` | YES | — |
| `verifier` | `bytea` | YES | — |
| `failed_attempts` | `integer` | YES | `0` |
| `state` | `text` | YES | — |
| `issued_at` | `timestamp with time zone` | YES | — |
| `expires_at` | `timestamp with time zone` | YES | — |
| `accepted_at` | `timestamp with time zone` | NO | — |
| `consumed_at` | `timestamp with time zone` | NO | — |
| `reauth_user_id` | `uuid` | NO | — |
| `reauth_identity_id` | `uuid` | NO | — |
| `reauth_contact_id` | `uuid` | NO | — |
| `retired_reauth_identity_id` | `uuid` | NO | — |
| `login_generation` | `bigint` | YES | `0` |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `email_otp_challenges_check` | `CHECK ((expires_at > issued_at))` |
| `email_otp_challenges_check1` | `CHECK (((state = 'CONSUMED'::text) = (consumed_at IS NOT NULL)))` |
| `email_otp_challenges_check2` | `CHECK (((state <> 'ACTIVE'::text) OR (accepted_at IS NOT NULL)))` |
| `email_otp_challenges_email_key_purpose_fkey` | `FOREIGN KEY (email_key, purpose) REFERENCES email_otp_limits(email_key, purpose)` |
| `email_otp_challenges_email_key_purpose_id_key` | `UNIQUE (email_key, purpose, id)` |
| `email_otp_challenges_failed_attempts_check` | `CHECK (((failed_attempts >= 0) AND (failed_attempts <= 5)))` |
| `email_otp_challenges_login_generation_check` | `CHECK ((login_generation >= 0))` |
| `email_otp_challenges_pkey` | `PRIMARY KEY (id)` |
| `email_otp_challenges_purpose_check` | `CHECK ((purpose = ANY (ARRAY['LOGIN'::text, 'REAUTH'::text, 'CONTACT_ENROLL'::text, 'CONTACT_CHANGE'::text])))` |
| `email_otp_challenges_reauth_user_id_reauth_contact_id_fkey` | `FOREIGN KEY (reauth_user_id, reauth_contact_id) REFERENCES auth_identities(user_id, id)` |
| `email_otp_challenges_state_check` | `CHECK ((state = ANY (ARRAY['PENDING'::text, 'ACTIVE'::text, 'FAILED'::text, 'REVOKED'::text, 'CONSUMED'::text])))` |
| `email_otp_challenges_verifier_check` | `CHECK ((octet_length(verifier) = 32))` |
| `email_otp_reauth_binding_check` | `CHECK ((((purpose = 'LOGIN'::text) AND (reauth_user_id IS NULL) AND (reauth_identity_id IS NULL) AND (reauth_contact_id IS NULL) AND (retired_reauth_identity_id IS NULL)) OR ((purpose = 'REAUTH'::text) AND (reauth_user_id IS NOT NULL) AND (((reauth_identity_id IS NOT NULL) AND (reauth_contact_id IS NULL) AND (retired_reauth_identity_id IS NULL)) OR ((reauth_identity_id IS NULL) AND (reauth_contact_id IS NOT NULL) AND (retired_reauth_identity_id IS NULL)) OR ((reauth_identity_id IS NULL) AND (reauth_contact_id IS NULL) AND (retired_reauth_identity_id IS NOT NULL)))) OR ((purpose = 'CONTACT_ENROLL'::text) AND (reauth_user_id IS NOT NULL) AND (reauth_contact_id IS NULL) AND (((reauth_identity_id IS NOT NULL) AND (retired_reauth_identity_id IS NULL)) OR ((reauth_identity_id IS NULL) AND (retired_reauth_identity_id IS NOT NULL)))) OR ((purpose = 'CONTACT_CHANGE'::text) AND (reauth_user_id IS NOT NULL) AND (reauth_contact_id IS NOT NULL) AND (reauth_identity_id IS NULL) AND (retired_reauth_identity_id IS NULL))))` |
| `email_otp_reauth_identity_fk` | `FOREIGN KEY (reauth_user_id, reauth_identity_id) REFERENCES auth_identities(user_id, id)` |
| `email_otp_reauth_user_fk` | `FOREIGN KEY (reauth_user_id) REFERENCES users(id)` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `email_otp_challenges_email_key_purpose_id_key` | `CREATE UNIQUE INDEX email_otp_challenges_email_key_purpose_id_key ON public.email_otp_challenges USING btree (email_key, purpose, id)` |
| `email_otp_challenges_expiry_index` | `CREATE INDEX email_otp_challenges_expiry_index ON public.email_otp_challenges USING btree (expires_at)` |
| `email_otp_challenges_owner_index` | `CREATE INDEX email_otp_challenges_owner_index ON public.email_otp_challenges USING btree (reauth_user_id) WHERE (reauth_user_id IS NOT NULL)` |
| `email_otp_challenges_pkey` | `CREATE UNIQUE INDEX email_otp_challenges_pkey ON public.email_otp_challenges USING btree (id)` |

## email_otp_limits

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `email_key` | `character(64)` | YES | — |
| `purpose` | `text` | YES | — |
| `active_challenge_id` | `uuid` | NO | — |
| `last_issued_at` | `timestamp with time zone` | NO | — |
| `failed_attempts` | `integer` | YES | `0` |
| `failure_window_end` | `timestamp with time zone` | YES | — |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `email_otp_active_challenge_fk` | `FOREIGN KEY (email_key, purpose, active_challenge_id) REFERENCES email_otp_challenges(email_key, purpose, id)` |
| `email_otp_limits_failed_attempts_check` | `CHECK (((failed_attempts >= 0) AND (failed_attempts <= 5)))` |
| `email_otp_limits_pkey` | `PRIMARY KEY (email_key, purpose)` |
| `email_otp_limits_purpose_check` | `CHECK ((purpose = ANY (ARRAY['LOGIN'::text, 'REAUTH'::text, 'CONTACT_ENROLL'::text, 'CONTACT_CHANGE'::text])))` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `email_otp_limits_pkey` | `CREATE UNIQUE INDEX email_otp_limits_pkey ON public.email_otp_limits USING btree (email_key, purpose)` |

## email_otp_login_claims

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `binding_hash` | `character(64)` | YES | — |
| `challenge_id` | `uuid` | YES | — |
| `claimed_at` | `timestamp with time zone` | YES | — |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `email_otp_login_claims_challenge_id_fkey` | `FOREIGN KEY (challenge_id) REFERENCES email_otp_challenges(id)` |
| `email_otp_login_claims_challenge_id_key` | `UNIQUE (challenge_id)` |
| `email_otp_login_claims_pkey` | `PRIMARY KEY (binding_hash)` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `email_otp_login_claims_challenge_id_key` | `CREATE UNIQUE INDEX email_otp_login_claims_challenge_id_key ON public.email_otp_login_claims USING btree (challenge_id)` |
| `email_otp_login_claims_pkey` | `CREATE UNIQUE INDEX email_otp_login_claims_pkey ON public.email_otp_login_claims USING btree (binding_hash)` |

## email_otp_rate_limits

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `bucket_key` | `character(64)` | YES | — |
| `purpose` | `text` | YES | — |
| `window_started_at` | `timestamp with time zone` | YES | — |
| `hits` | `integer` | YES | — |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `email_otp_rate_limits_hits_check` | `CHECK ((hits >= 0))` |
| `email_otp_rate_limits_pkey` | `PRIMARY KEY (bucket_key, purpose)` |
| `email_otp_rate_limits_purpose_check` | `CHECK ((purpose = ANY (ARRAY['LOGIN'::text, 'REAUTH'::text, 'CONTACT_ENROLL'::text, 'CONTACT_CHANGE'::text])))` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `email_otp_rate_limits_pkey` | `CREATE UNIQUE INDEX email_otp_rate_limits_pkey ON public.email_otp_rate_limits USING btree (bucket_key, purpose)` |

## exercise_alias

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `standard_exercise_id` | `uuid` | YES | — |
| `alias` | `text` | YES | — |
| `normalized_alias` | `text` | YES | — |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `exercise_alias_alias_check` | `CHECK ((alias !~ '^[[:space:]]*$'::text))` |
| `exercise_alias_normalized_alias_check` | `CHECK ((normalized_alias !~ '^[[:space:]]*$'::text))` |
| `exercise_alias_pkey` | `PRIMARY KEY (standard_exercise_id, normalized_alias)` |
| `exercise_alias_standard_exercise_id_fkey` | `FOREIGN KEY (standard_exercise_id) REFERENCES standard_exercise(id)` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `exercise_alias_pkey` | `CREATE UNIQUE INDEX exercise_alias_pkey ON public.exercise_alias USING btree (standard_exercise_id, normalized_alias)` |

## exercise_combination_memo_writers

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `memo_id` | `uuid` | YES | — |
| `writer_id` | `uuid` | YES | — |
| `last_revision` | `bigint` | YES | — |
| `body_hash` | `bytea` | YES | — |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `exercise_combination_memo_writers_body_hash_check` | `CHECK ((octet_length(body_hash) = 32))` |
| `exercise_combination_memo_writers_last_revision_check` | `CHECK ((last_revision > 0))` |
| `exercise_combination_memo_writers_memo_id_fkey` | `FOREIGN KEY (memo_id) REFERENCES exercise_combination_memos(id) ON DELETE CASCADE` |
| `exercise_combination_memo_writers_pkey` | `PRIMARY KEY (memo_id, writer_id)` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `exercise_combination_memo_writers_pkey` | `CREATE UNIQUE INDEX exercise_combination_memo_writers_pkey ON public.exercise_combination_memo_writers USING btree (memo_id, writer_id)` |

## exercise_combination_memos

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `id` | `uuid` | YES | `gen_random_uuid()` |
| `user_id` | `uuid` | YES | — |
| `data_generation` | `bigint` | YES | — |
| `exercise_id` | `uuid` | YES | — |
| `manufacturer_id` | `uuid` | NO | — |
| `load_type` | `text` | NO | — |
| `text` | `text` | NO | — |
| `version` | `bigint` | YES | `0` |
| `updated_at` | `timestamp with time zone` | NO | — |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `exercise_combination_memos_check` | `CHECK ((((version = 0) AND (text IS NULL) AND (updated_at IS NULL)) OR ((version > 0) AND (updated_at IS NOT NULL))))` |
| `exercise_combination_memos_exercise_id_fkey` | `FOREIGN KEY (exercise_id) REFERENCES standard_exercise(id)` |
| `exercise_combination_memos_load_type_check` | `CHECK ((load_type = ANY (ARRAY['PLATE'::text, 'STACK'::text, 'DUMBBELL'::text, 'BODYWEIGHT'::text])))` |
| `exercise_combination_memos_manufacturer_id_fkey` | `FOREIGN KEY (manufacturer_id) REFERENCES manufacturer(id)` |
| `exercise_combination_memos_pkey` | `PRIMARY KEY (id)` |
| `exercise_combination_memos_text_check` | `CHECK (((char_length(text) >= 1) AND (char_length(text) <= 500)))` |
| `exercise_combination_memos_user_id_data_generation_exercise_key` | `UNIQUE NULLS NOT DISTINCT (user_id, data_generation, exercise_id, manufacturer_id, load_type)` |
| `exercise_combination_memos_user_id_data_generation_fkey` | `FOREIGN KEY (user_id, data_generation) REFERENCES users(id, data_generation)` |
| `exercise_combination_memos_version_check` | `CHECK ((version >= 0))` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `exercise_combination_memos_pkey` | `CREATE UNIQUE INDEX exercise_combination_memos_pkey ON public.exercise_combination_memos USING btree (id)` |
| `exercise_combination_memos_user_id_data_generation_exercise_key` | `CREATE UNIQUE INDEX exercise_combination_memos_user_id_data_generation_exercise_key ON public.exercise_combination_memos USING btree (user_id, data_generation, exercise_id, manufacturer_id, load_type) NULLS NOT DISTINCT` |

## exercise_db_v1_candidate

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `source_exercise_id` | `text` | YES | — |
| `source_file_sha256` | `text` | YES | — |
| `source_position` | `integer` | YES | — |
| `original` | `jsonb` | YES | — |
| `findings` | `jsonb` | YES | — |
| `review_draft` | `jsonb` | NO | — |
| `draft_version` | `bigint` | YES | `0` |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `exercise_db_v1_candidate_check` | `CHECK (((jsonb_typeof(original) = 'object'::text) AND (original ? 'exerciseId'::text) AND ((original ->> 'exerciseId'::text) IS NOT NULL) AND ((original ->> 'exerciseId'::text) = source_exercise_id)))` |
| `exercise_db_v1_candidate_draft_version_check` | `CHECK ((draft_version >= 0))` |
| `exercise_db_v1_candidate_findings_check` | `CHECK ((jsonb_typeof(findings) = 'object'::text))` |
| `exercise_db_v1_candidate_pkey` | `PRIMARY KEY (source_exercise_id)` |
| `exercise_db_v1_candidate_review_draft_check` | `CHECK ((jsonb_typeof(review_draft) = 'object'::text))` |
| `exercise_db_v1_candidate_source_exercise_id_check` | `CHECK ((source_exercise_id ~ '^[A-Za-z0-9]{7}$'::text))` |
| `exercise_db_v1_candidate_source_file_sha256_check` | `CHECK ((source_file_sha256 ~ '^[0-9a-f]{64}$'::text))` |
| `exercise_db_v1_candidate_source_file_sha256_source_position_key` | `UNIQUE (source_file_sha256, source_position)` |
| `exercise_db_v1_candidate_source_position_check` | `CHECK ((source_position > 0))` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `exercise_db_v1_candidate_pkey` | `CREATE UNIQUE INDEX exercise_db_v1_candidate_pkey ON public.exercise_db_v1_candidate USING btree (source_exercise_id)` |
| `exercise_db_v1_candidate_source_file_sha256_source_position_key` | `CREATE UNIQUE INDEX exercise_db_v1_candidate_source_file_sha256_source_position_key ON public.exercise_db_v1_candidate USING btree (source_file_sha256, source_position)` |

## exercise_muscle

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `standard_exercise_id` | `uuid` | YES | — |
| `muscle_id` | `uuid` | YES | — |
| `role` | `text` | YES | — |
| `primary_order` | `integer` | NO | — |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `exercise_muscle_muscle_id_fkey` | `FOREIGN KEY (muscle_id) REFERENCES muscle(id)` |
| `exercise_muscle_pkey` | `PRIMARY KEY (standard_exercise_id, muscle_id)` |
| `exercise_muscle_primary_order_unique` | `UNIQUE (standard_exercise_id, primary_order)` |
| `exercise_muscle_role_check` | `CHECK ((role = ANY (ARRAY['PRIMARY'::text, 'SECONDARY'::text])))` |
| `exercise_muscle_role_order_check` | `CHECK ((((role = 'PRIMARY'::text) AND (primary_order IS NOT NULL) AND (primary_order > 0)) OR ((role = 'SECONDARY'::text) AND (primary_order IS NULL))))` |
| `exercise_muscle_standard_exercise_id_fkey` | `FOREIGN KEY (standard_exercise_id) REFERENCES standard_exercise(id)` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `exercise_muscle_pkey` | `CREATE UNIQUE INDEX exercise_muscle_pkey ON public.exercise_muscle USING btree (standard_exercise_id, muscle_id)` |
| `exercise_muscle_primary_order_unique` | `CREATE UNIQUE INDEX exercise_muscle_primary_order_unique ON public.exercise_muscle USING btree (standard_exercise_id, primary_order)` |

## exercise_source

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `source_system` | `text` | YES | — |
| `source_exercise_id` | `text` | YES | — |
| `standard_exercise_id` | `uuid` | YES | — |
| `original_name` | `text` | YES | — |
| `original_gif_reference` | `text` | NO | — |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `exercise_source_original_gif_reference_check` | `CHECK ((original_gif_reference !~ '^[[:space:]]*$'::text))` |
| `exercise_source_original_name_check` | `CHECK ((original_name !~ '^[[:space:]]*$'::text))` |
| `exercise_source_pkey` | `PRIMARY KEY (source_system, source_exercise_id)` |
| `exercise_source_source_exercise_id_check` | `CHECK ((source_exercise_id !~ '^[[:space:]]*$'::text))` |
| `exercise_source_source_system_check` | `CHECK ((source_system = 'EXERCISEDB_V1'::text))` |
| `exercise_source_standard_exercise_id_fkey` | `FOREIGN KEY (standard_exercise_id) REFERENCES standard_exercise(id)` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `exercise_source_pkey` | `CREATE UNIQUE INDEX exercise_source_pkey ON public.exercise_source USING btree (source_system, source_exercise_id)` |
| `exercise_source_standard_exercise_idx` | `CREATE INDEX exercise_source_standard_exercise_idx ON public.exercise_source USING btree (standard_exercise_id)` |

## exercise_video_access

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `user_id` | `uuid` | YES | — |
| `granted_at` | `timestamp with time zone` | YES | `CURRENT_TIMESTAMP` |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `exercise_video_access_pkey` | `PRIMARY KEY (user_id)` |
| `exercise_video_access_user_id_fkey` | `FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `exercise_video_access_pkey` | `CREATE UNIQUE INDEX exercise_video_access_pkey ON public.exercise_video_access USING btree (user_id)` |

## exercise_video_grant_guard

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `singleton` | `boolean` | YES | — |
| `last_checked_at` | `timestamp with time zone` | YES | `clock_timestamp()` |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `exercise_video_grant_guard_pkey` | `PRIMARY KEY (singleton)` |
| `exercise_video_grant_guard_singleton_check` | `CHECK (singleton)` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `exercise_video_grant_guard_pkey` | `CREATE UNIQUE INDEX exercise_video_grant_guard_pkey ON public.exercise_video_grant_guard USING btree (singleton)` |

## exercise_video_usage

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `user_id` | `uuid` | YES | — |
| `usage_date` | `date` | YES | `'0001-01-01'::date` |
| `daily_attempts` | `integer` | YES | `0` |
| `monthly_attempts` | `integer` | YES | `0` |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `exercise_video_usage_check` | `CHECK ((monthly_attempts >= daily_attempts))` |
| `exercise_video_usage_daily_attempts_check` | `CHECK ((daily_attempts >= 0))` |
| `exercise_video_usage_pkey` | `PRIMARY KEY (user_id)` |
| `exercise_video_usage_user_id_fkey` | `FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `exercise_video_usage_pkey` | `CREATE UNIQUE INDEX exercise_video_usage_pkey ON public.exercise_video_usage USING btree (user_id)` |

## flyway_schema_history

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `installed_rank` | `integer` | YES | — |
| `version` | `character varying(50)` | NO | — |
| `description` | `character varying(200)` | YES | — |
| `type` | `character varying(20)` | YES | — |
| `script` | `character varying(1000)` | YES | — |
| `checksum` | `integer` | NO | — |
| `installed_by` | `character varying(100)` | YES | — |
| `installed_on` | `timestamp without time zone` | YES | `now()` |
| `execution_time` | `integer` | YES | — |
| `success` | `boolean` | YES | — |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `flyway_schema_history_pk` | `PRIMARY KEY (installed_rank)` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `flyway_schema_history_pk` | `CREATE UNIQUE INDEX flyway_schema_history_pk ON public.flyway_schema_history USING btree (installed_rank)` |
| `flyway_schema_history_s_idx` | `CREATE INDEX flyway_schema_history_s_idx ON public.flyway_schema_history USING btree (success)` |

## google_identity_change_versions

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `user_id` | `uuid` | YES | — |
| `version` | `bigint` | YES | — |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `google_identity_change_versions_pkey` | `PRIMARY KEY (user_id)` |
| `google_identity_change_versions_user_id_fkey` | `FOREIGN KEY (user_id) REFERENCES users(id)` |
| `google_identity_change_versions_version_check` | `CHECK ((version >= 0))` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `google_identity_change_versions_pkey` | `CREATE UNIQUE INDEX google_identity_change_versions_pkey ON public.google_identity_change_versions USING btree (user_id)` |

## google_signup_attempts

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `id` | `uuid` | YES | — |
| `session_primary_id` | `character(36)` | YES | — |
| `subject` | `text` | YES | — |
| `device_id` | `uuid` | YES | — |
| `login_generation` | `bigint` | YES | — |
| `terms_version` | `text` | YES | — |
| `privacy_version` | `text` | YES | — |
| `presented_at` | `timestamp with time zone` | YES | — |
| `expires_at` | `timestamp with time zone` | YES | — |
| `email_lookup` | `text` | NO | — |
| `email_ciphertext` | `bytea` | NO | — |
| `owner_id` | `uuid` | NO | — |
| `explicit_link` | `boolean` | YES | — |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `google_signup_attempts_check` | `CHECK (((email_lookup IS NULL) = (email_ciphertext IS NULL)))` |
| `google_signup_attempts_check1` | `CHECK (((NOT explicit_link) OR (owner_id IS NOT NULL)))` |
| `google_signup_attempts_owner_id_fkey` | `FOREIGN KEY (owner_id) REFERENCES users(id) ON DELETE CASCADE` |
| `google_signup_attempts_pkey` | `PRIMARY KEY (id)` |
| `google_signup_attempts_session_primary_id_fkey` | `FOREIGN KEY (session_primary_id) REFERENCES spring_session(primary_id) ON DELETE CASCADE` |
| `google_signup_attempts_session_primary_id_key` | `UNIQUE (session_primary_id)` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `google_signup_attempts_pkey` | `CREATE UNIQUE INDEX google_signup_attempts_pkey ON public.google_signup_attempts USING btree (id)` |
| `google_signup_attempts_session_primary_id_key` | `CREATE UNIQUE INDEX google_signup_attempts_session_primary_id_key ON public.google_signup_attempts USING btree (session_primary_id)` |

## manufacturer

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `id` | `uuid` | YES | — |
| `name` | `text` | YES | — |
| `is_active` | `boolean` | YES | `true` |
| `created_at` | `timestamp with time zone` | YES | `CURRENT_TIMESTAMP` |
| `updated_at` | `timestamp with time zone` | YES | `CURRENT_TIMESTAMP` |
| `origin_region` | `text` | NO | — |
| `english_name` | `text` | NO | — |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `manufacturer_english_name_check` | `CHECK (((english_name <> ''::text) AND (english_name = btrim(english_name))))` |
| `manufacturer_name_check` | `CHECK ((name !~ '^[[:space:]]*$'::text))` |
| `manufacturer_origin_region_check` | `CHECK ((origin_region = ANY (ARRAY['DOMESTIC'::text, 'FOREIGN'::text])))` |
| `manufacturer_pkey` | `PRIMARY KEY (id)` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `manufacturer_pkey` | `CREATE UNIQUE INDEX manufacturer_pkey ON public.manufacturer USING btree (id)` |

## muscle

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `id` | `uuid` | YES | — |
| `group_code` | `text` | YES | — |
| `name` | `text` | YES | — |
| `is_active` | `boolean` | YES | `true` |
| `default_ppl_split` | `text` | NO | — |
| `default_front_back_split` | `text` | NO | — |
| `baseline_min` | `smallint` | NO | — |
| `baseline_max` | `smallint` | NO | — |
| `focus_min` | `smallint` | NO | — |
| `focus_max` | `smallint` | NO | — |
| `guide_grade` | `text` | NO | — |
| `guide_source` | `text` | NO | — |
| `display_order` | `smallint` | NO | — |
| `recommendation_basis` | `text` | YES | `'MISSING'::text` |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `muscle_default_front_back_split_check` | `CHECK ((default_front_back_split = ANY (ARRAY['FRONT'::text, 'BACK'::text])))` |
| `muscle_default_ppl_split_check` | `CHECK ((default_ppl_split = ANY (ARRAY['PUSH'::text, 'PULL'::text, 'LEGS'::text])))` |
| `muscle_display_order_check` | `CHECK ((display_order > 0))` |
| `muscle_display_order_key` | `UNIQUE (display_order)` |
| `muscle_group_code_check` | `CHECK ((group_code = ANY (ARRAY['CHEST'::text, 'BACK'::text, 'SHOULDERS'::text, 'ARMS'::text, 'LEGS'::text, 'CORE'::text])))` |
| `muscle_name_check` | `CHECK ((name !~ '^[[:space:]]*$'::text))` |
| `muscle_pkey` | `PRIMARY KEY (id)` |
| `muscle_recommendation_check` | `CHECK (( CASE recommendation_basis     WHEN 'SOURCE'::text THEN COALESCE((guide_grade = ANY (ARRAY['A'::text, 'B'::text, 'C'::text])), false)     WHEN 'PRODUCT'::text THEN (guide_grade IS NULL)     WHEN 'EXCLUDED'::text THEN (guide_grade IS NULL)     WHEN 'MISSING'::text THEN (guide_grade IS NULL)     ELSE false END AND (((recommendation_basis <> 'MISSING'::text) AND (guide_source IS NOT NULL) AND (length(btrim(guide_source)) > 0)) OR ((recommendation_basis = 'MISSING'::text) AND (guide_source IS NULL))) AND (((recommendation_basis = ANY (ARRAY['SOURCE'::text, 'PRODUCT'::text])) AND (baseline_min IS NOT NULL) AND (baseline_max IS NOT NULL) AND (focus_min IS NOT NULL) AND (focus_max IS NOT NULL) AND (baseline_min > 0) AND (baseline_max >= baseline_min) AND (focus_min >= baseline_min) AND (focus_max >= baseline_max) AND (focus_max >= focus_min)) OR ((recommendation_basis = ANY (ARRAY['EXCLUDED'::text, 'MISSING'::text])) AND (baseline_min IS NULL) AND (baseline_max IS NULL) AND (focus_min IS NULL) AND (focus_max IS NULL)))))` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `muscle_display_order_key` | `CREATE UNIQUE INDEX muscle_display_order_key ON public.muscle USING btree (display_order)` |
| `muscle_pkey` | `CREATE UNIQUE INDEX muscle_pkey ON public.muscle USING btree (id)` |

## notices

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `id` | `uuid` | YES | `gen_random_uuid()` |
| `notice_key` | `text` | YES | — |
| `title` | `text` | YES | — |
| `body` | `text` | YES | — |
| `type` | `text` | YES | — |
| `importance` | `text` | YES | `'NORMAL'::text` |
| `status` | `text` | YES | `'DRAFT'::text` |
| `revision` | `integer` | YES | `1` |
| `published_at` | `timestamp with time zone` | NO | — |
| `updated_at` | `timestamp with time zone` | YES | `clock_timestamp()` |
| `effective_on` | `date` | NO | — |
| `terms_version` | `text` | NO | — |
| `privacy_version` | `text` | NO | — |
| `ever_published` | `boolean` | YES | `false` |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `notices_body_check` | `CHECK (((char_length(btrim(body)) >= 1) AND (char_length(btrim(body)) <= 30000)))` |
| `notices_check` | `CHECK (((status = 'PUBLISHED'::text) = (published_at IS NOT NULL)))` |
| `notices_importance_check` | `CHECK ((importance = ANY (ARRAY['NORMAL'::text, 'IMPORTANT'::text])))` |
| `notices_notice_key_check` | `CHECK ((notice_key ~ '^[a-z0-9][a-z0-9-]{0,79}$'::text))` |
| `notices_notice_key_key` | `UNIQUE (notice_key)` |
| `notices_pkey` | `PRIMARY KEY (id)` |
| `notices_privacy_version_check` | `CHECK (((privacy_version ~ '^[0-9]+[.][0-9]+$'::text) AND (char_length(privacy_version) <= 20)))` |
| `notices_revision_check` | `CHECK ((revision > 0))` |
| `notices_status_check` | `CHECK ((status = ANY (ARRAY['DRAFT'::text, 'PUBLISHED'::text])))` |
| `notices_terms_version_check` | `CHECK (((terms_version ~ '^[0-9]+[.][0-9]+$'::text) AND (char_length(terms_version) <= 20)))` |
| `notices_title_check` | `CHECK (((char_length(btrim(title)) >= 1) AND (char_length(btrim(title)) <= 200)))` |
| `notices_type_check` | `CHECK ((type = ANY (ARRAY['GENERAL'::text, 'UPDATE'::text, 'POLICY'::text, 'GUIDE'::text])))` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `notices_notice_key_key` | `CREATE UNIQUE INDEX notices_notice_key_key ON public.notices USING btree (notice_key)` |
| `notices_pkey` | `CREATE UNIQUE INDEX notices_pkey ON public.notices USING btree (id)` |
| `notices_published_order` | `CREATE INDEX notices_published_order ON public.notices USING btree (published_at DESC, id DESC) WHERE (status = 'PUBLISHED'::text)` |

## performed_sets

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `id` | `uuid` | YES | — |
| `session_id` | `uuid` | YES | — |
| `session_exercise_id` | `uuid` | NO | — |
| `kind` | `text` | YES | `'WEIGHT'::text` |
| `ordinal` | `integer` | YES | — |
| `weight` | `numeric(20,6)` | YES | — |
| `reps` | `integer` | YES | — |
| `completed_at` | `timestamp with time zone` | YES | — |
| `context_kind` | `text` | YES | — |
| `approval_request_id` | `uuid` | NO | — |
| `approval_state_at_recording` | `text` | YES | — |
| `approved_weight_at_recording` | `numeric(20,6)` | NO | — |
| `deleted_at` | `timestamp with time zone` | NO | — |
| `manufacturer_id` | `uuid` | NO | — |
| `load_type` | `text` | NO | — |
| `bodyweight_load` | `jsonb` | NO | — |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `performed_set_input_limits_check` | `CHECK (((reps <= 999) AND (weight <= (1000)::numeric) AND ((approved_weight_at_recording IS NULL) OR (approved_weight_at_recording <= (1000)::numeric))))` |
| `performed_set_live_placement` | `CHECK (((deleted_at IS NOT NULL) OR (session_exercise_id IS NOT NULL)))` |
| `performed_set_session` | `FOREIGN KEY (session_id) REFERENCES workout_sessions(id)` |
| `performed_sets_approval_state_at_recording_check` | `CHECK ((approval_state_at_recording = ANY (ARRAY['INITIAL_APPROVED'::text, 'APPLIED'::text, 'PENDING'::text, 'NOT_APPLIED'::text, 'TODAY_ONLY'::text, 'UNVERIFIED'::text])))` |
| `performed_sets_approved_weight_at_recording_check` | `CHECK (((approved_weight_at_recording >= (0)::numeric) AND (approved_weight_at_recording < ('100000000000000'::bigint)::numeric)))` |
| `performed_sets_bodyweight_load_check` | `CHECK ( CASE     WHEN (load_type IS DISTINCT FROM 'BODYWEIGHT'::text) THEN (bodyweight_load IS NULL)     WHEN ((jsonb_typeof(bodyweight_load) = 'object'::text) AND ((bodyweight_load - 'additionalWeightKg'::text) = '{}'::jsonb) AND (jsonb_typeof((bodyweight_load -> 'additionalWeightKg'::text)) = 'string'::text) AND ((bodyweight_load ->> 'additionalWeightKg'::text) ~ '^(0\|[1-9][0-9]{0,3})(\.[0-9]{0,5}[1-9])?$'::text)) THEN (((bodyweight_load ->> 'additionalWeightKg'::text))::numeric <= (1000)::numeric)     ELSE false END)` |
| `performed_sets_check` | `CHECK (((context_kind = 'APPROVAL_REQUEST'::text) = (approval_request_id IS NOT NULL)))` |
| `performed_sets_check1` | `CHECK ((((context_kind = 'INITIAL_APPROVED'::text) AND (approval_state_at_recording = 'INITIAL_APPROVED'::text) AND (approved_weight_at_recording IS NOT NULL)) OR ((context_kind = 'TODAY_ONLY'::text) AND (approval_state_at_recording = 'TODAY_ONLY'::text) AND (approved_weight_at_recording IS NULL)) OR ((context_kind = 'UNVERIFIED'::text) AND (approval_state_at_recording = 'UNVERIFIED'::text) AND (approved_weight_at_recording IS NULL)) OR ((context_kind = 'APPROVAL_REQUEST'::text) AND (approval_state_at_recording = ANY (ARRAY['APPLIED'::text, 'PENDING'::text, 'NOT_APPLIED'::text])) AND ((approval_state_at_recording = 'APPLIED'::text) = (approved_weight_at_recording IS NOT NULL)))))` |
| `performed_sets_context_kind_check` | `CHECK ((context_kind = ANY (ARRAY['INITIAL_APPROVED'::text, 'APPROVAL_REQUEST'::text, 'TODAY_ONLY'::text, 'UNVERIFIED'::text])))` |
| `performed_sets_kind_check` | `CHECK ((kind = 'WEIGHT'::text))` |
| `performed_sets_load_type_check` | `CHECK (((load_type IS NULL) OR (load_type = ANY (ARRAY['PLATE'::text, 'STACK'::text, 'DUMBBELL'::text, 'BODYWEIGHT'::text]))))` |
| `performed_sets_manufacturer_id_fkey` | `FOREIGN KEY (manufacturer_id) REFERENCES manufacturer(id)` |
| `performed_sets_ordinal_check` | `CHECK ((ordinal > 0))` |
| `performed_sets_pkey` | `PRIMARY KEY (id)` |
| `performed_sets_reps_check` | `CHECK ((reps > 0))` |
| `performed_sets_session_id_session_exercise_id_approval_req_fkey` | `FOREIGN KEY (session_id, session_exercise_id, approval_request_id) REFERENCES session_weight_approval_requests(session_id, session_exercise_id, id)` |
| `performed_sets_session_id_session_exercise_id_kind_fkey` | `FOREIGN KEY (session_id, session_exercise_id, kind) REFERENCES session_exercises(session_id, id, kind)` |
| `performed_sets_weight_check` | `CHECK (((weight >= (0)::numeric) AND (weight < ('100000000000000'::bigint)::numeric)))` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `performed_sets_active_ordinal` | `CREATE UNIQUE INDEX performed_sets_active_ordinal ON public.performed_sets USING btree (session_exercise_id, ordinal) WHERE (deleted_at IS NULL)` |
| `performed_sets_pkey` | `CREATE UNIQUE INDEX performed_sets_pkey ON public.performed_sets USING btree (id)` |
| `performed_sets_recent_weight` | `CREATE INDEX performed_sets_recent_weight ON public.performed_sets USING btree (session_id, manufacturer_id, load_type, completed_at DESC, ordinal DESC, id) WHERE ((kind = 'WEIGHT'::text) AND (deleted_at IS NULL))` |
| `performed_sets_session` | `CREATE INDEX performed_sets_session ON public.performed_sets USING btree (session_id)` |

## progress_change_events

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `id` | `uuid` | YES | — |
| `user_id` | `uuid` | YES | — |
| `data_generation` | `bigint` | YES | — |
| `routine_id` | `uuid` | YES | — |
| `placement_id` | `uuid` | YES | — |
| `routine_name` | `text` | YES | — |
| `exercise_name` | `text` | YES | — |
| `previous_weight` | `numeric(20,6)` | YES | — |
| `next_weight` | `numeric(20,6)` | YES | — |
| `occurred_at` | `timestamp with time zone` | YES | — |
| `recorded_at` | `timestamp with time zone` | YES | — |
| `source` | `text` | YES | — |
| `session_id` | `uuid` | NO | — |
| `session_exercise_id` | `uuid` | NO | — |
| `approval_request_id` | `uuid` | NO | — |
| `approval_order` | `bigint` | NO | `nextval('progress_change_approval_order'::regclass)` |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `progress_change_events_approval_request_id_key` | `UNIQUE (approval_request_id)` |
| `progress_change_events_check` | `CHECK ((previous_weight <> next_weight))` |
| `progress_change_events_next_weight_check` | `CHECK (((next_weight >= (0)::numeric) AND (next_weight < ('100000000000000'::bigint)::numeric)))` |
| `progress_change_events_pkey` | `PRIMARY KEY (id)` |
| `progress_change_events_previous_weight_check` | `CHECK (((previous_weight >= (0)::numeric) AND (previous_weight < ('100000000000000'::bigint)::numeric)))` |
| `progress_change_events_session_id_session_exercise_id_appr_fkey` | `FOREIGN KEY (session_id, session_exercise_id, approval_request_id) REFERENCES session_weight_approval_requests(session_id, session_exercise_id, id)` |
| `progress_change_events_user_id_data_generation_routine_id__fkey` | `FOREIGN KEY (user_id, data_generation, routine_id, placement_id) REFERENCES routine_weight_placements(user_id, data_generation, routine_id, id)` |
| `progress_change_input_limits_check` | `CHECK (((previous_weight <= (1000)::numeric) AND (next_weight <= (1000)::numeric)))` |
| `progress_change_session_scope` | `CHECK ((((session_id IS NULL) AND (session_exercise_id IS NULL) AND (approval_request_id IS NULL) AND (source = ANY (ARRAY['ROUTINE_EDITOR'::text, 'WORKOUT'::text]))) OR ((source = 'WORKOUT'::text) AND (session_id IS NOT NULL) AND (session_exercise_id IS NOT NULL) AND (approval_request_id IS NOT NULL))))` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `progress_change_events_approval_request_id_key` | `CREATE UNIQUE INDEX progress_change_events_approval_request_id_key ON public.progress_change_events USING btree (approval_request_id)` |
| `progress_change_events_pkey` | `CREATE UNIQUE INDEX progress_change_events_pkey ON public.progress_change_events USING btree (id)` |
| `progress_change_events_session` | `CREATE INDEX progress_change_events_session ON public.progress_change_events USING btree (session_id) WHERE (session_id IS NOT NULL)` |
| `progress_change_latest_approval` | `CREATE INDEX progress_change_latest_approval ON public.progress_change_events USING btree (user_id, data_generation, routine_id, placement_id, approval_order DESC NULLS LAST, recorded_at DESC, id DESC)` |

## public_demo_baseline

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `user_id` | `uuid` | YES | — |
| `baseline_date` | `date` | YES | — |
| `seeded_generation` | `bigint` | YES | — |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `public_demo_baseline_baseline_date_check` | `CHECK (isfinite(baseline_date))` |
| `public_demo_baseline_pkey` | `PRIMARY KEY (user_id)` |
| `public_demo_baseline_seeded_generation_check` | `CHECK ((seeded_generation >= 0))` |
| `public_demo_baseline_user_id_check` | `CHECK ((user_id = '19ba717d-5187-4386-bdaa-89945b66be68'::uuid))` |
| `public_demo_baseline_user_id_fkey` | `FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `public_demo_baseline_pkey` | `CREATE UNIQUE INDEX public_demo_baseline_pkey ON public.public_demo_baseline USING btree (user_id)` |

## record_change_events

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `id` | `uuid` | YES | — |
| `session_id` | `uuid` | YES | — |
| `record_kind` | `text` | YES | — |
| `record_id` | `uuid` | YES | — |
| `change_kind` | `text` | YES | — |
| `before_value` | `jsonb` | NO | — |
| `after_value` | `jsonb` | NO | — |
| `recorded_at` | `timestamp with time zone` | YES | — |
| `change_context` | `jsonb` | NO | — |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `record_change_events_change_context_check` | `CHECK (((change_context IS NULL) OR ((jsonb_typeof(change_context) = 'object'::text) AND COALESCE(((change_context -> 'schemaVersion'::text) = '1'::jsonb), false))))` |
| `record_change_events_change_kind_check` | `CHECK ((change_kind = ANY (ARRAY['CORRECTED'::text, 'DELETED'::text, 'RECOVERED'::text])))` |
| `record_change_events_check` | `CHECK ((((change_kind = 'RECOVERED'::text) AND (record_kind = ANY (ARRAY['SET'::text, 'CARDIO'::text])) AND (before_value IS NULL) AND (after_value IS NOT NULL) AND (change_context IS NOT NULL)) OR ((change_kind <> 'RECOVERED'::text) AND (before_value IS NOT NULL))))` |
| `record_change_events_pkey` | `PRIMARY KEY (id)` |
| `record_change_events_record_kind_check` | `CHECK ((record_kind = ANY (ARRAY['SET'::text, 'CARDIO'::text, 'SESSION'::text])))` |
| `record_change_events_session_id_fkey` | `FOREIGN KEY (session_id) REFERENCES workout_sessions(id)` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `record_change_events_pkey` | `CREATE UNIQUE INDEX record_change_events_pkey ON public.record_change_events USING btree (id)` |
| `record_change_events_session_time` | `CREATE INDEX record_change_events_session_time ON public.record_change_events USING btree (session_id, recorded_at, id)` |
| `record_change_set_history` | `CREATE INDEX record_change_set_history ON public.record_change_events USING btree (session_id, record_id, recorded_at, id) WHERE ((record_kind = 'SET'::text) AND (change_kind = 'CORRECTED'::text) AND (change_context IS NOT NULL))` |

## recovery_binding

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `singleton` | `boolean` | YES | `true` |
| `token` | `uuid` | NO | — |
| `restored` | `boolean` | YES | `false` |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `recovery_binding_pkey` | `PRIMARY KEY (singleton)` |
| `recovery_binding_singleton_check` | `CHECK (singleton)` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `recovery_binding_pkey` | `CREATE UNIQUE INDEX recovery_binding_pkey ON public.recovery_binding USING btree (singleton)` |

## recovery_receipts

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `event_id` | `uuid` | YES | — |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `recovery_receipts_pkey` | `PRIMARY KEY (event_id)` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `recovery_receipts_pkey` | `CREATE UNIQUE INDEX recovery_receipts_pkey ON public.recovery_receipts USING btree (event_id)` |

## routine_cardio_placements

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `id` | `uuid` | YES | — |
| `user_id` | `uuid` | YES | — |
| `data_generation` | `bigint` | YES | — |
| `routine_id` | `uuid` | YES | — |
| `position` | `integer` | YES | — |
| `kind` | `text` | YES | — |
| `name` | `text` | YES | — |
| `target_seconds` | `integer` | YES | — |
| `target_distance` | `numeric(20,6)` | NO | — |
| `intensity_mode` | `text` | NO | — |
| `intensity_value` | `numeric(20,6)` | NO | — |
| `incline` | `numeric(20,6)` | NO | — |
| `resistance` | `numeric(20,6)` | NO | — |
| `created_at` | `timestamp with time zone` | YES | — |
| `updated_at` | `timestamp with time zone` | YES | — |
| `deleted_at` | `timestamp with time zone` | NO | — |
| `activity_id` | `uuid` | NO | — |
| `standard_exercise_id` | `uuid` | NO | — |
| `heart_rate_min_bpm` | `integer` | NO | — |
| `heart_rate_max_bpm` | `integer` | NO | — |
| `cadence_min` | `integer` | NO | — |
| `cadence_max` | `integer` | NO | — |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `routine_cardio_cadence_range` | `CHECK ((((kind = ANY (ARRAY['TREADMILL'::text, 'OUTDOOR'::text, 'BIKE'::text])) OR ((cadence_min IS NULL) AND (cadence_max IS NULL))) AND ((cadence_min IS NULL) OR ((cadence_min >= 1) AND (cadence_min <= 300))) AND ((cadence_max IS NULL) OR ((cadence_max >= 1) AND (cadence_max <= 300))) AND ((cadence_min IS NULL) OR (cadence_max IS NULL) OR (cadence_min <= cadence_max))))` |
| `routine_cardio_heart_rate_range` | `CHECK ((((heart_rate_min_bpm IS NULL) OR ((heart_rate_min_bpm >= 1) AND (heart_rate_min_bpm <= 250))) AND ((heart_rate_max_bpm IS NULL) OR ((heart_rate_max_bpm >= 1) AND (heart_rate_max_bpm <= 250))) AND ((heart_rate_min_bpm IS NULL) OR (heart_rate_max_bpm IS NULL) OR (heart_rate_min_bpm <= heart_rate_max_bpm))))` |
| `routine_cardio_no_target_heart_rate` | `CHECK (((heart_rate_min_bpm IS NULL) AND (heart_rate_max_bpm IS NULL)))` |
| `routine_cardio_placements_activity_id_fkey` | `FOREIGN KEY (activity_id) REFERENCES cardio_activity_catalog(id)` |
| `routine_cardio_placements_check` | `CHECK ((((intensity_mode IS NULL) AND (intensity_value IS NULL)) OR ((intensity_mode IS NOT NULL) AND (intensity_value IS NOT NULL) AND (((intensity_mode = 'SPEED'::text) AND ((intensity_value >= 0.1) AND (intensity_value <= (100)::numeric))) OR ((intensity_mode = 'PACE'::text) AND ((intensity_value >= 0.1) AND (intensity_value <= (120)::numeric)))))))` |
| `routine_cardio_placements_check1` | `CHECK (((kind = ANY (ARRAY['TREADMILL'::text, 'BIKE'::text, 'OUTDOOR'::text])) OR ((target_distance IS NULL) AND (intensity_mode IS NULL))))` |
| `routine_cardio_placements_check2` | `CHECK (((kind = 'TREADMILL'::text) OR (incline IS NULL)))` |
| `routine_cardio_placements_check3` | `CHECK (((kind = 'BIKE'::text) OR (resistance IS NULL)))` |
| `routine_cardio_placements_check4` | `CHECK (((standard_exercise_id IS NULL) OR (activity_id IS NOT NULL)))` |
| `routine_cardio_placements_incline_check` | `CHECK (((incline >= (0)::numeric) AND (incline <= (50)::numeric)))` |
| `routine_cardio_placements_kind_check` | `CHECK ((kind = ANY (ARRAY['TREADMILL'::text, 'BIKE'::text, 'OUTDOOR'::text, 'STAIRS'::text, 'OTHER'::text])))` |
| `routine_cardio_placements_name_check` | `CHECK (((name !~ '^[[:space:]]*$'::text) AND (char_length(name) <= 100)))` |
| `routine_cardio_placements_pkey` | `PRIMARY KEY (id)` |
| `routine_cardio_placements_position_check` | `CHECK (("position" >= 0))` |
| `routine_cardio_placements_resistance_check` | `CHECK (((resistance >= (1)::numeric) AND (resistance <= (100)::numeric)))` |
| `routine_cardio_placements_standard_exercise_id_fkey` | `FOREIGN KEY (standard_exercise_id) REFERENCES standard_exercise(id)` |
| `routine_cardio_placements_target_distance_check` | `CHECK (((target_distance >= 0.001) AND (target_distance <= (1000)::numeric)))` |
| `routine_cardio_placements_target_seconds_check` | `CHECK (((target_seconds >= 1) AND (target_seconds <= 86400)))` |
| `routine_cardio_placements_user_id_data_generation_routine__fkey` | `FOREIGN KEY (user_id, data_generation, routine_id) REFERENCES routines(user_id, data_generation, id)` |
| `routine_cardio_target_limits` | `CHECK ((((target_distance IS NULL) OR (target_distance <= (500)::numeric)) AND ((intensity_mode IS DISTINCT FROM 'PACE'::text) OR (intensity_value <= (60)::numeric)) AND ((resistance IS NULL) OR (activity_id IS DISTINCT FROM 'ca000000-0000-4000-8000-000000000008'::uuid))))` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `routine_cardio_active_position` | `CREATE UNIQUE INDEX routine_cardio_active_position ON public.routine_cardio_placements USING btree (routine_id, "position") WHERE (deleted_at IS NULL)` |
| `routine_cardio_placements_pkey` | `CREATE UNIQUE INDEX routine_cardio_placements_pkey ON public.routine_cardio_placements USING btree (id)` |

## routine_plan_history

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `user_id` | `uuid` | YES | — |
| `data_generation` | `bigint` | YES | — |
| `routine_id` | `uuid` | YES | — |
| `routine_version` | `bigint` | YES | — |
| `recorded_at` | `timestamp with time zone` | YES | — |
| `deleted` | `boolean` | YES | — |
| `plan` | `jsonb` | YES | — |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `routine_plan_history_data_generation_check` | `CHECK ((data_generation >= 0))` |
| `routine_plan_history_pkey` | `PRIMARY KEY (routine_id, routine_version)` |
| `routine_plan_history_plan_check` | `CHECK ((jsonb_typeof(plan) = 'object'::text))` |
| `routine_plan_history_routine_version_check` | `CHECK ((routine_version >= 0))` |
| `routine_plan_history_user_id_data_generation_routine_id_fkey` | `FOREIGN KEY (user_id, data_generation, routine_id) REFERENCES routines(user_id, data_generation, id)` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `routine_plan_history_pkey` | `CREATE UNIQUE INDEX routine_plan_history_pkey ON public.routine_plan_history USING btree (routine_id, routine_version)` |
| `routine_plan_history_scope` | `CREATE INDEX routine_plan_history_scope ON public.routine_plan_history USING btree (user_id, data_generation, recorded_at, routine_id, routine_version)` |

## routine_weight_placements

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `id` | `uuid` | YES | — |
| `user_id` | `uuid` | YES | — |
| `data_generation` | `bigint` | YES | — |
| `routine_id` | `uuid` | YES | — |
| `standard_exercise_id` | `uuid` | YES | — |
| `position` | `integer` | YES | — |
| `set_count` | `integer` | YES | — |
| `min_reps` | `integer` | YES | — |
| `max_reps` | `integer` | YES | — |
| `initial_weight` | `numeric(20,6)` | YES | — |
| `approved_weight` | `numeric(20,6)` | YES | — |
| `created_at` | `timestamp with time zone` | YES | — |
| `updated_at` | `timestamp with time zone` | YES | — |
| `deleted_at` | `timestamp with time zone` | NO | — |
| `manufacturer_id` | `uuid` | NO | — |
| `load_type` | `text` | NO | — |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `routine_weight_input_limits_check` | `CHECK (((initial_weight <= (1000)::numeric) AND (approved_weight <= (1000)::numeric) AND (set_count <= 100) AND (min_reps <= 999) AND (max_reps <= 999)))` |
| `routine_weight_placements_approved_weight_check` | `CHECK (((approved_weight >= (0)::numeric) AND (approved_weight < ('100000000000000'::bigint)::numeric)))` |
| `routine_weight_placements_check` | `CHECK ((max_reps >= min_reps))` |
| `routine_weight_placements_initial_weight_check` | `CHECK (((initial_weight >= (0)::numeric) AND (initial_weight < ('100000000000000'::bigint)::numeric)))` |
| `routine_weight_placements_load_type_check` | `CHECK (((load_type IS NULL) OR (load_type = ANY (ARRAY['PLATE'::text, 'STACK'::text, 'DUMBBELL'::text, 'BODYWEIGHT'::text]))))` |
| `routine_weight_placements_manufacturer_id_fkey` | `FOREIGN KEY (manufacturer_id) REFERENCES manufacturer(id)` |
| `routine_weight_placements_min_reps_check` | `CHECK ((min_reps > 0))` |
| `routine_weight_placements_pkey` | `PRIMARY KEY (id)` |
| `routine_weight_placements_position_check` | `CHECK (("position" >= 0))` |
| `routine_weight_placements_set_count_check` | `CHECK ((set_count > 0))` |
| `routine_weight_placements_user_id_data_generation_routine__fkey` | `FOREIGN KEY (user_id, data_generation, routine_id) REFERENCES routines(user_id, data_generation, id)` |
| `routine_weight_placements_user_id_data_generation_routine_i_key` | `UNIQUE (user_id, data_generation, routine_id, id)` |
| `routine_weight_standard_exercise_fk` | `FOREIGN KEY (standard_exercise_id) REFERENCES standard_exercise(id)` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `routine_weight_active_position` | `CREATE UNIQUE INDEX routine_weight_active_position ON public.routine_weight_placements USING btree (routine_id, "position") WHERE (deleted_at IS NULL)` |
| `routine_weight_placements_pkey` | `CREATE UNIQUE INDEX routine_weight_placements_pkey ON public.routine_weight_placements USING btree (id)` |
| `routine_weight_placements_user_id_data_generation_routine_i_key` | `CREATE UNIQUE INDEX routine_weight_placements_user_id_data_generation_routine_i_key ON public.routine_weight_placements USING btree (user_id, data_generation, routine_id, id)` |

## routines

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `id` | `uuid` | YES | — |
| `user_id` | `uuid` | YES | — |
| `data_generation` | `bigint` | YES | — |
| `name` | `text` | YES | — |
| `version` | `bigint` | YES | `0` |
| `created_at` | `timestamp with time zone` | YES | — |
| `updated_at` | `timestamp with time zone` | YES | — |
| `deleted_at` | `timestamp with time zone` | NO | — |
| `tag` | `text` | NO | — |
| `import_request_id` | `uuid` | NO | — |
| `import_request_hash` | `text` | NO | — |
| `import_result` | `jsonb` | NO | — |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `routine_import_metadata_check` | `CHECK ((((import_request_id IS NULL) AND (import_request_hash IS NULL) AND (import_result IS NULL)) OR ((import_request_id IS NOT NULL) AND (import_request_hash IS NOT NULL) AND (import_request_hash ~ '^[0-9a-f]{64}$'::text) AND (import_result IS NOT NULL) AND (jsonb_typeof(import_result) = 'object'::text))))` |
| `routines_data_generation_check` | `CHECK ((data_generation >= 0))` |
| `routines_name_check` | `CHECK ((name !~ '^[[:space:]]*$'::text))` |
| `routines_pkey` | `PRIMARY KEY (id)` |
| `routines_tag_check` | `CHECK ((tag = ANY (ARRAY['PUSH'::text, 'PULL'::text, 'LEGS'::text, 'FRONT'::text, 'BACK'::text, 'FULL'::text, 'UPPER'::text, 'LOWER'::text, 'CARDIO'::text, 'MIXED'::text])))` |
| `routines_user_id_data_generation_fkey` | `FOREIGN KEY (user_id, data_generation) REFERENCES users(id, data_generation)` |
| `routines_user_id_data_generation_id_key` | `UNIQUE (user_id, data_generation, id)` |
| `routines_version_check` | `CHECK ((version >= 0))` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `routines_import_request_unique` | `CREATE UNIQUE INDEX routines_import_request_unique ON public.routines USING btree (user_id, data_generation, import_request_id) WHERE (import_request_id IS NOT NULL)` |
| `routines_pkey` | `CREATE UNIQUE INDEX routines_pkey ON public.routines USING btree (id)` |
| `routines_user_id_data_generation_id_key` | `CREATE UNIQUE INDEX routines_user_id_data_generation_id_key ON public.routines USING btree (user_id, data_generation, id)` |

## session_exercises

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `id` | `uuid` | YES | — |
| `session_id` | `uuid` | YES | — |
| `user_id` | `uuid` | YES | — |
| `data_generation` | `bigint` | YES | — |
| `kind` | `text` | YES | — |
| `standard_exercise_id` | `uuid` | NO | — |
| `name_at_addition` | `text` | NO | — |
| `cardio_activity_id` | `uuid` | NO | — |
| `cardio_kind` | `text` | NO | — |
| `replaces_initial_exercise_id` | `uuid` | NO | — |
| `replacement_classification` | `jsonb` | NO | — |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `session_exercise_standard_exercise_fk` | `FOREIGN KEY (standard_exercise_id) REFERENCES standard_exercise(id)` |
| `session_exercises_cardio_activity_id_fkey` | `FOREIGN KEY (cardio_activity_id) REFERENCES cardio_activity_catalog(id)` |
| `session_exercises_cardio_kind_check` | `CHECK ((cardio_kind = ANY (ARRAY['TREADMILL'::text, 'BIKE'::text, 'OUTDOOR'::text, 'STAIRS'::text, 'OTHER'::text])))` |
| `session_exercises_check` | `CHECK ((((kind = 'WEIGHT'::text) AND (standard_exercise_id IS NOT NULL) AND (cardio_activity_id IS NULL) AND (cardio_kind IS NULL)) OR ((kind = 'CARDIO'::text) AND (((standard_exercise_id IS NULL) AND (cardio_activity_id IS NULL) AND (cardio_kind IS NULL) AND (name_at_addition IS NULL)) OR ((standard_exercise_id IS NOT NULL) AND (cardio_activity_id IS NOT NULL) AND (cardio_kind IS NOT NULL) AND (name_at_addition IS NOT NULL))))))` |
| `session_exercises_kind_check` | `CHECK ((kind = ANY (ARRAY['WEIGHT'::text, 'CARDIO'::text])))` |
| `session_exercises_pkey` | `PRIMARY KEY (id)` |
| `session_exercises_session_id_id_kind_key` | `UNIQUE (session_id, id, kind)` |
| `session_exercises_user_id_data_generation_session_id_fkey` | `FOREIGN KEY (user_id, data_generation, session_id) REFERENCES workout_sessions(user_id, data_generation, id)` |
| `session_replacement_same_session` | `FOREIGN KEY (session_id, replaces_initial_exercise_id, kind) REFERENCES session_exercises(session_id, id, kind)` |
| `session_replacement_weight_evidence` | `CHECK ((((replaces_initial_exercise_id IS NULL) AND (replacement_classification IS NULL)) OR ((kind = 'WEIGHT'::text) AND (replaces_initial_exercise_id IS NOT NULL) AND (replaces_initial_exercise_id <> id) AND (replacement_classification IS NOT NULL) AND (jsonb_typeof(replacement_classification) = 'object'::text))))` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `session_exercises_pkey` | `CREATE UNIQUE INDEX session_exercises_pkey ON public.session_exercises USING btree (id)` |
| `session_exercises_recent_weight` | `CREATE INDEX session_exercises_recent_weight ON public.session_exercises USING btree (user_id, data_generation, session_id, standard_exercise_id, id) WHERE (kind = 'WEIGHT'::text)` |
| `session_exercises_session_id_id_kind_key` | `CREATE UNIQUE INDEX session_exercises_session_id_id_kind_key ON public.session_exercises USING btree (session_id, id, kind)` |

## session_weight_approval_requests

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `id` | `uuid` | YES | — |
| `session_id` | `uuid` | YES | — |
| `session_exercise_id` | `uuid` | YES | — |
| `kind` | `text` | YES | `'WEIGHT'::text` |
| `sequence` | `bigint` | YES | — |
| `previous_request_id` | `uuid` | NO | — |
| `expected_routine_version` | `bigint` | YES | — |
| `previous_weight` | `numeric(20,6)` | YES | — |
| `next_weight` | `numeric(20,6)` | YES | — |
| `occurred_at` | `timestamp with time zone` | YES | — |
| `status` | `text` | YES | — |
| `reason` | `text` | NO | — |
| `routine_version_before` | `bigint` | NO | — |
| `routine_version_after` | `bigint` | NO | — |
| `resolved_at` | `timestamp with time zone` | NO | — |
| `resolved_by_request_id` | `uuid` | NO | — |
| `created_after_closure` | `boolean` | YES | `false` |
| `final_review` | `boolean` | YES | `false` |
| `expected_approval_event_id` | `uuid` | NO | — |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `session_weight_approval_requ_session_id_session_exercise__fkey1` | `FOREIGN KEY (session_id, session_exercise_id, previous_request_id) REFERENCES session_weight_approval_requests(session_id, session_exercise_id, id)` |
| `session_weight_approval_requ_session_id_session_exercise__fkey2` | `FOREIGN KEY (session_id, session_exercise_id, resolved_by_request_id) REFERENCES session_weight_approval_requests(session_id, session_exercise_id, id)` |
| `session_weight_approval_reque_session_id_session_exercise__fkey` | `FOREIGN KEY (session_id, session_exercise_id, kind) REFERENCES session_exercises(session_id, id, kind)` |
| `session_weight_approval_reque_session_id_session_exercise__key1` | `UNIQUE (session_id, session_exercise_id, sequence)` |
| `session_weight_approval_reque_session_id_session_exercise_i_key` | `UNIQUE (session_id, session_exercise_id, id)` |
| `session_weight_approval_request_expected_approval_event_id_fkey` | `FOREIGN KEY (expected_approval_event_id) REFERENCES progress_change_events(id)` |
| `session_weight_approval_requests_check` | `CHECK ((((status = 'APPLIED'::text) AND (reason IS NULL) AND (routine_version_before IS NOT NULL) AND (routine_version_after IS NOT NULL) AND (routine_version_before >= 0) AND (routine_version_after >= routine_version_before) AND (resolved_at IS NULL) AND (resolved_by_request_id IS NULL)) OR ((status = 'PENDING'::text) AND (reason IS NOT NULL) AND (routine_version_before IS NULL) AND (routine_version_after IS NULL) AND (resolved_at IS NULL) AND (resolved_by_request_id IS NULL)) OR ((status = 'NOT_APPLIED'::text) AND (reason IS NOT NULL) AND (reason = ANY (ARRAY['KEPT_CURRENT'::text, 'REAPPROVED'::text])) AND (routine_version_before IS NULL) AND (routine_version_after IS NULL) AND (resolved_at IS NOT NULL) AND ((reason = 'REAPPROVED'::text) = (resolved_by_request_id IS NOT NULL)))))` |
| `session_weight_approval_requests_check1` | `CHECK (((NOT final_review) OR (created_after_closure AND (status = 'APPLIED'::text))))` |
| `session_weight_approval_requests_expected_routine_version_check` | `CHECK ((expected_routine_version >= 0))` |
| `session_weight_approval_requests_kind_check` | `CHECK ((kind = 'WEIGHT'::text))` |
| `session_weight_approval_requests_next_weight_check` | `CHECK (((next_weight >= (0)::numeric) AND (next_weight < ('100000000000000'::bigint)::numeric)))` |
| `session_weight_approval_requests_pkey` | `PRIMARY KEY (id)` |
| `session_weight_approval_requests_previous_weight_check` | `CHECK (((previous_weight >= (0)::numeric) AND (previous_weight < ('100000000000000'::bigint)::numeric)))` |
| `session_weight_approval_requests_sequence_check` | `CHECK ((sequence > 0))` |
| `session_weight_approval_requests_status_check` | `CHECK ((status = ANY (ARRAY['APPLIED'::text, 'PENDING'::text, 'NOT_APPLIED'::text])))` |
| `workout_approval_input_limits_check` | `CHECK (((previous_weight <= (1000)::numeric) AND (next_weight <= (1000)::numeric)))` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `session_one_final_review_approval` | `CREATE UNIQUE INDEX session_one_final_review_approval ON public.session_weight_approval_requests USING btree (session_id, session_exercise_id) WHERE final_review` |
| `session_weight_approval_reque_session_id_session_exercise__key1` | `CREATE UNIQUE INDEX session_weight_approval_reque_session_id_session_exercise__key1 ON public.session_weight_approval_requests USING btree (session_id, session_exercise_id, sequence)` |
| `session_weight_approval_reque_session_id_session_exercise_i_key` | `CREATE UNIQUE INDEX session_weight_approval_reque_session_id_session_exercise_i_key ON public.session_weight_approval_requests USING btree (session_id, session_exercise_id, id)` |
| `session_weight_approval_requests_pkey` | `CREATE UNIQUE INDEX session_weight_approval_requests_pkey ON public.session_weight_approval_requests USING btree (id)` |

## spring_session

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `primary_id` | `character(36)` | YES | — |
| `session_id` | `character(36)` | YES | — |
| `creation_time` | `bigint` | YES | — |
| `last_access_time` | `bigint` | YES | — |
| `max_inactive_interval` | `integer` | YES | — |
| `expiry_time` | `bigint` | YES | — |
| `principal_name` | `character varying(100)` | NO | — |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `spring_session_pk` | `PRIMARY KEY (primary_id)` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `spring_session_ix1` | `CREATE UNIQUE INDEX spring_session_ix1 ON public.spring_session USING btree (session_id)` |
| `spring_session_ix2` | `CREATE INDEX spring_session_ix2 ON public.spring_session USING btree (expiry_time)` |
| `spring_session_ix3` | `CREATE INDEX spring_session_ix3 ON public.spring_session USING btree (principal_name)` |
| `spring_session_pk` | `CREATE UNIQUE INDEX spring_session_pk ON public.spring_session USING btree (primary_id)` |

## spring_session_attributes

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `session_primary_id` | `character(36)` | YES | — |
| `attribute_name` | `character varying(200)` | YES | — |
| `attribute_bytes` | `bytea` | YES | — |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `spring_session_attributes_fk` | `FOREIGN KEY (session_primary_id) REFERENCES spring_session(primary_id) ON DELETE CASCADE` |
| `spring_session_attributes_pk` | `PRIMARY KEY (session_primary_id, attribute_name)` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `spring_session_attributes_pk` | `CREATE UNIQUE INDEX spring_session_attributes_pk ON public.spring_session_attributes USING btree (session_primary_id, attribute_name)` |

## standard_exercise

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `id` | `uuid` | YES | — |
| `name` | `text` | YES | — |
| `is_active` | `boolean` | YES | `true` |
| `created_at` | `timestamp with time zone` | YES | `CURRENT_TIMESTAMP` |
| `updated_at` | `timestamp with time zone` | YES | `CURRENT_TIMESTAMP` |
| `joint_type` | `text` | NO | — |
| `exercise_type` | `text` | YES | `'WEIGHT'::text` |
| `record_method` | `text` | YES | `'SETS_REPS'::text` |
| `ppl_split` | `text` | NO | — |
| `front_back_split` | `text` | NO | — |
| `instructions_ko` | `text` | NO | — |
| `equipment_description` | `text` | NO | — |
| `representative_gif_key` | `text` | NO | — |
| `muscle_targets_reviewed` | `boolean` | YES | `false` |
| `splits_reviewed` | `boolean` | YES | `false` |
| `cardio_activity_id` | `uuid` | NO | — |
| `reviewed_region_code` | `text` | NO | — |
| `load_semantics` | `text` | NO | `'RESISTANCE'::text` |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `standard_exercise_cardio_activity_id_fkey` | `FOREIGN KEY (cardio_activity_id) REFERENCES cardio_activity_catalog(id)` |
| `standard_exercise_check` | `CHECK (((cardio_activity_id IS NULL) OR (record_method = 'CARDIO'::text)))` |
| `standard_exercise_equipment_description_check` | `CHECK ((equipment_description !~ '^[[:space:]]*$'::text))` |
| `standard_exercise_exercise_type_check` | `CHECK ((exercise_type = ANY (ARRAY['WEIGHT'::text, 'CARDIO'::text, 'STATIC_HOLD'::text, 'STRETCH'::text, 'OTHER'::text])))` |
| `standard_exercise_front_back_split_check` | `CHECK ((front_back_split = ANY (ARRAY['FRONT'::text, 'BACK'::text])))` |
| `standard_exercise_instructions_ko_check` | `CHECK ((instructions_ko !~ '^[[:space:]]*$'::text))` |
| `standard_exercise_joint_type_check` | `CHECK (((joint_type IS NULL) OR (joint_type = ANY (ARRAY['COMPOUND'::text, 'ISOLATION'::text, 'OTHER'::text]))))` |
| `standard_exercise_load_semantics_check` | `CHECK ((((record_method = 'SETS_REPS'::text) AND (load_semantics IS NOT NULL) AND (load_semantics = ANY (ARRAY['RESISTANCE'::text, 'ASSISTANCE'::text]))) OR ((record_method <> 'SETS_REPS'::text) AND (load_semantics IS NULL))))` |
| `standard_exercise_name_check` | `CHECK ((name !~ '^[[:space:]]*$'::text))` |
| `standard_exercise_pkey` | `PRIMARY KEY (id)` |
| `standard_exercise_ppl_split_check` | `CHECK ((ppl_split = ANY (ARRAY['PUSH'::text, 'PULL'::text, 'LEGS'::text])))` |
| `standard_exercise_record_method_check` | `CHECK ((record_method = ANY (ARRAY['SETS_REPS'::text, 'CARDIO'::text, 'HOLD_DURATION'::text, 'UNSPECIFIED'::text])))` |
| `standard_exercise_representative_gif_key_check` | `CHECK ((representative_gif_key !~ '^[[:space:]]*$'::text))` |
| `standard_exercise_reviewed_region_check` | `CHECK (((reviewed_region_code IS NULL) OR (splits_reviewed AND (reviewed_region_code = ANY (ARRAY['CHEST'::text, 'BACK'::text, 'SHOULDERS'::text, 'ARMS'::text, 'LEGS'::text, 'CORE'::text])))))` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `standard_exercise_pkey` | `CREATE UNIQUE INDEX standard_exercise_pkey ON public.standard_exercise USING btree (id)` |

## user_manufacturer_preferences

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `user_id` | `uuid` | YES | — |
| `use_all` | `boolean` | YES | — |
| `version` | `bigint` | YES | — |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `user_manufacturer_preferences_pkey` | `PRIMARY KEY (user_id)` |
| `user_manufacturer_preferences_user_id_fkey` | `FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE` |
| `user_manufacturer_preferences_version_check` | `CHECK ((version > 0))` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `user_manufacturer_preferences_pkey` | `CREATE UNIQUE INDEX user_manufacturer_preferences_pkey ON public.user_manufacturer_preferences USING btree (user_id)` |

## user_selected_manufacturers

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `user_id` | `uuid` | YES | — |
| `manufacturer_id` | `uuid` | YES | — |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `user_selected_manufacturers_manufacturer_id_fkey` | `FOREIGN KEY (manufacturer_id) REFERENCES manufacturer(id)` |
| `user_selected_manufacturers_pkey` | `PRIMARY KEY (user_id, manufacturer_id)` |
| `user_selected_manufacturers_user_id_fkey` | `FOREIGN KEY (user_id) REFERENCES user_manufacturer_preferences(user_id) ON DELETE CASCADE` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `user_selected_manufacturers_pkey` | `CREATE UNIQUE INDEX user_selected_manufacturers_pkey ON public.user_selected_manufacturers USING btree (user_id, manufacturer_id)` |

## user_workout_settings

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `user_id` | `uuid` | YES | — |
| `data_generation` | `bigint` | YES | — |
| `created_at` | `timestamp with time zone` | YES | `CURRENT_TIMESTAMP` |
| `updated_at` | `timestamp with time zone` | YES | `CURRENT_TIMESTAMP` |
| `version` | `bigint` | YES | `0` |
| `visual` | `text` | YES | `'FLASH'::text` |
| `top` | `boolean` | YES | `true` |
| `bottom` | `boolean` | YES | `true` |
| `threshold_seconds` | `integer` | YES | `5` |
| `end_sound` | `boolean` | YES | `true` |
| `middle_sound` | `boolean` | YES | `false` |
| `middle_at_seconds` | `integer` | YES | `30` |
| `volume` | `integer` | YES | `70` |
| `rest_intervals` | `jsonb` | YES | `'[{"maxReps": 5, "minReps": 1, "seconds": 210}, {"maxReps": 10, "minReps": 6, "seconds": 180}, {"maxReps": 15, "minReps": 11, "seconds": 120}, {"maxReps": null, "minReps": 16, "seconds": 90}]'::jsonb` |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `user_workout_settings_data_generation_check` | `CHECK ((data_generation >= 0))` |
| `user_workout_settings_middle_at_seconds_check` | `CHECK ((middle_at_seconds = ANY (ARRAY[20, 30, 60])))` |
| `user_workout_settings_owner_generation_fk` | `FOREIGN KEY (user_id, data_generation) REFERENCES users(id, data_generation)` |
| `user_workout_settings_pkey` | `PRIMARY KEY (user_id)` |
| `user_workout_settings_rest_intervals_check` | `CHECK (((jsonb_typeof(rest_intervals) = 'array'::text) AND (rest_intervals <> '[]'::jsonb) AND (NOT jsonb_path_exists(rest_intervals, 'strict $[*]?(@.type() != "object")'::jsonpath, '{}'::jsonb, true)) AND (NOT jsonb_path_exists(rest_intervals, '$[*]?((((!(exists (@."seconds")) \|\| @."seconds".type() != "number") \|\| @."seconds" < 0) \|\| @."seconds" > 3600) \|\| @."seconds".floor() != @."seconds")'::jsonpath))))` |
| `user_workout_settings_threshold_seconds_check` | `CHECK ((threshold_seconds = ANY (ARRAY[3, 5, 10])))` |
| `user_workout_settings_version_check` | `CHECK ((version >= 0))` |
| `user_workout_settings_visual_check` | `CHECK ((visual = ANY (ARRAY['OFF'::text, 'DIM'::text, 'FLASH'::text])))` |
| `user_workout_settings_volume_check` | `CHECK (((volume >= 0) AND (volume <= 100)))` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `user_workout_settings_pkey` | `CREATE UNIQUE INDEX user_workout_settings_pkey ON public.user_workout_settings USING btree (user_id)` |

## users

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `id` | `uuid` | YES | — |
| `data_generation` | `bigint` | YES | `0` |
| `nickname` | `text` | NO | — |
| `created_at` | `timestamp with time zone` | YES | `CURRENT_TIMESTAMP` |
| `updated_at` | `timestamp with time zone` | YES | `CURRENT_TIMESTAMP` |
| `recovery_auth_version` | `uuid` | YES | `gen_random_uuid()` |
| `recovery_auth_locked` | `boolean` | YES | `false` |
| `recovery_reset_generation` | `bigint` | NO | — |
| `admin_role` | `text` | YES | `'USER'::text` |
| `suspended` | `boolean` | YES | `false` |
| `admin_version` | `bigint` | YES | `0` |
| `required_provider` | `text` | NO | `'email'::text` (생성식) |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `active_operator` | `CHECK (((admin_role = 'USER'::text) OR (NOT suspended)))` |
| `reserved_account_admin_protection` | `CHECK (((id <> ALL (ARRAY['3c395d21-a451-47af-88fe-6951aaa4c5d7'::uuid, '19ba717d-5187-4386-bdaa-89945b66be68'::uuid])) OR ((admin_role = 'USER'::text) AND (NOT suspended))))` |
| `users_admin_role_check` | `CHECK ((admin_role = ANY (ARRAY['USER'::text, 'ADMIN'::text, 'SUPER_ADMIN'::text])))` |
| `users_admin_version_check` | `CHECK ((admin_version >= 0))` |
| `users_data_generation_nonnegative` | `CHECK ((data_generation >= 0))` |
| `users_id_generation_unique` | `UNIQUE (id, data_generation)` |
| `users_login_email` | `FOREIGN KEY (id, required_provider) REFERENCES auth_identities(user_id, provider) DEFERRABLE INITIALLY DEFERRED` |
| `users_pkey` | `PRIMARY KEY (id)` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `users_admin_listing` | `CREATE INDEX users_admin_listing ON public.users USING btree (created_at DESC, id)` |
| `users_admin_role` | `CREATE INDEX users_admin_role ON public.users USING btree (admin_role) WHERE (admin_role <> 'USER'::text)` |
| `users_id_generation_unique` | `CREATE UNIQUE INDEX users_id_generation_unique ON public.users USING btree (id, data_generation)` |
| `users_pkey` | `CREATE UNIQUE INDEX users_pkey ON public.users USING btree (id)` |

## weekly_schedule_presets

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `user_id` | `uuid` | YES | — |
| `data_generation` | `bigint` | YES | — |
| `id` | `uuid` | YES | — |
| `display_order` | `smallint` | YES | — |
| `rotation_included` | `boolean` | YES | `false` |
| `preset_version` | `bigint` | YES | `0` |
| `assignments` | `jsonb` | YES | `'[]'::jsonb` |
| `name` | `character varying(100)` | NO | — |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `weekly_schedule_presets_assignments_check` | `CHECK ( CASE     WHEN (jsonb_typeof(assignments) = 'array'::text) THEN (jsonb_array_length(assignments) <= 7)     ELSE false END)` |
| `weekly_schedule_presets_display_order_check` | `CHECK (((display_order >= 1) AND (display_order <= 4)))` |
| `weekly_schedule_presets_name_check` | `CHECK (((name)::text !~ '^[[:space:]]*$'::text))` |
| `weekly_schedule_presets_pkey` | `PRIMARY KEY (user_id, data_generation, id)` |
| `weekly_schedule_presets_preset_version_check` | `CHECK ((preset_version >= 0))` |
| `weekly_schedule_presets_user_id_data_generation_display_ord_key` | `UNIQUE (user_id, data_generation, display_order) DEFERRABLE` |
| `weekly_schedule_presets_user_id_data_generation_fkey` | `FOREIGN KEY (user_id, data_generation) REFERENCES users(id, data_generation)` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `weekly_schedule_presets_pkey` | `CREATE UNIQUE INDEX weekly_schedule_presets_pkey ON public.weekly_schedule_presets USING btree (user_id, data_generation, id)` |
| `weekly_schedule_presets_user_id_data_generation_display_ord_key` | `CREATE UNIQUE INDEX weekly_schedule_presets_user_id_data_generation_display_ord_key ON public.weekly_schedule_presets USING btree (user_id, data_generation, display_order)` |

## weekly_schedule_state

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `user_id` | `uuid` | YES | — |
| `data_generation` | `bigint` | YES | — |
| `active_preset_id` | `uuid` | YES | — |
| `auto_enabled` | `boolean` | YES | `false` |
| `state_version` | `bigint` | YES | `0` |
| `next_rotation_at` | `timestamp with time zone` | NO | — |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `weekly_schedule_state_check` | `CHECK ((auto_enabled OR (next_rotation_at IS NULL)))` |
| `weekly_schedule_state_pkey` | `PRIMARY KEY (user_id, data_generation)` |
| `weekly_schedule_state_state_version_check` | `CHECK ((state_version >= 0))` |
| `weekly_schedule_state_user_id_data_generation_active_prese_fkey` | `FOREIGN KEY (user_id, data_generation, active_preset_id) REFERENCES weekly_schedule_presets(user_id, data_generation, id)` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `weekly_schedule_state_due` | `CREATE INDEX weekly_schedule_state_due ON public.weekly_schedule_state USING btree (next_rotation_at, user_id, data_generation) WHERE (next_rotation_at IS NOT NULL)` |
| `weekly_schedule_state_pkey` | `CREATE UNIQUE INDEX weekly_schedule_state_pkey ON public.weekly_schedule_state USING btree (user_id, data_generation)` |

## weekly_schedule_versions

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `user_id` | `uuid` | YES | — |
| `data_generation` | `bigint` | YES | — |
| `version` | `bigint` | YES | — |
| `recorded_at` | `timestamp with time zone` | YES | — |
| `effective_from` | `date` | YES | — |
| `time_zone` | `text` | YES | — |
| `assignments` | `jsonb` | YES | — |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `weekly_schedule_versions_assignments_check` | `CHECK (((jsonb_typeof(assignments) = 'array'::text) AND (jsonb_array_length(assignments) <= 7)))` |
| `weekly_schedule_versions_data_generation_check` | `CHECK ((data_generation >= 0))` |
| `weekly_schedule_versions_pkey` | `PRIMARY KEY (user_id, data_generation, version)` |
| `weekly_schedule_versions_time_zone_check` | `CHECK ((time_zone !~ '^[[:space:]]*$'::text))` |
| `weekly_schedule_versions_user_id_data_generation_fkey` | `FOREIGN KEY (user_id, data_generation) REFERENCES users(id, data_generation)` |
| `weekly_schedule_versions_version_check` | `CHECK ((version > 0))` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `weekly_schedule_effective` | `CREATE INDEX weekly_schedule_effective ON public.weekly_schedule_versions USING btree (user_id, data_generation, effective_from, version DESC)` |
| `weekly_schedule_recorded` | `CREATE INDEX weekly_schedule_recorded ON public.weekly_schedule_versions USING btree (user_id, data_generation, recorded_at, version DESC)` |
| `weekly_schedule_versions_pkey` | `CREATE UNIQUE INDEX weekly_schedule_versions_pkey ON public.weekly_schedule_versions USING btree (user_id, data_generation, version)` |

## workout_assessment_benchmarks

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `user_id` | `uuid` | YES | — |
| `data_generation` | `bigint` | YES | — |
| `session_id` | `uuid` | YES | — |
| `session_exercise_id` | `uuid` | YES | — |
| `kind` | `text` | YES | — |
| `context_key` | `text` | YES | — |
| `rule_version` | `text` | YES | — |
| `reps_sum` | `bigint` | YES | — |
| `ended_at` | `timestamp with time zone` | YES | — |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `workout_assessment_benchmarks_ended_at_check` | `CHECK (isfinite(ended_at))` |
| `workout_assessment_benchmarks_kind_check` | `CHECK ((kind = 'WEIGHT'::text))` |
| `workout_assessment_benchmarks_pkey` | `PRIMARY KEY (session_id, session_exercise_id)` |
| `workout_assessment_benchmarks_reps_sum_check` | `CHECK ((reps_sum > 0))` |
| `workout_assessment_benchmarks_rule_version_check` | `CHECK ((rule_version = 'task009-completion-v2'::text))` |
| `workout_assessment_benchmarks_session_id_session_exercise__fkey` | `FOREIGN KEY (session_id, session_exercise_id, kind) REFERENCES session_exercises(session_id, id, kind)` |
| `workout_assessment_benchmarks_user_id_data_generation_sess_fkey` | `FOREIGN KEY (user_id, data_generation, session_id) REFERENCES workout_sessions(user_id, data_generation, id)` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `workout_assessment_benchmark_rank` | `CREATE INDEX workout_assessment_benchmark_rank ON public.workout_assessment_benchmarks USING btree (user_id, data_generation, context_key, rule_version, reps_sum DESC, ended_at DESC, session_id)` |
| `workout_assessment_benchmarks_pkey` | `CREATE UNIQUE INDEX workout_assessment_benchmarks_pkey ON public.workout_assessment_benchmarks USING btree (session_id, session_exercise_id)` |

## workout_calendar_control

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `user_id` | `uuid` | YES | — |
| `data_generation` | `bigint` | YES | — |
| `time_zone` | `text` | YES | — |
| `baseline_version` | `bigint` | YES | — |
| `review_from_date` | `date` | YES | — |
| `reviewed_through` | `date` | YES | — |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `workout_calendar_control_check` | `CHECK ((reviewed_through >= (review_from_date - 1)))` |
| `workout_calendar_control_pkey` | `PRIMARY KEY (user_id, data_generation)` |
| `workout_calendar_control_user_id_data_generation_baseline__fkey` | `FOREIGN KEY (user_id, data_generation, baseline_version) REFERENCES weekly_schedule_versions(user_id, data_generation, version) DEFERRABLE INITIALLY DEFERRED` |
| `workout_calendar_control_user_id_data_generation_fkey` | `FOREIGN KEY (user_id, data_generation) REFERENCES users(id, data_generation)` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `workout_calendar_control_pkey` | `CREATE UNIQUE INDEX workout_calendar_control_pkey ON public.workout_calendar_control USING btree (user_id, data_generation)` |

## workout_sessions

| 컬럼 | PostgreSQL 자료형 | NOT NULL | 기본값/생성식 |
| --- | --- | --- | --- |
| `id` | `uuid` | YES | — |
| `user_id` | `uuid` | YES | — |
| `data_generation` | `bigint` | YES | — |
| `source_routine_id` | `uuid` | NO | — |
| `status` | `text` | YES | `'ACTIVE'::text` |
| `version` | `bigint` | YES | `0` |
| `started_at` | `timestamp with time zone` | YES | — |
| `workout_date` | `date` | YES | — |
| `started_time_zone` | `text` | YES | — |
| `started_device_id` | `uuid` | YES | — |
| `editor_device_id` | `uuid` | YES | — |
| `writer_epoch` | `bigint` | YES | `0` |
| `local_revision` | `bigint` | YES | `0` |
| `initial_plan_snapshot` | `jsonb` | YES | — |
| `last_workout_synced_at` | `timestamp with time zone` | YES | — |
| `created_at` | `timestamp with time zone` | YES | — |
| `updated_at` | `timestamp with time zone` | YES | — |
| `applied_plan_snapshot` | `jsonb` | YES | — |
| `last_snapshot_hash` | `text` | NO | — |
| `last_snapshot_saved_at` | `timestamp with time zone` | NO | — |
| `ended_at` | `timestamp with time zone` | NO | — |
| `closed_at` | `timestamp with time zone` | NO | — |
| `completion_assessment_snapshot` | `jsonb` | NO | — |
| `deleted_at` | `timestamp with time zone` | NO | — |
| `schedule_version_at_start` | `bigint` | NO | — |
| `deload_period_id` | `uuid` | NO | — |
| `deload_plan_id` | `uuid` | NO | — |
| `abandoned_at` | `timestamp with time zone` | NO | — |
| `completion_weight_review_snapshot` | `jsonb` | NO | — |
| `weight_timing_snapshot` | `jsonb` | NO | — |
| `original_combination_changed` | `boolean` | YES | `false` |
| `workout_timeline` | `jsonb` | NO | — |
| `timing_editor_started_at` | `timestamp with time zone` | NO | — |
| `timing_completed_at_checkpoint` | `boolean` | YES | `false` |
| `had_deload_activity` | `boolean` | YES | `false` |

### 제약조건

| 이름 | 정의 |
| --- | --- |
| `workout_abandoned_empty` | `CHECK (((abandoned_at IS NULL) OR ((deload_period_id IS NOT NULL) AND (NOT had_deload_activity) AND (deleted_at IS NOT NULL) AND (status <> 'ACTIVE'::text))))` |
| `workout_deload_activity_scope` | `CHECK (((NOT had_deload_activity) OR (deload_period_id IS NOT NULL)))` |
| `workout_deload_membership_pair` | `CHECK (((deload_period_id IS NULL) = (deload_plan_id IS NULL)))` |
| `workout_deload_plan_scope` | `FOREIGN KEY (user_id, data_generation, deload_period_id, deload_plan_id) REFERENCES deload_temporary_plans(user_id, data_generation, period_id, id)` |
| `workout_sessions_abandoned_at_check` | `CHECK (((abandoned_at IS NULL) OR isfinite(abandoned_at)))` |
| `workout_sessions_applied_plan_snapshot_check` | `CHECK (((jsonb_typeof(applied_plan_snapshot) = 'object'::text) AND COALESCE(((applied_plan_snapshot -> 'schemaVersion'::text) = '2'::jsonb), false)))` |
| `workout_sessions_check` | `CHECK (((deleted_at IS NULL) OR (status = ANY (ARRAY['FINISHED'::text, 'AUTO_CLOSED'::text]))))` |
| `workout_sessions_check2` | `CHECK (((completion_weight_review_snapshot IS NULL) OR ((status = 'FINISHED'::text) AND (jsonb_typeof(completion_weight_review_snapshot) = 'object'::text))))` |
| `workout_sessions_closure_check` | `CHECK ((((status = 'ACTIVE'::text) AND (ended_at IS NULL) AND (closed_at IS NULL) AND (completion_assessment_snapshot IS NULL)) OR ((status = 'FINISHED'::text) AND (ended_at IS NOT NULL) AND (ended_at >= started_at) AND (closed_at IS NOT NULL) AND (completion_assessment_snapshot IS NOT NULL) AND (jsonb_typeof(completion_assessment_snapshot) = 'object'::text) AND COALESCE(((completion_assessment_snapshot -> 'schemaVersion'::text) = '2'::jsonb), false)) OR ((status = 'AUTO_CLOSED'::text) AND (ended_at IS NULL) AND (closed_at IS NOT NULL) AND (completion_assessment_snapshot IS NULL))))` |
| `workout_sessions_data_generation_check` | `CHECK ((data_generation >= 0))` |
| `workout_sessions_initial_plan_snapshot_check` | `CHECK (((jsonb_typeof(initial_plan_snapshot) = 'object'::text) AND COALESCE(((initial_plan_snapshot -> 'schemaVersion'::text) = '2'::jsonb), false)))` |
| `workout_sessions_last_snapshot_hash_check` | `CHECK ((last_snapshot_hash ~ '^[0-9a-f]{64}$'::text))` |
| `workout_sessions_local_revision_check` | `CHECK ((local_revision >= 0))` |
| `workout_sessions_pkey` | `PRIMARY KEY (id)` |
| `workout_sessions_status_check` | `CHECK ((status = ANY (ARRAY['ACTIVE'::text, 'FINISHED'::text, 'AUTO_CLOSED'::text])))` |
| `workout_sessions_user_id_data_generation_fkey` | `FOREIGN KEY (user_id, data_generation) REFERENCES users(id, data_generation)` |
| `workout_sessions_user_id_data_generation_id_key` | `UNIQUE (user_id, data_generation, id)` |
| `workout_sessions_user_id_data_generation_source_routine_id_fkey` | `FOREIGN KEY (user_id, data_generation, source_routine_id) REFERENCES routines(user_id, data_generation, id)` |
| `workout_sessions_version_check` | `CHECK ((version >= 0))` |
| `workout_sessions_writer_epoch_check` | `CHECK ((writer_epoch >= 0))` |
| `workout_source_kind` | `CHECK ((((deload_period_id IS NULL) AND (source_routine_id IS NOT NULL)) OR ((deload_period_id IS NOT NULL) AND (source_routine_id IS NULL) AND (schedule_version_at_start IS NULL))))` |
| `workout_start_schedule_scope` | `FOREIGN KEY (user_id, data_generation, schedule_version_at_start) REFERENCES weekly_schedule_versions(user_id, data_generation, version)` |
| `workout_timeline_shape` | `CHECK (((workout_timeline IS NULL) OR ((jsonb_typeof(workout_timeline) = 'object'::text) AND (workout_timeline ?& ARRAY['schemaVersion'::text, 'throughAt'::text, 'complete'::text, 'phases'::text]) AND ((workout_timeline -> 'schemaVersion'::text) = '1'::jsonb) AND (jsonb_typeof((workout_timeline -> 'throughAt'::text)) = 'string'::text) AND (jsonb_typeof((workout_timeline -> 'complete'::text)) = 'boolean'::text) AND (jsonb_typeof((workout_timeline -> 'phases'::text)) = 'array'::text) AND (jsonb_array_length((workout_timeline -> 'phases'::text)) <= 10000))))` |
| `workout_weight_timing_shape` | `CHECK (((weight_timing_snapshot IS NULL) OR ((jsonb_typeof(weight_timing_snapshot) = 'object'::text) AND ((weight_timing_snapshot ->> 'schemaVersion'::text) = '1'::text) AND (jsonb_typeof((weight_timing_snapshot -> 'complete'::text)) = 'boolean'::text) AND (jsonb_typeof((weight_timing_snapshot -> 'intervals'::text)) = 'array'::text))))` |

### 인덱스

| 이름 | 정의 |
| --- | --- |
| `workout_assessment_benchmark_source` | `CREATE INDEX workout_assessment_benchmark_source ON public.workout_sessions USING gin (completion_assessment_snapshot jsonb_path_ops) WHERE (deleted_at IS NULL)` |
| `workout_deload_activity` | `CREATE INDEX workout_deload_activity ON public.workout_sessions USING btree (user_id, data_generation, deload_period_id) WHERE had_deload_activity` |
| `workout_one_live_deload_plan` | `CREATE UNIQUE INDEX workout_one_live_deload_plan ON public.workout_sessions USING btree (deload_plan_id) WHERE ((deload_plan_id IS NOT NULL) AND (abandoned_at IS NULL))` |
| `workout_sessions_active_expiry` | `CREATE INDEX workout_sessions_active_expiry ON public.workout_sessions USING btree (last_workout_synced_at, id) WHERE (status = 'ACTIVE'::text)` |
| `workout_sessions_closed_record_date` | `CREATE INDEX workout_sessions_closed_record_date ON public.workout_sessions USING btree (user_id, data_generation, workout_date, id) WHERE ((deleted_at IS NULL) AND (status = ANY (ARRAY['FINISHED'::text, 'AUTO_CLOSED'::text])))` |
| `workout_sessions_closed_record_order` | `CREATE INDEX workout_sessions_closed_record_order ON public.workout_sessions USING btree (user_id, data_generation, COALESCE(ended_at, closed_at) DESC, id DESC) WHERE ((deleted_at IS NULL) AND (status = ANY (ARRAY['FINISHED'::text, 'AUTO_CLOSED'::text])))` |
| `workout_sessions_one_active_user` | `CREATE UNIQUE INDEX workout_sessions_one_active_user ON public.workout_sessions USING btree (user_id) WHERE (status = 'ACTIVE'::text)` |
| `workout_sessions_pkey` | `CREATE UNIQUE INDEX workout_sessions_pkey ON public.workout_sessions USING btree (id)` |
| `workout_sessions_recent_finished` | `CREATE INDEX workout_sessions_recent_finished ON public.workout_sessions USING btree (user_id, data_generation, ended_at DESC, id) WHERE ((status = 'FINISHED'::text) AND (deleted_at IS NULL) AND (ended_at IS NOT NULL))` |
| `workout_sessions_user_id_data_generation_id_key` | `CREATE UNIQUE INDEX workout_sessions_user_id_data_generation_id_key ON public.workout_sessions USING btree (user_id, data_generation, id)` |
