# 인증·세션 HTTP API

업무 요청은 현재 `SESSION` 쿠키의 principal로 계정과 권한을 확인한다. 쓰기는 같은 세션에서 발급받은 CSRF 토큰을 보낸다. OTP 요청과 검증도 익명 CSRF 세션이 필요하다. 보호 요청에 익명이면 `401 AUTHENTICATION_REQUIRED`, 인증된 요청의 토큰 불일치는 `403 CSRF_INVALID`, 정책상 금지는 `403 ACCESS_DENIED`다. 세션 회전 뒤에는 CSRF를 다시 읽는다. 요청 ID와 일반 오류 계약은 [API 인덱스](README.md#공통-http-계약)를 따른다.

[가이드 상태](guide-states.md)는 기존 세션을 사용한다. 로그인 응답에 상태를 넣거나 가입 시 상태 행을 생성하지 않는다. PATCH의 예상 사용자와 principal이 다르면 `409 GUIDE_OWNER_MISMATCH`다.

## 세션·기기

| 메서드와 경로 | 요청 | 성공 |
| --- | --- | --- |
| `GET /api/v1/auth/csrf` | 익명 또는 인증 세션 | `200 {headerName,token}`. `headerName`에 해당하는 헤더로 토큰을 제출한다. |
| `GET /api/v1/auth/session` | 현재 인증 세션 | `200 {userId,tier}`. 공유 공개 체험은 `publicDemo:true,deviceId,checkedAt,idleExpiresAt,absoluteExpiresAt`를 추가한다. `tier`는 `TEST`, `FREE`, `PLUS` 중 하나다. |
| `POST /api/v1/auth/public-demo/activity` | 공개 DEMO 인증·CSRF, `{deviceId}` | `200 {deviceId,checkedAt,idleExpiresAt,absoluteExpiresAt}`. 현재 기기·유효 기한을 확인하며 서버 활동 시각은 최소 10초 간격으로 갱신한다. 현재 기기가 ACTIVE 운동을 편집하면 `idleExpiresAt`은 `absoluteExpiresAt`과 같다. 일반·내부 계정은 403, 만료 또는 다른 기기 요청은 401. |
| `POST /api/v1/auth/logout` | CSRF, 본문 없음 | `204`. Spring Security가 현재 세션을 종료하고 연결된 기기 세션을 정리한다. |
| `GET /api/v1/auth/devices` | 인증, query·body 없음 | `200 {userId,currentDeviceId,devices}`. 현재 기기를 확인할 수 없으면 `currentDeviceId=null`이다. |
| `PATCH /api/v1/auth/devices/current` | `{executionEnvironment}`. `BROWSER` 또는 `STANDALONE` | `204`. 요청의 현재 기기 관찰값을 같은 값이면 그대로 둔다. |
| `POST /api/v1/auth/devices/logout` | `{scope,deviceId?}`. `DEVICE`에서만 UUID 필수. `OTHERS`는 현재 기기 제외, `ALL`은 포함 | `200 {userId,revokedDeviceCount,revokedSessionCount,currentSessionRevoked}`. 현재 세션까지 종료되면 응답의 불리언으로 확인한다. |

기기 항목의 `status`는 `SIGNED_IN`이다. `os,browser,deviceType,executionEnvironment`는 알 수 없으면 `null`이다. `deviceId,current,loginStartedAt,lastAuthenticatedAt`도 반환한다. 로그인 유지 및 공개 체험의 기기·신원 관리 제한과 현재 기기 로그아웃 보호는 [서버 세션·기기 계약](../engineering/security-session.md#로그인-기기와-원격-종료)을 따른다.

## 이메일 로그인·재인증·신원

공개 체험은 전용 환경 플래그와 예약 계정의 활성을 확인한다. 일반 주소는 `403 ACCESS_DENIED`, 비활성 환경과 확인할 수 없는 예약 계정은 `503 PUBLIC_DEMO_UNAVAILABLE`, 기존 로그인 상태는 `409 LOGOUT_REQUIRED`다. 전용 시도 예산 초과 시 기존 `429 OTP_RATE_LIMITED`와 `Retry-After`를 사용한다. 로그인 이메일 소유 증명은 발급하지 않는다.

이용 중 공개 체험이 닫힌 것이 확인되면 해당 로그인을 종료하고 `401 PUBLIC_DEMO_UNAVAILABLE`로 응답한다. 상태를 읽지 못한 일시적 장애는 로그인을 유지하고 `503 SERVICE_UNAVAILABLE`로 응답한다. [처리 기준](../engineering/security-session.md#공개-체험이-닫혔을-때)

| 메서드와 경로 | 요청 | 성공 |
| --- | --- | --- |
| `POST /api/v1/auth/email-otp/request` | `{email,signupDocuments}` | `202 {status:"ACCEPTED",challengeId}`. 지정 로컬 응답은 `localCode:true`를 추가할 수 있다. |
| `POST /api/v1/auth/public-demo/login` | 익명 CSRF와 `{email:"demo@overload.test"}` | `204`, 회전된 인증 쿠키. 세션 조회에서 TEST와 서버 발급 기기 ID를 확인한다. |
| `POST /api/v1/auth/email-otp/verify` | `{email,challengeId,code,deviceId}` | `204`, 회전된 인증 쿠키. |
| `GET /api/v1/auth/identities` | 현재 인증 세션 | `200 {identities:[{id,provider}]}`. `provider`는 `email` 또는 `google`이다. |
| `POST /api/v1/auth/reauth/email/request` | `{}` | `202 {status:"ACCEPTED",challengeId}`. 지정 로컬 응답에만 `localCode:true`가 가능하다. |
| `POST /api/v1/auth/reauth/email/verify` | `{challengeId,code}` | `204`, 회전된 인증 쿠키. |
| `POST /api/v1/auth/reauth/email/cancel` | `{challengeId}` | `204`, 현재 세션·주소의 해당 미완료 코드 폐기 |
| `GET /api/v1/auth/reauth/email/contact` | 현재 인증 세션 | `200 {status:"VERIFIED",maskedEmail,emailProof?}`. 증명에는 verifiedAt, checkedAt, expiresAt, valid 포함 |
| `POST /api/v1/auth/reauth/email/change/request` | `{email}` | `202 {status:"ACCEPTED",challengeId}` |
| `POST /api/v1/auth/reauth/email/change/verify` | `{email,challengeId,code}` | `204`, 로그인·재인증 주소 변경과 현재 세션 회전 |
| `POST /api/v1/auth/reauth/email/change/cancel` | `{}` | `204`, 현재 세션의 미완료 변경 폐기 |
| `POST /api/v1/auth/identities/google/unlink` | `{identityId}` | `204`, 자기 계정의 지정 Google만 해제 |

일반 회원에게 필수 EMAIL 1개와 선택 Google 최대 1개를 제공한다. 별도 이메일 등록, EMAIL 연결·해제·교체, Google CONTACT는 삭제했다. 변경·연결·해제에는 현재 계정·세션·이메일에 유효한 10분 소유 증명이 필요하다. 변경은 기존 주소 증명과 새 주소 OTP를 모두 확인하고 이전 주소로 알린다. `409 EMAIL_UNCHANGED`, `409 EMAIL_UNAVAILABLE`, `403 EMAIL_OWNERSHIP_PROOF_REQUIRED`를 구분한다. OTP는 숫자 6자리 문자열, ID는 UUID다. 일반 발급의 requestWait은 retryAt과 checkedAt으로 계산한다. `401 OTP_INVALID`는 세션 만료와 다르다. `429 OTP_RATE_LIMITED`는 Retry-After를 따른다.

### 이용 정지 안내

정지된 회원이 인증을 마치면 로그인 대신 사유를 받는다. 인증하기 전에는 정지 여부를 알리지 않는다. 인증번호 요청은 다른 주소와 같은 `202`이고, 틀린 번호는 `401 OTP_INVALID`다.

| 로그인 방법 | 응답 |
| --- | --- |
| 이메일 인증번호 | `403 {code:"ACCOUNT_SUSPENDED",reason}` |
| Google | 로그인 실패 주소에 `?google=suspended&reason={reason}`을 붙여 이동 |
| Google 추가 이메일 인증 | `POST /api/v1/auth/google/signup/verify`에서 `403 {code:"ACCOUNT_SUSPENDED",reason}` |

`reason`은 `POLICY_VIOLATION`, `USER_REQUEST`, `OPERATIONS` 중 하나다. 관리자가 마지막 정지에서 고른 사유가 앞의 두 값이 아니거나 기록이 없으면 `OPERATIONS`다. 관리자 로그인에서는 정지를 구분하지 않고 일반 실패로 응답한다.

## Google 브라우저 플로우

| 목적 | 시작 | 고정 콜백 |
| --- | --- | --- |
| 로그인 | `GET /oauth2/authorization/google?deviceId={UUID}&termsVersion=1.0&privacyNoticeVersion=1.0` → 302 | `/login/oauth2/code/google` |
| 연결 | 인증 세션·CSRF 헤더로 본문 없는 `POST /oauth2/link/google` → `200 {authorizationUrl}` | `/login/oauth2/code/google-link` |
| 실험용 재인증 | 별도 플래그의 `POST /oauth2/reauth/google` | `/login/oauth2/code/google-reauth` |

PWA는 LINK 응답의 HTTPS Google 인가 주소를 확인하고 최상위 탐색한다. 로그인 성공·실패는 설정된 /auth/complete 또는 /auth/failed, 연결 결과는 /account/link/complete 또는 /account/link/failed로 돌아간다. 인증 여부와 연결 결과는 서버에서 재조회한다. 익명 추가 인증은 /auth/complete?google=signup으로 구별한다. 고정 PWA 복귀 미설정 시 해당 상태 API로 복귀한다.

### Google 가입 보류와 기존 계정 연결

기존 신원은 issuer와 sub로만 조회한다. 처음 본 Google의 검증된 Gmail 또는 email_verified와 비어 있지 않은 hd가 있는 Workspace 주소는 미점유 시 즉시 EMAIL과 함께 등록한다. 이미 점유된 경우 기존 회원의 등록 주소에 대한 OTP와 명시적 연결 의도가 필요하다. 외부·미확인·누락 주소는 직접 입력과 OTP를 요구한다. 다른 Google을 가진 계정 또는 예약 계정으로 추가 연결할 수 없다.

| 익명 세션 경로 | 요청 | 응답 |
| --- | --- | --- |
| `GET /api/v1/auth/google/signup` | 같은 브라우저 | `200 {attemptId,link,maskedEmail}`. link가 참이면 기존 주소 고정 |
| `POST /api/v1/auth/google/signup/request` | `{attemptId,allowLink:true,email?}` | 주소 직접 입력 시에만 email 지정. `202 {status:"ACCEPTED",challengeId}` 및 발급 대기 정보 |
| `POST /api/v1/auth/google/signup/verify` | `{attemptId,challengeId,code}` | `204` 후 세션 재조회 |
| `POST /api/v1/auth/google/signup/cancel` | `{attemptId}` | `204`. 해당 세션의 해당 시도만 삭제 |

10분간 유효한 시도에 Google 신원·기기·로그인 세대·문서·대상 계정을 결합한다. 브라우저가 달라지거나 취소·만료·소유권 경합 시 재시작한다. `409 GOOGLE_SIGNUP_EXPIRED`는 현재 시도로 완료할 수 없다는 뜻이다. 일반 로그인 코드를 재사용할 수 없다. 가입이 확정되기 전에는 인증 principal과 회원 기본 데이터가 없다.

## 최초 가입의 약관 동의 및 개인정보 처리방침 고지

이메일 발급 요청은 화면에 표시한 `signupDocuments: { termsVersion, privacyNoticeVersion }`를 보낸다. 서버는 두 버전을 발급 ID 및 익명 세션에 묶는다. Google 인가 시작은 같은 이름의 query 파라미터를 사용하며 두 버전은 OAuth 요청 상태에 묶이고 콜백 query에서 읽지 않는다. 이 릴리스의 두 버전은 `1.0`이다. 버전이 없거나 현재 버전과 다르면 새 계정을 만들 수 없다. 이메일은 `409 SIGNUP_DOCUMENTS_REQUIRED`를, Google은 기존 실패 복귀를 사용한다.

최초 가입에만 계정 UUID, 이용약관 동의 버전·시각, 개인정보 처리방침 고지 버전·시각을 계정 생성과 한 거래에 기록한다. 두 시각은 같은 화면의 계속 동작을 서버에서 받은 UTC 시각이다. 로그인에서는 이전 값을 갱신하지 않는다. 검수용 내부 프로비저닝과 공개 DEMO 로그인에는 개인 회원의 가입 기록이 생기지 않는다. 개인정보 처리방침 고지는 개인정보 처리 동의와 별개다.
