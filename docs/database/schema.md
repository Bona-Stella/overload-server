# Overload DB 설계서

이 문서는 Flyway V1~V91을 모두 적용한 스키마입니다. 표, 컬럼, 제약조건, 인덱스는 PostgreSQL 18.7에서 V87을 적용한 DB의 카탈로그와 대조했고, V88의 `user_guide_states`와 V89의 `support_inquiries`, V90의 컬럼 삭제, V91의 컬럼 추가는 SQL과 대조했습니다. 테이블 관계는 [ERD](erd.md), 요청과 응답은 [API 계약](../api/README.md), 변경 원본은 [Flyway SQL](../../src/main/resources/db/migration/)에서 확인합니다.

기본 테이블 66개, 컬럼 592개, 뷰 1개입니다. 스키마가 바뀌면 해당 테이블의 표를 직접 고칩니다. 버전별 변경 이야기를 덧붙이지 않습니다. DB 제약보다 좁은 쓰기 조건은 서버 코드가 검사합니다.

읽는 법:

- `NULL`의 YES는 비울 수 있다는 뜻입니다.
- 복합 키의 순서는 제약조건 표를 따릅니다. 제약조건이 만든 인덱스는 따로 적지 않습니다.
- FK의 삭제 동작은 정의에 적힌 경우를 빼면 `NO ACTION`입니다.

## 목차

- [1. 계정·인증·휴식 설정](#1-계정인증휴식-설정)
- [2. OTP·로그인 세션](#2-otp로그인-세션)
- [3. 운동 카탈로그·루틴](#3-운동-카탈로그루틴)
- [4. 주간 프리셋·일정·일별 판단](#4-주간-프리셋일정일별-판단)
- [5. 운동 세션·수행·정정·성장](#5-운동-세션수행정정성장)
- [6. 디로딩 분석·기간·임시 계획](#6-디로딩-분석기간임시-계획)
- [7. 공지·문의·공개 체험·관리자·복구](#7-공지문의공개-체험관리자복구)
- [8. 뷰와 데이터 보존](#8-뷰와-데이터-보존)
- [9. 전체 운동 데이터 초기화](#9-전체-운동-데이터-초기화)
- [10. 회원 탈퇴의 물리 삭제와 로그인 세대](#10-회원-탈퇴의-물리-삭제와-로그인-세대)
- [11. Flyway 이력](#11-flyway-이력)

## 1. 계정·인증·휴식 설정

### `users`

계정과 현재 운동 데이터 세대. 인증 연결과 운동 데이터의 소유권 기준이다.

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | NO | — | UNIQUE, FK, PK | 행 식별자. |
| `data_generation` | `bigint` | NO | `0` | UNIQUE | 소유 계정의 운동 데이터 세대. |
| `nickname` | `text` | YES | — | — | 계정 표시명. |
| `created_at` | `timestamptz` | NO | `CURRENT_TIMESTAMP` | — | 생성 시각. |
| `updated_at` | `timestamptz` | NO | `CURRENT_TIMESTAMP` | — | 마지막 갱신 시각. |
| `recovery_auth_version` | `uuid` | NO | `gen_random_uuid()` | — | 인증 변경을 삭제 원장과 맞추는 버전. |
| `recovery_auth_locked` | `boolean` | NO | `false` | — | 복원 후 로그인 잠금 여부. |
| `recovery_reset_generation` | `bigint` | YES | — | — | 마지막 운동 초기화의 세대. |
| `admin_role` | `text` | NO | `'USER'::text` | — | USER·ADMIN·SUPER_ADMIN. |
| `suspended` | `boolean` | NO | `false` | — | 관리자가 정지한 계정. |
| `admin_version` | `bigint` | NO | `0` | — | 관리자 변경 버전. |
| `required_provider` | `text` | YES | `'email'::text` (생성식) | FK | 항상 'email'인 생성 열. 이메일 신원 1개를 강제한다. |

| 제약조건 | 정의 |
| --- | --- |
| `users_pkey` | `PRIMARY KEY (id)` |
| `users_id_generation_unique` | `UNIQUE (id, data_generation)` |
| `users_login_email` | `FOREIGN KEY (id, required_provider) REFERENCES auth_identities(user_id, provider) DEFERRABLE INITIALLY DEFERRED` |
| `active_operator` | `CHECK (((admin_role = 'USER'::text) OR (NOT suspended)))` |
| `reserved_account_admin_protection` | `CHECK (((id <> ALL (ARRAY['3c395d21-a451-47af-88fe-6951aaa4c5d7'::uuid, '19ba717d-5187-4386-bdaa-89945b66be68'::uuid])) OR ((admin_role = 'USER'::text) AND (NOT suspended))))` |
| `users_admin_role_check` | `CHECK ((admin_role = ANY (ARRAY['USER'::text, 'ADMIN'::text, 'SUPER_ADMIN'::text])))` |
| `users_admin_version_check` | `CHECK ((admin_version >= 0))` |
| `users_data_generation_nonnegative` | `CHECK ((data_generation >= 0))` |

| 별도 인덱스 | 정의 |
| --- | --- |
| `users_admin_listing` | `CREATE INDEX users_admin_listing ON users USING btree (created_at DESC, id)` |
| `users_admin_role` | `CREATE INDEX users_admin_role ON users USING btree (admin_role) WHERE (admin_role <> 'USER'::text)` |

### `auth_identities`

인증 공급자 식별자입니다. `users_login_email` 지연 FK로 가입과 탈퇴가 끝난 시점에 이메일이 반드시 1개이며, Google은 최대 1개입니다.

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | NO | — | UNIQUE, PK | 행 식별자. |
| `user_id` | `uuid` | NO | — | UNIQUE, FK | 소유 계정 ID. |
| `provider` | `text` | NO | — | UNIQUE | 인증 공급자 코드. |
| `issuer` | `text` | NO | — | UNIQUE | 발급자 식별자. |
| `subject` | `text` | NO | — | UNIQUE | Google은 sub, EMAIL은 정규화 이메일의 HMAC-SHA-256 64자리 hex. |
| `created_at` | `timestamptz` | NO | `CURRENT_TIMESTAMP` | — | 생성 시각 |
| `login_generation` | `bigint` | NO | `0` | — | 연결 당시의 공용 로그인 세대. |
| `email_ciphertext` | `bytea` | YES | — | — | EMAIL에 필수이며 Google에서 NULL. 키 교체 시 로그인 주소 검색값을 재생성한다. |
| `proof_id` | `uuid` | YES | — | UNIQUE | 주소 변경 시 회전하는 증명 버전. 비어 있으면 신원 ID 사용 |
| `masked_email` | `text` | YES | — | — | 표시용 마스크 |
| `verified_at` | `timestamptz` | YES | — | — | 이메일 확인 시각 |
| `local_test` | `boolean` | NO | `false` | — | 지정 검수 계정 표시 |

| 제약조건 | 정의 |
| --- | --- |
| `auth_identities_pkey` | `PRIMARY KEY (id)` |
| `auth_identities_credential_unique` | `UNIQUE (provider, issuer, subject)` |
| `auth_identities_owner_id_unique` | `UNIQUE (user_id, id)` |
| `auth_identities_proof_id_key` | `UNIQUE (proof_id)` |
| `auth_identities_user_id_provider_key` | `UNIQUE (user_id, provider)` |
| `auth_identities_user_id_fkey` | `FOREIGN KEY (user_id) REFERENCES users(id)` |
| `auth_identities_email_storage_check` | `CHECK ((((provider = 'email'::text) AND (email_ciphertext IS NOT NULL) AND (subject ~ '^[0-9a-f]{64}$'::text)) OR ((provider <> 'email'::text) AND (email_ciphertext IS NULL))))` |
| `auth_identities_issuer_check` | `CHECK ((issuer !~ '^[[:space:]]*$'::text))` |
| `auth_identities_login_generation_check` | `CHECK ((login_generation >= 0))` |
| `auth_identities_provider_issuer` | `CHECK ((((provider = 'google'::text) AND (issuer = 'https://accounts.google.com'::text)) OR ((provider = 'email'::text) AND (issuer = 'overload:email'::text))))` |
| `auth_identities_subject_check` | `CHECK ((subject !~ '^[[:space:]]*$'::text))` |

| 별도 인덱스 | 정의 |
| --- | --- |
| `auth_identities_user_id_index` | `CREATE INDEX auth_identities_user_id_index ON auth_identities USING btree (user_id)` |

### `google_signup_attempts`

가입을 마치지 않은 익명 Google 시도입니다. 로그인 전 세션에 묶이며 10분 동안 유효하고, 완료·취소·만료 때 지웁니다. `owner_id`는 이미 있는 사용자와 충돌했을 때 소유자를 고정합니다.

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | NO | — | PK | 시도 ID. |
| `session_primary_id` | `character(36)` | NO | — | FK, UNIQUE | 시도를 시작한 익명 세션. |
| `subject` | `text` | NO | — | — | 검증된 Google 식별자. |
| `device_id` | `uuid` | NO | — | — | 시작한 기기. |
| `login_generation` | `bigint` | NO | — | — | 시작 당시의 공용 로그인 세대. |
| `terms_version` | `text` | NO | — | — | 안내한 이용약관 버전. |
| `privacy_version` | `text` | NO | — | — | 안내한 처리방침 버전. |
| `presented_at` | `timestamptz` | NO | — | — | 문서를 안내한 시각. |
| `expires_at` | `timestamptz` | NO | — | — | 만료 시각. |
| `email_lookup` | `text` | YES | — | — | 확인할 이메일의 검색용 HMAC. |
| `email_ciphertext` | `bytea` | YES | — | — | 확인할 이메일의 암호문. |
| `owner_id` | `uuid` | YES | — | FK | 충돌한 기존 사용자. |
| `explicit_link` | `boolean` | NO | — | — | 기존 계정에 연결하는 시도 여부. |

| 제약조건 | 정의 |
| --- | --- |
| `google_signup_attempts_pkey` | `PRIMARY KEY (id)` |
| `google_signup_attempts_session_primary_id_key` | `UNIQUE (session_primary_id)` |
| `google_signup_attempts_owner_id_fkey` | `FOREIGN KEY (owner_id) REFERENCES users(id) ON DELETE CASCADE` |
| `google_signup_attempts_session_primary_id_fkey` | `FOREIGN KEY (session_primary_id) REFERENCES spring_session(primary_id) ON DELETE CASCADE` |
| `google_signup_attempts_check` | `CHECK (((email_lookup IS NULL) = (email_ciphertext IS NULL)))` |
| `google_signup_attempts_check1` | `CHECK (((NOT explicit_link) OR (owner_id IS NOT NULL)))` |

### `google_identity_change_versions`

Google 식별자 연결 변경 버전을 사용자별로 관리한다.

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `user_id` | `uuid` | NO | — | PK, FK | 소유 계정 ID. |
| `version` | `bigint` | NO | — | — | 행 또는 이력의 버전. |

| 제약조건 | 정의 |
| --- | --- |
| `google_identity_change_versions_pkey` | `PRIMARY KEY (user_id)` |
| `google_identity_change_versions_user_id_fkey` | `FOREIGN KEY (user_id) REFERENCES users(id)` |
| `google_identity_change_versions_version_check` | `CHECK ((version >= 0))` |

### `account_login_boundary`

공용 로그인 세대 한 행입니다. 탈퇴할 때 올려서, 이전에 시작한 익명 로그인 시도가 새 계정이 되지 못하게 합니다.

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `singleton` | `boolean` | NO | — | PK | 항상 TRUE인 단일 행 키. |
| `generation` | `bigint` | NO | — | — | 현재 공용 로그인 세대. |

| 제약조건 | 정의 |
| --- | --- |
| `account_login_boundary_pkey` | `PRIMARY KEY (singleton)` |
| `account_login_boundary_generation_check` | `CHECK ((generation >= 0))` |
| `account_login_boundary_singleton_check` | `CHECK (singleton)` |

### `account_signup_documents`

최초 가입 때 확인한 이용약관과 개인정보 처리방침의 버전, 시각입니다.

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `user_id` | `uuid` | NO | — | PK, FK | 계정. |
| `terms_version` | `text` | NO | — | — | 동의한 이용약관 버전. |
| `terms_agreed_at` | `timestamptz` | NO | — | — | 동의 시각. |
| `privacy_notice_version` | `text` | NO | — | — | 고지한 처리방침 버전. |
| `privacy_notified_at` | `timestamptz` | NO | — | — | 고지 시각. |

| 제약조건 | 정의 |
| --- | --- |
| `account_signup_documents_pkey` | `PRIMARY KEY (user_id)` |
| `account_signup_documents_user_id_fkey` | `FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE` |

### `user_workout_settings`

계정별 휴식 구간과 알림을 버전이 있는 한 행에 저장합니다. 구간의 순서·연속성·상한은 API가 검증합니다. 가입과 초기화는 컬럼 기본값 대신 앱의 [현재 기본값](../api/workout-online-write.md#patch-apiv1workout-settings)을 넣습니다.

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `user_id` | `uuid` | NO | — | FK, PK | 소유 계정 ID. |
| `data_generation` | `bigint` | NO | — | FK | 소유 계정의 운동 데이터 세대. |
| `created_at` | `timestamptz` | NO | `CURRENT_TIMESTAMP` | — | 생성 시각. |
| `updated_at` | `timestamptz` | NO | `CURRENT_TIMESTAMP` | — | 마지막 갱신 시각. |
| `version` | `bigint` | NO | `0` | — | 행 또는 이력의 버전. |
| `visual` | `text` | NO | `'FLASH'::text` | — | 시각 모드. |
| `top` | `boolean` | NO | `true` | — | 타이머 상단 시각 표시. |
| `bottom` | `boolean` | NO | `true` | — | 타이머 하단 시각 표시. |
| `threshold_seconds` | `integer` | NO | `5` | — | 종료 직전 표시 기준 초. |
| `end_sound` | `boolean` | NO | `true` | — | 종료음 사용. |
| `middle_sound` | `boolean` | NO | `false` | — | 중간음 사용. |
| `middle_at_seconds` | `integer` | NO | `30` | — | 중간음 기준 남은 초. |
| `volume` | `integer` | NO | `70` | — | 0~100 음량. |
| `rest_intervals` | `jsonb` | NO | `'[{"maxReps": 5, "minReps": 1, "seconds": 210}, {"maxReps": 10, "minReps": 6, "seconds": 180}, {"maxReps": 15, "minReps": 11, "seconds": 120}, {"maxReps": null, "minReps": 16, "seconds": 90}]'::jsonb` | — | 순서가 있는 `{minReps,maxReps,seconds}` 배열. 마지막 `maxReps`는 JSON null. |
| `rest_mode` | `text` | NO | `'INTERVALS'::text` | — | 사용할 휴식 방식. `UNIFORM`은 한 시간, `INTERVALS`는 구간별. |
| `uniform_rest_seconds` | `integer` | NO | `120` | — | 모든 운동에 똑같이 쓰는 휴식 초. |

| 제약조건 | 정의 |
| --- | --- |
| `user_workout_settings_pkey` | `PRIMARY KEY (user_id)` |
| `user_workout_settings_owner_generation_fk` | `FOREIGN KEY (user_id, data_generation) REFERENCES users(id, data_generation)` |
| `user_workout_settings_rest_mode_check` | `CHECK ((rest_mode = ANY (ARRAY['UNIFORM'::text, 'INTERVALS'::text])))` |
| `user_workout_settings_uniform_rest_seconds_check` | `CHECK (((uniform_rest_seconds >= 0) AND (uniform_rest_seconds <= 3600)))` |
| `user_workout_settings_data_generation_check` | `CHECK ((data_generation >= 0))` |
| `user_workout_settings_middle_at_seconds_check` | `CHECK ((middle_at_seconds = ANY (ARRAY[20, 30, 60])))` |
| `user_workout_settings_rest_intervals_check` | `CHECK (((jsonb_typeof(rest_intervals) = 'array'::text) AND (rest_intervals <> '[]'::jsonb) AND (NOT jsonb_path_exists(rest_intervals, 'strict $[*]?(@.type() != "object")'::jsonpath, '{}'::jsonb, true)) AND (NOT jsonb_path_exists(rest_intervals, '$[*]?((((!(exists (@."seconds")) \|\| @."seconds".type() != "number") \|\| @."seconds" < 0) \|\| @."seconds" > 3600) \|\| @."seconds".floor() != @."seconds")'::jsonpath))))` |
| `user_workout_settings_threshold_seconds_check` | `CHECK ((threshold_seconds = ANY (ARRAY[3, 5, 10])))` |
| `user_workout_settings_version_check` | `CHECK ((version >= 0))` |
| `user_workout_settings_visual_check` | `CHECK ((visual = ANY (ARRAY['OFF'::text, 'DIM'::text, 'FLASH'::text])))` |
| `user_workout_settings_volume_check` | `CHECK (((volume >= 0) AND (volume <= 100)))` |

### `user_guide_states`

계정별 스팟라이트 가이드의 종료 상태를 계정당 한 행에 저장합니다. 가입이나 조회로는 행을 만들지 않고 첫 종료 때 만듭니다. 운동 세대와 관계없어 초기화 뒤에도 유지되고, 탈퇴하면 함께 삭제됩니다. [가이드 API](../api/guide-states.md)

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `user_id` | `uuid` | NO | — | FK, PK | 소유 계정 ID. |
| `home_state` | `varchar(16)` | NO | `'UNSEEN'::character varying` | — | 홈 가이드의 상태. |
| `routine_state` | `varchar(16)` | NO | `'UNSEEN'::character varying` | — | 루틴 가이드의 상태. |
| `workout_state` | `varchar(16)` | NO | `'UNSEEN'::character varying` | — | 운동 가이드의 상태. |
| `records_state` | `varchar(16)` | NO | `'UNSEEN'::character varying` | — | 기록 가이드의 상태. |
| `replay_hint_claimed` | `boolean` | NO | `false` | — | 다시 보기 안내를 이미 배정했는지 여부. |

| 제약조건 | 정의 |
| --- | --- |
| `user_guide_states_pkey` | `PRIMARY KEY (user_id)` |
| `user_guide_states_user_id_fkey` | `FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE` |
| `user_guide_states_home_state_check` | `home_state`는 `UNSEEN`, `SKIPPED`, `COMPLETED`만 허용 |
| `user_guide_states_routine_state_check` | `routine_state`는 `UNSEEN`, `SKIPPED`, `COMPLETED`만 허용 |
| `user_guide_states_workout_state_check` | `workout_state`는 `UNSEEN`, `SKIPPED`, `COMPLETED`만 허용 |
| `user_guide_states_records_state_check` | `records_state`는 `UNSEEN`, `SKIPPED`, `COMPLETED`만 허용 |

## 2. OTP·로그인 세션

### `email_key_configuration`

이메일 보호 키가 맞는지 확인하는 암호문 한 행입니다. 키 자체는 저장하지 않습니다.

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `singleton` | `boolean` | NO | `true` | PK | 항상 TRUE인 단일 행 키. |
| `key_check` | `bytea` | NO | — | — | 키 확인용 암호문. |

| 제약조건 | 정의 |
| --- | --- |
| `email_key_configuration_pkey` | `PRIMARY KEY (singleton)` |
| `email_key_configuration_singleton_check` | `CHECK (singleton)` |

### `email_otp_limits`

이메일·목적별 활성 챌린지, 발급 간격과 실패 윈도우를 관리한다.

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `email_key` | `character(64)` | NO | — | FK, PK | 정규화된 이메일 제한 키. |
| `purpose` | `text` | NO | — | FK, PK | OTP 또는 요청 한도 목적. |
| `active_challenge_id` | `uuid` | YES | — | FK | 현재 활성 챌린지 ID. |
| `last_issued_at` | `timestamptz` | YES | — | — | 최근 발급 시각. |
| `failed_attempts` | `integer` | NO | `0` | — | 검증 실패 횟수. |
| `failure_window_end` | `timestamptz` | NO | — | — | 실패 집계 윈도우 종료 시각. |

| 제약조건 | 정의 |
| --- | --- |
| `email_otp_limits_pkey` | `PRIMARY KEY (email_key, purpose)` |
| `email_otp_active_challenge_fk` | `FOREIGN KEY (email_key, purpose, active_challenge_id) REFERENCES email_otp_challenges(email_key, purpose, id)` |
| `email_otp_limits_failed_attempts_check` | `CHECK (((failed_attempts >= 0) AND (failed_attempts <= 5)))` |
| `email_otp_limits_purpose_check` | `CHECK ((purpose = ANY (ARRAY['LOGIN'::text, 'REAUTH'::text, 'CONTACT_ENROLL'::text, 'CONTACT_CHANGE'::text])))` |

### `email_otp_challenges`

이메일 OTP 챌린지와 검증 수명주기입니다. 수신 주소 원문은 저장하지 않고 HMAC 키로 찾습니다.

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | NO | — | UNIQUE, PK | 행 식별자. |
| `email_key` | `character(64)` | NO | — | FK, UNIQUE | 정규화된 이메일 제한 키. |
| `purpose` | `text` | NO | — | FK, UNIQUE | OTP 또는 요청 한도 목적. |
| `binding_hash` | `character(64)` | NO | — | — | 요청이 묶인 브라우저 바인딩 해시. |
| `verifier` | `bytea` | NO | — | — | OTP 검증에 쓰는 값. |
| `failed_attempts` | `integer` | NO | `0` | — | 검증 실패 횟수. |
| `state` | `text` | NO | — | — | 처리 또는 판단 상태. |
| `issued_at` | `timestamptz` | NO | — | — | 챌린지 발급 시각. |
| `expires_at` | `timestamptz` | NO | — | — | 만료 시각. |
| `accepted_at` | `timestamptz` | YES | — | — | 챌린지 수락 시각. |
| `consumed_at` | `timestamptz` | YES | — | — | 사용된 시각. |
| `reauth_user_id` | `uuid` | YES | — | FK | 재인증 대상 계정 ID. |
| `reauth_identity_id` | `uuid` | YES | — | FK | 현재 재인증 식별자 ID. |
| `reauth_contact_id` | `uuid` | YES | — | FK | 검증된 재인증 연락처 ID. |
| `retired_reauth_identity_id` | `uuid` | YES | — | — | 교체된 재인증 식별자의 과거 UUID. |
| `login_generation` | `bigint` | NO | `0` | — | 발급 당시의 공용 로그인 세대. |

| 제약조건 | 정의 |
| --- | --- |
| `email_otp_challenges_pkey` | `PRIMARY KEY (id)` |
| `email_otp_challenges_email_key_purpose_id_key` | `UNIQUE (email_key, purpose, id)` |
| `email_otp_challenges_email_key_purpose_fkey` | `FOREIGN KEY (email_key, purpose) REFERENCES email_otp_limits(email_key, purpose)` |
| `email_otp_challenges_reauth_user_id_reauth_contact_id_fkey` | `FOREIGN KEY (reauth_user_id, reauth_contact_id) REFERENCES auth_identities(user_id, id)` |
| `email_otp_reauth_identity_fk` | `FOREIGN KEY (reauth_user_id, reauth_identity_id) REFERENCES auth_identities(user_id, id)` |
| `email_otp_reauth_user_fk` | `FOREIGN KEY (reauth_user_id) REFERENCES users(id)` |
| `email_otp_challenges_check` | `CHECK ((expires_at > issued_at))` |
| `email_otp_challenges_check1` | `CHECK (((state = 'CONSUMED'::text) = (consumed_at IS NOT NULL)))` |
| `email_otp_challenges_check2` | `CHECK (((state <> 'ACTIVE'::text) OR (accepted_at IS NOT NULL)))` |
| `email_otp_challenges_failed_attempts_check` | `CHECK (((failed_attempts >= 0) AND (failed_attempts <= 5)))` |
| `email_otp_challenges_login_generation_check` | `CHECK ((login_generation >= 0))` |
| `email_otp_challenges_purpose_check` | `CHECK ((purpose = ANY (ARRAY['LOGIN'::text, 'REAUTH'::text, 'CONTACT_ENROLL'::text, 'CONTACT_CHANGE'::text])))` |
| `email_otp_challenges_state_check` | `CHECK ((state = ANY (ARRAY['PENDING'::text, 'ACTIVE'::text, 'FAILED'::text, 'REVOKED'::text, 'CONSUMED'::text])))` |
| `email_otp_challenges_verifier_check` | `CHECK ((octet_length(verifier) = 32))` |
| `email_otp_reauth_binding_check` | `CHECK ((((purpose = 'LOGIN'::text) AND (reauth_user_id IS NULL) AND (reauth_identity_id IS NULL) AND (reauth_contact_id IS NULL) AND (retired_reauth_identity_id IS NULL)) OR ((purpose = 'REAUTH'::text) AND (reauth_user_id IS NOT NULL) AND (((reauth_identity_id IS NOT NULL) AND (reauth_contact_id IS NULL) AND (retired_reauth_identity_id IS NULL)) OR ((reauth_identity_id IS NULL) AND (reauth_contact_id IS NOT NULL) AND (retired_reauth_identity_id IS NULL)) OR ((reauth_identity_id IS NULL) AND (reauth_contact_id IS NULL) AND (retired_reauth_identity_id IS NOT NULL)))) OR ((purpose = 'CONTACT_ENROLL'::text) AND (reauth_user_id IS NOT NULL) AND (reauth_contact_id IS NULL) AND (((reauth_identity_id IS NOT NULL) AND (retired_reauth_identity_id IS NULL)) OR ((reauth_identity_id IS NULL) AND (retired_reauth_identity_id IS NOT NULL)))) OR ((purpose = 'CONTACT_CHANGE'::text) AND (reauth_user_id IS NOT NULL) AND (reauth_contact_id IS NOT NULL) AND (reauth_identity_id IS NULL) AND (retired_reauth_identity_id IS NULL))))` |

| 별도 인덱스 | 정의 |
| --- | --- |
| `email_otp_challenges_expiry_index` | `CREATE INDEX email_otp_challenges_expiry_index ON email_otp_challenges USING btree (expires_at)` |
| `email_otp_challenges_owner_index` | `CREATE INDEX email_otp_challenges_owner_index ON email_otp_challenges USING btree (reauth_user_id) WHERE (reauth_user_id IS NOT NULL)` |

### `email_otp_login_claims`

브라우저 바인딩별 로그인 챌린지 수령 기록. 챌린지 참조와 중복 수령 방지 근거다.

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `binding_hash` | `character(64)` | NO | — | PK | 요청이 묶인 브라우저 바인딩 해시. |
| `challenge_id` | `uuid` | NO | — | FK, UNIQUE | 연결된 챌린지 ID. |
| `claimed_at` | `timestamptz` | NO | — | — | 바인딩에 로그인 챌린지를 등록한 시각. |

| 제약조건 | 정의 |
| --- | --- |
| `email_otp_login_claims_pkey` | `PRIMARY KEY (binding_hash)` |
| `email_otp_login_claims_challenge_id_key` | `UNIQUE (challenge_id)` |
| `email_otp_login_claims_challenge_id_fkey` | `FOREIGN KEY (challenge_id) REFERENCES email_otp_challenges(id)` |

### `email_otp_rate_limits`

목적별 요청 제한 버킷. 챌린지·사용자에 대한 FK는 없다.

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `bucket_key` | `character(64)` | NO | — | PK | 요청 제한 버킷 키. |
| `purpose` | `text` | NO | — | PK | OTP 또는 요청 한도 목적. |
| `window_started_at` | `timestamptz` | NO | — | — | 요청 집계 윈도우 시작 시각. |
| `hits` | `integer` | NO | — | — | 현재 윈도우의 요청 횟수. |

| 제약조건 | 정의 |
| --- | --- |
| `email_otp_rate_limits_pkey` | `PRIMARY KEY (bucket_key, purpose)` |
| `email_otp_rate_limits_hits_check` | `CHECK ((hits >= 0))` |
| `email_otp_rate_limits_purpose_check` | `CHECK ((purpose = ANY (ARRAY['LOGIN'::text, 'REAUTH'::text, 'CONTACT_ENROLL'::text, 'CONTACT_CHANGE'::text])))` |

### `spring_session`

Spring Session JDBC의 로그인 세션, 만료 정보, principal 검색 키.

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `primary_id` | `character(36)` | NO | — | PK | Spring Session 내부 PK. |
| `session_id` | `character(36)` | NO | — | — | 클라이언트와 연결하는 Spring Session ID. |
| `creation_time` | `bigint` | NO | — | — | 세션 생성 시각의 epoch 밀리초. |
| `last_access_time` | `bigint` | NO | — | — | 마지막 접근 시각의 epoch 밀리초. |
| `max_inactive_interval` | `integer` | NO | — | — | 최대 비활성 기간(초). |
| `expiry_time` | `bigint` | NO | — | — | 세션 만료 시각의 epoch 밀리초. |
| `principal_name` | `varchar(100)` | YES | — | — | Spring Session principal 인덱스 키. |

| 제약조건 | 정의 |
| --- | --- |
| `spring_session_pk` | `PRIMARY KEY (primary_id)` |

| 별도 인덱스 | 정의 |
| --- | --- |
| `spring_session_ix1` | `CREATE UNIQUE INDEX spring_session_ix1 ON spring_session USING btree (session_id)` |
| `spring_session_ix2` | `CREATE INDEX spring_session_ix2 ON spring_session USING btree (expiry_time)` |
| `spring_session_ix3` | `CREATE INDEX spring_session_ix3 ON spring_session USING btree (principal_name)` |

### `spring_session_attributes`

Spring Session이 직렬화한 세션 속성. 부모 세션 삭제 시 연쇄 삭제된다.

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `session_primary_id` | `character(36)` | NO | — | FK, PK | 부모 로그인 세션 내부 PK. |
| `attribute_name` | `varchar(200)` | NO | — | PK | 세션 속성 이름. |
| `attribute_bytes` | `bytea` | NO | — | — | 직렬화한 세션 속성. |

| 제약조건 | 정의 |
| --- | --- |
| `spring_session_attributes_pk` | `PRIMARY KEY (session_primary_id, attribute_name)` |
| `spring_session_attributes_fk` | `FOREIGN KEY (session_primary_id) REFERENCES spring_session(primary_id) ON DELETE CASCADE` |

### `auth_device_sessions`

Spring Session과 계정·브라우저 기기 간 멤버십이다. 세션당 멤버십은 한 행이고 기기에는 여러 세션이 있을 수 있다. 로그인 기기와 운동 편집 기기는 독립적이다. [세션 보안](../engineering/security-session.md#로그인-기기와-원격-종료)

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | NO | — | PK | — |
| `user_id` | `uuid` | NO | — | FK | — |
| `device_id` | `uuid` | NO | — | — | — |
| `spring_session_primary_id` | `character(36)` | NO | — | FK, UNIQUE | — |
| `login_started_at` | `timestamptz` | NO | — | — | — |
| `last_authenticated_at` | `timestamptz` | NO | — | — | — |
| `os` | `text` | YES | — | — | — |
| `browser` | `text` | YES | — | — | — |
| `device_type` | `text` | YES | — | — | — |
| `execution_environment` | `text` | YES | — | — | 로그인 기기의 마지막 실행 환경 관찰. 미확인은 NULL. |
| `admin_scope` | `boolean` | NO | `false` | — | 관리자 직접 로그인 세션 여부. |

| 제약조건 | 정의 |
| --- | --- |
| `auth_device_sessions_pkey` | `PRIMARY KEY (id)` |
| `auth_device_sessions_spring_session_primary_id_key` | `UNIQUE (spring_session_primary_id)` |
| `auth_device_sessions_spring_session_primary_id_fkey` | `FOREIGN KEY (spring_session_primary_id) REFERENCES spring_session(primary_id) ON DELETE CASCADE` |
| `auth_device_sessions_user_id_fkey` | `FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE` |
| `auth_device_sessions_device_type_check` | `CHECK ((device_type = ANY (ARRAY['DESKTOP'::text, 'MOBILE'::text, 'TABLET'::text])))` |
| `auth_device_sessions_execution_environment_check` | `CHECK ((execution_environment = ANY (ARRAY['BROWSER'::text, 'STANDALONE'::text])))` |

| 별도 인덱스 | 정의 |
| --- | --- |
| `auth_device_sessions_user_device_activity_idx` | `CREATE INDEX auth_device_sessions_user_device_activity_idx ON auth_device_sessions USING btree (user_id, device_id, last_authenticated_at DESC)` |

## 3. 운동 카탈로그·루틴

### `exercise_db_v1_candidate`

ExerciseDB V1의 비공개 원본, 검수 근거와 편집 초안이다. 원본과 실제 운동 연결은 `exercise_source`에서 관리한다.

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `source_exercise_id` | `text` | NO | — | PK | — |
| `source_file_sha256` | `text` | NO | — | UNIQUE | — |
| `source_position` | `integer` | NO | — | UNIQUE | — |
| `original` | `jsonb` | NO | — | — | — |
| `findings` | `jsonb` | NO | — | — | — |
| `review_draft` | `jsonb` | YES | — | — | — |
| `draft_version` | `bigint` | NO | `0` | — | — |

| 제약조건 | 정의 |
| --- | --- |
| `exercise_db_v1_candidate_pkey` | `PRIMARY KEY (source_exercise_id)` |
| `exercise_db_v1_candidate_source_file_sha256_source_position_key` | `UNIQUE (source_file_sha256, source_position)` |
| `exercise_db_v1_candidate_check` | `CHECK (((jsonb_typeof(original) = 'object'::text) AND (original ? 'exerciseId'::text) AND ((original ->> 'exerciseId'::text) IS NOT NULL) AND ((original ->> 'exerciseId'::text) = source_exercise_id)))` |
| `exercise_db_v1_candidate_draft_version_check` | `CHECK ((draft_version >= 0))` |
| `exercise_db_v1_candidate_findings_check` | `CHECK ((jsonb_typeof(findings) = 'object'::text))` |
| `exercise_db_v1_candidate_review_draft_check` | `CHECK ((jsonb_typeof(review_draft) = 'object'::text))` |
| `exercise_db_v1_candidate_source_exercise_id_check` | `CHECK ((source_exercise_id ~ '^[A-Za-z0-9]{7}$'::text))` |
| `exercise_db_v1_candidate_source_file_sha256_check` | `CHECK ((source_file_sha256 ~ '^[0-9a-f]{64}$'::text))` |
| `exercise_db_v1_candidate_source_position_check` | `CHECK ((source_position > 0))` |

### `standard_exercise`

표준 운동 카탈로그. 루틴 배치와 세션 운동이 참조하며 한국어 이름, 운동 유형, 기록 방식과 검수 상태를 저장한다.

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | NO | — | PK | 행 식별자. |
| `name` | `text` | NO | — | — | 표시 이름. |
| `is_active` | `boolean` | NO | `true` | — | 카탈로그 활성 여부. |
| `created_at` | `timestamptz` | NO | `CURRENT_TIMESTAMP` | — | 생성 시각. |
| `updated_at` | `timestamptz` | NO | `CURRENT_TIMESTAMP` | — | 마지막 갱신 시각. |
| `joint_type` | `text` | YES | — | — | 표준 운동의 관절 분류. |
| `exercise_type` | `text` | NO | `'WEIGHT'::text` | — | WEIGHT, CARDIO, STATIC_HOLD, STRETCH, OTHER. |
| `record_method` | `text` | NO | `'SETS_REPS'::text` | — | SETS_REPS, CARDIO, HOLD_DURATION, UNSPECIFIED. |
| `ppl_split` | `text` | YES | — | — | 검수된 PPL 분류. |
| `front_back_split` | `text` | YES | — | — | 검수된 전면·후면 분류. |
| `instructions_ko` | `text` | YES | — | — | 한국어 운동 방법. |
| `equipment_description` | `text` | YES | — | — | 기구 설명. |
| `representative_gif_key` | `text` | YES | — | — | 운동당 하나의 비공개 대표 GIF 참조 키. |
| `muscle_targets_reviewed` | `boolean` | NO | `false` | — | 근육 타겟 검수 완료. |
| `splits_reviewed` | `boolean` | NO | `false` | — | 분할 검수 완료. |
| `cardio_activity_id` | `uuid` | YES | — | FK | 유산소 기록 설정 참조. |
| `reviewed_region_code` | `text` | YES | — | — | 검수된 신체 부위 분류. |
| `load_semantics` | `text` | YES | `'RESISTANCE'::text` | — | SETS_REPS는 RESISTANCE 또는 ASSISTANCE. 다른 기록 방식은 명시적 NULL. |

| 제약조건 | 정의 |
| --- | --- |
| `standard_exercise_pkey` | `PRIMARY KEY (id)` |
| `standard_exercise_cardio_activity_id_fkey` | `FOREIGN KEY (cardio_activity_id) REFERENCES cardio_activity_catalog(id)` |
| `standard_exercise_check` | `CHECK (((cardio_activity_id IS NULL) OR (record_method = 'CARDIO'::text)))` |
| `standard_exercise_equipment_description_check` | `CHECK ((equipment_description !~ '^[[:space:]]*$'::text))` |
| `standard_exercise_exercise_type_check` | `CHECK ((exercise_type = ANY (ARRAY['WEIGHT'::text, 'CARDIO'::text, 'STATIC_HOLD'::text, 'STRETCH'::text, 'OTHER'::text])))` |
| `standard_exercise_front_back_split_check` | `CHECK ((front_back_split = ANY (ARRAY['FRONT'::text, 'BACK'::text])))` |
| `standard_exercise_instructions_ko_check` | `CHECK ((instructions_ko !~ '^[[:space:]]*$'::text))` |
| `standard_exercise_joint_type_check` | `CHECK (((joint_type IS NULL) OR (joint_type = ANY (ARRAY['COMPOUND'::text, 'ISOLATION'::text, 'OTHER'::text]))))` |
| `standard_exercise_load_semantics_check` | `CHECK ((((record_method = 'SETS_REPS'::text) AND (load_semantics IS NOT NULL) AND (load_semantics = ANY (ARRAY['RESISTANCE'::text, 'ASSISTANCE'::text]))) OR ((record_method <> 'SETS_REPS'::text) AND (load_semantics IS NULL))))` |
| `standard_exercise_name_check` | `CHECK ((name !~ '^[[:space:]]*$'::text))` |
| `standard_exercise_ppl_split_check` | `CHECK ((ppl_split = ANY (ARRAY['PUSH'::text, 'PULL'::text, 'LEGS'::text])))` |
| `standard_exercise_record_method_check` | `CHECK ((record_method = ANY (ARRAY['SETS_REPS'::text, 'CARDIO'::text, 'HOLD_DURATION'::text, 'UNSPECIFIED'::text])))` |
| `standard_exercise_representative_gif_key_check` | `CHECK ((representative_gif_key !~ '^[[:space:]]*$'::text))` |
| `standard_exercise_reviewed_region_check` | `CHECK (((reviewed_region_code IS NULL) OR (splits_reviewed AND (reviewed_region_code = ANY (ARRAY['CHEST'::text, 'BACK'::text, 'SHOULDERS'::text, 'ARMS'::text, 'LEGS'::text, 'CORE'::text])))))` |

### `exercise_alias`

표준 운동의 검색용 별칭과 정규화 키.

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `standard_exercise_id` | `uuid` | NO | — | PK, FK | 표준 근력 운동 ID. |
| `alias` | `text` | NO | — | — | 검색에 사용하는 별칭. |
| `normalized_alias` | `text` | NO | — | PK | 검색용으로 정규화한 별칭. |

| 제약조건 | 정의 |
| --- | --- |
| `exercise_alias_pkey` | `PRIMARY KEY (standard_exercise_id, normalized_alias)` |
| `exercise_alias_standard_exercise_id_fkey` | `FOREIGN KEY (standard_exercise_id) REFERENCES standard_exercise(id)` |
| `exercise_alias_alias_check` | `CHECK ((alias !~ '^[[:space:]]*$'::text))` |
| `exercise_alias_normalized_alias_check` | `CHECK ((normalized_alias !~ '^[[:space:]]*$'::text))` |

### `muscle`

표준 근육 32종과 그룹 코드입니다.

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | NO | — | PK | 행 식별자. |
| `group_code` | `text` | NO | — | — | 근육 그룹 코드. |
| `name` | `text` | NO | — | — | 표시 이름. |
| `is_active` | `boolean` | NO | `true` | — | 카탈로그 활성 여부. |
| `baseline_min` | `smallint` | YES | — | — | 기본 권장 범위 하한. |
| `baseline_max` | `smallint` | YES | — | — | 기본 권장 범위 상한. |
| `focus_min` | `smallint` | YES | — | — | 집중 권장 범위 하한. |
| `focus_max` | `smallint` | YES | — | — | 집중 권장 범위 상한. |
| `guide_grade` | `text` | YES | — | — | 권장 근거 등급. |
| `guide_source` | `text` | YES | — | — | 권장 근거 출처. |
| `display_order` | `smallint` | YES | — | UNIQUE | 표시 순서. |
| `recommendation_basis` | `text` | NO | `'MISSING'::text` | — | 운동 계획 권장 범위 근거. |

| 제약조건 | 정의 |
| --- | --- |
| `muscle_pkey` | `PRIMARY KEY (id)` |
| `muscle_display_order_key` | `UNIQUE (display_order)` |
| `muscle_display_order_check` | `CHECK ((display_order > 0))` |
| `muscle_group_code_check` | `CHECK ((group_code = ANY (ARRAY['CHEST'::text, 'BACK'::text, 'SHOULDERS'::text, 'ARMS'::text, 'LEGS'::text, 'CORE'::text])))` |
| `muscle_name_check` | `CHECK ((name !~ '^[[:space:]]*$'::text))` |
| `muscle_recommendation_check` | `CHECK (( CASE recommendation_basis     WHEN 'SOURCE'::text THEN COALESCE((guide_grade = ANY (ARRAY['A'::text, 'B'::text, 'C'::text])), false)     WHEN 'PRODUCT'::text THEN (guide_grade IS NULL)     WHEN 'EXCLUDED'::text THEN (guide_grade IS NULL)     WHEN 'MISSING'::text THEN (guide_grade IS NULL)     ELSE false END AND (((recommendation_basis <> 'MISSING'::text) AND (guide_source IS NOT NULL) AND (length(btrim(guide_source)) > 0)) OR ((recommendation_basis = 'MISSING'::text) AND (guide_source IS NULL))) AND (((recommendation_basis = ANY (ARRAY['SOURCE'::text, 'PRODUCT'::text])) AND (baseline_min IS NOT NULL) AND (baseline_max IS NOT NULL) AND (focus_min IS NOT NULL) AND (focus_max IS NOT NULL) AND (baseline_min > 0) AND (baseline_max >= baseline_min) AND (focus_min >= baseline_min) AND (focus_max >= baseline_max) AND (focus_max >= focus_min)) OR ((recommendation_basis = ANY (ARRAY['EXCLUDED'::text, 'MISSING'::text])) AND (baseline_min IS NULL) AND (baseline_max IS NULL) AND (focus_min IS NULL) AND (focus_max IS NULL)))))` |

### `exercise_muscle`

표준 운동과 근육의 다대다 매핑 및 근육 역할.

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `standard_exercise_id` | `uuid` | NO | — | PK, UNIQUE, FK | 표준 근력 운동 ID. |
| `muscle_id` | `uuid` | NO | — | FK, PK | 근육 ID. |
| `role` | `text` | NO | — | — | 해당 표준 운동에서 근육이 맡는 역할. |
| `primary_order` | `integer` | YES | — | UNIQUE | PRIMARY의 양의 정수 순서. SECONDARY는 NULL. |

| 제약조건 | 정의 |
| --- | --- |
| `exercise_muscle_pkey` | `PRIMARY KEY (standard_exercise_id, muscle_id)` |
| `exercise_muscle_primary_order_unique` | `UNIQUE (standard_exercise_id, primary_order)` |
| `exercise_muscle_muscle_id_fkey` | `FOREIGN KEY (muscle_id) REFERENCES muscle(id)` |
| `exercise_muscle_standard_exercise_id_fkey` | `FOREIGN KEY (standard_exercise_id) REFERENCES standard_exercise(id)` |
| `exercise_muscle_role_check` | `CHECK ((role = ANY (ARRAY['PRIMARY'::text, 'SECONDARY'::text])))` |
| `exercise_muscle_role_order_check` | `CHECK ((((role = 'PRIMARY'::text) AND (primary_order IS NOT NULL) AND (primary_order > 0)) OR ((role = 'SECONDARY'::text) AND (primary_order IS NULL))))` |

### `exercise_source`

표준 운동과 외부 원본(ExerciseDB)의 연결입니다.

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `source_system` | `text` | NO | — | PK | EXERCISEDB_V1. |
| `source_exercise_id` | `text` | NO | — | PK | 원본 운동 식별자. |
| `standard_exercise_id` | `uuid` | NO | — | FK | `standard_exercise(id)` 참조. 한 표준 운동에 여러 원본을 연결할 수 있다. |
| `original_name` | `text` | NO | — | — | 원본 영어 운동명. |
| `original_gif_reference` | `text` | YES | — | — | 원본 GIF 주소 또는 참조 키. |

| 제약조건 | 정의 |
| --- | --- |
| `exercise_source_pkey` | `PRIMARY KEY (source_system, source_exercise_id)` |
| `exercise_source_standard_exercise_id_fkey` | `FOREIGN KEY (standard_exercise_id) REFERENCES standard_exercise(id)` |
| `exercise_source_original_gif_reference_check` | `CHECK ((original_gif_reference !~ '^[[:space:]]*$'::text))` |
| `exercise_source_original_name_check` | `CHECK ((original_name !~ '^[[:space:]]*$'::text))` |
| `exercise_source_source_exercise_id_check` | `CHECK ((source_exercise_id !~ '^[[:space:]]*$'::text))` |
| `exercise_source_source_system_check` | `CHECK ((source_system = 'EXERCISEDB_V1'::text))` |

| 별도 인덱스 | 정의 |
| --- | --- |
| `exercise_source_standard_exercise_idx` | `CREATE INDEX exercise_source_standard_exercise_idx ON exercise_source USING btree (standard_exercise_id)` |

<a id="exercise_gif_access"></a>

### `exercise_video_access`

일반 계정의 PLUS를 나타내는 시연 영상 허용 행입니다. 행이 없으면 FREE이고, 예약 계정은 항상 TEST입니다. [영상 API](../api/standard-exercise-catalog.md#get-apiv1standard-exercisesdemo-video) · [권한 관리 SQL](../../deploy/local/exercise-video-access.sql)

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `user_id` | `uuid` | NO | — | PK, FK | — |
| `granted_at` | `timestamptz` | NO | `CURRENT_TIMESTAMP` | — | — |

| 제약조건 | 정의 |
| --- | --- |
| `exercise_video_access_pkey` | `PRIMARY KEY (user_id)` |
| `exercise_video_access_user_id_fkey` | `FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE` |

### `exercise_video_usage`

회원별 영상 API 호출 시도 집계다. 서비스가 서울 날짜 및 월 경계에서 카운터를 갱신한다. 일·월 한도는 서버 설정이며 DB는 카운터의 음수 및 역전을 방지한다.

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `user_id` | `uuid` | NO | — | PK, FK | — |
| `usage_date` | `date` | NO | `'0001-01-01'::date` | — | — |
| `daily_attempts` | `integer` | NO | `0` | — | — |
| `monthly_attempts` | `integer` | NO | `0` | — | — |

| 제약조건 | 정의 |
| --- | --- |
| `exercise_video_usage_pkey` | `PRIMARY KEY (user_id)` |
| `exercise_video_usage_user_id_fkey` | `FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE` |
| `exercise_video_usage_check` | `CHECK ((monthly_attempts >= daily_attempts))` |
| `exercise_video_usage_daily_attempts_check` | `CHECK ((daily_attempts >= 0))` |

### `exercise_video_grant_guard`

영상 권한을 줄 때 잠그는 한 행입니다. 예약 계정을 뺀 PLUS는 동시에 3명까지입니다.

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `singleton` | `boolean` | NO | — | PK | 항상 TRUE인 단일 행 키. |
| `last_checked_at` | `timestamptz` | NO | `clock_timestamp()` | — | 마지막 확인 시각. |

| 제약조건 | 정의 |
| --- | --- |
| `exercise_video_grant_guard_pkey` | `PRIMARY KEY (singleton)` |
| `exercise_video_grant_guard_singleton_check` | `CHECK (singleton)` |

### `manufacturer`

장비 제조사입니다. 루틴 배치와 완료 세트의 선택적 장비 기록이 참조합니다.

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | NO | — | PK | 행 식별자. |
| `name` | `text` | NO | — | — | 표시 이름. |
| `is_active` | `boolean` | NO | `true` | — | 카탈로그 활성 여부. |
| `created_at` | `timestamptz` | NO | `CURRENT_TIMESTAMP` | — | 생성 시각. |
| `updated_at` | `timestamptz` | NO | `CURRENT_TIMESTAMP` | — | 마지막 갱신 시각. |
| `origin_region` | `text` | YES | — | — | DOMESTIC·FOREIGN. 미확정은 NULL. |
| `english_name` | `text` | YES | — | — | 영문 표기. |

| 제약조건 | 정의 |
| --- | --- |
| `manufacturer_pkey` | `PRIMARY KEY (id)` |
| `manufacturer_english_name_check` | `CHECK (((english_name <> ''::text) AND (english_name = btrim(english_name))))` |
| `manufacturer_name_check` | `CHECK ((name !~ '^[[:space:]]*$'::text))` |
| `manufacturer_origin_region_check` | `CHECK ((origin_region = ANY (ARRAY['DOMESTIC'::text, 'FOREIGN'::text])))` |

### `user_manufacturer_preferences`

계정별 제조사 선택 방식입니다. 행이 없으면 전체 선택이며 운동 초기화 후에도 유지됩니다.

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `user_id` | `uuid` | NO | — | PK, FK | 계정. |
| `use_all` | `boolean` | NO | — | — | 전체 선택 여부. |
| `version` | `bigint` | NO | — | — | 설정 버전. |

| 제약조건 | 정의 |
| --- | --- |
| `user_manufacturer_preferences_pkey` | `PRIMARY KEY (user_id)` |
| `user_manufacturer_preferences_user_id_fkey` | `FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE` |
| `user_manufacturer_preferences_version_check` | `CHECK ((version > 0))` |

### `user_selected_manufacturers`

직접 고른 제조사 목록입니다.

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `user_id` | `uuid` | NO | — | PK, FK | 계정. |
| `manufacturer_id` | `uuid` | NO | — | FK, PK | 고른 제조사. |

| 제약조건 | 정의 |
| --- | --- |
| `user_selected_manufacturers_pkey` | `PRIMARY KEY (user_id, manufacturer_id)` |
| `user_selected_manufacturers_manufacturer_id_fkey` | `FOREIGN KEY (manufacturer_id) REFERENCES manufacturer(id)` |
| `user_selected_manufacturers_user_id_fkey` | `FOREIGN KEY (user_id) REFERENCES user_manufacturer_preferences(user_id) ON DELETE CASCADE` |

### `cardio_activity_catalog`

유산소 카탈로그. 종류와 표시 분류를 가지며, V23에서 추가된 루틴 배치의 항목 참조 대상이다.

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | NO | — | PK | 행 식별자. |
| `category` | `text` | NO | — | — | 유산소 카탈로그 표시 분류. |
| `name` | `text` | NO | — | — | 표시 이름. |
| `kind` | `text` | NO | — | — | 유형 구분자. |
| `active` | `boolean` | NO | `true` | — | 유산소 항목 활성 여부. |

| 제약조건 | 정의 |
| --- | --- |
| `cardio_activity_catalog_pkey` | `PRIMARY KEY (id)` |
| `cardio_activity_catalog_category_check` | `CHECK ((category = ANY (ARRAY['RUNNING'::text, 'WALKING'::text, 'CYCLING'::text])))` |
| `cardio_activity_catalog_kind_check` | `CHECK ((kind = ANY (ARRAY['TREADMILL'::text, 'BIKE'::text, 'OUTDOOR'::text, 'STAIRS'::text, 'OTHER'::text])))` |

### `routines`

사용자·세대별 루틴 헤더입니다. 파일 가져오기 묶음의 첫 루틴 행에 요청 UUID, 해시, 최초 응답을 보관해 재시도를 확인합니다. 루틴을 지워도 이 확인은 유지됩니다.

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | NO | — | PK, UNIQUE | 행 식별자. |
| `user_id` | `uuid` | NO | — | FK, UNIQUE | 소유 계정 ID. |
| `data_generation` | `bigint` | NO | — | FK, UNIQUE | 소유 계정의 운동 데이터 세대. |
| `name` | `text` | NO | — | — | 표시 이름. |
| `version` | `bigint` | NO | `0` | — | 행 또는 이력의 버전. |
| `created_at` | `timestamptz` | NO | — | — | 생성 시각. |
| `updated_at` | `timestamptz` | NO | — | — | 마지막 갱신 시각. |
| `deleted_at` | `timestamptz` | YES | — | — | 논리 삭제 시각. |
| `tag` | `text` | YES | — | — | 루틴 분류 태그. |
| `import_request_id` | `uuid` | YES | — | — | 최초 가져오기 요청 UUID. |
| `import_request_hash` | `text` | YES | — | — | 정규화한 파일의 SHA-256 64자리 16진수. |
| `import_result` | `jsonb` | YES | — | — | 최초 응답의 루틴 ID 배열 및 메모 상태·건수. |

| 제약조건 | 정의 |
| --- | --- |
| `routines_pkey` | `PRIMARY KEY (id)` |
| `routines_user_id_data_generation_id_key` | `UNIQUE (user_id, data_generation, id)` |
| `routines_user_id_data_generation_fkey` | `FOREIGN KEY (user_id, data_generation) REFERENCES users(id, data_generation)` |
| `routine_import_metadata_check` | `CHECK ((((import_request_id IS NULL) AND (import_request_hash IS NULL) AND (import_result IS NULL)) OR ((import_request_id IS NOT NULL) AND (import_request_hash IS NOT NULL) AND (import_request_hash ~ '^[0-9a-f]{64}$'::text) AND (import_result IS NOT NULL) AND (jsonb_typeof(import_result) = 'object'::text))))` |
| `routines_data_generation_check` | `CHECK ((data_generation >= 0))` |
| `routines_name_check` | `CHECK ((name !~ '^[[:space:]]*$'::text))` |
| `routines_tag_check` | `CHECK ((tag = ANY (ARRAY['PUSH'::text, 'PULL'::text, 'LEGS'::text, 'FRONT'::text, 'BACK'::text, 'FULL'::text, 'UPPER'::text, 'LOWER'::text, 'CARDIO'::text, 'MIXED'::text])))` |
| `routines_version_check` | `CHECK ((version >= 0))` |

| 별도 인덱스 | 정의 |
| --- | --- |
| `routines_import_request_unique` | `CREATE UNIQUE INDEX routines_import_request_unique ON routines USING btree (user_id, data_generation, import_request_id) WHERE (import_request_id IS NOT NULL)` |

### `routine_weight_placements`

루틴의 근력 배치, 반복·세트 목표와 승인 중량. 제거한 배치는 삭제 시각으로 보존한다.

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | NO | — | PK, UNIQUE | 행 식별자. |
| `user_id` | `uuid` | NO | — | FK, UNIQUE | 소유 계정 ID. |
| `data_generation` | `bigint` | NO | — | FK, UNIQUE | 소유 계정의 운동 데이터 세대. |
| `routine_id` | `uuid` | NO | — | FK, UNIQUE | 소속 또는 연결 루틴 ID. |
| `standard_exercise_id` | `uuid` | NO | — | FK | 표준 근력 운동 ID. |
| `position` | `integer` | NO | — | — | 계획 내 배치 순서. |
| `set_count` | `integer` | NO | — | — | 계획 세트 수. |
| `min_reps` | `integer` | NO | — | — | 계획 반복 수 하한. |
| `max_reps` | `integer` | NO | — | — | 계획 반복 수 상한. |
| `initial_weight` | `numeric(20,6)` | NO | — | — | 배치 최초 중량(kg). |
| `approved_weight` | `numeric(20,6)` | NO | — | — | 배치의 현재 승인 중량(kg). |
| `created_at` | `timestamptz` | NO | — | — | 생성 시각. |
| `updated_at` | `timestamptz` | NO | — | — | 마지막 갱신 시각. |
| `deleted_at` | `timestamptz` | YES | — | — | 논리 삭제 시각. |
| `manufacturer_id` | `uuid` | YES | — | FK | 기록한 제조사 ID. |
| `load_type` | `text` | YES | — | — | 장비의 부하 방식. |

| 제약조건 | 정의 |
| --- | --- |
| `routine_weight_placements_pkey` | `PRIMARY KEY (id)` |
| `routine_weight_placements_user_id_data_generation_routine_i_key` | `UNIQUE (user_id, data_generation, routine_id, id)` |
| `routine_weight_placements_manufacturer_id_fkey` | `FOREIGN KEY (manufacturer_id) REFERENCES manufacturer(id)` |
| `routine_weight_placements_user_id_data_generation_routine__fkey` | `FOREIGN KEY (user_id, data_generation, routine_id) REFERENCES routines(user_id, data_generation, id)` |
| `routine_weight_standard_exercise_fk` | `FOREIGN KEY (standard_exercise_id) REFERENCES standard_exercise(id)` |
| `routine_weight_input_limits_check` | `CHECK (((initial_weight <= (1000)::numeric) AND (approved_weight <= (1000)::numeric) AND (set_count <= 100) AND (min_reps <= 999) AND (max_reps <= 999)))` |
| `routine_weight_placements_approved_weight_check` | `CHECK (((approved_weight >= (0)::numeric) AND (approved_weight < ('100000000000000'::bigint)::numeric)))` |
| `routine_weight_placements_check` | `CHECK ((max_reps >= min_reps))` |
| `routine_weight_placements_initial_weight_check` | `CHECK (((initial_weight >= (0)::numeric) AND (initial_weight < ('100000000000000'::bigint)::numeric)))` |
| `routine_weight_placements_load_type_check` | `CHECK (((load_type IS NULL) OR (load_type = ANY (ARRAY['PLATE'::text, 'STACK'::text, 'DUMBBELL'::text, 'BODYWEIGHT'::text]))))` |
| `routine_weight_placements_min_reps_check` | `CHECK ((min_reps > 0))` |
| `routine_weight_placements_position_check` | `CHECK (("position" >= 0))` |
| `routine_weight_placements_set_count_check` | `CHECK ((set_count > 0))` |

| 별도 인덱스 | 정의 |
| --- | --- |
| `routine_weight_active_position` | `CREATE UNIQUE INDEX routine_weight_active_position ON routine_weight_placements USING btree (routine_id, "position") WHERE (deleted_at IS NULL)` |

### `routine_cardio_placements`

루틴의 유산소 배치와 목표·장비 설정. 항목 선택과 별개로 계획 당시 이름·종류를 저장한다.

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | NO | — | PK | 행 식별자. |
| `user_id` | `uuid` | NO | — | FK | 소유 계정 ID. |
| `data_generation` | `bigint` | NO | — | FK | 소유 계정의 운동 데이터 세대. |
| `routine_id` | `uuid` | NO | — | FK | 소속 또는 연결 루틴 ID. |
| `position` | `integer` | NO | — | — | 계획 내 배치 순서. |
| `kind` | `text` | NO | — | — | 유형 구분자. |
| `name` | `text` | NO | — | — | 표시 이름. |
| `target_seconds` | `integer` | NO | — | — | 유산소 목표 활동 시간(초). |
| `target_distance` | `numeric(20,6)` | YES | — | — | 유산소 목표 거리(km). |
| `intensity_mode` | `text` | YES | — | — | 강도 입력 방식. |
| `intensity_value` | `numeric(20,6)` | YES | — | — | 방식에 따른 목표 강도 값. |
| `incline` | `numeric(20,6)` | YES | — | — | 경사 설정값. |
| `resistance` | `numeric(20,6)` | YES | — | — | 저항 설정값. |
| `created_at` | `timestamptz` | NO | — | — | 생성 시각. |
| `updated_at` | `timestamptz` | NO | — | — | 마지막 갱신 시각. |
| `deleted_at` | `timestamptz` | YES | — | — | 논리 삭제 시각. |
| `activity_id` | `uuid` | YES | — | FK | 선택한 유산소 카탈로그 항목 ID. |
| `standard_exercise_id` | `uuid` | YES | — | FK | 표준 운동 참조. |
| `heart_rate_min_bpm` | `integer` | YES | — | — | 목표 심박 하한. |
| `heart_rate_max_bpm` | `integer` | YES | — | — | 목표 심박 상한. |
| `cadence_min` | `integer` | YES | — | — | 목표 케이던스 하한. |
| `cadence_max` | `integer` | YES | — | — | 목표 케이던스 상한. |

| 제약조건 | 정의 |
| --- | --- |
| `routine_cardio_placements_pkey` | `PRIMARY KEY (id)` |
| `routine_cardio_placements_activity_id_fkey` | `FOREIGN KEY (activity_id) REFERENCES cardio_activity_catalog(id)` |
| `routine_cardio_placements_standard_exercise_id_fkey` | `FOREIGN KEY (standard_exercise_id) REFERENCES standard_exercise(id)` |
| `routine_cardio_placements_user_id_data_generation_routine__fkey` | `FOREIGN KEY (user_id, data_generation, routine_id) REFERENCES routines(user_id, data_generation, id)` |
| `routine_cardio_cadence_range` | `CHECK ((((kind = ANY (ARRAY['TREADMILL'::text, 'OUTDOOR'::text, 'BIKE'::text])) OR ((cadence_min IS NULL) AND (cadence_max IS NULL))) AND ((cadence_min IS NULL) OR ((cadence_min >= 1) AND (cadence_min <= 300))) AND ((cadence_max IS NULL) OR ((cadence_max >= 1) AND (cadence_max <= 300))) AND ((cadence_min IS NULL) OR (cadence_max IS NULL) OR (cadence_min <= cadence_max))))` |
| `routine_cardio_heart_rate_range` | `CHECK ((((heart_rate_min_bpm IS NULL) OR ((heart_rate_min_bpm >= 1) AND (heart_rate_min_bpm <= 250))) AND ((heart_rate_max_bpm IS NULL) OR ((heart_rate_max_bpm >= 1) AND (heart_rate_max_bpm <= 250))) AND ((heart_rate_min_bpm IS NULL) OR (heart_rate_max_bpm IS NULL) OR (heart_rate_min_bpm <= heart_rate_max_bpm))))` |
| `routine_cardio_no_target_heart_rate` | `CHECK (((heart_rate_min_bpm IS NULL) AND (heart_rate_max_bpm IS NULL)))` |
| `routine_cardio_placements_check` | `CHECK ((((intensity_mode IS NULL) AND (intensity_value IS NULL)) OR ((intensity_mode IS NOT NULL) AND (intensity_value IS NOT NULL) AND (((intensity_mode = 'SPEED'::text) AND ((intensity_value >= 0.1) AND (intensity_value <= (100)::numeric))) OR ((intensity_mode = 'PACE'::text) AND ((intensity_value >= 0.1) AND (intensity_value <= (120)::numeric)))))))` |
| `routine_cardio_placements_check1` | `CHECK (((kind = ANY (ARRAY['TREADMILL'::text, 'BIKE'::text, 'OUTDOOR'::text])) OR ((target_distance IS NULL) AND (intensity_mode IS NULL))))` |
| `routine_cardio_placements_check2` | `CHECK (((kind = 'TREADMILL'::text) OR (incline IS NULL)))` |
| `routine_cardio_placements_check3` | `CHECK (((kind = 'BIKE'::text) OR (resistance IS NULL)))` |
| `routine_cardio_placements_check4` | `CHECK (((standard_exercise_id IS NULL) OR (activity_id IS NOT NULL)))` |
| `routine_cardio_placements_incline_check` | `CHECK (((incline >= (0)::numeric) AND (incline <= (50)::numeric)))` |
| `routine_cardio_placements_kind_check` | `CHECK ((kind = ANY (ARRAY['TREADMILL'::text, 'BIKE'::text, 'OUTDOOR'::text, 'STAIRS'::text, 'OTHER'::text])))` |
| `routine_cardio_placements_name_check` | `CHECK (((name !~ '^[[:space:]]*$'::text) AND (char_length(name) <= 100)))` |
| `routine_cardio_placements_position_check` | `CHECK (("position" >= 0))` |
| `routine_cardio_placements_resistance_check` | `CHECK (((resistance >= (1)::numeric) AND (resistance <= (100)::numeric)))` |
| `routine_cardio_placements_target_distance_check` | `CHECK (((target_distance >= 0.001) AND (target_distance <= (1000)::numeric)))` |
| `routine_cardio_placements_target_seconds_check` | `CHECK (((target_seconds >= 1) AND (target_seconds <= 86400)))` |
| `routine_cardio_target_limits` | `CHECK ((((target_distance IS NULL) OR (target_distance <= (500)::numeric)) AND ((intensity_mode IS DISTINCT FROM 'PACE'::text) OR (intensity_value <= (60)::numeric)) AND ((resistance IS NULL) OR (activity_id IS DISTINCT FROM 'ca000000-0000-4000-8000-000000000008'::uuid))))` |

| 별도 인덱스 | 정의 |
| --- | --- |
| `routine_cardio_active_position` | `CREATE UNIQUE INDEX routine_cardio_active_position ON routine_cardio_placements USING btree (routine_id, "position") WHERE (deleted_at IS NULL)` |

### `routine_plan_history`

루틴 버전별 계획 JSON과 해당 버전의 삭제 여부. 과거 예정일 근거를 조회할 때 사용한다.

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `user_id` | `uuid` | NO | — | FK | 소유 계정 ID. |
| `data_generation` | `bigint` | NO | — | FK | 소유 계정의 운동 데이터 세대. |
| `routine_id` | `uuid` | NO | — | PK, FK | 소속 또는 연결 루틴 ID. |
| `routine_version` | `bigint` | NO | — | PK | 저장 당시 루틴 버전. |
| `recorded_at` | `timestamptz` | NO | — | — | 서버에 근거가 기록된 시각. |
| `deleted` | `boolean` | NO | — | — | 해당 루틴 이력 버전의 삭제 상태. |
| `plan` | `jsonb` | NO | — | — | 해당 버전의 루틴 계획 JSON. |

| 제약조건 | 정의 |
| --- | --- |
| `routine_plan_history_pkey` | `PRIMARY KEY (routine_id, routine_version)` |
| `routine_plan_history_user_id_data_generation_routine_id_fkey` | `FOREIGN KEY (user_id, data_generation, routine_id) REFERENCES routines(user_id, data_generation, id)` |
| `routine_plan_history_data_generation_check` | `CHECK ((data_generation >= 0))` |
| `routine_plan_history_plan_check` | `CHECK ((jsonb_typeof(plan) = 'object'::text))` |
| `routine_plan_history_routine_version_check` | `CHECK ((routine_version >= 0))` |

| 별도 인덱스 | 정의 |
| --- | --- |
| `routine_plan_history_scope` | `CREATE INDEX routine_plan_history_scope ON routine_plan_history USING btree (user_id, data_generation, recorded_at, routine_id, routine_version)` |

### `exercise_combination_memos`

계정·데이터 세대와 표준 운동·선택 제조사·선택 부하 방식 조합의 최신 기구 세팅 메모다. 제조사와 부하 방식이 NULL인 조합도 유일하다. [HTTP 계약](../api/workout-online-write.md#getput-apiv1exercise-combination-memosexerciseid)

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | NO | `gen_random_uuid()` | PK | — |
| `user_id` | `uuid` | NO | — | UNIQUE, FK | — |
| `data_generation` | `bigint` | NO | — | UNIQUE, FK | — |
| `exercise_id` | `uuid` | NO | — | FK, UNIQUE | — |
| `manufacturer_id` | `uuid` | YES | — | FK, UNIQUE | — |
| `load_type` | `text` | YES | — | UNIQUE | — |
| `text` | `text` | YES | — | — | — |
| `version` | `bigint` | NO | `0` | — | — |
| `updated_at` | `timestamptz` | YES | — | — | — |

| 제약조건 | 정의 |
| --- | --- |
| `exercise_combination_memos_pkey` | `PRIMARY KEY (id)` |
| `exercise_combination_memos_user_id_data_generation_exercise_key` | `UNIQUE NULLS NOT DISTINCT (user_id, data_generation, exercise_id, manufacturer_id, load_type)` |
| `exercise_combination_memos_exercise_id_fkey` | `FOREIGN KEY (exercise_id) REFERENCES standard_exercise(id)` |
| `exercise_combination_memos_manufacturer_id_fkey` | `FOREIGN KEY (manufacturer_id) REFERENCES manufacturer(id)` |
| `exercise_combination_memos_user_id_data_generation_fkey` | `FOREIGN KEY (user_id, data_generation) REFERENCES users(id, data_generation)` |
| `exercise_combination_memos_check` | `CHECK ((((version = 0) AND (text IS NULL) AND (updated_at IS NULL)) OR ((version > 0) AND (updated_at IS NOT NULL))))` |
| `exercise_combination_memos_load_type_check` | `CHECK ((load_type = ANY (ARRAY['PLATE'::text, 'STACK'::text, 'DUMBBELL'::text, 'BODYWEIGHT'::text])))` |
| `exercise_combination_memos_text_check` | `CHECK (((char_length(text) >= 1) AND (char_length(text) <= 500)))` |
| `exercise_combination_memos_version_check` | `CHECK ((version >= 0))` |

### `exercise_combination_memo_writers`

메모별 writer의 마지막 revision과 본문 해시를 기록한다. 같은 writer 요청의 재전송과 revision 충돌을 판정한다.

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `memo_id` | `uuid` | NO | — | FK, PK | — |
| `writer_id` | `uuid` | NO | — | PK | — |
| `last_revision` | `bigint` | NO | — | — | — |
| `body_hash` | `bytea` | NO | — | — | — |

| 제약조건 | 정의 |
| --- | --- |
| `exercise_combination_memo_writers_pkey` | `PRIMARY KEY (memo_id, writer_id)` |
| `exercise_combination_memo_writers_memo_id_fkey` | `FOREIGN KEY (memo_id) REFERENCES exercise_combination_memos(id) ON DELETE CASCADE` |
| `exercise_combination_memo_writers_body_hash_check` | `CHECK ((octet_length(body_hash) = 32))` |
| `exercise_combination_memo_writers_last_revision_check` | `CHECK ((last_revision > 0))` |

## 4. 주간 프리셋·일정·일별 판단

### `weekly_schedule_presets`

요일별 루틴 배정과 표시 순서, 자동 순환 포함 여부, 선택적 저장 이름을 가진 사용자·세대별 프리셋.

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `user_id` | `uuid` | NO | — | PK, UNIQUE, FK | 소유 계정 ID. |
| `data_generation` | `bigint` | NO | — | PK, UNIQUE, FK | 소유 계정의 운동 데이터 세대. |
| `id` | `uuid` | NO | — | PK | 행 식별자. |
| `display_order` | `smallint` | NO | — | UNIQUE | 계정 안에서의 프리셋 표시 순서. |
| `rotation_included` | `boolean` | NO | `false` | — | 자동 순환 후보 포함 여부. |
| `preset_version` | `bigint` | NO | `0` | — | 프리셋 편집 버전. |
| `assignments` | `jsonb` | NO | `'[]'::jsonb` | — | 요일과 루틴 ID 배정 배열(JSON). |
| `name` | `varchar(100)` | YES | — | — | 선택적 저장 이름. 이름의 유일성 제약은 없다. |

| 제약조건 | 정의 |
| --- | --- |
| `weekly_schedule_presets_pkey` | `PRIMARY KEY (user_id, data_generation, id)` |
| `weekly_schedule_presets_user_id_data_generation_display_ord_key` | `UNIQUE (user_id, data_generation, display_order) DEFERRABLE` |
| `weekly_schedule_presets_user_id_data_generation_fkey` | `FOREIGN KEY (user_id, data_generation) REFERENCES users(id, data_generation)` |
| `weekly_schedule_presets_assignments_check` | `CHECK ( CASE     WHEN (jsonb_typeof(assignments) = 'array'::text) THEN (jsonb_array_length(assignments) <= 7)     ELSE false END)` |
| `weekly_schedule_presets_display_order_check` | `CHECK (((display_order >= 1) AND (display_order <= 4)))` |
| `weekly_schedule_presets_name_check` | `CHECK (((name)::text !~ '^[[:space:]]*$'::text))` |
| `weekly_schedule_presets_preset_version_check` | `CHECK ((preset_version >= 0))` |

### `weekly_schedule_state`

사용자·세대별 현재 활성 프리셋과 순환 설정, 버전 및 다음 순환 시각. 프리셋을 소유자 범위로 참조한다.

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `user_id` | `uuid` | NO | — | PK, FK | 소유 계정 ID. |
| `data_generation` | `bigint` | NO | — | PK, FK | 소유 계정의 운동 데이터 세대. |
| `active_preset_id` | `uuid` | NO | — | FK | 현재 활성 프리셋 ID. |
| `auto_enabled` | `boolean` | NO | `false` | — | 자동 순환 설정. |
| `state_version` | `bigint` | NO | `0` | — | 사용자 주간 일정 구성 버전. |
| `next_rotation_at` | `timestamptz` | YES | — | — | 다음 순환의 현지 기준을 저장한 절대 시각. |

| 제약조건 | 정의 |
| --- | --- |
| `weekly_schedule_state_pkey` | `PRIMARY KEY (user_id, data_generation)` |
| `weekly_schedule_state_user_id_data_generation_active_prese_fkey` | `FOREIGN KEY (user_id, data_generation, active_preset_id) REFERENCES weekly_schedule_presets(user_id, data_generation, id)` |
| `weekly_schedule_state_check` | `CHECK ((auto_enabled OR (next_rotation_at IS NULL)))` |
| `weekly_schedule_state_state_version_check` | `CHECK ((state_version >= 0))` |

| 별도 인덱스 | 정의 |
| --- | --- |
| `weekly_schedule_state_due` | `CREATE INDEX weekly_schedule_state_due ON weekly_schedule_state USING btree (next_rotation_at, user_id, data_generation) WHERE (next_rotation_at IS NOT NULL)` |

### `weekly_schedule_versions`

실제로 적용된 주간 일정의 버전별 이력. V30의 프리셋 편집 상태와 별개로 보존한다.

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `user_id` | `uuid` | NO | — | PK, FK | 소유 계정 ID. |
| `data_generation` | `bigint` | NO | — | PK, FK | 소유 계정의 운동 데이터 세대. |
| `version` | `bigint` | NO | — | PK | 행 또는 이력의 버전. |
| `recorded_at` | `timestamptz` | NO | — | — | 서버에 근거가 기록된 시각. |
| `effective_from` | `date` | NO | — | — | 일정이 적용되는 첫 현지 날짜. |
| `time_zone` | `text` | NO | — | — | 해당 시점의 현지 시간대 ID. |
| `assignments` | `jsonb` | NO | — | — | 요일과 루틴 ID 배정 배열(JSON). |

| 제약조건 | 정의 |
| --- | --- |
| `weekly_schedule_versions_pkey` | `PRIMARY KEY (user_id, data_generation, version)` |
| `weekly_schedule_versions_user_id_data_generation_fkey` | `FOREIGN KEY (user_id, data_generation) REFERENCES users(id, data_generation)` |
| `weekly_schedule_versions_assignments_check` | `CHECK (((jsonb_typeof(assignments) = 'array'::text) AND (jsonb_array_length(assignments) <= 7)))` |
| `weekly_schedule_versions_data_generation_check` | `CHECK ((data_generation >= 0))` |
| `weekly_schedule_versions_time_zone_check` | `CHECK ((time_zone !~ '^[[:space:]]*$'::text))` |
| `weekly_schedule_versions_version_check` | `CHECK ((version > 0))` |

| 별도 인덱스 | 정의 |
| --- | --- |
| `weekly_schedule_effective` | `CREATE INDEX weekly_schedule_effective ON weekly_schedule_versions USING btree (user_id, data_generation, effective_from, version DESC)` |
| `weekly_schedule_recorded` | `CREATE INDEX weekly_schedule_recorded ON weekly_schedule_versions USING btree (user_id, data_generation, recorded_at, version DESC)` |

### `workout_calendar_control`

일별 판단의 기준 일정 버전, 현지 시간대와 검토 구간을 관리한다.

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `user_id` | `uuid` | NO | — | PK, FK | 소유 계정 ID. |
| `data_generation` | `bigint` | NO | — | PK, FK | 소유 계정의 운동 데이터 세대. |
| `time_zone` | `text` | NO | — | — | 해당 시점의 현지 시간대 ID. |
| `baseline_version` | `bigint` | NO | — | FK | 일별 검토의 기준 일정 버전. |
| `review_from_date` | `date` | NO | — | — | 일별 판단이 적용되는 시작 날짜. |
| `reviewed_through` | `date` | NO | — | — | 순차 검토를 진행한 마지막 날짜. |

| 제약조건 | 정의 |
| --- | --- |
| `workout_calendar_control_pkey` | `PRIMARY KEY (user_id, data_generation)` |
| `workout_calendar_control_user_id_data_generation_baseline__fkey` | `FOREIGN KEY (user_id, data_generation, baseline_version) REFERENCES weekly_schedule_versions(user_id, data_generation, version) DEFERRABLE INITIALLY DEFERRED` |
| `workout_calendar_control_user_id_data_generation_fkey` | `FOREIGN KEY (user_id, data_generation) REFERENCES users(id, data_generation)` |
| `workout_calendar_control_check` | `CHECK ((reviewed_through >= (review_from_date - 1)))` |

### `daily_training_assessments`

예정일의 최초 START·MISS 근거와 현재 재검토 상태. 최초 근거와 상태 갱신을 구분한다.

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `user_id` | `uuid` | NO | — | PK, FK | 소유 계정 ID. |
| `data_generation` | `bigint` | NO | — | PK, FK | 소유 계정의 운동 데이터 세대. |
| `workout_date` | `date` | NO | — | PK | 운동 또는 예정일의 현지 날짜. |
| `first_session_id` | `uuid` | YES | — | FK | 예정일의 첫 START 세션 ID. |
| `first_missed_at` | `timestamptz` | YES | — | — | 최초 MISS를 기록한 시각. |
| `missed_schedule_version` | `bigint` | YES | — | FK | 최초 MISS 당시 적용 일정 버전. |
| `missed_routine_id` | `uuid` | YES | — | FK | 최초 MISS 당시 예정 루틴 ID. |
| `missed_plan_version` | `bigint` | YES | — | — | 최초 MISS 당시 루틴 계획 버전. |
| `state` | `text` | NO | `'UNKNOWN'::text` | — | 처리 또는 판단 상태. |
| `revision` | `bigint` | NO | `0` | — | 저장된 판단의 개정 번호. |
| `needs_recheck` | `boolean` | NO | `true` | — | 후속 재검토 필요 여부. |
| `next_check_at` | `timestamptz` | YES | — | — | 다음 일별 판단을 검토할 시각. |
| `reviewed_at` | `timestamptz` | YES | — | — | 마지막 일별 검토 시각. |

| 제약조건 | 정의 |
| --- | --- |
| `daily_training_assessments_pkey` | `PRIMARY KEY (user_id, data_generation, workout_date)` |
| `daily_training_assessments_user_id_data_generation_first_s_fkey` | `FOREIGN KEY (user_id, data_generation, first_session_id) REFERENCES workout_sessions(user_id, data_generation, id)` |
| `daily_training_assessments_user_id_data_generation_fkey` | `FOREIGN KEY (user_id, data_generation) REFERENCES users(id, data_generation)` |
| `daily_training_assessments_user_id_data_generation_missed__fkey` | `FOREIGN KEY (user_id, data_generation, missed_schedule_version) REFERENCES weekly_schedule_versions(user_id, data_generation, version)` |
| `daily_training_assessments_user_id_data_generation_missed_fkey1` | `FOREIGN KEY (user_id, data_generation, missed_routine_id) REFERENCES routines(user_id, data_generation, id)` |
| `daily_training_assessments_check` | `CHECK (((first_missed_at IS NULL) OR ((missed_schedule_version IS NOT NULL) AND (missed_routine_id IS NOT NULL))))` |
| `daily_training_assessments_revision_check` | `CHECK ((revision >= 0))` |
| `daily_training_assessments_state_check` | `CHECK ((state = ANY (ARRAY['UNKNOWN'::text, 'PENDING_ACTIVE'::text, 'PERFORMED'::text, 'MISSED'::text, 'EMPTY'::text])))` |

| 별도 인덱스 | 정의 |
| --- | --- |
| `daily_training_recheck` | `CREATE INDEX daily_training_recheck ON daily_training_assessments USING btree (user_id, data_generation, workout_date) WHERE needs_recheck` |

## 5. 운동 세션·수행·정정·성장

### `workout_sessions`

세션의 원본 계획, 현재 적용 계획, 편집권, 스냅샷 재시도 근거 및 종료 상태. 원본 루틴·시작 일정·디로딩 임시 계획을 선택적으로 참조한다.

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | NO | — | PK, UNIQUE | 행 식별자. |
| `user_id` | `uuid` | NO | — | FK, UNIQUE | 소유 계정 ID. |
| `data_generation` | `bigint` | NO | — | FK, UNIQUE | 소유 계정의 운동 데이터 세대. |
| `source_routine_id` | `uuid` | YES | — | FK | 일반 세션의 원본 루틴 ID. |
| `status` | `text` | NO | `'ACTIVE'::text` | — | 행의 수명주기 상태. |
| `version` | `bigint` | NO | `0` | — | 행 또는 이력의 버전. |
| `started_at` | `timestamptz` | NO | — | — | 실제 시작 시각. |
| `workout_date` | `date` | NO | — | — | 운동 또는 예정일의 현지 날짜. |
| `started_time_zone` | `text` | NO | — | — | START 당시 현지 날짜를 결정한 시간대. |
| `started_device_id` | `uuid` | NO | — | — | START를 보낸 기기 ID. |
| `editor_device_id` | `uuid` | NO | — | — | 현재 편집권을 가진 기기 ID. |
| `writer_epoch` | `bigint` | NO | `0` | — | 편집권 세대. |
| `local_revision` | `bigint` | NO | `0` | — | 현재 편집권에서 승인한 로컬 revision. |
| `initial_plan_snapshot` | `jsonb` | NO | — | — | START 시 확정한 최초 계획 JSON. |
| `last_workout_synced_at` | `timestamptz` | NO | — | — | 마지막 운동 데이터 서버 동기화 시각. |
| `created_at` | `timestamptz` | NO | — | — | 생성 시각. |
| `updated_at` | `timestamptz` | NO | — | — | 마지막 갱신 시각. |
| `applied_plan_snapshot` | `jsonb` | NO | — | — | 현재 적용 또는 종료에 사용된 계획 JSON. |
| `last_snapshot_hash` | `text` | YES | — | — | 마지막 승인 스냅샷의 비교용 해시. |
| `last_snapshot_saved_at` | `timestamptz` | YES | — | — | 마지막 승인 스냅샷 저장 시각. |
| `ended_at` | `timestamptz` | YES | — | — | 운동을 종료했다고 제출한 시각. |
| `closed_at` | `timestamptz` | YES | — | — | 서버가 FINISH 또는 AUTO_CLOSED를 확정한 시각. |
| `completion_assessment_snapshot` | `jsonb` | YES | — | — | 최초 FINISH의 평가 JSON. |
| `deleted_at` | `timestamptz` | YES | — | — | 논리 삭제 시각. |
| `schedule_version_at_start` | `bigint` | YES | — | FK | START에 연결된 당시 일정 버전. |
| `deload_period_id` | `uuid` | YES | — | FK | 디로딩 세션이 속한 기간 ID. |
| `deload_plan_id` | `uuid` | YES | — | FK | 디로딩 세션이 참조한 임시 계획 ID. |
| `abandoned_at` | `timestamptz` | YES | — | — | 디로딩 세션을 포기 처리한 시각. |
| `completion_weight_review_snapshot` | `jsonb` | YES | — | — | V36. 최초 FINISH의 권고·추천값 봉인 JSON. |
| `weight_timing_snapshot` | `jsonb` | YES | — | — | V37. 웨이트 측정 완전성·시간 구간 JSON. |
| `original_combination_changed` | `boolean` | NO | `false` | — | 원래 조합에서 벗어난 수행 근거. |
| `workout_timeline` | `jsonb` | YES | — | — | 공식 시계의 활동 구간 스냅샷. |
| `timing_editor_started_at` | `timestamptz` | YES | — | — | 현 편집 구간의 시작 기준. |
| `timing_completed_at_checkpoint` | `boolean` | NO | `false` | — | 기록한 완료 체크포인트. |
| `had_deload_activity` | `boolean` | NO | `false` | — | 디로딩 수행이 있었던 세션 여부. |

| 제약조건 | 정의 |
| --- | --- |
| `workout_sessions_pkey` | `PRIMARY KEY (id)` |
| `workout_sessions_user_id_data_generation_id_key` | `UNIQUE (user_id, data_generation, id)` |
| `workout_deload_plan_scope` | `FOREIGN KEY (user_id, data_generation, deload_period_id, deload_plan_id) REFERENCES deload_temporary_plans(user_id, data_generation, period_id, id)` |
| `workout_sessions_user_id_data_generation_fkey` | `FOREIGN KEY (user_id, data_generation) REFERENCES users(id, data_generation)` |
| `workout_sessions_user_id_data_generation_source_routine_id_fkey` | `FOREIGN KEY (user_id, data_generation, source_routine_id) REFERENCES routines(user_id, data_generation, id)` |
| `workout_start_schedule_scope` | `FOREIGN KEY (user_id, data_generation, schedule_version_at_start) REFERENCES weekly_schedule_versions(user_id, data_generation, version)` |
| `workout_abandoned_empty` | `CHECK (((abandoned_at IS NULL) OR ((deload_period_id IS NOT NULL) AND (NOT had_deload_activity) AND (deleted_at IS NOT NULL) AND (status <> 'ACTIVE'::text))))` |
| `workout_deload_activity_scope` | `CHECK (((NOT had_deload_activity) OR (deload_period_id IS NOT NULL)))` |
| `workout_deload_membership_pair` | `CHECK (((deload_period_id IS NULL) = (deload_plan_id IS NULL)))` |
| `workout_sessions_abandoned_at_check` | `CHECK (((abandoned_at IS NULL) OR isfinite(abandoned_at)))` |
| `workout_sessions_applied_plan_snapshot_check` | `CHECK (((jsonb_typeof(applied_plan_snapshot) = 'object'::text) AND COALESCE(((applied_plan_snapshot -> 'schemaVersion'::text) = '2'::jsonb), false)))` |
| `workout_sessions_check` | `CHECK (((deleted_at IS NULL) OR (status = ANY (ARRAY['FINISHED'::text, 'AUTO_CLOSED'::text]))))` |
| `workout_sessions_check2` | `CHECK (((completion_weight_review_snapshot IS NULL) OR ((status = 'FINISHED'::text) AND (jsonb_typeof(completion_weight_review_snapshot) = 'object'::text))))` |
| `workout_sessions_closure_check` | `CHECK ((((status = 'ACTIVE'::text) AND (ended_at IS NULL) AND (closed_at IS NULL) AND (completion_assessment_snapshot IS NULL)) OR ((status = 'FINISHED'::text) AND (ended_at IS NOT NULL) AND (ended_at >= started_at) AND (closed_at IS NOT NULL) AND (completion_assessment_snapshot IS NOT NULL) AND (jsonb_typeof(completion_assessment_snapshot) = 'object'::text) AND COALESCE(((completion_assessment_snapshot -> 'schemaVersion'::text) = '2'::jsonb), false)) OR ((status = 'AUTO_CLOSED'::text) AND (ended_at IS NULL) AND (closed_at IS NOT NULL) AND (completion_assessment_snapshot IS NULL))))` |
| `workout_sessions_data_generation_check` | `CHECK ((data_generation >= 0))` |
| `workout_sessions_initial_plan_snapshot_check` | `CHECK (((jsonb_typeof(initial_plan_snapshot) = 'object'::text) AND COALESCE(((initial_plan_snapshot -> 'schemaVersion'::text) = '2'::jsonb), false)))` |
| `workout_sessions_last_snapshot_hash_check` | `CHECK ((last_snapshot_hash ~ '^[0-9a-f]{64}$'::text))` |
| `workout_sessions_local_revision_check` | `CHECK ((local_revision >= 0))` |
| `workout_sessions_status_check` | `CHECK ((status = ANY (ARRAY['ACTIVE'::text, 'FINISHED'::text, 'AUTO_CLOSED'::text])))` |
| `workout_sessions_version_check` | `CHECK ((version >= 0))` |
| `workout_sessions_writer_epoch_check` | `CHECK ((writer_epoch >= 0))` |
| `workout_source_kind` | `CHECK ((((deload_period_id IS NULL) AND (source_routine_id IS NOT NULL)) OR ((deload_period_id IS NOT NULL) AND (source_routine_id IS NULL) AND (schedule_version_at_start IS NULL))))` |
| `workout_timeline_shape` | `CHECK (((workout_timeline IS NULL) OR ((jsonb_typeof(workout_timeline) = 'object'::text) AND (workout_timeline ?& ARRAY['schemaVersion'::text, 'throughAt'::text, 'complete'::text, 'phases'::text]) AND ((workout_timeline -> 'schemaVersion'::text) = '1'::jsonb) AND (jsonb_typeof((workout_timeline -> 'throughAt'::text)) = 'string'::text) AND (jsonb_typeof((workout_timeline -> 'complete'::text)) = 'boolean'::text) AND (jsonb_typeof((workout_timeline -> 'phases'::text)) = 'array'::text) AND (jsonb_array_length((workout_timeline -> 'phases'::text)) <= 10000))))` |
| `workout_weight_timing_shape` | `CHECK (((weight_timing_snapshot IS NULL) OR ((jsonb_typeof(weight_timing_snapshot) = 'object'::text) AND ((weight_timing_snapshot ->> 'schemaVersion'::text) = '1'::text) AND (jsonb_typeof((weight_timing_snapshot -> 'complete'::text)) = 'boolean'::text) AND (jsonb_typeof((weight_timing_snapshot -> 'intervals'::text)) = 'array'::text))))` |

| 별도 인덱스 | 정의 |
| --- | --- |
| `workout_assessment_benchmark_source` | `CREATE INDEX workout_assessment_benchmark_source ON workout_sessions USING gin (completion_assessment_snapshot jsonb_path_ops) WHERE (deleted_at IS NULL)` |
| `workout_deload_activity` | `CREATE INDEX workout_deload_activity ON workout_sessions USING btree (user_id, data_generation, deload_period_id) WHERE had_deload_activity` |
| `workout_one_live_deload_plan` | `CREATE UNIQUE INDEX workout_one_live_deload_plan ON workout_sessions USING btree (deload_plan_id) WHERE ((deload_plan_id IS NOT NULL) AND (abandoned_at IS NULL))` |
| `workout_sessions_active_expiry` | `CREATE INDEX workout_sessions_active_expiry ON workout_sessions USING btree (last_workout_synced_at, id) WHERE (status = 'ACTIVE'::text)` |
| `workout_sessions_closed_record_date` | `CREATE INDEX workout_sessions_closed_record_date ON workout_sessions USING btree (user_id, data_generation, workout_date, id) WHERE ((deleted_at IS NULL) AND (status = ANY (ARRAY['FINISHED'::text, 'AUTO_CLOSED'::text])))` |
| `workout_sessions_closed_record_order` | `CREATE INDEX workout_sessions_closed_record_order ON workout_sessions USING btree (user_id, data_generation, COALESCE(ended_at, closed_at) DESC, id DESC) WHERE ((deleted_at IS NULL) AND (status = ANY (ARRAY['FINISHED'::text, 'AUTO_CLOSED'::text])))` |
| `workout_sessions_one_active_user` | `CREATE UNIQUE INDEX workout_sessions_one_active_user ON workout_sessions USING btree (user_id) WHERE (status = 'ACTIVE'::text)` |
| `workout_sessions_recent_finished` | `CREATE INDEX workout_sessions_recent_finished ON workout_sessions USING btree (user_id, data_generation, ended_at DESC, id) WHERE ((status = 'FINISHED'::text) AND (deleted_at IS NULL) AND (ended_at IS NOT NULL))` |

### `session_exercises`

세션 안의 웨이트·유산소 항목 식별자와 당시 이름. 기존 미연결 유산소의 표준 운동 UUID는 NULL이다.

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | NO | — | PK, UNIQUE | 행 식별자. |
| `session_id` | `uuid` | NO | — | UNIQUE, FK | 소속 세션 ID. |
| `user_id` | `uuid` | NO | — | FK | 소유 계정 ID. |
| `data_generation` | `bigint` | NO | — | FK | 소유 계정의 운동 데이터 세대. |
| `kind` | `text` | NO | — | UNIQUE, FK | 유형 구분자. |
| `standard_exercise_id` | `uuid` | YES | — | FK | 웨이트 또는 유산소의 표준 운동 UUID. |
| `name_at_addition` | `text` | YES | — | — | 세션에 추가할 때 보존한 이름. |
| `cardio_activity_id` | `uuid` | YES | — | FK | 신규 연결 유산소의 기존 기록 설정 ID. |
| `cardio_kind` | `text` | YES | — | — | 새 유산소 선택 당시의 측정 종류. |
| `replaces_initial_exercise_id` | `uuid` | YES | — | FK | 대체하는 최초 운동 슬롯 참조. |
| `replacement_classification` | `jsonb` | YES | — | — | 대체 인정의 당시 분류 근거. |

| 제약조건 | 정의 |
| --- | --- |
| `session_exercises_pkey` | `PRIMARY KEY (id)` |
| `session_exercises_session_id_id_kind_key` | `UNIQUE (session_id, id, kind)` |
| `session_exercise_standard_exercise_fk` | `FOREIGN KEY (standard_exercise_id) REFERENCES standard_exercise(id)` |
| `session_exercises_cardio_activity_id_fkey` | `FOREIGN KEY (cardio_activity_id) REFERENCES cardio_activity_catalog(id)` |
| `session_exercises_user_id_data_generation_session_id_fkey` | `FOREIGN KEY (user_id, data_generation, session_id) REFERENCES workout_sessions(user_id, data_generation, id)` |
| `session_replacement_same_session` | `FOREIGN KEY (session_id, replaces_initial_exercise_id, kind) REFERENCES session_exercises(session_id, id, kind)` |
| `session_exercises_cardio_kind_check` | `CHECK ((cardio_kind = ANY (ARRAY['TREADMILL'::text, 'BIKE'::text, 'OUTDOOR'::text, 'STAIRS'::text, 'OTHER'::text])))` |
| `session_exercises_check` | `CHECK ((((kind = 'WEIGHT'::text) AND (standard_exercise_id IS NOT NULL) AND (cardio_activity_id IS NULL) AND (cardio_kind IS NULL)) OR ((kind = 'CARDIO'::text) AND (((standard_exercise_id IS NULL) AND (cardio_activity_id IS NULL) AND (cardio_kind IS NULL) AND (name_at_addition IS NULL)) OR ((standard_exercise_id IS NOT NULL) AND (cardio_activity_id IS NOT NULL) AND (cardio_kind IS NOT NULL) AND (name_at_addition IS NOT NULL))))))` |
| `session_exercises_kind_check` | `CHECK ((kind = ANY (ARRAY['WEIGHT'::text, 'CARDIO'::text])))` |
| `session_replacement_weight_evidence` | `CHECK ((((replaces_initial_exercise_id IS NULL) AND (replacement_classification IS NULL)) OR ((kind = 'WEIGHT'::text) AND (replaces_initial_exercise_id IS NOT NULL) AND (replaces_initial_exercise_id <> id) AND (replacement_classification IS NOT NULL) AND (jsonb_typeof(replacement_classification) = 'object'::text))))` |

| 별도 인덱스 | 정의 |
| --- | --- |
| `session_exercises_recent_weight` | `CREATE INDEX session_exercises_recent_weight ON session_exercises USING btree (user_id, data_generation, session_id, standard_exercise_id, id) WHERE (kind = 'WEIGHT'::text)` |

### `performed_sets`

완료한 근력 세트와 당시 중량·승인·장비 근거. 삭제 시각과 선택 맨몸 추가 부하를 보존한다.

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | NO | — | PK | 행 식별자. |
| `session_id` | `uuid` | NO | — | FK | 소속 세션 ID. |
| `session_exercise_id` | `uuid` | YES | — | FK | 소속 세션의 근력 항목 ID. |
| `kind` | `text` | NO | `'WEIGHT'::text` | FK | 유형 구분자. |
| `ordinal` | `integer` | NO | — | — | 항목 안의 세트 순번. |
| `weight` | `numeric(20,6)` | NO | — | — | 실제 수행 중량(kg). |
| `reps` | `integer` | NO | — | — | 실제 수행 반복 수. |
| `completed_at` | `timestamptz` | NO | — | — | 세트 완료 시각. |
| `context_kind` | `text` | NO | — | — | 완료 시 선택한 승인 중량 문맥 종류. |
| `approval_request_id` | `uuid` | YES | — | FK | 연결된 중량 승인 요청 ID. |
| `approval_state_at_recording` | `text` | NO | — | — | 완료 기록 시점의 승인 상태. |
| `approved_weight_at_recording` | `numeric(20,6)` | YES | — | — | 완료 기록 시점의 승인 중량(kg). |
| `deleted_at` | `timestamptz` | YES | — | — | 논리 삭제 시각. |
| `manufacturer_id` | `uuid` | YES | — | FK | 기록한 제조사 ID. |
| `load_type` | `text` | YES | — | — | 장비의 부하 방식. |
| `bodyweight_load` | `jsonb` | YES | — | — | 선택 맨몸 추가 부하 정보(JSON). |

| 제약조건 | 정의 |
| --- | --- |
| `performed_sets_pkey` | `PRIMARY KEY (id)` |
| `performed_set_session` | `FOREIGN KEY (session_id) REFERENCES workout_sessions(id)` |
| `performed_sets_manufacturer_id_fkey` | `FOREIGN KEY (manufacturer_id) REFERENCES manufacturer(id)` |
| `performed_sets_session_id_session_exercise_id_approval_req_fkey` | `FOREIGN KEY (session_id, session_exercise_id, approval_request_id) REFERENCES session_weight_approval_requests(session_id, session_exercise_id, id)` |
| `performed_sets_session_id_session_exercise_id_kind_fkey` | `FOREIGN KEY (session_id, session_exercise_id, kind) REFERENCES session_exercises(session_id, id, kind)` |
| `performed_set_input_limits_check` | `CHECK (((reps <= 999) AND (weight <= (1000)::numeric) AND ((approved_weight_at_recording IS NULL) OR (approved_weight_at_recording <= (1000)::numeric))))` |
| `performed_set_live_placement` | `CHECK (((deleted_at IS NOT NULL) OR (session_exercise_id IS NOT NULL)))` |
| `performed_sets_approval_state_at_recording_check` | `CHECK ((approval_state_at_recording = ANY (ARRAY['INITIAL_APPROVED'::text, 'APPLIED'::text, 'PENDING'::text, 'NOT_APPLIED'::text, 'TODAY_ONLY'::text, 'UNVERIFIED'::text])))` |
| `performed_sets_approved_weight_at_recording_check` | `CHECK (((approved_weight_at_recording >= (0)::numeric) AND (approved_weight_at_recording < ('100000000000000'::bigint)::numeric)))` |
| `performed_sets_bodyweight_load_check` | `CHECK ( CASE     WHEN (load_type IS DISTINCT FROM 'BODYWEIGHT'::text) THEN (bodyweight_load IS NULL)     WHEN ((jsonb_typeof(bodyweight_load) = 'object'::text) AND ((bodyweight_load - 'additionalWeightKg'::text) = '{}'::jsonb) AND (jsonb_typeof((bodyweight_load -> 'additionalWeightKg'::text)) = 'string'::text) AND ((bodyweight_load ->> 'additionalWeightKg'::text) ~ '^(0\|[1-9][0-9]{0,3})(\.[0-9]{0,5}[1-9])?$'::text)) THEN (((bodyweight_load ->> 'additionalWeightKg'::text))::numeric <= (1000)::numeric)     ELSE false END)` |
| `performed_sets_check` | `CHECK (((context_kind = 'APPROVAL_REQUEST'::text) = (approval_request_id IS NOT NULL)))` |
| `performed_sets_check1` | `CHECK ((((context_kind = 'INITIAL_APPROVED'::text) AND (approval_state_at_recording = 'INITIAL_APPROVED'::text) AND (approved_weight_at_recording IS NOT NULL)) OR ((context_kind = 'TODAY_ONLY'::text) AND (approval_state_at_recording = 'TODAY_ONLY'::text) AND (approved_weight_at_recording IS NULL)) OR ((context_kind = 'UNVERIFIED'::text) AND (approval_state_at_recording = 'UNVERIFIED'::text) AND (approved_weight_at_recording IS NULL)) OR ((context_kind = 'APPROVAL_REQUEST'::text) AND (approval_state_at_recording = ANY (ARRAY['APPLIED'::text, 'PENDING'::text, 'NOT_APPLIED'::text])) AND ((approval_state_at_recording = 'APPLIED'::text) = (approved_weight_at_recording IS NOT NULL)))))` |
| `performed_sets_context_kind_check` | `CHECK ((context_kind = ANY (ARRAY['INITIAL_APPROVED'::text, 'APPROVAL_REQUEST'::text, 'TODAY_ONLY'::text, 'UNVERIFIED'::text])))` |
| `performed_sets_kind_check` | `CHECK ((kind = 'WEIGHT'::text))` |
| `performed_sets_load_type_check` | `CHECK (((load_type IS NULL) OR (load_type = ANY (ARRAY['PLATE'::text, 'STACK'::text, 'DUMBBELL'::text, 'BODYWEIGHT'::text]))))` |
| `performed_sets_ordinal_check` | `CHECK ((ordinal > 0))` |
| `performed_sets_reps_check` | `CHECK ((reps > 0))` |
| `performed_sets_weight_check` | `CHECK (((weight >= (0)::numeric) AND (weight < ('100000000000000'::bigint)::numeric)))` |

| 별도 인덱스 | 정의 |
| --- | --- |
| `performed_sets_active_ordinal` | `CREATE UNIQUE INDEX performed_sets_active_ordinal ON performed_sets USING btree (session_exercise_id, ordinal) WHERE (deleted_at IS NULL)` |
| `performed_sets_recent_weight` | `CREATE INDEX performed_sets_recent_weight ON performed_sets USING btree (session_id, manufacturer_id, load_type, completed_at DESC, ordinal DESC, id) WHERE ((kind = 'WEIGHT'::text) AND (deleted_at IS NULL))` |
| `performed_sets_session` | `CREATE INDEX performed_sets_session ON performed_sets USING btree (session_id)` |

### `cardio_results`

유산소 실제 수행과 선택 측정값입니다. 완료 행의 `active_ms`는 1,000의 배수(정수 초)이며, 건너뛴 행의 측정값은 NULL입니다.

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | NO | — | PK | 행 식별자. |
| `session_id` | `uuid` | NO | — | FK | 소속 세션 ID. |
| `session_activity_id` | `uuid` | YES | — | FK | 소속 세션의 유산소 항목 ID. |
| `kind` | `text` | NO | `'CARDIO'::text` | FK | 유형 구분자. |
| `status` | `text` | NO | — | — | 행의 수명주기 상태. |
| `started_at` | `timestamptz` | YES | — | — | 실제 시작 시각. |
| `occurred_at` | `timestamptz` | NO | — | — | 실제 사건 시각. |
| `timer_ms` | `bigint` | YES | — | — | 타이머로 잰 시간(밀리초). |
| `active_ms` | `bigint` | YES | — | — | 실제 활동 시간(밀리초). |
| `corrected` | `boolean` | YES | — | — | 활동 시간을 수정했는지 나타내는 값. |
| `distance` | `numeric(20,6)` | YES | — | — | 저장된 실제 거리(km). |
| `average_bpm` | `integer` | YES | — | — | 평균 심박수(bpm). |
| `deleted_at` | `timestamptz` | YES | — | — | 논리 삭제 시각. |
| `measurement` | `jsonb` | YES | — | — | 선택 실제 속도 및 거리 출처 정보(JSON). |

| 제약조건 | 정의 |
| --- | --- |
| `cardio_results_pkey` | `PRIMARY KEY (id)` |
| `cardio_result_session` | `FOREIGN KEY (session_id) REFERENCES workout_sessions(id)` |
| `cardio_results_session_id_session_activity_id_kind_fkey` | `FOREIGN KEY (session_id, session_activity_id, kind) REFERENCES session_exercises(session_id, id, kind)` |
| `cardio_measurement_shape` | `CHECK (((measurement IS NULL) OR ((status = 'COMPLETED'::text) AND (jsonb_typeof(measurement) = 'object'::text) AND (measurement ?& ARRAY['actualSpeedKmh'::text, 'distanceSource'::text]) AND ((measurement - ARRAY['actualSpeedKmh'::text, 'distanceSource'::text, 'actualInclinePercent'::text]) = '{}'::jsonb) AND CASE     WHEN ((measurement -> 'actualSpeedKmh'::text) = 'null'::jsonb) THEN true     WHEN ((jsonb_typeof((measurement -> 'actualSpeedKmh'::text)) = 'string'::text) AND ((measurement ->> 'actualSpeedKmh'::text) ~ '^(0\|[1-9][0-9]{0,2})([.][0-9]{0,5}[1-9])?$'::text)) THEN (((measurement ->> 'actualSpeedKmh'::text))::numeric <= (100)::numeric)     ELSE false END AND CASE     WHEN ((measurement ->> 'actualInclinePercent'::text) IS NULL) THEN true     WHEN ((jsonb_typeof((measurement -> 'actualInclinePercent'::text)) = 'string'::text) AND ((measurement ->> 'actualInclinePercent'::text) ~ '^(0\|[1-9][0-9]?)([.][0-9]{0,5}[1-9])?$'::text)) THEN (((measurement ->> 'actualInclinePercent'::text))::numeric <= (50)::numeric)     ELSE false END AND (((measurement ->> 'distanceSource'::text) IS NULL) OR (((measurement ->> 'distanceSource'::text) = ANY (ARRAY['MANUAL'::text, 'CALCULATED'::text])) AND (distance IS NOT NULL))))))` |
| `cardio_result_live_placement` | `CHECK (((deleted_at IS NOT NULL) OR (session_activity_id IS NOT NULL)))` |
| `cardio_results_active_ms_check` | `CHECK (((active_ms >= 1) AND (active_ms <= 86400000)))` |
| `cardio_results_average_bpm_check` | `CHECK (((average_bpm >= 20) AND (average_bpm <= 300)))` |
| `cardio_results_bpm_limit` | `CHECK (((average_bpm >= 20) AND (average_bpm <= 250)))` |
| `cardio_results_check` | `CHECK (((started_at IS NULL) OR (occurred_at >= started_at)))` |
| `cardio_results_completion_check` | `CHECK ((((status = 'COMPLETED'::text) AND (started_at IS NOT NULL) AND (timer_ms IS NOT NULL) AND (active_ms IS NOT NULL) AND (corrected IS NOT NULL) AND ((active_ms % (1000)::bigint) = 0) AND (corrected OR ((timer_ms <= 86400000) AND (active_ms = (((timer_ms + 500) / 1000) * 1000))))) OR ((status = 'SKIPPED'::text) AND (timer_ms IS NULL) AND (active_ms IS NULL) AND (corrected IS NULL) AND (distance IS NULL) AND (average_bpm IS NULL))))` |
| `cardio_results_distance_check` | `CHECK ( CASE     WHEN ((measurement ->> 'distanceSource'::text) = 'CALCULATED'::text) THEN (((measurement ->> 'actualSpeedKmh'::text) IS NOT NULL) AND (distance IS NOT NULL) AND ((distance >= (0)::numeric) AND (distance <= (500)::numeric)) AND (distance = round(((((measurement ->> 'actualSpeedKmh'::text))::numeric * (active_ms)::numeric) / (3600000)::numeric), 6)))     ELSE ((distance IS NULL) OR ((distance >= 0.001) AND (distance <= (500)::numeric))) END)` |
| `cardio_results_kind_check` | `CHECK ((kind = 'CARDIO'::text))` |
| `cardio_results_status_check` | `CHECK ((status = ANY (ARRAY['COMPLETED'::text, 'SKIPPED'::text])))` |
| `cardio_results_timer_ms_check` | `CHECK (((timer_ms >= 0) AND (timer_ms <= '9007199254740991'::bigint)))` |

| 별도 인덱스 | 정의 |
| --- | --- |
| `cardio_results_active_activity` | `CREATE UNIQUE INDEX cardio_results_active_activity ON cardio_results USING btree (session_activity_id) WHERE (deleted_at IS NULL)` |
| `cardio_results_session` | `CREATE INDEX cardio_results_session ON cardio_results USING btree (session_id)` |

### `session_weight_approval_requests`

세션 항목별 명시 중량 승인 요청과 처리 결과. 이전 요청과 해결 요청은 같은 세션·항목 안에서 참조한다.

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | NO | — | UNIQUE, PK | 행 식별자. |
| `session_id` | `uuid` | NO | — | FK, UNIQUE | 소속 세션 ID. |
| `session_exercise_id` | `uuid` | NO | — | FK, UNIQUE | 소속 세션의 근력 항목 ID. |
| `kind` | `text` | NO | `'WEIGHT'::text` | FK | 유형 구분자. |
| `sequence` | `bigint` | NO | — | UNIQUE | 세션 운동 안의 요청 순번. |
| `previous_request_id` | `uuid` | YES | — | FK | 선행 승인 요청 ID. |
| `expected_routine_version` | `bigint` | NO | — | — | 제출이 기대한 루틴 버전. |
| `previous_weight` | `numeric(20,6)` | NO | — | — | 변경 전 중량(kg). |
| `next_weight` | `numeric(20,6)` | NO | — | — | 변경 후 중량(kg). |
| `occurred_at` | `timestamptz` | NO | — | — | 실제 사건 시각. |
| `status` | `text` | NO | — | — | 행의 수명주기 상태. |
| `reason` | `text` | YES | — | — | 처리 사유. |
| `routine_version_before` | `bigint` | YES | — | — | 승인 처리 직전 루틴 버전. |
| `routine_version_after` | `bigint` | YES | — | — | 승인 처리 직후 루틴 버전. |
| `resolved_at` | `timestamptz` | YES | — | — | 승인 요청을 해결한 시각. |
| `resolved_by_request_id` | `uuid` | YES | — | FK | 요청을 해결한 후속 요청 ID. |
| `created_after_closure` | `boolean` | NO | `false` | — | 세션 종료 후에 만들어진 요청인지 나타내는 값. |
| `final_review` | `boolean` | NO | `false` | — | V36. 종료 검토의 명시 승인 여부. true면 종료 후 APPLIED이며 같은 세션 종목당 1건. |
| `expected_approval_event_id` | `uuid` | YES | — | FK | 정정 및 승인 경쟁을 확인하는 예상 승인 사건. |

| 제약조건 | 정의 |
| --- | --- |
| `session_weight_approval_requests_pkey` | `PRIMARY KEY (id)` |
| `session_weight_approval_reque_session_id_session_exercise__key1` | `UNIQUE (session_id, session_exercise_id, sequence)` |
| `session_weight_approval_reque_session_id_session_exercise_i_key` | `UNIQUE (session_id, session_exercise_id, id)` |
| `session_weight_approval_requ_session_id_session_exercise__fkey1` | `FOREIGN KEY (session_id, session_exercise_id, previous_request_id) REFERENCES session_weight_approval_requests(session_id, session_exercise_id, id)` |
| `session_weight_approval_requ_session_id_session_exercise__fkey2` | `FOREIGN KEY (session_id, session_exercise_id, resolved_by_request_id) REFERENCES session_weight_approval_requests(session_id, session_exercise_id, id)` |
| `session_weight_approval_reque_session_id_session_exercise__fkey` | `FOREIGN KEY (session_id, session_exercise_id, kind) REFERENCES session_exercises(session_id, id, kind)` |
| `session_weight_approval_request_expected_approval_event_id_fkey` | `FOREIGN KEY (expected_approval_event_id) REFERENCES progress_change_events(id)` |
| `session_weight_approval_requests_check` | `CHECK ((((status = 'APPLIED'::text) AND (reason IS NULL) AND (routine_version_before IS NOT NULL) AND (routine_version_after IS NOT NULL) AND (routine_version_before >= 0) AND (routine_version_after >= routine_version_before) AND (resolved_at IS NULL) AND (resolved_by_request_id IS NULL)) OR ((status = 'PENDING'::text) AND (reason IS NOT NULL) AND (routine_version_before IS NULL) AND (routine_version_after IS NULL) AND (resolved_at IS NULL) AND (resolved_by_request_id IS NULL)) OR ((status = 'NOT_APPLIED'::text) AND (reason IS NOT NULL) AND (reason = ANY (ARRAY['KEPT_CURRENT'::text, 'REAPPROVED'::text])) AND (routine_version_before IS NULL) AND (routine_version_after IS NULL) AND (resolved_at IS NOT NULL) AND ((reason = 'REAPPROVED'::text) = (resolved_by_request_id IS NOT NULL)))))` |
| `session_weight_approval_requests_check1` | `CHECK (((NOT final_review) OR (created_after_closure AND (status = 'APPLIED'::text))))` |
| `session_weight_approval_requests_expected_routine_version_check` | `CHECK ((expected_routine_version >= 0))` |
| `session_weight_approval_requests_kind_check` | `CHECK ((kind = 'WEIGHT'::text))` |
| `session_weight_approval_requests_next_weight_check` | `CHECK (((next_weight >= (0)::numeric) AND (next_weight < ('100000000000000'::bigint)::numeric)))` |
| `session_weight_approval_requests_previous_weight_check` | `CHECK (((previous_weight >= (0)::numeric) AND (previous_weight < ('100000000000000'::bigint)::numeric)))` |
| `session_weight_approval_requests_sequence_check` | `CHECK ((sequence > 0))` |
| `session_weight_approval_requests_status_check` | `CHECK ((status = ANY (ARRAY['APPLIED'::text, 'PENDING'::text, 'NOT_APPLIED'::text])))` |
| `workout_approval_input_limits_check` | `CHECK (((previous_weight <= (1000)::numeric) AND (next_weight <= (1000)::numeric)))` |

| 별도 인덱스 | 정의 |
| --- | --- |
| `session_one_final_review_approval` | `CREATE UNIQUE INDEX session_one_final_review_approval ON session_weight_approval_requests USING btree (session_id, session_exercise_id) WHERE final_review` |

### `progress_change_events`

루틴 배치의 공식 승인 중량 변경 사건. 배치 소유권과 승인 출처를 보존한다.

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | NO | — | PK | 행 식별자. |
| `user_id` | `uuid` | NO | — | FK | 소유 계정 ID. |
| `data_generation` | `bigint` | NO | — | FK | 소유 계정의 운동 데이터 세대. |
| `routine_id` | `uuid` | NO | — | FK | 소속 또는 연결 루틴 ID. |
| `placement_id` | `uuid` | NO | — | FK | 변경된 근력 루틴 배치 ID. |
| `routine_name` | `text` | NO | — | — | 변경 사건 당시 루틴 이름. |
| `exercise_name` | `text` | NO | — | — | 변경 사건 당시 운동 이름. |
| `previous_weight` | `numeric(20,6)` | NO | — | — | 변경 전 중량(kg). |
| `next_weight` | `numeric(20,6)` | NO | — | — | 변경 후 중량(kg). |
| `occurred_at` | `timestamptz` | NO | — | — | 실제 사건 시각. |
| `recorded_at` | `timestamptz` | NO | — | — | 서버에 근거가 기록된 시각. |
| `source` | `text` | NO | — | — | 중량 변경 사건의 출처. |
| `session_id` | `uuid` | YES | — | FK | 소속 세션 ID. |
| `session_exercise_id` | `uuid` | YES | — | FK | 소속 세션의 근력 항목 ID. |
| `approval_request_id` | `uuid` | YES | — | UNIQUE, FK | 연결된 중량 승인 요청 ID. |
| `approval_order` | `bigint` | YES | `nextval('progress_change_approval_order'::regclass)` | — | 동일 문맥 승인 사건 순서. |

| 제약조건 | 정의 |
| --- | --- |
| `progress_change_events_pkey` | `PRIMARY KEY (id)` |
| `progress_change_events_approval_request_id_key` | `UNIQUE (approval_request_id)` |
| `progress_change_events_session_id_session_exercise_id_appr_fkey` | `FOREIGN KEY (session_id, session_exercise_id, approval_request_id) REFERENCES session_weight_approval_requests(session_id, session_exercise_id, id)` |
| `progress_change_events_user_id_data_generation_routine_id__fkey` | `FOREIGN KEY (user_id, data_generation, routine_id, placement_id) REFERENCES routine_weight_placements(user_id, data_generation, routine_id, id)` |
| `progress_change_events_check` | `CHECK ((previous_weight <> next_weight))` |
| `progress_change_events_next_weight_check` | `CHECK (((next_weight >= (0)::numeric) AND (next_weight < ('100000000000000'::bigint)::numeric)))` |
| `progress_change_events_previous_weight_check` | `CHECK (((previous_weight >= (0)::numeric) AND (previous_weight < ('100000000000000'::bigint)::numeric)))` |
| `progress_change_input_limits_check` | `CHECK (((previous_weight <= (1000)::numeric) AND (next_weight <= (1000)::numeric)))` |
| `progress_change_session_scope` | `CHECK ((((session_id IS NULL) AND (session_exercise_id IS NULL) AND (approval_request_id IS NULL) AND (source = ANY (ARRAY['ROUTINE_EDITOR'::text, 'WORKOUT'::text]))) OR ((source = 'WORKOUT'::text) AND (session_id IS NOT NULL) AND (session_exercise_id IS NOT NULL) AND (approval_request_id IS NOT NULL))))` |

| 별도 인덱스 | 정의 |
| --- | --- |
| `progress_change_events_session` | `CREATE INDEX progress_change_events_session ON progress_change_events USING btree (session_id) WHERE (session_id IS NOT NULL)` |
| `progress_change_latest_approval` | `CREATE INDEX progress_change_latest_approval ON progress_change_events USING btree (user_id, data_generation, routine_id, placement_id, approval_order DESC NULLS LAST, recorded_at DESC, id DESC)` |

### `record_change_events`

수행 기록의 정정·삭제 이력과 변경 전후 JSON. 세션 FK와 대상 종류·UUID를 함께 저장한다.

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | NO | — | PK | 행 식별자. |
| `session_id` | `uuid` | NO | — | FK | 소속 세션 ID. |
| `record_kind` | `text` | NO | — | — | 정정 또는 삭제 대상의 기록 유형. |
| `record_id` | `uuid` | NO | — | — | 대상 기록 UUID. |
| `change_kind` | `text` | NO | — | — | 감사 사건의 조작 유형. |
| `before_value` | `jsonb` | YES | — | — | 조작 전 기록 JSON. |
| `after_value` | `jsonb` | YES | — | — | 조작 후 기록 JSON. |
| `recorded_at` | `timestamptz` | NO | — | — | 서버에 근거가 기록된 시각. |
| `change_context` | `jsonb` | YES | — | — | 정정·삭제·복구의 처리 문맥. |

| 제약조건 | 정의 |
| --- | --- |
| `record_change_events_pkey` | `PRIMARY KEY (id)` |
| `record_change_events_session_id_fkey` | `FOREIGN KEY (session_id) REFERENCES workout_sessions(id)` |
| `record_change_events_change_context_check` | `CHECK (((change_context IS NULL) OR ((jsonb_typeof(change_context) = 'object'::text) AND COALESCE(((change_context -> 'schemaVersion'::text) = '1'::jsonb), false))))` |
| `record_change_events_change_kind_check` | `CHECK ((change_kind = ANY (ARRAY['CORRECTED'::text, 'DELETED'::text, 'RECOVERED'::text])))` |
| `record_change_events_check` | `CHECK ((((change_kind = 'RECOVERED'::text) AND (record_kind = ANY (ARRAY['SET'::text, 'CARDIO'::text])) AND (before_value IS NULL) AND (after_value IS NOT NULL) AND (change_context IS NOT NULL)) OR ((change_kind <> 'RECOVERED'::text) AND (before_value IS NOT NULL))))` |
| `record_change_events_record_kind_check` | `CHECK ((record_kind = ANY (ARRAY['SET'::text, 'CARDIO'::text, 'SESSION'::text])))` |

| 별도 인덱스 | 정의 |
| --- | --- |
| `record_change_events_session_time` | `CREATE INDEX record_change_events_session_time ON record_change_events USING btree (session_id, recorded_at, id)` |
| `record_change_set_history` | `CREATE INDEX record_change_set_history ON record_change_events USING btree (session_id, record_id, recorded_at, id) WHERE ((record_kind = 'SET'::text) AND (change_kind = 'CORRECTED'::text) AND (change_context IS NOT NULL))` |

### `workout_assessment_benchmarks`

종료 당시 비교 문맥, 규칙과 반복 합계의 공식 Benchmark 근거다. 행 단위 불변성 트리거로 이후 기록 정정과 분리한다.

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `user_id` | `uuid` | NO | — | FK | — |
| `data_generation` | `bigint` | NO | — | FK | — |
| `session_id` | `uuid` | NO | — | PK, FK | — |
| `session_exercise_id` | `uuid` | NO | — | PK, FK | — |
| `kind` | `text` | NO | — | FK | — |
| `context_key` | `text` | NO | — | — | — |
| `rule_version` | `text` | NO | — | — | — |
| `reps_sum` | `bigint` | NO | — | — | — |
| `ended_at` | `timestamptz` | NO | — | — | — |

| 제약조건 | 정의 |
| --- | --- |
| `workout_assessment_benchmarks_pkey` | `PRIMARY KEY (session_id, session_exercise_id)` |
| `workout_assessment_benchmarks_session_id_session_exercise__fkey` | `FOREIGN KEY (session_id, session_exercise_id, kind) REFERENCES session_exercises(session_id, id, kind)` |
| `workout_assessment_benchmarks_user_id_data_generation_sess_fkey` | `FOREIGN KEY (user_id, data_generation, session_id) REFERENCES workout_sessions(user_id, data_generation, id)` |
| `workout_assessment_benchmarks_ended_at_check` | `CHECK (isfinite(ended_at))` |
| `workout_assessment_benchmarks_kind_check` | `CHECK ((kind = 'WEIGHT'::text))` |
| `workout_assessment_benchmarks_reps_sum_check` | `CHECK ((reps_sum > 0))` |
| `workout_assessment_benchmarks_rule_version_check` | `CHECK ((rule_version = 'task009-completion-v2'::text))` |

| 별도 인덱스 | 정의 |
| --- | --- |
| `workout_assessment_benchmark_rank` | `CREATE INDEX workout_assessment_benchmark_rank ON workout_assessment_benchmarks USING btree (user_id, data_generation, context_key, rule_version, reps_sum DESC, ended_at DESC, session_id)` |

## 6. 디로딩 분석·기간·임시 계획

### `deload_analysis_versions`

분석 활성 여부·epoch의 불변 버전 이력. 기간 종료 후의 재개 버전은 해당 완료 기간을 참조한다.

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `user_id` | `uuid` | NO | — | FK, PK | 소유 계정 ID. |
| `data_generation` | `bigint` | NO | — | FK, PK | 소유 계정의 운동 데이터 세대. |
| `version` | `bigint` | NO | — | PK | 행 또는 이력의 버전. |
| `enabled` | `boolean` | NO | — | — | 디로딩 분석 활성 여부. |
| `epoch` | `bigint` | NO | — | FK | 분석 누적 구간의 시작 버전. |
| `recorded_at` | `timestamptz` | NO | — | — | 서버에 근거가 기록된 시각. |
| `epoch_started_at` | `timestamptz` | NO | — | — | 분석 epoch 시작 시각. |
| `time_zone` | `text` | YES | — | — | 해당 시점의 현지 시간대 ID. |
| `reason` | `text` | NO | — | — | 처리 사유. |
| `completed_period_id` | `uuid` | YES | — | FK, UNIQUE | 분석 재개에 연결된 종료 기간 ID. |

| 제약조건 | 정의 |
| --- | --- |
| `deload_analysis_versions_pkey` | `PRIMARY KEY (user_id, data_generation, version)` |
| `deload_analysis_one_epoch_per_period` | `UNIQUE (completed_period_id)` |
| `deload_analysis_completed_period_fk` | `FOREIGN KEY (user_id, data_generation, completed_period_id) REFERENCES deload_periods(user_id, data_generation, id)` |
| `deload_analysis_versions_user_id_data_generation_epoch_fkey` | `FOREIGN KEY (user_id, data_generation, epoch) REFERENCES deload_analysis_versions(user_id, data_generation, version)` |
| `deload_analysis_versions_user_id_data_generation_fkey` | `FOREIGN KEY (user_id, data_generation) REFERENCES users(id, data_generation)` |
| `deload_analysis_completion_origin` | `CHECK (((reason = 'DELOAD_COMPLETED'::text) = (completed_period_id IS NOT NULL)))` |
| `deload_analysis_versions_check` | `CHECK (((epoch >= 0) AND (epoch <= version)))` |
| `deload_analysis_versions_check1` | `CHECK ((isfinite(epoch_started_at) AND (epoch_started_at <= recorded_at)))` |
| `deload_analysis_versions_reason_check` | `CHECK ((reason = ANY (ARRAY['INITIAL'::text, 'ADOPTED_INITIAL'::text, 'TIME_ZONE_SET'::text, 'DISABLED'::text, 'ENABLED'::text, 'DELOAD_COMPLETED'::text])))` |
| `deload_analysis_versions_recorded_at_check` | `CHECK (isfinite(recorded_at))` |
| `deload_analysis_versions_time_zone_check` | `CHECK (deload_time_zone_valid(time_zone))` |
| `deload_analysis_versions_version_check` | `CHECK ((version >= 0))` |

### `deload_weekly_assessments`

epoch별 주간 분석 입력, 기여도 분수와 재검토 상태를 저장한다.

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `user_id` | `uuid` | NO | — | PK, FK | 소유 계정 ID. |
| `data_generation` | `bigint` | NO | — | PK, FK | 소유 계정의 운동 데이터 세대. |
| `epoch` | `bigint` | NO | — | PK, FK | 분석 누적 구간의 시작 버전. |
| `week_start` | `date` | NO | — | PK | 주간 판단의 현지 주 시작일. |
| `status` | `text` | NO | — | — | 행의 수명주기 상태. |
| `e_numerator` | `numeric` | YES | — | — | E 값의 정확한 분자. |
| `e_denominator` | `numeric` | YES | — | — | E 값의 정확한 분모. |
| `n` | `integer` | YES | — | — | 판단에서 집계한 N 값. |
| `operation` | `text` | YES | — | — | 주간 판단에 적용한 연산. |
| `contribution_numerator` | `numeric` | YES | — | — | 주간 기여도 분자. |
| `contribution_denominator` | `numeric` | YES | — | — | 주간 기여도 분모. |
| `rule_version` | `integer` | NO | — | — | 주간 판단에 적용한 규칙 버전. |
| `revision` | `bigint` | NO | — | — | 저장된 판단의 개정 번호. |
| `input_revision` | `text` | NO | — | — | 재검토 입력 개정 번호. |
| `needs_recheck` | `boolean` | NO | `false` | — | 후속 재검토 필요 여부. |
| `confirmed_at` | `timestamptz` | YES | — | — | 주간 판단 확정 시각. |
| `updated_at` | `timestamptz` | NO | — | — | 마지막 갱신 시각. |

| 제약조건 | 정의 |
| --- | --- |
| `deload_weekly_assessments_pkey` | `PRIMARY KEY (user_id, data_generation, epoch, week_start)` |
| `deload_weekly_assessments_user_id_data_generation_epoch_fkey` | `FOREIGN KEY (user_id, data_generation, epoch) REFERENCES deload_analysis_versions(user_id, data_generation, version)` |
| `deload_weekly_assessments_check` | `CHECK ((((status = 'PENDING'::text) AND (e_numerator IS NULL) AND (e_denominator IS NULL) AND (n IS NULL) AND (operation IS NULL) AND (contribution_numerator IS NULL) AND (contribution_denominator IS NULL) AND (confirmed_at IS NULL)) OR ((status = 'CONFIRMED'::text) AND (e_numerator IS NOT NULL) AND (e_denominator IS NOT NULL) AND (n IS NOT NULL) AND (operation IS NOT NULL) AND (contribution_numerator IS NOT NULL) AND (contribution_denominator IS NOT NULL) AND (confirmed_at IS NOT NULL) AND isfinite(confirmed_at) AND (confirmed_at <= updated_at) AND (e_numerator <= ((n)::numeric * e_denominator)) AND (((operation = 'RESET'::text) AND (e_numerator <= e_denominator) AND (contribution_numerator = (0)::numeric)) OR ((operation = 'ADD'::text) AND (e_numerator > e_denominator) AND (n > 0) AND (contribution_numerator <= contribution_denominator) AND (((contribution_numerator * e_denominator) * (n)::numeric) = (e_numerator * contribution_denominator))))) OR ((status = 'EXCLUDED'::text) AND (e_numerator IS NULL) AND (e_denominator IS NULL) AND (n IS NULL) AND (operation IS NULL) AND (contribution_numerator IS NULL) AND (contribution_denominator IS NULL) AND (confirmed_at IS NOT NULL) AND isfinite(confirmed_at) AND (confirmed_at <= updated_at))))` |
| `deload_weekly_assessments_contribution_denominator_check` | `CHECK (((contribution_denominator > (0)::numeric) AND (scale(contribution_denominator) = 0) AND ((contribution_denominator)::text <> ALL (ARRAY['NaN'::text, 'Infinity'::text, '-Infinity'::text]))))` |
| `deload_weekly_assessments_contribution_numerator_check` | `CHECK (((contribution_numerator >= (0)::numeric) AND (scale(contribution_numerator) = 0) AND ((contribution_numerator)::text <> ALL (ARRAY['NaN'::text, 'Infinity'::text, '-Infinity'::text]))))` |
| `deload_weekly_assessments_e_denominator_check` | `CHECK (((e_denominator > (0)::numeric) AND (scale(e_denominator) = 0) AND ((e_denominator)::text <> ALL (ARRAY['NaN'::text, 'Infinity'::text, '-Infinity'::text]))))` |
| `deload_weekly_assessments_e_numerator_check` | `CHECK (((e_numerator >= (0)::numeric) AND (scale(e_numerator) = 0) AND ((e_numerator)::text <> ALL (ARRAY['NaN'::text, 'Infinity'::text, '-Infinity'::text]))))` |
| `deload_weekly_assessments_input_revision_check` | `CHECK ((input_revision !~ '^[[:space:]]*$'::text))` |
| `deload_weekly_assessments_n_check` | `CHECK (((n >= 0) AND (n <= 7)))` |
| `deload_weekly_assessments_operation_check` | `CHECK ((operation = ANY (ARRAY['RESET'::text, 'ADD'::text])))` |
| `deload_weekly_assessments_revision_check` | `CHECK ((revision >= 0))` |
| `deload_weekly_assessments_rule_version_check` | `CHECK ((rule_version > 0))` |
| `deload_weekly_assessments_status_check` | `CHECK ((status = ANY (ARRAY['PENDING'::text, 'CONFIRMED'::text, 'EXCLUDED'::text])))` |
| `deload_weekly_assessments_updated_at_check` | `CHECK (isfinite(updated_at))` |
| `deload_weekly_assessments_week_start_check` | `CHECK ((isfinite(week_start) AND (EXTRACT(isodow FROM week_start) = (1)::numeric)))` |

| 별도 인덱스 | 정의 |
| --- | --- |
| `deload_weekly_recheck` | `CREATE INDEX deload_weekly_recheck ON deload_weekly_assessments USING btree (user_id, data_generation, epoch, week_start) WHERE needs_recheck` |

### `deload_periods`

실제 디로딩 기간, 시작 원본, 조작 멱등성, 종료 일자 및 종료 사유를 저장한다.

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | NO | — | PK, UNIQUE | 행 식별자. |
| `user_id` | `uuid` | NO | — | UNIQUE, FK | 소유 계정 ID. |
| `data_generation` | `bigint` | NO | — | UNIQUE, FK | 소유 계정의 운동 데이터 세대. |
| `request_id` | `uuid` | NO | — | UNIQUE | 시작 요청의 멱등성 키. |
| `request_hash` | `text` | NO | — | — | 시작 요청 비교용 해시. |
| `source_hash` | `text` | NO | — | — | 시작 원본 비교용 해시. |
| `started_at` | `timestamptz` | NO | — | — | 실제 시작 시각. |
| `start_date` | `date` | NO | — | — | 기간의 현지 시작일. |
| `time_zone` | `text` | NO | — | — | 해당 시점의 현지 시간대 ID. |
| `recommended_end_date` | `date` | YES | `(start_date + 6)` (생성식) | — | 기간의 현지 권장 종료일. |
| `maximum_end_date` | `date` | YES | `(start_date + 9)` (생성식) | — | 기간의 현지 최대 종료일. |
| `status` | `text` | NO | — | — | 행의 수명주기 상태. |
| `version` | `bigint` | NO | — | — | 행 또는 이력의 버전. |
| `method` | `text` | NO | — | — | 시작 시 확정한 디로딩 적용 방식. |
| `split` | `text` | NO | — | — | 시작 시 확정한 운동 분할 방식. |
| `source_snapshot` | `jsonb` | NO | — | — | 시작에 사용한 프리셋·일정 및 계획 근거 JSON. |
| `closed_at` | `timestamptz` | YES | — | — | 도메인에서 적용하는 종료 시각. |
| `closed_date` | `date` | YES | — | — | 도메인에서 적용하는 현지 종료일. |
| `updated_at` | `timestamptz` | NO | — | — | 마지막 갱신 시각. |
| `current_method` | `text` | NO | — | — | 조작 후 현재 디로딩 방식. |
| `current_split` | `text` | NO | — | — | 조작 후 현재 운동 분할 방식. |
| `last_change_id` | `uuid` | YES | — | — | 마지막 계획 조작 요청 ID. |
| `last_change_hash` | `text` | YES | — | — | 마지막 계획 조작 요청 비교용 해시. |
| `end_reason` | `text` | YES | — | — | 기간 종료 사유. |
| `end_request_id` | `uuid` | YES | — | UNIQUE | 명시 종료 요청의 멱등성 키. |
| `completion_notice_request_id` | `uuid` | YES | — | — | 권장 기간 안내를 처음 예약한 요청 ID. |
| `returned_to_general` | `boolean` | NO | `false` | — | 완료 당일 일반 모드로 직접 돌아왔는지 여부. |

| 제약조건 | 정의 |
| --- | --- |
| `deload_periods_pkey` | `PRIMARY KEY (id)` |
| `deload_period_end_request` | `UNIQUE (user_id, data_generation, end_request_id)` |
| `deload_periods_user_id_data_generation_id_key` | `UNIQUE (user_id, data_generation, id)` |
| `deload_periods_user_id_data_generation_request_id_key` | `UNIQUE (user_id, data_generation, request_id)` |
| `deload_periods_user_id_data_generation_fkey` | `FOREIGN KEY (user_id, data_generation) REFERENCES users(id, data_generation)` |
| `deload_current_method_split` | `CHECK ((((((((((current_method = 'KEEP'::text) AND (current_split = 'ORIGINAL'::text)) OR ((current_method = 'THREE'::text) AND (current_split = 'PPL'::text))) OR ((current_method = 'THREE'::text) AND (current_split = 'EQUAL'::text))) OR ((current_method = 'TWO'::text) AND (current_split = 'FRONT_BACK'::text))) OR ((current_method = 'TWO'::text) AND (current_split = 'UPPER_LOWER'::text))) OR ((current_method = 'TWO'::text) AND (current_split = 'EQUAL'::text))) OR ((current_method = 'FREE'::text) AND (current_split = 'FREE'::text))) OR ((current_method = 'REST'::text) AND (current_split = 'REST'::text))))` |
| `deload_initial_method_split` | `CHECK ((((((((((method = 'KEEP'::text) AND (split = 'ORIGINAL'::text)) OR ((method = 'THREE'::text) AND (split = 'PPL'::text))) OR ((method = 'THREE'::text) AND (split = 'EQUAL'::text))) OR ((method = 'TWO'::text) AND (split = 'FRONT_BACK'::text))) OR ((method = 'TWO'::text) AND (split = 'UPPER_LOWER'::text))) OR ((method = 'TWO'::text) AND (split = 'EQUAL'::text))) OR ((method = 'FREE'::text) AND (split = 'FREE'::text))) OR ((method = 'REST'::text) AND (split = 'REST'::text))))` |
| `deload_manual_return_requires_completion` | `CHECK (((NOT returned_to_general) OR ((status = 'COMPLETED'::text) AND (NOT (end_reason IS DISTINCT FROM 'MANUAL_COMPLETION'::text)))))` |
| `deload_period_end_metadata` | `CHECK ((((end_reason IS NULL) AND (end_request_id IS NULL)) OR ((end_reason IS NOT NULL) AND (((status = 'COMPLETED'::text) AND (end_reason = 'MANUAL_COMPLETION'::text) AND (end_request_id IS NOT NULL)) OR ((status = 'COMPLETED'::text) AND (end_reason = 'AUTOMATIC_COMPLETION'::text) AND (closed_date = maximum_end_date)) OR ((status = 'CANCELLED'::text) AND (end_reason = 'USER_CANCELLED'::text) AND (end_request_id IS NOT NULL))))))` |
| `deload_periods_check` | `CHECK (((start_date = ((started_at AT TIME ZONE time_zone))::date) AND (started_at <= updated_at)))` |
| `deload_periods_check2` | `CHECK ((((status = 'ACTIVE'::text) AND (closed_at IS NULL) AND (closed_date IS NULL)) OR ((status <> 'ACTIVE'::text) AND (closed_at IS NOT NULL) AND isfinite(closed_at) AND (closed_at >= started_at) AND (closed_at <= updated_at) AND (closed_date IS NOT NULL) AND isfinite(closed_date) AND ((closed_date >= start_date) AND (closed_date <= maximum_end_date)) AND (closed_date = ((closed_at AT TIME ZONE time_zone))::date))))` |
| `deload_periods_check3` | `CHECK (((last_change_id IS NULL) = (last_change_hash IS NULL)))` |
| `deload_periods_last_change_hash_check` | `CHECK (((last_change_hash IS NULL) OR (last_change_hash ~ '^[0-9a-f]{64}$'::text)))` |
| `deload_periods_request_hash_check` | `CHECK ((request_hash ~ '^[0-9a-f]{64}$'::text))` |
| `deload_periods_source_hash_check` | `CHECK ((source_hash ~ '^[0-9a-f]{64}$'::text))` |
| `deload_periods_source_snapshot_check` | `CHECK ((jsonb_typeof(source_snapshot) = 'object'::text))` |
| `deload_periods_start_date_check` | `CHECK (isfinite(start_date))` |
| `deload_periods_started_at_check` | `CHECK (isfinite(started_at))` |
| `deload_periods_status_check` | `CHECK ((status = ANY (ARRAY['ACTIVE'::text, 'COMPLETED'::text, 'CANCELLED'::text])))` |
| `deload_periods_time_zone_check` | `CHECK (deload_time_zone_valid(time_zone))` |
| `deload_periods_updated_at_check` | `CHECK (isfinite(updated_at))` |
| `deload_periods_version_check` | `CHECK ((version >= 0))` |

| 별도 인덱스 | 정의 |
| --- | --- |
| `deload_one_active_period` | `CREATE UNIQUE INDEX deload_one_active_period ON deload_periods USING btree (user_id, data_generation) WHERE (status = 'ACTIVE'::text)` |

### `deload_temporary_plans`

기간별 임시 운동 계획. 최초·현재 계획과 삭제·실행 가능 날짜를 구분한다.

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | NO | — | PK, UNIQUE | 행 식별자. |
| `user_id` | `uuid` | NO | — | FK, UNIQUE | 소유 계정 ID. |
| `data_generation` | `bigint` | NO | — | FK, UNIQUE | 소유 계정의 운동 데이터 세대. |
| `period_id` | `uuid` | NO | — | UNIQUE, FK | 임시 계획이 속한 디로딩 기간 ID. |
| `position` | `integer` | NO | — | — | 계획 내 배치 순서. |
| `planned_date` | `date` | NO | — | — | 임시 계획의 예정일. |
| `version` | `bigint` | NO | `0` | — | 행 또는 이력의 버전. |
| `initial_plan` | `jsonb` | NO | — | — | 생성 시 보존한 최초 임시 계획 JSON. |
| `current_plan` | `jsonb` | NO | — | — | 편집으로 갱신된 임시 계획 JSON. |
| `deleted_at` | `timestamptz` | YES | — | — | 논리 삭제 시각. |
| `live_date` | `date` | YES | ` CASE     WHEN (deleted_at IS NULL) THEN planned_date     ELSE NULL::date END` (생성식) | UNIQUE | 삭제되지 않은 계획의 날짜를 노출하는 생성 컬럼. |
| `routine_id` | `uuid` | YES | — | FK | 배정에 사용한 디로딩 루틴. 정의를 지우면 NULL. |

| 제약조건 | 정의 |
| --- | --- |
| `deload_temporary_plans_pkey` | `PRIMARY KEY (id)` |
| `deload_live_date` | `UNIQUE (period_id, live_date) DEFERRABLE INITIALLY DEFERRED` |
| `deload_temporary_plans_user_id_data_generation_period_id_id_key` | `UNIQUE (user_id, data_generation, period_id, id)` |
| `deload_assignment_routine_scope` | `FOREIGN KEY (user_id, data_generation, routine_id) REFERENCES deload_routines(user_id, data_generation, id) ON DELETE SET NULL (routine_id)` |
| `deload_temporary_plans_user_id_data_generation_period_id_fkey` | `FOREIGN KEY (user_id, data_generation, period_id) REFERENCES deload_periods(user_id, data_generation, id)` |
| `deload_temporary_plans_current_plan_check` | `CHECK ((jsonb_typeof(current_plan) = 'object'::text))` |
| `deload_temporary_plans_deleted_at_check` | `CHECK (((deleted_at IS NULL) OR isfinite(deleted_at)))` |
| `deload_temporary_plans_initial_plan_check` | `CHECK ((jsonb_typeof(initial_plan) = 'object'::text))` |
| `deload_temporary_plans_planned_date_check` | `CHECK (isfinite(planned_date))` |
| `deload_temporary_plans_position_check` | `CHECK ((("position" >= 0) AND ("position" <= 9)))` |
| `deload_temporary_plans_version_check` | `CHECK ((version >= 0))` |

| 별도 인덱스 | 정의 |
| --- | --- |
| `deload_assignment_routine` | `CREATE INDEX deload_assignment_routine ON deload_temporary_plans USING btree (routine_id) WHERE (routine_id IS NOT NULL)` |
| `deload_live_position` | `CREATE UNIQUE INDEX deload_live_position ON deload_temporary_plans USING btree (period_id, "position") WHERE (deleted_at IS NULL)` |

### `deload_policies`

계정·세대별 디로딩 수치 설정 한 행입니다. 행이 없으면 기본값을 사용합니다.

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `user_id` | `uuid` | NO | — | PK, FK | 소유 계정. |
| `data_generation` | `bigint` | NO | — | PK, FK | 운동 데이터 세대. |
| `version` | `bigint` | NO | — | — | 설정 버전. |
| `target_weeks` | `integer` | NO | — | — | 권장 주수 4~12. |
| `weight_percent` | `integer` | NO | — | — | 웨이트 중량 비율 50~95. |
| `cardio_time_percent` | `integer` | NO | — | — | 유산소 시간 비율 25~75. |
| `cardio_speed_percent` | `integer` | NO | — | — | 유산소 속도 비율 50~95. |

| 제약조건 | 정의 |
| --- | --- |
| `deload_policies_pkey` | `PRIMARY KEY (user_id, data_generation)` |
| `deload_policies_user_id_data_generation_fkey` | `FOREIGN KEY (user_id, data_generation) REFERENCES users(id, data_generation) ON DELETE CASCADE` |
| `deload_policies_cardio_speed_percent_check` | `CHECK ((((cardio_speed_percent >= 50) AND (cardio_speed_percent <= 95)) AND ((cardio_speed_percent % 5) = 0)))` |
| `deload_policies_cardio_time_percent_check` | `CHECK ((((cardio_time_percent >= 25) AND (cardio_time_percent <= 75)) AND ((cardio_time_percent % 5) = 0)))` |
| `deload_policies_target_weeks_check` | `CHECK (((target_weeks >= 4) AND (target_weeks <= 12)))` |
| `deload_policies_version_check` | `CHECK ((version > 0))` |
| `deload_policies_weight_percent_check` | `CHECK ((((weight_percent >= 50) AND (weight_percent <= 95)) AND ((weight_percent % 5) = 0)))` |

### `deload_routines`

디로딩용 루틴 정의입니다. 날짜별 배정(`deload_temporary_plans`)과 따로 저장합니다.

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | NO | — | PK, UNIQUE | 루틴 ID. |
| `user_id` | `uuid` | NO | — | FK, UNIQUE | 소유 계정. |
| `data_generation` | `bigint` | NO | — | FK, UNIQUE | 운동 데이터 세대. |
| `content` | `jsonb` | NO | — | — | 루틴 내용. |
| `retained` | `boolean` | NO | — | — | 기간이 끝난 뒤에도 보관할지 여부. |
| `version` | `bigint` | NO | `0` | — | 수정 버전. |
| `created_at` | `timestamptz` | NO | — | — | 생성 시각. |
| `updated_at` | `timestamptz` | NO | — | — | 수정 시각. |

| 제약조건 | 정의 |
| --- | --- |
| `deload_routines_pkey` | `PRIMARY KEY (id)` |
| `deload_routines_user_id_data_generation_id_key` | `UNIQUE (user_id, data_generation, id)` |
| `deload_routines_user_id_data_generation_fkey` | `FOREIGN KEY (user_id, data_generation) REFERENCES users(id, data_generation)` |
| `deload_routines_check` | `CHECK ((isfinite(updated_at) AND (updated_at >= created_at)))` |
| `deload_routines_content_check` | `CHECK ((jsonb_typeof(content) = 'object'::text))` |
| `deload_routines_created_at_check` | `CHECK (isfinite(created_at))` |
| `deload_routines_version_check` | `CHECK ((version >= 0))` |

## 7. 공지·문의·공개 체험·관리자·복구

### `notices`

공지 본문과 게시 상태입니다. 한 번 공개한 공지는 삭제를 막습니다.

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | NO | `gen_random_uuid()` | PK | 공지 ID. |
| `notice_key` | `text` | NO | — | UNIQUE | 공지 식별 이름. |
| `title` | `text` | NO | — | — | 제목. |
| `body` | `text` | NO | — | — | 본문. |
| `type` | `text` | NO | — | — | 종류. |
| `importance` | `text` | NO | `'NORMAL'::text` | — | 중요도. |
| `status` | `text` | NO | `'DRAFT'::text` | — | 게시 상태. |
| `revision` | `integer` | NO | `1` | — | 판본. |
| `published_at` | `timestamptz` | YES | — | — | 게시 시각. |
| `updated_at` | `timestamptz` | NO | `clock_timestamp()` | — | 수정 시각. |
| `effective_on` | `date` | YES | — | — | 시행일. |
| `terms_version` | `text` | YES | — | — | 관련 이용약관 버전. |
| `privacy_version` | `text` | YES | — | — | 관련 처리방침 버전. |
| `ever_published` | `boolean` | NO | `false` | — | 한 번이라도 공개했는지 여부. |

| 제약조건 | 정의 |
| --- | --- |
| `notices_pkey` | `PRIMARY KEY (id)` |
| `notices_notice_key_key` | `UNIQUE (notice_key)` |
| `notices_body_check` | `CHECK (((char_length(btrim(body)) >= 1) AND (char_length(btrim(body)) <= 30000)))` |
| `notices_check` | `CHECK (((status = 'PUBLISHED'::text) = (published_at IS NOT NULL)))` |
| `notices_importance_check` | `CHECK ((importance = ANY (ARRAY['NORMAL'::text, 'IMPORTANT'::text])))` |
| `notices_notice_key_check` | `CHECK ((notice_key ~ '^[a-z0-9][a-z0-9-]{0,79}$'::text))` |
| `notices_privacy_version_check` | `CHECK (((privacy_version ~ '^[0-9]+[.][0-9]+$'::text) AND (char_length(privacy_version) <= 20)))` |
| `notices_revision_check` | `CHECK ((revision > 0))` |
| `notices_status_check` | `CHECK ((status = ANY (ARRAY['DRAFT'::text, 'PUBLISHED'::text])))` |
| `notices_terms_version_check` | `CHECK (((terms_version ~ '^[0-9]+[.][0-9]+$'::text) AND (char_length(terms_version) <= 20)))` |
| `notices_title_check` | `CHECK (((char_length(btrim(title)) >= 1) AND (char_length(btrim(title)) <= 200)))` |
| `notices_type_check` | `CHECK ((type = ANY (ARRAY['GENERAL'::text, 'UPDATE'::text, 'POLICY'::text, 'GUIDE'::text])))` |

| 별도 인덱스 | 정의 |
| --- | --- |
| `notices_published_order` | `CREATE INDEX notices_published_order ON notices USING btree (published_at DESC, id DESC) WHERE (status = 'PUBLISHED'::text)` |

### `account_notice_reads`

계정별 공지 읽음 기록입니다.

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `user_id` | `uuid` | NO | — | PK, FK | 읽은 계정. |
| `notice_id` | `uuid` | NO | — | FK, PK | 공지. |
| `read_revision` | `integer` | NO | — | — | 읽은 판본. |
| `read_at` | `timestamptz` | NO | `statement_timestamp()` | — | 읽은 시각. |

| 제약조건 | 정의 |
| --- | --- |
| `account_notice_reads_pkey` | `PRIMARY KEY (user_id, notice_id)` |
| `account_notice_reads_notice_id_fkey` | `FOREIGN KEY (notice_id) REFERENCES notices(id) ON DELETE CASCADE` |
| `account_notice_reads_user_id_fkey` | `FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE` |
| `account_notice_reads_read_revision_check` | `CHECK ((read_revision > 0))` |

### `support_inquiries`

회원이 앱에서 보낸 문의입니다. 운동 세대와 관계없어 초기화 뒤에도 유지되고, 탈퇴하면 함께 삭제됩니다. 완료한 문의는 30일 뒤 정리 작업이 지웁니다. 접수 횟수 제한은 이 표의 시각과 상태로 계산합니다. [문의 접수 API](../api/support-inquiries.md) · [관리자 문의 관리](../api/admin.md#문의-관리)

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | NO | — | PK | 클라이언트가 만든 요청 ID. 다시 보내도 중복 행을 만들지 않는다. |
| `user_id` | `uuid` | NO | — | FK | 보낸 계정. |
| `kind` | `text` | NO | — | — | BUG·FEATURE·GENERAL. |
| `body` | `text` | NO | — | — | 문의 본문. |
| `app_version` | `text` | YES | — | — | 보낸 앱의 버전. |
| `execution` | `text` | YES | — | — | browser·standalone. |
| `error_detail` | `jsonb` | YES | — | — | 버그 신고에 첨부한 오류 상세. |
| `status` | `text` | NO | `'RECEIVED'::text` | — | RECEIVED·IN_PROGRESS·DONE. |
| `created_at` | `timestamptz` | NO | — | — | 접수 시각. |
| `completed_at` | `timestamptz` | YES | — | — | 완료 시각. DONE일 때만 있다. |

| 제약조건 | 정의 |
| --- | --- |
| `support_inquiries_pkey` | `PRIMARY KEY (id)` |
| `support_inquiries_user_id_fkey` | `FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE` |
| `support_inquiries_app_version_check` | `CHECK ((char_length(app_version) <= 32))` |
| `support_inquiries_body_check` | `CHECK (((char_length(btrim(body)) > 0) AND (char_length(body) <= 2000)))` |
| `support_inquiries_check` | `CHECK (((error_detail IS NULL) OR ((kind = 'BUG'::text) AND (jsonb_typeof(error_detail) = 'object'::text))))` |
| `support_inquiries_check1` | `CHECK (((status = 'DONE'::text) = (completed_at IS NOT NULL)))` |
| `support_inquiries_execution_check` | `CHECK ((execution = ANY (ARRAY['browser'::text, 'standalone'::text])))` |
| `support_inquiries_kind_check` | `CHECK ((kind = ANY (ARRAY['BUG'::text, 'FEATURE'::text, 'GENERAL'::text])))` |
| `support_inquiries_status_check` | `CHECK ((status = ANY (ARRAY['RECEIVED'::text, 'IN_PROGRESS'::text, 'DONE'::text])))` |

| 별도 인덱스 | 정의 |
| --- | --- |
| `support_inquiries_owner` | `CREATE INDEX support_inquiries_owner ON support_inquiries USING btree (user_id, created_at DESC)` |
| `support_inquiries_listing` | `CREATE INDEX support_inquiries_listing ON support_inquiries USING btree (kind, created_at DESC, id DESC)` |
| `support_inquiries_completed` | `CREATE INDEX support_inquiries_completed ON support_inquiries USING btree (completed_at) WHERE (status = 'DONE'::text)` |

### `public_demo_baseline`

공개 체험 계정에 마지막으로 적용한 기준 날짜와 운동 세대입니다.

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `user_id` | `uuid` | NO | — | PK, FK | 공개 체험 계정. |
| `baseline_date` | `date` | NO | — | — | 적용한 기준 날짜. |
| `seeded_generation` | `bigint` | NO | — | — | 적용한 운동 세대. |

| 제약조건 | 정의 |
| --- | --- |
| `public_demo_baseline_pkey` | `PRIMARY KEY (user_id)` |
| `public_demo_baseline_user_id_fkey` | `FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE` |
| `public_demo_baseline_baseline_date_check` | `CHECK (isfinite(baseline_date))` |
| `public_demo_baseline_seeded_generation_check` | `CHECK ((seeded_generation >= 0))` |
| `public_demo_baseline_user_id_check` | `CHECK ((user_id = '19ba717d-5187-4386-bdaa-89945b66be68'::uuid))` |

### `admin_activity`

관리자 행위 기록입니다. 회원이 탈퇴해도 남도록 회원 FK를 두지 않습니다.

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | NO | `gen_random_uuid()` | PK | 기록 ID. |
| `actor_id` | `uuid` | NO | — | — | 행위한 관리자. |
| `target_id` | `uuid` | YES | — | — | 대상 회원. |
| `occurred_at` | `timestamptz` | NO | `clock_timestamp()` | — | 발생 시각. |
| `client_address` | `inet` | YES | — | — | 접속 주소. |
| `action` | `text` | NO | — | — | 행위 종류. |
| `result` | `text` | NO | — | — | 결과. |
| `request_id` | `uuid` | NO | — | — | 요청 ID. |
| `reason` | `text` | YES | — | — | 입력한 사유. |
| `before_value` | `text` | YES | — | — | 변경 전 값. |
| `after_value` | `text` | YES | — | — | 변경 후 값. |

| 제약조건 | 정의 |
| --- | --- |
| `admin_activity_pkey` | `PRIMARY KEY (id)` |
| `admin_activity_result_check` | `CHECK ((result = ANY (ARRAY['SUCCESS'::text, 'FAILED'::text, 'DENIED'::text, 'ACCEPTED'::text])))` |

| 별도 인덱스 | 정의 |
| --- | --- |
| `admin_activity_actor_time` | `CREATE INDEX admin_activity_actor_time ON admin_activity USING btree (actor_id, occurred_at DESC, id)` |
| `admin_activity_target` | `CREATE INDEX admin_activity_target ON admin_activity USING btree (target_id, occurred_at DESC)` |
| `admin_activity_time` | `CREATE INDEX admin_activity_time ON admin_activity USING btree (occurred_at DESC, id)` |

### `admin_invitation`

관리자 초대 메일의 접수 기록입니다.

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `request_id` | `uuid` | NO | — | PK | 요청 ID. |
| `actor_id` | `uuid` | NO | — | — | 초대한 관리자. |
| `email_lookup` | `text` | NO | — | — | 초대 주소의 검색용 HMAC. |
| `created_at` | `timestamptz` | NO | `clock_timestamp()` | — | 요청 시각. |
| `result` | `text` | NO | — | — | 발송 접수 결과. |

| 제약조건 | 정의 |
| --- | --- |
| `admin_invitation_pkey` | `PRIMARY KEY (request_id)` |
| `admin_invitation_result_check` | `CHECK ((result = ANY (ARRAY['PENDING'::text, 'ACCEPTED'::text, 'FAILED'::text])))` |

| 별도 인덱스 | 정의 |
| --- | --- |
| `admin_invitation_recipient` | `CREATE INDEX admin_invitation_recipient ON admin_invitation USING btree (email_lookup, created_at DESC)` |

### `admin_delete_receipt`

관리자가 요청한 회원 삭제의 결과를 확인하기 위한 요청 기록입니다.

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `request_id` | `uuid` | NO | — | PK | 요청 ID. |
| `actor_id` | `uuid` | NO | — | — | 요청한 관리자. |
| `target_id` | `uuid` | NO | — | — | 삭제 대상. |
| `expected_generation` | `bigint` | NO | — | — | 기대한 운동 세대. |
| `expected_version` | `bigint` | NO | — | — | 기대한 관리 버전. |
| `created_at` | `timestamptz` | NO | `clock_timestamp()` | — | 요청 시각. |

| 제약조건 | 정의 |
| --- | --- |
| `admin_delete_receipt_pkey` | `PRIMARY KEY (request_id)` |

### `admin_demo_reset`

관리자가 요청한 공개 체험 초기화와 결과입니다.

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `request_id` | `uuid` | NO | — | PK | 요청 ID. |
| `actor_id` | `uuid` | NO | — | — | 요청한 관리자. |
| `expected_generation` | `bigint` | NO | — | — | 기대한 운동 세대. |
| `reason` | `text` | NO | — | — | 입력한 사유. |
| `requested_at` | `timestamptz` | NO | `clock_timestamp()` | — | 요청 시각. |
| `completed_at` | `timestamptz` | YES | — | — | 처리 시각. |
| `result` | `text` | NO | `'PENDING'::text` | — | 처리 결과. |
| `applied_generation` | `bigint` | YES | — | — | 적용된 운동 세대. |

| 제약조건 | 정의 |
| --- | --- |
| `admin_demo_reset_pkey` | `PRIMARY KEY (request_id)` |
| `admin_demo_reset_expected_generation_check` | `CHECK ((expected_generation >= 0))` |
| `admin_demo_reset_result_check` | `CHECK ((result = ANY (ARRAY['PENDING'::text, 'SUCCESS'::text, 'FAILED'::text, 'STALE'::text])))` |

| 별도 인덱스 | 정의 |
| --- | --- |
| `admin_demo_single_pending` | `CREATE UNIQUE INDEX admin_demo_single_pending ON admin_demo_reset USING btree ((true)) WHERE (result = 'PENDING'::text)` |

### `admin_demo_worker`

공개 체험 갱신 워커의 마지막 확인 결과 한 행입니다.

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `singleton` | `boolean` | NO | `true` | PK | 항상 TRUE인 단일 행 키. |
| `checked_at` | `timestamptz` | NO | — | — | 마지막 확인 시각. |
| `result` | `text` | NO | — | — | 마지막 결과. |

| 제약조건 | 정의 |
| --- | --- |
| `admin_demo_worker_pkey` | `PRIMARY KEY (singleton)` |
| `admin_demo_worker_result_check` | `CHECK ((result = ANY (ARRAY['SUCCESS'::text, 'FAILED'::text])))` |
| `admin_demo_worker_singleton_check` | `CHECK (singleton)` |

### `recovery_binding`

이 DB가 어떤 복구 원장에 묶였는지와 복원 상태입니다.

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `singleton` | `boolean` | NO | `true` | PK | 항상 TRUE인 단일 행 키. |
| `token` | `uuid` | YES | — | — | 원장 식별값. |
| `restored` | `boolean` | NO | `false` | — | 백업에서 복원한 DB인지 여부. |

| 제약조건 | 정의 |
| --- | --- |
| `recovery_binding_pkey` | `PRIMARY KEY (singleton)` |
| `recovery_binding_singleton_check` | `CHECK (singleton)` |

### `recovery_receipts`

삭제 원장에 넘긴 사건의 ID입니다. 복원할 때 이미 반영됐는지 확인합니다.

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `event_id` | `uuid` | NO | — | PK | 원장 사건 ID. |

| 제약조건 | 정의 |
| --- | --- |
| `recovery_receipts_pkey` | `PRIMARY KEY (event_id)` |

### `flyway_schema_history`

실행한 migration의 버전, 체크섬, 실행 시간과 성공 여부.

| 컬럼 | 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `installed_rank` | `integer` | NO | — | PK | Flyway 설치 순서와 PK. |
| `version` | `varchar(50)` | YES | — | — | 행 또는 이력의 버전. |
| `description` | `varchar(200)` | NO | — | — | Flyway migration 설명. |
| `type` | `varchar(20)` | NO | — | — | Flyway migration 유형. |
| `script` | `varchar(1000)` | NO | — | — | 실행한 migration 스크립트 이름. |
| `checksum` | `integer` | YES | — | — | Flyway가 기록한 migration 체크섬. |
| `installed_by` | `varchar(100)` | NO | — | — | migration을 실행한 DB 사용자. |
| `installed_on` | `timestamp without time zone` | NO | `now()` | — | migration 설치 시각. |
| `execution_time` | `integer` | NO | — | — | migration 실행 시간(밀리초). |
| `success` | `boolean` | NO | — | — | 실행 성공 여부. |

| 제약조건 | 정의 |
| --- | --- |
| `flyway_schema_history_pk` | `PRIMARY KEY (installed_rank)` |

| 별도 인덱스 | 정의 |
| --- | --- |
| `flyway_schema_history_s_idx` | `CREATE INDEX flyway_schema_history_s_idx ON flyway_schema_history USING btree (success)` |

## 8. 뷰와 데이터 보존

### 계정 생성과 기존 계정 경계

`AccountProvisioningService`와 `AccountRepository`는 새 계정을 검증된 신원에 연결하고 같은 트랜잭션에서 계정별 휴식·알림 설정, G4 분석 초기 버전(ON, version 0/epoch 0), 비어 있는 활성 프리셋과 자동 순환 OFF 상태를 저장한다. 기존 분석 미설정 계정은 명시적 내부 `T_adopt`부터 이행할 수 있다. 기존 프리셋 상태가 비어 있으면 주간 설정 조회·수정 경로에서 `PRESET_STATE_MISSING`을 반환한다. [계정 프로비저닝](../../src/main/java/com/overload/overload_server/account/AccountRepository.java) · [G4 기존 계정 이행](../api/deload-analysis.md) · [주간 일정 API](../api/weekly-schedule.md)

### 프리셋, 적용 이력과 자동 순환

- V30 프리셋은 계정·데이터 세대별 1~4번 표시 위치를 사용한다. 위치 유일성은 지연 가능한 제약이고, 상태의 활성 프리셋은 동일 소유자·세대 FK로 제한된다. DB는 배열 형태와 최대 7개를 검사한다. 서버는 요일 범위·중복, 삭제되지 않은 동일 범위 루틴, 활성 프리셋 삭제 제한, 마지막 프리셋 및 순환 포함 조건을 검사하고 사용자 행 잠금과 상태·프리셋 버전으로 변경을 직렬화한다.
- 실제 적용 이력은 `weekly_schedule_versions`에 저장한다. 최초 적용 또는 실제 배정 변경 시 시간대, 적용 날짜, 기록 시각과 배정을 추가하며 현재 루틴 계획도 `routine_plan_history`에 기록한다. 프리셋 ID만 바뀌고 배정이 같으면 기존 적용 버전을 유지한다. 삭제 가능한 비활성 프리셋의 행을 제거하고 표시 순서를 조정해도 적용 이력·최초 START/MISS·수행 기록은 남는다. 루틴을 논리 삭제하면 프리셋의 현재 배정에서 제거하고, 활성 배정이 바뀐 경우 새 적용 버전을 추가한다. V24가 정한 일별 검토 기준 이전의 과거를 새 판단으로 소급 생성하지 않는다.
- 자동 순환은 포함된 프리셋의 표시 순서와 `next_rotation_at`에 의존한다. 저장 시간대의 월요일 00:00부터 대상이 되며 실제 적용은 공통 작업의 다음 처리에서 일어난다. 서버 ACTIVE 세션이나 G5 보호가 있으면 보류한다. 서버가 늦게 처리한 일반 순환은 지난 월요일 횟수로 대상을 계산하되 실제 처리부터 적용한다. 공통 작업은 G5 자동 완료 → 순환 → G3 일별 검사 → G4 주간 확정 순서다.

[WeeklyScheduleStore](../../src/main/java/com/overload/overload_server/routine/WeeklyScheduleStore.java) · [WeeklyScheduleService](../../src/main/java/com/overload/overload_server/routine/WeeklyScheduleService.java) · [AppliedWeeklySchedule](../../src/main/java/com/overload/overload_server/routine/AppliedWeeklySchedule.java) · [WeeklyScheduleRotation](../../src/main/java/com/overload/overload_server/routine/WeeklyScheduleRotation.java) · [주간 일정 API](../api/weekly-schedule.md)

### 세션의 소속, 재시도와 보존

- START는 계정·세대와 원본 루틴 또는 디로딩 임시 계획을 확인해 클라이언트가 보낸 세션 ID, 최초 계획, 시작 기기·날짜·시간대, 일정 출처를 저장한다. 같은 ID로 같은 START를 재시도하면 기존 세션을 확인한다. 부분 고유 인덱스는 계정당 ACTIVE 하나와 포기 처리 전 임시 계획당 세션 하나를 강제한다. START 근거와 계획은 이후 편집·정정과 분리한다.
- snapshot은 편집 기기, `writer_epoch`, `local_revision`과 정규화한 `last_snapshot_hash`를 사용해 재시도와 충돌을 구별한다. FINISH는 최종 스냅샷·종료 시각·최초 평가를 보존해 동일 요청을 확인할 수 있다. 기간이 끝나거나 기록이 논리 삭제된 뒤에도 이미 확정된 FINISH 확인 경로를 유지한다. 마지막 실제 운동 동기화 이후 24시간이 지난 ACTIVE는 AUTO_CLOSED 대상이다. 현행 멱등성의 근거는 세션과 수행·승인·변경 이력에 있다.
- 완료 세트는 당시 장비·승인 문맥을 보존한다. V22의 선택 `bodyweight_load`는 명시한 추가 중량이며 기존 BODYWEIGHT 중량을 재해석하지 않는다. V21의 선택 `measurement`는 실제 속도와 거리 출처를 저장한다. 기존 기록의 알 수 없는 거리 출처는 비워 둔다. 두 선택 필드는 기존 확정 JSON 및 해시의 의미를 바꾸지 않는다.
- 종료 후 정정·삭제는 현재 행과 `record_change_events`의 전후 값을 남긴다. 폐기된 누락 수행 복구의 기존 감사 데이터는 보존한다. 현행 종료 확인은 고정 FINISH와 서버 확정 사실을 사용한다. 공식 승인 사건은 `progress_change_events`에 저장되며 일반 배치의 승인 중량을 나타낸다. 디로딩 세션의 일반 승인과 승인 사건은 서버 및 V28 제약 트리거에서 차단한다.

[WorkoutSessionService](../../src/main/java/com/overload/overload_server/workoutsession/WorkoutSessionService.java) · [WorkoutSnapshotService](../../src/main/java/com/overload/overload_server/workoutsession/WorkoutSnapshotService.java) · [WorkoutRecordService](../../src/main/java/com/overload/overload_server/workoutsession/WorkoutRecordService.java) · [세션 API](../api/workout-sessions.md) · [유산소 실제 측정](../api/cardio-actual-measurements.md) · [맨몸 추가 부하](../api/bodyweight-additional-load.md)

### 통계와 디로딩

- **통계.** `PlanningRepository`는 적용 일정과 루틴 계획 이력, 최초 START/MISS를 묶어 예정일 근거를 읽는다. `StatisticsRepository`는 종료된 세션의 최초·적용 계획과 삭제되지 않은 수행 기록에서 활동량과 달성률 입력을 읽는다. 일반 계획 달성률 및 G3/G4 일반 근거에서 디로딩을 제외하고, 실제 활동 통계에는 유효한 디로딩 수행을 포함한다. `GrowthRepository`는 승인 사건과 당시 이름을 배치별로 읽는다. 통계 응답과 성장선은 조회 시 산출하며, 일별·디로딩 주간 판단만 별도의 판단 행으로 저장한다.
- **분석과 epoch.** 설정 변경은 `deload_analysis_versions`에 새 버전을 추가한다. ON→OFF는 현재 epoch를 유지하고 OFF→ON은 새 epoch를 시작한다. 주간 확정은 epoch별 `deload_weekly_assessments`에 입력·상태·분수 기여도·규칙 버전을 저장한다. 원본 정정에 따른 dirty/재검토 상태와 유효한 확정 구간을 분리한다. V29의 일반 뷰 `deload_analysis_contexts`는 분석 버전의 컬럼 전체에 nullable `resume_date date`를 추가한다. 같은 계정·세대의 epoch 시작 버전을 찾아 해당 버전이 참조하는 완료 기간의 `closed_date + 1`을 반환한다. 뷰는 별도 행을 저장하지 않는다.
- **실제 기간.** V27~V29는 기간, 임시 계획, 실제 세션과 종료 처리를 추가한다. 기간 시작은 원본 프리셋 ID·버전과 해당 루틴 계획을 복사한다. V30에서 일반 활성 프리셋 A와 선택 편성 원본 B를 구분하며 B는 순환 제외 프리셋일 수 있다. `workout_sessions`의 기간·임시 계획 ID는 함께 저장되며 소유자·세대·기간까지 같은 임시 계획을 참조한다. 원본 계획, 현재 계획, 실제 세션 및 종료 기록은 구분해 보존한다.
- **종료와 복귀.** 시작 시 활성 A와 자동 순환 ON/OFF를 유지하고 다음 순환 시각을 비운다. 일반 접근 복귀일에 A를 사용하고, ON이면 복귀일보다 뒤의 첫 월요일을 새 순환 기준으로 저장한다. 중간 월요일을 순환에 소비하거나 소급 적용 이력을 생성하지 않는다. 유효 종료 시각·날짜와 실제 처리 시각(API `processedAt`에 사용하는 기간 `updated_at`)을 구분한다. 완료 시 분석 상태에 따라 재개 버전·epoch를 기록하며, 종료 후에도 임시 계획과 과거 수행은 조회 근거로 남는다.

[PlanningRepository](../../src/main/java/com/overload/overload_server/statistics/PlanningRepository.java) · [StatisticsRepository](../../src/main/java/com/overload/overload_server/statistics/StatisticsRepository.java) · [GrowthRepository](../../src/main/java/com/overload/overload_server/statistics/GrowthRepository.java) · [DeloadAnalysisRepository](../../src/main/java/com/overload/overload_server/deload/DeloadAnalysisRepository.java) · [DeloadWeeklyRepository](../../src/main/java/com/overload/overload_server/deload/DeloadWeeklyRepository.java) · [DeloadPeriodRepository](../../src/main/java/com/overload/overload_server/deload/DeloadPeriodRepository.java) · [DeloadPeriodLifecycle](../../src/main/java/com/overload/overload_server/deload/DeloadPeriodLifecycle.java) · [통계 API](../api/statistics.md) · [디로딩 분석 API](../api/deload-analysis.md) · [디로딩 기간 API](../api/deload-periods.md)

<a id="workout-reset-data"></a>

## 9. 전체 운동 데이터 초기화

초기화는 현재 `users` 행의 배타적 잠금과 운동 쓰기의 공유·배타 잠금을 사용한다. 운동 데이터는 아래 순서로 해당 소유자와 세대의 행을 삭제한다. 세션 하위 행은 계정·세대로 제한한 `workout_sessions`에 조인한다.

| 순서 | 테이블과 관계 |
| --- | --- |
| 1 | `daily_training_assessments`, `workout_assessment_benchmarks`, `record_change_events`, `performed_sets`, `cardio_results`. 세션, 종목, 승인 요청 또는 일정의 참조를 먼저 제거한다. |
| 2 | `session_weight_approval_requests.expected_approval_event_id`만 NULL로 변경한 후 `progress_change_events`와 `session_weight_approval_requests`를 차례로 삭제한다. 요청의 self-FK는 같은 세대의 행을 한 문장으로 삭제한다. 이어 `session_exercises`, `workout_sessions`를 삭제한다. |
| 3 | `deload_weekly_assessments`, `deload_analysis_versions`, `deload_temporary_plans`, `deload_routines`, `deload_periods`. 주간 평가→epoch 및 분석→종료 기간 참조를 정리한다. 운동 세션의 임시 계획 참조는 앞 단계에서 제거된다. |
| 4 | `workout_calendar_control`, `weekly_schedule_versions`, `weekly_schedule_state`, `weekly_schedule_presets`, `routine_plan_history`, `routine_weight_placements`, `routine_cardio_placements`, `routines`. V60 가져오기 요청 정보는 루틴 행과 함께 삭제된다. |
| 5 | `exercise_combination_memos`, 연쇄 삭제되는 `exercise_combination_memo_writers`, `user_workout_settings`. |

같은 트랜잭션으로 `users.data_generation`을 증가시키고 `user_workout_settings`, `deload_analysis_versions`, `weekly_schedule_presets`, `weekly_schedule_state`를 새 세대에 생성한다. 다른 계정의 행과 아래 데이터를 보존한다.

- 계정·인증은 `users`의 나머지 컬럼, `auth_identities`, `google_signup_attempts`, `google_identity_change_versions`, `auth_device_sessions`, `spring_session`, `spring_session_attributes`에 남는다.
- OTP와 남용 방지는 `email_otp_challenges`, `email_otp_limits`, `email_otp_login_claims`, `email_otp_rate_limits`에 남는다.
- 공용 운동·분류·미디어는 `standard_exercise`, `exercise_alias`, `exercise_muscle`, `muscle`, `manufacturer`, `cardio_activity_catalog`, `exercise_source`, `exercise_db_v1_candidate`에 남는다. 계정의 시연 접근과 사용량은 `exercise_video_access`, `exercise_video_usage`에 남는다. `flyway_schema_history`도 보존한다.

회원 탈퇴는 같은 삭제 처리를 재사용하며 계정·로그인·계정의 시연 권한과 사용량도 정리한다. [SQL 삭제 순서](../../src/main/java/com/overload/overload_server/account/WorkoutDataDeletion.java) · [초기화 API](../api/workout-reset.md)

<a id="account-withdrawal-data"></a>

## 10. 회원 탈퇴의 물리 삭제와 로그인 세대

1. `account_login_boundary`의 단일 행을 갱신하고 `users`의 기존 계정 행을 잠근다. 계정의 데이터 세대 및 현재 JDBC 세션에 저장된 대표 이메일 소유 증명을 검증한 뒤, 기존 24개 운동 테이블의 물리 삭제를 실행한다. V60 가져오기 메타데이터는 `routines`에 포함된다.
2. `email_otp_challenges`에서 `reauth_user_id`가 일치하는 챌린지와 현재 계정의 고유 EMAIL 로그인 신원에 해당하는 LOGIN 챌린지를 찾는다. 연결된 `email_otp_limits.active_challenge_id`를 비우고 `email_otp_login_claims`와 챌린지를 차례로 삭제한다. UUID 기반 REAUTH·CONTACT_ENROLL·CONTACT_CHANGE 제한과 요청·검증 주소 버킷도 삭제한다. 공용 주소·IP 기반 버킷은 기존 제한 기간을 적용한다. 다른 계정의 대표 이메일이 같은 경우 대표 이메일 문자열만으로 그 계정의 챌린지를 선택하지 않는다.
3. google_identity_change_versions와 auth_identities를 같은 탈퇴 거래에서 제거한다. 사용자 및 세션에 연결된 google_signup_attempts는 연쇄 삭제된다.
4. `spring_session.principal_name`이 사용자 UUID이거나 그 사용자의 기기 멤버십에 연결된 JDBC 세션을 삭제한다. `spring_session_attributes`와 `auth_device_sessions`가 FK로 연쇄 삭제된다.
5. `users` 삭제로 `exercise_video_access`, `exercise_video_usage`, `support_inquiries`와 남아 있는 해당 사용자 멤버십이 FK로 연쇄 삭제된다. 공용 카탈로그와 다른 계정 행은 유지된다. 계정의 운동 세대 증가 및 초기 운동 생성은 전체 초기화 경로에서 수행한다.

V62는 V61의 적용 이력을 보존한다. `account_login_boundary`는 PK `singleton=TRUE`와 음이 아닌 BIGINT `generation`으로 구성되며 초기값은 0이다. 사용자 UUID, 신원 및 탈퇴 시각을 저장하는 열은 없다. `email_otp_challenges.login_generation`과 `auth_identities.login_generation`은 기본값 0의 non-null BIGINT다. V61에서 이어지는 신원은 세대 0에 속한다. Google 익명 시작은 같은 세대를 기존 JDBC Pending에 저장한다.

현재 존재하는 인증 신원은 사용자 및 신원 행을 잠근 뒤 연결 세대가 시도 세대 이하인지 확인한다. 신원이 없으면 새 트랜잭션에서 공용 세대 행의 공유 잠금 아래 현재 소유권을 재확인하고, 여전히 미귀속이면 시도 세대가 현재 세대와 일치할 때 신규 가입한다. 신규 가입·신원 연결·LOGIN OTP 발급은 공용 세대를 공유 잠금으로 읽어 저장하고, 탈퇴는 그 행을 먼저 배타 갱신한다. 로그인과 신원 연결은 이 순서를 따라 트랜잭션 간 소유권이 바뀌어도 이전 요청을 통과시키지 않는다. 탈퇴 트랜잭션이 롤백되면 공용 세대도 보존된다. 로그인 세대는 DB 잠금으로 순서를 보장하므로 애플리케이션과 DB 시계의 차이 또는 같은 시각의 이벤트에 의존하지 않는다. 신규 가입과 연결 시 기록한 세대는 현존하는 신원에만 귀속된다. V62는 계정별 챌린지 조회와 LOGIN 수신 주소 조회에 부분 인덱스를 추가한다. [마이그레이션](../../src/main/resources/db/migration/V62__fence_pending_logins_on_account_withdrawal.sql) · [탈퇴 API](../api/account-withdrawal.md)

## 11. Flyway 이력

적용된 SQL은 고치지 않습니다. 각 버전의 내용은 파일 이름과 SQL에서 확인합니다. 현재 구조를 읽을 때 헷갈리기 쉬운 버전만 적습니다.

| 버전 | 알아 둘 점 |
|---|---|
| V9~V10 | V9의 범용 운동 명령·동기화 테이블은 V10에서 제거했다 |
| V45 | 근육 카탈로그를 32종으로 다시 만들었다 |
| V52 | 빈 `exercise_definitions`를 제거했다 |
| V54 | `exercise_gif_access`를 `exercise_video_access`로 바꿨다 |
| V58 | 고정 휴식 컬럼을 `rest_intervals` 배열로 바꿨다 |
| V70~V71 | V70의 휴식 날짜 테이블은 V71에서 제거했다. 배정이 없으면 휴식이다 |
| V72 | 이메일 원문을 암호문과 HMAC으로 바꿨다. 평문 자료가 남은 DB에서는 적용을 멈춘다 |
| V73, V75 | 디로딩 보호 함수만 바꿨다 |
| V79, V81 | 평균 심박수 값을 지우고 목표 심박수를 껐다 |
| V82~V83 | 삭제한 운동의 값과 그 값에서 나온 평가·권고 참조를 함께 지운다 |
| V87 | 연락처 이메일을 로그인 이메일 하나로 합쳤다 |
| V88 | 계정별 가이드 상태 테이블을 더했다 |
| V89 | 회원 문의 테이블을 더했다 |
| V90 | 근육의 기본 분류 컬럼 두 개를 지웠다. 분류는 운동마다 저장한다 |
| V91 | 모든 운동에 똑같이 쓰는 휴식 시간과 사용할 휴식 방식을 휴식 설정에 추가했다 |

JPA는 `ddl-auto=validate`이며 Spring Session의 자체 초기화는 끕니다. 복합 FK, 부분 인덱스, 트리거, 함수는 Flyway SQL이 정의합니다. 봉인된 계획·평가·기록은 트리거로 바꿀 수 없게 막습니다.
