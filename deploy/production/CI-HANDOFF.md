# HOMELAB CI 이미지 인수 계약

## HOMELAB 운영 후보와 이미지 계약

이 절은 HOMELAB의 `CICD-PREP` 및 `READ-INTAKE` 2026-12-20 전달본의 이미지 패치, 후보 Compose, Caddyfile과 Worker 승인 계약에 따른다. 아래의 최초 GHCR 이미지와 당시 검증은 과거 이력으로 보관한다.

- BACKEND는 Temurin 25 JRE Noble과 UID/GID `10891:10891`로 `/srv/overload-server.jar`를 실행한다. `/srv/runtime-notices.zip`과 `/srv/data/catalog`를 함께 제공한다. HOMELAB Compose가 `production` 프로필, 전용 ingress IP의 TCP 8080, FRONTEND 프록시 IP, 로그 마운트와 DB 설정을 주입한다. 운영자 마이그레이션과 독립 원장 등록을 거친 새 V86 DB에 연결하며 실행 앱의 Flyway는 비활성화한다.
- FRONTEND는 Caddy 2.11.9 Alpine, UID/GID `10891:10891`, 정적 루트 `/srv/pwa`를 사용한다. 이미지 자체의 TCP 8080 Caddyfile은 격리 정적 검사에 사용한다. HOMELAB은 `/etc/caddy/Caddyfile`에 자체 `Caddyfile.frontend`를 읽기 전용으로 마운트한다. 이 설정에서 TCP 8081의 FRONTEND가 Public Caddy 피어 요청을 받고 허용된 API만 `backend:8080`으로 전달한다. 두 앱 컨테이너는 읽기 전용이며 FRONTEND만 공유 프록시망에 참여한다. 보존 대상 `/assets/<이름>`의 마운트 내 경로는 `/srv/retained-assets/assets/<이름>`이다.
- 저장소의 [Compose 샘플](compose.yaml)과 [기존 Caddy 라우팅 조각](Caddyfile.images)은 아래 과거 이미지 검증을 위한 자료다. 운영 허용 경로, 서비스와 망, 파일 마운트 및 image-pair Worker의 모델 해시는 HOMELAB에서 승인한 세대를 따른다.
- 후보 Compose의 DB 비밀번호 secret은 컨테이너에서 `spring.datasource.password`를 파일명으로 사용해야 한다. 호스트의 secret 이름을 유지할 경우 Compose의 mount target을 지정한다. 또한 후보 Compose와 Worker의 정확한 secret 목록에 `ROUTINE_SHARE_HMAC_KEY` 추가 승인이 필요하다. 이 값이 없으면 루틴 파일의 메모 출처를 서명할 수 없다. 운영 secret은 HOMELAB에서 새로 준비한다.
- Pair Worker는 이미 승인된 운영 `active`와 오버레이, 호환되는 이전 릴리스, 독립 복원 확인과 백업을 요구한다. 최초 운영에는 검수 데이터를 사용하지 않는 새 V86 기준과 독립 원장, 첫 운영 세대 및 이후 원복 기준을 승인하는 별도 관리자 절차가 필요하다. 후보 Compose·Worker에는 DEMO 일일 재생이 편성되어 있지 않다. 동일 커밋의 별도 운영자 명령 `baselineTraining maintain-production-demo`를 실행할 런처·DB 권한과 재기동 계약, Compose·Public Caddy의 승인 세대, 실제 Google·OTP 검증 및 운영 최소 지원 버전은 HOMELAB과 확정한다.
- 로컬 Trivy 이미지 검사에서 Noble BACKEND의 HIGH/CRITICAL은 0건이다. 원본 FRONTEND 핀은 Alpine 패키지 갱신 후에도 Caddy 바이너리에서 HIGH 11건을 검출했다. 전환 전 보안 기준을 충족하는 공식 Caddy 고정 Digest 또는 별도로 승인된 Caddy 빌드가 필요하다. CI의 `verify`와 보호 `main` 게시 조건을 적용한다.
- 빈 PostgreSQL 18.7에서 V86을 적용하고 HOMELAB 후보 Caddyfile을 사용했다. 원본 Compose secret 매핑에서는 백엔드의 DB 초기화가 실패했다. 격리 Compose 복사본에 DB 비밀번호 mount target과 신규 시험용 루틴 파일 키를 추가한 뒤 독립 원장 등록 전 Health 503, 등록 후 Health 200, PWA 0.15.48, 익명 세션 401, CSRF 200 및 Google 로그인 시작 302를 확인했다. 실제 공급자 교환·메일 전송과 운영 DB 역할·시크릿 파일 권한은 HOMELAB 검증 항목이다.

## 최초 검증용 테스트 이미지 (2026-12-20)

| 항목 | BACKEND | FRONTEND |
| --- | --- | --- |
| 검증 커밋 | `8b00df94238561c3be1cd3da09e42f20db8fda53` | `fcc664c8bcbe1c1e35b304eac41894825a8c9018` |
| 테스트 태그 | `test-8b00df94238561c3be1cd3da09e42f20db8fda53` | `test-fcc664c8bcbe1c1e35b304eac41894825a8c9018` |
| GHCR 고정 이미지 | `ghcr.io/bona-stella/overload-server@sha256:3c7aee226221a73e07e667457b4c69935374360e8168727a66b0571a91f90cd3` | `ghcr.io/bona-stella/overload-pwa@sha256:8fb22d7eadc4ee95ef2be9421e2f82a8e3d3639a0ad40c6dc5119dc557f71acb` |
| Linux amd64 Manifest | `sha256:7b5f4374e062bd6c82bdf7057e19871c800a6543d2674b29c6b8a97fbcbff12f` | `sha256:6560ff3cbb633b5db1bf3f8ff9eb0f98cd2bb539f8cd49166e44d2f39075d15e` |
| Push CI·게시 | [성공](https://github.com/Bona-Stella/overload-server/actions/runs/50589873968) | [성공, 게시 작업 재실행 2회차](https://github.com/Bona-Stella/overload-pwa/actions/runs/50603348281/attempts/2) |
| Draft PR CI | [성공](https://github.com/Bona-Stella/overload-server/actions/runs/50589877597) | [성공](https://github.com/Bona-Stella/overload-pwa/actions/runs/50603353181) |
| 이미지 보안 감사 | HIGH/CRITICAL 0건 | HIGH/CRITICAL 0건 |

두 GHCR OCI index Digest는 게시 로그와 별도 레지스트리 조회에서 일치했다. FRONTEND는 npm audit 0건, FAST 769/769, HEAVY 934/934 실행건(보관본 필요 조건부 검사 10건 제외), 운영 빌드 및 정적 파일 39개를 통과했다. 게시 첫 시도에서 GHCR가 `denied`를 반환했으며, 동일 검증 Artifact의 게시 작업만 재실행하여 성공했다. 게시된 PWA는 `0.15.48`, Worker `3bdbe3a7591a1924ca0d72c1`이다.

두 이미지는 작업 브랜치의 테스트 게시 산출물이다. 소유자가 정식 main 이미지 게시를 승인했으며 실제 HOMELAB 운영 배포는 별도 승인 대상이다.

## 최초 이미지의 검증 기준

| 항목 | BACKEND | FRONTEND |
| --- | --- | --- |
| 원격 main 기준 | `f3f023e56c3c0c85595eb69311cd80f68c2a0b2c` | `a71e4aa5ffc20275f5b4ed43f315f3d4e30a6f8e` |
| 테스트 이미지 | `ghcr.io/bona-stella/overload-server:test-<commit>` | `ghcr.io/bona-stella/overload-pwa:test-<commit>` |
| 실행 버전 | `0.0.1-SNAPSHOT`, Flyway V86 | PWA `0.15.48` |
| 런타임 | Java 25, 내부 TCP 8080 | Nginx, 내부 TCP 8080 |
| 테스트 | Gradle 단위, 일회용 PostgreSQL 통합 및 이미지 감사 | npm 감사, lint, FAST, HEAVY, build, Worker 해시 및 이미지 감사 |
| main 필수 체크 | `verify` (Backend CI, GitHub Actions 15368) | `verify` (Frontend CI, GitHub Actions 15368) |

CI는 각 저장소에서 독립 실행한다. HIGH/CRITICAL 취약점 검사와 전체 검증이 성공한 `codex/initial-ci-cd` Push에서 별도 테스트 게시 작업이 `test-<전체 커밋>` 태그를 부여한다. 보호된 `main`의 Push에서 전체 `verify`가 성공하면 `publish-main`이 검증된 이미지 파일의 SHA-256 및 커밋 라벨을 대조한 후 `sha-<전체 커밋>`의 정식 태그로 게시한다. HOMELAB 인수에서는 게시 작업의 Digest와 레지스트리 Manifest를 대조해 Digest를 고정한다.

## 최초 이미지 검증 환경

- [first-ci.env](first-ci.env)의 일반 인증 정책이 적용된다. 예약 developer 계정의 신규 세션·기존 세션은 운영 프로필에서 차단되고, 공개 DEMO는 당일 V86 기준 이력 준비와 독립 복원 원장 개방 이후 이용할 수 있다. 일반 Google OAuth와 이메일 OTP의 자격은 [인증 배포 계약](../../docs/engineering/auth-deployment.md)을 따른다.
- 공개 Caddy 사이트에서 [이미지 라우팅 조각](Caddyfile.images)을 가져온다. `SPRING_UPSTREAM`, `PWA_UPSTREAM`은 전용 내부 주소를 사용하며 컨테이너 포트, DB 및 원장을 외부에 노출하지 않는다. `AUTH_TRUSTED_PROXY_IPS`는 실제 Spring에 연결하는 Caddy 피어를 사용한다.
- `OVERLOAD_PUBLIC_DEMO_DATABASE`, `SPRING_DATASOURCE_*`, `OTP_HMAC_KEY`, `EMAIL_AES_KEY`, `EMAIL_AES_KEY_VERSION`, `EMAIL_SEARCH_HMAC_KEY`, `ROUTINE_SHARE_HMAC_KEY`, `OVERLOAD_RESEND_API_KEY`, `OVERLOAD_RESEND_FROM_EMAIL`, `GOOGLE_CLIENT_ID`, `GOOGLE_CLIENT_SECRET`, Google HTTPS 콜백 및 PWA 복귀 주소는 기존 운영 비밀 설정에서 주입한다. 컨테이너 이미지는 비밀과 실제 DB를 포함하지 않는다. Backend 로그 디렉터리는 서비스 계정이 쓸 수 있는 별도 경로를 사용한다.
- 독립 운영자 작업 `baselineTraining maintain-production-demo`는 Backend와 같은 소스 커밋, 별도 실행 권한 및 기존 전용 설정을 준비한다. [DEMO 일일 재생과 복구](PRIVACY-AND-RECOVERY.md#demo)
- [production Compose](compose.yaml)는 기존 Caddy 업스트림 네트워크, 기존 DB 네트워크 및 기존 비밀·로그·이전 PWA 해시 파일 경로를 참조한다. [Compose 변수](compose.env.example)와 [서버 환경 변수](server.env.example)를 운영 설정에 맞춰 채운다. 비밀은 전용 디렉터리의 파일을 읽기 전용 마운트해 Spring configtree로 전달한다. DB 비밀번호 파일명은 `spring.datasource.password`를 사용한다. 실행 앱의 Flyway는 비활성화하고 전용 스키마 소유/마이그레이션 역할로 V86까지 검증한 DB만 연결한다. 기존 Caddy의 `SPRING_UPSTREAM=overload-server:8080`과 `PWA_UPSTREAM=overload-pwa:8080`은 외부 edge 네트워크의 별칭을 사용한다.
- 이전 PWA 해시 파일은 전환 기간 동안 `/srv/retained/assets/`에 읽기 전용으로 연결한다. `OVERLOAD_APP_LATEST_VERSION=0.15.48`은 현재 이미지의 `release.json`과 함께 공개하고 최소 지원 버전은 기존 확정 정책을 적용한다. 격리 호환 검증은 0.15.47에서 0.15.48로 선택 업데이트를 확인한다.

## 최초 이미지 인수 당시의 확인 항목

두 GitHub Actions 실행의 게시 단계가 성공한 뒤 `ghcr.io/...@sha256:...` 형식으로 고정한다. 공개 HTTPS에서 Spring Health, `/api/v1/app-version`, 정적 `release.json`, Worker 및 이전 해시 자산, Google OAuth 콜백, 이메일 OTP, developer 차단, 공개 DEMO 세션과 일반 회원 데이터 격리를 확인한다. [PWA 배포 순서](../../../overload-pwa/docs/engineering/pwa-updates.md#배포-순서)

YEOBAEK의 `main-protection`은 PR을 요구하고 브랜치 삭제와 강제 푸시를 차단한다. 필수 체크는 GitHub Actions 앱에서 보고해야 하고, 병합 전에 기본 브랜치 최신 상태를 요구한다. OVERLOAD의 필수 체크 컨텍스트는 양쪽 모두 `verify`다. `publish-test` 및 `publish-main`은 별도 게시 작업이다. [YEOBAEK main-protection](https://github.com/Bona-Stella/yeobaek-app/rules/29833776)

2026-12-20 소유자 승인에 따라 기본 브랜치 보호 규칙을 활성화했다. [BACKEND main-protection](https://github.com/Bona-Stella/overload-server/rules/30038473) · [FRONTEND main-protection](https://github.com/Bona-Stella/overload-pwa/rules/30038474)

## 최초 이미지 검증 기록

- 기존 검증 이미지 두 개로 새 production Compose를 별도 edge·DB 네트워크에서 실행했다. V86 사전 적용과 독립 원장 등록 후 실행 앱의 Flyway 비활성화, 읽기 전용 Spring configtree 비밀 주입, 공개 애플리케이션 포트 0개, Health 200 및 Google 시작 302, 익명 세션 401과 관리자 경로 404를 확인했다. DB 비밀번호는 정규 프로퍼티 파일명 `spring.datasource.password`로 공급했다.
- 위 두 GHCR 고정 Digest를 새 일회용 PostgreSQL 18.7 애플리케이션 DB·독립 통제 DB와 Caddy에 연결해 실행했다. 원장 등록 전 Health 503 및 V86 적용, 등록 후 Spring Health 200, 앱 셸·`release.json`·Worker·해시 자산, 익명 세션 401, 검수 및 관리자 공개 경로 404, Google의 승인 URL로 302 응답을 확인했다. PWA 0.15.1 요청은 격리 최소 지원 버전 0.13.0에서 선택 업데이트(`updateRequired=false`)로 확인했다. 실제 HOMELAB의 최소 지원 버전 확정은 별도 운영 정책을 따른다.
- 격리 Docker에서 두 이미지와 Caddy를 연결해 Spring Health, PWA 셸과 OAuth 복귀 경로, `release.json`과 서버 최신·최소 버전의 일치, 익명 세션 401과 검수·관리 경로 404를 확인했다. 버전 조합은 PWA `0.15.48`, 검증용 최소 지원 `0.15.47`, Flyway V86이다.
- 격리 PostgreSQL에서 이전 developer 세션 무효화, 검수 경로 거절, 일반 이메일 OTP, 예약 DEMO와 일반 루틴의 양방향 접근 격리, 오래된 DEMO 기준 이력의 세션 차단을 확인했다. Google OAuth 시작의 외부 Google 리디렉션(302)은 격리 이미지에서 확인했고, 토큰 교환·콜백·세션 생성은 대역 OIDC 공급자로 검증했다. 실제 Google 계정 로그인과 Resend 수신에는 등록된 HTTPS 콜백과 공급자 설정이 필요하다.
- PostgreSQL 18.7에서 V83 이력과 사용자·루틴을 생성한 뒤 V84–V86을 순서대로 적용했다. V86 백업을 원본과 독립된 새 컨테이너에 복원해 V83 체크섬과 사용자·루틴이 유지됨을 확인했다. 복구 CLI의 백업·서비스 재개 기준은 V86이며 이전 백업은 격리 복원 후 마이그레이션을 수행한다. 기존 세션 무효화, 운동 세대 변경 및 이미 삭제한 기록의 재노출 방지도 검증했다.
- 별도 원장에 등록한 격리 V86 DB에서 실제 `reset-production-demo` 명령으로 카탈로그 6판의 DEMO 기준 기록을 생성했다. 작업 전에는 DEMO 로그인이 503을 반환했고, 작업 후 예약 계정으로 로그인해 기준 루틴을 읽었다. 일반 계정 루틴과 DEMO 루틴의 양방향 접근 격리를 확인했다. 자정 상시 실행과 HOMELAB 서비스 감독은 별도 검수 범위다.
- 원본 PWA 0.15.1 검수 번들(Worker `94182fefd51400228027b9ca`)에서 0.15.48로 직접 전환하는 격리 Chromium 검증을 통과했다. 실제 GHCR FRONTEND 고정 Digest에서 복사한 정적 번들(Worker `3bdbe3a7591a1924ca0d72c1`)로도 두 시나리오를 확인했다. 업데이트가 필요한 테스트에서는 IndexedDB v5의 기기 ID·세트·초안·미전송 요청 본문이 보존됐고 두 번째 앱 창이 열려 있으면 전환이 대기했다. 선택 업데이트에서도 저장된 운동 문서가 유지됐다. 운영 최소 지원 버전은 기존 운영 정책을 적용한다. [업데이트 검증](../../../overload-pwa/tests/settings-reload.test.mjs)
- 원격 CI의 독립 검증 및 보안 감사와 GHCR 게시를 모두 완료했다. 위의 이미지 커밋·Digest·CI 실행을 HOMELAB 인수 기준으로 사용한다.

[BACKEND Draft PR](https://github.com/Bona-Stella/overload-server/pull/1) · [FRONTEND Draft PR](https://github.com/Bona-Stella/overload-pwa/pull/1)
