# 인증 운영 배포

DNS-only 전환 후에는 브라우저가 HOMELAB Caddy에 연결하고 Caddy가 내부 Spring Boot로 전달한다. PostgreSQL과 독립 복원 보호 원장은 내부에 둔다. 외부 검수 호스트의 실제 전환 결과는 [운영 확인 기록](../../deploy/production/PRIVACY-AND-RECOVERY.md#dns-only-전환과-외부-공급자-고지)에 남긴다.

## TLS와 프록시

### 운영 책임

| 담당 | 범위 |
| --- | --- |
| HOMELAB | 기존 공통 Caddy의 설치·실행·사이트 설정, TLS 종료와 ACME 인증서 발급·자동 갱신, DNS·방화벽·외부 접근 제어, CI/CD와 실제 배포·롤백 |
| Backend | 내부 Spring 서비스와 신뢰 프록시 검증, 인증·권한·세션·CSRF, API 요청·동시 처리 및 OTP 제한, API와 운영 연동 계약 |

[Caddy 앱 라우팅 조각](../../deploy/production/Caddyfile.app)은 외부 운영 담당자가 기존 사이트 설정과 대조할 수 있는 참고용이다. 실제 리스너, TLS, ACME 및 DNS 설정은 HOMELAB 공통 구성에서 관리한다. 검수 환경의 독립 실행기는 [비공개 검수 안내](../../deploy/private-review/README.md)를 따른다.

### production 업스트림 계약

- HOMELAB은 기존 Caddy의 공개 인증서 체인, 자동 갱신, HTTP에서 HTTPS로의 리디렉션을 확인한다. Spring 앱·PostgreSQL·원장·Spring 관리 포트와 Caddy Admin API는 외부 공개 범위에서 제외한다. Caddy에서 `/actuator`, `/_ops`와 하위 경로는 404로 처리한다. 외부 uptime은 `/api/v1/health`를 사용한다. [Health와 접근 정책](../../../overload-pwa/docs/engineering/observability.md#일반-health와-내부-지표)
- 직접 연결에서는 Caddy가 소켓 상대 주소 `{remote_host}`로 `X-Overload-Client-IP`를 단일 값으로 덮어쓴다. NAT·컨테이너 포트 전달·IPv6에서 주소 보존을 검증한다. `CF-Connecting-IP`, `X-Real-IP`, `Forwarded`, `X-Overload-Management-Key`는 업스트림에서 제거한다. Caddy가 생성하는 `X-Forwarded-For`, `X-Forwarded-Proto`, `X-Forwarded-Host`는 Spring의 IP 판정에 사용하지 않는다. 전환 전에 Cloudflare 프록시를 사용하거나 해당 경로로 복귀할 때는 HOMELAB 설정의 Cloudflare 피어 및 Origin Pull 경계를 함께 검증한다. [Caddy 요청 주소](https://caddyserver.com/docs/caddyfile/concepts#placeholders) · [upstream 헤더](https://caddyserver.com/docs/caddyfile/directives/reverse_proxy#headers) · [Cloudflare Origin Pull](https://developers.cloudflare.com/ssl/origin-configuration/authenticated-origin-pull/)
- Spring은 `SPRING_PROFILES_ACTIVE=production`, `server.forward-headers-strategy=none`을 사용한다. `AUTH_TRUSTED_PROXY_IPS`에는 실제로 Spring에 연결하는 Caddy의 루프백 또는 전용 사설 IP 리터럴만 쉼표로 구분해 넣는다. 동일 호스트는 기본 루프백을 사용하고, 별도 네트워크는 `OVERLOAD_PRIVATE_BIND_ADDRESS`를 전용 사설 주소로 지정해 Caddy에서만 접근하게 한다.
- 신뢰된 Caddy 연결 또는 단일 유효 IP 리터럴 조건이 충족되지 않으면 Spring은 `403 ACCESS_DENIED`를 반환한다. 일반 요청 180건/10초, 인증 경로 40건/10초, 동시 처리 48건, 본문 6,000,000바이트와 OTP 계정·IP 제한을 적용한다. 공개 Caddy의 기존 본문 6,000,000바이트, 헤더 읽기 10초, 본문 읽기 30초, 유휴 30초 기준도 운영 설정에서 대조한다. [운영 트래픽 필터](../../src/main/java/com/overload/overload_server/http/ProductionTrafficGuard.java) · [OTP 제한](email-otp.md)
- Caddy는 같은 HTTPS 호스트에서 API와 OAuth 시작·콜백·오류 API를 Spring으로, 프론트 복귀 경로를 앱 셸로 전달한다. Google을 사용하면 `GOOGLE_REDIRECT_URI=https://<공개 호스트>/login/oauth2/code/google`과 Google Console 등록값을 일치시킨다. 기존 `AUTH_FRONTEND_RETURN_URI`, `AUTH_LINK_FRONTEND_RETURN_URI`는 같은 호스트의 고정 복귀 경로를 사용한다. Spring 운영 세션은 `Secure`, `HttpOnly`, `SameSite=Lax`를 적용한다. [Google OIDC](google-oidc.md) · [세션·CSRF](security-session.md)

### WORK 21 비공개 검수 패키지

HOMELAB 공통 Caddy에서 검수자의 Basic 인증, 검증한 이메일·내부 키 재기록, Spring 루프백, 일반 OTP·Google 경로 차단, 보호 응답 캐시 정책을 유지한다. `private-review`의 전용 인증은 `production`과 별도이고 WORK 20의 Spring IP별 필터는 `production` 및 `prod`에서 동작한다. 패키지 자체 Caddy는 독립 검수 환경에서 사용할 수 있다. [WORK 21 배포 확인](../../../overload-pwa/docs/engineering/reports/WORK21-PERFORMANCE-AND-LOAD.md#검증-및-산출물) · [비공개 검수 절차](../../deploy/private-review/README.md)

### HOMELAB 전환과 확인

1. HOMELAB은 활성 프로필, 현재 Caddy와 인입 정책, DNS와 복귀 계획을 확인한다. 공개 인증서·갱신, DNS·방화벽·Edge 제한을 기존 운영 절차로 점검한다. 외부 IPv4 및 게시한 IPv6에서 A/AAAA/CNAME과 브라우저의 HTTPS 및 API 경로를 대조한다. 이전 프록시 경로와 캐시된 DNS의 종료도 확인한다. [Cloudflare 프록시 상태](https://developers.cloudflare.com/dns/proxy-status/)
2. HOMELAB과 Backend는 실제 Spring 피어, 위조 전달 헤더, 비공개 포트와 관리 경로를 확인한다. `production`에서는 Health·세션·CSRF·OTP 제한과 활성 OAuth를, `private-review`에서는 인증 전 401, 인증 후 같은 계정 세션, OTP·Google 차단을 확인한다.
3. HOMELAB은 전환 뒤 공개 원본의 요청·연결 제한과 감시, API·OAuth·앱 셸·서비스 워커 캐시를 확인한다. 개인정보 고지를 확정할 때 HTTP/API 프록시 종료, 로그와 사본의 보유·파기, DNS와 실제 ACME 발급기관의 처리 범위를 기록한다. [외부 공급자 고지](../../deploy/production/PRIVACY-AND-RECOVERY.md#dns-only-전환과-외부-공급자-고지)

별도 PWA 산출물을 제공할 때 HOMELAB은 기존 해시 자산을 유지하면서 앱 셸과 Worker를 같은 릴리스로 배포한다. 정적 파일을 검증한 뒤 실제 Spring 실행 정의에서 `OVERLOAD_APP_LATEST_VERSION`을 맞춘다. 독립 검수 스크립트처럼 버전을 명시하는 실행 정의는 배포 쪽에서 해당 값을 갱신한다. [PWA 배포 순서](../../../overload-pwa/docs/engineering/pwa-updates.md#배포-순서)

### 1차 CI/CD 테스트 인증 설정

HOMELAB의 Spring 실행 환경에 [first-ci.env](../../deploy/production/first-ci.env)의 정책 값을 적용한다. 일반 PWA 프로덕션 빌드(`npm run build`)와 [공개 HTTPS 라우팅](../../deploy/production/Caddyfile.app)을 사용한다. 기존 비공개 검수 사이트에서 전환하는 경우 Caddy의 검수자 Basic 인증, 검수 신원 헤더 및 일반 인증 경로 차단 설정을 해제한다. 예약 developer 계정은 운영 프로필에서 신규 로그인과 기존 세션 접근이 차단된다. 공개 DEMO와 일반 Google OAuth·이메일 OTP 가입 및 로그인을 허용한다.

- `OVERLOAD_PUBLIC_DEMO_DATABASE`에는 배포 DB의 실제 이름을 지정한다. DB는 현행 Flyway V86과 표준 카탈로그 6판을 적용하고 독립 복원 원장을 연결한다. `baselineTraining`의 `maintain-production-demo --db=<DB 이름> --owner=demo@overload.test --account-id=19ba717d-5187-4386-bdaa-89945b66be68` 워커로 당일 기준 이력을 준비하고 자정 갱신을 운영한다. [DEMO 운영](../../deploy/production/PRIVACY-AND-RECOVERY.md#demo)
- `AUTH_TRUSTED_PROXY_IPS`, `OTP_HMAC_KEY`, 이메일 암호화·검색 키, `OVERLOAD_RESEND_API_KEY`, `OVERLOAD_RESEND_FROM_EMAIL`, `GOOGLE_CLIENT_ID`, `GOOGLE_CLIENT_SECRET`을 배포 환경에서 공급한다. `GOOGLE_REDIRECT_URI`와 `AUTH_FRONTEND_RETURN_URI`는 실제 HTTPS 앱 호스트의 `/login/oauth2/code/google`과 `/auth/complete`를 지정한다. 연락처·수단 연결 복귀 주소도 같은 호스트로 맞춘다.
- 배포 후 developer OTP 요청은 `503 EMAIL_LOGIN_UNAVAILABLE`, 당일 준비된 DEMO 로그인은 `204`와 TEST 세션, Google 시작은 `302`, 일반 이메일 로그인은 인증코드 수신과 제출 이후 `204` 및 일반 세션을 확인한다.

## 비밀·백업·회전

- Docker secret 파일에 독립적으로 생성한 Base64 32바이트 `EMAIL_AES_KEY`,
  `EMAIL_SEARCH_HMAC_KEY`, `OTP_HMAC_KEY`를 둔다. `EMAIL_AES_KEY_VERSION`은 양의 정수로 관리한다.
  Spring 컨테이너에서 파일명 그대로 읽을 수 있게 마운트하고
  `SPRING_CONFIG_IMPORT=configtree:/run/secrets/`로 읽는다. 임의 암호를 키로 사용하거나 Git·이미지·
  실행 인자에 값을 넣지 않는다. Resend·Google·DB 비밀도 같은 원칙을 적용한다.
- DB와 별도 위치에 버전별 키를 암호화해 백업하고 접근 권한을 제한한다. DB 백업 메타데이터에는
  키 버전과 짝이 되는 보관 식별자만 기록한다. DB 복원 후 동일 시점의 키 묶음으로 기동하고 격리 환경에서
  대표 연락처 발송과 가입된 EMAIL 신원 재로그인을 확인한다. 앱은 잘못된 키 묶음으로 새 계정을 만들기 전에
  시작을 거부한다. 키 사본이 모두 유실되면 그 키로 저장한 주소와 검색 관계를 복구할 수 없다.
- 교체 전 쓰기 트래픽을 차단하고 모든 Spring 인스턴스를 중지한다. 승인된 대상 DB의 백업과 이전 키 묶음을
  확보한다. 검색 키를 바꿀 때는 중지 후 **최소 1시간**을 기다려 OTP·실패·요청 제한을 소진한다.
  명령도 유효한 제한이나 가입 후보가 남아 있으면 중단한다. AES만 교체할 때는 같은 검색 키를 사용한다.
- `EMAIL_ROTATION_SECRETS_DIR`에 `OLD_` 및 `NEW_` 접두어가 붙은 AES 키·검색 키·버전 파일,
  그리고 `OTP_HMAC_KEY`·`spring.datasource.password` 파일을 둔다. DB 비밀번호는 Spring configtree의 정규 프로퍼티 파일명을 사용한다. DB URL과 사용자명은
  `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`으로 지정한다. 대상이 일치하는지 확인한 뒤
  `./gradlew rotateEmailKeys --args=--offline`을 실행한다. 이전 키 검증, 암호문 재작성, HMAC 재색인,
  새 키 검증은 한 트랜잭션이다. 검색 키 교체 시 만료 OTP와 제한 기록을 비우고 기존 이메일 소유 증명은
  새 검색 키와 불일치하므로 필요한 작업에서 이메일 재인증을 요구한다. 인증 세션은 서버에 남는다.
- 성공한 DB에는 새 키를 배포하고 재시작한다. 커밋 전 실패라면 이전 키로 기동한다. 교체를 되돌릴
  경우 일치하는 백업과 이전 키를 함께 복원한다. 사용자 삭제 자료의 재유입 여부를 확인한 뒤 트래픽을 연다.
  AES-GCM은 무작위 96비트 nonce와 128비트 인증 태그를 사용한다. 키를 재사용하는 모든 인스턴스와
  복원 환경을 합쳐 키당 암호화 작업이 2^32회에 도달하기 전에 교체하며 교체 이력을 관리한다.
  [NIST AES-GCM](https://csrc.nist.gov/pubs/sp/800/38/d/final)

Docker Compose에서 외부 파일을 연결하는 예다. 세 파일에는 서로 다른 키를 넣고 호스트에서
접근 권한을 제한한다. 키 파일과 비밀 없는 버전 설정을 같은 배포 변경으로 적용한다.

```yaml
services:
  server:
    environment:
      SPRING_CONFIG_IMPORT: configtree:/run/secrets/
      EMAIL_AES_KEY_VERSION: ${EMAIL_AES_KEY_VERSION:?configure the active version}
    secrets:
      - EMAIL_AES_KEY
      - EMAIL_SEARCH_HMAC_KEY
      - OTP_HMAC_KEY
secrets:
  EMAIL_AES_KEY:
    file: ${AUTH_SECRETS_DIRECTORY}/EMAIL_AES_KEY
  EMAIL_SEARCH_HMAC_KEY:
    file: ${AUTH_SECRETS_DIRECTORY}/EMAIL_SEARCH_HMAC_KEY
  OTP_HMAC_KEY:
    file: ${AUTH_SECRETS_DIRECTORY}/OTP_HMAC_KEY
```

## 배포 확인

WORK 02-F는 LOGIN·LINK 고정 콜백과 기존 CSP를 유지한다. CONTACT 복귀 설정이 필요 없다. V87 적용 전 EMAIL 누락·복수, 복수 Google, 분리 주소 불일치와 계정 간 중복을 확인한다. 충돌 시 자동 이관을 중단한다. 새 자산의 검증 이후 PWA 최소 지원 0.15.64을 적용한다. 운영 전환은 별도 승인 대상이다.

WORK 02-F-03은 HOMELAB 공개 테스트베드에도 같은 공개 DEMO 30분/2시간 정책과 활동 API를 적용한다. 진행 운동 중에는 2시간 만료만 적용한다. 다음 공개 배포에는 검증된 v0.15.66 이상의 번들과 해당 서버 최신·최소 지원 버전을 같이 공개한다. 이전 PWA의 DEMO 활동 보고 경로는 유지하지 않는다. 새 DB migration이나 회원·운동 IndexedDB 초기화는 필요 없다. 이전 90일 공개 체험 로그인은 새 2시간 메타데이터 검증에 따라 재로그인이 필요하다. 일반·내부 TEST의 세션 수명과 기존 운영 프록시·쿠키 보호, 일일 DEMO 갱신 조건을 그대로 적용한다. [세션 계약](security-session.md#work-02-f-03-공개-demo-로그인-만료)

- 운영에서 `local` 프로필과 두 고정 OTP 활성화 설정을 끈다. DB 계정과 백업의 읽기 권한을 제한하고
  배포·복원에 사용하는 백업을 암호화한다. V72는 평문 인증 데이터가 있는 DB를 거절한다. V1 검수에서는
  명시적으로 준비한 새 DB에서 마이그레이션·시드를 실행한다.
- Caddy 업스트림 응답의 `Cache-Control: no-store`와 Service Worker의 보호 응답 캐시 제외를 확인한다. HSTS와 CSP는 공개 배포 빌드에서 확인한다. OAuth 양식, PWA worker, 화면 인라인 스타일 및 미디어의 CSP 동작을 검증한다.
- 활성 운영 계층에서 원문 헤더·요청 및 응답 본문의 로깅을 끈다. OAuth 콜백 쿼리, 전달 IP, 이메일, OTP 및 SESSION/CSRF/Google 자격정보를 로그에 남기지 않는다. 진단은 요청 ID·상태·제한 건수로 수행하고 Caddy·Spring·수집기의 일반/오류 7일과 별도 진단 30일 기준을 적용한다. [보존과 파기](../../deploy/production/PRIVACY-AND-RECOVERY.md#보존파기와-권리행사)
- 공개 검수 계정에서 기기 철회와 인증 정리 일일 스케줄을 기존 운영 기준에 따라 확인한다.

## 관리자 전용 호스트

관리자 정적 앱과 /api/v1/admin만 전용 HTTPS 출처로 연결한다. OVERLOAD_ADMIN_ORIGIN을 정확한 외부 출처로 공급하고 Host 보존, 신뢰 프록시의 접속지 헤더, Origin 및 CSRF를 검증한다. 사용자 호스트의 관리자 경로는 게이트웨이에서 차단한다. 관리자 쿠키 OVERLOAD_ADMIN_SESSION은 경로와 서버 멤버십이 사용자 SESSION과 분리된다. Google 운영자 활성화에는 별도 등록 콜백과 OVERLOAD_ADMIN_GOOGLE_ENABLED가 필요하다. [관리자 API 및 비웹 준비](../api/admin.md)
