# 계정 프로비저닝·운영 초기값 (Task 007-1B)

V87에서 확정된 회원 생성은 검증된 이메일 OTP의 `AccountProvisioningService.provisionForLogin` 및 검증된 Google·이메일의 `joinGoogle`을 호출하는 기존 인증 흐름이다. `provision(VerifiedIdentity, nickname)`은 서버 내부 프로비저닝 경로다. 최초 일반 회원에게는 UUID·세대 0, 선택적 닉네임(null 가능), 가입 문서 확인 기록, 기본 휴식/알림, 분석 초기 ON 및 0주, 빈 활성 주간 프리셋 1개(자동 순환 OFF)를 마련한다. 루틴·운동 기록은 사용자 작성 전 비어 있고 제조사 선택 행이 없으면 전체 사용 기본값이다. 현행 가입 절차는 온보딩 상태를 저장하지 않는다. [03-C-08-R01 스팟라이트 저장 설계](../plans/spotlight-guide-state.md#model)은 가입 후 최초 종료 시 별도 계정 행을 마련하는 미구현 설계다. [인증 API](../api/authentication.md) · [스키마](../database/schema.md)
이메일 OTP 접점은 [007-1C-2](email-otp.md), Google OIDC 검증 접점은 [007-1C-3A](google-oidc.md)에 구현했다.
실제 Google 브라우저 로그인은 도입 당시 확인했습니다. 현행 Frontend 연동은 [PWA 인증](../../../overload-pwa/docs/engineering/authentication.md), 최신 환경 검증은 [테스트 환경](test-environment.md)을 적용합니다.
공개 계정 생성 HTTP API, 테스트용 HTTP 우회 경로, 앱 시작 시 임의 계정/seed 생성은 없다.
007-1C-3B-1의 [인증 수단 조회·이메일 재인증](email-reauthentication.md)은 소유 identity 조회만 사용하며
프로비저닝/seed를 호출하거나 계정·신원을 연결·병합·이동·삭제하지 않는다.
007-1C-1의 보안·세션 기반과 검증 후 내부 호출 접점은 [보안·세션 문서](security-session.md)를 따른다.

V88의 [계정 가이드](../api/guide-states.md)는 회원 생성·재로그인·시드 과정에 참여하지 않는다. 가입 시 0행, 유효한 첫 종료에서만 1행을 생성한다. 운동 데이터와 계정 등급이 달라져도 보존하며 탈퇴 시 함께 삭제한다.

## 신원 입력 계약

`VerifiedIdentity`는 요청 DTO나 인증 증명이 아니다. 007-1C의 신뢰할 수 있는 검증 코드가
검증을 마친 결과만 생성·전달해야 한다. 생성자의 형식 검사만으로 로그인 성공을 판단하지 않는다.

| 제공자 | issuer / subject |
|---|---|
| google | 검증된 `iss`의 `accounts.google.com` / `https://accounts.google.com`을 `https://accounts.google.com`으로 통일. 검증된 `sub`는 대소문자 포함 그대로 유지 |
| email | 고정 issuer `overload:email`. 검증 주소의 도메인만 Locale.ROOT 소문자화, 로컬 부분의 대소문자·점·플러스 태그는 보존 |

신원은 `(provider, issuer, subject)` 전체로 식별한다. Google 식별자 대신 이메일을 쓰거나
주소 일치를 이유로 계정을 연결/병합하지 않는다. 이메일의 앞뒤 공백을 조용히 제거하거나
Gmail 점·플러스 별칭을 합치지 않는다. 입력은 비어 있거나 공백·제어문자를 포함할 수 없다.
V72의 EMAIL `subject`는 정규화 주소의 검색 HMAC이다. 별도 암호문은 운영 키 교체 시 검색값을
재생성하는 데 사용한다. 기존 유일 제약으로 동시 가입과 연결 충돌을 막는다. [스키마](../database/schema.md#auth_identities)
이메일 형식 검사는 내부 계약의 최소 모양 검사이며, 완전한 주소 검증/OTP 구현이 아니다.
007-1C는 같은 주소 처리 규칙을 OTP 발급·검증·신원 조회에 일관되게 적용해야 한다.
IDN·국제화 주소 등 미구현 전달/검증 규칙을 이 단계에서 지원한다고 간주하지 않는다.
신원 객체의 `toString()`은 실제 subject를 노출하지 않는다.

## 원자성·동시성

V87부터 EMAIL이 없는 사용자 커밋은 불가능하다. [Google 신규 가입](google-oidc.md)은 joinGoogle에서 검증된 이메일과 Google, 문서 동의·고지와 기본 운동 설정을 같은 트랜잭션에 생성한다. 기존 회원이면 확인한 소유자에게만 Google을 추가한다. 아래 단일 신원 생성 절차는 EMAIL 가입 기준이다.

1. 새로운 READ COMMITTED 트랜잭션에서 신원으로 계정을 찾는다. 재진입 시 사용자 행을
   `FOR UPDATE`로 잠그고 현재 UUID·세대·닉네임을 반환한다. 기존 종목/설정/닉네임을 덮어쓰지 않는다.
2. 신원이 없으면 서버 UUID로 users와 auth_identity를 삽입한다.
3. `auth_identities_credential_unique`를 지정한 `ON CONFLICT DO NOTHING`으로 동일 신원의
   동시 생성 경쟁을 처리한다. 다른 PK/FK/CHECK 오류를 성공으로 바꾸지 않는다.
4. 신원 삽입 성공 시 휴식·알림 기본 설정, G4 분석 초기값, [V30 빈 활성 프리셋과 순환 OFF 상태](../api/weekly-schedule.md#v30-프리셋-저장-기반과-신규-계정-초기화)를 같은 트랜잭션에서 삽입하고 커밋한다. V17 이후 개인 운동 seed는 생성하지 않는다. 빈 프리셋은 적용 일정이나 G3 근거를 만들지 않는다.
   어느 단계에서든 SQL 오류가 나면 전체를 롤백한다.
5. 경쟁에서 신원 삽입이 0행이면 그 요청의 users도 롤백한 후, 새 트랜잭션에서 승자의 계정을 읽는다.
   승자 계정이 그 사이 제거됐다면 오류를 전달하며 무한 재시도/자동 계정 복구는 하지 않는다.

서비스는 `REQUIRES_NEW`로 자기 트랜잭션을 소유한다. 호출자의 다른 쓰기와 함께 커밋되는 계약이 아니다.
007-1C에서 인증 검증 후 **외부 쓰기 트랜잭션을 잡지 않은 경로**로 호출한다.
외부 트랜잭션이 사용자 잠금을 보유한 상태로 호출하거나 연결 풀을 고갈시키는 중첩 호출을 만들지 않는다.
명시적 [이메일 변경](email-identities.md)는 별도 서비스가 사용자 락과 이메일 소유 증명을 검증하며,
프로비저닝/seed를 호출하지 않는다. 기존 신원 조회는 사용자 락 이후 credential 소유권도 새로 확인한다.
계정 생성 정책과 충돌 시 전체 롤백은 유지한다. [Google LINK/UNLINK](google-identities.md)도
별도 기존 계정 변경이며 프로비저닝/seed를 호출하지 않는다.

## V2 스키마 이력과 현재 소유권·세대

다음은 V2가 추가한 구조의 기록이다. 이후 루틴·세션 등 스키마는 후속 migration으로 확장됐다. 개인 운동의 Java 및 HTTP 구현은 제거됐고 V52에서 비어 있는 `exercise_definitions`를 제거했다. 아래 컬럼은 V2 이력이다. [현행 DB 설계서](../database/schema.md)

V1은 수정하지 않는다. `V2__create_account_provisioning.sql`은 다음만 추가한다:

- `users`: `(id, data_generation)` 복합 UNIQUE. 기존 행이나 세대·닉네임·시각을 변경하지 않는다.
- `auth_identities`: UUID PK, users FK, google/email 제공자와 고정 issuer 조합 CHECK,
  issuer/subject NOT NULL·공백만 있는 값 거부, credential 복합 UNIQUE, 생성 시각.
  계정 유지와 함께 존속하므로 운동 데이터 세대를 복제하지 않는다. 사용자별 참조 탐색을 위한 user_id 인덱스가 있다.
- `exercise_definitions`: UUID PK, user_id·data_generation·표시명·생성/변경 시각.
  현재 `(user_id, data_generation)`를 users에 복합 FK로 참조한다.
  이름은 비어 있을 수 없지만 **UNIQUE는 없다**. 당시 개인 웨이트 기본 목록을 저장했으며 현재 가입 경로에서는 삽입하지 않는다.
- `exercise_definitions`의 `(user_id, data_generation, id)` 복합 UNIQUE는
  종목을 참조하는 관계가 소유자·세대를 함께 검증할 수 있는 키다. 사용자·세대별 탐색도 이 인덱스를 사용한다.
  현재 신규 루틴·세션은 공용 표준 카탈로그 UUID를 사용한다.
- `user_workout_settings`: user_id PK (계정당 1행), 현재 user_id·data_generation 복합 FK,
  V58의 가변 휴식 구간 JSONB, 알림, 버전, 생성/변경 시각.
- UUID는 서버에서 새로 생성한다. 생성/변경 시각은 TIMESTAMPTZ와 CURRENT_TIMESTAMP 기본값이며,
  향후 편집 구현에서 updated_at을 명시적으로 갱신한다. 삭제/갱신 cascade는 없다.

FK는 잘못된 소유자·세대의 **관계 연결**을 거부한다. SQL에 임의의 유효한 user_id를 넣는 호출자의
권한까지 증명하지는 않는다. AccountRepository는 패키지 내부에 제한되어 있고 신원 조회·새 계정 기본값을 처리한다.
운동 읽기/편집은 인증 principal의 user_id와 서버 세대를 조건으로 사용하며 클라이언트 user_id를 신뢰하지 않는다.

전체 초기화는 사용자 행을 `SELECT ... FOR UPDATE`로 잠그고 현재 세대의 운동 행을 삭제한 뒤 세대를 증가시킨다. 사용자 UUID, 가입일, 신원, 닉네임을 유지한다. 운동 기본값은 초기화와 신규 가입에서 생성하며 기존 신원의 재로그인에서는 저장된 행을 사용한다. [물리 삭제와 FK 순서](../database/schema.md#workout-reset-data)

## 승인된 운영 초기값

신규 가입과 전체 초기화는 같은 `AccountRepository.insertInitialWorkoutData`로 V61 DB 기본값을 사용한다. 가변 구간은 목표 반복 상한 1~5회 210초, 6~10회 180초, 11~15회 120초, 16회 이상 90초다. 기존 계정 재진입에서는 저장 배열을 유지한다. 계정별 알림 기본값은 [통합 운동 설정](../api/workout-online-write.md#patch-apiv1workout-settings)을 따른다. [전체 초기화 API](../api/workout-reset.md) 개인 운동 seed, 적용 일정 및 수행 기록은 신규 가입에서 만들지 않는다. [주간 프리셋](../api/weekly-schedule.md#v30-프리셋-저장-기반과-신규-계정-초기화) · [V58 컬럼](../database/schema.md#user_workout_settings)

## 검증과 후속 연동

[로컬 PostgreSQL 문서](local-postgresql.md)의 `test`, `integrationTest`, `build` 명령으로 검증한다.
테스트는 일회성 실제 PostgreSQL을 사용한다. 프로비저닝 테스트의 SQL 실패 트리거·경쟁 제어 잠금·
소유권 FK 검사용 참조 테이블은 **테스트 DB에만** 만들며 애플리케이션과 버전 SQL에는 포함하지 않는다.

실제 계정 운동의 휴식 선택은 Frontend `features/workout-local/model.ts:restSeconds`가 V58 배열을 읽어 처리한다. 데모의 예시 설정은 별도 저장 경로를 사용한다. [L-02 구현](../../../overload-pwa/docs/engineering/frontend.md#l02-variable-rest-handoff)

## 다음 단계 전달 사항

- `VerifiedIdentity` 생성은 실제 인증 성공을 뜻하지 않는다. 007-1C는 Google 토큰 또는 이메일 소유 증명을
  검증한 신원만 프로비저닝 서비스에 전달해야 한다.
- Google과 이메일 신원은 이메일 주소가 같아도 자동 연결·병합하지 않는다.
- 최신 코드의 실제 Backend·Frontend 연결과 브라우저·실기기 검증은6B에서 별도로 수행한다. 과거 단계의 통과를 최신 조합 검증 완료로 간주하지 않는다.

## 기술 근거

- [Google issuer 및 sub 규약](https://developers.google.com/identity/openid-connect/openid-connect#validatinganidtoken)
- [PostgreSQL INSERT / ON CONFLICT](https://www.postgresql.org/docs/18/sql-insert.html)
- [Spring 트랜잭션 전파](https://docs.spring.io/spring-framework/reference/data-access/transaction/declarative/tx-propagation.html)

## G4-1 분석 초기 설정 추가 · 2026-11-07

신규 계정은 기존 사용자·신원·휴식 설정 트랜잭션에서 [분석 설정](../api/deload-analysis.md)을 함께 생성한다. INITIAL·기본ON·version0/epoch0·users.created_at 기준이며 시간대는 미확정이다. identity 경쟁 패자/seed 실패는 분석 행도 rollback하고 재진입에서는 새 seed를 실행하지 않는다. 기존 미설정 계정은 스키마 migration/GET/로그인에서 자동 이행하지 않는다. 명시적 T_adopt와 별도 적용 승인을 사용하는 내부 이행 경계를 따르며 실제 검토/개인 DB에는 실행하지 않았다. V25는 기존 FK 원칙에 따라 분석 행을 남긴 채 세대만 바꾸는 것을 차단한다. 향후 데이터 초기화는 이 관계까지 포함한 별도 원자적 계약이 필요하다.

## 신규 계정 등급

일반 이메일 또는 Google 가입 시 기본 등급은 FREE다. 기존 가입 트랜잭션에는 등급 저장이 필요 없다. 예약 UUID는 인증 방식과 관계없이 TEST로 판정하고, PLUS는 관리자가 기존 영상 허용 행을 관리한다. [세션과 계정 등급](security-session.md#계정-등급과-기능-권한)

V84 관리자 초대는 발송 접수와 실제 가입을 구별한다. 계정·인증 신원·동의 기록 생성은 기존 사용자 인증 절차에서만 이뤄진다. 최초 운영 권한은 명시적 비웹 명령에서 기존 검증 계정 UUID에 부여한다. [관리자 API](../api/admin.md)
