# Overload ERD

관계도 본체의 읽기 전용 대조는 2026-12-02 공통 4175의 PostgreSQL 18.6·Flyway V55에서 수행했다. 이후 V62 로그인 보호와 V87 단일 이메일 관계는 아래 추가 관계에 기록한다. 현행 소스는 [V88 계정별 가이드](schema.md#user_guide_states)가 기준이며 전체 그림은 과거 V55 카탈로그와 후속 관계를 함께 읽는다. V87까지의 컬럼·제약과 실제 적용 이력은 [V87 실제 카탈로그](catalog-v87.md)와 DB 설계서에서 확인한다. 컬럼·제약 이름·인덱스와 최신 변경 이력은 [DB 설계서](schema.md)를 사용한다. 과거 적용·복원 기록은 해당 시점을 기준으로 읽는다.

- 상세 관계도의 선은 PostgreSQL FK이며, 관계 이름은 자식의 FK 컬럼 순서다. 상위 개요는 이 중 대표 관계를 표시한다.
- 부모 쪽 `||`는 자식 행의 참조가 필수이고 `|o`는 일부 FK 컬럼이 NULL일 수 있음을 뜻한다. 자식 쪽 `o|`는 FK가 자식의 PK 또는 UNIQUE 조합을 포함해 부모당 최대 한 행이라는 뜻이며, `o{`는 최대 여러 행을 뜻한다. 부분 인덱스나 특정 상태로 제한된 유일성은 [설계서](schema.md)에서 확인한다.
- 실선은 자식 PK에 FK 전체가 포함된 식별 관계다. 점선은 그 외의 물리 FK다. `PK`/`FK`/`UK`는 키 구성 컬럼 표시이며 단일 컬럼의 `UK`만 별도 표기했다.
- FK의 삭제 기본 동작은 `NO ACTION`이다. 계정·인증, 로그인 세션 및 시연 영상 허용 행의 `CASCADE`는 해당 관계에 표시했다.

## 전체 관계 개요

```mermaid
erDiagram
    direction LR
    users ||..o{ auth_identities : "인증 식별자"
    users ||--o| user_guide_states : "가이드 종료와 안내 권한"
    users ||..o| user_workout_settings : "휴식 설정"
    users ||--o| exercise_video_access : "PLUS 시연 영상 허용 (CASCADE)"
    users ||--o| exercise_video_usage : "일·월 호출 시도 (CASCADE)"
    users ||..o{ auth_device_sessions : "로그인 기기 (CASCADE)"
    spring_session ||..o| auth_device_sessions : "세션 멤버십 (CASCADE)"
    users ||..o{ exercise_combination_memos : "조합별 메모"
    exercise_combination_memos ||--o{ exercise_combination_memo_writers : "writer revision (CASCADE)"
    spring_session ||--o{ spring_session_attributes : "세션 속성 (CASCADE)"
    standard_exercise ||--o{ exercise_muscle : "운동별 근육"
    standard_exercise ||..o{ exercise_source : "ExerciseDB 원본"
    cardio_activity_catalog |o..o{ standard_exercise : "유산소 기록 설정"
    muscle ||--o{ exercise_muscle : "근육별 운동"
    users ||..o{ routines : "계정의 루틴"
    standard_exercise ||..o{ routine_weight_placements : "표준 운동"
    routines ||..o{ routine_weight_placements : "근력 배치"
    routines ||..o{ routine_cardio_placements : "유산소 배치"
    routines ||..o{ routine_plan_history : "계획 버전"
    users ||--o{ weekly_schedule_presets : "편집 프리셋"
    weekly_schedule_presets ||..o| weekly_schedule_state : "활성 프리셋"
    users ||--o{ weekly_schedule_versions : "적용 이력"
    weekly_schedule_versions |o..o{ workout_sessions : "시작 일정"
    routines |o..o{ workout_sessions : "원본 루틴"
    workout_sessions |o..o{ daily_training_assessments : "예정일 최초 시작"
    workout_sessions ||..o{ session_exercises : "세션 운동"
    session_exercises ||..o{ performed_sets : "근력 세트"
    session_exercises ||..o{ cardio_results : "유산소 수행"
    workout_sessions ||..o{ record_change_events : "정정 감사"
    workout_sessions ||..o{ workout_assessment_benchmarks : "종료 공식 근거"
    routine_weight_placements ||..o{ progress_change_events : "공식 승인 성장"
    users ||..o{ deload_periods : "디로딩 기간"
    users ||..o{ deload_routines : "디로딩 루틴 정의"
    deload_routines |o..o{ deload_temporary_plans : "날짜 배정의 루틴"
    deload_periods ||..o{ deload_temporary_plans : "날짜별 배정 스냅샷"
    deload_temporary_plans |o..o{ workout_sessions : "디로딩 세션"
    users ||--o{ deload_analysis_versions : "분석 설정 이력"
    deload_periods |o..o| deload_analysis_versions : "완료 후 분석 재개"
    deload_analysis_versions ||--o{ deload_weekly_assessments : "epoch별 주간 판단"
```

## 기능별 상세 관계도

### 1. 계정·인증·휴식 설정

V88은 계정당 선택적인 가이드 상태 한 행을 추가한다. 탈퇴로 사용자 행을 삭제하면 CASCADE로 삭제된다. 운동 세대와의 관계는 없다.

V87은 users의 생성 열 required_provider와 지연 FK로 이메일 1개를 강제한다. Google은 최대 1개이며 가입 보류는 익명 세션에 종속된다.

예약 developer·demo UUID는 TEST로 판정한다. 다른 계정에 `exercise_video_access` 행이 있으면 PLUS, 없으면 FREE다. V73은 디로딩 날짜 보호 함수만 변경한다.

V72의 EMAIL 인증 식별자는 기존 유일 키의 `subject`에 검색 HMAC, `email_ciphertext`에 암호문을
저장한다. 연락처와 후보에는 검색값·암호문·표시 마스크를 둔다. OTP에는 수신 주소의 HMAC으로
파생한 제한 키만 두고 수신 주소를 보존하지 않는다. `email_key_configuration`의 키 확인 암호문은
단일 행이며 다른 테이블에 FK가 없다. [스키마](schema.md#email_key_configuration)

```mermaid
erDiagram
    direction TB
    users {
        uuid id PK
    }
    auth_identities {
        uuid id PK
        uuid user_id FK
    }
    google_signup_attempts {
        uuid id PK
        uuid owner_id FK
        string session_primary_id UK, FK
    }
    google_identity_change_versions {
        uuid user_id PK, FK
    }
    user_guide_states {
        uuid user_id PK, FK
        varchar home_state
        varchar routine_state
        varchar workout_state
        varchar records_state
        boolean replay_hint_claimed
    }
    user_workout_settings {
        uuid user_id PK, FK
        bigint data_generation FK
        jsonb rest_intervals
        bigint version
    }
    users ||..|{ auth_identities : "user_id / provider"
    users |o..o{ google_signup_attempts : "owner_id (CASCADE)"
    spring_session ||..o| google_signup_attempts : "session_primary_id (CASCADE)"
    users ||--o| google_identity_change_versions : "user_id"
    users ||--o| user_guide_states : "user_id (CASCADE)"
    users ||..o| user_workout_settings : "user_id, data_generation"
```

### 2. OTP·로그인 세션

한도 행과 활성 챌린지의 상호 참조, 재인증 연락처·식별자의 소유자 범위를 표시한다. Spring Session 속성은 세션 물리 삭제 시 연쇄 삭제된다.

```mermaid
erDiagram
    direction TB
    email_otp_limits {
        character(64) email_key PK, FK
        text purpose PK, FK
        uuid active_challenge_id FK
    }
    email_otp_challenges {
        uuid id PK
        character(64) email_key FK
        text purpose FK
        uuid reauth_user_id FK
        uuid reauth_identity_id FK
        uuid reauth_contact_id FK
    }
    email_otp_login_claims {
        character(64) binding_hash PK
        uuid challenge_id FK, UK
    }
    email_otp_rate_limits {
        character(64) bucket_key PK
        text purpose PK
    }
    spring_session {
        character(36) primary_id PK
    }
    spring_session_attributes {
        character(36) session_primary_id PK, FK
        varchar(200) attribute_name PK
    }
    email_otp_limits ||..o{ email_otp_challenges : "email_key, purpose"
    auth_identities |o..o{ email_otp_challenges : "reauth_user_id, reauth_contact_id"
    auth_identities |o..o{ email_otp_challenges : "reauth_user_id, reauth_identity_id"
    users |o..o{ email_otp_challenges : "reauth_user_id"
    email_otp_challenges |o..o| email_otp_limits : "email_key, purpose, active_challenge_id"
    email_otp_challenges ||..o| email_otp_login_claims : "challenge_id"
    spring_session ||--o{ spring_session_attributes : "session_primary_id (CASCADE)"
```

### 3. 운동 카탈로그·루틴

`exercise_muscle`은 표준 운동과 근육의 N:M 연결이며 역할과 PRIMARY 순서를 저장한다. `exercise_source`는 하나의 표준 운동에 여러 ExerciseDB 원본을 연결한다. V34의 `exercise_db_v1_candidate`는 연결 전부터 원본 ID로 독립 보관하는 내부 대기 테이블이다. 연결 이후에는 `EXERCISEDB_V1`과 원본 ID로 기존 출처와 조회 시 결합한다. V52는 비어 있던 `exercise_definitions`를 제거했다. 루틴·세션의 표준 운동 참조는 `standard_exercise`를 사용한다.

```mermaid
erDiagram
    direction TB
    standard_exercise {
        uuid id PK
        uuid cardio_activity_id FK
        text load_semantics "V63, UUID별 불변"
    }
    exercise_alias {
        uuid standard_exercise_id PK, FK
        text normalized_alias PK
    }
    muscle {
        uuid id PK
    }
    exercise_muscle {
        uuid standard_exercise_id PK, FK
        uuid muscle_id PK, FK
        text role
        integer primary_order
    }
    exercise_db_v1_candidate {
        text source_exercise_id PK
        text source_file_sha256
        integer source_position
        jsonb original
        jsonb findings
        jsonb review_draft
        bigint draft_version
    }
    manufacturer {
        uuid id PK
    }
    cardio_activity_catalog {
        uuid id PK
    }
    routines {
        uuid id PK
        uuid user_id FK
        bigint data_generation FK
    }
    routine_weight_placements {
        uuid id PK
        uuid user_id FK
        bigint data_generation FK
        uuid routine_id FK
        uuid standard_exercise_id FK
        uuid manufacturer_id FK
    }
    routine_cardio_placements {
        uuid id PK
        uuid user_id FK
        bigint data_generation FK
        uuid routine_id FK
        uuid activity_id FK
        uuid standard_exercise_id FK
    }
    routine_plan_history {
        uuid user_id FK
        bigint data_generation FK
        uuid routine_id PK, FK
        bigint routine_version PK
    }
    exercise_source {
        text source_system PK
        text source_exercise_id PK
        uuid standard_exercise_id FK
    }
    standard_exercise ||..o{ exercise_source : "standard_exercise_id"
    standard_exercise ||--o{ exercise_alias : "standard_exercise_id"
    muscle ||--o{ exercise_muscle : "muscle_id"
    standard_exercise ||--o{ exercise_muscle : "standard_exercise_id"
    cardio_activity_catalog |o..o{ standard_exercise : "cardio_activity_id"
    cardio_activity_catalog |o..o{ routine_cardio_placements : "activity_id"
    standard_exercise |o..o{ routine_cardio_placements : "standard_exercise_id"
    routines ||..o{ routine_cardio_placements : "user_id, data_generation, routine_id"
    routines ||..o{ routine_plan_history : "user_id, data_generation, routine_id"
    manufacturer |o..o{ routine_weight_placements : "manufacturer_id"
    routines ||..o{ routine_weight_placements : "user_id, data_generation, routine_id"
    standard_exercise ||..o{ routine_weight_placements : "standard_exercise_id"
    users ||..o{ routines : "user_id, data_generation"
```

### 4. 주간 프리셋·일정·일별 판단

활성 프리셋 FK는 같은 사용자·세대의 프리셋을 가리킨다. 적용 이력과 프리셋은 물리 FK로 연결되지 않는다. 일별 최초 START·MISS는 아래의 개별 FK로 보존한다.

```mermaid
erDiagram
    direction TB
    weekly_schedule_presets {
        uuid user_id PK, FK
        bigint data_generation PK, FK
        uuid id PK
        varchar(100) name "nullable"
    }
    weekly_schedule_state {
        uuid user_id PK, FK
        bigint data_generation PK, FK
        uuid active_preset_id FK
    }
    weekly_schedule_versions {
        uuid user_id PK, FK
        bigint data_generation PK, FK
        bigint version PK
    }
    workout_calendar_control {
        uuid user_id PK, FK
        bigint data_generation PK, FK
        bigint baseline_version FK
    }
    daily_training_assessments {
        uuid user_id PK, FK
        bigint data_generation PK, FK
        date workout_date PK
        uuid first_session_id FK
        bigint missed_schedule_version FK
        uuid missed_routine_id FK
    }
    workout_sessions |o..o{ daily_training_assessments : "user_id, data_generation, first_session_id"
    users ||--o{ daily_training_assessments : "user_id, data_generation"
    weekly_schedule_versions |o..o{ daily_training_assessments : "user_id, data_generation, missed_schedule_version"
    routines |o..o{ daily_training_assessments : "user_id, data_generation, missed_routine_id"
    users ||--o{ weekly_schedule_presets : "user_id, data_generation"
    weekly_schedule_presets ||..o| weekly_schedule_state : "user_id, data_generation, active_preset_id"
    users ||--o{ weekly_schedule_versions : "user_id, data_generation"
    weekly_schedule_versions ||..o| workout_calendar_control : "user_id, data_generation, baseline_version"
    users ||--o| workout_calendar_control : "user_id, data_generation"
```

### 5. 운동 세션·수행·정정·성장

세션 종류와 소속을 복합 FK로 제한한다. 디로딩 기간 ID는 임시 계획을 향한 복합 FK의 일부다. 정정 대상 레코드 ID와 계획 JSON 내부 키는 하단 논리 관계를 참고한다.

```mermaid
erDiagram
    direction TB
    workout_sessions {
        uuid id PK
        uuid user_id FK
        bigint data_generation FK
        uuid source_routine_id FK
        bigint schedule_version_at_start FK
        uuid deload_period_id FK
        uuid deload_plan_id FK
        jsonb completion_weight_review_snapshot
        jsonb weight_timing_snapshot
    }
    session_exercises {
        uuid id PK
        uuid session_id FK
        uuid user_id FK
        bigint data_generation FK
        uuid standard_exercise_id FK
        uuid replaces_initial_exercise_id FK
    }
    performed_sets {
        uuid id PK
        uuid session_id FK
        uuid session_exercise_id FK
        text kind FK
        uuid approval_request_id FK
        uuid manufacturer_id FK
    }
    cardio_results {
        uuid id PK
        uuid session_id FK
        uuid session_activity_id FK
        text kind FK
    }
    session_weight_approval_requests {
        uuid id PK
        uuid session_id FK
        uuid session_exercise_id FK
        text kind FK
        uuid previous_request_id FK
        uuid resolved_by_request_id FK
        uuid expected_approval_event_id FK
        boolean final_review
    }
    progress_change_events {
        uuid id PK
        uuid user_id FK
        bigint data_generation FK
        uuid routine_id FK
        uuid placement_id FK
        uuid session_id FK
        uuid session_exercise_id FK
        uuid approval_request_id FK, UK
    }
    record_change_events {
        uuid id PK
        uuid session_id FK
    }
    session_exercises ||..o{ cardio_results : "session_id, session_activity_id, kind"
    manufacturer |o..o{ performed_sets : "manufacturer_id"
    session_weight_approval_requests |o..o{ performed_sets : "session_id, session_exercise_id, approval_request_id"
    session_exercises ||..o{ performed_sets : "session_id, session_exercise_id, kind"
    session_weight_approval_requests |o..o| progress_change_events : "session_id, session_exercise_id, approval_request_id"
    routine_weight_placements ||..o{ progress_change_events : "user_id, data_generation, routine_id, placement_id"
    workout_sessions ||..o{ record_change_events : "session_id"
    standard_exercise |o..o{ session_exercises : "standard_exercise_id"
    cardio_activity_catalog |o..o{ session_exercises : "cardio_activity_id"
    workout_sessions ||..o{ session_exercises : "user_id, data_generation, session_id"
    session_weight_approval_requests |o..o{ session_weight_approval_requests : "session_id, session_exercise_id, previous_request_id"
    session_weight_approval_requests |o..o{ session_weight_approval_requests : "session_id, session_exercise_id, resolved_by_request_id"
    session_exercises ||..o{ session_weight_approval_requests : "session_id, session_exercise_id, kind"
    session_exercises |o..o{ session_exercises : "session_id, replaces_initial_exercise_id, kind"
    progress_change_events |o..o{ session_weight_approval_requests : "expected_approval_event_id"
    deload_temporary_plans |o..o{ workout_sessions : "user_id, data_generation, deload_period_id, deload_plan_id"
    users ||..o{ workout_sessions : "user_id, data_generation"
    routines |o..o{ workout_sessions : "user_id, data_generation, source_routine_id"
    weekly_schedule_versions |o..o{ workout_sessions : "user_id, data_generation, schedule_version_at_start"
```

### 6. 디로딩 분석·기간·임시 계획

분석 버전의 자기 참조가 epoch의 시작 버전을 보장한다. 완료한 기간은 분석 재개 버전에 연결된다. 세션의 임시 계획 참조는 운동 세션 관계도에 표시했다. V74 수치 설정은 계정·운동 세대당 최대 한 행으로, 분석 버전 및 기간과 독립이다.

```mermaid
erDiagram
    direction TB
    deload_policies {
        uuid user_id PK, FK
        bigint data_generation PK, FK
        bigint version
        integer target_weeks
        integer weight_percent
        integer cardio_time_percent
        integer cardio_speed_percent
    }
    deload_analysis_versions {
        uuid user_id PK, FK
        bigint data_generation PK, FK
        bigint version PK
        bigint epoch FK
        uuid completed_period_id FK, UK
    }
    deload_weekly_assessments {
        uuid user_id PK, FK
        bigint data_generation PK, FK
        bigint epoch PK, FK
        date week_start PK
    }
    deload_periods {
        uuid id PK
        uuid user_id FK
        bigint data_generation FK
    }
    deload_temporary_plans {
        uuid id PK
        uuid user_id FK
        bigint data_generation FK
        uuid period_id FK
    }
    deload_periods |o..o| deload_analysis_versions : "user_id, data_generation, completed_period_id"
    deload_analysis_versions ||..o{ deload_analysis_versions : "user_id, data_generation, epoch"
    users ||--o{ deload_analysis_versions : "user_id, data_generation"
    users ||--o| deload_policies : "user_id, data_generation"
    users ||..o{ deload_periods : "user_id, data_generation"
    deload_periods ||..o{ deload_temporary_plans : "user_id, data_generation, period_id"
    deload_analysis_versions ||--o{ deload_weekly_assessments : "user_id, data_generation, epoch"
```

### 7. Flyway 메타데이터

애플리케이션 테이블에 대한 FK가 없는 Flyway 실행 이력이다.

```mermaid
erDiagram
    direction TB
    flyway_schema_history {
        integer installed_rank PK
    }
```

### 8. V39·V49·V51·V53/V54 추가 관계

```mermaid
erDiagram
    users ||..o{ auth_device_sessions : "user_id (CASCADE)"
    spring_session ||..o| auth_device_sessions : "spring_session_primary_id (UNIQUE, CASCADE)"
    users ||--o| exercise_video_access : "user_id (CASCADE)"
    users ||--o| exercise_video_usage : "user_id (CASCADE)"
    users ||..o{ exercise_combination_memos : "user_id, data_generation"
    standard_exercise ||..o{ exercise_combination_memos : "exercise_id"
    manufacturer |o..o{ exercise_combination_memos : "manufacturer_id"
    exercise_combination_memos ||--o{ exercise_combination_memo_writers : "memo_id (CASCADE)"
    workout_sessions ||..o{ workout_assessment_benchmarks : "user_id, data_generation, session_id"
    session_exercises ||..o| workout_assessment_benchmarks : "session_id, session_exercise_id, kind"
```

V58은 가변 휴식 구간을 `user_workout_settings.rest_intervals`에 순서가 있는 배열로 저장한다. 계정 알림과 버전은 같은 행에 있다. V55는 V24 초기화 함수를 제거하며 일정·일별 판단의 저장 관계는 유지한다. [운동 설정 스키마](schema.md#user_workout_settings) · [V38~V55 이력](schema.md#v38v55-적용-이력)

### 9. V62 회원 탈퇴와 로그인 경계

익명 Google Pending과 `email_otp_challenges.login_generation`은 시작 세대를 저장한다. 기존 신원 로그인에서는 `auth_identities.login_generation`과, 새 가입에서는 `account_login_boundary.generation`과 비교한다. 단일 세대 행에는 계정 FK가 없다. JDBC 세션의 UUID principal은 논리 관계다. 물리 삭제는 사용자의 기기 멤버십 FK와 principal 양쪽으로 세션을 찾고, OTP 제한↔챌린지 참조를 먼저 정리한다. [삭제 순서와 FK](schema.md#account-withdrawal-data)

## 논리 관계와 뷰

| 저장 위치 | 연결 대상 | 연결 근거 |
| --- | --- | --- |
| `weekly_schedule_presets.assignments`, `weekly_schedule_versions.assignments` | `routines` | 요일→루틴 UUID를 JSON에 저장한다. 프리셋 쓰기에서 현재 계정·세대의 루틴을 확인한다. 적용 이력에는 프리셋 ID FK가 없다. |
| `deload_periods.source_snapshot` | 프리셋 및 원본 루틴 계획 | 시작 때 복사한 근거로 읽는다. 저장된 원본 프리셋 ID에 FK를 걸지 않는다. |
| `daily_training_assessments.missed_plan_version` | `routine_plan_history` | 계정·세대·루틴·버전으로 과거 계획을 조회한다. 일정 및 루틴 FK는 물리적이지만 계획 버전 조합을 강제하는 FK는 없다. |
| 루틴 계획 이력, 세션의 최초·적용·평가 계획, 디로딩 임시 계획 JSON | 배치·운동·목표·수행 근거 | 스냅샷 내부의 식별자와 당시 값은 API와 서버가 검증·보존한다. JSON 내부 필드에는 FK가 없다. |
| `record_change_events.record_kind` / `record_id` | `performed_sets` 또는 `cardio_results` | 종류에 따라 해석되는 UUID다. 감사 행의 세션 FK만 존재한다. |
| `spring_session.principal_name` | 로그인 계정 | Spring Session의 검색 키이며 계정 FK는 없다. |
| `email_otp_challenges.retired_reauth_identity_id`, `reauth_email_candidates.retired_google_identity_id` | 퇴역 인증 식별자의 과거 UUID | 교체 후에도 참조 근거를 보존하는 값이다. 활성 식별자의 복합 FK와 구분한다. |
| `deload_analysis_contexts` | `deload_analysis_versions`, `deload_periods` | V29 조회 뷰다. 분석 버전의 epoch 시작 행을 찾아 그 행이 연결한 완료 기간에서 재개일을 읽는다. |

주간 통계와 승인 중량 성장 응답은 당시 일정, 최초 계획, 종료·수행 기록과 승인 사건을 읽어 계산한다. 영속화하는 일별 판단과 디로딩 주간 분석은 각 기능의 입력·판단 근거다. [통계와 디로딩 보존 규칙](schema.md#통계와-디로딩)

## 일반 운동 연결 후 관계 확인 — 2026-11-13

당시 V35 ERD는 일반 운동 코드 a56103e와 일치했다. 이후 `732e0c3` 당시의 V36·V37은 위 기존 엔티티에 JSON 2개·boolean 1개를 추가하며 새 FK/테이블은 없다. [저장 모델·불변 제약](schema.md#1차-개발의-저장-모델--v36v37)을 따른다. 표준 운동과 독립 manufacturer를 루틴 배치/수행 장비가 참조하며 제조사별 표준 운동 복제를 요구하지 않는다. assessment의 weightReview와 ACTIVE progress-assessment는 읽기 계산 결과라 관계/테이블을 추가하지 않는다. 메모 서버 저장·장비 모델 테이블도 구현하지 않았다. [스키마 확인](schema.md#일반-운동-uiapi-연결에-따른-스키마-확인--2026-11-13) · [API](../api/workout-sessions.md)

V71에서 `deload_routines`는 계정·운동 세대 소속이며 `retained`를 저장한다. 날짜별 배정과 세션의 ID는 유지하고, 루틴 정의를 삭제하면 배정의 선택적 `routine_id`만 비운다. 별도의 휴식 행은 사용하지 않는다.

## 관리자 데이터 관계 · V84/V85

관리자 역할 및 상태는 users에 속하고, auth_device_sessions.admin_scope는 현재 인증 경로를 나타낸다. admin_activity, admin_delete_receipt, admin_invitation, admin_demo_reset은 운영 증적에 필요한 UUID를 보존하며 사용자 계정 삭제에 따라 증적이 연쇄 삭제되지 않는다. 기존 exercise_video_access는 PLUS를 판정하고, notices와 account_notice_reads는 기존 관계 및 revision을 유지한다. [스키마](schema.md)
