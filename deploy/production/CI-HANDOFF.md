# HOMELAB 배포 인수 계약

2차 배포는 1차를 이어받지 않고 **새로 배포한다**(2026-12-28 소유자 결정). 1차의 DB, 백업, 복원 원장, 앱 데이터는 쓰지 않으며 1차로 되돌리는 절차도 두지 않는다. 정식 V1 출시가 아니라 테스트 배포다. 앱 2차 개발은 v0.17.0으로 [마감했고](../../../overload-pwa/docs/product/Overload_UI_Decision_Log_v0.9.md#release2-closing-decision) 아래 순서는 아직 시작하지 않았다. 배포 실행과 HOMELAB의 기존 데이터를 지우는 작업은 각각 [사전 승인](../../AGENTS.md#15-git-and-change-management)을 받는다.

<a id="addresses"></a>

## 주소

2026-12-31 소유자 결정이다. 1차에서 앱이 쓰던 `overload.comma.my`는 소개 웹의 주소가 된다.

| 용도 | 주소 | 접속 |
| --- | --- | --- |
| 회원용 앱과 API | `https://app.overload.comma.my` | Cloudflare DNS only |
| 소개 웹 | `https://overload.comma.my` | Cloudflare 프록시. API와 로그인은 제공하지 않는다 |
| 관리자 앱 | `https://overload.vpn.comma.my` | VPN 전용 |

| 서버 환경 변수 | 값 |
| --- | --- |
| `GOOGLE_REDIRECT_URI` | `https://app.overload.comma.my/login/oauth2/code/google` |
| `AUTH_FRONTEND_RETURN_URI` | `https://app.overload.comma.my/auth/complete` |
| `AUTH_LINK_FRONTEND_RETURN_URI` | `https://app.overload.comma.my/account/link/complete` |
| `OVERLOAD_ADMIN_ORIGIN` | `https://overload.vpn.comma.my` |
| `OVERLOAD_ADMIN_SIGNUP_URL` | `https://app.overload.comma.my/` |

Google Console의 승인된 리디렉션 URI에는 아래 두 주소를 모두 등록한다. 두 번째 주소는 서버가 `GOOGLE_REDIRECT_URI`에서 만들므로 환경 변수가 따로 없다. 빠뜨리면 로그인은 되지만 설정의 Google 계정 연결이 실패한다.

- 로그인: `https://app.overload.comma.my/login/oauth2/code/google`
- 계정 연결: `https://app.overload.comma.my/login/oauth2/code/google-link`

앱의 주소가 바뀌었으므로 1차에서 설치한 앱은 새 앱으로 이어지지 않는다. 1차 이용자가 없어 이동 안내는 두지 않으며, 1차 앱을 열어 본 기기에서는 설치한 앱과 `overload.comma.my`의 사이트 데이터를 지운다.

## 새 배포의 순서

배포할 커밋과 이미지, 열기 전 필수 확인, 통합 검수는 [2차 테스트 배포 점검표](RELEASE-2-CHECKLIST.md)에 적는다.

| 순서 | 할 일 | 기준 |
| --- | --- | --- |
| 1 | 빈 PostgreSQL 18.7 앱 DB와 별도의 빈 복원 제어 DB를 만든다 | [최초 등록](../../docs/engineering/database-recovery.md#최초-등록) |
| 2 | 운영자 마이그레이션으로 이미지 [라벨](#schema-label)의 버전(V91)까지 적용하고 표준 카탈로그 6판과 초기 공지를 넣는다 | 실행 앱의 Flyway는 꺼 둔다. [초기 데이터](RELEASE-2-CHECKLIST.md#빈-db의-초기-데이터) |
| 3 | 복원 원장에 등록하고 첫 백업과 분리 복원을 확인한다 | 현행 도구는 V91만 다룬다 |
| 4 | 비밀과 [서버 환경 변수](server.env.example)를 채운다. `OVERLOAD_APP_LATEST_VERSION`과 `OVERLOAD_APP_MINIMUM_SUPPORTED_VERSION`은 둘 다 FRONTEND 이미지의 버전과 같게 한다 | [주소](#addresses) · [버전 대조](#version-check) |
| 5 | Public Caddy에 [보안 헤더](#script-src), 허용 API 경로와 차단 규칙을 맞춘다 | 회원용 주소에서 관리자 경로와 점으로 시작하는 [숨김 경로](#hidden-paths)는 404 |
| 6 | HOMELAB의 `Caddyfile.frontend`에 PWA의 압축·정적 파일·캐시·차단 규칙을 옮긴다. API를 `backend:8080`으로 넘기는 부분은 그대로 둔다 | [옮길 규칙](#static-compression). 파일을 통째로 바꾸면 로그인과 API가 끊긴다 |
| 7 | 게이트웨이를 닫은 채 서버를 먼저 켜고 Health를 확인한다. 그다음 공개 체험 워커로 당일 기준 이력을 만든다 | 워커를 먼저 켜면 서버가 시작하지 못한다. [DEMO](PRIVACY-AND-RECOVERY.md#demo) |
| 8 | [열기 전 필수 확인](RELEASE-2-CHECKLIST.md#앱을-열기-전-필수-확인)을 마치고 게이트웨이를 연다 | 하나라도 확인하지 못하면 열지 않는다 |
| 9 | 운영자가 가입해 [최고 관리자](RELEASE-2-CHECKLIST.md#관리자-계정)를 지정한다 | 최고 관리자는 두 계정을 둔다 |
| 10 | [배포 뒤 확인](#after-deploy)과 [통합 검수](RELEASE-2-CHECKLIST.md#통합-검수)를 마친다 | 소개 웹 관련 항목은 다음 순서 뒤에 본다 |
| 11 | `overload.comma.my`에 소개 웹을 연다 | 웹의 “앱 열기”가 앱 주소로 연결되므로 앱을 먼저 연다. [WEB 배포 안내](../../../overload-web/docs/deployment.md) |

사용 가이드는 로그인한 회원에게 열리며 V88의 `user_guide_states`를 쓴다. 위 순서대로 DB와 서버를 먼저 올리면 따로 설정할 것은 없다. 회원 문의도 별도 설정이 없으며 정리 작업 `inquiry-retention`의 지표를 감시에 더한다.

## 관리자 앱

관리자 앱은 2차 배포에 함께 열며 VPN에서만 접속하는 주소를 쓴다(2026-12-26 소유자 결정). 주소는 [위 표](#addresses)와 같고, 이미지와 프록시 설정은 [관리자 앱 배포 안내](../../../overload-admin/docs/deployment.md)를 따른다. `OVERLOAD_ADMIN_ORIGIN`을 비워 두면 서버가 관리자 요청을 모두 거절하므로 회원용 배포에는 영향이 없다.

| 환경 변수 | 뜻 | 설정하지 않으면 |
| --- | --- | --- |
| `OVERLOAD_ADMIN_ORIGIN` | 관리자 앱의 정확한 HTTPS 주소 | 관리자 요청을 모두 거절 |
| `OVERLOAD_ADMIN_SIGNUP_URL` | 회원 초대 메일에 넣을 가입 주소 | 회원 초대를 보낼 수 없음 |
| `OVERLOAD_ADMIN_GOOGLE_ENABLED` | Google로 관리자 로그인. 콜백을 따로 등록한다 | 이메일 인증번호만 사용 |
| `OVERLOAD_ADMIN_DEMO_RESET_ENABLED` | 관리자 앱에서 공개 체험 초기화 요청 | 요청을 받지 않음 |
| `OVERLOAD_ADMIN_RETENTION_ENABLED` | 관리 기록의 자체 정리 작업 | 기록을 지우지 않음 |

켜고 끄는 세 값은 빈칸 대신 `true`나 `false`로 적는다. [예시](server.env.example)

최초 관리자는 [이미지 안에서 실행하는 명령](../../docs/api/admin.md#최초-관리자와-이관)으로 지정한다. [관리자 전용 호스트](../../docs/engineering/auth-deployment.md#관리자-전용-호스트)

## 이미지와 실행 계약

HOMELAB의 `OVERLOAD-SERVER-CONTRACT-FINAL.zip`에 포함된 `CI-BUILD.md`, Compose, Caddyfile, Worker 승인 계약과 `FIRST-PRODUCTION.md`를 기준으로 한다. 운영 허용 경로, 서비스와 망, 파일 마운트 및 image-pair Worker의 모델 해시는 HOMELAB에서 승인한 세대를 따른다.

- BACKEND는 Temurin 25 JRE Noble과 UID/GID `10891:10891`로 `/srv/overload-server.jar`를 실행한다. `/srv/runtime-notices.zip`과 `/srv/data/catalog`를 함께 제공한다. HOMELAB Compose가 `production` 프로필, 전용 ingress IP의 TCP 8080, FRONTEND 프록시 IP, 로그 마운트와 DB 설정을 주입한다. 운영자 마이그레이션과 독립 원장 등록을 거친 새 DB에 연결하며 실행 앱의 Flyway는 비활성화한다.
- FRONTEND는 Caddy 소스 `5e8b49ad6fd12e6509f48b92b66b8c1416917f09`를 Go 1.27.5로 빌드하고 SHA256 `3a86097a8d890e71f284a34446633664f899c5e17c7e1050aacf95b0e6417914`를 확인한다. `scratch` 실행층은 Caddy·CA·설정·PWA 자산만 포함한다. UID/GID는 `10891:10891`, 정적 루트는 `/srv/pwa`, 정적 검사와 운영의 내부 포트는 TCP 8081이다. HOMELAB이 마운트하는 `Caddyfile.frontend`는 Public Caddy 피어의 요청을 받고 허용된 API를 `backend:8080`으로 전달한다. 정식 최초 조합은 검수 자산 없이 구성한다.
- 두 앱 컨테이너는 읽기 전용이다. FRONTEND만 `proxy_net`에 연결하고 BACKEND와는 `overload_ingress`를 공유한다. BACKEND와 PostgreSQL은 내부 `overload_db`를 사용하며 PostgreSQL은 독립 `overload_recovery`에도 연결한다.
- <a id="script-src"></a>`Caddyfile.app`과 `Caddyfile.images`의 Content-Security-Policy에 `script-src`가 있다. HOMELAB의 실제 Public Caddy 설정에도 같은 값을 넣어야 운영에 적용된다. 해시는 PWA `index.html`의 인라인 스크립트에서 계산하므로 스크립트가 바뀐 PWA를 배포할 때 함께 갱신한다. PWA의 `tests/production-csp.test.mjs`가 저장소 설정과의 일치를 확인하며 HOMELAB 설정은 별도로 대조한다.
- <a id="hidden-paths"></a>`Caddyfile.app`과 `Caddyfile.images`는 점으로 시작하는 이름이 어느 깊이에 있든 404로 막는다. Caddy의 `path /*/.*`는 두 단계까지만 맞아 `/a/b/.env`나 `/a/.git/config`에 앱 화면이 200으로 나갔다. 앱과 API는 `/.well-known`을 쓰지 않으므로 함께 막는다. 인증서 발급에 쓰는 `/.well-known/acme-challenge`는 Caddy가 이 규칙보다 먼저 처리한다. HOMELAB의 실제 설정에도 같은 규칙을 넣는다.
- <a id="static-compression"></a>HOMELAB은 `Caddyfile.frontend`를 PWA 컨테이너의 `/etc/caddy/Caddyfile`에 마운트해 이미지 안의 설정을 덮어쓴다. 두 파일은 같지 않다. `Caddyfile.frontend`는 `/api`, `/oauth2`, `/login/oauth2`, `/auth/google`을 `backend:8080`으로 넘기지만, PWA의 [`deploy/Caddyfile`](../../../overload-pwa/deploy/Caddyfile)은 이 경로에 404를 반환한다. 그래서 통째로 복사하지 않고, PWA 설정이 바뀌면 압축(`encode`), 정적 파일(`@assets`, `@static`, 앱 화면), 캐시 헤더, 차단 규칙만 옮긴다. 차단 규칙(`@internal`)에서는 위 네 경로를 뺀다. 고친 뒤 `/api/v1/health`가 서버의 응답을 주는지 확인한다. HTML·JS·CSS는 `encode zstd gzip`으로 PWA 컨테이너가 압축하고 Public Caddy는 그대로 전달한다. 공개 주소는 DNS only라 다른 곳에서 압축하지 않는다.
- <a id="schema-label"></a>BACKEND 이미지의 `com.overload.schema.version` 라벨과 게시 요약의 Schema는 이미지에 담긴 가장 높은 Flyway migration 번호다. HOMELAB 승인 계약이 버전을 고정값으로 비교한다면 새 이미지의 라벨에 맞춰 갱신해야 한다.
- <a id="version-check"></a>컨테이너를 교체하기 전에 [verify-app-version.sh](verify-app-version.sh)를 실행한다. 실제로 실행할 Compose 설정의 `OVERLOAD_APP_LATEST_VERSION`과 FRONTEND 이미지의 `release.json` 버전을 비교하고, 다르거나 확인할 수 없으면 1로 종료한다. 두 값이 다르면 모든 클라이언트가 업데이트를 보류하기 때문이다. `docker compose`에 넘기는 옵션을 그대로 받으며 설정값은 출력하지 않는다. 예: `bash verify-app-version.sh --env-file compose.env -f compose.yaml`. 수동 CD는 승인 번호만 전달하므로 이 두 값을 볼 수 없다. HOMELAB Pair Worker와 수동 배포 절차에서 교체 직전에 호출하고 실패하면 배포를 중단해야 적용된다.
- 최종 Compose와 Worker는 `SPRING_DATASOURCE_PASSWORD`를 `/run/secrets/spring.datasource.password`로, `ROUTINE_SHARE_HMAC_KEY`를 동일 이름의 읽기 전용 파일로 마운트한다. 루틴 메모 출처 서명 키는 표준 Base64로 인코딩한 최소 32바이트의 신규 키이며 BACKEND 파일은 `root:10891`, `0440`이다.
- 첫 `active`는 `FIRST-PRODUCTION.md`의 별도 관리자 절차로 등록한다. Pair Worker의 수동 CD는 그 뒤 정식 이미지 조합을 교체할 때 쓴다. BACKEND의 수동 워크플로는 보호 `main`과 `production` 환경으로 제한한다. DEMO는 번들의 별도 비특권 systemd 런처로 같은 정식 BACKEND 커밋에서 운영한다.

저장소의 [Compose 샘플](compose.yaml), [Compose 변수](compose.env.example), [Caddy 라우팅 조각](Caddyfile.images)은 격리 검증에 쓰는 참고 자료다. `OVERLOAD_RETAINED_ASSETS_DIRECTORY`에는 앞 배포의 PWA 해시 파일을 읽기 전용으로 연결한다. 새 배포에서는 비어 있다.

## CI와 이미지 게시

CI는 각 저장소에서 독립 실행한다. 전체 검증과 HIGH/CRITICAL 취약점 검사가 성공하면 보호된 `main`의 Push에서 `publish-main`이 검증된 이미지 파일의 SHA-256과 커밋 라벨을 대조한 뒤 `sha-<전체 커밋>` 정식 태그로 게시한다. 테스트 태그 `test-<전체 커밋>`은 워크플로에 적은 작업 브랜치에서만 게시한다. HOMELAB은 게시 작업의 Digest와 레지스트리 Manifest를 대조해 `ghcr.io/...@sha256:...` 형식으로 고정한다.

- 두 저장소에서 필수 `verify`를 유지한다. 최종 이미지에서 Trivy 0.77.0 `vuln,secret` HIGH/CRITICAL 감사를 수행하며 감사 증거와 게시한 이미지의 식별 정보를 연결한다. 승인된 작업 브랜치는 테스트 태그만, 보호 `main`은 정식 태그만 게시한다.
- YEOBAEK의 `main-protection`은 PR을 요구하고 브랜치 삭제와 강제 푸시를 차단한다. 필수 체크는 GitHub Actions 앱에서 보고해야 하고, 병합 전에 기본 브랜치 최신 상태를 요구한다. OVERLOAD의 필수 체크 컨텍스트는 양쪽 모두 `verify`다. 2026-12-20 소유자 승인에 따라 기본 브랜치 보호 규칙을 활성화했다. [BACKEND main-protection](https://github.com/Bona-Stella/overload-server/rules/30038473) · [FRONTEND main-protection](https://github.com/Bona-Stella/overload-pwa/rules/30038474)

## 실행 환경

- [first-ci.env](first-ci.env)의 일반 인증 정책을 적용한다. 예약 developer 계정은 운영 프로필에서 차단된다. 공개 DEMO는 당일 기준 이력을 준비하고 복원 원장을 연 뒤 이용할 수 있다. 일반 Google OAuth와 이메일 OTP의 자격은 [인증 배포 계약](../../docs/engineering/auth-deployment.md)을 따른다.
- 공개 Caddy 사이트에서 [이미지 라우팅 조각](Caddyfile.images)을 가져온다. `SPRING_UPSTREAM`, `PWA_UPSTREAM`은 전용 내부 주소를 사용하며 컨테이너 포트, DB 및 원장을 외부에 노출하지 않는다. `AUTH_TRUSTED_PROXY_IPS`는 실제 Spring에 연결하는 Caddy 피어를 사용한다. 이 값으로 구한 이용자 IP마다 공개 체험 로그인을 15분에 20회로 제한한다.
- 운영 프로필은 DB 연결마다 `lock_timeout` 5초, `statement_timeout` 30초, `idle_in_transaction_session_timeout` 60초를 설정한다. 운영 프로필로 migration을 실행하면 같은 제한이 적용된다.
- `OVERLOAD_PUBLIC_DEMO_DATABASE`, `SPRING_DATASOURCE_*`, `OTP_HMAC_KEY`, `EMAIL_AES_KEY`, `EMAIL_AES_KEY_VERSION`, `EMAIL_SEARCH_HMAC_KEY`, `ROUTINE_SHARE_HMAC_KEY`, `OVERLOAD_RESEND_API_KEY`, `OVERLOAD_RESEND_FROM_EMAIL`, `GOOGLE_CLIENT_ID`, `GOOGLE_CLIENT_SECRET`, Google HTTPS 콜백 및 PWA 복귀 주소는 기존 운영 비밀 설정에서 주입한다. 컨테이너 이미지는 비밀과 실제 DB를 포함하지 않는다. Backend 로그 디렉터리는 서비스 계정이 쓸 수 있는 별도 경로를 사용한다.
- 비밀은 전용 디렉터리의 파일을 읽기 전용으로 마운트해 Spring configtree로 전달한다. DB 비밀번호 파일명은 `spring.datasource.password`다.

<a id="demo-video"></a>

## 시연 영상

이번 배포에서는 켜되 PLUS는 우선 소유자 본인 계정에만 준다(2026-12-31 소유자 결정). 영상을 재생하면 이용자의 IP가 제공사로 바로 전달되는데 처리 국가와 보관 기간을 확인하지 못했고, 앱에 재생 전 동의 화면이 없다. 제공사의 답을 받거나 동의 화면을 넣은 뒤에 다른 회원에게 준다. 서버의 기본값은 꺼짐이며, 끈 채로 배포해도 다른 기능은 그대로 쓴다. 최고 관리자가 PLUS로 지정한 계정에만 제공하며, 켜더라도 FREE·DEMO·developer 요청은 403이다. [제공 정책](../../../overload-pwa/docs/product/Overload_UI_Decision_Log_v0.9.md#release2-closing-decision)

켜기 전에 아래를 확인한다.

- 이용 조건: 2026-12-31에 [API 페이지](https://rapidapi.com/ascendapi/api/edb-with-videos-and-images-by-ascendapi)의 약관을 읽었다. 구독 기간에 데이터와 영상을 쓰는 것을 허락하고, 저장·재배포·재판매와 1시간을 넘는 캐시를 금지한다. 앱 이용자에게 재생해 주는 것을 따로 다룬 조항은 없다. 서버는 요청마다 새로 조회하고 응답은 `no-store`이며 Service Worker도 영상을 저장하지 않는다. 서버나 Caddy에 영상 응답을 저장하는 설정을 더하지 않는다
- 호출 한도와 초과 요금: 같은 날 [요금 페이지](https://rapidapi.com/ascendapi/api/edb-with-videos-and-images-by-ascendapi/pricing)의 Basic은 무료이고 월 2,000회에서 더 부를 수 없다. 응답 용량은 월 10,240MB를 넘으면 1MB에 $0.001이 붙는다. 쓰려는 키의 구독이 Basic인지 확인한다. 한 달 내내 같은 세 계정이 PLUS일 때 앱의 요청은 3명 × 월 200회로 600회까지이고, 검색으로 찾는 영상은 요청마다 공급자를 두 번 부르므로 공급자 호출은 1,200회까지로 추정한다
  - 이 숫자는 서버가 보장하는 상한이 아니다. 동시에 PLUS일 수 있는 계정은 세 개로 막지만 사용량은 계정마다 따로 세고, 서버 전체 합계를 막는 한도는 없다
  - 같은 달에 한 계정의 PLUS를 회수하고 다른 계정에 주면 새 계정은 자기 몫 200회를 새로 쓴다. PLUS를 받은 계정이 하나 늘 때마다 추정치는 요청 200회, 공급자 호출 400회까지 커진다. 공급자 쪽 한도와 요금 알림을 함께 정한다
- 처리방침에 적은 공급자와 전달 항목이 실제 계약과 같은지. [공개 전 점검](../../../overload-pwa/docs/product/legal/public-release-checklist.md)

| 값 | 두는 곳 | 뜻 |
| --- | --- | --- |
| `OVERLOAD_EXERCISE_DEMO_ENABLED=true` | 서버 환경 파일 | 기능을 켠다 |
| `OVERLOAD_EXERCISE_DEMO_CONFIRMED_FREE_PLAN=true` | 서버 환경 파일 | 위 조건을 확인했다는 표시. 둘 중 하나라도 `false`면 공급자를 부르지 않는다 |
| `OVERLOAD_EXERCISE_DEMO_REPRESENTATIVES` | 서버 환경 파일 | [대표 영상 연결](../../docs/engineering/standard-exercise-handoff.md#대표-영상-매핑)의 한 줄 JSON. 형식이 틀리면 서버가 시작하지 않는다 |
| `OVERLOAD_EXERCISE_DEMO_RAPIDAPI_KEY` | 비밀 디렉터리의 같은 이름 파일 | 공급자 키. 환경 파일에 적지 않는다 |

서버에서 `edb-with-videos-and-images-by-ascendapi.p.rapidapi.com`으로 나가는 HTTPS가 열려 있어야 한다. 브라우저는 `cdn.exercisedb.dev`에서 재생하며 보안 헤더의 `media-src`에 이미 들어 있다. 하루 20회·월 200회는 기본값이라 따로 적지 않는다.

켠 뒤에는 PLUS 계정에서 영상이 보이는지, FREE 계정에는 시연 카드가 없는지, 등급을 회수하면 다음 요청이 막히는지 확인한다.

<a id="glitchtip"></a>

## 서버 오류를 GlitchTip으로 보내기

비밀 디렉터리에 `OVERLOAD_GLITCHTIP_DSN` 파일을 두고 서버를 다시 시작하면 켜진다. 파일이 없으면 꺼진 채 시작하고, 형식이 틀리면 `glitchtip.configuration.invalid` 경고 한 줄만 남긴다. 회원 앱의 진단 기록은 보내지 않으며 로그 파일은 그대로 남는다.

- DSN 형식은 `https://<키>@<호스트>[:포트]/<프로젝트 번호>`다. 서버 컨테이너에서 이 주소로 나갈 수 있어야 하고, HTTPS 인증서는 이미지의 Java가 신뢰하는 기관이 발급한 것이어야 한다.
- 이슈에 배포 버전을 붙이려면 서버 환경 파일에 `OVERLOAD_OBSERVABILITY_RELEASEID`를 적는다.

수집은 실행 중인 서버 컨테이너 안에서 시험 오류 한 건을 보내 확인한다. DB는 열지 않는다.

```text
java -Dloader.main=com.overload.overload_server.observability.GlitchTipTestError -cp /srv/overload-server.jar org.springframework.boot.loader.launch.PropertiesLauncher
```

`SENT`는 GlitchTip이 받은 것, `NOT CONFIGURED`는 파일이 없거나 형식이 틀린 것, `FAILED`는 연결하지 못했거나 거절된 것이다. 받은 오류의 제목은 `glitchtip.test_error · TEST_ONLY`다.

<a id="after-deploy"></a>

## 배포 뒤 확인

공개 HTTPS에서 확인한다.

- Spring Health, `/api/v1/app-version`과 정적 `release.json`의 버전 일치, Worker와 해시 자산
- 이메일 OTP와 Google 로그인, developer 차단, 공개 DEMO 세션과 일반 회원 데이터의 격리
- 회원 문의 접수, 회원용 주소의 관리자·관리 경로 404
- 관리자 앱을 열었다면 관리자 로그인, 문의 처리, 활동 기록
- HTML·JS·CSS의 `Content-Encoding`과 `script-src`가 있는 보안 헤더
- PC Chrome, iPhone Safari, iPhone 홈 화면 앱에서 새 주소의 앱이 열리고 설치되는지. 저장소가 서로 달라 각각 본다
- PC에서 시작한 운동을 iPhone에서 이어받고, 끝낸 기록이 양쪽에 같게 보이는지

[PWA 배포 순서](../../../overload-pwa/docs/engineering/pwa-updates.md#배포-순서)

<a id="recovery-after-deploy"></a>

## 문제가 생겼을 때

게이트웨이를 닫아 이용을 멈추고 어디의 문제인지 먼저 나눈다. 1차 배포로는 되돌리지 않는다.

| 문제가 생긴 곳 | 할 일 |
| --- | --- |
| 게이트웨이를 열기 전 | 닫아 둔 채 고치고 해당 순서부터 다시 한다. 이용 기록이 없으므로 DB를 새로 만들어도 된다 |
| 앱 화면 | 고친 앱을 더 높은 PATCH 버전으로 배포한다. 새 버전을 한 번 연 기기는 서버의 버전을 낮춰도 이전 앱으로 돌아가지 않는다 |
| 서버 | 스키마와 앱 버전이 같은 직전 2차 이미지가 있으면 그 이미지로 바꾼다. 없으면 고친 이미지를 배포한다 |
| DB | V91 백업을 새 DB에 [복원](../../docs/engineering/database-recovery.md#복원)한다. 백업 뒤에 남긴 일반 기록은 사라질 수 있다 |
