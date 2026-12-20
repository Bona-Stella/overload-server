# HOMELAB CI 이미지 인수 계약

## 두 저장소의 검증 기준

| 항목 | BACKEND | FRONTEND |
| --- | --- | --- |
| 원격 main 기준 | `f3f023e56c3c0c85595eb69311cd80f68c2a0b2c` | `a71e4aa5ffc20275f5b4ed43f315f3d4e30a6f8e` |
| 테스트 이미지 | `ghcr.io/bona-stella/overload-server:test-<commit>` | `ghcr.io/bona-stella/overload-pwa:test-<commit>` |
| 실행 버전 | `0.0.1-SNAPSHOT`, Flyway V86 | PWA `0.15.48` |
| 런타임 | Java 25, 내부 TCP 8080 | Nginx, 내부 TCP 8080 |
| 테스트 | Gradle 단위, 일회용 PostgreSQL 통합 및 이미지 감사 | npm 감사, lint, FAST, HEAVY, build, Worker 해시 및 이미지 감사 |
| main 필수 체크 | `verify` (Backend CI, GitHub Actions 15368) | `verify` (Frontend CI, GitHub Actions 15368) |

CI는 각 저장소에서 독립 실행한다. HIGH/CRITICAL 취약점 검사와 전체 검증이 성공한 `codex/initial-ci-cd` Push에서만 별도 게시 작업이 이미지에 `test-<전체 커밋>` 태그를 부여한다. 게시 Digest는 해당 작업의 GitHub Actions 요약에 기록한다. HOMELAB은 두 저장소의 작업 실행과 Digest를 대조한 뒤 인수한다. main의 정식 이미지 게시와 운영 배포는 별도 승인 대상으로 관리한다.

## 운영 실행 환경

- [first-ci.env](first-ci.env)의 일반 인증 정책이 적용된다. 예약 developer 계정의 신규 세션·기존 세션은 운영 프로필에서 차단되고, 공개 DEMO는 당일 V86 기준 이력 준비와 독립 복원 원장 개방 이후 이용할 수 있다. 일반 Google OAuth와 이메일 OTP의 자격은 [인증 배포 계약](../../docs/engineering/auth-deployment.md)을 따른다.
- 공개 Caddy 사이트에서 [이미지 라우팅 조각](Caddyfile.images)을 가져온다. `SPRING_UPSTREAM`, `PWA_UPSTREAM`은 전용 내부 주소를 사용하며 컨테이너 포트, DB 및 원장을 외부에 노출하지 않는다. `AUTH_TRUSTED_PROXY_IPS`는 실제 Spring에 연결하는 Caddy 피어를 사용한다.
- `OVERLOAD_PUBLIC_DEMO_DATABASE`, `SPRING_DATASOURCE_*`, `OTP_HMAC_KEY`, `EMAIL_AES_KEY`, `EMAIL_AES_KEY_VERSION`, `EMAIL_SEARCH_HMAC_KEY`, `ROUTINE_SHARE_HMAC_KEY`, `OVERLOAD_RESEND_API_KEY`, `OVERLOAD_RESEND_FROM_EMAIL`, `GOOGLE_CLIENT_ID`, `GOOGLE_CLIENT_SECRET`, Google HTTPS 콜백 및 PWA 복귀 주소는 기존 운영 비밀 설정에서 주입한다. 컨테이너 이미지는 비밀과 실제 DB를 포함하지 않는다. Backend 로그 디렉터리는 서비스 계정이 쓸 수 있는 별도 경로를 사용한다.
- 독립 운영자 작업 `baselineTraining maintain-production-demo`는 Backend와 같은 소스 커밋, 별도 실행 권한 및 기존 전용 설정을 준비한다. [DEMO 일일 재생과 복구](PRIVACY-AND-RECOVERY.md#demo)
- 이전 PWA 해시 파일은 전환 기간 동안 `/srv/retained/assets/`에 읽기 전용으로 연결한다. `OVERLOAD_APP_LATEST_VERSION=0.15.48`은 현재 이미지의 `release.json`과 함께 공개하고 최소 지원 버전은 기존 확정 정책을 적용한다. 격리 호환 검증은 0.15.47에서 0.15.48로 선택 업데이트를 확인한다.

## 인수 시 확인

두 GitHub Actions 실행의 게시 단계가 성공한 뒤 `ghcr.io/...@sha256:...` 형식으로 고정한다. 공개 HTTPS에서 Spring Health, `/api/v1/app-version`, 정적 `release.json`, Worker 및 이전 해시 자산, Google OAuth 콜백, 이메일 OTP, developer 차단, 공개 DEMO 세션과 일반 회원 데이터 격리를 확인한다. [PWA 배포 순서](../../../overload-pwa/docs/engineering/pwa-updates.md#배포-순서)

2026-12-20에 조회한 YEOBAEK의 `main-protection`은 PR을 요구하고 브랜치 삭제와 강제 푸시를 차단한다. 필수 체크는 GitHub Actions 앱에서 보고해야 하고, 병합 전에 기본 브랜치 최신 상태를 요구한다. OVERLOAD에서 같은 정책을 승인하면 각 저장소의 체크 컨텍스트를 `verify`로 설정한다. `publish-test`는 작업 브랜치 Push의 테스트 게시 작업이다. [YEOBAEK main-protection](https://github.com/Bona-Stella/yeobaek-app/rules/29833776)

2026-12-20 조회에서 두 저장소의 `main`에 적용된 활성 보호 규칙이 없었다. 정식 이미지 게시를 열기 전에 저장소 소유자가 승인된 보호 규칙을 적용하고, 보호된 `main`의 승인된 커밋만 정식 태그를 게시하도록 별도 검토한다.

## 검증 기록

- 격리 Docker에서 두 이미지와 Caddy를 연결해 Spring Health, PWA 셸과 OAuth 복귀 경로, `release.json`과 서버 최신·최소 버전의 일치, 익명 세션 401과 검수·관리 경로 404를 확인했다. 버전 조합은 PWA `0.15.48`, 검증용 최소 지원 `0.15.47`, Flyway V86이다.
- 격리 PostgreSQL에서 이전 developer 세션 무효화, 검수 경로 거절, 일반 이메일 OTP, 예약 DEMO와 일반 루틴의 양방향 접근 격리, 오래된 DEMO 기준 이력의 세션 차단을 확인했다. Google OAuth 시작의 외부 Google 리디렉션(302)은 격리 이미지에서 확인했고, 토큰 교환·콜백·세션 생성은 대역 OIDC 공급자로 검증했다. 실제 Google 계정 로그인과 Resend 수신에는 등록된 HTTPS 콜백과 공급자 설정이 필요하다.
- PostgreSQL 18.7에서 V83 이력과 사용자·루틴을 생성한 뒤 V84–V86을 순서대로 적용했다. V86 백업을 원본과 독립된 새 컨테이너에 복원해 V83 체크섬과 사용자·루틴이 유지됨을 확인했다. 기존 세션 무효화, 운동 세대 변경 및 이미 삭제한 기록의 재노출 방지도 검증했다.
- 별도 원장에 등록한 격리 V86 DB에서 실제 `reset-production-demo` 명령으로 카탈로그 6판의 DEMO 기준 기록을 생성했다. 작업 전에는 DEMO 로그인이 503을 반환했고, 작업 후 예약 계정으로 로그인해 기준 루틴을 읽었다. 일반 계정 루틴과 DEMO 루틴의 양방향 접근 격리를 확인했다. 자정 상시 실행과 HOMELAB 서비스 감독은 별도 검수 범위다.
- 원본 PWA 0.15.1 검수 번들(Worker `94182fefd51400228027b9ca`)에서 0.15.48로 직접 전환하는 격리 Chromium 검증을 통과했다. 업데이트가 필요한 테스트에서는 IndexedDB v5의 기기 ID·세트·초안·미전송 요청 본문이 보존됐고 두 번째 앱 창이 열려 있으면 전환이 대기했다. 선택 업데이트에서도 저장된 운동 문서가 유지됐다. 운영 최소 지원 버전은 기존 운영 정책을 적용한다. [업데이트 검증](../../../overload-pwa/tests/settings-reload.test.mjs)
- 로컬 이미지 두 개에서 Trivy HIGH 및 CRITICAL 항목이 0건이었다. FRONTEND는 npm audit 0건, FAST 769건, 운영 빌드 및 Worker 정적 파일 39개를 확인했다. 전체 CI와 게시 완료는 각 GitHub Actions 실행의 별도 증거가 필요하다.

[BACKEND Draft PR](https://github.com/Bona-Stella/overload-server/pull/1) · [FRONTEND Draft PR](https://github.com/Bona-Stella/overload-pwa/pull/1)
