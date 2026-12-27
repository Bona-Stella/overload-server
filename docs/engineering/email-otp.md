# 이메일 OTP 로그인·Resend (Task 007-1C-2)

이메일 OTP 발급·검증·계정 프로비저닝·JDBC 인증 세션 경로를 구현했다.
실메일은 기본 비활성화다. 1C-2 자동화는 fake sender와 로컬 Resend HTTP 스텁을 사용했고,
후속 1C-2-LIVE에서 별도 승인한 실발송·수신·PostgreSQL 로그인을 검증했다.
Google OIDC 서버는 [1C-3A](google-oidc.md)로 추가했다. 인증된 사용자용 이메일 재인증은
[1C-3B-1 별도 계약](email-reauthentication.md)을 따른다. 아래의 소비·프로비저닝 경계는 LOGIN 경로의 계약이다.
로그인은 인증된 EMAIL 신원을 [재인증](reauthentication-email.md)에도 사용한다. 일반 LOGIN과 Google 가입용 OTP는 발송 제한을 공유하고 검증 바인딩은 분리한다.

지정 카탈로그 개발 계정의 현행 예외는 [공통 이메일 OTP](#지정-카탈로그-개발-계정의-공통-이메일-otp)를 적용한다.

V62부터 LOGIN OTP는 발급 시점의 세대를 저장하며, 실제 OTP 소비 결과를 계정 확인에 전달한다. 발급 세대 또는 그 이전에 연결된 신원이 유지되면 다른 회원이 탈퇴해도 로그인할 수 있다. 신원 미귀속으로 신규 가입이 필요하고 그 사이 탈퇴가 커밋되었거나, 현재 신원이 발급보다 뒤 세대에 연결된 경우 기존 `401 OTP_INVALID`를 반환하고 새 OTP를 요구한다. 계정에 귀속된 챌린지와 claim은 탈퇴 트랜잭션에서 삭제하고 공용 주소·IP 제한은 보존한다. [회원 탈퇴와 DB 잠금](../database/schema.md#account-withdrawal-data)

## HTTP 계약

모든 POST는 기존 GET `/api/v1/auth/csrf`에서 얻은 `X-CSRF-TOKEN`과 같은 세션 쿠키가 필요하다.
EMAIL_LOGIN_ENABLED는 기본 true다. 명시적으로 false이면 LOGIN request/verify는 503 EMAIL_LOGIN_UNAVAILABLE이며
공통 REAUTH/CONTACT_CHANGE는 이 플래그로 끄지 않는다. 마지막 로그인 수단 보호는 실제 로컬 ready도 확인한다.
로그인과 가입 보류 경로에 익명 POST 접근을 허용하며 CSRF 제외는 추가하지 않았다.
이미 인증된 세션에서는 이메일과 관계없이 **409 LOGOUT_REQUIRED**다. 사용자를 암묵적으로 교체하거나
이 경로를 계정 연결·재인증으로 사용하지 않는다.

| 경로 | 요청 JSON | 성공 |
|---|---|---|
| POST /api/v1/auth/email-otp/request | `{email, signupDocuments}` | 202 `{status:"ACCEPTED", challengeId}` |
| POST /api/v1/auth/email-otp/verify | `{email, challengeId, code, deviceId}` | 204, 새 인증 세션 쿠키 |

challengeId는 발급 UUID다. code는 선행 0을 유지하는 **6자리 문자열**이다. deviceId는 필수 브라우저 기기 UUID이며 V51 로그인 멤버십에 사용한다. 계정은 OTP 검증 결과에서 정한다. [기기 세션](security-session.md#로그인-기기와-원격-종료)
응답에는 OTP/이메일/계정 존재 여부를 넣지 않는다. 이메일은 도메인만 소문자화하고 로컬 부분의
대소문자·점·플러스 태그를 보존한다. 공백 제거·Gmail 별칭 정리·Google 자동 병합은 하지 않는다.

오류는 no-store JSON `{code}`다. 발급 제한과 예약 이후 일부 발송 오류에는 `requestWait`도 제공한다.

| 상태 | code / 의미 |
|---|---|
| 400 | INVALID_REQUEST: JSON/입력 형식 오류 |
| 401 | OTP_INVALID: 오답·없는/만료/이전/소비된 발급·다른 브라우저, 같은 일반 응답 |
| 401 | AUTHENTICATION_REQUIRED: 기존 필터의 익명 CSRF 실패·보호 경로 접근 |
| 403 | CSRF_INVALID: 인증된 요청의 기존 CSRF 실패 |
| 409 | LOGOUT_REQUIRED: 기존 인증 세션을 먼저 명시적으로 로그아웃해야 함 |
| 429 | OTP_RATE_LIMITED, Retry-After 초 제공 |
| 503 | OTP_UNAVAILABLE: 설정/발송/DB/계정/세션 저장 문제, 성공으로 간주하지 않음 |

일반 202는 메일 제공자 요청 수락과 DB 활성화를 의미한다. 전용 로컬 계정은 별도 챌린지의 DB 활성화가 끝나면 202와 `localCode: true`를 받는다. 프런트엔드는 이 필드를 받았을 때 설정된 코드를 안내하고 즉시 다시 요청할 수 있게 한다.
`requestWait`은 `kind` (`RESEND_COOLDOWN` 또는 `REQUEST_LIMIT`), `retryAt` (재요청 가능 시각), `checkedAt` (응답 계산 시각)을 제공한다. 두 시각은 ISO 8601 UTC다. 일반 발급의 `202`와 발급 단계 `429`는 재전송 간격, 발급 버킷, 오답 누적 제한 중 가장 늦게 끝나는 시각을 반환한다. 검증 단계의 `429`는 기존 `Retry-After`를 유지한다. 코드는 로그인, 이메일 재인증·변경 발급에 같은 계약을 적용한다.

없는 challenge와 오답에도 HMAC 계산·상수시간 비교를 수행한다. SQL/네트워크까지 완전히 같은
응답 시간을 보장하지는 않는다. OTP 확인 전에는 계정 존재를 조회하지 않는다.

## 정책·기술 제한값

SecureRandom의 `nextInt(1_000_000)`으로 균등 생성한다. 유효 **5분**, 재발송 **최소 60초**,
오답 **최대 5회**다. 서버 시각은 밀리초로 통일해 PostgreSQL 반올림의 경계 차이를 제거했다.
정확한 만료부터 거부하고 정확히 60초부터 재전송이 가능하다(다른 제한도 통과해야 함).
새 발급은 이전 PENDING/ACTIVE를 폐기하지만 실패 예산을 초기화하지 않는다.
발급별 오답도 별도로 5회 제한해 관찰 기간 경계를 넘겨 같은 코드를 더 추측할 수 없다.
목적은 서버·DB에서 LOGIN으로 고정한다.

다음은 소규모 MVP용으로 선택한 **기술 기본값**이며 실제 사용량 검증 후 별도로 조정할 수 있다:

| 구분 | 제한 / 관찰 기간 |
|---|---|
| 이메일+LOGIN 발급 요청 | 5회 / 1시간 |
| IP+LOGIN 발급 요청 | 20회 / 1시간 |
| 이메일+LOGIN 검증 요청 | 20회 / 15분 |
| IP+LOGIN 검증 요청 | 100회 / 15분 |
| 이메일+LOGIN 오답 누적 | 5회 / 30분, 재전송 후에도 유지 |
| 개별 발급 오답 | 최대 5회, 관찰 기간이 바뀌어도 복구되지 않음 |

공개 체험 로그인은 인증 코드가 없으므로 IP별 20회 / 15분만 적용한다. 전체 이용자가 함께 쓰는 한도는 한 사람이 모두의 체험을 막을 수 있어 두지 않는다. 운영에서 실제 이용자 IP로 나뉘려면 `AUTH_TRUSTED_PROXY_IPS`가 필요하다.

고정 창 제한은 PostgreSQL에 저장하므로 재시작으로 초기화되지 않는다. IP 예산이 먼저 소진된
요청은 해당 IP 버킷 검사 뒤 429를 반환한다. 해제 시각 계산에는 활성 주소 제한과 가드를 읽기 전용으로 확인하며, 주소 예산 소비·가드 잠금·챌린지 생성은 생략한다.

WORK 02-H 점검. 발급은 이미 발급된 코드의 검증 예산과 독립이다. 정상 발급 및 제공자 실패는 예약 이전의 발급 버킷 증가를 보존한다. 재발송 간격 안의 429도 IP·주소 버킷의 남은 예산을 소비하며, 이미 상한인 버킷은 더 증가하지 않는다. 형식·CSRF 거절이나 발송 준비 실패가 발급 트랜잭션에 진입하기 전이면 버킷을 소비하지 않는다. 일반 LOGIN과 Google 추가 가입 OTP는 LOGIN 발급·검증 범위를 공유하고 시도별 바인딩은 분리한다. REAUTH는 소유자·주소, CONTACT_CHANGE는 소유자와 새 수신 주소의 발급 버킷을 각각 사용하며 목적별 IP·검증 범위를 분리한다. CONTACT_CHANGE의 검증은 소유자 범위다. 공통 4175/4176은 Spring에 대한 루프백 프록시이며 신뢰 IP 헤더를 사용하도록 설정되지 않았으므로 실제 계정별 IP 발급 제한은 공통 루프백 버킷을 공유한다.

공통 로그에서 2026-12-22 17:07:13 KST의 제공자 422/앱 503, 17:07:23의 429, 17:08:35의 422/503, 17:22:51 및 17:30:22의 제공자 200/앱 202를 확인했다. 두 성공 발급 뒤 각각 검증 204도 확인됐다. 최초 요청부터 1시간의 종료는 18:07:13이며 마지막 발급에서 36분 51초 남는다. 이는 39초 경과 시 36분 12초 안내와 일치한다. 로그는 수신 주소나 제한 키를 남기지 않아 해당 다섯 요청이 하나의 이메일 버킷에 속했는지는 DB 조회로 추가 대조할 범위다. 제공자 수락 건수와 사용자가 수신한 메일 수는 각각 판단한다.
로컬 직접 접속은 연결 IP를 사용한다. 운영은 `AUTH_TRUSTED_PROXY_IPS`에 등록된 Caddy 연결에서
단일 검증 IP를 요구한다. 운영 필터는 이 조건을 충족하지 못한 요청을 OTP 처리 전에 403으로 거절한다.
[배포 프록시 계약](auth-deployment.md#tls와-프록시)

## V4·상태·잠금

V1~V3는 불변이다. V4는 네 테이블만 추가한다:

- email_otp_limits: 이메일 식별 해시+목적 PK, 현재 발급 포인터·발급 시각·오답·실패 창.
- email_otp_challenges: 발급 UUID·목적·이메일 제한 HMAC·브라우저 nonce 해시·32바이트 HMAC verifier·오답·상태·시각. V72부터 수신 주소를 저장하지 않는다.
- email_otp_rate_limits: 용도별 식별 해시+LOGIN PK, 창 시작·요청 횟수.
- email_otp_login_claims: 브라우저 nonce 해시 PK·발급 UNIQUE/FK, 같은 익명 브라우저의 병렬 소비 제한.

현재 포인터는 같은 이메일/목적 발급만 참조하는 복합 FK다. 상태·오답·시각·목적 CHECK와 만료 인덱스가 있다.
IP 버킷은 SHA-256 식별값을 쓴다. 이메일 버킷과 가드는 검색용 HMAC에서 목적별로 파생하고
OTP 검증값은 독립 OTP 키로 계산한다. 재인증에서 이메일 원문이 필요한 시점은 실제 발송 준비 단계다.

발급은 짧은 DB 트랜잭션에서 IP→이메일 버킷→이메일 목적 행을 같은 순서로 잠그고, 이전 코드 폐기·
PENDING/HMAC/쿨다운을 커밋한다. **열린 쓰기 트랜잭션 없이** 메일을 보낸 뒤 다시 이메일 행을 잠근다.
명확한 수락 이후에도 현재 발급·만료 전인 경우만 ACTIVE다. 늦은 수락이 이전 코드를 되살리지 않는다.
실패/timeout/불확실한 수락은 FAILED, 프로세스 중단/DB 활성화 실패는 PENDING으로 남을 수 있으며 모두 검증 불가다.
60초 이후 새 발급으로 복구하고 기존 intent는 자동 재전송하지 않는다.

검증은 같은 이메일 잠금에서 ACTIVE·만료·브라우저·예산·HMAC을 확인하고 브라우저 claim과 CONSUMED를
함께 커밋한다. 소비 verifier는 32바이트 0으로 덮어쓴다. 병렬 같은 코드 검증은 한 건만 통과한다.
실패 횟수와 차단도 커밋하여 예외 롤백으로 지워지지 않는다.

검증 소비가 먼저 커밋됐다면 그 요청은 유효한 증명을 확보한 것이다. 재전송이 먼저 커밋되면 이전 코드가 거부된다.
별도 새 코드/브라우저의 정상 로그인까지 다중 기기 금지 정책으로 바꾸지는 않는다.

## 계정·세션 경계와 실패 복구

소비 커밋 후 **외부 트랜잭션 없이** 기존 AccountProvisioningService(REQUIRES_NEW)를 호출한다.
전체 소비·계정·세션이 하나의 트랜잭션이라는 주장은 하지 않는다. 서비스가 외부 트랜잭션 안에서 호출되면 거부한다.
계정 성공 뒤 익명 JDBC 세션을 무효화하고 새 primary key의 세션에 기존 세션 서비스를 적용한다.
늦은 익명 요청이 회전된 인증 ID를 덮어쓰는 경합을 피한다.

`spring.session.jdbc.flush-mode=immediate`와 **저장소 재조회**로 실제 SecurityContext·계정·메타데이터를
확인한 뒤에만 204를 반환한다. 채택 버전은 일부 속성 무결성 오류를 동시 삭제로 간주해 생략할 수 있으므로
단순 save/메모리 속성만으로 성공을 판단하지 않는다. 즉시 저장은 세션 DB 쓰기가 늘어나는 선택이다.
1C-3A에서 이 저장·재조회 경로를 VerifiedSessionLogin으로 공용화하고 저장 메타데이터 전체 일치를 확인한다.

- 계정 실패: 기존 계정/seed 원자적 트랜잭션은 롤백하고 브라우저 claim을 해제한다.
  **소비 코드를 되살리지 않는다.** 쿨다운 후 새 OTP로 재시도한다.
- 세션 저장 실패: 503과 Context 제거·세션 무효화. 계정은 완전하게 생성됐을 수 있다.
  새 CSRF와 새 OTP로 재시도하면 기존 계정을 재사용한다.
- 소비 직후 프로세스 중단: 계정 생성은 완료/미완료일 수 있다. 익명 세션에 claim이 남아 있다면
  CSRF를 얻어 기존 POST logout으로 익명 세션을 폐기한 뒤 새 OTP로 복구한다.
- 응답 유실: 같은 코드로 중복 로그인하지 않는다. 인증 여부가 불확실하면 새 CSRF/명시 로그아웃으로
  브라우저를 정리하고 새 OTP를 사용한다. 기존 UUID·generation·개인 편집·seed는 유지한다.

## 임시 인증 데이터 자동 정리

서버는 기존 Spring 스케줄러에서 매일 **서버 현지 시각 03:30**에 정리한다. 서버 Clock으로 시각을
한 번 잡고, 만료 시각에 도달한 LOGIN·REAUTH·CONTACT_CHANGE 챌린지를 삭제한다. 발송 중이거나 사용·폐기된
챌린지에도 기존 5분 만료 기준을 사용한다. 로그인 중복 방지 claim과 연결된 챌린지는 원래 익명
JDBC 세션의 브라우저 바인딩이 남아 있는 동안 보존한다. 세션이 정리된 뒤 다음 실행에서 활성
포인터, claim, 챌린지 순서로 참조를 정리한다.

이메일·목적별 제한 행은 참조하는 챌린지가 없고 재발송 대기와 실패 윈도우가 모두 끝났을 때 삭제한다.
IP·이메일 요청 및 검증 버킷은 해시 키만으로 요청/검증 용도를 구별할 수 없으므로, 최장 창인
시작 후 1시간을 공통 파기 기준으로 사용한다. 15분 검증 창의 동작과 60초·30분 제한은 그대로다.
새 요청과 정리가 경합해 만료된 제한 행이 사라지면 요청이 현재 창의 행을 다시 확보한다.

만료된 Google 가입 시도와 만료된 Google 바인딩 요청 속성도 함께 정리한다.
동시 변경으로 잠긴 데이터는 다음 실행으로 넘긴다. 실패 시 정리 트랜잭션을 롤백하며
로그에는 성공 여부와 삭제 건수만 기록한다. 계정, 검증된 대표 연락처, 세션, 보안 로그는
정리 대상으로 잡지 않는다. [세션 및 배포 설정](security-session.md#임시-인증-데이터-정리)

## 지정 카탈로그 개발 계정의 공통 이메일 OTP

PHASE 1-06은 `developer@overload.test`의 로그인과 대표 테스트 이메일 재인증에 같은 서버 설정의 6자리 코드를 적용한다. 발급과 재발급 모두 메일 발송, 일반 발급 카운터 및 재발급 대기시간을 적용하지 않는다. 로그인과 재인증의 목적·세션 바인딩, 챌린지 만료·1회 소비, 오답 및 검증 시도 보호는 적용한다. 이 예외는 기본 비활성이며 [전용 로컬 환경과 기존 계정 UUID](local-postgresql.md#phase-1-05-local-account)에만 적용한다.

내부 계정은 로그인으로 기존 이메일 신원을 확인하고 같은 주소로 재인증한다. 별도 재인증 코드를 소비하여 현재 세션에 `LOCAL_TEST` 증명을 발급한다. 민감 작업은 기존 최근 재인증·소유권·CSRF·최종 확인 조건을 적용한다. `LOCAL_TEST`는 해당 테스트 이메일만 증명하며 Google OAuth와 실제 외부 이메일 확인은 기존 계약을 사용한다. [로그인 이메일 재인증](reauthentication-email.md)

## 공개 체험 계정

`demo@overload.test`는 `POST /api/v1/auth/public-demo/login`으로 로그인한다. 전용 환경에서만 활성화하며 이미 연결된 예약 UUID의 TEST 계정을 확인한다. 익명 세션의 CSRF, 로그인 시도 제한, JDBC 세션 회전과 서버 발급 기기 UUID를 적용한다. 로그인에는 이메일 발송·OTP 발급·입력이 없고 이메일 소유권 증명이나 재인증 권한을 제공하지 않는다. [인증 API](../api/authentication.md#이메일-로그인재인증신원) · [전용 환경](local-postgresql.md#work18-public-demo)

## Resend·HMAC 설정과 실발송 승인

`OVERLOAD_RESEND_API_KEY`, `OVERLOAD_RESEND_FROM_EMAIL`, `OTP_HMAC_KEY`가 필요하고 live 활성화는 `OTP_EMAIL_ENABLED=true`다. WORK 16 Phase E는 Google 실연동 검수(3000/8080)에 OVERLOAD 전용 키를 공급하고 발신을 `OVERLOAD <auth@notify.comma.my>`로 설정했다. WORK 02-G의 공통 실행기는 명시적 `--live-email`에서 기존 승인한 키와 발신을 사용하고, 초기화된 developer 전용 검수 DB에서만 실발송 경로를 연다. 다른 공통 실행에서는 모의 발송을 사용한다. 실제 수신은 검수자가 앱에서 직접 요청해 확인한다. [공통 실행](../../../overload-pwa/scripts/review/COMMON-REVIEW.md#work-02-g-공통-실메일-검수)
기본 false이며 누락 시 성공을 가장하지 않는다. HMAC 키는 다른 자격정보와 공유하지 않는
**32바이트 이상 CSPRNG의 Base64**다. Git·채팅·로그에 출력하지 않는다.
키 변경 후 재시작하면 기존 발급 코드가 무효가 되지만 rate 식별자는 키와 독립적이므로 예산은 유지된다.
local은 기존 .env import를 사용한다. 발신 설정에는 따옴표·표시명 없는 주소를 넣고 키의 Base64 문자는 그대로 입력한다. WORK 02-G 실발송 후속에서 서버가 표시명을 추가한다는 계약을 공통 실행기에 적용했다. 실제 설정은 `auth@notify.comma.my`이며 발송 JSON의 from은 `OVERLOAD <auth@notify.comma.my>`다. 표시명이 이미 들어 있는 설정은 발송 준비 검사에서 거절한다.

실발송에는 Resend 계정·인증된 발신 도메인·발송 전용 최소 권한 키·승인된 수신자가 필요하다.
**실제 발송과 수신 검증은 별도 사용자 승인 후 진행한다.** 현재 이 외부 준비가 완료됐다고 주장하지 않는다.

새 SDK 대신 기존 Java 25 HttpClient/Jackson 3으로 HTTPS POST `https://api.resend.com/emails`를 사용한다.
connect 3초/request 5초, redirect·자동 재시도 없음. `Idempotency-Key: email-otp/<issuanceId>`를 보내며
같은 intent의 payload는 유지한다. Resend 키 보존은 24시간이다. 재시작 후 평문을 복구하는 큐는 없다.
401/403/422/429/5xx/timeout/불명확한 2xx는 OTP_UNAVAILABLE이며 provider 본문/인증 헤더를 노출하지 않는다.
2xx와 message id가 있어야 수락으로 인정하지만 최종 전달과는 다르다.

## 승인된 인증 이메일과 변경 알림

세 OTP와 로그인 이메일 변경 완료 알림은 [공통 레이아웃](../../src/main/resources/auth-email/layout.html)과 승인 문구를 사용한다. Resend 요청은 `html`과 같은 내용을 담은 `text`를 함께 보낸다. 공식 PNG는 `cid:overload-wordmark`와 Base64 첨부로 짝지으며, 이미지 차단 시 `OVERLOAD` 대체 텍스트가 있다. [Resend CID 계약](https://resend.com/changelog/embed-images-using-cid)

상세 정보는 서버가 받은 시간(KST), 신뢰 프록시를 반영한 요청 IP, 기존 기기 분류의 유형·OS·브라우저와 인식된 주 버전이다. 식별할 수 없는 항목은 **확인 불가**로 표시한다. 요청 헤더 원문과 별도 접속 이력은 저장하지 않는다. 변경 완료 알림에는 OTP 요청 시각 대신 주소 변경 확정 시각과 검증 요청의 접속 정보를 사용한다. [변경 알림 계약](reauthentication-email.md#대표-재인증-이메일-변경--work-16)

## 프론트 최소 연동 (이번에는 미수정)

동일 origin /api에 `credentials: 'include'`와 CSRF 헤더를 보낸다. request의 challengeId와 코드 문자열을
연결하고 재전송 버튼에 최소 60초 쿨다운을 적용한다. 429는 Retry-After 우선, 401은 code에 따라 구분,
403은 토큰 갱신, 409는 명시 로그아웃, 503은 새 코드 복구로 처리한다.
로그인/로그아웃 뒤 새 CSRF를 얻고 OTP를 영속 저장소·URL·콘솔에 기록하지 않는다.
`/__otp_test__/*`와 fake sender는 테스트 전용이며 프론트가 호출할 제품 API가 아니다.

1C-2 자동화에는 실제 iPhone/PWA·실메일·Google·운영 검증이 포함되지 않는다.
이메일 실수신/로그인은 별도 LIVE에서 확인했으며, Google 실브라우저·iPhone/PWA·운영 검증은 아직 하지 않았다.
Google 로그인은 [Google OIDC 안내](google-oidc.md)를 따릅니다.

- [Resend API](https://resend.com/docs/api-reference/emails/send-email)
- [Resend 멱등 키](https://resend.com/docs/dashboard/emails/idempotency-keys)
- [OWASP 인증·열거 방지·throttling](https://cheatsheetseries.owasp.org/cheatsheets/Authentication_Cheat_Sheet.html)
- [Spring Security 명시적 저장](https://docs.spring.io/spring-security/reference/servlet/authentication/session-management.html)
- [Session JDBC 4.1.1 속성 저장 오류 처리](https://github.com/spring-projects/spring-session/blob/4.1.1/spring-session-jdbc/src/main/java/org/springframework/session/jdbc/JdbcIndexedSessionRepository.java)
