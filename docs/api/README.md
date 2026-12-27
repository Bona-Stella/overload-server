# Overload HTTP API 인덱스

과거 WORK 11 감사(2026-12-14 KST) 기준 `overload-server` 소스의 제품 HTTP 경로는 **114개**다. 메서드와 전체 경로를 한 건으로 센다. 23개 Controller의 112개 매핑에 Security 로그아웃과 진단 수집 필터의 2개 매핑을 포함한다. `/api/v1` 102개와 Google OAuth 브라우저 플로우 12개로 구성된다. OAuth의 활성 필터와 비활성 시 fallback Controller는 같은 HTTP 경로이므로 한 번 센다. 인벤토리는 경로 목록이며 각 표의 계약 문서가 요청·응답과 정책을 설명한다.

**WORK 11 API Docs 감사 COMPLETE.** 제품 경로 114/114의 문서와 인덱스 연결을 확인했다. 별도 루프백 관리 경로 5개도 아래에 기록했다. Backend `534ab07`의 소스와 문서를 정적으로 대조했다. 전체 API 요청·응답을 실제 서버에 재전송하는 검증은 감사 범위에서 제외했다. 감사에서 Swagger/OpenAPI 의존성과 런타임 엔드포인트는 발견되지 않았다. [감사 결과와 검증 범위](../../../overload-pwa/docs/engineering/reports/WORK11-TECHNICAL-CLOSEOUT.md#backend-api-docs-감사)

## 공통 HTTP 계약

- 응답의 `X-Request-ID`는 서버가 발급하는 UUID다. Spring 진입 이후 Security 거절과 오류 dispatch에도 같은 요청 ID가 유지된다. 사용자 요청 헤더의 ID는 서버 요청 ID로 채택하지 않는다. 진단 접수 요청의 응답 ID, 사건의 `diagnosticId`, 업무 쓰기의 본문 `requestId`는 각 계약에서 정의한 별도 값이다. [로그 및 추적](../../../overload-pwa/docs/engineering/observability.md#사건-카탈로그와-추적)
- 인증이 필요한 요청은 현재 `SESSION` 세션을 사용한다. 일반 쓰기는 해당 세션의 CSRF 헤더가 필요하며 Google form POST는 세션의 CSRF 값을 사용한다. 공개 Health, 버전, CSRF 조회와 인증 개시의 조건은 각각의 문서를 따른다. 진단 수집은 세션과 CSRF 토큰 없이 허용된 같은 origin에서 받아 별도 크기·빈도 제한을 적용한다. [인증·세션](authentication.md) · [브라우저 진단](client-diagnostics.md)
- Security JSON 거절은 `401 AUTHENTICATION_REQUIRED`, `403 CSRF_INVALID`, `403 ACCESS_DENIED`를 사용한다. 공개 체험 제한과 업무별 오류의 HTTP 상태, 코드, 보조 필드는 각 계약을 확인한다. Spring 공통 오류 응답과 진단 수집의 빈 응답도 있으므로 모든 실패의 본문 구조를 동일하게 가정하지 않는다.
- 백엔드 응답의 `Retry-After`는 이메일 OTP 계열의 초 단위 제한과 진단 수집의 `429`에서 제공한다. 업스트림이나 게이트웨이 오류는 자체 HTTP 상태와 헤더를 가질 수 있다. 운동 요청의 재확인 및 동일 쓰기 ID 재사용은 해당 업무 계약에서 허용하는 경우에만 적용한다. [이메일 OTP](../engineering/email-otp.md#http-계약) · [운동 세션](workout-sessions.md)

## 제품 경로

2026-12-23 당시 V87 변경은 인증·공개 DEMO와 일반/디로딩 루틴 일괄 삭제에 반영한다. 이전 전체 경로 감사 수치는 해당 커밋에 한정되며 개별 계약과 실제 매핑이 현행 요청의 기준이다.

### 스팟라이트 가이드 (2)

2026-12-27 · WORK 03-C-09-02 · [계정별 상태와 최초 자동 종료 안내](guide-states.md). 로그인한 FREE·PLUS·예약 내부 developer 대상이다. 공개 DEMO는 두 메서드를 사용할 수 없다. PWA 연결은 후속 단계다.

| 메서드 | HTTP 경로 |
| --- | --- |
| `GET` | `/api/v1/guide-states` |
| `PATCH` | `/api/v1/guide-states` |

### 상태·버전·진단 (3)

공개 Health는 익명 요청에 `200 {"status":"UP"}`를 반환한다. DB 또는 전용 관리 readiness는 별도 확인 경로를 사용한다. [앱 버전](app-version.md) · [브라우저 진단](client-diagnostics.md) · [PWA 버전 검사](../../../overload-pwa/src/pwa/registration.ts) · [PWA 진단 호출](../../../overload-pwa/src/diagnostics/client.ts)

| 메서드 | HTTP 경로 |
| --- | --- |
| `GET` | `/api/v1/app-version` |
| `POST` | `/api/v1/diagnostics/client` |
| `GET` | `/api/v1/health` |

### 인증·세션 및 OAuth (32)

[인증·세션 HTTP 계약](authentication.md) · [PWA 인증 호출](../../../overload-pwa/src/features/auth/api.ts). 공개 DEMO와 Google 가입 보류의 새 경로를 포함한다. Google 재인증의 실험 플래그 및 OAuth 콜백 조건은 개별 계약을 따른다. EMAIL 연결/해제, 별도 재인증 이메일 등록, Google CONTACT는 V87에서 폐기했다.

| 메서드 | HTTP 경로 |
| --- | --- |
| `GET` | `/api/v1/auth/csrf` |
| `GET` | `/api/v1/auth/session` |
| `GET` | `/api/v1/auth/devices` |
| `PATCH` | `/api/v1/auth/devices/current` |
| `POST` | `/api/v1/auth/devices/logout` |
| `POST` | `/api/v1/auth/logout` |
| `POST` | `/api/v1/auth/public-demo/login` |
| `POST` | `/api/v1/auth/public-demo/activity` |
| `POST` | `/api/v1/auth/email-otp/request` |
| `POST` | `/api/v1/auth/email-otp/verify` |
| `GET` | `/api/v1/auth/identities` |
| `POST` | `/api/v1/auth/identities/google/unlink` |
| `GET` | `/api/v1/auth/reauth/email/contact` |
| `POST` | `/api/v1/auth/reauth/email/request` |
| `POST` | `/api/v1/auth/reauth/email/verify` |
| `POST` | `/api/v1/auth/reauth/email/cancel` |
| `POST` | `/api/v1/auth/reauth/email/change/request` |
| `POST` | `/api/v1/auth/reauth/email/change/verify` |
| `POST` | `/api/v1/auth/reauth/email/change/cancel` |
| `GET` | `/api/v1/auth/google/signup` |
| `POST` | `/api/v1/auth/google/signup/request` |
| `POST` | `/api/v1/auth/google/signup/verify` |
| `POST` | `/api/v1/auth/google/signup/cancel` |
| `GET` | `/auth/google/failure` |
| `GET` | `/auth/google/link/failure` |
| `GET` | `/auth/google/reauth/failure` |
| `GET` | `/login/oauth2/code/google` |
| `GET` | `/login/oauth2/code/google-link` |
| `GET` | `/login/oauth2/code/google-reauth` |
| `GET` | `/oauth2/authorization/google` |
| `POST` | `/oauth2/link/google` |
| `POST` | `/oauth2/reauth/google` |

### 운동 세션·설정·활성 세션 조회 (24)

[운동 세션 및 오류 코드](workout-sessions.md) · [운동 설정과 조회](workout-online-write.md) · [맨몸 추가 부하](bodyweight-additional-load.md) · [유산소 실측값](cardio-actual-measurements.md) · [PWA 운동·루틴 호출](../../../overload-pwa/src/features/workout-online/api.ts).

| 메서드 | HTTP 경로 |
| --- | --- |
| `POST` | `/api/v1/workout-sessions` |
| `DELETE` | `/api/v1/workout-sessions/{id}` |
| `GET` | `/api/v1/workout-sessions/{id}` |
| `POST` | `/api/v1/workout-sessions/{id}/abandon` |
| `POST` | `/api/v1/workout-sessions/{id}/approval-resolutions` |
| `GET` | `/api/v1/workout-sessions/{id}/benchmarks` |
| `POST` | `/api/v1/workout-sessions/{id}/closed-approval-resolutions` |
| `POST` | `/api/v1/workout-sessions/{id}/finish` |
| `GET` | `/api/v1/workout-sessions/{id}/progress-assessment` |
| `GET` | `/api/v1/workout-sessions/{id}/record-change-events` |
| `PATCH` | `/api/v1/workout-sessions/{id}/records` |
| `PUT` | `/api/v1/workout-sessions/{id}/snapshot` |
| `POST` | `/api/v1/workout-sessions/{id}/takeover` |
| `GET` | `/api/v1/workout-sessions/{id}/weight-review` |
| `POST` | `/api/v1/workout-sessions/{id}/weight-review-approvals` |
| `GET` | `/api/v1/workout-sessions/active` |
| `GET` | `/api/v1/workout-sessions/closed` |
| `GET` | `/api/v1/workout-sessions/closed/routine-candidates` |
| `POST` | `/api/v1/workout-sessions/deload` |
| `GET` | `/api/v1/workout-sessions/deload/{period}` |
| `POST` | `/api/v1/workout-sessions/recent-cardio/lookup` |
| `POST` | `/api/v1/workout-sessions/recent-performance/lookup` |
| `GET` | `/api/v1/workout-settings` |
| `PATCH` | `/api/v1/workout-settings` |

### 루틴·조합 메모·장비 선호 (13)

[루틴, 조합 메모 및 제조사 선호](routine-management.md) · [PWA 운동·루틴 호출](../../../overload-pwa/src/features/workout-online/api.ts).

| 메서드 | HTTP 경로 |
| --- | --- |
| `GET` | `/api/v1/exercise-combination-memos/{exerciseId}` |
| `PUT` | `/api/v1/exercise-combination-memos/{exerciseId}` |
| `GET` | `/api/v1/routines` |
| `POST` | `/api/v1/routines` |
| `DELETE` | `/api/v1/routines` |
| `DELETE` | `/api/v1/routines/{id}` |
| `GET` | `/api/v1/routines/{id}` |
| `PUT` | `/api/v1/routines/{id}` |
| `GET` | `/api/v1/routines/{id}/removed-placements` |
| `POST` | `/api/v1/routines/export` |
| `POST` | `/api/v1/routines/import` |
| `GET` | `/api/v1/workout-settings/manufacturers` |
| `PUT` | `/api/v1/workout-settings/manufacturers` |

### 표준 운동·시연 (7)

[표준 운동 카탈로그와 시연](standard-exercise-catalog.md) · [PWA 운동·루틴 호출](../../../overload-pwa/src/features/workout-online/api.ts). 고정 시연 PoC 경로를 포함한다.

| 메서드 | HTTP 경로 |
| --- | --- |
| `GET` | `/api/v1/manufacturers` |
| `GET` | `/api/v1/standard-exercises/{exerciseId}` |
| `GET` | `/api/v1/standard-exercises/{id}/demo-video` |
| `GET` | `/api/v1/standard-exercises/cardio-choices` |
| `GET` | `/api/v1/standard-exercises/catalog` |
| `GET` | `/api/v1/standard-exercises/demo-video` |
| `GET` | `/api/v1/standard-exercises/search-data` |

### 통계 (7)

[운동 통계](statistics.md) · [승인 중량 성장](approved-weight-growth.md) · [유산소 실측값](cardio-actual-measurements.md) · [PWA 통계 호출](../../../overload-pwa/src/features/statistics/api.ts) · [PWA 주간 근육 계획 호출](../../../overload-pwa/src/features/workout-online/api.ts).

| 메서드 | HTTP 경로 |
| --- | --- |
| `GET` | `/api/v1/statistics/deload-record-dates` |
| `GET` | `/api/v1/statistics/growth/exercises` |
| `GET` | `/api/v1/statistics/growth/exercises/{standardId}` |
| `GET` | `/api/v1/statistics/overview` |
| `GET` | `/api/v1/statistics/performed-exercises` |
| `GET` | `/api/v1/statistics/trend` |
| `GET` | `/api/v1/statistics/weekly-muscle-plan` |

### 주간 일정 (7)

[주간 일정과 자동 순환](weekly-schedule.md) · [PWA 주간 일정 호출](../../../overload-pwa/src/features/statistics/weekly-schedule.ts).

| 메서드 | HTTP 경로 |
| --- | --- |
| `GET` | `/api/v1/weekly-schedule` |
| `PUT` | `/api/v1/weekly-schedule/active` |
| `POST` | `/api/v1/weekly-schedule/presets` |
| `DELETE` | `/api/v1/weekly-schedule/presets/{id}` |
| `PUT` | `/api/v1/weekly-schedule/presets/{id}/assignments` |
| `PUT` | `/api/v1/weekly-schedule/presets/{id}/name` |
| `PUT` | `/api/v1/weekly-schedule/rotation` |

### 디로딩 (23)

[분석·추천·자격](deload-analysis.md) · [디로딩 기간과 임시 계획](deload-periods.md) · [G5 디로딩 세션](workout-sessions.md#g5-2-디로딩-세션) · [PWA 디로딩 호출](../../../overload-pwa/src/features/deload/api.ts).

| 메서드 | HTTP 경로 |
| --- | --- |
| `GET` | `/api/v1/deload-analysis` |
| `PUT` | `/api/v1/deload-analysis/policy` |
| `PUT` | `/api/v1/deload-analysis/settings` |
| `POST` | `/api/v1/deload-periods` |
| `GET` | `/api/v1/deload-periods/{period}` |
| `POST` | `/api/v1/deload-periods/{period}/cancel` |
| `POST` | `/api/v1/deload-periods/{period}/complete` |
| `POST` | `/api/v1/deload-periods/{period}/completion-notice` |
| `PUT` | `/api/v1/deload-periods/{period}/method` |
| `GET` | `/api/v1/deload-periods/{period}/method/options` |
| `POST` | `/api/v1/deload-periods/{period}/method/preview` |
| `PUT` | `/api/v1/deload-periods/{period}/return-to-general` |
| `POST` | `/api/v1/deload-periods/{period}/routines` |
| `DELETE` | `/api/v1/deload-periods/{period}/routines` |
| `DELETE` | `/api/v1/deload-periods/{period}/routines/{routine}` |
| `PUT` | `/api/v1/deload-periods/{period}/routines/{routine}` |
| `PUT` | `/api/v1/deload-periods/{period}/routines/{routine}/retention` |
| `PUT` | `/api/v1/deload-periods/{period}/schedule` |
| `GET` | `/api/v1/deload-periods/current` |
| `GET` | `/api/v1/deload-periods/eligibility` |
| `GET` | `/api/v1/deload-periods/history` |
| `GET` | `/api/v1/deload-periods/options` |
| `POST` | `/api/v1/deload-periods/preview` |

### 운동 데이터 초기화·회원 탈퇴 (2)

[운동 데이터 초기화](workout-reset.md) · [회원 탈퇴](account-withdrawal.md) · [PWA 인증 호출](../../../overload-pwa/src/features/auth/api.ts).

| 메서드 | HTTP 경로 |
| --- | --- |
| `DELETE` | `/api/v1/account` |
| `POST` | `/api/v1/account/workout-reset` |

## 별도 관리 리스너

관리 기능 활성화 시 전용 루프백 포트에서 다음 5개 GET을 허용한다. 검증된 관리 헤더가 필수이며 Origin, Cookie, Authorization을 받지 않는다. Health 계열은 query를 받지 않는다. 기본 배포 설정에서는 관리 리스너가 비활성이다. 공용 게이트웨이는 관리 경로를 차단한다. [Health와 내부 지표](../../../overload-pwa/docs/engineering/observability.md#일반-health와-내부-지표)

| 메서드 | HTTP 경로 |
| --- | --- |
| `GET` | `/actuator/health` |
| `GET` | `/actuator/health/liveness` |
| `GET` | `/actuator/health/readiness` |
| `GET` | `/actuator/metrics` |
| `GET` | `/actuator/metrics/{metricName}` |

프레임워크의 암묵적 HEAD/OPTIONS, 오류 dispatch의 `/error`, PWA 정적 복귀 화면 및 외부 공급자 URL은 제품 매핑 합계에서 제외한다.

## 문서 갱신 기준

Controller 매핑, Security와 필터, 요청·응답 DTO, 오류 처리에서 현재 동작을 대조한다. 각 API 계약은 메서드와 경로, 변수와 query, 필수·선택·기본값, 요청 및 응답 형태와 nullable 조건, 성공·실패 상태, 인증·권한·CSRF, 적용되는 오류 코드와 재시도·멱등성·동시성 조건을 설명한다. 예제는 같은 DTO 및 상태를 사용한다. 공통 규칙은 이 문서에 두고 API별 예외는 각 계약에 기록한다.

API 변경 작업에서 이 인덱스와 영향받는 계약 및 PWA 호출을 함께 점검한다. 변경된 경로와 계약은 같은 작업에서 갱신한다. 출시 계획이나 과거 단계의 검증 결과는 현재 HTTP 계약과 구분해 해당 설계서 또는 단계 보고서에 기록한다.
