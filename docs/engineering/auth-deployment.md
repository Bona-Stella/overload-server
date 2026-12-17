# 인증 운영 배포

DNS-only 경로는 브라우저 → Caddy → Spring Boot다. PostgreSQL과 독립 복원 보호 원장은 내부에 둔다. 전환 전에 실제 검수 호스트가 WORK 20의 `production` 구성인지, WORK 21의 `private-review` 패키지인지 확인한다. 아래 절차는 HOMELAB 인수 기준이며 운영 적용 결과는 별도로 기록한다.

## TLS와 프록시

### production의 Caddy 직접 연결

[직접 연결 설정](../../deploy/production/Caddyfile.dns-only)과 [공통 앱 라우팅](../../deploy/production/Caddyfile.app)을 같은 디렉터리에 둔다. 직접 연결 설정의 `APP_HOST`는 기존 공개 호스트명, `SPRING_UPSTREAM`은 Caddy에서만 접근할 수 있는 Spring 주소와 포트, `PWA_ROOT`는 기존 검수 번들의 정적 파일 경로다. Caddy 서비스 환경에 이 세 값을 주입한다.

- 해당 호스트의 공개 TCP 443을 Caddy에서 종료하고 공개 CA의 전체 인증서 체인과 자동 갱신을 확인한다. TCP 80은 Caddy의 HTTPS 리디렉션과 HTTP-01에만 사용한다. TLS-ALPN-01은 TCP 443을 사용한다. Caddy 인증서 저장소를 영속화하고 갱신 실패를 감시한다. Cloudflare Origin CA 인증서는 브라우저 TLS에 사용하지 않는다. [Caddy Automatic HTTPS](https://caddyserver.com/docs/automatic-https) · [Cloudflare Origin CA](https://developers.cloudflare.com/ssl/origin-configuration/origin-ca/)
- 이 호스트의 Caddy 설정에서 Cloudflare CIDR 신뢰, `client_ip_headers CF-Connecting-IP`, Origin Pull 클라이언트 인증을 적용하지 않는다. 직접 연결 설정은 Caddy의 소켓 상대 주소 `{remote_host}`로 `X-Overload-Client-IP`를 단일 값으로 덮어쓴다. `CF-Connecting-IP`, `X-Real-IP`, `Forwarded`, `X-Overload-Management-Key`는 업스트림에서 제거한다. Caddy는 `X-Forwarded-For`, `X-Forwarded-Proto`, `X-Forwarded-Host`의 외부 입력을 무시하고 자체 값을 생성한다. Spring의 신뢰 판정은 `X-Overload-Client-IP` 하나에 한정한다. [Caddy 요청 주소](https://caddyserver.com/docs/caddyfile/concepts#placeholders) · [upstream 헤더](https://caddyserver.com/docs/caddyfile/directives/reverse_proxy#headers)
- NAT, 컨테이너 포트 전달, IPv6 라우팅이 Caddy에서 관찰하는 사용자 주소를 보존하는지 확인한다. 같은 집계 장비 주소로 보이면 진입 구성을 수정하고 다시 확인한다. 별도 프록시나 PROXY protocol을 도입하면 그 신뢰 경계를 먼저 검토한다.
- Spring은 `SPRING_PROFILES_ACTIVE=production`, `server.forward-headers-strategy=none`을 사용한다. `AUTH_TRUSTED_PROXY_IPS`에는 Spring의 소켓에서 실제로 보이는 Caddy의 루프백 또는 전용 사설 **IP 리터럴**만 쉼표로 구분해 넣는다. 동일 호스트에서는 기본 루프백 바인드를 쓰고, 별도 네트워크에서는 `OVERLOAD_PRIVATE_BIND_ADDRESS`를 전용 사설 IP로 지정해 Caddy만 접근하게 한다. 공유 네트워크의 다른 컨테이너·프로세스에 프록시 권한을 부여하지 않는다.
- 운영 요청에 신뢰된 Caddy 연결과 단일 유효 IP 리터럴 중 하나라도 없으면 Spring은 `403 ACCESS_DENIED`를 반환한다. 일반 요청 180건/10초, 인증 경로 40건/10초, 동시 처리 48건, 본문 6,000,000바이트의 기존 제한과 OTP 계정·IP 제한을 적용한다. [운영 트래픽 필터](../../src/main/java/com/overload/overload_server/http/ProductionTrafficGuard.java) · [OTP 제한](email-otp.md)
- Caddy 외부 공개 범위는 HTTPS와 그 리디렉션으로 한정한다. HTTP/3을 쓸 경우 UDP 443도 Caddy로만 연결한다. Spring 앱 포트, PostgreSQL, 원장 DB, Spring 관리 포트, Caddy Admin API(기본 루프백 2019)를 WAN에 공개하지 않는다. `/actuator`, `/_ops`와 하위 경로는 Caddy에서 404로 차단한다. 내부 지표가 필요하면 독립 비밀키를 쓰는 전용 루프백 관리 포트로 접근한다. 외부 uptime은 `/api/v1/health`를 사용한다. [Health와 접근 정책](../../../overload-pwa/docs/engineering/observability.md#일반-health와-내부-지표)
- 기존 호스트의 동일 출처 HTTPS를 유지한다. Google을 사용하면 `GOOGLE_REDIRECT_URI=https://<APP_HOST>/login/oauth2/code/google`과 Google Console의 등록값을 정확히 맞춘다. 설정한 `AUTH_FRONTEND_RETURN_URI`, `AUTH_CONTACT_FRONTEND_RETURN_URI`, `AUTH_LINK_FRONTEND_RETURN_URI`는 같은 호스트의 기존 HTTPS 고정 경로를 유지한다. Caddy는 OAuth 시작·콜백과 오류 API를 Spring으로, 프론트 복귀를 앱 셸로 전달한다. Spring은 운영 세션에 `Secure`, `HttpOnly`, `SameSite=Lax`를 적용한다. [Google OIDC](google-oidc.md) · [세션·CSRF](security-session.md)

### Cloudflare 프록시 복귀

[Cloudflare 프록시 설정](../../deploy/production/Caddyfile)은 공통 앱 라우팅을 사용한다. 이 경로를 복구할 때 Cloudflare **Full (strict)**, Cloudflare 원본 CIDR만 허용하는 방화벽, 호스트 전용 Origin Pull 클라이언트 인증서와 전용 CA, `CF-Connecting-IP` 신뢰 범위를 함께 복원한다. DNS-01을 사용하면 Caddy DNS 모듈과 해당 Zone에 제한한 토큰을 사용한다. Worker·Transform·Pseudo IPv4의 주소 덮어쓰기를 피하고 API·OAuth·앱 셸의 Edge 캐시 우회를 확인한다. Spring의 Caddy 피어 설정은 두 경로에 공통이다. [Cloudflare 프록시 상태](https://developers.cloudflare.com/dns/proxy-status/) · [Full (strict)](https://developers.cloudflare.com/ssl/origin-configuration/ssl-modes/full-strict/) · [Origin Pull](https://developers.cloudflare.com/ssl/origin-configuration/authenticated-origin-pull/) · [IP 범위](https://www.cloudflare.com/ips/)

### WORK 21 비공개 검수 패키지

WORK 21에서 공개 주소로 접속해 측정한 검수본에는 별도 `private-review` 패키지의 운영 안내가 연결돼 있다. 실제 호스트가 이 패키지를 사용하면 패키지의 Caddyfile과 `REVIEW_HOST`, 검수자별 Caddy Basic 인증, Spring 루프백 바인딩 및 내부 키를 유지하고 Caddy의 공개 인증서와 네트워크만 전환한다. 일반 OTP·Google 경로는 이 패키지에서 차단된다. 패키지의 전용 인증은 `production`과 별도이며, WORK 20의 Spring IP별 필터는 `production` 및 `prod`에서 작동한다. 운영자에게 공개용 Caddyfile을 비공개 패키지 위에 적용하지 않도록 전달한다. 외부에서 승인 전 API 401, 검수 인증 후 같은 계정의 세션, 인증값 위조 차단, OTP·Google 비공개와 기존 Edge 보호 공백을 확인한다. [WORK 21 배포 확인](../../../overload-pwa/docs/engineering/reports/WORK21-PERFORMANCE-AND-LOAD.md#검증-및-산출물) · [비공개 검수 절차](../../deploy/private-review/README.md)

### HOMELAB 전환과 확인

1. 현재 설정과 방화벽·DNS 복귀 절차, 배포 버전, 활성 Edge 규칙을 기록한다. Caddy 인증서와 갱신 방식, 실제 Spring 피어, IPv4 및 게시한 IPv6 경로를 확인한다. 운영에 사용할 바이너리와 서비스 환경에서 `caddy validate --config <적용할 Caddyfile> --adapter caddyfile`을 실행한다. `production`에는 `Caddyfile.dns-only`와 `Caddyfile.app`을 함께 배치한다.
2. 전환 창에 해당 호스트의 Caddy TLS 및 인입 정책과 DNS 레코드를 함께 바꾼다. 이전 DNS 응답이 남아 있을 수 있으므로 직접 연결 설정으로 들어오는 이전 프록시 트래픽을 격리하고, 두 경로가 섞이면 전환을 중단한다. 외부 리졸버에서 관련 A/AAAA/CNAME과 실제 도달 경로를 확인한다. 포트·인증서·헤더·로그 검증에 실패하면 방화벽과 Origin Pull을 포함해 프록시 경로를 복구한다.
3. 승인된 검수 계정과 외부 IPv4 및 사용 가능한 IPv6에서 인증서 체인과 HTTP 리디렉션, Health, 세션·CSRF를 확인한다. `production`에서는 OTP 발급·검증 제한과 활성 Google 로그인 왕복, 위조·중복 전달 헤더 무시, 같은 출구 IP와 다른 출구 IP의 제한을 확인한다. 외부 관리 경로의 404와 검증 헤더 없는 Spring 요청의 403을 확인한다. `private-review`에서는 위의 전용 인증 검사를 적용한다. 두 환경 모두 외부에서 비공개 포트 접근 거부를 확인한다.
4. API·OAuth·앱 셸·`sw.js`·`release.json` 캐시, 정적 해시 자산, 동일 출처 세션 재사용과 설치형 PWA의 운동 복귀를 확인한다. 브라우저 네트워크 시간과 요청 ID로 대조한 Spring 시간을 동일 호스트·번들·응답 조건에서 비교한다. WORK 21의 합성 부하 수치를 DNS-only 지연 개선량으로 사용하지 않는다.
5. 공개 원본 IP에 대한 직접 TLS·정적 트래픽과 회선 공격은 Spring 제한의 적용 범위 밖이다. 기존 Edge 요청·연결·WAF 규칙의 실제 적용 범위를 확인하고 공개 조건에 맞는 HOMELAB 쪽 제한·감시·대응을 검증한다. 공유 NAT·IPv6에 대한 실제 영향을 측정한다. DNS-only는 Cloudflare HTTP 프록시의 캐시·WAF·DDoS 완화를 제공하지 않는다. [Cloudflare DNS proxy status](https://developers.cloudflare.com/dns/proxy-status/)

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
  그리고 `OTP_HMAC_KEY`·`SPRING_DATASOURCE_PASSWORD` 파일을 둔다. DB URL과 사용자명은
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

- 운영에서 `local` 프로필과 두 고정 OTP 활성화 설정을 끈다. DB 계정과 백업의 읽기 권한을 제한하고
  배포·복원에 사용하는 백업을 암호화한다. V72는 평문 인증 데이터가 있는 DB를 거절한다. V1 검수에서는
  명시적으로 준비한 새 DB에서 마이그레이션·시드를 실행한다.
- Caddy 업스트림 응답의 `Cache-Control: no-store`와 Service Worker의 보호 응답 캐시 제외를 확인한다. HSTS와 CSP는 공개 배포 빌드에서 확인한다. OAuth 양식, PWA worker, 화면 인라인 스타일 및 미디어의 CSP 동작을 검증한다.
- 활성 운영 계층에서 원문 헤더·요청 및 응답 본문의 로깅을 끈다. OAuth 콜백 쿼리, 전달 IP, 이메일, OTP 및 SESSION/CSRF/Google 자격정보를 로그에 남기지 않는다. 진단은 요청 ID·상태·제한 건수로 수행하고 Caddy·Spring·수집기의 일반/오류 7일과 별도 진단 30일 기준을 적용한다. [보존과 파기](../../deploy/production/PRIVACY-AND-RECOVERY.md#보존파기와-권리행사)
- 공개 검수 계정에서 기기 철회와 인증 정리 일일 스케줄을 기존 운영 기준에 따라 확인한다.
