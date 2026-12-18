# Overload DB 설계서

## 기준과 범위

소스 기준 최신 스키마는 [Flyway V1~V74](../../src/main/resources/db/migration/)의 누적 결과다. 아래 집계는 2026-12-02 공통 검수 4175의 PostgreSQL 18.6에서 읽기 전용으로 대조한 V55 카탈로그다. 개인 개발·보존·공통 검수·운영 DB의 적용 상태는 별도로 확인한다. [검수 환경](../engineering/test-environment.md)

[ERD](erd.md)는 관계를, 이 문서는 컬럼, 제약조건, 인덱스와 보존 경계를 설명한다. 적용 기준은 Flyway이며 [API 계약](../api/)은 요청·응답을 정의한다. DB 제약보다 좁은 쓰기 조건은 서버 코드와 함께 읽는다.

| 항목 | 4175 V55 카탈로그 |
| --- | ---: |
| 기본 테이블 / 컬럼 | 47 / 469 |
| PK / FK / UNIQUE / CHECK / NOT NULL | 47 / 70 / 27 / 232 / 331 |
| 인덱스 / 시퀀스 | 111 / 1 |
| 사용자 정의 함수 / 비내부 트리거 / 뷰 | 28 / 28 / 1 |

컬럼의 `YES`/`NO`는 NULL 허용 여부다. `—`는 해당 표에서 별도 기본값, 키 또는 지원 제약조건이 없음을 뜻한다. 생성식은 기본값과 구분했다. 복합 키의 컬럼 조합과 순서는 제약조건 표를 따른다. FK는 PostgreSQL 기본 `MATCH SIMPLE`을 사용한다. `ON UPDATE`는 모두 `NO ACTION`이고, 삭제 동작은 각 FK에 표시했다. 인덱스 정의의 `public.`은 카탈로그에 출력된 스키마 한정 이름이다.

## 목차

- [계정·인증·휴식 설정](#1-계정인증휴식-설정)
- [OTP·로그인 세션](#2-otp로그인-세션)
- [운동 카탈로그·루틴](#3-운동-카탈로그루틴)
- [주간 프리셋·일정·일별 판단](#4-주간-프리셋일정일별-판단)
- [운동 세션·수행·정정·성장](#5-운동-세션수행정정성장)
- [디로딩 분석·기간·임시 계획](#6-디로딩-분석기간임시-계획)
- [Flyway 메타데이터](#7-flyway-메타데이터)
- [뷰와 데이터 보존](#8-뷰와-데이터-보존)
- [Flyway 변경 이력](#9-flyway-변경-이력)

## 1. 계정·인증·휴식 설정

사용자 소유권의 기준은 계정 ID다. 운동 도메인에는 현재 데이터 세대를 함께 저장하고 복합 FK로 보호한다. [V61 전체 초기화](#workout-reset-data)는 기존 운동 행을 삭제하고 계정의 세대를 증가시킨다.

[`users`](#users) · [`auth_identities`](#auth_identities) · [`user_reauthentication_emails`](#user_reauthentication_emails) · [`reauth_email_candidates`](#reauth_email_candidates) · [`google_identity_change_versions`](#google_identity_change_versions) · [`user_workout_settings`](#user_workout_settings)

### `users`

계정과 현재 운동 데이터 세대. 인증 연결과 운동 데이터의 소유권 기준이다.

근거 [V1](../../src/main/resources/db/migration/V1__create_users.sql) · [V2](../../src/main/resources/db/migration/V2__create_account_provisioning.sql)

| 컬럼 | PostgreSQL 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | NO | — | PK | 행 식별자. |
| `data_generation` | `bigint` | NO | `0` | — | 소유 계정의 운동 데이터 세대. |
| `nickname` | `text` | YES | — | — | 계정 표시명. |
| `created_at` | `timestamp with time zone` | NO | `CURRENT_TIMESTAMP` | — | 생성 시각. |
| `updated_at` | `timestamp with time zone` | NO | `CURRENT_TIMESTAMP` | — | 마지막 갱신 시각. |

| 종류 | 제약조건 | 정의 |
| --- | --- | --- |
| PK | `users_pkey` | `PRIMARY KEY (id)` |
| UNIQUE | `users_id_generation_unique` | `UNIQUE (id, data_generation)` |
| CHECK | `users_data_generation_nonnegative` | `CHECK ((data_generation >= 0))` |

| 인덱스 | 정의 | 지원 제약조건 |
| --- | --- | --- |
| `users_id_generation_unique` | `CREATE UNIQUE INDEX users_id_generation_unique ON public.users USING btree (id, data_generation)` | `users_id_generation_unique` |
| `users_pkey` | `CREATE UNIQUE INDEX users_pkey ON public.users USING btree (id)` | `users_pkey` |

### `auth_identities`

인증 공급자 식별자. 공급자·발급자·주체로 계정을 찾고, Google 재인증은 소유자를 함께 확인한다.

근거 [V2](../../src/main/resources/db/migration/V2__create_account_provisioning.sql) · [V5](../../src/main/resources/db/migration/V5__add_email_reauthentication.sql)

| 컬럼 | PostgreSQL 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | NO | — | PK | 행 식별자. |
| `user_id` | `uuid` | NO | — | FK | 소유 계정 ID. |
| `provider` | `text` | NO | — | — | 인증 공급자 코드. |
| `issuer` | `text` | NO | — | — | 발급자 식별자. |
| `subject` | `text` | NO | — | — | Google은 sub, EMAIL은 정규화 이메일의 HMAC-SHA-256 64자리 hex. |
| `email_ciphertext` | `bytea` | YES | — | — | EMAIL에 필수이며 Google에서 NULL. 키 교체 시 로그인 주소 검색값을 재생성한다. |
| `created_at` | `timestamp with time zone` | NO | `CURRENT_TIMESTAMP` | — | 생성 시각. |

| 종류 | 제약조건 | 정의 |
| --- | --- | --- |
| PK | `auth_identities_pkey` | `PRIMARY KEY (id)` |
| FK | `auth_identities_user_id_fkey` | `FOREIGN KEY (user_id) REFERENCES users(id)` · 삭제 `NO ACTION` |
| UNIQUE | `auth_identities_credential_unique` | `UNIQUE (provider, issuer, subject)` |
| UNIQUE | `auth_identities_owner_id_unique` | `UNIQUE (user_id, id)` |
| CHECK | `auth_identities_issuer_check` | `CHECK ((issuer !~ '^[[:space:]]*$'::text))` |
| CHECK | `auth_identities_provider_issuer` | `CHECK ((((provider = 'google'::text) AND (issuer = 'https://accounts.google.com'::text)) OR ((provider = 'email'::text) AND (issuer = 'overload:email'::text))))` |
| CHECK | `auth_identities_subject_check` | `CHECK ((subject !~ '^[[:space:]]*$'::text))` |

| 인덱스 | 정의 | 지원 제약조건 |
| --- | --- | --- |
| `auth_identities_credential_unique` | `CREATE UNIQUE INDEX auth_identities_credential_unique ON public.auth_identities USING btree (provider, issuer, subject)` | `auth_identities_credential_unique` |
| `auth_identities_owner_id_unique` | `CREATE UNIQUE INDEX auth_identities_owner_id_unique ON public.auth_identities USING btree (user_id, id)` | `auth_identities_owner_id_unique` |
| `auth_identities_pkey` | `CREATE UNIQUE INDEX auth_identities_pkey ON public.auth_identities USING btree (id)` | `auth_identities_pkey` |
| `auth_identities_user_id_index` | `CREATE INDEX auth_identities_user_id_index ON public.auth_identities USING btree (user_id)` | — |

### `user_reauthentication_emails`

사용자의 재인증 이메일과 검증 상태. 물리 계정 삭제 시 연쇄 삭제된다. 대표 주소를 바꿔도 행 ID와 참조는 유지하고 이전 증명을 폐기하기 위해 새 `proof_id`를 부여한다. 변경 이력이 없으면 행 ID로 증명을 확인한다.

근거 [V6](../../src/main/resources/db/migration/V6__add_reauthentication_emails.sql) · [V76](../../src/main/resources/db/migration/V76__allow_representative_email_change.sql)

| 컬럼 | PostgreSQL 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `user_id` | `uuid` | NO | — | PK, FK | 소유 계정 ID. |
| `id` | `uuid` | NO | — | UK | 행 식별자. |
| `proof_id` | `uuid` | YES | — | UK | 변경된 대표 주소의 증명 식별자. |
| `email_lookup` | `text` | NO | — | — | 정규화 이메일의 검색 HMAC. |
| `email_ciphertext` | `bytea` | NO | — | — | 버전·nonce·AES-256-GCM 암호문과 태그. |
| `masked_email` | `text` | NO | — | — | 계정 조회에 제공하는 표시값. |
| `status` | `text` | NO | `'VERIFIED'::text` | — | 행의 수명주기 상태. |
| `verified_at` | `timestamp with time zone` | NO | — | — | 연락처 검증 시각. |
| `verification_source` | `text` | NO | — | — | 연락처 검증 경로. |

| 종류 | 제약조건 | 정의 |
| --- | --- | --- |
| PK | `user_reauthentication_emails_pkey` | `PRIMARY KEY (user_id)` |
| FK | `user_reauthentication_emails_user_id_fkey` | `FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE` |
| UNIQUE | `user_reauthentication_emails_id_key` | `UNIQUE (id)` |
| UNIQUE | `user_reauthentication_emails_proof_id_key` | `UNIQUE (proof_id)` |
| UNIQUE | `user_reauthentication_emails_user_id_id_key` | `UNIQUE (user_id, id)` |
| CHECK | `user_reauthentication_emails_status_check` | `CHECK ((status = 'VERIFIED'::text))` |
| CHECK | `user_reauthentication_emails_verification_source_check` | `CHECK ((verification_source = ANY (ARRAY['HISTORICAL_OTP'::text, 'EMAIL_LOGIN_OTP'::text, 'GOOGLE_EMAIL_OTP'::text, 'LOCAL_TEST'::text, 'CONTACT_CHANGE_OTP'::text])))` |

| 인덱스 | 정의 | 지원 제약조건 |
| --- | --- | --- |
| `user_reauthentication_emails_id_key` | `CREATE UNIQUE INDEX user_reauthentication_emails_id_key ON public.user_reauthentication_emails USING btree (id)` | `user_reauthentication_emails_id_key` |
| `user_reauthentication_emails_pkey` | `CREATE UNIQUE INDEX user_reauthentication_emails_pkey ON public.user_reauthentication_emails USING btree (user_id)` | `user_reauthentication_emails_pkey` |
| `user_reauthentication_emails_user_id_id_key` | `CREATE UNIQUE INDEX user_reauthentication_emails_user_id_id_key ON public.user_reauthentication_emails USING btree (user_id, id)` | `user_reauthentication_emails_user_id_id_key` |

### `reauth_email_candidates`

Google 연결에 귀속된 재인증 이메일 등록 후보. 사용·만료·무효화 및 퇴역 식별자 근거를 보존한다. 계정 FK는 연쇄 삭제한다.

근거 [V6](../../src/main/resources/db/migration/V6__add_reauthentication_emails.sql) · [V8](../../src/main/resources/db/migration/V8__preserve_google_unlink_references.sql)

| 컬럼 | PostgreSQL 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | NO | — | PK | 행 식별자. |
| `user_id` | `uuid` | NO | — | FK | 소유 계정 ID. |
| `google_identity_id` | `uuid` | YES | — | FK | 현재 Google 인증 식별자 ID. |
| `google_subject` | `text` | NO | — | — | 검증 시점의 Google 주체 값. |
| `email_lookup` | `text` | NO | — | — | 정규화 이메일의 검색 HMAC. |
| `email_ciphertext` | `bytea` | NO | — | — | 버전·nonce·AES-256-GCM 암호문과 태그. |
| `masked_email` | `text` | NO | — | — | 계정 조회에 제공하는 표시값. |
| `binding_hash` | `character(64)` | NO | — | — | 요청이 묶인 브라우저 바인딩 해시. |
| `expires_at` | `timestamp with time zone` | NO | — | — | 만료 시각. |
| `consumed_at` | `timestamp with time zone` | YES | — | — | 사용된 시각. |
| `retired_google_identity_id` | `uuid` | YES | — | — | 교체된 Google 식별자의 과거 UUID. |
| `invalidated_at` | `timestamp with time zone` | YES | — | — | 후보가 무효화된 시각. |

| 종류 | 제약조건 | 정의 |
| --- | --- | --- |
| PK | `reauth_email_candidates_pkey` | `PRIMARY KEY (id)` |
| FK | `reauth_email_candidate_identity_fk` | `FOREIGN KEY (user_id, google_identity_id) REFERENCES auth_identities(user_id, id)` · 삭제 `NO ACTION` |
| FK | `reauth_email_candidates_user_id_fkey` | `FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE` |
| UNIQUE | `reauth_email_candidates_user_id_id_key` | `UNIQUE (user_id, id)` |
| CHECK | `reauth_email_candidates_check` | `CHECK ((((google_identity_id IS NOT NULL) AND (retired_google_identity_id IS NULL)) OR ((google_identity_id IS NULL) AND (retired_google_identity_id IS NOT NULL) AND (invalidated_at IS NOT NULL))))` |

| 인덱스 | 정의 | 지원 제약조건 |
| --- | --- | --- |
| `reauth_email_candidates_owner_index` | `CREATE INDEX reauth_email_candidates_owner_index ON public.reauth_email_candidates USING btree (user_id)` | — |
| `reauth_email_candidates_pkey` | `CREATE UNIQUE INDEX reauth_email_candidates_pkey ON public.reauth_email_candidates USING btree (id)` | `reauth_email_candidates_pkey` |
| `reauth_email_candidates_user_id_id_key` | `CREATE UNIQUE INDEX reauth_email_candidates_user_id_id_key ON public.reauth_email_candidates USING btree (user_id, id)` | `reauth_email_candidates_user_id_id_key` |

### `google_identity_change_versions`

Google 식별자 연결 변경 버전을 사용자별로 관리한다.

근거 [V8](../../src/main/resources/db/migration/V8__preserve_google_unlink_references.sql)

| 컬럼 | PostgreSQL 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `user_id` | `uuid` | NO | — | PK, FK | 소유 계정 ID. |
| `version` | `bigint` | NO | — | — | 행 또는 이력의 버전. |

| 종류 | 제약조건 | 정의 |
| --- | --- | --- |
| PK | `google_identity_change_versions_pkey` | `PRIMARY KEY (user_id)` |
| FK | `google_identity_change_versions_user_id_fkey` | `FOREIGN KEY (user_id) REFERENCES users(id)` · 삭제 `NO ACTION` |
| CHECK | `google_identity_change_versions_version_check` | `CHECK ((version >= 0))` |

| 인덱스 | 정의 | 지원 제약조건 |
| --- | --- | --- |
| `google_identity_change_versions_pkey` | `CREATE UNIQUE INDEX google_identity_change_versions_pkey ON public.google_identity_change_versions USING btree (user_id)` | `google_identity_change_versions_pkey` |

### `user_workout_settings`

계정별 가변 휴식 구간과 알림을 버전이 있는 한 행에 저장한다. V58은 V50의 네 정수 컬럼 값을 기존 경계 순서의 배열로 변환한 뒤 해당 컬럼과 개별 CHECK를 제거한다. 사용자·세대 복합 FK와 설정 버전·시각·알림은 보존한다. JPA는 전체 배열을 JSONB로 매핑하며 API가 순서·연속성·상한을 검증한다. [통합 설정 API](../api/workout-online-write.md#patch-apiv1workout-settings)

근거 [V2](../../src/main/resources/db/migration/V2__create_account_provisioning.sql) · [V9](../../src/main/resources/db/migration/V9__add_workout_write_foundation.sql) · [V10](../../src/main/resources/db/migration/V10__remove_obsolete_workout_command_storage.sql) · [V50](../../src/main/resources/db/migration/V50__unify_account_workout_settings.sql) · [V58](../../src/main/resources/db/migration/V58__store_variable_rest_intervals.sql)

| 컬럼 | PostgreSQL 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `user_id` | `uuid` | NO | — | PK, FK | 소유 계정 ID. |
| `data_generation` | `bigint` | NO | — | FK | 소유 계정의 운동 데이터 세대. |
| `created_at` | `timestamp with time zone` | NO | `CURRENT_TIMESTAMP` | — | 생성 시각. |
| `updated_at` | `timestamp with time zone` | NO | `CURRENT_TIMESTAMP` | — | 마지막 갱신 시각. |
| `version` | `bigint` | NO | `0` | — | 행 또는 이력의 버전. |
| `rest_intervals` | `jsonb` | NO | 1~5회 210초, 6~10회 180초, 11~15회 120초, 16회 이상 90초 (V61 신규 행) | — | 순서가 있는 `{minReps,maxReps,seconds}` 배열. 마지막 `maxReps`는 JSON null. |
| `visual` | `text` | NO | `'FLASH'::text` | — | 시각 모드. |
| `top` | `boolean` | NO | `true` | — | 타이머 상단 시각 표시. |
| `bottom` | `boolean` | NO | `true` | — | 타이머 하단 시각 표시. |
| `threshold_seconds` | `integer` | NO | `5` | — | 종료 직전 표시 기준 초. |
| `end_sound` | `boolean` | NO | `true` | — | 종료음 사용. |
| `middle_sound` | `boolean` | NO | `false` | — | 중간음 사용. |
| `middle_at_seconds` | `integer` | NO | `30` | — | 중간음 기준 남은 초. |
| `volume` | `integer` | NO | `70` | — | 0~100 음량. |

| 종류 | 제약조건 | 정의 |
| --- | --- | --- |
| PK | `user_workout_settings_pkey` | `PRIMARY KEY (user_id)` |
| FK | `user_workout_settings_owner_generation_fk` | `FOREIGN KEY (user_id, data_generation) REFERENCES users(id, data_generation)` · 삭제 `NO ACTION` |
| CHECK | `user_workout_settings_data_generation_check` | `CHECK ((data_generation >= 0))` |
| CHECK | `user_workout_settings_middle_at_seconds_check` | `CHECK ((middle_at_seconds = ANY (ARRAY[20, 30, 60])))` |
| CHECK | `user_workout_settings_rest_intervals_check` | 비어 있지 않은 JSON 배열. 각 항목은 객체이며 `seconds`는 0~3600 범위의 정수 값. |
| CHECK | `user_workout_settings_threshold_seconds_check` | `CHECK ((threshold_seconds = ANY (ARRAY[3, 5, 10])))` |
| CHECK | `user_workout_settings_version_check` | `CHECK ((version >= 0))` |
| CHECK | `user_workout_settings_visual_check` | `CHECK ((visual = ANY (ARRAY['OFF'::text, 'DIM'::text, 'FLASH'::text])))` |
| CHECK | `user_workout_settings_volume_check` | `CHECK (((volume >= 0) AND (volume <= 100)))` |

| 인덱스 | 정의 | 지원 제약조건 |
| --- | --- | --- |
| `user_workout_settings_pkey` | `CREATE UNIQUE INDEX user_workout_settings_pkey ON public.user_workout_settings USING btree (user_id)` | `user_workout_settings_pkey` |

## 2. OTP·로그인 세션

OTP 발급·검증·한도, Spring Session과 로그인 기기 멤버십을 저장한다.

[`email_otp_limits`](#email_otp_limits) · [`email_otp_challenges`](#email_otp_challenges) · [`email_otp_login_claims`](#email_otp_login_claims) · [`email_otp_rate_limits`](#email_otp_rate_limits) · [`spring_session`](#spring_session) · [`spring_session_attributes`](#spring_session_attributes) · [`auth_device_sessions`](#auth_device_sessions)

### `email_key_configuration`

V72는 단일 행의 `singleton` (BOOLEAN PK)과 `key_check` (BYTEA)를 추가한다. 키에 바인딩된
암호문으로 외부 비밀의 일치를 확인한다. 키 자체는 DB에 저장하지 않는다. 기존 EMAIL·연락처·후보·OTP
제한 자료가 있는 DB는 V72 적용 시 중단한다. [V72](../../src/main/resources/db/migration/V72__protect_authentication_email_addresses.sql)

### `email_otp_limits`

이메일·목적별 활성 챌린지, 발급 간격과 실패 윈도우를 관리한다.

근거 [V4](../../src/main/resources/db/migration/V4__create_email_otp.sql) · [V5](../../src/main/resources/db/migration/V5__add_email_reauthentication.sql) · [V6](../../src/main/resources/db/migration/V6__add_reauthentication_emails.sql)

| 컬럼 | PostgreSQL 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `email_key` | `character(64)` | NO | — | PK, FK | 정규화된 이메일 제한 키. |
| `purpose` | `text` | NO | — | PK, FK | OTP 또는 요청 한도 목적. |
| `active_challenge_id` | `uuid` | YES | — | FK | 현재 활성 챌린지 ID. |
| `last_issued_at` | `timestamp with time zone` | YES | — | — | 최근 발급 시각. |
| `failed_attempts` | `integer` | NO | `0` | — | 검증 실패 횟수. |
| `failure_window_end` | `timestamp with time zone` | NO | — | — | 실패 집계 윈도우 종료 시각. |

| 종류 | 제약조건 | 정의 |
| --- | --- | --- |
| PK | `email_otp_limits_pkey` | `PRIMARY KEY (email_key, purpose)` |
| FK | `email_otp_active_challenge_fk` | `FOREIGN KEY (email_key, purpose, active_challenge_id) REFERENCES email_otp_challenges(email_key, purpose, id)` · 삭제 `NO ACTION` |
| CHECK | `email_otp_limits_failed_attempts_check` | `CHECK (((failed_attempts >= 0) AND (failed_attempts <= 5)))` |
| CHECK | `email_otp_limits_purpose_check` | `CHECK ((purpose = ANY (ARRAY['LOGIN'::text, 'REAUTH'::text, 'CONTACT_ENROLL'::text, 'CONTACT_CHANGE'::text])))` |

| 인덱스 | 정의 | 지원 제약조건 |
| --- | --- | --- |
| `email_otp_limits_pkey` | `CREATE UNIQUE INDEX email_otp_limits_pkey ON public.email_otp_limits USING btree (email_key, purpose)` | `email_otp_limits_pkey` |

### `email_otp_challenges`

이메일 OTP 챌린지와 검증 수명주기. 재인증에는 현재 연락처·인증 식별자와 퇴역 식별자를 구분한다.
V72에서 수신 주소 컬럼과 LOGIN 수신자 인덱스를 제거했다. 기존 `(email_key, purpose, id)`
유일 인덱스로 HMAC 기반 로그인 주소를 찾는다.

근거 [V4](../../src/main/resources/db/migration/V4__create_email_otp.sql) · [V5](../../src/main/resources/db/migration/V5__add_email_reauthentication.sql) · [V6](../../src/main/resources/db/migration/V6__add_reauthentication_emails.sql) · [V7](../../src/main/resources/db/migration/V7__preserve_retired_email_otp_identity_references.sql) · [V8](../../src/main/resources/db/migration/V8__preserve_google_unlink_references.sql)

| 컬럼 | PostgreSQL 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | NO | — | PK | 행 식별자. |
| `email_key` | `character(64)` | NO | — | FK | 정규화된 이메일 제한 키. |
| `purpose` | `text` | NO | — | FK | OTP 또는 요청 한도 목적. |
| `binding_hash` | `character(64)` | NO | — | — | 요청이 묶인 브라우저 바인딩 해시. |
| `verifier` | `bytea` | NO | — | — | OTP 검증에 쓰는 값. |
| `failed_attempts` | `integer` | NO | `0` | — | 검증 실패 횟수. |
| `state` | `text` | NO | — | — | 처리 또는 판단 상태. |
| `issued_at` | `timestamp with time zone` | NO | — | — | 챌린지 발급 시각. |
| `expires_at` | `timestamp with time zone` | NO | — | — | 만료 시각. |
| `accepted_at` | `timestamp with time zone` | YES | — | — | 챌린지 수락 시각. |
| `consumed_at` | `timestamp with time zone` | YES | — | — | 사용된 시각. |
| `reauth_user_id` | `uuid` | YES | — | FK | 재인증 대상 계정 ID. |
| `reauth_identity_id` | `uuid` | YES | — | FK | 현재 재인증 식별자 ID. |
| `reauth_contact_id` | `uuid` | YES | — | FK | 검증된 재인증 연락처 ID. |
| `retired_reauth_identity_id` | `uuid` | YES | — | — | 교체된 재인증 식별자의 과거 UUID. |

| 종류 | 제약조건 | 정의 |
| --- | --- | --- |
| PK | `email_otp_challenges_pkey` | `PRIMARY KEY (id)` |
| FK | `email_otp_challenges_email_key_purpose_fkey` | `FOREIGN KEY (email_key, purpose) REFERENCES email_otp_limits(email_key, purpose)` · 삭제 `NO ACTION` |
| FK | `email_otp_challenges_reauth_user_id_reauth_contact_id_fkey` | `FOREIGN KEY (reauth_user_id, reauth_contact_id) REFERENCES user_reauthentication_emails(user_id, id)` · 삭제 `NO ACTION` |
| FK | `email_otp_reauth_identity_fk` | `FOREIGN KEY (reauth_user_id, reauth_identity_id) REFERENCES auth_identities(user_id, id)` · 삭제 `NO ACTION` |
| FK | `email_otp_reauth_user_fk` | `FOREIGN KEY (reauth_user_id) REFERENCES users(id)` · 삭제 `NO ACTION` |
| UNIQUE | `email_otp_challenges_email_key_purpose_id_key` | `UNIQUE (email_key, purpose, id)` |
| CHECK | `email_otp_challenges_check` | `CHECK ((expires_at > issued_at))` |
| CHECK | `email_otp_challenges_check1` | `CHECK (((state = 'CONSUMED'::text) = (consumed_at IS NOT NULL)))` |
| CHECK | `email_otp_challenges_check2` | `CHECK (((state <> 'ACTIVE'::text) OR (accepted_at IS NOT NULL)))` |
| CHECK | `email_otp_challenges_failed_attempts_check` | `CHECK (((failed_attempts >= 0) AND (failed_attempts <= 5)))` |
| CHECK | `email_otp_challenges_purpose_check` | `CHECK ((purpose = ANY (ARRAY['LOGIN'::text, 'REAUTH'::text, 'CONTACT_ENROLL'::text, 'CONTACT_CHANGE'::text])))` |
| CHECK | `email_otp_challenges_state_check` | `CHECK ((state = ANY (ARRAY['PENDING'::text, 'ACTIVE'::text, 'FAILED'::text, 'REVOKED'::text, 'CONSUMED'::text])))` |
| CHECK | `email_otp_challenges_verifier_check` | `CHECK ((octet_length(verifier) = 32))` |
| CHECK | `email_otp_reauth_binding_check` | LOGIN은 계정과 신원 참조가 없다. REAUTH는 계정과 연락처 또는 현행·퇴역 신원을 요구한다. CONTACT_ENROLL은 계정과 현행·퇴역 신원을, CONTACT_CHANGE는 계정과 현재 연락처를 요구한다. [V76 정의](../../src/main/resources/db/migration/V76__allow_representative_email_change.sql) |

| 인덱스 | 정의 | 지원 제약조건 |
| --- | --- | --- |
| `email_otp_challenges_email_key_purpose_id_key` | `CREATE UNIQUE INDEX email_otp_challenges_email_key_purpose_id_key ON public.email_otp_challenges USING btree (email_key, purpose, id)` | `email_otp_challenges_email_key_purpose_id_key` |
| `email_otp_challenges_expiry_index` | `CREATE INDEX email_otp_challenges_expiry_index ON public.email_otp_challenges USING btree (expires_at)` | — |
| `email_otp_challenges_pkey` | `CREATE UNIQUE INDEX email_otp_challenges_pkey ON public.email_otp_challenges USING btree (id)` | `email_otp_challenges_pkey` |

### `email_otp_login_claims`

브라우저 바인딩별 로그인 챌린지 수령 기록. 챌린지 참조와 중복 수령 방지 근거다.

근거 [V4](../../src/main/resources/db/migration/V4__create_email_otp.sql)

| 컬럼 | PostgreSQL 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `binding_hash` | `character(64)` | NO | — | PK | 요청이 묶인 브라우저 바인딩 해시. |
| `challenge_id` | `uuid` | NO | — | FK, UK | 연결된 챌린지 ID. |
| `claimed_at` | `timestamp with time zone` | NO | — | — | 바인딩에 로그인 챌린지를 등록한 시각. |

| 종류 | 제약조건 | 정의 |
| --- | --- | --- |
| PK | `email_otp_login_claims_pkey` | `PRIMARY KEY (binding_hash)` |
| FK | `email_otp_login_claims_challenge_id_fkey` | `FOREIGN KEY (challenge_id) REFERENCES email_otp_challenges(id)` · 삭제 `NO ACTION` |
| UNIQUE | `email_otp_login_claims_challenge_id_key` | `UNIQUE (challenge_id)` |

| 인덱스 | 정의 | 지원 제약조건 |
| --- | --- | --- |
| `email_otp_login_claims_challenge_id_key` | `CREATE UNIQUE INDEX email_otp_login_claims_challenge_id_key ON public.email_otp_login_claims USING btree (challenge_id)` | `email_otp_login_claims_challenge_id_key` |
| `email_otp_login_claims_pkey` | `CREATE UNIQUE INDEX email_otp_login_claims_pkey ON public.email_otp_login_claims USING btree (binding_hash)` | `email_otp_login_claims_pkey` |

### `email_otp_rate_limits`

목적별 요청 제한 버킷. 챌린지·사용자에 대한 FK는 없다.

근거 [V4](../../src/main/resources/db/migration/V4__create_email_otp.sql) · [V5](../../src/main/resources/db/migration/V5__add_email_reauthentication.sql) · [V6](../../src/main/resources/db/migration/V6__add_reauthentication_emails.sql)

| 컬럼 | PostgreSQL 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `bucket_key` | `character(64)` | NO | — | PK | 요청 제한 버킷 키. |
| `purpose` | `text` | NO | — | PK | OTP 또는 요청 한도 목적. |
| `window_started_at` | `timestamp with time zone` | NO | — | — | 요청 집계 윈도우 시작 시각. |
| `hits` | `integer` | NO | — | — | 현재 윈도우의 요청 횟수. |

| 종류 | 제약조건 | 정의 |
| --- | --- | --- |
| PK | `email_otp_rate_limits_pkey` | `PRIMARY KEY (bucket_key, purpose)` |
| CHECK | `email_otp_rate_limits_hits_check` | `CHECK ((hits >= 0))` |
| CHECK | `email_otp_rate_limits_purpose_check` | `CHECK ((purpose = ANY (ARRAY['LOGIN'::text, 'REAUTH'::text, 'CONTACT_ENROLL'::text, 'CONTACT_CHANGE'::text])))` |

| 인덱스 | 정의 | 지원 제약조건 |
| --- | --- | --- |
| `email_otp_rate_limits_pkey` | `CREATE UNIQUE INDEX email_otp_rate_limits_pkey ON public.email_otp_rate_limits USING btree (bucket_key, purpose)` | `email_otp_rate_limits_pkey` |

### `spring_session`

Spring Session JDBC의 로그인 세션, 만료 정보, principal 검색 키.

근거 [V3](../../src/main/resources/db/migration/V3__create_spring_session.sql)

| 컬럼 | PostgreSQL 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `primary_id` | `character(36)` | NO | — | PK | Spring Session 내부 PK. |
| `session_id` | `character(36)` | NO | — | — | 클라이언트와 연결하는 Spring Session ID. |
| `creation_time` | `bigint` | NO | — | — | 세션 생성 시각의 epoch 밀리초. |
| `last_access_time` | `bigint` | NO | — | — | 마지막 접근 시각의 epoch 밀리초. |
| `max_inactive_interval` | `integer` | NO | — | — | 최대 비활성 기간(초). |
| `expiry_time` | `bigint` | NO | — | — | 세션 만료 시각의 epoch 밀리초. |
| `principal_name` | `character varying(100)` | YES | — | — | Spring Session principal 인덱스 키. |

| 종류 | 제약조건 | 정의 |
| --- | --- | --- |
| PK | `spring_session_pk` | `PRIMARY KEY (primary_id)` |

| 인덱스 | 정의 | 지원 제약조건 |
| --- | --- | --- |
| `spring_session_ix1` | `CREATE UNIQUE INDEX spring_session_ix1 ON public.spring_session USING btree (session_id)` | — |
| `spring_session_ix2` | `CREATE INDEX spring_session_ix2 ON public.spring_session USING btree (expiry_time)` | — |
| `spring_session_ix3` | `CREATE INDEX spring_session_ix3 ON public.spring_session USING btree (principal_name)` | — |
| `spring_session_pk` | `CREATE UNIQUE INDEX spring_session_pk ON public.spring_session USING btree (primary_id)` | `spring_session_pk` |

### `spring_session_attributes`

Spring Session이 직렬화한 세션 속성. 부모 세션 삭제 시 연쇄 삭제된다.

근거 [V3](../../src/main/resources/db/migration/V3__create_spring_session.sql)

| 컬럼 | PostgreSQL 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `session_primary_id` | `character(36)` | NO | — | PK, FK | 부모 로그인 세션 내부 PK. |
| `attribute_name` | `character varying(200)` | NO | — | PK | 세션 속성 이름. |
| `attribute_bytes` | `bytea` | NO | — | — | 직렬화한 세션 속성. |

| 종류 | 제약조건 | 정의 |
| --- | --- | --- |
| PK | `spring_session_attributes_pk` | `PRIMARY KEY (session_primary_id, attribute_name)` |
| FK | `spring_session_attributes_fk` | `FOREIGN KEY (session_primary_id) REFERENCES spring_session(primary_id) ON DELETE CASCADE` |

| 인덱스 | 정의 | 지원 제약조건 |
| --- | --- | --- |
| `spring_session_attributes_pk` | `CREATE UNIQUE INDEX spring_session_attributes_pk ON public.spring_session_attributes USING btree (session_primary_id, attribute_name)` | `spring_session_attributes_pk` |

### `auth_device_sessions`

Spring Session과 계정·브라우저 기기 간 멤버십이다. 세션당 멤버십은 한 행이고 기기에는 여러 세션이 있을 수 있다. 로그인 기기와 운동 편집 기기는 독립적이다. [세션 보안](../engineering/security-session.md#로그인-기기와-원격-종료)

근거 [V51](../../src/main/resources/db/migration/V51__add_auth_device_sessions.sql) · [V59](../../src/main/resources/db/migration/V59__add_device_execution_environment.sql)

| 컬럼 | PostgreSQL 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | NO | — | PK | — |
| `user_id` | `uuid` | NO | — | FK | — |
| `device_id` | `uuid` | NO | — | — | — |
| `spring_session_primary_id` | `character(36)` | NO | — | FK, UNIQUE | — |
| `login_started_at` | `timestamp with time zone` | NO | — | — | — |
| `last_authenticated_at` | `timestamp with time zone` | NO | — | — | — |
| `os` | `text` | YES | — | — | — |
| `browser` | `text` | YES | — | — | — |
| `device_type` | `text` | YES | — | — | — |
| `execution_environment` | `text` | YES | — | CHECK | 로그인 기기의 마지막 실행 환경 관찰. 미확인은 NULL. |

| 종류 | 제약조건 | 정의 |
| --- | --- | --- |
| PK | `auth_device_sessions_pkey` | `PRIMARY KEY (id)` |
| FK | `auth_device_sessions_spring_session_primary_id_fkey` | `FOREIGN KEY (spring_session_primary_id) REFERENCES spring_session(primary_id) ON DELETE CASCADE` |
| FK | `auth_device_sessions_user_id_fkey` | `FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE` |
| UNIQUE | `auth_device_sessions_spring_session_primary_id_key` | `UNIQUE (spring_session_primary_id)` |
| CHECK | `auth_device_sessions_execution_environment_check` | `execution_environment IN ('BROWSER', 'STANDALONE')` |
| CHECK | `auth_device_sessions_device_type_check` | `CHECK ((device_type = ANY (ARRAY['DESKTOP'::text, 'MOBILE'::text, 'TABLET'::text])))` |

| 인덱스 | 정의 | 지원 제약조건 |
| --- | --- | --- |
| `auth_device_sessions_pkey` | `CREATE UNIQUE INDEX auth_device_sessions_pkey ON public.auth_device_sessions USING btree (id)` | `auth_device_sessions_pkey` |
| `auth_device_sessions_spring_session_primary_id_key` | `CREATE UNIQUE INDEX auth_device_sessions_spring_session_primary_id_key ON public.auth_device_sessions USING btree (spring_session_primary_id)` | `auth_device_sessions_spring_session_primary_id_key` |
| `auth_device_sessions_user_device_activity_idx` | `CREATE INDEX auth_device_sessions_user_device_activity_idx ON public.auth_device_sessions USING btree (user_id, device_id, last_authenticated_at DESC)` | — |

## 3. 운동 카탈로그·루틴

현행 근력 선택은 표준 운동과 선택 제조사를 사용한다. 유산소 배치는 선택한 카탈로그 항목 또는 기존 이름·종류를 보존한다.

[`standard_exercise`](#standard_exercise) · [`exercise_alias`](#exercise_alias) · [`muscle`](#muscle) · [`exercise_muscle`](#exercise_muscle) · [`exercise_source`](#exercise_source) · [`exercise_db_v1_candidate`](#exercise_db_v1_candidate) · [`exercise_video_access`](#exercise_video_access) · [`exercise_video_usage`](#exercise_video_usage) · [`manufacturer`](#manufacturer) · [`cardio_activity_catalog`](#cardio_activity_catalog) · [`routines`](#routines) · [`routine_weight_placements`](#routine_weight_placements) · [`routine_cardio_placements`](#routine_cardio_placements) · [`routine_plan_history`](#routine_plan_history) · [`exercise_combination_memos`](#exercise_combination_memos) · [`exercise_combination_memo_writers`](#exercise_combination_memo_writers)

V33의 표준 유산소 연결은 `standard_exercise.cardio_activity_id` → `cardio_activity_catalog.id`를 사용한다. 한 설정을 여러 운동이 공유한다. `routine_cardio_placements.standard_exercise_id`와 CARDIO의 `session_exercises.standard_exercise_id`는 과거 데이터에서 NULL이다. 신규 연결 세션은 당시 설정 ID·측정 종류·이름을 함께 저장한다. `cardio_results`는 계속 기존 세션 활동 ID를 참조한다. 기존 JSON·해시·기록 행을 변환하는 SQL은 없다. [V33 SQL](../../src/main/resources/db/migration/V33__link_standard_cardio_exercises.sql)

#### ExerciseDB V1 검수 대기

`exercise_db_v1_candidate`는 대소문자를 구분하는 원본 ID를 PK로 사용한다. `source_file_sha256`과 1부터 시작하는 `source_position` 조합은 고유하다. `original`에는 원본 JSON 객체와 순서 있는 배열을, `findings`에는 규칙으로 분석한 후보 근거를 저장한다. `review_draft`는 별도의 내부 초안이며 `draft_version`으로 동시 편집을 검증한다. 표준 운동 연결은 명시적 결정 후 V32의 `exercise_source`에서 관리한다. V34는 빈 테이블만 생성한다. [V34 SQL](../../src/main/resources/db/migration/V34__stage_exercisedb_v1_candidates.sql)

### `exercise_db_v1_candidate`

ExerciseDB V1의 비공개 원본, 검수 근거와 편집 초안이다. 원본과 실제 운동 연결은 `exercise_source`에서 관리한다.

근거 [V34](../../src/main/resources/db/migration/V34__stage_exercisedb_v1_candidates.sql)

| 컬럼 | PostgreSQL 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `source_exercise_id` | `text` | NO | — | PK | — |
| `source_file_sha256` | `text` | NO | — | UNIQUE | — |
| `source_position` | `integer` | NO | — | UNIQUE | — |
| `original` | `jsonb` | NO | — | — | — |
| `findings` | `jsonb` | NO | — | — | — |
| `review_draft` | `jsonb` | YES | — | — | — |
| `draft_version` | `bigint` | NO | `0` | — | — |

| 종류 | 제약조건 | 정의 |
| --- | --- | --- |
| PK | `exercise_db_v1_candidate_pkey` | `PRIMARY KEY (source_exercise_id)` |
| UNIQUE | `exercise_db_v1_candidate_source_file_sha256_source_position_key` | `UNIQUE (source_file_sha256, source_position)` |
| CHECK | `exercise_db_v1_candidate_check` | `CHECK (((jsonb_typeof(original) = 'object'::text) AND (original ? 'exerciseId'::text) AND ((original ->> 'exerciseId'::text) IS NOT NULL) AND ((original ->> 'exerciseId'::text) = source_exercise_id)))` |
| CHECK | `exercise_db_v1_candidate_draft_version_check` | `CHECK ((draft_version >= 0))` |
| CHECK | `exercise_db_v1_candidate_findings_check` | `CHECK ((jsonb_typeof(findings) = 'object'::text))` |
| CHECK | `exercise_db_v1_candidate_review_draft_check` | `CHECK ((jsonb_typeof(review_draft) = 'object'::text))` |
| CHECK | `exercise_db_v1_candidate_source_exercise_id_check` | `CHECK ((source_exercise_id ~ '^[A-Za-z0-9]{7}$'::text))` |
| CHECK | `exercise_db_v1_candidate_source_file_sha256_check` | `CHECK ((source_file_sha256 ~ '^[0-9a-f]{64}$'::text))` |
| CHECK | `exercise_db_v1_candidate_source_position_check` | `CHECK ((source_position > 0))` |

| 인덱스 | 정의 | 지원 제약조건 |
| --- | --- | --- |
| `exercise_db_v1_candidate_pkey` | `CREATE UNIQUE INDEX exercise_db_v1_candidate_pkey ON public.exercise_db_v1_candidate USING btree (source_exercise_id)` | `exercise_db_v1_candidate_pkey` |
| `exercise_db_v1_candidate_source_file_sha256_source_position_key` | `CREATE UNIQUE INDEX exercise_db_v1_candidate_source_file_sha256_source_position_key ON public.exercise_db_v1_candidate USING btree (source_file_sha256, source_position)` | `exercise_db_v1_candidate_source_file_sha256_source_position_key` |

### `standard_exercise`

표준 운동 카탈로그. 루틴 배치와 세션 운동이 참조하며 한국어 이름, 운동 유형, 기록 방식과 검수 상태를 저장한다.

근거 [V16](../../src/main/resources/db/migration/V16__create_standard_exercise_catalog.sql) · [V18](../../src/main/resources/db/migration/V18__add_standard_exercise_joint_type.sql) · [V32](../../src/main/resources/db/migration/V32__expand_standard_exercise_catalog.sql) · [V63](../../src/main/resources/db/migration/V63__add_exercise_load_semantics.sql)

| 컬럼 | PostgreSQL 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | NO | — | PK | 행 식별자. |
| `name` | `text` | NO | — | — | 표시 이름. |
| `is_active` | `boolean` | NO | `true` | — | 카탈로그 활성 여부. |
| `created_at` | `timestamp with time zone` | NO | `CURRENT_TIMESTAMP` | — | 생성 시각. |
| `updated_at` | `timestamp with time zone` | NO | `CURRENT_TIMESTAMP` | — | 마지막 갱신 시각. |
| `joint_type` | `text` | YES | — | — | 표준 운동의 관절 분류. |
| `exercise_type` | `text` | NO | `'WEIGHT'::text` | — | WEIGHT, CARDIO, STATIC_HOLD, STRETCH, OTHER. |
| `record_method` | `text` | NO | `'SETS_REPS'::text` | — | SETS_REPS, CARDIO, HOLD_DURATION, UNSPECIFIED. |
| `load_semantics` | `text` | YES | 'RESISTANCE' | — | SETS_REPS는 RESISTANCE 또는 ASSISTANCE. 다른 기록 방식은 명시적 NULL. |
| `ppl_split` | `text` | YES | — | — | 검수된 PPL 분류. |
| `front_back_split` | `text` | YES | — | — | 검수된 전면·후면 분류. |
| `instructions_ko` | `text` | YES | — | — | 한국어 운동 방법. |
| `equipment_description` | `text` | YES | — | — | 기구 설명. |
| `representative_gif_key` | `text` | YES | — | — | 운동당 하나의 비공개 대표 GIF 참조 키. |
| `muscle_targets_reviewed` | `boolean` | NO | `false` | — | 근육 타겟 검수 완료. |
| `splits_reviewed` | `boolean` | NO | `false` | — | 분할 검수 완료. |
| `cardio_activity_id` | `uuid` | YES | — | FK | 유산소 기록 설정 참조. |
| `reviewed_region_code` | `text` | YES | — | — | 검수된 신체 부위 분류. |

| 종류 | 제약조건 | 정의 |
| --- | --- | --- |
| PK | `standard_exercise_pkey` | `PRIMARY KEY (id)` |
| FK | `standard_exercise_cardio_activity_id_fkey` | `FOREIGN KEY (cardio_activity_id) REFERENCES cardio_activity_catalog(id)` · 삭제 `NO ACTION` |
| CHECK | `standard_exercise_check` | `CHECK (((cardio_activity_id IS NULL) OR (record_method = 'CARDIO'::text)))` |
| CHECK | `standard_exercise_equipment_description_check` | `CHECK ((equipment_description !~ '^[[:space:]]*$'::text))` |
| CHECK | `standard_exercise_exercise_type_check` | `CHECK ((exercise_type = ANY (ARRAY['WEIGHT'::text, 'CARDIO'::text, 'STATIC_HOLD'::text, 'STRETCH'::text, 'OTHER'::text])))` |
| CHECK | `standard_exercise_front_back_split_check` | `CHECK ((front_back_split = ANY (ARRAY['FRONT'::text, 'BACK'::text])))` |
| CHECK | `standard_exercise_instructions_ko_check` | `CHECK ((instructions_ko !~ '^[[:space:]]*$'::text))` |
| CHECK | `standard_exercise_joint_type_check` | `CHECK (((joint_type IS NULL) OR (joint_type = ANY (ARRAY['COMPOUND'::text, 'ISOLATION'::text, 'OTHER'::text]))))` |
| CHECK | `standard_exercise_load_semantics_check` | SETS_REPS에는 RESISTANCE 또는 ASSISTANCE가 필수이며 다른 기록 방식은 NULL. |
| CHECK | `standard_exercise_name_check` | `CHECK ((name !~ '^[[:space:]]*$'::text))` |
| CHECK | `standard_exercise_ppl_split_check` | `CHECK ((ppl_split = ANY (ARRAY['PUSH'::text, 'PULL'::text, 'LEGS'::text])))` |
| CHECK | `standard_exercise_record_method_check` | `CHECK ((record_method = ANY (ARRAY['SETS_REPS'::text, 'CARDIO'::text, 'HOLD_DURATION'::text, 'UNSPECIFIED'::text])))` |
| CHECK | `standard_exercise_representative_gif_key_check` | `CHECK ((representative_gif_key !~ '^[[:space:]]*$'::text))` |
| CHECK | `standard_exercise_reviewed_region_check` | `CHECK (((reviewed_region_code IS NULL) OR (splits_reviewed AND (reviewed_region_code = ANY (ARRAY['CHEST'::text, 'BACK'::text, 'SHOULDERS'::text, 'ARMS'::text, 'LEGS'::text, 'CORE'::text])))))` |

| 인덱스 | 정의 | 지원 제약조건 |
| --- | --- | --- |
| `standard_exercise_pkey` | `CREATE UNIQUE INDEX standard_exercise_pkey ON public.standard_exercise USING btree (id)` | `standard_exercise_pkey` |

### `exercise_alias`

표준 운동의 검색용 별칭과 정규화 키.

근거 [V16](../../src/main/resources/db/migration/V16__create_standard_exercise_catalog.sql)

| 컬럼 | PostgreSQL 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `standard_exercise_id` | `uuid` | NO | — | PK, FK | 표준 근력 운동 ID. |
| `alias` | `text` | NO | — | — | 검색에 사용하는 별칭. |
| `normalized_alias` | `text` | NO | — | PK | 검색용으로 정규화한 별칭. |

| 종류 | 제약조건 | 정의 |
| --- | --- | --- |
| PK | `exercise_alias_pkey` | `PRIMARY KEY (standard_exercise_id, normalized_alias)` |
| FK | `exercise_alias_standard_exercise_id_fkey` | `FOREIGN KEY (standard_exercise_id) REFERENCES standard_exercise(id)` · 삭제 `NO ACTION` |
| CHECK | `exercise_alias_alias_check` | `CHECK ((alias !~ '^[[:space:]]*$'::text))` |
| CHECK | `exercise_alias_normalized_alias_check` | `CHECK ((normalized_alias !~ '^[[:space:]]*$'::text))` |

| 인덱스 | 정의 | 지원 제약조건 |
| --- | --- | --- |
| `exercise_alias_pkey` | `CREATE UNIQUE INDEX exercise_alias_pkey ON public.exercise_alias USING btree (standard_exercise_id, normalized_alias)` | `exercise_alias_pkey` |

### `muscle`

근육 카탈로그와 그룹 코드. V32는 고정 UUID로 표준 근육 40개를 등록하며 기존 근육과 연결을 보존한다. 기본 분할은 운동별 분할을 자동 확정하는 데 사용하지 않는다.

근거 [V16](../../src/main/resources/db/migration/V16__create_standard_exercise_catalog.sql)

| 컬럼 | PostgreSQL 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | NO | — | PK | 행 식별자. |
| `group_code` | `text` | NO | — | — | 근육 그룹 코드. |
| `name` | `text` | NO | — | — | 표시 이름. |
| `is_active` | `boolean` | NO | `true` | — | 카탈로그 활성 여부. |
| `default_ppl_split` | `text` | YES | — | — | 근육의 기본 PPL 분류. |
| `default_front_back_split` | `text` | YES | — | — | 근육의 기본 전면·후면 분류. |
| `baseline_min` | `smallint` | YES | — | — | 기본 권장 범위 하한. |
| `baseline_max` | `smallint` | YES | — | — | 기본 권장 범위 상한. |
| `focus_min` | `smallint` | YES | — | — | 집중 권장 범위 하한. |
| `focus_max` | `smallint` | YES | — | — | 집중 권장 범위 상한. |
| `guide_grade` | `text` | YES | — | — | 권장 근거 등급. |
| `guide_source` | `text` | YES | — | — | 권장 근거 출처. |
| `display_order` | `smallint` | YES | — | UNIQUE | 표시 순서. |
| `recommendation_basis` | `text` | NO | `'MISSING'::text` | — | 운동 계획 권장 범위 근거. |

| 종류 | 제약조건 | 정의 |
| --- | --- | --- |
| PK | `muscle_pkey` | `PRIMARY KEY (id)` |
| UNIQUE | `muscle_display_order_key` | `UNIQUE (display_order)` |
| CHECK | `muscle_default_front_back_split_check` | `CHECK ((default_front_back_split = ANY (ARRAY['FRONT'::text, 'BACK'::text])))` |
| CHECK | `muscle_default_ppl_split_check` | `CHECK ((default_ppl_split = ANY (ARRAY['PUSH'::text, 'PULL'::text, 'LEGS'::text])))` |
| CHECK | `muscle_display_order_check` | `CHECK ((display_order > 0))` |
| CHECK | `muscle_group_code_check` | `CHECK ((group_code = ANY (ARRAY['CHEST'::text, 'BACK'::text, 'SHOULDERS'::text, 'ARMS'::text, 'LEGS'::text, 'CORE'::text])))` |
| CHECK | `muscle_name_check` | `CHECK ((name !~ '^[[:space:]]*$'::text))` |
| CHECK | `muscle_recommendation_check` | `CHECK (( CASE recommendation_basis WHEN 'SOURCE'::text THEN COALESCE((guide_grade = ANY (ARRAY['A'::text, 'B'::text, 'C'::text])), false) WHEN 'PRODUCT'::text THEN (guide_grade IS NULL) WHEN 'EXCLUDED'::text THEN (guide_grade IS NULL) WHEN 'MISSING'::text THEN (guide_grade IS NULL) ELSE false END AND (((recommendation_basis <> 'MISSING'::text) AND (guide_source IS NOT NULL) AND (length(btrim(guide_source)) > 0)) OR ((recommendation_basis = 'MISSING'::text) AND (guide_source IS NULL))) AND (((recommendation_basis = ANY (ARRAY['SOURCE'::text, 'PRODUCT'::text])) AND (baseline_min IS NOT NULL) AND (baseline_max IS NOT NULL) AND (focus_min IS NOT NULL) AND (focus_max IS NOT NULL) AND (baseline_min > 0) AND (baseline_max >= baseline_min) AND (focus_min >= baseline_min) AND (focus_max >= baseline_max) AND (focus_max >= focus_min)) OR ((recommendation_basis = ANY (ARRAY['EXCLUDED'::text, 'MISSING'::text])) AND (baseline_min IS NULL) AND (baseline_max IS NULL) AND (focus_min IS NULL) AND (focus_max IS NULL)))))` |

| 인덱스 | 정의 | 지원 제약조건 |
| --- | --- | --- |
| `muscle_display_order_key` | `CREATE UNIQUE INDEX muscle_display_order_key ON public.muscle USING btree (display_order)` | `muscle_display_order_key` |
| `muscle_pkey` | `CREATE UNIQUE INDEX muscle_pkey ON public.muscle USING btree (id)` | `muscle_pkey` |

### `exercise_muscle`

표준 운동과 근육의 다대다 매핑 및 근육 역할.

근거 [V16](../../src/main/resources/db/migration/V16__create_standard_exercise_catalog.sql)

| 컬럼 | PostgreSQL 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `standard_exercise_id` | `uuid` | NO | — | PK, FK, UNIQUE | 표준 근력 운동 ID. |
| `muscle_id` | `uuid` | NO | — | PK, FK | 근육 ID. |
| `role` | `text` | NO | — | — | 해당 표준 운동에서 근육이 맡는 역할. |
| `primary_order` | `integer` | YES | — | UNIQUE | PRIMARY의 양의 정수 순서. SECONDARY는 NULL. |

| 종류 | 제약조건 | 정의 |
| --- | --- | --- |
| PK | `exercise_muscle_pkey` | `PRIMARY KEY (standard_exercise_id, muscle_id)` |
| FK | `exercise_muscle_muscle_id_fkey` | `FOREIGN KEY (muscle_id) REFERENCES muscle(id)` · 삭제 `NO ACTION` |
| FK | `exercise_muscle_standard_exercise_id_fkey` | `FOREIGN KEY (standard_exercise_id) REFERENCES standard_exercise(id)` · 삭제 `NO ACTION` |
| UNIQUE | `exercise_muscle_primary_order_unique` | `UNIQUE (standard_exercise_id, primary_order)` |
| CHECK | `exercise_muscle_role_check` | `CHECK ((role = ANY (ARRAY['PRIMARY'::text, 'SECONDARY'::text])))` |
| CHECK | `exercise_muscle_role_order_check` | `CHECK ((((role = 'PRIMARY'::text) AND (primary_order IS NOT NULL) AND (primary_order > 0)) OR ((role = 'SECONDARY'::text) AND (primary_order IS NULL))))` |

| 인덱스 | 정의 | 지원 제약조건 |
| --- | --- | --- |
| `exercise_muscle_pkey` | `CREATE UNIQUE INDEX exercise_muscle_pkey ON public.exercise_muscle USING btree (standard_exercise_id, muscle_id)` | `exercise_muscle_pkey` |
| `exercise_muscle_primary_order_unique` | `CREATE UNIQUE INDEX exercise_muscle_primary_order_unique ON public.exercise_muscle USING btree (standard_exercise_id, primary_order)` | `exercise_muscle_primary_order_unique` |

V32는 기존 PRIMARY의 순서만 근육 UUID 오름차순으로 채운다. 관리용 백엔드 서비스는 연결 전체를 트랜잭션에서 교체하며 PRIMARY 순서를 1부터 연속으로 부여한다.

| 종류 | 제약조건 | 정의 |
| --- | --- | --- |
| PK | `exercise_muscle_pkey` | `PRIMARY KEY (standard_exercise_id, muscle_id)` |
| FK | `exercise_muscle_muscle_id_fkey` | `FOREIGN KEY (muscle_id) REFERENCES muscle(id)` · 삭제 `NO ACTION` |
| FK | `exercise_muscle_standard_exercise_id_fkey` | `FOREIGN KEY (standard_exercise_id) REFERENCES standard_exercise(id)` · 삭제 `NO ACTION` |
| UNIQUE | `exercise_muscle_primary_order_unique` | `UNIQUE (standard_exercise_id, primary_order)` |
| CHECK | `exercise_muscle_role_order_check` | PRIMARY는 1 이상, SECONDARY는 NULL. |
| CHECK | `exercise_muscle_role_check` | `CHECK ((role = ANY (ARRAY['PRIMARY'::text, 'SECONDARY'::text])))` |

| 인덱스 | 정의 | 지원 제약조건 |
| --- | --- | --- |
| `exercise_muscle_pkey` | `CREATE UNIQUE INDEX exercise_muscle_pkey ON public.exercise_muscle USING btree (standard_exercise_id, muscle_id)` | `exercise_muscle_pkey` |

### `exercise_source`

근거 [V32](../../src/main/resources/db/migration/V32__expand_standard_exercise_catalog.sql)

| 컬럼 | PostgreSQL 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `source_system` | `text` | NO | — | PK | EXERCISEDB_V1. |
| `source_exercise_id` | `text` | NO | — | PK | 원본 운동 식별자. |
| `standard_exercise_id` | `uuid` | NO | — | FK | `standard_exercise(id)` 참조. 한 표준 운동에 여러 원본을 연결할 수 있다. |
| `original_name` | `text` | NO | — | — | 원본 영어 운동명. |
| `original_gif_reference` | `text` | YES | — | — | 원본 GIF 주소 또는 참조 키. |

| 종류 | 제약조건 | 정의 |
| --- | --- | --- |
| PK | `exercise_source_pkey` | `PRIMARY KEY (source_system, source_exercise_id)` |
| FK | `exercise_source_standard_exercise_id_fkey` | `FOREIGN KEY (standard_exercise_id) REFERENCES standard_exercise(id)` · 삭제 `NO ACTION` |
| CHECK | `exercise_source_original_gif_reference_check` | `CHECK ((original_gif_reference !~ '^[[:space:]]*$'::text))` |
| CHECK | `exercise_source_original_name_check` | `CHECK ((original_name !~ '^[[:space:]]*$'::text))` |
| CHECK | `exercise_source_source_exercise_id_check` | `CHECK ((source_exercise_id !~ '^[[:space:]]*$'::text))` |
| CHECK | `exercise_source_source_system_check` | `CHECK ((source_system = 'EXERCISEDB_V1'::text))` |

| 인덱스 | 정의 | 지원 제약조건 |
| --- | --- | --- |
| `exercise_source_pkey` | `CREATE UNIQUE INDEX exercise_source_pkey ON public.exercise_source USING btree (source_system, source_exercise_id)` | `exercise_source_pkey` |
| `exercise_source_standard_exercise_idx` | `CREATE INDEX exercise_source_standard_exercise_idx ON public.exercise_source USING btree (standard_exercise_id)` | — |

원본 ID와 표준 운동 UUID는 독립적이다. `standard_exercise_id`의 조회 인덱스가 있으며, 참조된 표준 운동을 자동 삭제하지 않는다.

<a id="exercise_gif_access"></a>

### `exercise_video_access`

일반 계정의 PLUS를 나타내는 회원별 시연 영상 허용 행이다. FK는 계정 삭제에 연쇄된다. 예약 TEST UUID가 우선하며 다른 계정에는 행 유무로 PLUS·FREE를 판정한다. 별도 등급 컬럼과 인덱스는 없다. V54는 V35의 허용 행을 보존하면서 테이블과 제약 이름을 바꿨다. [영상 API](../api/standard-exercise-catalog.md#get-apiv1standard-exercisesdemo-video) · [권한 관리 SQL](../../deploy/local/exercise-video-access.sql)

근거 [V54](../../src/main/resources/db/migration/V54__rename_exercise_video_access.sql)

| 컬럼 | PostgreSQL 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `user_id` | `uuid` | NO | — | PK, FK | — |
| `granted_at` | `timestamp with time zone` | NO | `CURRENT_TIMESTAMP` | — | — |

| 종류 | 제약조건 | 정의 |
| --- | --- | --- |
| PK | `exercise_video_access_pkey` | `PRIMARY KEY (user_id)` |
| FK | `exercise_video_access_user_id_fkey` | `FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE` |

| 인덱스 | 정의 | 지원 제약조건 |
| --- | --- | --- |
| `exercise_video_access_pkey` | `CREATE UNIQUE INDEX exercise_video_access_pkey ON public.exercise_video_access USING btree (user_id)` | `exercise_video_access_pkey` |

### `exercise_video_usage`

회원별 영상 API 호출 시도 집계다. 서비스가 서울 날짜 및 월 경계에서 카운터를 갱신한다. 일·월 한도는 서버 설정이며 DB는 카운터의 음수 및 역전을 방지한다.

근거 [V53](../../src/main/resources/db/migration/V53__create_exercise_video_usage.sql)

| 컬럼 | PostgreSQL 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `user_id` | `uuid` | NO | — | PK, FK | — |
| `usage_date` | `date` | NO | `'0001-01-01'::date` | — | — |
| `daily_attempts` | `integer` | NO | `0` | — | — |
| `monthly_attempts` | `integer` | NO | `0` | — | — |

| 종류 | 제약조건 | 정의 |
| --- | --- | --- |
| PK | `exercise_video_usage_pkey` | `PRIMARY KEY (user_id)` |
| FK | `exercise_video_usage_user_id_fkey` | `FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE` |
| CHECK | `exercise_video_usage_check` | `CHECK ((monthly_attempts >= daily_attempts))` |
| CHECK | `exercise_video_usage_daily_attempts_check` | `CHECK ((daily_attempts >= 0))` |

| 인덱스 | 정의 | 지원 제약조건 |
| --- | --- | --- |
| `exercise_video_usage_pkey` | `CREATE UNIQUE INDEX exercise_video_usage_pkey ON public.exercise_video_usage USING btree (user_id)` | `exercise_video_usage_pkey` |

### `manufacturer`

장비 제조사 카탈로그. 루틴 배치와 완료 세트의 선택적 장비 기록이 참조한다.

근거 [V16](../../src/main/resources/db/migration/V16__create_standard_exercise_catalog.sql)

| 컬럼 | PostgreSQL 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | NO | — | PK | 행 식별자. |
| `name` | `text` | NO | — | — | 표시 이름. |
| `is_active` | `boolean` | NO | `true` | — | 카탈로그 활성 여부. |
| `created_at` | `timestamp with time zone` | NO | `CURRENT_TIMESTAMP` | — | 생성 시각. |
| `updated_at` | `timestamp with time zone` | NO | `CURRENT_TIMESTAMP` | — | 마지막 갱신 시각. |

| 종류 | 제약조건 | 정의 |
| --- | --- | --- |
| PK | `manufacturer_pkey` | `PRIMARY KEY (id)` |
| CHECK | `manufacturer_name_check` | `CHECK ((name !~ '^[[:space:]]*$'::text))` |

| 인덱스 | 정의 | 지원 제약조건 |
| --- | --- | --- |
| `manufacturer_pkey` | `CREATE UNIQUE INDEX manufacturer_pkey ON public.manufacturer USING btree (id)` | `manufacturer_pkey` |

### `cardio_activity_catalog`

유산소 카탈로그. 종류와 표시 분류를 가지며, V23에서 추가된 루틴 배치의 항목 참조 대상이다.

근거 [V23](../../src/main/resources/db/migration/V23__routine_tag_and_cardio_catalog.sql)

| 컬럼 | PostgreSQL 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | NO | — | PK | 행 식별자. |
| `category` | `text` | NO | — | — | 유산소 카탈로그 표시 분류. |
| `name` | `text` | NO | — | — | 표시 이름. |
| `kind` | `text` | NO | — | — | 유형 구분자. |
| `active` | `boolean` | NO | `true` | — | 유산소 항목 활성 여부. |

| 종류 | 제약조건 | 정의 |
| --- | --- | --- |
| PK | `cardio_activity_catalog_pkey` | `PRIMARY KEY (id)` |
| CHECK | `cardio_activity_catalog_category_check` | `CHECK ((category = ANY (ARRAY['RUNNING'::text, 'WALKING'::text, 'CYCLING'::text])))` |
| CHECK | `cardio_activity_catalog_kind_check` | `CHECK ((kind = ANY (ARRAY['TREADMILL'::text, 'BIKE'::text, 'OUTDOOR'::text, 'STAIRS'::text, 'OTHER'::text])))` |

| 인덱스 | 정의 | 지원 제약조건 |
| --- | --- | --- |
| `cardio_activity_catalog_pkey` | `CREATE UNIQUE INDEX cardio_activity_catalog_pkey ON public.cardio_activity_catalog USING btree (id)` | `cardio_activity_catalog_pkey` |

<a id="exercise_definitions"></a>

V52에서 비어 있음을 확인한 뒤 사용하지 않는 `exercise_definitions`을 제거했다. 표준 운동의 물리 참조는 `standard_exercise`를 사용한다.

### `routines`

사용자·세대별 루틴 헤더. 수정 버전과 논리 삭제 시각을 유지한다. V60은 가져오기 묶음의 첫 신규 루틴 행에 요청 UUID, SHA-256, 최초 응답의 ID 및 메모 결과를 보관한다. 루틴을 논리 삭제해도 해당 요청의 재확인을 지원한다. 별도 파일·메모 원문·가져오기 테이블을 저장하지 않는다.

근거 [V11](../../src/main/resources/db/migration/V11__create_routine_management.sql) · [V23](../../src/main/resources/db/migration/V23__routine_tag_and_cardio_catalog.sql) · [V60](../../src/main/resources/db/migration/V60__record_routine_import_requests.sql)

| 컬럼 | PostgreSQL 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | NO | — | PK | 행 식별자. |
| `user_id` | `uuid` | NO | — | FK | 소유 계정 ID. |
| `data_generation` | `bigint` | NO | — | FK | 소유 계정의 운동 데이터 세대. |
| `name` | `text` | NO | — | — | 표시 이름. |
| `version` | `bigint` | NO | `0` | — | 행 또는 이력의 버전. |
| `created_at` | `timestamp with time zone` | NO | — | — | 생성 시각. |
| `updated_at` | `timestamp with time zone` | NO | — | — | 마지막 갱신 시각. |
| `deleted_at` | `timestamp with time zone` | YES | — | — | 논리 삭제 시각. |
| `tag` | `text` | YES | — | — | 루틴 분류 태그. |
| `import_request_id` | `uuid` | YES | — | 부분 유일 | 최초 가져오기 요청 UUID. |
| `import_request_hash` | `text` | YES | — | — | 정규화한 파일의 SHA-256 64자리 16진수. |
| `import_result` | `jsonb` | YES | — | — | 최초 응답의 루틴 ID 배열 및 메모 상태·건수. |

| 종류 | 제약조건 | 정의 |
| --- | --- | --- |
| PK | `routines_pkey` | `PRIMARY KEY (id)` |
| FK | `routines_user_id_data_generation_fkey` | `FOREIGN KEY (user_id, data_generation) REFERENCES users(id, data_generation)` · 삭제 `NO ACTION` |
| UNIQUE | `routines_user_id_data_generation_id_key` | `UNIQUE (user_id, data_generation, id)` |
| CHECK | `routines_data_generation_check` | `CHECK ((data_generation >= 0))` |
| CHECK | `routines_name_check` | `CHECK ((name !~ '^[[:space:]]*$'::text))` |
| CHECK | `routines_tag_check` | `CHECK ((tag = ANY (ARRAY['PUSH'::text, 'PULL'::text, 'LEGS'::text, 'FRONT'::text, 'BACK'::text, 'FULL'::text, 'UPPER'::text, 'LOWER'::text, 'CARDIO'::text, 'MIXED'::text])))` |
| CHECK | `routine_import_metadata_check` | 가져오기 열 세 개는 모두 NULL이거나, 모두 존재하고 해시와 JSON 객체 형식이 유효해야 한다. |
| CHECK | `routines_version_check` | `CHECK ((version >= 0))` |

| 인덱스 | 정의 | 지원 제약조건 |
| --- | --- | --- |
| `routines_pkey` | `CREATE UNIQUE INDEX routines_pkey ON public.routines USING btree (id)` | `routines_pkey` |
| `routines_user_id_data_generation_id_key` | `CREATE UNIQUE INDEX routines_user_id_data_generation_id_key ON public.routines USING btree (user_id, data_generation, id)` | `routines_user_id_data_generation_id_key` |
| `routines_import_request_unique` | 인증 계정·데이터 세대·요청 UUID의 부분 유일 인덱스. | `import_request_id IS NOT NULL` |

### `routine_weight_placements`

루틴의 근력 배치, 반복·세트 목표와 승인 중량. 제거한 배치는 삭제 시각으로 보존한다.

근거 [V11](../../src/main/resources/db/migration/V11__create_routine_management.sql) · [V17](../../src/main/resources/db/migration/V17__connect_standard_exercises_to_workouts.sql)

| 컬럼 | PostgreSQL 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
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
| `created_at` | `timestamp with time zone` | NO | — | — | 생성 시각. |
| `updated_at` | `timestamp with time zone` | NO | — | — | 마지막 갱신 시각. |
| `deleted_at` | `timestamp with time zone` | YES | — | — | 논리 삭제 시각. |
| `manufacturer_id` | `uuid` | YES | — | FK | 기록한 제조사 ID. |
| `load_type` | `text` | YES | — | — | 장비의 부하 방식. |

| 종류 | 제약조건 | 정의 |
| --- | --- | --- |
| PK | `routine_weight_placements_pkey` | `PRIMARY KEY (id)` |
| FK | `routine_weight_placements_manufacturer_id_fkey` | `FOREIGN KEY (manufacturer_id) REFERENCES manufacturer(id)` · 삭제 `NO ACTION` |
| FK | `routine_weight_placements_user_id_data_generation_routine__fkey` | `FOREIGN KEY (user_id, data_generation, routine_id) REFERENCES routines(user_id, data_generation, id)` · 삭제 `NO ACTION` |
| FK | `routine_weight_standard_exercise_fk` | `FOREIGN KEY (standard_exercise_id) REFERENCES standard_exercise(id)` · 삭제 `NO ACTION` |
| UNIQUE | `routine_weight_placements_user_id_data_generation_routine_i_key` | `UNIQUE (user_id, data_generation, routine_id, id)` |
| CHECK | `routine_weight_input_limits_check` | `CHECK (((initial_weight <= (1000)::numeric) AND (approved_weight <= (1000)::numeric) AND (set_count <= 100) AND (min_reps <= 999) AND (max_reps <= 999)))` |
| CHECK | `routine_weight_placements_approved_weight_check` | `CHECK (((approved_weight >= (0)::numeric) AND (approved_weight < ('100000000000000'::bigint)::numeric)))` |
| CHECK | `routine_weight_placements_check` | `CHECK ((max_reps >= min_reps))` |
| CHECK | `routine_weight_placements_initial_weight_check` | `CHECK (((initial_weight >= (0)::numeric) AND (initial_weight < ('100000000000000'::bigint)::numeric)))` |
| CHECK | `routine_weight_placements_load_type_check` | `CHECK (((load_type IS NULL) OR (load_type = ANY (ARRAY['PLATE'::text, 'STACK'::text, 'DUMBBELL'::text, 'BODYWEIGHT'::text]))))` |
| CHECK | `routine_weight_placements_min_reps_check` | `CHECK ((min_reps > 0))` |
| CHECK | `routine_weight_placements_position_check` | `CHECK (("position" >= 0))` |
| CHECK | `routine_weight_placements_set_count_check` | `CHECK ((set_count > 0))` |

| 인덱스 | 정의 | 지원 제약조건 |
| --- | --- | --- |
| `routine_weight_active_position` | `CREATE UNIQUE INDEX routine_weight_active_position ON public.routine_weight_placements USING btree (routine_id, "position") WHERE (deleted_at IS NULL)` | — |
| `routine_weight_placements_pkey` | `CREATE UNIQUE INDEX routine_weight_placements_pkey ON public.routine_weight_placements USING btree (id)` | `routine_weight_placements_pkey` |
| `routine_weight_placements_user_id_data_generation_routine_i_key` | `CREATE UNIQUE INDEX routine_weight_placements_user_id_data_generation_routine_i_key ON public.routine_weight_placements USING btree (user_id, data_generation, routine_id, id)` | `routine_weight_placements_user_id_data_generation_routine_i_key` |

### `routine_cardio_placements`

루틴의 유산소 배치와 목표·장비 설정. 항목 선택과 별개로 계획 당시 이름·종류를 저장한다.

근거 [V11](../../src/main/resources/db/migration/V11__create_routine_management.sql) · [V23](../../src/main/resources/db/migration/V23__routine_tag_and_cardio_catalog.sql)

| 컬럼 | PostgreSQL 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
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
| `created_at` | `timestamp with time zone` | NO | — | — | 생성 시각. |
| `updated_at` | `timestamp with time zone` | NO | — | — | 마지막 갱신 시각. |
| `deleted_at` | `timestamp with time zone` | YES | — | — | 논리 삭제 시각. |
| `activity_id` | `uuid` | YES | — | FK | 선택한 유산소 카탈로그 항목 ID. |
| `standard_exercise_id` | `uuid` | YES | — | FK | 표준 운동 참조. |
| `heart_rate_min_bpm` | `integer` | YES | — | — | 목표 심박 하한. |
| `heart_rate_max_bpm` | `integer` | YES | — | — | 목표 심박 상한. |
| `cadence_min` | `integer` | YES | — | — | 목표 케이던스 하한. |
| `cadence_max` | `integer` | YES | — | — | 목표 케이던스 상한. |

| 종류 | 제약조건 | 정의 |
| --- | --- | --- |
| PK | `routine_cardio_placements_pkey` | `PRIMARY KEY (id)` |
| FK | `routine_cardio_placements_activity_id_fkey` | `FOREIGN KEY (activity_id) REFERENCES cardio_activity_catalog(id)` · 삭제 `NO ACTION` |
| FK | `routine_cardio_placements_standard_exercise_id_fkey` | `FOREIGN KEY (standard_exercise_id) REFERENCES standard_exercise(id)` · 삭제 `NO ACTION` |
| FK | `routine_cardio_placements_user_id_data_generation_routine__fkey` | `FOREIGN KEY (user_id, data_generation, routine_id) REFERENCES routines(user_id, data_generation, id)` · 삭제 `NO ACTION` |
| CHECK | `routine_cardio_cadence_range` | `CHECK ((((kind = ANY (ARRAY['TREADMILL'::text, 'OUTDOOR'::text, 'BIKE'::text])) OR ((cadence_min IS NULL) AND (cadence_max IS NULL))) AND ((cadence_min IS NULL) OR ((cadence_min >= 1) AND (cadence_min <= 300))) AND ((cadence_max IS NULL) OR ((cadence_max >= 1) AND (cadence_max <= 300))) AND ((cadence_min IS NULL) OR (cadence_max IS NULL) OR (cadence_min <= cadence_max))))` |
| CHECK | `routine_cardio_heart_rate_range` | `CHECK ((((heart_rate_min_bpm IS NULL) OR ((heart_rate_min_bpm >= 1) AND (heart_rate_min_bpm <= 250))) AND ((heart_rate_max_bpm IS NULL) OR ((heart_rate_max_bpm >= 1) AND (heart_rate_max_bpm <= 250))) AND ((heart_rate_min_bpm IS NULL) OR (heart_rate_max_bpm IS NULL) OR (heart_rate_min_bpm <= heart_rate_max_bpm))))` |
| CHECK | `routine_cardio_placements_check` | `CHECK ((((intensity_mode IS NULL) AND (intensity_value IS NULL)) OR ((intensity_mode IS NOT NULL) AND (intensity_value IS NOT NULL) AND (((intensity_mode = 'SPEED'::text) AND ((intensity_value >= 0.1) AND (intensity_value <= (100)::numeric))) OR ((intensity_mode = 'PACE'::text) AND ((intensity_value >= 0.1) AND (intensity_value <= (120)::numeric)))))))` |
| CHECK | `routine_cardio_placements_check1` | `CHECK (((kind = ANY (ARRAY['TREADMILL'::text, 'BIKE'::text, 'OUTDOOR'::text])) OR ((target_distance IS NULL) AND (intensity_mode IS NULL))))` |
| CHECK | `routine_cardio_placements_check2` | `CHECK (((kind = 'TREADMILL'::text) OR (incline IS NULL)))` |
| CHECK | `routine_cardio_placements_check3` | `CHECK (((kind = 'BIKE'::text) OR (resistance IS NULL)))` |
| CHECK | `routine_cardio_placements_check4` | `CHECK (((standard_exercise_id IS NULL) OR (activity_id IS NOT NULL)))` |
| CHECK | `routine_cardio_placements_incline_check` | `CHECK (((incline >= (0)::numeric) AND (incline <= (50)::numeric)))` |
| CHECK | `routine_cardio_placements_kind_check` | `CHECK ((kind = ANY (ARRAY['TREADMILL'::text, 'BIKE'::text, 'OUTDOOR'::text, 'STAIRS'::text, 'OTHER'::text])))` |
| CHECK | `routine_cardio_placements_name_check` | `CHECK (((name !~ '^[[:space:]]*$'::text) AND (char_length(name) <= 100)))` |
| CHECK | `routine_cardio_placements_position_check` | `CHECK (("position" >= 0))` |
| CHECK | `routine_cardio_placements_resistance_check` | `CHECK (((resistance >= (1)::numeric) AND (resistance <= (100)::numeric)))` |
| CHECK | `routine_cardio_placements_target_distance_check` | `CHECK (((target_distance >= 0.001) AND (target_distance <= (1000)::numeric)))` |
| CHECK | `routine_cardio_placements_target_seconds_check` | `CHECK (((target_seconds >= 1) AND (target_seconds <= 86400)))` |
| CHECK | `routine_cardio_target_limits` | `CHECK ((((target_distance IS NULL) OR (target_distance <= (500)::numeric)) AND ((intensity_mode IS DISTINCT FROM 'PACE'::text) OR (intensity_value <= (60)::numeric)) AND ((resistance IS NULL) OR (activity_id IS DISTINCT FROM 'ca000000-0000-4000-8000-000000000008'::uuid))))` |

| 인덱스 | 정의 | 지원 제약조건 |
| --- | --- | --- |
| `routine_cardio_active_position` | `CREATE UNIQUE INDEX routine_cardio_active_position ON public.routine_cardio_placements USING btree (routine_id, "position") WHERE (deleted_at IS NULL)` | — |
| `routine_cardio_placements_pkey` | `CREATE UNIQUE INDEX routine_cardio_placements_pkey ON public.routine_cardio_placements USING btree (id)` | `routine_cardio_placements_pkey` |

### `routine_plan_history`

루틴 버전별 계획 JSON과 해당 버전의 삭제 여부. 과거 예정일 근거를 조회할 때 사용한다.

근거 [V19](../../src/main/resources/db/migration/V19__add_weekly_schedule_and_routine_plan_history.sql)

| 컬럼 | PostgreSQL 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `user_id` | `uuid` | NO | — | FK | 소유 계정 ID. |
| `data_generation` | `bigint` | NO | — | FK | 소유 계정의 운동 데이터 세대. |
| `routine_id` | `uuid` | NO | — | PK, FK | 소속 또는 연결 루틴 ID. |
| `routine_version` | `bigint` | NO | — | PK | 저장 당시 루틴 버전. |
| `recorded_at` | `timestamp with time zone` | NO | — | — | 서버에 근거가 기록된 시각. |
| `deleted` | `boolean` | NO | — | — | 해당 루틴 이력 버전의 삭제 상태. |
| `plan` | `jsonb` | NO | — | — | 해당 버전의 루틴 계획 JSON. |

| 종류 | 제약조건 | 정의 |
| --- | --- | --- |
| PK | `routine_plan_history_pkey` | `PRIMARY KEY (routine_id, routine_version)` |
| FK | `routine_plan_history_user_id_data_generation_routine_id_fkey` | `FOREIGN KEY (user_id, data_generation, routine_id) REFERENCES routines(user_id, data_generation, id)` · 삭제 `NO ACTION` |
| CHECK | `routine_plan_history_data_generation_check` | `CHECK ((data_generation >= 0))` |
| CHECK | `routine_plan_history_plan_check` | `CHECK ((jsonb_typeof(plan) = 'object'::text))` |
| CHECK | `routine_plan_history_routine_version_check` | `CHECK ((routine_version >= 0))` |

| 인덱스 | 정의 | 지원 제약조건 |
| --- | --- | --- |
| `routine_plan_history_pkey` | `CREATE UNIQUE INDEX routine_plan_history_pkey ON public.routine_plan_history USING btree (routine_id, routine_version)` | `routine_plan_history_pkey` |
| `routine_plan_history_scope` | `CREATE INDEX routine_plan_history_scope ON public.routine_plan_history USING btree (user_id, data_generation, recorded_at, routine_id, routine_version)` | — |

| 트리거 | 정의 |
| --- | --- |
| `routine_plan_history_immutable` | `CREATE TRIGGER routine_plan_history_immutable BEFORE UPDATE ON public.routine_plan_history FOR EACH ROW EXECUTE FUNCTION preserve_weekly_planning_history()` |

### `exercise_combination_memos`

계정·데이터 세대와 표준 운동·선택 제조사·선택 부하 방식 조합의 최신 기구 세팅 메모다. 제조사와 부하 방식이 NULL인 조합도 유일하다. [HTTP 계약](../api/workout-online-write.md#getput-apiv1exercise-combination-memosexerciseid)

근거 [V49](../../src/main/resources/db/migration/V49__create_exercise_combination_memos.sql)

| 컬럼 | PostgreSQL 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | NO | `gen_random_uuid()` | PK | — |
| `user_id` | `uuid` | NO | — | FK, UNIQUE | — |
| `data_generation` | `bigint` | NO | — | FK, UNIQUE | — |
| `exercise_id` | `uuid` | NO | — | FK, UNIQUE | — |
| `manufacturer_id` | `uuid` | YES | — | FK, UNIQUE | — |
| `load_type` | `text` | YES | — | UNIQUE | — |
| `text` | `text` | YES | — | — | — |
| `version` | `bigint` | NO | `0` | — | — |
| `updated_at` | `timestamp with time zone` | YES | — | — | — |

| 종류 | 제약조건 | 정의 |
| --- | --- | --- |
| PK | `exercise_combination_memos_pkey` | `PRIMARY KEY (id)` |
| FK | `exercise_combination_memos_exercise_id_fkey` | `FOREIGN KEY (exercise_id) REFERENCES standard_exercise(id)` · 삭제 `NO ACTION` |
| FK | `exercise_combination_memos_manufacturer_id_fkey` | `FOREIGN KEY (manufacturer_id) REFERENCES manufacturer(id)` · 삭제 `NO ACTION` |
| FK | `exercise_combination_memos_user_id_data_generation_fkey` | `FOREIGN KEY (user_id, data_generation) REFERENCES users(id, data_generation)` · 삭제 `NO ACTION` |
| UNIQUE | `exercise_combination_memos_user_id_data_generation_exercise_key` | `UNIQUE NULLS NOT DISTINCT (user_id, data_generation, exercise_id, manufacturer_id, load_type)` |
| CHECK | `exercise_combination_memos_check` | `CHECK ((((version = 0) AND (text IS NULL) AND (updated_at IS NULL)) OR ((version > 0) AND (updated_at IS NOT NULL))))` |
| CHECK | `exercise_combination_memos_load_type_check` | `CHECK ((load_type = ANY (ARRAY['PLATE'::text, 'STACK'::text, 'DUMBBELL'::text, 'BODYWEIGHT'::text])))` |
| CHECK | `exercise_combination_memos_text_check` | `CHECK (((char_length(text) >= 1) AND (char_length(text) <= 500)))` |
| CHECK | `exercise_combination_memos_version_check` | `CHECK ((version >= 0))` |

| 인덱스 | 정의 | 지원 제약조건 |
| --- | --- | --- |
| `exercise_combination_memos_pkey` | `CREATE UNIQUE INDEX exercise_combination_memos_pkey ON public.exercise_combination_memos USING btree (id)` | `exercise_combination_memos_pkey` |
| `exercise_combination_memos_user_id_data_generation_exercise_key` | `CREATE UNIQUE INDEX exercise_combination_memos_user_id_data_generation_exercise_key ON public.exercise_combination_memos USING btree (user_id, data_generation, exercise_id, manufacturer_id, load_type) NULLS NOT DISTINCT` | `exercise_combination_memos_user_id_data_generation_exercise_key` |

### `exercise_combination_memo_writers`

메모별 writer의 마지막 revision과 본문 해시를 기록한다. 같은 writer 요청의 재전송과 revision 충돌을 판정한다.

근거 [V49](../../src/main/resources/db/migration/V49__create_exercise_combination_memos.sql)

| 컬럼 | PostgreSQL 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `memo_id` | `uuid` | NO | — | PK, FK | — |
| `writer_id` | `uuid` | NO | — | PK | — |
| `last_revision` | `bigint` | NO | — | — | — |
| `body_hash` | `bytea` | NO | — | — | — |

| 종류 | 제약조건 | 정의 |
| --- | --- | --- |
| PK | `exercise_combination_memo_writers_pkey` | `PRIMARY KEY (memo_id, writer_id)` |
| FK | `exercise_combination_memo_writers_memo_id_fkey` | `FOREIGN KEY (memo_id) REFERENCES exercise_combination_memos(id) ON DELETE CASCADE` |
| CHECK | `exercise_combination_memo_writers_body_hash_check` | `CHECK ((octet_length(body_hash) = 32))` |
| CHECK | `exercise_combination_memo_writers_last_revision_check` | `CHECK ((last_revision > 0))` |

| 인덱스 | 정의 | 지원 제약조건 |
| --- | --- | --- |
| `exercise_combination_memo_writers_pkey` | `CREATE UNIQUE INDEX exercise_combination_memo_writers_pkey ON public.exercise_combination_memo_writers USING btree (memo_id, writer_id)` | `exercise_combination_memo_writers_pkey` |

## 4. 주간 프리셋·일정·일별 판단

V30에서 편집 가능한 프리셋과 현재 설정을 분리했다. 실제 적용 이력 및 일별 최초 근거는 기존 저장소에 남는다.

[`weekly_schedule_presets`](#weekly_schedule_presets) · [`weekly_schedule_state`](#weekly_schedule_state) · [`weekly_schedule_versions`](#weekly_schedule_versions) · [`workout_calendar_control`](#workout_calendar_control) · [`daily_training_assessments`](#daily_training_assessments)

### `weekly_schedule_presets`

요일별 루틴 배정과 표시 순서, 자동 순환 포함 여부, 선택적 저장 이름을 가진 사용자·세대별 프리셋.

근거 [V30](../../src/main/resources/db/migration/V30__create_weekly_schedule_presets.sql) · [V31](../../src/main/resources/db/migration/V31__add_weekly_schedule_preset_name.sql)

| 컬럼 | PostgreSQL 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `user_id` | `uuid` | NO | — | PK, FK, UNIQUE | 소유 계정 ID. |
| `data_generation` | `bigint` | NO | — | PK, FK, UNIQUE | 소유 계정의 운동 데이터 세대. |
| `id` | `uuid` | NO | — | PK | 행 식별자. |
| `display_order` | `smallint` | NO | — | UNIQUE | 계정 안에서의 프리셋 표시 순서. |
| `rotation_included` | `boolean` | NO | `false` | — | 자동 순환 후보 포함 여부. |
| `preset_version` | `bigint` | NO | `0` | — | 프리셋 편집 버전. |
| `assignments` | `jsonb` | NO | `'[]'::jsonb` | — | 요일과 루틴 ID 배정 배열(JSON). |
| `name` | `character varying(100)` | YES | — | — | 선택적 저장 이름. 이름의 유일성 제약은 없다. |

| 종류 | 제약조건 | 정의 |
| --- | --- | --- |
| PK | `weekly_schedule_presets_pkey` | `PRIMARY KEY (user_id, data_generation, id)` |
| FK | `weekly_schedule_presets_user_id_data_generation_fkey` | `FOREIGN KEY (user_id, data_generation) REFERENCES users(id, data_generation)` · 삭제 `NO ACTION` |
| UNIQUE | `weekly_schedule_presets_user_id_data_generation_display_ord_key` | `UNIQUE (user_id, data_generation, display_order) DEFERRABLE` |
| CHECK | `weekly_schedule_presets_assignments_check` | `CHECK ( CASE WHEN (jsonb_typeof(assignments) = 'array'::text) THEN (jsonb_array_length(assignments) <= 7) ELSE false END)` |
| CHECK | `weekly_schedule_presets_display_order_check` | `CHECK (((display_order >= 1) AND (display_order <= 4)))` |
| CHECK | `weekly_schedule_presets_name_check` | `CHECK (((name)::text !~ '^[[:space:]]*$'::text))` |
| CHECK | `weekly_schedule_presets_preset_version_check` | `CHECK ((preset_version >= 0))` |

| 인덱스 | 정의 | 지원 제약조건 |
| --- | --- | --- |
| `weekly_schedule_presets_pkey` | `CREATE UNIQUE INDEX weekly_schedule_presets_pkey ON public.weekly_schedule_presets USING btree (user_id, data_generation, id)` | `weekly_schedule_presets_pkey` |
| `weekly_schedule_presets_user_id_data_generation_display_ord_key` | `CREATE UNIQUE INDEX weekly_schedule_presets_user_id_data_generation_display_ord_key ON public.weekly_schedule_presets USING btree (user_id, data_generation, display_order)` | `weekly_schedule_presets_user_id_data_generation_display_ord_key` |

V31은 기존 행을 재작성하거나 이름을 채우지 않는다. 이름을 저장하지 않은 행의 표시 이름은 서버 조회 시 표시 순번으로 생성한다. 이름이 바뀌면 해당 `preset_version`만 증가한다. 정규화와 버전 검증은 [이름 변경 API](../api/weekly-schedule.md#v31-프리셋-이름-변경)를 따른다.

| 인덱스 | 정의 | 지원 제약조건 |
| --- | --- | --- |
| `weekly_schedule_presets_pkey` | `CREATE UNIQUE INDEX weekly_schedule_presets_pkey ON public.weekly_schedule_presets USING btree (user_id, data_generation, id)` | `weekly_schedule_presets_pkey` |
| `weekly_schedule_presets_user_id_data_generation_display_ord_key` | `CREATE UNIQUE INDEX weekly_schedule_presets_user_id_data_generation_display_ord_key ON public.weekly_schedule_presets USING btree (user_id, data_generation, display_order)` | `weekly_schedule_presets_user_id_data_generation_display_ord_key` |

### `weekly_schedule_state`

사용자·세대별 현재 활성 프리셋과 순환 설정, 버전 및 다음 순환 시각. 프리셋을 소유자 범위로 참조한다.

근거 [V30](../../src/main/resources/db/migration/V30__create_weekly_schedule_presets.sql)

| 컬럼 | PostgreSQL 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `user_id` | `uuid` | NO | — | PK, FK | 소유 계정 ID. |
| `data_generation` | `bigint` | NO | — | PK, FK | 소유 계정의 운동 데이터 세대. |
| `active_preset_id` | `uuid` | NO | — | FK | 현재 활성 프리셋 ID. |
| `auto_enabled` | `boolean` | NO | `false` | — | 자동 순환 설정. |
| `state_version` | `bigint` | NO | `0` | — | 사용자 주간 일정 구성 버전. |
| `next_rotation_at` | `timestamp with time zone` | YES | — | — | 다음 순환의 현지 기준을 저장한 절대 시각. |

| 종류 | 제약조건 | 정의 |
| --- | --- | --- |
| PK | `weekly_schedule_state_pkey` | `PRIMARY KEY (user_id, data_generation)` |
| FK | `weekly_schedule_state_user_id_data_generation_active_prese_fkey` | `FOREIGN KEY (user_id, data_generation, active_preset_id) REFERENCES weekly_schedule_presets(user_id, data_generation, id)` · 삭제 `NO ACTION` |
| CHECK | `weekly_schedule_state_check` | `CHECK ((auto_enabled OR (next_rotation_at IS NULL)))` |
| CHECK | `weekly_schedule_state_state_version_check` | `CHECK ((state_version >= 0))` |

| 인덱스 | 정의 | 지원 제약조건 |
| --- | --- | --- |
| `weekly_schedule_state_due` | `CREATE INDEX weekly_schedule_state_due ON public.weekly_schedule_state USING btree (next_rotation_at, user_id, data_generation) WHERE (next_rotation_at IS NOT NULL)` | — |
| `weekly_schedule_state_pkey` | `CREATE UNIQUE INDEX weekly_schedule_state_pkey ON public.weekly_schedule_state USING btree (user_id, data_generation)` | `weekly_schedule_state_pkey` |

### `weekly_schedule_versions`

실제로 적용된 주간 일정의 버전별 이력. V30의 프리셋 편집 상태와 별개로 보존한다.

근거 [V19](../../src/main/resources/db/migration/V19__add_weekly_schedule_and_routine_plan_history.sql) · [V20](../../src/main/resources/db/migration/V20__allow_immediate_first_weekly_schedule.sql) · [V24](../../src/main/resources/db/migration/V24__immediate_weekly_schedule_and_daily_review.sql)

| 컬럼 | PostgreSQL 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `user_id` | `uuid` | NO | — | PK, FK | 소유 계정 ID. |
| `data_generation` | `bigint` | NO | — | PK, FK | 소유 계정의 운동 데이터 세대. |
| `version` | `bigint` | NO | — | PK | 행 또는 이력의 버전. |
| `recorded_at` | `timestamp with time zone` | NO | — | — | 서버에 근거가 기록된 시각. |
| `effective_from` | `date` | NO | — | — | 일정이 적용되는 첫 현지 날짜. |
| `time_zone` | `text` | NO | — | — | 해당 시점의 현지 시간대 ID. |
| `assignments` | `jsonb` | NO | — | — | 요일과 루틴 ID 배정 배열(JSON). |

| 종류 | 제약조건 | 정의 |
| --- | --- | --- |
| PK | `weekly_schedule_versions_pkey` | `PRIMARY KEY (user_id, data_generation, version)` |
| FK | `weekly_schedule_versions_user_id_data_generation_fkey` | `FOREIGN KEY (user_id, data_generation) REFERENCES users(id, data_generation)` · 삭제 `NO ACTION` |
| CHECK | `weekly_schedule_versions_assignments_check` | `CHECK (((jsonb_typeof(assignments) = 'array'::text) AND (jsonb_array_length(assignments) <= 7)))` |
| CHECK | `weekly_schedule_versions_data_generation_check` | `CHECK ((data_generation >= 0))` |
| CHECK | `weekly_schedule_versions_time_zone_check` | `CHECK ((time_zone !~ '^[[:space:]]*$'::text))` |
| CHECK | `weekly_schedule_versions_version_check` | `CHECK ((version > 0))` |

| 인덱스 | 정의 | 지원 제약조건 |
| --- | --- | --- |
| `weekly_schedule_effective` | `CREATE INDEX weekly_schedule_effective ON public.weekly_schedule_versions USING btree (user_id, data_generation, effective_from, version DESC)` | — |
| `weekly_schedule_recorded` | `CREATE INDEX weekly_schedule_recorded ON public.weekly_schedule_versions USING btree (user_id, data_generation, recorded_at, version DESC)` | — |
| `weekly_schedule_versions_pkey` | `CREATE UNIQUE INDEX weekly_schedule_versions_pkey ON public.weekly_schedule_versions USING btree (user_id, data_generation, version)` | `weekly_schedule_versions_pkey` |

| 트리거 | 정의 |
| --- | --- |
| `weekly_schedule_versions_immutable` | `CREATE TRIGGER weekly_schedule_versions_immutable BEFORE UPDATE ON public.weekly_schedule_versions FOR EACH ROW EXECUTE FUNCTION preserve_weekly_planning_history()` |

### `workout_calendar_control`

일별 판단의 기준 일정 버전, 현지 시간대와 검토 구간을 관리한다.

근거 [V24](../../src/main/resources/db/migration/V24__immediate_weekly_schedule_and_daily_review.sql)

| 컬럼 | PostgreSQL 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `user_id` | `uuid` | NO | — | PK, FK | 소유 계정 ID. |
| `data_generation` | `bigint` | NO | — | PK, FK | 소유 계정의 운동 데이터 세대. |
| `time_zone` | `text` | NO | — | — | 해당 시점의 현지 시간대 ID. |
| `baseline_version` | `bigint` | NO | — | FK | 일별 검토의 기준 일정 버전. |
| `review_from_date` | `date` | NO | — | — | 일별 판단이 적용되는 시작 날짜. |
| `reviewed_through` | `date` | NO | — | — | 순차 검토를 진행한 마지막 날짜. |

| 종류 | 제약조건 | 정의 |
| --- | --- | --- |
| PK | `workout_calendar_control_pkey` | `PRIMARY KEY (user_id, data_generation)` |
| FK | `workout_calendar_control_user_id_data_generation_baseline__fkey` | `FOREIGN KEY (user_id, data_generation, baseline_version) REFERENCES weekly_schedule_versions(user_id, data_generation, version) DEFERRABLE INITIALLY DEFERRED` · 삭제 `NO ACTION` |
| FK | `workout_calendar_control_user_id_data_generation_fkey` | `FOREIGN KEY (user_id, data_generation) REFERENCES users(id, data_generation)` · 삭제 `NO ACTION` |
| CHECK | `workout_calendar_control_check` | `CHECK ((reviewed_through >= (review_from_date - 1)))` |

| 인덱스 | 정의 | 지원 제약조건 |
| --- | --- | --- |
| `workout_calendar_control_pkey` | `CREATE UNIQUE INDEX workout_calendar_control_pkey ON public.workout_calendar_control USING btree (user_id, data_generation)` | `workout_calendar_control_pkey` |

### `daily_training_assessments`

예정일의 최초 START·MISS 근거와 현재 재검토 상태. 최초 근거와 상태 갱신을 구분한다.

근거 [V24](../../src/main/resources/db/migration/V24__immediate_weekly_schedule_and_daily_review.sql) · [V28](../../src/main/resources/db/migration/V28__enable_deload_sessions_and_plan_management.sql)

| 컬럼 | PostgreSQL 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `user_id` | `uuid` | NO | — | PK, FK | 소유 계정 ID. |
| `data_generation` | `bigint` | NO | — | PK, FK | 소유 계정의 운동 데이터 세대. |
| `workout_date` | `date` | NO | — | PK | 운동 또는 예정일의 현지 날짜. |
| `first_session_id` | `uuid` | YES | — | FK | 예정일의 첫 START 세션 ID. |
| `first_missed_at` | `timestamp with time zone` | YES | — | — | 최초 MISS를 기록한 시각. |
| `missed_schedule_version` | `bigint` | YES | — | FK | 최초 MISS 당시 적용 일정 버전. |
| `missed_routine_id` | `uuid` | YES | — | FK | 최초 MISS 당시 예정 루틴 ID. |
| `missed_plan_version` | `bigint` | YES | — | — | 최초 MISS 당시 루틴 계획 버전. |
| `state` | `text` | NO | `'UNKNOWN'::text` | — | 처리 또는 판단 상태. |
| `revision` | `bigint` | NO | `0` | — | 저장된 판단의 개정 번호. |
| `needs_recheck` | `boolean` | NO | `true` | — | 후속 재검토 필요 여부. |
| `next_check_at` | `timestamp with time zone` | YES | — | — | 다음 일별 판단을 검토할 시각. |
| `reviewed_at` | `timestamp with time zone` | YES | — | — | 마지막 일별 검토 시각. |

| 종류 | 제약조건 | 정의 |
| --- | --- | --- |
| PK | `daily_training_assessments_pkey` | `PRIMARY KEY (user_id, data_generation, workout_date)` |
| FK | `daily_training_assessments_user_id_data_generation_first_s_fkey` | `FOREIGN KEY (user_id, data_generation, first_session_id) REFERENCES workout_sessions(user_id, data_generation, id)` · 삭제 `NO ACTION` |
| FK | `daily_training_assessments_user_id_data_generation_fkey` | `FOREIGN KEY (user_id, data_generation) REFERENCES users(id, data_generation)` · 삭제 `NO ACTION` |
| FK | `daily_training_assessments_user_id_data_generation_missed__fkey` | `FOREIGN KEY (user_id, data_generation, missed_schedule_version) REFERENCES weekly_schedule_versions(user_id, data_generation, version)` · 삭제 `NO ACTION` |
| FK | `daily_training_assessments_user_id_data_generation_missed_fkey1` | `FOREIGN KEY (user_id, data_generation, missed_routine_id) REFERENCES routines(user_id, data_generation, id)` · 삭제 `NO ACTION` |
| CHECK | `daily_training_assessments_check` | `CHECK (((first_missed_at IS NULL) OR ((missed_schedule_version IS NOT NULL) AND (missed_routine_id IS NOT NULL))))` |
| CHECK | `daily_training_assessments_revision_check` | `CHECK ((revision >= 0))` |
| CHECK | `daily_training_assessments_state_check` | `CHECK ((state = ANY (ARRAY['UNKNOWN'::text, 'PENDING_ACTIVE'::text, 'PERFORMED'::text, 'MISSED'::text, 'EMPTY'::text])))` |

| 인덱스 | 정의 | 지원 제약조건 |
| --- | --- | --- |
| `daily_training_assessments_pkey` | `CREATE UNIQUE INDEX daily_training_assessments_pkey ON public.daily_training_assessments USING btree (user_id, data_generation, workout_date)` | `daily_training_assessments_pkey` |
| `daily_training_recheck` | `CREATE INDEX daily_training_recheck ON public.daily_training_assessments USING btree (user_id, data_generation, workout_date) WHERE needs_recheck` | — |

| 트리거 | 정의 |
| --- | --- |
| `daily_training_origin_immutable` | `CREATE TRIGGER daily_training_origin_immutable BEFORE UPDATE ON public.daily_training_assessments FOR EACH ROW EXECUTE FUNCTION preserve_daily_training_origin()` |

## 5. 운동 세션·수행·정정·성장

세션 헤더와 확정 스냅샷, 수행 항목, 중량 승인 및 정정 감사를 저장한다. 일반과 디로딩 세션은 같은 테이블을 사용한다.

[`workout_sessions`](#workout_sessions) · [`session_exercises`](#session_exercises) · [`performed_sets`](#performed_sets) · [`cardio_results`](#cardio_results) · [`session_weight_approval_requests`](#session_weight_approval_requests) · [`progress_change_events`](#progress_change_events) · [`record_change_events`](#record_change_events)

### `workout_sessions`

세션의 원본 계획, 현재 적용 계획, 편집권, 스냅샷 재시도 근거 및 종료 상태. 원본 루틴·시작 일정·디로딩 임시 계획을 선택적으로 참조한다.

근거 [V12](../../src/main/resources/db/migration/V12__create_workout_sessions.sql) · [V13](../../src/main/resources/db/migration/V13__add_workout_snapshots.sql) · [V14](../../src/main/resources/db/migration/V14__add_workout_session_closure.sql) · [V15](../../src/main/resources/db/migration/V15__add_closed_workout_record_edits.sql) · [V17](../../src/main/resources/db/migration/V17__connect_standard_exercises_to_workouts.sql) · [V24](../../src/main/resources/db/migration/V24__immediate_weekly_schedule_and_daily_review.sql) · [V27](../../src/main/resources/db/migration/V27__create_deload_periods_and_temporary_plans.sql) · [V28](../../src/main/resources/db/migration/V28__enable_deload_sessions_and_plan_management.sql)

| 컬럼 | PostgreSQL 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | NO | — | PK, UNIQUE | 행 식별자. |
| `user_id` | `uuid` | NO | — | FK, UNIQUE | 소유 계정 ID. |
| `data_generation` | `bigint` | NO | — | FK, UNIQUE | 소유 계정의 운동 데이터 세대. |
| `source_routine_id` | `uuid` | YES | — | FK | 일반 세션의 원본 루틴 ID. |
| `status` | `text` | NO | `'ACTIVE'::text` | — | 행의 수명주기 상태. |
| `version` | `bigint` | NO | `0` | — | 행 또는 이력의 버전. |
| `started_at` | `timestamp with time zone` | NO | — | — | 실제 시작 시각. |
| `workout_date` | `date` | NO | — | — | 운동 또는 예정일의 현지 날짜. |
| `started_time_zone` | `text` | NO | — | — | START 당시 현지 날짜를 결정한 시간대. |
| `started_device_id` | `uuid` | NO | — | — | START를 보낸 기기 ID. |
| `editor_device_id` | `uuid` | NO | — | — | 현재 편집권을 가진 기기 ID. |
| `writer_epoch` | `bigint` | NO | `0` | — | 편집권 세대. |
| `local_revision` | `bigint` | NO | `0` | — | 현재 편집권에서 승인한 로컬 revision. |
| `initial_plan_snapshot` | `jsonb` | NO | — | — | START 시 확정한 최초 계획 JSON. |
| `last_workout_synced_at` | `timestamp with time zone` | NO | — | — | 마지막 운동 데이터 서버 동기화 시각. |
| `created_at` | `timestamp with time zone` | NO | — | — | 생성 시각. |
| `updated_at` | `timestamp with time zone` | NO | — | — | 마지막 갱신 시각. |
| `applied_plan_snapshot` | `jsonb` | NO | — | — | 현재 적용 또는 종료에 사용된 계획 JSON. |
| `last_snapshot_hash` | `text` | YES | — | — | 마지막 승인 스냅샷의 비교용 해시. |
| `last_snapshot_saved_at` | `timestamp with time zone` | YES | — | — | 마지막 승인 스냅샷 저장 시각. |
| `ended_at` | `timestamp with time zone` | YES | — | — | 운동을 종료했다고 제출한 시각. |
| `closed_at` | `timestamp with time zone` | YES | — | — | 서버가 FINISH 또는 AUTO_CLOSED를 확정한 시각. |
| `completion_assessment_snapshot` | `jsonb` | YES | — | — | 최초 FINISH의 평가 JSON. |
| `deleted_at` | `timestamp with time zone` | YES | — | — | 논리 삭제 시각. |
| `schedule_version_at_start` | `bigint` | YES | — | FK | START에 연결된 당시 일정 버전. |
| `deload_period_id` | `uuid` | YES | — | FK | 디로딩 세션이 속한 기간 ID. |
| `deload_plan_id` | `uuid` | YES | — | FK | 디로딩 세션이 참조한 임시 계획 ID. |
| `first_deload_activity_at` | `timestamp with time zone` | YES | — | — | 디로딩 세션의 최초 실제 활동 시각. |
| `abandoned_at` | `timestamp with time zone` | YES | — | — | 디로딩 세션을 포기 처리한 시각. |
| `completion_weight_review_snapshot` | `jsonb` | YES | — | — | V36. 최초 FINISH의 권고·추천값 봉인 JSON. |
| `weight_timing_snapshot` | `jsonb` | YES | — | — | V37. 웨이트 측정 완전성·시간 구간 JSON. |
| `original_combination_changed` | `boolean` | NO | `false` | — | 원래 조합에서 벗어난 수행 근거. |
| `workout_timeline` | `jsonb` | YES | — | — | 공식 시계의 활동 구간 스냅샷. |
| `timing_editor_started_at` | `timestamp with time zone` | YES | — | — | 현 편집 구간의 시작 기준. |
| `timing_completed_at_checkpoint` | `boolean` | NO | `false` | — | 기록한 완료 체크포인트. |

| 종류 | 제약조건 | 정의 |
| --- | --- | --- |
| PK | `workout_sessions_pkey` | `PRIMARY KEY (id)` |
| FK | `workout_deload_plan_scope` | `FOREIGN KEY (user_id, data_generation, deload_period_id, deload_plan_id) REFERENCES deload_temporary_plans(user_id, data_generation, period_id, id)` · 삭제 `NO ACTION` |
| FK | `workout_sessions_user_id_data_generation_fkey` | `FOREIGN KEY (user_id, data_generation) REFERENCES users(id, data_generation)` · 삭제 `NO ACTION` |
| FK | `workout_sessions_user_id_data_generation_source_routine_id_fkey` | `FOREIGN KEY (user_id, data_generation, source_routine_id) REFERENCES routines(user_id, data_generation, id)` · 삭제 `NO ACTION` |
| FK | `workout_start_schedule_scope` | `FOREIGN KEY (user_id, data_generation, schedule_version_at_start) REFERENCES weekly_schedule_versions(user_id, data_generation, version)` · 삭제 `NO ACTION` |
| UNIQUE | `workout_sessions_user_id_data_generation_id_key` | `UNIQUE (user_id, data_generation, id)` |
| CHECK | `workout_abandoned_empty` | `CHECK (((abandoned_at IS NULL) OR ((deload_period_id IS NOT NULL) AND (first_deload_activity_at IS NULL) AND (deleted_at IS NOT NULL) AND (status <> 'ACTIVE'::text))))` |
| CHECK | `workout_deload_membership_pair` | `CHECK (((deload_period_id IS NULL) = (deload_plan_id IS NULL)))` |
| CHECK | `workout_sessions_abandoned_at_check` | `CHECK (((abandoned_at IS NULL) OR isfinite(abandoned_at)))` |
| CHECK | `workout_sessions_applied_plan_snapshot_check` | `CHECK (((jsonb_typeof(applied_plan_snapshot) = 'object'::text) AND COALESCE(((applied_plan_snapshot -> 'schemaVersion'::text) = '2'::jsonb), false)))` |
| CHECK | `workout_sessions_check` | `CHECK (((deleted_at IS NULL) OR (status = ANY (ARRAY['FINISHED'::text, 'AUTO_CLOSED'::text]))))` |
| CHECK | `workout_sessions_check1` | `CHECK (((first_deload_activity_at IS NULL) OR (deload_period_id IS NOT NULL)))` |
| CHECK | `workout_sessions_check2` | `CHECK (((completion_weight_review_snapshot IS NULL) OR ((status = 'FINISHED'::text) AND (jsonb_typeof(completion_weight_review_snapshot) = 'object'::text))))` |
| CHECK | `workout_sessions_closure_check` | `CHECK ((((status = 'ACTIVE'::text) AND (ended_at IS NULL) AND (closed_at IS NULL) AND (completion_assessment_snapshot IS NULL)) OR ((status = 'FINISHED'::text) AND (ended_at IS NOT NULL) AND (ended_at >= started_at) AND (closed_at IS NOT NULL) AND (completion_assessment_snapshot IS NOT NULL) AND (jsonb_typeof(completion_assessment_snapshot) = 'object'::text) AND COALESCE(((completion_assessment_snapshot -> 'schemaVersion'::text) = '2'::jsonb), false)) OR ((status = 'AUTO_CLOSED'::text) AND (ended_at IS NULL) AND (closed_at IS NOT NULL) AND (completion_assessment_snapshot IS NULL))))` |
| CHECK | `workout_sessions_data_generation_check` | `CHECK ((data_generation >= 0))` |
| CHECK | `workout_sessions_first_deload_activity_at_check` | `CHECK (((first_deload_activity_at IS NULL) OR isfinite(first_deload_activity_at)))` |
| CHECK | `workout_sessions_initial_plan_snapshot_check` | `CHECK (((jsonb_typeof(initial_plan_snapshot) = 'object'::text) AND COALESCE(((initial_plan_snapshot -> 'schemaVersion'::text) = '2'::jsonb), false)))` |
| CHECK | `workout_sessions_last_snapshot_hash_check` | `CHECK ((last_snapshot_hash ~ '^[0-9a-f]{64}$'::text))` |
| CHECK | `workout_sessions_local_revision_check` | `CHECK ((local_revision >= 0))` |
| CHECK | `workout_sessions_status_check` | `CHECK ((status = ANY (ARRAY['ACTIVE'::text, 'FINISHED'::text, 'AUTO_CLOSED'::text])))` |
| CHECK | `workout_sessions_version_check` | `CHECK ((version >= 0))` |
| CHECK | `workout_sessions_writer_epoch_check` | `CHECK ((writer_epoch >= 0))` |
| CHECK | `workout_source_kind` | `CHECK ((((deload_period_id IS NULL) AND (source_routine_id IS NOT NULL)) OR ((deload_period_id IS NOT NULL) AND (source_routine_id IS NULL) AND (schedule_version_at_start IS NULL))))` |
| CHECK | `workout_timeline_shape` | `CHECK (((workout_timeline IS NULL) OR ((jsonb_typeof(workout_timeline) = 'object'::text) AND (workout_timeline ?& ARRAY['schemaVersion'::text, 'throughAt'::text, 'complete'::text, 'phases'::text]) AND ((workout_timeline -> 'schemaVersion'::text) = '1'::jsonb) AND (jsonb_typeof((workout_timeline -> 'throughAt'::text)) = 'string'::text) AND (jsonb_typeof((workout_timeline -> 'complete'::text)) = 'boolean'::text) AND (jsonb_typeof((workout_timeline -> 'phases'::text)) = 'array'::text) AND (jsonb_array_length((workout_timeline -> 'phases'::text)) <= 10000))))` |
| CHECK | `workout_weight_timing_shape` | `CHECK (((weight_timing_snapshot IS NULL) OR ((jsonb_typeof(weight_timing_snapshot) = 'object'::text) AND ((weight_timing_snapshot ->> 'schemaVersion'::text) = '1'::text) AND (jsonb_typeof((weight_timing_snapshot -> 'complete'::text)) = 'boolean'::text) AND (jsonb_typeof((weight_timing_snapshot -> 'intervals'::text)) = 'array'::text))))` |

| 인덱스 | 정의 | 지원 제약조건 |
| --- | --- | --- |
| `workout_deload_activity` | `CREATE INDEX workout_deload_activity ON public.workout_sessions USING btree (user_id, data_generation, deload_period_id) WHERE (first_deload_activity_at IS NOT NULL)` | — |
| `workout_one_live_deload_plan` | `CREATE UNIQUE INDEX workout_one_live_deload_plan ON public.workout_sessions USING btree (deload_plan_id) WHERE ((deload_plan_id IS NOT NULL) AND (abandoned_at IS NULL))` | — |
| `workout_sessions_active_expiry` | `CREATE INDEX workout_sessions_active_expiry ON public.workout_sessions USING btree (last_workout_synced_at, id) WHERE (status = 'ACTIVE'::text)` | — |
| `workout_sessions_closed_record_date` | `CREATE INDEX workout_sessions_closed_record_date ON public.workout_sessions USING btree (user_id, data_generation, workout_date, id) WHERE ((deleted_at IS NULL) AND (status = ANY (ARRAY['FINISHED'::text, 'AUTO_CLOSED'::text])))` | — |
| `workout_sessions_closed_record_order` | `CREATE INDEX workout_sessions_closed_record_order ON public.workout_sessions USING btree (user_id, data_generation, COALESCE(ended_at, closed_at) DESC, id DESC) WHERE ((deleted_at IS NULL) AND (status = ANY (ARRAY['FINISHED'::text, 'AUTO_CLOSED'::text])))` | — |
| `workout_sessions_one_active_user` | `CREATE UNIQUE INDEX workout_sessions_one_active_user ON public.workout_sessions USING btree (user_id) WHERE (status = 'ACTIVE'::text)` | — |
| `workout_sessions_pkey` | `CREATE UNIQUE INDEX workout_sessions_pkey ON public.workout_sessions USING btree (id)` | `workout_sessions_pkey` |
| `workout_sessions_recent_finished` | `CREATE INDEX workout_sessions_recent_finished ON public.workout_sessions USING btree (user_id, data_generation, ended_at DESC, id) WHERE ((status = 'FINISHED'::text) AND (deleted_at IS NULL) AND (ended_at IS NOT NULL))` | — |
| `workout_sessions_user_id_data_generation_id_key` | `CREATE UNIQUE INDEX workout_sessions_user_id_data_generation_id_key ON public.workout_sessions USING btree (user_id, data_generation, id)` | `workout_sessions_user_id_data_generation_id_key` |

### `session_exercises`

세션 안의 웨이트·유산소 항목 식별자와 당시 이름. 기존 미연결 유산소의 표준 운동 UUID는 NULL이다.

근거 [V13](../../src/main/resources/db/migration/V13__add_workout_snapshots.sql) · [V17](../../src/main/resources/db/migration/V17__connect_standard_exercises_to_workouts.sql)

| 컬럼 | PostgreSQL 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | NO | — | PK, UNIQUE | 행 식별자. |
| `session_id` | `uuid` | NO | — | FK, UNIQUE | 소속 세션 ID. |
| `user_id` | `uuid` | NO | — | FK | 소유 계정 ID. |
| `data_generation` | `bigint` | NO | — | FK | 소유 계정의 운동 데이터 세대. |
| `kind` | `text` | NO | — | FK, UNIQUE | 유형 구분자. |
| `standard_exercise_id` | `uuid` | YES | — | FK | 웨이트 또는 유산소의 표준 운동 UUID. |
| `name_at_addition` | `text` | YES | — | — | 세션에 추가할 때 보존한 이름. |
| `cardio_activity_id` | `uuid` | YES | — | FK | 신규 연결 유산소의 기존 기록 설정 ID. |
| `cardio_kind` | `text` | YES | — | — | 새 유산소 선택 당시의 측정 종류. |
| `replaces_initial_exercise_id` | `uuid` | YES | — | FK | 대체하는 최초 운동 슬롯 참조. |
| `replacement_classification` | `jsonb` | YES | — | — | 대체 인정의 당시 분류 근거. |

| 종류 | 제약조건 | 정의 |
| --- | --- | --- |
| PK | `session_exercises_pkey` | `PRIMARY KEY (id)` |
| FK | `session_exercise_standard_exercise_fk` | `FOREIGN KEY (standard_exercise_id) REFERENCES standard_exercise(id)` · 삭제 `NO ACTION` |
| FK | `session_exercises_cardio_activity_id_fkey` | `FOREIGN KEY (cardio_activity_id) REFERENCES cardio_activity_catalog(id)` · 삭제 `NO ACTION` |
| FK | `session_exercises_user_id_data_generation_session_id_fkey` | `FOREIGN KEY (user_id, data_generation, session_id) REFERENCES workout_sessions(user_id, data_generation, id)` · 삭제 `NO ACTION` |
| FK | `session_replacement_same_session` | `FOREIGN KEY (session_id, replaces_initial_exercise_id, kind) REFERENCES session_exercises(session_id, id, kind)` · 삭제 `NO ACTION` |
| UNIQUE | `session_exercises_session_id_id_kind_key` | `UNIQUE (session_id, id, kind)` |
| CHECK | `session_exercises_cardio_kind_check` | `CHECK ((cardio_kind = ANY (ARRAY['TREADMILL'::text, 'BIKE'::text, 'OUTDOOR'::text, 'STAIRS'::text, 'OTHER'::text])))` |
| CHECK | `session_exercises_check` | `CHECK ((((kind = 'WEIGHT'::text) AND (standard_exercise_id IS NOT NULL) AND (cardio_activity_id IS NULL) AND (cardio_kind IS NULL)) OR ((kind = 'CARDIO'::text) AND (((standard_exercise_id IS NULL) AND (cardio_activity_id IS NULL) AND (cardio_kind IS NULL) AND (name_at_addition IS NULL)) OR ((standard_exercise_id IS NOT NULL) AND (cardio_activity_id IS NOT NULL) AND (cardio_kind IS NOT NULL) AND (name_at_addition IS NOT NULL))))))` |
| CHECK | `session_exercises_kind_check` | `CHECK ((kind = ANY (ARRAY['WEIGHT'::text, 'CARDIO'::text])))` |
| CHECK | `session_replacement_weight_evidence` | `CHECK ((((replaces_initial_exercise_id IS NULL) AND (replacement_classification IS NULL)) OR ((kind = 'WEIGHT'::text) AND (replaces_initial_exercise_id IS NOT NULL) AND (replaces_initial_exercise_id <> id) AND (replacement_classification IS NOT NULL) AND (jsonb_typeof(replacement_classification) = 'object'::text))))` |

| 인덱스 | 정의 | 지원 제약조건 |
| --- | --- | --- |
| `session_exercises_pkey` | `CREATE UNIQUE INDEX session_exercises_pkey ON public.session_exercises USING btree (id)` | `session_exercises_pkey` |
| `session_exercises_recent_weight` | `CREATE INDEX session_exercises_recent_weight ON public.session_exercises USING btree (user_id, data_generation, session_id, standard_exercise_id, id) WHERE (kind = 'WEIGHT'::text)` | — |
| `session_exercises_session_id_id_kind_key` | `CREATE UNIQUE INDEX session_exercises_session_id_id_kind_key ON public.session_exercises USING btree (session_id, id, kind)` | `session_exercises_session_id_id_kind_key` |

### `performed_sets`

완료한 근력 세트와 당시 중량·승인·장비 근거. 삭제 시각과 선택 맨몸 추가 부하를 보존한다.

근거 [V13](../../src/main/resources/db/migration/V13__add_workout_snapshots.sql) · [V15](../../src/main/resources/db/migration/V15__add_closed_workout_record_edits.sql) · [V17](../../src/main/resources/db/migration/V17__connect_standard_exercises_to_workouts.sql) · [V22](../../src/main/resources/db/migration/V22__add_bodyweight_additional_load.sql) · [V24](../../src/main/resources/db/migration/V24__immediate_weekly_schedule_and_daily_review.sql) · [V28](../../src/main/resources/db/migration/V28__enable_deload_sessions_and_plan_management.sql)

| 컬럼 | PostgreSQL 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | NO | — | PK | 행 식별자. |
| `session_id` | `uuid` | NO | — | FK | 소속 세션 ID. |
| `session_exercise_id` | `uuid` | NO | — | FK | 소속 세션의 근력 항목 ID. |
| `kind` | `text` | NO | `'WEIGHT'::text` | FK | 유형 구분자. |
| `ordinal` | `integer` | NO | — | — | 항목 안의 세트 순번. |
| `weight` | `numeric(20,6)` | NO | — | — | 실제 수행 중량(kg). |
| `reps` | `integer` | NO | — | — | 실제 수행 반복 수. |
| `completed_at` | `timestamp with time zone` | NO | — | — | 세트 완료 시각. |
| `context_kind` | `text` | NO | — | — | 완료 시 선택한 승인 중량 문맥 종류. |
| `approval_request_id` | `uuid` | YES | — | FK | 연결된 중량 승인 요청 ID. |
| `approval_state_at_recording` | `text` | NO | — | — | 완료 기록 시점의 승인 상태. |
| `approved_weight_at_recording` | `numeric(20,6)` | YES | — | — | 완료 기록 시점의 승인 중량(kg). |
| `deleted_at` | `timestamp with time zone` | YES | — | — | 논리 삭제 시각. |
| `manufacturer_id` | `uuid` | YES | — | FK | 기록한 제조사 ID. |
| `load_type` | `text` | YES | — | — | 장비의 부하 방식. |
| `bodyweight_load` | `jsonb` | YES | — | — | 선택 맨몸 추가 부하 정보(JSON). |

| 종류 | 제약조건 | 정의 |
| --- | --- | --- |
| PK | `performed_sets_pkey` | `PRIMARY KEY (id)` |
| FK | `performed_sets_manufacturer_id_fkey` | `FOREIGN KEY (manufacturer_id) REFERENCES manufacturer(id)` · 삭제 `NO ACTION` |
| FK | `performed_sets_session_id_session_exercise_id_approval_req_fkey` | `FOREIGN KEY (session_id, session_exercise_id, approval_request_id) REFERENCES session_weight_approval_requests(session_id, session_exercise_id, id)` · 삭제 `NO ACTION` |
| FK | `performed_sets_session_id_session_exercise_id_kind_fkey` | `FOREIGN KEY (session_id, session_exercise_id, kind) REFERENCES session_exercises(session_id, id, kind)` · 삭제 `NO ACTION` |
| CHECK | `performed_set_input_limits_check` | `CHECK (((reps <= 999) AND (weight <= (1000)::numeric) AND ((approved_weight_at_recording IS NULL) OR (approved_weight_at_recording <= (1000)::numeric))))` |
| CHECK | `performed_sets_approval_state_at_recording_check` | `CHECK ((approval_state_at_recording = ANY (ARRAY['INITIAL_APPROVED'::text, 'APPLIED'::text, 'PENDING'::text, 'NOT_APPLIED'::text, 'TODAY_ONLY'::text, 'UNVERIFIED'::text])))` |
| CHECK | `performed_sets_approved_weight_at_recording_check` | `CHECK (((approved_weight_at_recording >= (0)::numeric) AND (approved_weight_at_recording < ('100000000000000'::bigint)::numeric)))` |
| CHECK | `performed_sets_bodyweight_load_check` | `CHECK ( CASE WHEN (load_type IS DISTINCT FROM 'BODYWEIGHT'::text) THEN (bodyweight_load IS NULL) WHEN ((jsonb_typeof(bodyweight_load) = 'object'::text) AND ((bodyweight_load - 'additionalWeightKg'::text) = '{}'::jsonb) AND (jsonb_typeof((bodyweight_load -> 'additionalWeightKg'::text)) = 'string'::text) AND ((bodyweight_load ->> 'additionalWeightKg'::text) ~ '^(0\|[1-9][0-9]{0,3})(\.[0-9]{0,5}[1-9])?$'::text)) THEN (((bodyweight_load ->> 'additionalWeightKg'::text))::numeric <= (1000)::numeric) ELSE false END)` |
| CHECK | `performed_sets_check` | `CHECK (((context_kind = 'APPROVAL_REQUEST'::text) = (approval_request_id IS NOT NULL)))` |
| CHECK | `performed_sets_check1` | `CHECK ((((context_kind = 'INITIAL_APPROVED'::text) AND (approval_state_at_recording = 'INITIAL_APPROVED'::text) AND (approved_weight_at_recording IS NOT NULL)) OR ((context_kind = 'TODAY_ONLY'::text) AND (approval_state_at_recording = 'TODAY_ONLY'::text) AND (approved_weight_at_recording IS NULL)) OR ((context_kind = 'UNVERIFIED'::text) AND (approval_state_at_recording = 'UNVERIFIED'::text) AND (approved_weight_at_recording IS NULL)) OR ((context_kind = 'APPROVAL_REQUEST'::text) AND (approval_state_at_recording = ANY (ARRAY['APPLIED'::text, 'PENDING'::text, 'NOT_APPLIED'::text])) AND ((approval_state_at_recording = 'APPLIED'::text) = (approved_weight_at_recording IS NOT NULL)))))` |
| CHECK | `performed_sets_context_kind_check` | `CHECK ((context_kind = ANY (ARRAY['INITIAL_APPROVED'::text, 'APPROVAL_REQUEST'::text, 'TODAY_ONLY'::text, 'UNVERIFIED'::text])))` |
| CHECK | `performed_sets_kind_check` | `CHECK ((kind = 'WEIGHT'::text))` |
| CHECK | `performed_sets_load_type_check` | `CHECK (((load_type IS NULL) OR (load_type = ANY (ARRAY['PLATE'::text, 'STACK'::text, 'DUMBBELL'::text, 'BODYWEIGHT'::text]))))` |
| CHECK | `performed_sets_ordinal_check` | `CHECK ((ordinal > 0))` |
| CHECK | `performed_sets_reps_check` | `CHECK ((reps > 0))` |
| CHECK | `performed_sets_weight_check` | `CHECK (((weight >= (0)::numeric) AND (weight < ('100000000000000'::bigint)::numeric)))` |

| 인덱스 | 정의 | 지원 제약조건 |
| --- | --- | --- |
| `performed_sets_active_ordinal` | `CREATE UNIQUE INDEX performed_sets_active_ordinal ON public.performed_sets USING btree (session_exercise_id, ordinal) WHERE (deleted_at IS NULL)` | — |
| `performed_sets_pkey` | `CREATE UNIQUE INDEX performed_sets_pkey ON public.performed_sets USING btree (id)` | `performed_sets_pkey` |
| `performed_sets_recent_weight` | `CREATE INDEX performed_sets_recent_weight ON public.performed_sets USING btree (session_id, manufacturer_id, load_type, completed_at DESC, ordinal DESC, id) WHERE ((kind = 'WEIGHT'::text) AND (deleted_at IS NULL))` | — |
| `performed_sets_session` | `CREATE INDEX performed_sets_session ON public.performed_sets USING btree (session_id)` | — |

### `cardio_results`

V56에서 명명한 `cardio_results_completion_check`를 V57에서 교체한다. 완료 행의 `active_ms`는 1000~86400000 범위의 1000의 배수이며, 자동 기록은 24시간 이내 원본을 가장 가까운 정수 초로 반올림한 값과 일치한다. 건너뛴 행의 측정 필드는 NULL이다. [V57 SQL](../../src/main/resources/db/migration/V57__enforce_whole_second_cardio_time.sql)

유산소 실제 수행, 시간 및 선택 측정값. 기존 기록은 측정 출처를 추정해서 채우지 않는다.

근거 [V13](../../src/main/resources/db/migration/V13__add_workout_snapshots.sql) · [V21](../../src/main/resources/db/migration/V21__add_actual_cardio_measurements.sql) · [V24](../../src/main/resources/db/migration/V24__immediate_weekly_schedule_and_daily_review.sql) · [V28](../../src/main/resources/db/migration/V28__enable_deload_sessions_and_plan_management.sql)

| 컬럼 | PostgreSQL 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | NO | — | PK | 행 식별자. |
| `session_id` | `uuid` | NO | — | FK | 소속 세션 ID. |
| `session_activity_id` | `uuid` | NO | — | FK | 소속 세션의 유산소 항목 ID. |
| `kind` | `text` | NO | `'CARDIO'::text` | FK | 유형 구분자. |
| `status` | `text` | NO | — | — | 행의 수명주기 상태. |
| `started_at` | `timestamp with time zone` | YES | — | — | 실제 시작 시각. |
| `occurred_at` | `timestamp with time zone` | NO | — | — | 실제 사건 시각. |
| `timer_ms` | `bigint` | YES | — | — | 타이머로 잰 시간(밀리초). |
| `active_ms` | `bigint` | YES | — | — | 실제 활동 시간(밀리초). |
| `corrected` | `boolean` | YES | — | — | 활동 시간을 수정했는지 나타내는 값. |
| `distance` | `numeric(20,6)` | YES | — | — | 저장된 실제 거리(km). |
| `average_bpm` | `integer` | YES | — | — | 평균 심박수(bpm). |
| `deleted_at` | `timestamp with time zone` | YES | — | — | 논리 삭제 시각. |
| `measurement` | `jsonb` | YES | — | — | 선택 실제 속도 및 거리 출처 정보(JSON). |

| 종류 | 제약조건 | 정의 |
| --- | --- | --- |
| PK | `cardio_results_pkey` | `PRIMARY KEY (id)` |
| FK | `cardio_results_session_id_session_activity_id_kind_fkey` | `FOREIGN KEY (session_id, session_activity_id, kind) REFERENCES session_exercises(session_id, id, kind)` · 삭제 `NO ACTION` |
| CHECK | `cardio_measurement_shape` | `CHECK (((measurement IS NULL) OR ((status = 'COMPLETED'::text) AND (jsonb_typeof(measurement) = 'object'::text) AND (measurement ?& ARRAY['actualSpeedKmh'::text, 'distanceSource'::text]) AND ((measurement - ARRAY['actualSpeedKmh'::text, 'distanceSource'::text, 'actualInclinePercent'::text]) = '{}'::jsonb) AND CASE WHEN ((measurement -> 'actualSpeedKmh'::text) = 'null'::jsonb) THEN true WHEN ((jsonb_typeof((measurement -> 'actualSpeedKmh'::text)) = 'string'::text) AND ((measurement ->> 'actualSpeedKmh'::text) ~ '^(0\|[1-9][0-9]{0,2})([.][0-9]{0,5}[1-9])?$'::text)) THEN (((measurement ->> 'actualSpeedKmh'::text))::numeric <= (100)::numeric) ELSE false END AND CASE WHEN ((measurement ->> 'actualInclinePercent'::text) IS NULL) THEN true WHEN ((jsonb_typeof((measurement -> 'actualInclinePercent'::text)) = 'string'::text) AND ((measurement ->> 'actualInclinePercent'::text) ~ '^(0\|[1-9][0-9]?)([.][0-9]{0,5}[1-9])?$'::text)) THEN (((measurement ->> 'actualInclinePercent'::text))::numeric <= (50)::numeric) ELSE false END AND (((measurement ->> 'distanceSource'::text) IS NULL) OR (((measurement ->> 'distanceSource'::text) = ANY (ARRAY['MANUAL'::text, 'CALCULATED'::text])) AND (distance IS NOT NULL))))))` |
| CHECK | `cardio_results_active_ms_check` | `CHECK (((active_ms >= 1) AND (active_ms <= 86400000)))` |
| CHECK | `cardio_results_average_bpm_check` | `CHECK (((average_bpm >= 20) AND (average_bpm <= 300)))` |
| CHECK | `cardio_results_bpm_limit` | `CHECK (((average_bpm >= 20) AND (average_bpm <= 250)))` |
| CHECK | `cardio_results_check` | `CHECK (((started_at IS NULL) OR (occurred_at >= started_at)))` |
| CHECK | `cardio_results_check1` | `CHECK ((((status = 'COMPLETED'::text) AND (started_at IS NOT NULL) AND (timer_ms IS NOT NULL) AND (active_ms IS NOT NULL) AND (corrected IS NOT NULL) AND (corrected OR (active_ms = timer_ms))) OR ((status = 'SKIPPED'::text) AND (timer_ms IS NULL) AND (active_ms IS NULL) AND (corrected IS NULL) AND (distance IS NULL) AND (average_bpm IS NULL))))` |
| CHECK | `cardio_results_distance_check` | `CHECK ( CASE WHEN ((measurement ->> 'distanceSource'::text) = 'CALCULATED'::text) THEN (((measurement ->> 'actualSpeedKmh'::text) IS NOT NULL) AND (distance IS NOT NULL) AND ((distance >= (0)::numeric) AND (distance <= (500)::numeric)) AND (distance = round(((((measurement ->> 'actualSpeedKmh'::text))::numeric * (active_ms)::numeric) / (3600000)::numeric), 6))) ELSE ((distance IS NULL) OR ((distance >= 0.001) AND (distance <= (500)::numeric))) END)` |
| CHECK | `cardio_results_kind_check` | `CHECK ((kind = 'CARDIO'::text))` |
| CHECK | `cardio_results_status_check` | `CHECK ((status = ANY (ARRAY['COMPLETED'::text, 'SKIPPED'::text])))` |
| CHECK | `cardio_results_timer_ms_check` | `CHECK (((timer_ms >= 0) AND (timer_ms <= '9007199254740991'::bigint)))` |

| 인덱스 | 정의 | 지원 제약조건 |
| --- | --- | --- |
| `cardio_results_active_activity` | `CREATE UNIQUE INDEX cardio_results_active_activity ON public.cardio_results USING btree (session_activity_id) WHERE (deleted_at IS NULL)` | — |
| `cardio_results_pkey` | `CREATE UNIQUE INDEX cardio_results_pkey ON public.cardio_results USING btree (id)` | `cardio_results_pkey` |
| `cardio_results_session` | `CREATE INDEX cardio_results_session ON public.cardio_results USING btree (session_id)` | — |

### `session_weight_approval_requests`

세션 항목별 명시 중량 승인 요청과 처리 결과. 이전 요청과 해결 요청은 같은 세션·항목 안에서 참조한다.

근거 [V13](../../src/main/resources/db/migration/V13__add_workout_snapshots.sql) · [V15](../../src/main/resources/db/migration/V15__add_closed_workout_record_edits.sql) · [V28](../../src/main/resources/db/migration/V28__enable_deload_sessions_and_plan_management.sql)

| 컬럼 | PostgreSQL 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | NO | — | PK, UNIQUE | 행 식별자. |
| `session_id` | `uuid` | NO | — | FK, UNIQUE | 소속 세션 ID. |
| `session_exercise_id` | `uuid` | NO | — | FK, UNIQUE | 소속 세션의 근력 항목 ID. |
| `kind` | `text` | NO | `'WEIGHT'::text` | FK | 유형 구분자. |
| `sequence` | `bigint` | NO | — | UNIQUE | 세션 운동 안의 요청 순번. |
| `previous_request_id` | `uuid` | YES | — | FK | 선행 승인 요청 ID. |
| `expected_routine_version` | `bigint` | NO | — | — | 제출이 기대한 루틴 버전. |
| `previous_weight` | `numeric(20,6)` | NO | — | — | 변경 전 중량(kg). |
| `next_weight` | `numeric(20,6)` | NO | — | — | 변경 후 중량(kg). |
| `occurred_at` | `timestamp with time zone` | NO | — | — | 실제 사건 시각. |
| `status` | `text` | NO | — | — | 행의 수명주기 상태. |
| `reason` | `text` | YES | — | — | 처리 사유. |
| `routine_version_before` | `bigint` | YES | — | — | 승인 처리 직전 루틴 버전. |
| `routine_version_after` | `bigint` | YES | — | — | 승인 처리 직후 루틴 버전. |
| `resolved_at` | `timestamp with time zone` | YES | — | — | 승인 요청을 해결한 시각. |
| `resolved_by_request_id` | `uuid` | YES | — | FK | 요청을 해결한 후속 요청 ID. |
| `created_after_closure` | `boolean` | NO | `false` | — | 세션 종료 후에 만들어진 요청인지 나타내는 값. |
| `final_review` | `boolean` | NO | `false` | — | V36. 종료 검토의 명시 승인 여부. true면 종료 후 APPLIED이며 같은 세션 종목당 1건. |
| `expected_approval_event_id` | `uuid` | YES | — | FK | 정정 및 승인 경쟁을 확인하는 예상 승인 사건. |

| 종류 | 제약조건 | 정의 |
| --- | --- | --- |
| PK | `session_weight_approval_requests_pkey` | `PRIMARY KEY (id)` |
| FK | `session_weight_approval_requ_session_id_session_exercise__fkey1` | `FOREIGN KEY (session_id, session_exercise_id, previous_request_id) REFERENCES session_weight_approval_requests(session_id, session_exercise_id, id)` · 삭제 `NO ACTION` |
| FK | `session_weight_approval_requ_session_id_session_exercise__fkey2` | `FOREIGN KEY (session_id, session_exercise_id, resolved_by_request_id) REFERENCES session_weight_approval_requests(session_id, session_exercise_id, id)` · 삭제 `NO ACTION` |
| FK | `session_weight_approval_reque_session_id_session_exercise__fkey` | `FOREIGN KEY (session_id, session_exercise_id, kind) REFERENCES session_exercises(session_id, id, kind)` · 삭제 `NO ACTION` |
| FK | `session_weight_approval_request_expected_approval_event_id_fkey` | `FOREIGN KEY (expected_approval_event_id) REFERENCES progress_change_events(id)` · 삭제 `NO ACTION` |
| UNIQUE | `session_weight_approval_reque_session_id_session_exercise__key1` | `UNIQUE (session_id, session_exercise_id, sequence)` |
| UNIQUE | `session_weight_approval_reque_session_id_session_exercise_i_key` | `UNIQUE (session_id, session_exercise_id, id)` |
| CHECK | `session_weight_approval_requests_check` | `CHECK ((((status = 'APPLIED'::text) AND (reason IS NULL) AND (routine_version_before IS NOT NULL) AND (routine_version_after IS NOT NULL) AND (routine_version_before >= 0) AND (routine_version_after >= routine_version_before) AND (resolved_at IS NULL) AND (resolved_by_request_id IS NULL)) OR ((status = 'PENDING'::text) AND (reason IS NOT NULL) AND (routine_version_before IS NULL) AND (routine_version_after IS NULL) AND (resolved_at IS NULL) AND (resolved_by_request_id IS NULL)) OR ((status = 'NOT_APPLIED'::text) AND (reason IS NOT NULL) AND (reason = ANY (ARRAY['KEPT_CURRENT'::text, 'REAPPROVED'::text])) AND (routine_version_before IS NULL) AND (routine_version_after IS NULL) AND (resolved_at IS NOT NULL) AND ((reason = 'REAPPROVED'::text) = (resolved_by_request_id IS NOT NULL)))))` |
| CHECK | `session_weight_approval_requests_check1` | `CHECK (((NOT final_review) OR (created_after_closure AND (status = 'APPLIED'::text))))` |
| CHECK | `session_weight_approval_requests_expected_routine_version_check` | `CHECK ((expected_routine_version >= 0))` |
| CHECK | `session_weight_approval_requests_kind_check` | `CHECK ((kind = 'WEIGHT'::text))` |
| CHECK | `session_weight_approval_requests_next_weight_check` | `CHECK (((next_weight >= (0)::numeric) AND (next_weight < ('100000000000000'::bigint)::numeric)))` |
| CHECK | `session_weight_approval_requests_previous_weight_check` | `CHECK (((previous_weight >= (0)::numeric) AND (previous_weight < ('100000000000000'::bigint)::numeric)))` |
| CHECK | `session_weight_approval_requests_sequence_check` | `CHECK ((sequence > 0))` |
| CHECK | `session_weight_approval_requests_status_check` | `CHECK ((status = ANY (ARRAY['APPLIED'::text, 'PENDING'::text, 'NOT_APPLIED'::text])))` |
| CHECK | `workout_approval_input_limits_check` | `CHECK (((previous_weight <= (1000)::numeric) AND (next_weight <= (1000)::numeric)))` |

| 인덱스 | 정의 | 지원 제약조건 |
| --- | --- | --- |
| `session_one_final_review_approval` | `CREATE UNIQUE INDEX session_one_final_review_approval ON public.session_weight_approval_requests USING btree (session_id, session_exercise_id) WHERE final_review` | — |
| `session_weight_approval_reque_session_id_session_exercise__key1` | `CREATE UNIQUE INDEX session_weight_approval_reque_session_id_session_exercise__key1 ON public.session_weight_approval_requests USING btree (session_id, session_exercise_id, sequence)` | `session_weight_approval_reque_session_id_session_exercise__key1` |
| `session_weight_approval_reque_session_id_session_exercise_i_key` | `CREATE UNIQUE INDEX session_weight_approval_reque_session_id_session_exercise_i_key ON public.session_weight_approval_requests USING btree (session_id, session_exercise_id, id)` | `session_weight_approval_reque_session_id_session_exercise_i_key` |
| `session_weight_approval_requests_pkey` | `CREATE UNIQUE INDEX session_weight_approval_requests_pkey ON public.session_weight_approval_requests USING btree (id)` | `session_weight_approval_requests_pkey` |

### `progress_change_events`

루틴 배치의 공식 승인 중량 변경 사건. 배치 소유권과 승인 출처를 보존한다.

근거 [V11](../../src/main/resources/db/migration/V11__create_routine_management.sql) · [V13](../../src/main/resources/db/migration/V13__add_workout_snapshots.sql) · [V28](../../src/main/resources/db/migration/V28__enable_deload_sessions_and_plan_management.sql)

| 컬럼 | PostgreSQL 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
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
| `occurred_at` | `timestamp with time zone` | NO | — | — | 실제 사건 시각. |
| `recorded_at` | `timestamp with time zone` | NO | — | — | 서버에 근거가 기록된 시각. |
| `source` | `text` | NO | — | — | 중량 변경 사건의 출처. |
| `session_id` | `uuid` | YES | — | FK | 소속 세션 ID. |
| `session_exercise_id` | `uuid` | YES | — | FK | 소속 세션의 근력 항목 ID. |
| `approval_request_id` | `uuid` | YES | — | FK, UNIQUE | 연결된 중량 승인 요청 ID. |
| `approval_order` | `bigint` | YES | `nextval('progress_change_approval_order'::regclass)` | — | 동일 문맥 승인 사건 순서. |

| 종류 | 제약조건 | 정의 |
| --- | --- | --- |
| PK | `progress_change_events_pkey` | `PRIMARY KEY (id)` |
| FK | `progress_change_events_session_id_session_exercise_id_appr_fkey` | `FOREIGN KEY (session_id, session_exercise_id, approval_request_id) REFERENCES session_weight_approval_requests(session_id, session_exercise_id, id)` · 삭제 `NO ACTION` |
| FK | `progress_change_events_user_id_data_generation_routine_id__fkey` | `FOREIGN KEY (user_id, data_generation, routine_id, placement_id) REFERENCES routine_weight_placements(user_id, data_generation, routine_id, id)` · 삭제 `NO ACTION` |
| UNIQUE | `progress_change_events_approval_request_id_key` | `UNIQUE (approval_request_id)` |
| CHECK | `progress_change_events_check` | `CHECK ((previous_weight <> next_weight))` |
| CHECK | `progress_change_events_check1` | `CHECK ((((source = 'ROUTINE_EDITOR'::text) AND (session_id IS NULL) AND (session_exercise_id IS NULL) AND (approval_request_id IS NULL)) OR ((source = 'WORKOUT'::text) AND (session_id IS NOT NULL) AND (session_exercise_id IS NOT NULL) AND (approval_request_id IS NOT NULL))))` |
| CHECK | `progress_change_events_next_weight_check` | `CHECK (((next_weight >= (0)::numeric) AND (next_weight < ('100000000000000'::bigint)::numeric)))` |
| CHECK | `progress_change_events_previous_weight_check` | `CHECK (((previous_weight >= (0)::numeric) AND (previous_weight < ('100000000000000'::bigint)::numeric)))` |
| CHECK | `progress_change_input_limits_check` | `CHECK (((previous_weight <= (1000)::numeric) AND (next_weight <= (1000)::numeric)))` |

| 인덱스 | 정의 | 지원 제약조건 |
| --- | --- | --- |
| `progress_change_events_approval_request_id_key` | `CREATE UNIQUE INDEX progress_change_events_approval_request_id_key ON public.progress_change_events USING btree (approval_request_id)` | `progress_change_events_approval_request_id_key` |
| `progress_change_events_pkey` | `CREATE UNIQUE INDEX progress_change_events_pkey ON public.progress_change_events USING btree (id)` | `progress_change_events_pkey` |
| `progress_change_events_session` | `CREATE INDEX progress_change_events_session ON public.progress_change_events USING btree (session_id) WHERE (session_id IS NOT NULL)` | — |
| `progress_change_latest_approval` | `CREATE INDEX progress_change_latest_approval ON public.progress_change_events USING btree (user_id, data_generation, routine_id, placement_id, approval_order DESC NULLS LAST, recorded_at DESC, id DESC)` | — |

### `record_change_events`

수행 기록의 정정·삭제 이력과 변경 전후 JSON. 세션 FK와 대상 종류·UUID를 함께 저장한다.

근거 [V13](../../src/main/resources/db/migration/V13__add_workout_snapshots.sql) · [V15](../../src/main/resources/db/migration/V15__add_closed_workout_record_edits.sql)

| 컬럼 | PostgreSQL 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | NO | — | PK | 행 식별자. |
| `session_id` | `uuid` | NO | — | FK | 소속 세션 ID. |
| `record_kind` | `text` | NO | — | — | 정정 또는 삭제 대상의 기록 유형. |
| `record_id` | `uuid` | NO | — | — | 대상 기록 UUID. |
| `change_kind` | `text` | NO | — | — | 감사 사건의 조작 유형. |
| `before_value` | `jsonb` | YES | — | — | 조작 전 기록 JSON. |
| `after_value` | `jsonb` | YES | — | — | 조작 후 기록 JSON. |
| `recorded_at` | `timestamp with time zone` | NO | — | — | 서버에 근거가 기록된 시각. |
| `change_context` | `jsonb` | YES | — | — | 정정·삭제·복구의 처리 문맥. |

| 종류 | 제약조건 | 정의 |
| --- | --- | --- |
| PK | `record_change_events_pkey` | `PRIMARY KEY (id)` |
| FK | `record_change_events_session_id_fkey` | `FOREIGN KEY (session_id) REFERENCES workout_sessions(id)` · 삭제 `NO ACTION` |
| CHECK | `record_change_events_change_context_check` | `CHECK (((change_context IS NULL) OR ((jsonb_typeof(change_context) = 'object'::text) AND COALESCE(((change_context -> 'schemaVersion'::text) = '1'::jsonb), false))))` |
| CHECK | `record_change_events_change_kind_check` | `CHECK ((change_kind = ANY (ARRAY['CORRECTED'::text, 'DELETED'::text, 'RECOVERED'::text])))` |
| CHECK | `record_change_events_check` | `CHECK ((((change_kind = 'RECOVERED'::text) AND (record_kind = ANY (ARRAY['SET'::text, 'CARDIO'::text])) AND (before_value IS NULL) AND (after_value IS NOT NULL) AND (change_context IS NOT NULL)) OR ((change_kind <> 'RECOVERED'::text) AND (before_value IS NOT NULL))))` |
| CHECK | `record_change_events_record_kind_check` | `CHECK ((record_kind = ANY (ARRAY['SET'::text, 'CARDIO'::text, 'SESSION'::text])))` |

| 인덱스 | 정의 | 지원 제약조건 |
| --- | --- | --- |
| `record_change_events_pkey` | `CREATE UNIQUE INDEX record_change_events_pkey ON public.record_change_events USING btree (id)` | `record_change_events_pkey` |
| `record_change_events_session_time` | `CREATE INDEX record_change_events_session_time ON public.record_change_events USING btree (session_id, recorded_at, id)` | — |

### `workout_assessment_benchmarks`

종료 당시 비교 문맥, 규칙과 반복 합계의 공식 Benchmark 근거다. 행 단위 불변성 트리거로 이후 기록 정정과 분리한다.

근거 [V39](../../src/main/resources/db/migration/V39__seal_official_workout_benchmarks.sql)

| 컬럼 | PostgreSQL 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `user_id` | `uuid` | NO | — | FK | — |
| `data_generation` | `bigint` | NO | — | FK | — |
| `session_id` | `uuid` | NO | — | PK, FK | — |
| `session_exercise_id` | `uuid` | NO | — | PK, FK | — |
| `kind` | `text` | NO | — | FK | — |
| `context_key` | `text` | NO | — | — | — |
| `rule_version` | `text` | NO | — | — | — |
| `reps_sum` | `bigint` | NO | — | — | — |
| `ended_at` | `timestamp with time zone` | NO | — | — | — |

| 종류 | 제약조건 | 정의 |
| --- | --- | --- |
| PK | `workout_assessment_benchmarks_pkey` | `PRIMARY KEY (session_id, session_exercise_id)` |
| FK | `workout_assessment_benchmarks_session_id_session_exercise__fkey` | `FOREIGN KEY (session_id, session_exercise_id, kind) REFERENCES session_exercises(session_id, id, kind)` · 삭제 `NO ACTION` |
| FK | `workout_assessment_benchmarks_user_id_data_generation_sess_fkey` | `FOREIGN KEY (user_id, data_generation, session_id) REFERENCES workout_sessions(user_id, data_generation, id)` · 삭제 `NO ACTION` |
| CHECK | `workout_assessment_benchmarks_ended_at_check` | `CHECK (isfinite(ended_at))` |
| CHECK | `workout_assessment_benchmarks_kind_check` | `CHECK ((kind = 'WEIGHT'::text))` |
| CHECK | `workout_assessment_benchmarks_reps_sum_check` | `CHECK ((reps_sum > 0))` |
| CHECK | `workout_assessment_benchmarks_rule_version_check` | `CHECK ((rule_version = 'task009-completion-v2'::text))` |

| 인덱스 | 정의 | 지원 제약조건 |
| --- | --- | --- |
| `workout_assessment_benchmark_rank` | `CREATE INDEX workout_assessment_benchmark_rank ON public.workout_assessment_benchmarks USING btree (user_id, data_generation, context_key, rule_version, reps_sum DESC, ended_at DESC, session_id)` | — |
| `workout_assessment_benchmarks_pkey` | `CREATE UNIQUE INDEX workout_assessment_benchmarks_pkey ON public.workout_assessment_benchmarks USING btree (session_id, session_exercise_id)` | `workout_assessment_benchmarks_pkey` |

## 6. 디로딩 분석·기간·임시 계획

분석 설정은 버전과 epoch를, 실제 디로딩은 기간과 임시 계획을 사용한다. 계산 문맥을 읽는 뷰는 보존 규칙에서 설명한다.

[`deload_analysis_versions`](#deload_analysis_versions) · [`deload_weekly_assessments`](#deload_weekly_assessments) · [`deload_periods`](#deload_periods) · [`deload_temporary_plans`](#deload_temporary_plans)

### `deload_analysis_versions`

분석 활성 여부·epoch의 불변 버전 이력. 기간 종료 후의 재개 버전은 해당 완료 기간을 참조한다.

근거 [V25](../../src/main/resources/db/migration/V25__add_deload_analysis_settings_and_epochs.sql) · [V29](../../src/main/resources/db/migration/V29__complete_deload_period_lifecycle.sql)

| 컬럼 | PostgreSQL 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `user_id` | `uuid` | NO | — | PK, FK | 소유 계정 ID. |
| `data_generation` | `bigint` | NO | — | PK, FK | 소유 계정의 운동 데이터 세대. |
| `version` | `bigint` | NO | — | PK | 행 또는 이력의 버전. |
| `enabled` | `boolean` | NO | — | — | 디로딩 분석 활성 여부. |
| `epoch` | `bigint` | NO | — | FK | 분석 누적 구간의 시작 버전. |
| `recorded_at` | `timestamp with time zone` | NO | — | — | 서버에 근거가 기록된 시각. |
| `epoch_started_at` | `timestamp with time zone` | NO | — | — | 분석 epoch 시작 시각. |
| `time_zone` | `text` | YES | — | — | 해당 시점의 현지 시간대 ID. |
| `reason` | `text` | NO | — | — | 처리 사유. |
| `completed_period_id` | `uuid` | YES | — | FK, UK | 분석 재개에 연결된 종료 기간 ID. |

| 종류 | 제약조건 | 정의 |
| --- | --- | --- |
| PK | `deload_analysis_versions_pkey` | `PRIMARY KEY (user_id, data_generation, version)` |
| FK | `deload_analysis_completed_period_fk` | `FOREIGN KEY (user_id, data_generation, completed_period_id) REFERENCES deload_periods(user_id, data_generation, id)` · 삭제 `NO ACTION` |
| FK | `deload_analysis_versions_user_id_data_generation_epoch_fkey` | `FOREIGN KEY (user_id, data_generation, epoch) REFERENCES deload_analysis_versions(user_id, data_generation, version)` · 삭제 `NO ACTION` |
| FK | `deload_analysis_versions_user_id_data_generation_fkey` | `FOREIGN KEY (user_id, data_generation) REFERENCES users(id, data_generation)` · 삭제 `NO ACTION` |
| UNIQUE | `deload_analysis_one_epoch_per_period` | `UNIQUE (completed_period_id)` |
| CHECK | `deload_analysis_completion_origin` | `CHECK (((reason = 'DELOAD_COMPLETED'::text) = (completed_period_id IS NOT NULL)))` |
| CHECK | `deload_analysis_versions_check` | `CHECK (((epoch >= 0) AND (epoch <= version)))` |
| CHECK | `deload_analysis_versions_check1` | `CHECK ((isfinite(epoch_started_at) AND (epoch_started_at <= recorded_at)))` |
| CHECK | `deload_analysis_versions_reason_check` | `CHECK ((reason = ANY (ARRAY['INITIAL'::text, 'ADOPTED_INITIAL'::text, 'TIME_ZONE_SET'::text, 'DISABLED'::text, 'ENABLED'::text, 'DELOAD_COMPLETED'::text])))` |
| CHECK | `deload_analysis_versions_recorded_at_check` | `CHECK (isfinite(recorded_at))` |
| CHECK | `deload_analysis_versions_time_zone_check` | `CHECK (deload_time_zone_valid(time_zone))` |
| CHECK | `deload_analysis_versions_version_check` | `CHECK ((version >= 0))` |

| 인덱스 | 정의 | 지원 제약조건 |
| --- | --- | --- |
| `deload_analysis_one_epoch_per_period` | `CREATE UNIQUE INDEX deload_analysis_one_epoch_per_period ON public.deload_analysis_versions USING btree (completed_period_id)` | `deload_analysis_one_epoch_per_period` |
| `deload_analysis_versions_pkey` | `CREATE UNIQUE INDEX deload_analysis_versions_pkey ON public.deload_analysis_versions USING btree (user_id, data_generation, version)` | `deload_analysis_versions_pkey` |

| 트리거 | 정의 |
| --- | --- |
| `deload_analysis_version_guard` | `CREATE TRIGGER deload_analysis_version_guard BEFORE INSERT OR UPDATE ON public.deload_analysis_versions FOR EACH ROW EXECUTE FUNCTION guard_deload_analysis_version()` |

### `deload_weekly_assessments`

epoch별 주간 분석 입력, 기여도 분수와 재검토 상태를 저장한다.

근거 [V25](../../src/main/resources/db/migration/V25__add_deload_analysis_settings_and_epochs.sql) · [V26](../../src/main/resources/db/migration/V26__add_excluded_deload_weekly_assessments.sql) · [V29](../../src/main/resources/db/migration/V29__complete_deload_period_lifecycle.sql)

| 컬럼 | PostgreSQL 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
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
| `confirmed_at` | `timestamp with time zone` | YES | — | — | 주간 판단 확정 시각. |
| `updated_at` | `timestamp with time zone` | NO | — | — | 마지막 갱신 시각. |

| 종류 | 제약조건 | 정의 |
| --- | --- | --- |
| PK | `deload_weekly_assessments_pkey` | `PRIMARY KEY (user_id, data_generation, epoch, week_start)` |
| FK | `deload_weekly_assessments_user_id_data_generation_epoch_fkey` | `FOREIGN KEY (user_id, data_generation, epoch) REFERENCES deload_analysis_versions(user_id, data_generation, version)` · 삭제 `NO ACTION` |
| CHECK | `deload_weekly_assessments_check` | `CHECK ((((status = 'PENDING'::text) AND (e_numerator IS NULL) AND (e_denominator IS NULL) AND (n IS NULL) AND (operation IS NULL) AND (contribution_numerator IS NULL) AND (contribution_denominator IS NULL) AND (confirmed_at IS NULL)) OR ((status = 'CONFIRMED'::text) AND (e_numerator IS NOT NULL) AND (e_denominator IS NOT NULL) AND (n IS NOT NULL) AND (operation IS NOT NULL) AND (contribution_numerator IS NOT NULL) AND (contribution_denominator IS NOT NULL) AND (confirmed_at IS NOT NULL) AND isfinite(confirmed_at) AND (confirmed_at <= updated_at) AND (e_numerator <= ((n)::numeric * e_denominator)) AND (((operation = 'RESET'::text) AND (e_numerator <= e_denominator) AND (contribution_numerator = (0)::numeric)) OR ((operation = 'ADD'::text) AND (e_numerator > e_denominator) AND (n > 0) AND (contribution_numerator <= contribution_denominator) AND (((contribution_numerator * e_denominator) * (n)::numeric) = (e_numerator * contribution_denominator))))) OR ((status = 'EXCLUDED'::text) AND (e_numerator IS NULL) AND (e_denominator IS NULL) AND (n IS NULL) AND (operation IS NULL) AND (contribution_numerator IS NULL) AND (contribution_denominator IS NULL) AND (confirmed_at IS NOT NULL) AND isfinite(confirmed_at) AND (confirmed_at <= updated_at))))` |
| CHECK | `deload_weekly_assessments_contribution_denominator_check` | `CHECK (((contribution_denominator > (0)::numeric) AND (scale(contribution_denominator) = 0) AND ((contribution_denominator)::text <> ALL (ARRAY['NaN'::text, 'Infinity'::text, '-Infinity'::text]))))` |
| CHECK | `deload_weekly_assessments_contribution_numerator_check` | `CHECK (((contribution_numerator >= (0)::numeric) AND (scale(contribution_numerator) = 0) AND ((contribution_numerator)::text <> ALL (ARRAY['NaN'::text, 'Infinity'::text, '-Infinity'::text]))))` |
| CHECK | `deload_weekly_assessments_e_denominator_check` | `CHECK (((e_denominator > (0)::numeric) AND (scale(e_denominator) = 0) AND ((e_denominator)::text <> ALL (ARRAY['NaN'::text, 'Infinity'::text, '-Infinity'::text]))))` |
| CHECK | `deload_weekly_assessments_e_numerator_check` | `CHECK (((e_numerator >= (0)::numeric) AND (scale(e_numerator) = 0) AND ((e_numerator)::text <> ALL (ARRAY['NaN'::text, 'Infinity'::text, '-Infinity'::text]))))` |
| CHECK | `deload_weekly_assessments_input_revision_check` | `CHECK ((input_revision !~ '^[[:space:]]*$'::text))` |
| CHECK | `deload_weekly_assessments_n_check` | `CHECK (((n >= 0) AND (n <= 7)))` |
| CHECK | `deload_weekly_assessments_operation_check` | `CHECK ((operation = ANY (ARRAY['RESET'::text, 'ADD'::text])))` |
| CHECK | `deload_weekly_assessments_revision_check` | `CHECK ((revision >= 0))` |
| CHECK | `deload_weekly_assessments_rule_version_check` | `CHECK ((rule_version > 0))` |
| CHECK | `deload_weekly_assessments_status_check` | `CHECK ((status = ANY (ARRAY['PENDING'::text, 'CONFIRMED'::text, 'EXCLUDED'::text])))` |
| CHECK | `deload_weekly_assessments_updated_at_check` | `CHECK (isfinite(updated_at))` |
| CHECK | `deload_weekly_assessments_week_start_check` | `CHECK ((isfinite(week_start) AND (EXTRACT(isodow FROM week_start) = (1)::numeric)))` |

| 인덱스 | 정의 | 지원 제약조건 |
| --- | --- | --- |
| `deload_weekly_assessments_pkey` | `CREATE UNIQUE INDEX deload_weekly_assessments_pkey ON public.deload_weekly_assessments USING btree (user_id, data_generation, epoch, week_start)` | `deload_weekly_assessments_pkey` |
| `deload_weekly_recheck` | `CREATE INDEX deload_weekly_recheck ON public.deload_weekly_assessments USING btree (user_id, data_generation, epoch, week_start) WHERE needs_recheck` | — |

| 트리거 | 정의 |
| --- | --- |
| `deload_weekly_epoch_guard` | `CREATE TRIGGER deload_weekly_epoch_guard BEFORE INSERT OR UPDATE ON public.deload_weekly_assessments FOR EACH ROW EXECUTE FUNCTION guard_deload_weekly_epoch()` |

### `deload_periods`

실제 디로딩 기간, 시작 원본, 조작 멱등성, 종료 일자 및 종료 사유를 저장한다.

근거 [V27](../../src/main/resources/db/migration/V27__create_deload_periods_and_temporary_plans.sql) · [V28](../../src/main/resources/db/migration/V28__enable_deload_sessions_and_plan_management.sql) · [V29](../../src/main/resources/db/migration/V29__complete_deload_period_lifecycle.sql)

| 컬럼 | PostgreSQL 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | NO | — | PK | 행 식별자. |
| `user_id` | `uuid` | NO | — | FK | 소유 계정 ID. |
| `data_generation` | `bigint` | NO | — | FK | 소유 계정의 운동 데이터 세대. |
| `request_id` | `uuid` | NO | — | — | 시작 요청의 멱등성 키. |
| `request_hash` | `text` | NO | — | — | 시작 요청 비교용 해시. |
| `source_hash` | `text` | NO | — | — | 시작 원본 비교용 해시. |
| `started_at` | `timestamp with time zone` | NO | — | — | 실제 시작 시각. |
| `start_date` | `date` | NO | — | — | 기간의 현지 시작일. |
| `time_zone` | `text` | NO | — | — | 해당 시점의 현지 시간대 ID. |
| `recommended_end_date` | `date` | YES | STORED 생성식 `(start_date + 6)` | — | 기간의 현지 권장 종료일. |
| `maximum_end_date` | `date` | YES | STORED 생성식 `(start_date + 9)` | — | 기간의 현지 최대 종료일. |
| `status` | `text` | NO | — | — | 행의 수명주기 상태. |
| `version` | `bigint` | NO | — | — | 행 또는 이력의 버전. |
| `method` | `text` | NO | — | — | 시작 시 확정한 디로딩 적용 방식. |
| `split` | `text` | NO | — | — | 시작 시 확정한 운동 분할 방식. |
| `source_snapshot` | `jsonb` | NO | — | — | 시작에 사용한 프리셋·일정 및 계획 근거 JSON. |
| `closed_at` | `timestamp with time zone` | YES | — | — | 도메인에서 적용하는 종료 시각. |
| `closed_date` | `date` | YES | — | — | 도메인에서 적용하는 현지 종료일. |
| `updated_at` | `timestamp with time zone` | NO | — | — | 마지막 갱신 시각. |
| `current_method` | `text` | NO | — | — | 조작 후 현재 디로딩 방식. |
| `current_split` | `text` | NO | — | — | 조작 후 현재 운동 분할 방식. |
| `last_change_id` | `uuid` | YES | — | — | 마지막 계획 조작 요청 ID. |
| `last_change_hash` | `text` | YES | — | — | 마지막 계획 조작 요청 비교용 해시. |
| `end_reason` | `text` | YES | — | — | 기간 종료 사유. |
| `end_request_id` | `uuid` | YES | — | — | 명시 종료 요청의 멱등성 키. |

| 종류 | 제약조건 | 정의 |
| --- | --- | --- |
| PK | `deload_periods_pkey` | `PRIMARY KEY (id)` |
| FK | `deload_periods_user_id_data_generation_fkey` | `FOREIGN KEY (user_id, data_generation) REFERENCES users(id, data_generation)` · 삭제 `NO ACTION` |
| UNIQUE | `deload_period_end_request` | `UNIQUE (user_id, data_generation, end_request_id)` |
| UNIQUE | `deload_periods_user_id_data_generation_id_key` | `UNIQUE (user_id, data_generation, id)` |
| UNIQUE | `deload_periods_user_id_data_generation_request_id_key` | `UNIQUE (user_id, data_generation, request_id)` |
| CHECK | `deload_period_end_metadata` | `CHECK ((((end_reason IS NULL) AND (end_request_id IS NULL)) OR ((end_reason IS NOT NULL) AND (((status = 'COMPLETED'::text) AND (end_reason = 'MANUAL_COMPLETION'::text) AND (end_request_id IS NOT NULL)) OR ((status = 'COMPLETED'::text) AND (end_reason = 'AUTOMATIC_COMPLETION'::text) AND (closed_date = maximum_end_date)) OR ((status = 'CANCELLED'::text) AND (end_reason = 'USER_CANCELLED'::text) AND (end_request_id IS NOT NULL))))))` |
| CHECK | `deload_periods_check` | `CHECK (((start_date = ((started_at AT TIME ZONE time_zone))::date) AND (started_at <= updated_at)))` |
| CHECK | `deload_periods_check1` | `CHECK ((((method = 'REST'::text) AND (split = 'REST'::text)) OR ((method = 'KEEP'::text) AND (split = 'ORIGINAL'::text)) OR ((method = 'THREE'::text) AND (split = ANY (ARRAY['PPL'::text, 'EQUAL'::text]))) OR ((method = 'TWO'::text) AND (split = ANY (ARRAY['FRONT_BACK'::text, 'EQUAL'::text])))))` |
| CHECK | `deload_periods_check2` | `CHECK ((((status = 'ACTIVE'::text) AND (closed_at IS NULL) AND (closed_date IS NULL)) OR ((status <> 'ACTIVE'::text) AND (closed_at IS NOT NULL) AND isfinite(closed_at) AND (closed_at >= started_at) AND (closed_at <= updated_at) AND (closed_date IS NOT NULL) AND isfinite(closed_date) AND ((closed_date >= start_date) AND (closed_date <= maximum_end_date)) AND (closed_date = ((closed_at AT TIME ZONE time_zone))::date))))` |
| CHECK | `deload_periods_check3` | `CHECK (((last_change_id IS NULL) = (last_change_hash IS NULL)))` |
| CHECK | `deload_periods_check4` | `CHECK ((((current_method = 'REST'::text) AND (current_split = 'REST'::text)) OR ((current_method = 'KEEP'::text) AND (current_split = 'ORIGINAL'::text)) OR ((current_method = 'THREE'::text) AND (current_split = ANY (ARRAY['PPL'::text, 'EQUAL'::text]))) OR ((current_method = 'TWO'::text) AND (current_split = ANY (ARRAY['FRONT_BACK'::text, 'EQUAL'::text])))))` |
| CHECK | `deload_periods_last_change_hash_check` | `CHECK (((last_change_hash IS NULL) OR (last_change_hash ~ '^[0-9a-f]{64}$'::text)))` |
| CHECK | `deload_periods_method_check` | `CHECK ((method = ANY (ARRAY['KEEP'::text, 'THREE'::text, 'TWO'::text, 'REST'::text])))` |
| CHECK | `deload_periods_request_hash_check` | `CHECK ((request_hash ~ '^[0-9a-f]{64}$'::text))` |
| CHECK | `deload_periods_source_hash_check` | `CHECK ((source_hash ~ '^[0-9a-f]{64}$'::text))` |
| CHECK | `deload_periods_source_snapshot_check` | `CHECK ((jsonb_typeof(source_snapshot) = 'object'::text))` |
| CHECK | `deload_periods_split_check` | `CHECK ((split = ANY (ARRAY['ORIGINAL'::text, 'PPL'::text, 'FRONT_BACK'::text, 'EQUAL'::text, 'REST'::text])))` |
| CHECK | `deload_periods_start_date_check` | `CHECK (isfinite(start_date))` |
| CHECK | `deload_periods_started_at_check` | `CHECK (isfinite(started_at))` |
| CHECK | `deload_periods_status_check` | `CHECK ((status = ANY (ARRAY['ACTIVE'::text, 'COMPLETED'::text, 'CANCELLED'::text])))` |
| CHECK | `deload_periods_time_zone_check` | `CHECK (deload_time_zone_valid(time_zone))` |
| CHECK | `deload_periods_updated_at_check` | `CHECK (isfinite(updated_at))` |
| CHECK | `deload_periods_version_check` | `CHECK ((version >= 0))` |

| 인덱스 | 정의 | 지원 제약조건 |
| --- | --- | --- |
| `deload_one_active_period` | `CREATE UNIQUE INDEX deload_one_active_period ON public.deload_periods USING btree (user_id, data_generation) WHERE (status = 'ACTIVE'::text)` | — |
| `deload_period_end_request` | `CREATE UNIQUE INDEX deload_period_end_request ON public.deload_periods USING btree (user_id, data_generation, end_request_id)` | `deload_period_end_request` |
| `deload_periods_pkey` | `CREATE UNIQUE INDEX deload_periods_pkey ON public.deload_periods USING btree (id)` | `deload_periods_pkey` |
| `deload_periods_user_id_data_generation_id_key` | `CREATE UNIQUE INDEX deload_periods_user_id_data_generation_id_key ON public.deload_periods USING btree (user_id, data_generation, id)` | `deload_periods_user_id_data_generation_id_key` |
| `deload_periods_user_id_data_generation_request_id_key` | `CREATE UNIQUE INDEX deload_periods_user_id_data_generation_request_id_key ON public.deload_periods USING btree (user_id, data_generation, request_id)` | `deload_periods_user_id_data_generation_request_id_key` |

| 트리거 | 정의 |
| --- | --- |
| `deload_method_initial` | `CREATE TRIGGER deload_method_initial BEFORE INSERT ON public.deload_periods FOR EACH ROW EXECUTE FUNCTION initialize_deload_method()` |
| `deload_period_end_guard` | `CREATE TRIGGER deload_period_end_guard BEFORE UPDATE ON public.deload_periods FOR EACH ROW EXECUTE FUNCTION guard_deload_period_end()` |
| `deload_period_origin_immutable` | `CREATE TRIGGER deload_period_origin_immutable BEFORE UPDATE ON public.deload_periods FOR EACH ROW EXECUTE FUNCTION guard_deload_period_origin()` |

### `deload_temporary_plans`

기간별 임시 운동 계획. 최초·현재 계획과 삭제·실행 가능 날짜를 구분한다.

근거 [V27](../../src/main/resources/db/migration/V27__create_deload_periods_and_temporary_plans.sql) · [V28](../../src/main/resources/db/migration/V28__enable_deload_sessions_and_plan_management.sql)

| 컬럼 | PostgreSQL 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | NO | — | PK | 행 식별자. |
| `user_id` | `uuid` | NO | — | FK | 소유 계정 ID. |
| `data_generation` | `bigint` | NO | — | FK | 소유 계정의 운동 데이터 세대. |
| `period_id` | `uuid` | NO | — | FK | 임시 계획이 속한 디로딩 기간 ID. |
| `position` | `integer` | NO | — | — | 계획 내 배치 순서. |
| `planned_date` | `date` | NO | — | — | 임시 계획의 예정일. |
| `version` | `bigint` | NO | `0` | — | 행 또는 이력의 버전. |
| `initial_plan` | `jsonb` | NO | — | — | 생성 시 보존한 최초 임시 계획 JSON. |
| `current_plan` | `jsonb` | NO | — | — | 편집으로 갱신된 임시 계획 JSON. |
| `deleted_at` | `timestamp with time zone` | YES | — | — | 논리 삭제 시각. |
| `live_date` | `date` | YES | STORED 생성식 `CASE WHEN (deleted_at IS NULL) THEN planned_date ELSE NULL::date END` | — | 삭제되지 않은 계획의 날짜를 노출하는 생성 컬럼. |

| 종류 | 제약조건 | 정의 |
| --- | --- | --- |
| PK | `deload_temporary_plans_pkey` | `PRIMARY KEY (id)` |
| FK | `deload_temporary_plans_user_id_data_generation_period_id_fkey` | `FOREIGN KEY (user_id, data_generation, period_id) REFERENCES deload_periods(user_id, data_generation, id)` · 삭제 `NO ACTION` |
| UNIQUE | `deload_live_date` | `UNIQUE (period_id, live_date) DEFERRABLE INITIALLY DEFERRED` |
| UNIQUE | `deload_temporary_plans_user_id_data_generation_period_id_id_key` | `UNIQUE (user_id, data_generation, period_id, id)` |
| CHECK | `deload_temporary_plans_current_plan_check` | `CHECK ((jsonb_typeof(current_plan) = 'object'::text))` |
| CHECK | `deload_temporary_plans_deleted_at_check` | `CHECK (((deleted_at IS NULL) OR isfinite(deleted_at)))` |
| CHECK | `deload_temporary_plans_initial_plan_check` | `CHECK ((jsonb_typeof(initial_plan) = 'object'::text))` |
| CHECK | `deload_temporary_plans_planned_date_check` | `CHECK (isfinite(planned_date))` |
| CHECK | `deload_temporary_plans_position_check` | `CHECK ((("position" >= 0) AND ("position" <= 9)))` |
| CHECK | `deload_temporary_plans_version_check` | `CHECK ((version >= 0))` |

| 인덱스 | 정의 | 지원 제약조건 |
| --- | --- | --- |
| `deload_live_date` | `CREATE UNIQUE INDEX deload_live_date ON public.deload_temporary_plans USING btree (period_id, live_date)` | `deload_live_date` |
| `deload_live_position` | `CREATE UNIQUE INDEX deload_live_position ON public.deload_temporary_plans USING btree (period_id, "position") WHERE (deleted_at IS NULL)` | — |
| `deload_temporary_plans_pkey` | `CREATE UNIQUE INDEX deload_temporary_plans_pkey ON public.deload_temporary_plans USING btree (id)` | `deload_temporary_plans_pkey` |
| `deload_temporary_plans_user_id_data_generation_period_id_id_key` | `CREATE UNIQUE INDEX deload_temporary_plans_user_id_data_generation_period_id_id_key ON public.deload_temporary_plans USING btree (user_id, data_generation, period_id, id)` | `deload_temporary_plans_user_id_data_generation_period_id_id_key` |

| 트리거 | 정의 |
| --- | --- |
| `deload_plan_origin_guard` | `CREATE TRIGGER deload_plan_origin_guard BEFORE INSERT OR UPDATE ON public.deload_temporary_plans FOR EACH ROW EXECUTE FUNCTION guard_deload_initial_plan()` |

## 7. Flyway 메타데이터

Flyway가 실행 이력을 관리한다.

[`flyway_schema_history`](#flyway_schema_history)

### `flyway_schema_history`

실행한 migration의 버전, 체크섬, 실행 시간과 성공 여부.

근거 Flyway가 migration 실행 시 관리하는 메타데이터.

| 컬럼 | PostgreSQL 자료형 | NULL | 기본값 / 생성식 | 키 | 역할 |
| --- | --- | --- | --- | --- | --- |
| `installed_rank` | `integer` | NO | — | PK | Flyway 설치 순서와 PK. |
| `version` | `character varying(50)` | YES | — | — | 행 또는 이력의 버전. |
| `description` | `character varying(200)` | NO | — | — | Flyway migration 설명. |
| `type` | `character varying(20)` | NO | — | — | Flyway migration 유형. |
| `script` | `character varying(1000)` | NO | — | — | 실행한 migration 스크립트 이름. |
| `checksum` | `integer` | YES | — | — | Flyway가 기록한 migration 체크섬. |
| `installed_by` | `character varying(100)` | NO | — | — | migration을 실행한 DB 사용자. |
| `installed_on` | `timestamp without time zone` | NO | `now()` | — | migration 설치 시각. |
| `execution_time` | `integer` | NO | — | — | migration 실행 시간(밀리초). |
| `success` | `boolean` | NO | — | — | 실행 성공 여부. |

| 종류 | 제약조건 | 정의 |
| --- | --- | --- |
| PK | `flyway_schema_history_pk` | `PRIMARY KEY (installed_rank)` |

| 인덱스 | 정의 | 지원 제약조건 |
| --- | --- | --- |
| `flyway_schema_history_pk` | `CREATE UNIQUE INDEX flyway_schema_history_pk ON public.flyway_schema_history USING btree (installed_rank)` | `flyway_schema_history_pk` |
| `flyway_schema_history_s_idx` | `CREATE INDEX flyway_schema_history_s_idx ON public.flyway_schema_history USING btree (success)` | — |

## 8. 뷰와 데이터 보존

### 계정 생성과 기존 계정 경계

`AccountProvisioningService`와 `AccountRepository`는 새 계정을 검증된 신원에 연결하고 같은 트랜잭션에서 계정별 휴식·알림 설정, G4 분석 초기 버전(ON, version 0/epoch 0), 비어 있는 활성 프리셋과 자동 순환 OFF 상태를 저장한다. V25와 V30의 DDL은 기존 계정을 일괄 채우지 않는다. 기존 분석 미설정 계정은 명시적 내부 `T_adopt`부터 이행할 수 있다. 기존 프리셋 상태가 비어 있으면 주간 설정 조회·수정 경로에서 `PRESET_STATE_MISSING`을 반환한다. [계정 프로비저닝](../../src/main/java/com/overload/overload_server/account/AccountRepository.java) · [G4 기존 계정 이행](../api/deload-analysis.md) · [주간 일정 API](../api/weekly-schedule.md)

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

## 9. Flyway 변경 이력

| 버전 | 누적 결과를 이해할 때 볼 변경 |
| --- | --- |
| V1~V8 | 사용자·인증 연결·Spring Session·이메일 OTP 및 재인증. V7~V8은 퇴역 인증 참조를 보존한다. |
| V9~V10 | V9의 범용 운동 명령·동기화 기반 중 `workout_sync_state`, `sync_operations`, `workout_change_batches`와 두 `intent_stamp` 컬럼은 V10에서 제거됐다. |
| V11~V15 | 루틴, 세션, 전체 스냅샷, 최초 종료 평가, 종료 기록 정정·복구. |
| V16~V18 | 표준 카탈로그와 운동 FK 교체, 관절 분류. `exercise_definitions` 테이블 자체는 남아 있다. |
| V19~V24 | 적용 일정·루틴 계획 이력, 최초 일정과 변경의 즉시 적용, 실제 유산소 측정·맨몸 부하·유산소 카탈로그·일별 판단. |
| V25~V29 | 분석 버전·epoch와 주간 확정, 디로딩 v1.7 기간·임시 계획·세션·기간 종료 및 분석 재개. |
| V30 | 편집 가능한 다중 프리셋과 활성·순환 상태. 기존 적용 이력·계획·수행 기록은 같은 구조에 유지된다. |
| V31 | 주간 일정 프리셋의 nullable 이름 컬럼과 비공백 제약. 기존 행과 적용 이력을 보존한다. |
| V32 | 고정 UUID의 표준 근육 40개, 표준 운동 상세·독립 검수, 운동별 PRIMARY 순서, ExerciseDB 원본 참조. |
| V33 | 표준 유산소 운동과 기록 설정 연결, 루틴과 세션의 유산소 표준 UUID 및 세션의 당시 측정 종류 보존. |
| V34 | ExerciseDB V1 원본, 분석 근거, 검수 초안을 공개 카탈로그와 분리해 보관하는 빈 대기 테이블. |
| V35 | `exercise_gif_access` 회원 UUID별 열람 허용 행과 부여 시각. `user_id`는 PK이며 `users.id` 삭제 시 허용 행만 함께 삭제한다. 신규·기존 회원에 허용 행을 생성하지 않는다. |
| V36 | 종료 중량 검토 봉인 JSON·final_review 구분·종목별 부분 유일성·종료 권고 불변 트리거. |
| V37 | 웨이트 구간 JSON·형태 제약·종료 후 측정 원본 불변 트리거. |

JPA는 카탈로그, 설정, 루틴과 주요 세션·수행의 17개 테이블을 매핑한다. 다섯 세션 하위 엔티티의 일부 필드는 `nullable=false` 표기 없이 DB의 `NOT NULL` 제약을 따른다. 계정·OTP, 주간 일정, 통계 조회와 디로딩 분석·기간 저장소는 JDBC를 사용한다. 복합 FK, 부분 인덱스와 트리거는 Flyway 정의에서 관리한다. Hibernate는 `ddl-auto=validate`이며 Spring Session의 자체 초기화는 비활성화되어 있다. [세션 하위 엔티티](../../src/main/java/com/overload/overload_server/workoutsession/WorkoutSnapshotEntities.java) · [런타임 설정](../../src/main/resources/application.yaml) · [마이그레이션 통합 테스트](../../src/test/java/com/overload/overload_server/database/PostgresMigrationTests.java) · [Flyway SQL 전체](../../src/main/resources/db/migration/)

이전 논리 모델과 카탈로그 도입안은 작성 시점의 설계 근거다. 최종 물리 구조는 위 테이블별 근거 migration을 따른다. [확정 도메인 모델](../tasks/task-006-integrated-design-v0.3.1.md) · [표준 운동 API](../api/standard-exercise-catalog.md)



### V38~V55 적용 이력

| 버전 | 변경 |
| --- | --- |
| `V38~V42` | 운동 입력 범위, 공식 Benchmark, 실제 유산소와 목표, 운동 시간·완료 체크포인트. |
| `V43~V46` | 검수 부위·카탈로그 분류·근육 가이드 및 대체 슬롯 근거. |
| `V47~V49` | 최근 수행·종료 기록의 조회 인덱스 및 조합별 메모와 writer. |
| `V50` | 세 휴식 컬럼을 네 반복 구간·계정 알림으로 교체. |
| `V51` | 세션의 로그인 기기 멤버십. |
| `V52` | 빈 exercise_definitions 제거. |
| `V53` | 계정별 영상 사용량. |
| `V54` | exercise_gif_access를 exercise_video_access로 이름 변경. |
| `V55` | initialize_workout_calendar(uuid,bigint) 제거. V24가 설치한 기존 데이터의 초기화는 당시 이력이다. 신규 계정은 현재 계정 프로비저닝 경로를 사용한다. |

| 후속 소스 버전 | 변경 |
| --- | --- |
| `V56~V57` | 실제 유산소 활동 시간 반올림과 정수 초 제약. |
| `V58` | 기존 계정의 휴식시간을 가변 구간 배열로 변환하고 V50 고정 휴식 컬럼 제거. |
| `V59` | 로그인 기기 멤버십에 NULL 허용 실행 환경 컬럼 추가. 이미 저장된 계정·기기·세션은 유지. |

현행 함수에는 봉인된 계획·평가·기록의 불변성 트리거와 `normalize_workout_record_name(text)`, 카탈로그 PRIMARY 검증, 디로딩 시간대·종료 계산이 포함된다. 함수의 본문과 연동 트리거는 [Flyway SQL](../../src/main/resources/db/migration/)에 정의한다.

## 일반 운동 UI/API 연결에 따른 스키마 확인 — 2026-11-13

아래는 당시 V35 코드 조사 기록이다. 현행 추가 컬럼·제약은 [V36·V37 저장 모델](#1차-개발의-저장-모델--v36v37)을 따른다.

Backend a56103e는 기존 V35 관계를 사용하며 신규 migration/컬럼/테이블을 만들지 않았다. standard_exercise는 운동 종류, manufacturer는 독립 장비 제조사다. routine_weight_placements.manufacturer_id/load_type과 performed_sets.manufacturer_id/load_type은 배치 및 완료 당시 장비를 보존한다. 표준 이름을 제조사/모델별로 복제하는 데이터 정책을 적용하지 않는다. [검토 시드30종 표준화](../engineering/standard-exercise-handoff.md#일반-운동-검수-후-표준화--2026-11-13)는 스키마 변경이나 전체 운영 데이터 전환을 뜻하지 않는다.

workout_sessions의 최초 completion_assessment 보존과 record_change_events의 수행 변경 전후 기록은 유지한다. progress-assessment와 weightReview는 저장 사실에서 읽기 계산하는 DTO이며 DB 열이 아니다. weightReview는 공식 benchmark 자격/승인 사건을 바꾸지 않는다. 기구 세팅 메모 서버 컬럼은 없고 PWA 마운트 메모리 초안만 보관한다. 개인/보존 DB·이미 적용된 Flyway·사용자 데이터를 이번 문서 단계에서 변경하지 않았다.

## 1차 개발의 저장 모델 — V36·V37

2026-11-16 Backend `732e0c3`의 migration·Entity·쓰기 경로를 대조했다. 이 절은 **소스의 목표 구조**이며 실제 DB의 신규 적용/검증을 수행한 보고가 아니다. 위 V31 카탈로그 수치를 V37 실측값으로 재사용하지 않는다.

| migration | 추가 데이터·DB 강제 범위 | 애플리케이션과의 분리 |
|---|---|---|
| [V36](../../src/main/resources/db/migration/V36__persist_finished_weight_review.sql) | workout_sessions.completion_weight_review_snapshot nullable jsonb, session_weight_approval_requests.final_review NOT NULL DEFAULT false | 최초 공식 평가와 별개로 FINISH 당시 권고를 봉인. 승인 대상·소유권·최신 version/값 검증은 WorkoutReviewService |
| V36 CHECK·부분 UNIQUE | 봉인 권고는 null 또는 FINISHED의 JSON object. final_review면 created_after_closure AND APPLIED. session_one_final_review_approval은 (session_id,session_exercise_id) WHERE final_review 유일 | 일반 PENDING 해결과 구별. 새 테이블/승인 원본 없이 기존 요청·progress_change_events 사용 |
| V36 트리거 | workout_review_immutable → preserve_finished_weight_review. OLD.status가 ACTIVE가 아니면 봉인 권고 변경 거부 | 기록 정정·후속 승인으로 과거 권고를 재작성하지 않음 |
| [V37](../../src/main/resources/db/migration/V37__persist_weight_activity_intervals.sql) | workout_sessions.weight_timing_snapshot nullable jsonb. workout_weight_timing_shape는 object/schemaVersion 1/complete boolean/intervals array의 형태를 검사 | 필수 JSON 키·시각 정렬·구간 상한·누적 원본 보호·FINISH 범위는 요청 parser와 서비스가 추가 강제 |
| V37 트리거 | workout_weight_timing_immutable → preserve_closed_weight_timing. OLD.status가 ACTIVE가 아니면 구간 변경 거부 | 실제 수행 정정은 activeMs 등을 허용하나 이 구간 원본은 바꾸지 않음 |

두 JSON 컬럼은 기존 데이터에 null이며 권고·시간을 소급 생성/백필하지 않는다. DB CHECK만으로 모든 JSON 내부 필수 필드나 업무 규칙이 보장되는 것은 아니다. [종료 승인 API](../api/workout-sessions.md#종료-후-중량-검토와-명시-승인--v36)와 [시간 계약](../api/workout-sessions.md#웨이트-시간-구간--v37)을 함께 읽는다. approved_weight는 여전히 루틴 배치별 현재 승인 원본이고 실제 세트 중량·권고·사용자 초안과 구별된다. 기록 정정은 승인 사건/루틴 version을 쓰지 않는다. 메모 서버 테이블/컬럼은 없다.


<a id="workout-reset-data"></a>

## V61 전체 운동 데이터 초기화

V61은 `user_workout_settings.rest_intervals`의 삽입 기본값을 변경하고, 디로딩 최초 분석 트리거가 새 운동 세대의 시각을 허용하도록 갱신한다. 기존 설정 행, 가입일과 Flyway 이력을 보존한다. [V61](../../src/main/resources/db/migration/V61__initialize_workout_generations.sql)

초기화는 현재 `users` 행의 배타적 잠금과 운동 쓰기의 공유·배타 잠금을 사용한다. 운동 데이터는 아래 순서로 해당 소유자와 세대의 행을 삭제한다. 세션 하위 행은 계정·세대로 제한한 `workout_sessions`에 조인한다.

| 순서 | 테이블과 관계 |
| --- | --- |
| 1 | `daily_training_assessments`, `workout_assessment_benchmarks`, `record_change_events`, `performed_sets`, `cardio_results`. 세션, 종목, 승인 요청 또는 일정의 참조를 먼저 제거한다. |
| 2 | `session_weight_approval_requests.expected_approval_event_id`만 NULL로 변경한 후 `progress_change_events`와 `session_weight_approval_requests`를 차례로 삭제한다. 요청의 self-FK는 같은 세대의 행을 한 문장으로 삭제한다. 이어 `session_exercises`, `workout_sessions`를 삭제한다. |
| 3 | `deload_weekly_assessments`, `deload_analysis_versions`, `deload_temporary_plans`, `deload_routines`, `deload_periods`. 주간 평가→epoch 및 분석→종료 기간 참조를 정리한다. 운동 세션의 임시 계획 참조는 앞 단계에서 제거된다. |
| 4 | `workout_calendar_control`, `weekly_schedule_versions`, `weekly_schedule_state`, `weekly_schedule_presets`, `routine_plan_history`, `routine_weight_placements`, `routine_cardio_placements`, `routines`. V60 가져오기 요청 정보는 루틴 행과 함께 삭제된다. |
| 5 | `exercise_combination_memos`, 연쇄 삭제되는 `exercise_combination_memo_writers`, `user_workout_settings`. |

같은 트랜잭션으로 `users.data_generation`을 증가시키고 `user_workout_settings`, `deload_analysis_versions`, `weekly_schedule_presets`, `weekly_schedule_state`를 새 세대에 생성한다. 다른 계정의 행과 아래 데이터를 보존한다.

- 계정·인증은 `users`의 나머지 컬럼, `auth_identities`, `user_reauthentication_emails`, `reauth_email_candidates`, `google_identity_change_versions`, `auth_device_sessions`, `spring_session`, `spring_session_attributes`에 남는다.
- OTP와 남용 방지는 `email_otp_challenges`, `email_otp_limits`, `email_otp_login_claims`, `email_otp_rate_limits`에 남는다.
- 공용 운동·분류·미디어는 `standard_exercise`, `exercise_alias`, `exercise_muscle`, `muscle`, `manufacturer`, `cardio_activity_catalog`, `exercise_source`, `exercise_db_v1_candidate`에 남는다. 계정의 시연 접근과 사용량은 `exercise_video_access`, `exercise_video_usage`에 남는다. `flyway_schema_history`도 보존한다.

회원 탈퇴는 같은 삭제 처리를 재사용하며 계정·로그인·계정의 시연 권한과 사용량도 정리한다. [SQL 삭제 순서](../../src/main/java/com/overload/overload_server/account/WorkoutDataDeletion.java) · [초기화 API](../api/workout-reset.md)

<a id="account-withdrawal-data"></a>

## V62 회원 탈퇴의 물리 삭제와 로그인 세대

1. `account_login_boundary`의 단일 행을 갱신하고 `users`의 기존 계정 행을 잠근다. 계정의 데이터 세대 및 현재 JDBC 세션에 저장된 대표 이메일 소유 증명을 검증한 뒤, 기존 24개 운동 테이블의 물리 삭제를 실행한다. V60 가져오기 메타데이터는 `routines`에 포함된다.
2. `email_otp_challenges`에서 `reauth_user_id`가 일치하는 챌린지와 현재 계정의 고유 EMAIL 로그인 신원에 해당하는 LOGIN 챌린지를 찾는다. 연결된 `email_otp_limits.active_challenge_id`를 비우고 `email_otp_login_claims`와 챌린지를 차례로 삭제한다. UUID 기반 REAUTH·CONTACT_ENROLL·CONTACT_CHANGE 제한과 요청·검증 주소 버킷도 삭제한다. 공용 주소·IP 기반 버킷은 기존 제한 기간을 적용한다. 다른 계정의 대표 이메일이 같은 경우 대표 이메일 문자열만으로 그 계정의 챌린지를 선택하지 않는다.
3. `reauth_email_candidates`, `google_identity_change_versions`, `auth_identities`는 사용자 삭제에 앞서 명시적으로 삭제한다. OTP를 먼저 제거해 연락처와 인증 신원 FK를 해소한다.
4. `spring_session.principal_name`이 사용자 UUID이거나 그 사용자의 기기 멤버십에 연결된 JDBC 세션을 삭제한다. `spring_session_attributes`와 `auth_device_sessions`가 FK로 연쇄 삭제된다.
5. `users` 삭제로 `user_reauthentication_emails`, `exercise_video_access`, `exercise_video_usage`와 남아 있는 해당 사용자 멤버십이 FK로 연쇄 삭제된다. 공용 카탈로그와 다른 계정 행은 유지된다. 계정의 운동 세대 증가 및 초기 운동 생성은 전체 초기화 경로에서 수행한다.

V62는 V61의 적용 이력을 보존한다. `account_login_boundary`는 PK `singleton=TRUE`와 음이 아닌 BIGINT `generation`으로 구성되며 초기값은 0이다. 사용자 UUID, 신원 및 탈퇴 시각을 저장하는 열은 없다. `email_otp_challenges.login_generation`과 `auth_identities.login_generation`은 기본값 0의 non-null BIGINT다. V61에서 이어지는 신원은 세대 0에 속한다. Google 익명 시작은 같은 세대를 기존 JDBC Pending에 저장한다.

현재 존재하는 인증 신원은 사용자 및 신원 행을 잠근 뒤 연결 세대가 시도 세대 이하인지 확인한다. 신원이 없으면 새 트랜잭션에서 공용 세대 행의 공유 잠금 아래 현재 소유권을 재확인하고, 여전히 미귀속이면 시도 세대가 현재 세대와 일치할 때 신규 가입한다. 신규 가입·신원 연결·LOGIN OTP 발급은 공용 세대를 공유 잠금으로 읽어 저장하고, 탈퇴는 그 행을 먼저 배타 갱신한다. 로그인과 신원 연결은 이 순서를 따라 트랜잭션 간 소유권이 바뀌어도 이전 요청을 통과시키지 않는다. 탈퇴 트랜잭션이 롤백되면 공용 세대도 보존된다. 로그인 세대는 DB 잠금으로 순서를 보장하므로 애플리케이션과 DB 시계의 차이 또는 같은 시각의 이벤트에 의존하지 않는다. 신규 가입과 연결 시 기록한 세대는 현존하는 신원에만 귀속된다. V62는 계정별 챌린지 조회와 LOGIN 수신 주소 조회에 부분 인덱스를 추가한다. [마이그레이션](../../src/main/resources/db/migration/V62__fence_pending_logins_on_account_withdrawal.sql) · [탈퇴 API](../api/account-withdrawal.md)

## V63 표준 운동의 부하 의미

V63은 기존 SETS_REPS를 RESISTANCE로 채우고 다른 기록 방식은 NULL로 유지한다. standard_exercise_load_semantics_check는 기록 방식과 부하 의미를 검증하며 standard_exercise_immutable_load_semantics 트리거는 같은 UUID의 부하 의미 변경을 거부한다. 배치·수행·승인 사건은 기존 표준 운동 참조로 이 값을 해석한다. ASSISTANCE의 STACK 제한은 루틴·가져오기·세션·임시 계획의 서버 쓰기 경계에서 검증한다. [V63](../../src/main/resources/db/migration/V63__add_exercise_load_semantics.sql)

## V64 계단 공통 유산소 기록 설정

기존 `cardio_activity_catalog`에 활성 행 하나를 추가한다. UUID는 `ca000000-0000-4000-8000-000000000009`, 분류는 WALKING, 이름은 계단, 기록 방식은 STAIRS다. 카탈로그 3판의 계단 오르기와 스텝밀은 각 표준 UUID에서 이 행을 공통 참조한다. 기존 테이블·제약·활동 8개는 유지한다. [V64](../../src/main/resources/db/migration/V64__add_stairs_cardio_activity.sql) · [원본](../engineering/standard-exercise-handoff.md#catalog-source-phase-1-03-a)

## V65 지정 로컬 테스트 이메일 출처

`user_reauthentication_emails.verification_source`의 CHECK에 `LOCAL_TEST`를 추가한다. 허용된 기존 전용 계정의 대표 테스트 연락처와 재인증 증명을 구분한다. 기존 저장 행과 연락처·챌린지의 참조 관계를 보존한다. [V65](../../src/main/resources/db/migration/V65__record_local_test_email_contact_source.sql) · [인증 계약](../engineering/reauthentication-email.md#지정-로컬-테스트-이메일-재인증)

## V66 제조사 분류와 계정 선택

`manufacturer.origin_region`은 nullable text이며 허용값은 `DOMESTIC`, `FOREIGN`이다. `user_manufacturer_preferences`는 `user_id` PK·계정 FK, 전체 선택 모드, 양수 버전을 저장한다. 행이 없으면 전체 선택이다. `user_selected_manufacturers`는 설정 계정·공용 제조사 FK와 복합 PK를 사용한다. 계정 삭제 시 두 설정 테이블의 행이 연쇄 삭제된다. 운동 초기화는 계정 선택을 유지한다. [V66](../../src/main/resources/db/migration/V66__add_manufacturer_preferences.sql)

## V67 제조사 영문명

`manufacturer.english_name`은 NULL 허용 text다. 값이 있는 경우 빈 문자열과 앞뒤 공백을 거절한다. 카탈로그 5판에서 제조사 원본 스키마 3의 `englishName`을 적용했고 6판도 같은 컬럼과 제약을 사용한다. [V67](../../src/main/resources/db/migration/V67__add_manufacturer_english_name.sql)

## V68 디로딩 권장 기간 안내

`deload_periods.completion_notice_request_id`는 NULL 허용 UUID다. 계정·세대에 속하는 기간 행에 안내를 처음 예약한 요청 ID를 저장한다. 기존 행은 NULL로 유지하며 기간 버전은 안내 예약으로 증가하지 않는다. [V68](../../src/main/resources/db/migration/V68__deload_completion_notice.sql)

## V69 디로딩 완료 당일 수동 복귀

`deload_periods.returned_to_general`은 기본값 false인 불리언이다. 직접 완료한 기간에 한해 false에서 true로 변경할 수 있다. 완료 시각과 날짜, 기간 버전 및 기존 종료 필드는 불변이다. 복원·초기화는 기존 기간 삭제 경로를 사용한다. [V69](../../src/main/resources/db/migration/V69__deload_manual_return.sql)

## V70 디로딩 자율 구성

`deload_periods`의 최초·현재 방식 제약에 `FREE/FREE`를 추가한다. 자율 구성에서 임시 계획의 최초 배정은 최대 종료일까지 허용하며, 공통 임시 계획 위치는 0~9를 지원한다. `deload_free_rest_days`는 복합 기본 키 `(period_id, rest_date)`로 명시적으로 지정한 휴식만 보존한다. 기간을 물리 삭제할 때 FK로 같이 삭제한다. 자율 구성 빈 날짜는 계획과 휴식 행이 모두 없다. [V70](../../src/main/resources/db/migration/V70__add_free_deload_scheduling.sql)

## 공개 체험 계정

공개 체험 계정은 기존 사용자·인증 신원·세션과 운동 세대를 재사용한다. 공개 계정 식별, 기기별 운동 권한 및 접근 제한은 애플리케이션 정책이다. [세션 보안](../engineering/security-session.md#로그인-기기와-원격-종료) · [운동 세대 복원](../engineering/local-postgresql.md#phase-1-09-c-공개-체험-계정)

## V71 디로딩 루틴과 날짜별 배정 분리

| 테이블 | 구조 |
|---|---|
| `deload_routines` | `id` PK, `(user_id,data_generation,id)` UNIQUE, 계정·세대 FK, `content` JSONB, `retained` BOOLEAN, `version`, `created_at`, `updated_at` |
| `deload_temporary_plans` | 기존 기간 소속·날짜·버전·초기/현재 계획을 유지한다. 계정·세대·`routine_id` FK를 추가한다. 루틴 정의 삭제는 `routine_id`만 비우며 과거 배정과 스냅샷을 보존한다. 1~10일에 배정할 수 있다. 날짜 변경은 기존 행의 논리 삭제와 새 배정으로 처리한다. |
| `workout_sessions` | 날짜 계획의 복합 FK와 봉인된 START 스냅샷 유지. |
| `deload_free_rest_days` | V71에서 제거. 배정 부재는 휴식이다. |

V71은 기존 데이터의 소급 이관을 수행하지 않는다. [마이그레이션](../../src/main/resources/db/migration/V71__separate_deload_routines_and_assignments.sql)

## V73 지연된 디로딩 취소의 운동 기록 보호

V73은 기존 `deload_stopped_through(deload_periods)` 함수에 TEST의 마감 후 무수행 취소를 반영한다. 기존 `closed_date`와 `updated_at`으로 종료된 날짜와 실제 접근이 다시 열린 시각을 구분한다. 테이블·컬럼·인덱스·표준 데이터 정의는 기존과 같다. [V73](../../src/main/resources/db/migration/V73__preserve_delayed_deload_cancellation_protection.sql)

## V74 계정별 디로딩 수치 설정

`deload_policies`는 계정·세대별 선택 정책 한 행을 저장한다. PK `(user_id,data_generation)`은 `users(id,data_generation)`에 연결되며 계정 삭제 시 CASCADE한다. `version`은 양의 BIGINT이며 분석 버전, 기간 버전과 독립이다. `target_weeks`는 4~12, `weight_percent`와 `cardio_speed_percent`는 50~95, `cardio_time_percent`는 25~75의 INTEGER다. 비율의 5%p 단위를 CHECK로 검증한다. 기존 계정의 데이터는 V74에서 갱신하지 않는다. 계정·세대 행이 없을 때 서버는 버전 0과 8주·85%·50%·85%를 반환한다. 세대 정리와 공개 체험 복원은 기존 `WorkoutDataDeletion` 경로에서 행을 제거한다. [V74](../../src/main/resources/db/migration/V74__add_deload_policies.sql) · [설정 API](../api/deload-analysis.md#put-apiv1deload-analysispolicy)

## V75 디로딩 교환과 시작 원본 보존

V75는 `guard_deload_initial_plan()`의 함수 정의만 갱신한다. 시작된 배정의 `deleted_at`을 처음 기록해 달력 슬롯을 비울 수 있다. 배정의 기존 ID·날짜·계획, 세션 외래 키와 이미 기록한 종료 표식은 보존한다. 시작 원본의 현재 목표 수정과 논리 종료의 되돌리기도 기존 트리거가 차단한다. 교환 트랜잭션에서 새 배정을 삽입하고 기간 버전을 갱신한다. Migration 자체는 데이터에 쓰지 않는다. [V75](../../src/main/resources/db/migration/V75__preserve_started_deload_origins_during_swaps.sql) · [디로딩 일정 API](../api/deload-periods.md#디로딩-루틴과-일정-관리--g5-2)

## V79 최초 가입 문서 기록과 평균 심박수 파기

`account_signup_documents`는 `user_id` PK 및 `users.id` 삭제 연쇄 FK로 최초 가입 계정마다 최대 한 행을 둔다. 이용약관 동의 버전과 시각, 개인정보 처리방침 고지 버전과 시각을 저장하며 두 시각은 `timestamptz`다. 기존 회원과 공개 DEMO에 대한 소급 입력은 없다. V79는 `cardio_results.average_bpm` 값과 운동 정정 이력의 해당 키를 제거한다. 평균값 컬럼과 다른 측정값은 유지하며 로컬·복원 경계도 별도로 적용한다. [V79 migration](../../src/main/resources/db/migration/V79__record_signup_documents_and_clear_average_bpm.sql) · [가입 API](../api/authentication.md)

## 관리자 MVP · V84/V85

- users: admin_role(USER·ADMIN·SUPER_ADMIN), suspended, admin_version. 기본 USER/ACTIVE, 예약 UUID 보호, 복원 잠금과 구별. 역할·정지 변경 시 recovery_auth_version과 기존 독립 AUTH 원장에 연결한다.
- auth_device_sessions: admin_scope로 관리자 직접 로그인 세션을 식별한다. 재인증 회전은 기존 멤버십의 범위를 유지한다.
- admin_activity: UUID 기반 관리자·대상·요청·시각·접속지·행위·결과·제한 사유와 허용 전후 값. 회원 물리 삭제 이후에도 최소 증적을 보존하도록 회원 FK를 두지 않는다.
- admin_invitation, admin_delete_receipt: 발송 접수 및 회원 삭제 결과 확인을 위한 요청 단위 기록.
- notices.ever_published: 실제 공개 이력 및 중단 후 삭제 보호.
- admin_demo_reset, admin_demo_worker: 별도 워커의 세대 기대값·요청 결과와 최근 활동 확인. 복원에서 이전 대기 요청을 STALE 처리한다.

[관리자 API](../api/admin.md)
