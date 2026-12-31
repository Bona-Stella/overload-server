# 보안과 로그인 세션

Spring Boot BOM이 관리하는 Spring Security와 Spring Session JDBC를 쓴다. 로그인 수단은 [이메일 OTP](email-otp.md)와 선택 [Google](google-oidc.md)이다.

- `VerifiedIdentity` 생성은 인증 성공이 아니다. 검증 코드가 계정을 확인한 뒤 검증된 계정 UUID만 `AuthenticationSessionService.establishAfterVerification`에 전달한다. [계정 생성](account-provisioning.md)
- 주소가 같아도 Google과 이메일 계정을 자동으로 합치지 않는다.
- 로그인 이메일과 Google 연결을 바꾸려면 최근 로그인 이메일 OTP의 [소유 증명](email-identities.md)이 필요하다. `reauthenticatedAt` 시각만으로는 허용하지 않는다. 증명은 OTP 출처·사용자·세션·로그인 이메일·검증 시각을 세션 속성에 저장하며, 세션을 교체해도 원래 검증 시각을 유지한다. Google 로그인만으로 발급하지 않는다. [재인증](reauthentication-email.md)
- [Google 연결·해제](google-identities.md)는 세션과 증명 시각을 갱신하지 않는다. 한 번만 쓰는 Pending과 해제 세대로 오래된 연결 완료를 막는다.
- 로그인은 최초 로그인부터 90일, 최근 재인증은 10분이다.

## 루틴 파일의 계정 증명과 삭제 정책

루틴 파일은 현재 쿠키 세션과 CSRF를 적용한다. 동일 계정 메모는 로그인 세션에 쓰는 비밀과 독립적인 `ROUTINE_SHARE_HMAC_KEY`와 고유 계정 UUID로 검증한다. 비밀은 서버 환경으로 공급하고 동일 환경 인스턴스가 같은 값을 사용한다. 루틴 파일 본문과 메모, 증명 및 비밀은 운영 로그에서 제외한다. [루틴 파일 API](../api/routine-management.md#n03a-routine-file)

전체 초기화는 같은 계정과 모든 세션을 유지하고 운동 세대만 교체한다. 회원 탈퇴는 현재 JDBC 세션에서 실제 로그인 이메일 증명을 확인하고 그 계정 및 모든 JDBC 세션을 한 트랜잭션에서 물리 삭제한다. 트랜잭션 확정 후 현재 세션 쿠키를 만료시킨다. 로그인 기기 원격 종료는 유효한 기기 세션을 대상으로 하며 탈퇴는 만료된 세션과 기기 행이 없는 principal 세션까지 포함한다. [전체 초기화](../api/workout-reset.md) · [회원 탈퇴](../api/account-withdrawal.md)

계정 잠금은 운동 쓰기, 로그인 이메일 인증, 신원 변경, 로그인 세션 생성과 회전을 직렬화한다. 계정에 연결된 OTP는 사용자·현재 세션을 확인한 뒤 OTP 제한 행을 잠근다. LOGIN OTP 발급과 Google 익명 시작에서 세대를 기록한다. 검증된 신원이 현재 존재하면 사용자와 신원 행을 잠근 뒤 신원의 연결 세대가 시도 세대 이하인지 확인하므로 다른 계정의 탈퇴 후에도 기존 로그인은 이어진다. 신원이 없을 때는 새 계정을 만들기 전에 공용 세대를 공유 잠금으로 읽고 현재 소유권을 재조회한다. 공용 세대가 달라졌으면 새 가입 인증을 요구한다. 신규 및 재연결 신원은 연결 당시의 세대를 저장하므로 이전 요청으로 재가입 계정에 접근할 수 없다. 기존 인증 세션의 유효성은 계정과 기기 멤버십으로 확인한다. [DB 계약](../database/schema.md#account-withdrawal-data)

앱은 탈퇴 DELETE의 실제 204를 확인한 뒤 브라우저의 해당 UUID와 로그인 화면을 전환한다. 같은 브라우저의 탭에는 계정 범위를 지정한 인증 이벤트를 보낸다. 401이나 일반 세션 만료의 다른 기기는 기존 복원·재인증 경계를 적용한다. [FRONT 인증](../../../overload-pwa/docs/engineering/authentication.md#회원-탈퇴)

운영 로그는 최소화하고 백업은 장애 복구에 제한한다. 복구 시 삭제된 계정·데이터가 재유입되지 않는 원칙을 적용한다. 백업 보존 기간, 운영 복원 절차, 운영 지원 절차, 외부 서비스 처리와 법적 보존 범위는 배포 단계에서 결정한다. [제품 결정](../../../overload-pwa/docs/product/Overload_UI_Decision_Log_v0.9.md#n05a-account-withdrawal)

## 이메일 저장과 신뢰 프록시

V87은 EMAIL 하나에 검색 HMAC-SHA-256과 AES-256-GCM 암호문, 표시용 마스크 및 증명 버전을 둔다. 주소가 바뀌면 다른 기기의 과거 증명이 무효가 된다. [이메일 변경](reauthentication-email.md)

## 계정 등급과 기능 권한

| 등급 | 서버 판정 | 기능 |
| --- | --- | --- |
| TEST | `InternalTestAccount.ID`, `PublicDemoAccount.ID` | 디로딩 검수 자격 예외 |
| FREE | 그 외의 계정에 영상 허용 행 없음. 신규 일반 계정의 기본값 | 일반 서비스 |
| PLUS | 그 외의 계정에 `exercise_video_access` 행 존재 | 일반 서비스와 동작 시연 |

`AccountTiers`는 예약 UUID를 먼저 확인한다. `GET /api/v1/auth/session`과 영상 API는 요청마다 현재 등급을 읽는다. 등급은 세션에 저장하지 않으며 V84부터 관리자 등급 변경 HTTP API를 적용한다. PLUS는 최고 관리자가 지정할 때만 생기고 자동 승급이나 직접 신청 경로는 없다. DB 트리거가 PLUS를 최대 3명으로 제한한다. PWA는 확인된 세션 값으로 설정의 계정 요약과 영상 접근 UI를 표시한다. OTP, Google 로그인, 재인증, 기기 세션과 공개 체험의 나머지 접근 제한은 각각 기존 정책을 적용한다.

[제공 정책](../../../overload-pwa/docs/product/Overload_UI_Decision_Log_v0.9.md#release2-closing-decision) · [PLUS 지정과 해제](../api/standard-exercise-catalog.md#plus-수동-지정-및-해제) · [디로딩 자격](../api/deload-periods.md#자격) · [서버 구현](../../src/main/java/com/overload/overload_server/account/AccountTiers.java)

### 계정 가이드 상태

[가이드 API](../api/guide-states.md)는 기존 세션 만료·기기 귀속·관리자 범위와 CSRF 검증을 사용한다. `PublicDemoRestrictions`가 CSRF 필터 뒤에서 예약 공개 DEMO만 차단한다. 내부 developer의 기존 로그인 환경 제한은 유지한다. 인증된 사용자만 소유자가 될 수 있다. PATCH는 사용자 키 공유 잠금 뒤 활성 기기 귀속을 다시 조회한다. 로그아웃·세션 교체·탈퇴가 먼저 잠근 경우 소유자나 세션이 없으면 401로 끝낸다. 운동 편집권이나 데이터 세대를 요구하지 않는다.

## 임시 인증 데이터 정리

백엔드의 `TemporaryAuthCleanupJob`이 운영 프로필을 포함한 Servlet 실행에서 매일 서버 현지 시각
03:30에 실행된다. 실제 배포에서 다른 시각이 필요하면 `overload.auth.cleanup.cron`에 Spring cron을
설정한다. `-` 값은 예약 실행을 끈다. 서버 시간대와 실행 로그를 확인하며, 실행 시 서버가 내려가
있었다면 다음 예약 실행에서 만료 자료를 정리한다.

Google 가입 시도는 10분간 유효하다. LINK의 미완료 요청은 기존 5분 만료 이후 해당 JDBC 속성만 제거한다.
일반 Google 로그인 시작 상태와 익명 브라우저 바인딩은 기존 Spring Session의 세션 만료·정리에
따른다. OTP 중복 로그인 claim은 원래 브라우저 바인딩이 사라질 때까지 유지하며, HTTP OTP 검증은
소비 트랜잭션에서 원래 익명 세션이 남아 있는지 확인한다. 활성 세션, 인증된 사용자 속성,
기기 멤버십과 일반 로그는 그대로 유지한다. [OTP 및 제한 데이터 보존 기준](email-otp.md#임시-인증-데이터-자동-정리)

## HTTP 보안 계약

| 요청 | 결과 |
|---|---|
| GET /api/v1/health | 기존 200 / 정확히 `{"status":"UP"}` |
| POST /api/v1/health | 기존 405; 이 정확한 경로·메서드만 CSRF 검사 제외, 상태 변경 없음 |
| GET /api/v1/auth/csrf | 익명/인증 사용자 모두 200, no-store JSON `{headerName, token}` |
| GET /api/v1/auth/session | 인증 사용자만 200, 일반·내부 계정은 no-store JSON `{userId,tier}`, 공유 공개 계정은 `{userId,tier:"TEST",publicDemo:true,deviceId,checkedAt,expiresAt}`. 익명 401 |
| DELETE /api/v1/account | 계정·세대 및 최근 로그인 이메일 소유 증명 확인, 삭제 커밋 후 204. [계약](../api/account-withdrawal.md) |
| POST /api/v1/auth/logout | 유효한 CSRF 필요, 세션 무효화 후 204 |
| POST /api/v1/auth/email-otp/request, /api/v1/auth/email-otp/verify | CSRF를 유지한 익명 로그인 경로, 상세는 이메일 OTP 계약 |
| GET /oauth2/authorization/google, /login/oauth2/code/google | 명시적 활성화 시 OIDC 시작/콜백, 비활성 503; 기존 인증 세션은 409 |
| GET /auth/google/failure | 고정 실패 리디렉션 도착점, 401 GOOGLE_LOGIN_FAILED |
| 그 밖의 익명 API | 401 JSON `{"code":"AUTHENTICATION_REQUIRED"}`, HTML 로그인/리다이렉트 없음 |
| 인증 후 CSRF 누락/오류 | 403 JSON `{"code":"CSRF_INVALID"}` |
| 인증 후 권한 부족 | 403 JSON `{"code":"ACCESS_DENIED"}` |

폼 로그인·HTTP Basic을 끄고 기본 개발 사용자 생성도 차단했다. RequestCache가 익명 요청을 세션에
보관하거나 로그인 HTML로 이동시키지 않는다. ERROR dispatcher의 오류 렌더링은 허용하되
일반 `/error` 요청이나 다른 업무 경로를 익명 공개하지 않는다. CORS 전체 origin 허용 설정은 없다.
인증되지 않은 unsafe 요청이 CSRF에서 거부되면 401로 반환한다. CSRF가 짧은 익명 세션을 만들 수 있으나
이를 인증된 장기 세션으로 취급하지 않는다.

## 로그인 기기와 원격 종료

공유 공개 계정의 `deviceId`는 로그인 성공 시 서버가 발급하고 현재 JDBC 로그인 멤버십에서 조회한다. 서버의 지정 계정 UUID로 정책을 선택한다. 공개 계정은 로그인 기기 목록·환경 갱신·원격 종료, 신원·로그인 이메일 관리와 Google 경로가 403이며 현재 세션의 일반 로그아웃은 204다. 운동의 시작·스냅샷·종료·진행 중 승인 해결은 현재 인증 세션의 기기 ID를 검증한다. [공개 인증](email-otp.md#공개-체험-계정) · [운동 권한](../api/workout-sessions.md#공개-체험-계정의-운동-세션)

V51 `auth_device_sessions`는 로그인 성공 시 계정·기기 UUID와 Spring Session 기본 키를 연결한다. 유효한 세션만 조회하고 기기별로 묶으며, 현재 기기를 먼저 반환하고 나머지는 최근 인증 요청 시각순이다. 세션 ID 회전은 기기 UUID를 유지하고 멤버십을 새 세션으로 이동한다. 인증된 API 요청은 유효한 멤버십을 검사한다. 세션 삭제는 멤버십에 연쇄된다. [DB 제약과 인덱스](../database/schema.md#auth_device_sessions)

| 요청 | 200 응답과 조건 |
| --- | --- |
| GET `/api/v1/auth/devices` | `{userId,currentDeviceId,devices}`. 항목은 `deviceId,current,status,os,browser,deviceType,executionEnvironment,loginStartedAt,lastAuthenticatedAt`다. `status`는 `SIGNED_IN`이고 분류 불가 OS·브라우저·기기 유형은 null일 수 있다. `executionEnvironment`는 같은 기기의 마지막 관찰값 `BROWSER`·`STANDALONE` 또는 미확인 null이다. 로그인 세션의 최근 인증 요청 시각을 제공하며 실시간 연결 상태는 수집하지 않는다. |
| PATCH `/api/v1/auth/devices/current` | 인증·CSRF와 JSON `{executionEnvironment}` 필수. 요청 세션의 사용자·기기 멤버십만 대상으로 하며 다른 기기·계정 ID는 입력받지 않는다. 값이 달라질 때만 저장하고 204를 반환한다. |
| POST `/api/v1/auth/devices/logout` | CSRF와 JSON `{scope,deviceId?}`. `DEVICE`에는 대상 UUID 필수, `OTHERS`는 같은 계정의 현재 기기 제외, `ALL`은 현재 기기 포함. `{userId,revokedDeviceCount,revokedSessionCount,currentSessionRevoked}`를 반환한다. |
| POST `/api/v1/auth/logout` | 현재 요청의 로그인 세션 종료. 기존 로그아웃 계약에 따라 204를 반환한다. |

로그인 계정 안에서만 삭제하며 계정 잠금과 트랜잭션에서 대상 Spring Session 행을 정리한다. 대상이 없으면 0건 성공을 반환한다. 현재 세션을 포함하면 요청의 인증 상태도 무효화한다. 잘못된 종료 범위나 필수 값 누락은 400, 유효한 현재 세션 확인 실패는 401, CSRF 거부는 403이다. 인증·목록·종료 응답은 no-store다. V59에서 종료·만료된 멤버십은 실행 환경 조회에서 제외한다. 기존 행의 실행 환경은 null로 시작하고 세션 회전 시 기존 멤버십과 함께 보존한다. 클라이언트 관찰값은 표시 전용이다. 운동의 `editorDeviceId`·`writerEpoch`는 기존 세션 계약을 따른다. [FRONT의 미전송 보호](../../../overload-pwa/docs/engineering/authentication.md#로그인-기기와-미전송-보호) · [구현](../../src/main/java/com/overload/overload_server/security/AuthSessionController.java)

## 세션 상태와 시간 경계

Spring SecurityContext와 별도로 직렬화 가능한 `SessionMetadata`를 JDBC 세션 속성에 저장한다.
메타데이터에는 `userId`, `loginStartedAt`, `absoluteExpiresAt`, `reauthenticatedAt`이 있다.
007-1C-2는 JDBC immediate flush와 저장소 재조회로 OTP 로그인 성공 전에 영속 인증 상태를 확인한다.
007-1C-3A는 이 경로를 VerifiedSessionLogin으로 공용화하고 저장 메타데이터 전체 일치도 확인한다.
OAuth 필터의 임시 Google principal은 저장하지 않으며, 검증·프로비저닝·영속 자체 세션 확인 뒤만 성공 리디렉션한다.
principal에는 같은 사용자 UUID만 두며 요청의 userId나 신원 DTO로 SecurityContext를 만들지 않는다.

- 일반·내부 TEST 최초 성공 로그인: 서버 Clock으로 시작 시각과 **90 × 24시간** 뒤 절대 만료를 정한다.
- 활동: 세션이 살아 있는지 재사용 서비스/필터에서 검사하며 원래 시작·만료 시각을 변경하지 않는다.
- 일반 로그인은 익명 상태에서 시작한다. 활성 인증 상태로 일반 이메일 OTP 또는 Google 로그인에 진입하면
  `409 LOGOUT_REQUIRED`다. 정상 로그아웃 뒤의 성공 로그인은 새 시작 시각과 절대 만료를 가진다.
  로그인 성공 시 세션 고정 방지로 ID를 교체하고 새 SecurityContext를 명시적으로 저장한다.
- 재인증 접점은 동일 계정 증명 후에만 호출한다. 재인증 시각과 ID/CSRF를 갱신하되 원래 만료는 유지한다.
- 민감 작업 검사 `SessionPolicy.hasRecentReauthentication`: 최근 **10분 이하**이면 인정한다.
  정확히 10분은 인정, 그 이후는 거부한다. 최초 로그인도 검증 시각으로 인정한다.
- **정확히 90일 만료 시각부터는 무효**다. 미래 시각, 누락/잘못된 메타데이터, 임의 연장된 만료,
  principal/userId 불일치도 인증 상태를 폐기한다. 만료 상태로 보호 경로를 요청하면 401이다.
- 정책 검사는 실제 Clock을 주입받는다. 저장소 TTL이나 브라우저 쿠키의 존재만으로 인증하지 않는다.

익명 세션의 저장소 비활성 TTL은 `spring.session.timeout=30m`이다. 일반·내부 TEST 인증 세션은 최초 90일,
이후 요청 시 **원래 만료까지 남은 시간**으로 MAX_INACTIVE_INTERVAL을 줄인다.
요청마다 세션을 검사하되, 같은 로그인의 마지막 접근·만료 시각과 `last_authenticated_at`은 1분에 한 번까지만 저장한다.
세션 ID·계정의 변경과 1분을 넘는 만료 변경은 바로 저장한다. 로그인 유효성과 관리자 범위는 조회 한 번으로 함께 검사한다.
따라서 기기 목록의 `lastAuthenticatedAt`은 약 1분의 오차가 있다. 일반 회원의 만료 판정에는 이 저장 시각을 사용하지 않는다.
활동이 새 90일 비활성 유효기간을 만들지 않으며 일반 사용자에게는 별도의 짧은 인증 비활성 제한을 적용하지 않는다.
[관리자 세션](#관리자-인증과-권한--v84v85)은 `last_authenticated_at`으로 30분 미사용을 판정하므로 요청마다 저장한다.
남은 시간이 1초 미만인 저장소 TTL은 최소 1초지만, 권한 검사는 Instant 절대 만료를 그대로 적용한다.
Spring Session의 만료 행 정리는 저장 공간 정리이며 인증 만료 판정의 대체가 아니다.
정리 전 남아 있는 행도 만료 필터를 통과하지 못한다.

## 공개 DEMO 로그인 만료

예약 공개 체험 UUID의 로그인은 최초 로그인 2시간 뒤 서버 Clock 시각부터 거절한다. 이용 여부와 운동 여부는 기한을 바꾸지 않으며, 30분 비활동 만료와 활동 보고 API는 없앴다. [2026-12-29 결정](../../../overload-pwa/docs/product/Overload_UI_Decision_Log_v0.9.md#demo-local-workout-decision) 쿠키 및 JDBC MAX_INACTIVE_INTERVAL도 같은 2시간으로 제한한다. 기한은 로그인 기기 행의 `login_started_at`으로 계산하고, 같은 계정의 다른 로그인에는 영향을 주지 않는다. 재로그인에는 새로운 서버 발급 기기와 새 CSRF를 사용한다.

<a id="demo-read-only"></a>

### 공개 체험의 조회 전용

`PublicDemoRestrictions`가 예약 공개 체험 UUID의 요청을 CSRF 필터 뒤에서 확인한다. 쓰기는 아래 목록에 있는 것만 통과시키고 나머지는 `403 ACCESS_DENIED`로 거절한다. 새 쓰기 주소를 추가하면 목록에 넣기 전까지 막힌다.

| 요청 | 처리 |
| --- | --- |
| GET·HEAD | 허용. Google 로그인 연결, 로그인 기기, 신원·재인증 상태와 `/api/v1/guide-states`는 거절 |
| POST 조회 | `deload-periods/preview`, `deload-periods/{id}/method/preview`, `routines/export`, `workout-sessions/recent-performance/lookup`, `workout-sessions/recent-cardio/lookup`, `health` |
| POST 인증 | 로그아웃과 로그인 경로. 로그인된 상태의 로그인 요청은 각 API가 `409 LOGOUT_REQUIRED`로 답한다 |
| 그 밖의 POST, 모든 PUT·PATCH·DELETE | 거절 |

`routines/export`는 `includeEquipmentMemos: true`를 거절한다. 운동 시작과 저장도 거절하므로 공개 체험의 진행 세션은 새로 생기지 않는다. 체험 운동은 방문자의 브라우저에서만 진행한다. 이 제한은 계정 등급이 아니라 예약 UUID로 판정하며 developer와 일반 회원에는 적용하지 않는다.

예시 데이터의 매일 복원은 HTTP를 거치지 않는 별도 프로세스라 영향을 받지 않는다. 배포할 때는 이 제한을 먼저 적용한 뒤 복원을 한 번 실행한다. 그러면 이전 체험자가 남긴 루틴·메모·기록과 진행 운동이 이전 세대와 함께 지워진다.

공개 체험의 진행 운동을 마감하던 코드(`PublicDemoAccount.IDLE_TIMEOUT`, `WorkoutSessionRepository`의 공개 체험 만료 분기)는 기준 이력 재생이 함께 쓰므로 남아 있다. 배포 뒤 복원까지 확인하고 따로 정리한다.

### 공개 체험이 닫혔을 때

공개 체험 로그인의 요청은 체험 상태를 세 가지로 구분한다. 로그아웃 요청은 상태와 관계없이 처리한다.

| 상태 | 사유 | 응답 |
| --- | --- | --- |
| 이용 가능 | `READY` | 요청을 처리한다. |
| 닫힘 | `BASELINE_MISSING`, `BASELINE_OUTDATED`, `GENERATION_MISMATCH`, `ACCOUNT_LOCKED` 또는 체험 비활성 설정 | 만료와 같은 방법으로 현재 기기의 편집권과 세션을 정리하고 `401 PUBLIC_DEMO_UNAVAILABLE` |
| 확인 불가 | `RECOVERY_CLOSED`, `STATE_UNREADABLE` | 세션을 유지하고 `503 SERVICE_UNAVAILABLE` |

이전에는 닫힌 상태에서도 세션을 남긴 채 모든 요청을 503으로 거절해, 브라우저를 다시 열어도 로그인 화면으로 돌아갈 수 없었다. 자정 기준 데이터 갱신 전까지 전날 기준은 `BASELINE_OUTDATED`이므로 이용 중이던 체험 로그인은 이때 종료된다.

사유가 바뀔 때만 `public_demo.availability` 운영 로그를 남긴다. 닫힘과 확인 불가는 WARN, 복구는 INFO이며 `reason`에 위 값을 기록한다.

`GET session`의 응답 시각은 서버 UTC Instant이며 PWA의 표시 및 재확인 예약에 사용한다. 시각 경계의 최종 판단은 서버에서 수행한다. [인증 API](../api/authentication.md#세션기기) · [운동 세션](../api/workout-sessions.md#공개-체험-계정의-운동-세션)

## 쿠키와 프로필

`SESSION`은 host-only, Path `/`, **HttpOnly**, SameSite=Lax다. URL rewriting을 사용하지 않는다.
익명 쿠키는 브라우저 세션 쿠키이며, 인증 성공 후에는 남은 절대 수명 이내의 Max-Age/Expires를
갖는 영속 쿠키로 바뀐다. PWA 재시작 후에도 쿠키와 DB 상태가 유효하면 같은 세션을 재사용할 수 있다.
이는 브라우저/사용자의 쿠키 삭제까지 막는 영구 보존 보장이 아니다.

기본/운영/HTTPS 설정은 **Secure=true**다. `local`의 `overload.session.cookie.secure=false`만
iPhone LAN HTTP 개발에 사용할 수 있다. local이 아닌 프로필에서는 false 설정을 무시하고 Secure를
강제한다. `local`과 `production`/`prod`를 함께 켠 경우도 Secure를 강제한다.
ID 회전/재인증 시 쿠키를 다시 발급해도 남은 기간으로 제한한다. 로그아웃은 Max-Age=0으로 제거한다.
Vite host/3000/strictPort/API proxy는 변경하지 않았다. 실제 배포·신뢰할 프록시 설정은 이번 범위 밖이다.

<a id="프론트가-향후-지킬-csrf-계약"></a>

## 프론트 CSRF 계약

HttpSessionCsrfTokenRepository와 기본 XOR/BREACH 보호를 유지한다. 읽기 가능한 XSRF 쿠키를 도입하지 않았다.
인증 쿠키는 JavaScript가 읽지 않는다. 토큰은 다음 순서로 다룬다:

1. 동일 origin `/api/v1/auth/csrf`를 GET한다. 세션 쿠키를 함께 보내고 JSON의 headerName/token을 얻는다.
2. POST/PUT/PATCH/DELETE 등 변경 요청에 반환된 헤더명(현재 `X-CSRF-TOKEN`)과 토큰을 보낸다.
3. 로그인·재인증·로그아웃 성공 뒤에는 이전 토큰을 버리고 GET으로 새 토큰을 얻는다.
4. 401이면 인증이 필요하다. 403/CSRF_INVALID면 새 토큰을 조회하되 실제 변경 성공으로 표시하지 않는다.

응답은 no-store다. 토큰을 URL·로그에 넣지 않는다. 쿠키와 같은 origin 세션에 바인딩된 토큰이며,
CSRF 필터를 `/api/**` 전체에서 제외하거나 프론트에서 세션 쿠키를 인증 증명으로 재구성하지 않는다.
새 로그인 endpoint도 로그인 CSRF 방어와 신원 검증을 모두 유지해야 한다.

<a id="v3와-검증"></a>

## 세션 테이블과 검증

`SPRING_SESSION`과 `SPRING_SESSION_ATTRIBUTES`는 Spring Session의 공식 PostgreSQL DDL이며 Flyway만 스키마를 관리한다(`spring.session.jdbc.initialize-schema=never`).

통합 테스트는 실제 PostgreSQL·HTTP·HTTPS와 CookieManager를 쓰고 가짜 세션으로 통과시키지 않는다. 서버 재시작 뒤 세션 재사용, 90일·10분 경계, 쿠키 속성, CSRF 재발급, 세션 고정과 로그아웃 뒤 재사용 거부를 확인한다. 시험용 로그인 경로는 `src/test`에만 있고 boot jar에 들어가지 않는다.

## 공식 근거

- [Boot 4.1.2 Spring Session 스타터와 설정](https://docs.spring.io/spring-boot/reference/web/spring-session.html)
- [고정 BOM 좌표](https://docs.spring.io/spring-boot/appendix/dependency-versions/coordinates.html)
- [Spring Security 7.1 CSRF / JavaScript 토큰 조회·갱신](https://docs.spring.io/spring-security/reference/servlet/exploits/csrf.html)
- [Spring Session JDBC 구성](https://docs.spring.io/spring-session/reference/configuration/jdbc.html)
- [Spring Session 4.1.1 PostgreSQL 공식 스키마](https://github.com/spring-projects/spring-session/blob/4.1.1/spring-session-jdbc/src/main/resources/org/springframework/session/jdbc/schema-postgresql.sql)

## 관리자 인증과 권한 · V84/V85

관리자와 사용자 인증은 각각 OVERLOAD_ADMIN_SESSION 및 SESSION 쿠키와 JDBC 기기 멤버십의 인증 범위로 분리한다. 관리자 API는 설정된 원본 Host·Origin과 현재 활성 운영 역할을 확인한다. 관리자 권한은 사용자 API의 등급과 분리하고, 사용 중지 계정의 기존 기기 세션과 새 로그인 모두를 차단한다. 로그인 이메일 OTP 재인증 및 세션 회전은 기존 바인딩을 사용한다. Google 관리자 로그인은 별도 등록 콜백을 사용하며 신규 계정을 생성하지 않는다.

관리자 세션은 로그인 후 12시간의 절대 만료와 마지막 요청 후 30분의 미사용 만료를 적용한다. 절대 만료는 세션 메타데이터·쿠키·저장소 TTL에 함께 반영하고, 두 기한 모두 `auth_device_sessions`의 관리자 범위 행에서 요청마다 확인한다. 인증번호 요청 응답은 관리자 여부를 구분하지 않으며 로그인·로그아웃은 활동 기록에 남긴다.

회원의 역할·이용 상태는 독립 복원 AUTH 증명에 연결한다. 운영 보관·프록시 공개 경계와 실제 외부 OIDC 검증은 운영 준비에서 별도로 확인해야 한다. [관리자 API](../api/admin.md)
