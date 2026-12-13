# 인증 운영 배포

계획된 경로는 브라우저 → Cloudflare → Caddy → Spring Boot다. PostgreSQL은 Spring 전용 내부
네트워크에 둔다. 아래 절차는 배포 준비용이며 운영 적용 결과는 별도로 기록한다.

## TLS와 프록시

1. Cloudflare에서 앱 호스트를 프록시하고 **Full (strict)**와 HTTPS 리디렉션을 켠다. Caddy는 앱 호스트의
   공개 ACME 인증서를 발급받고 자동 갱신한다. Caddy의 데이터 볼륨을 영속화하고 갱신 실패를 감시한다.
   Cloudflare만 허용하는 방화벽·mTLS 경계에서도 ACME가 동작하도록 DNS-01을 우선 검토한다.
   DNS-01을 쓰면 Cloudflare DNS 모듈을 포함한 Caddy와 해당 DNS 영역에만 권한이 있는 토큰을 사용한다.
   [Cloudflare Full (strict)](https://developers.cloudflare.com/ssl/origin-configuration/ssl-modes/full-strict/) · [Caddy Automatic HTTPS](https://caddyserver.com/docs/automatic-https)
2. 원본 방화벽에서는 공식 Cloudflare 원본 연결 주소 범위만 허용하고 변경을 추적한다. 앱 영역 또는
   호스트 전용 Authenticated Origin Pulls 인증서와 해당 전용 CA를 사용해 Cloudflare 연결을 인증한다.
   Cloudflare에서 클라이언트 IP를 바꾸는 Worker·Transform과 Pseudo IPv4의 헤더 덮어쓰기를 사용하지
   않는다. [Cloudflare 원본 IP](https://developers.cloudflare.com/support/troubleshooting/restoring-visitor-ips/restoring-original-visitor-ips/) · [Cloudflare 원본 mTLS](https://developers.cloudflare.com/ssl/origin-configuration/authenticated-origin-pull/) · [IP 범위](https://www.cloudflare.com/ips/)
3. Caddy 서버 설정에만 Cloudflare CIDR 목록을 넣는다. Spring의 `AUTH_TRUSTED_PROXY_IPS`에는 실제로
   Spring에 연결하는 **Caddy의 사설 IP 리터럴**만 쉼표로 구분해 넣는다. 앱 포트와 PostgreSQL 포트는
   Docker 호스트에 publish하지 않고, Caddy–Spring 네트워크에 다른 컨테이너를 연결하지 않는다. 로컬
   직접 접속 환경에서는 설정을 비워 연결 IP를 사용한다.

Caddy의 인증·API 프록시 부분은 다음을 기준으로 구성한다. 환경 변수의 실제 값은 배포 시 확정한다.
SPA의 고정 OAuth 복귀 경로는 정적 앱 셸로 라우팅한다. [Caddy 서버 옵션](https://caddyserver.com/docs/caddyfile/options#trusted-proxies) · [upstream 헤더](https://caddyserver.com/docs/caddyfile/directives/reverse_proxy#headers) · [Caddy TLS](https://caddyserver.com/docs/caddyfile/directives/tls#client-auth)

```caddyfile
{
    servers {
        trusted_proxies static {$CLOUDFLARE_ORIGIN_CIDRS}
        trusted_proxies_strict
        client_ip_headers CF-Connecting-IP
    }
}

{$APP_HOST} {
    tls {
        dns cloudflare {env.CLOUDFLARE_ACME_TOKEN}
        client_auth {
            mode require_and_verify
            trust_pool file {$CLOUDFLARE_APP_CLIENT_CA_FILE}
        }
    }
    @private_management path /actuator /actuator/* /_ops /_ops/*
    handle @private_management {
        header Cache-Control "no-store"
        respond 404
    }
    @backend path /api/* /oauth2/* /login/oauth2/* /auth/google/*
    handle @backend {
        reverse_proxy {$SPRING_UPSTREAM} {
            header_up X-Overload-Client-IP {client_ip}
            header_up -CF-Connecting-IP
            header_up -X-Real-IP
            header_up -Forwarded
            header_up -X-Overload-Management-Key
        }
    }

    handle {
        root * {$PWA_ROOT}
        try_files {path} /index.html
        file_server
    }
}
```

Spring은 `server.forward-headers-strategy=none`을 유지한다. 인증 제한은 신뢰된 연결의 단일
`X-Overload-Client-IP` 리터럴만 사용하고, 값이 없거나 잘못됐으면 연결 IP의 제한을 사용한다.
`X-Forwarded-For` 등 다른 헤더는 제한에 사용하지 않는다. 전용 네트워크에서 Caddy IP가 바뀌면
허용 목록을 함께 갱신한다. Spring 포트에 직접 접근할 수 없는지도 배포 네트워크 바깥에서 확인한다.

Actuator 관리 포트는 기본 비활성 상태다. 운영에서 활성화할 때 전용 루프백 포트와 독립 비밀키를 사용하며 일반 Caddy upstream과 호스트 공개 포트로 연결하지 않는다. 관리 URL의 정규화 표본과 SPA 폴백을 확인한다. 외부 uptime은 기존 공개 Health를 조회한다. 관리 수집기와 저장소는 도입 시 해당 내부 경계에서 검증한다. [Health와 접근 정책](../../../overload-pwa/docs/engineering/observability.md#일반-health와-내부-지표)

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
- Cloudflare에서 API·OAuth 경로를 캐시 우회하고 배포된 응답의 `Cache-Control: no-store` 및
  Service Worker 캐시 제외를 확인한다. 정적 자산과 인증 응답에 같은 캐시 규칙을 적용하지 않는다.
- Caddy/Cloudflare에 HSTS를 설정하고 HTTPS·리디렉션·`Secure`/`HttpOnly`/`SameSite=Lax` 쿠키를
  확인한다. CSP는 배포 빌드로 검증하고 적용한다. 기본 출처를 자기 사이트로 제한하고
  `object-src 'none'`, `base-uri 'none'`, `frame-ancestors 'none'`을 적용한다. OAuth form action,
  PWA worker, 화면 인라인 스타일, 미디어 동작을 Report-Only에서 검증한 뒤 강제한다.
- Cloudflare·Caddy·Spring·APM·DB의 원문 헤더·요청 및 응답 본문 로깅을 끈다. OAuth 콜백 쿼리,
  전달 IP, 이메일, OTP 및 SESSION/CSRF/Google 자격정보를 로그에 남기지 않는다. 문제 진단은
  요청 ID와 상태·제한 건수로 수행한다.
- 서로 다른 접속 IP의 제한이 분리되는지, 위조한 헤더가 무시되는지, Spring이 Caddy 외부에서
  접근 불가능한지, 실제 이메일·Google·세션·기기 철회와 인증 정리 일일 스케줄을 확인한다.
