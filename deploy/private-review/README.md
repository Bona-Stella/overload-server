# OVERLOAD 비공개 1차 검수 v0.15.5

Linux 단일 호스트에서 JDK 25, Docker Compose v2, Caddy 2.10 이상을 사용한다. DNS가 해당 호스트를 가리키게 하고 HTTPS에 필요한 80·443을 Caddy에서 사용할 수 있게 준비한다. Spring과 PostgreSQL은 호스트 루프백에 연결된다. 배포 파일에는 비밀번호, 키, 기존 DB 데이터가 없다.

아래 Caddy 실행 절차는 독립 검수 호스트용이다. HOMELAB에 배포할 때는 공통 Caddy·ACME 환경과 기존 CI/CD를 사용하며 비공개 검수용 Basic 인증·내부 헤더 계약을 기존 사이트 설정에 적용한다. [운영 책임과 연동 계약](../../docs/engineering/auth-deployment.md#운영-책임)

## 처음 실행

1. 패키지를 독립 디렉터리에 풀고 `sha256sum -c SHA256SUMS`로 파일을 확인한다.
2. `cp review.env.example review.env && chmod 600 review.env`를 실행한다. 호스트 이름과 검수자별 Caddy 비밀번호 해시를 채운다. 각 계정에 별도의 비밀번호를 할당하고 `caddy hash-password`로 만든 해시를 작은따옴표 안에 넣는다. 두 비밀번호를 안전한 경로로 각각 공유한다. `OVERLOAD_PRIVATE_REVIEW_PROXY_KEY`와 새 DB 비밀번호는 각각 `openssl rand -hex 32`로 생성한다. 이메일 암호화 키와 검색 키는 각각 `openssl rand -base64 32`로 생성한다. 재시작이나 재배포 시 기존 DB의 키를 유지한다. [Caddy basic_auth](https://caddyserver.com/docs/caddyfile/directives/basic_auth)
3. `bash review.sh init`으로 전용 PostgreSQL 18.7, Flyway V83, 표준 카탈로그 6판과 두 예약 계정을 초기화한다. 루틴과 운동 기록은 비어 있다. 같은 패키지에서 다시 실행하면 이미 있는 계정과 운동을 유지한다.
4. 각 터미널에서 `bash review.sh app`, `bash review.sh proxy`를 실행한다. Caddy 프로세스에 80·443 바인드 권한이 필요하다. 앱은 루프백의 `GET /api/v1/health`에서 UP을 확인할 수 있다.
5. HTTPS 주소를 열어 브라우저 검수 인증에 `developer@overload.test` 또는 `demo@overload.test`로 로그인한다. 앱 로그인 화면에서 같은 이메일을 입력하고 계속한다. 앱 OTP 입력과 메일 전송은 생략된다. 다른 검수 계정으로 전환할 때는 새 브라우저 프로필을 사용한다. 최신 앱은 v0.15.5이며 최소 지원 버전은 v0.13.0이다.

## 기존 배포에서 갱신

새 패키지를 별도 디렉터리에 풀어 `sha256sum -c SHA256SUMS`로 검증한다. 운동 저장 수정에는 `overload-server.jar`와 `pwa/`가 모두 필요하다. HOMELAB은 기존 실행 정의와 설정을 사용해 수정된 JAR을 적용하고 이전 해시 자산을 보존한 상태로 새 셸·Worker·`release.json`을 배포한다. 정적 파일을 확인한 뒤 실행 정의의 최신 버전을 `0.15.5`로 공개한다. 독립 검수 호스트는 앱과 Caddy를 중지하고 새 JAR, `review.sh` 및 `pwa/`를 기존 디렉터리에 병합한 뒤 두 서비스를 다시 시작한다. 두 환경 모두 기존 비밀 설정과 PostgreSQL 볼륨을 사용한다. Flyway V83과 최소 지원 버전 v0.13.0을 유지하며 설치 앱에서는 선택형 업데이트를 적용한다.

## 적용 범위

설치 앱에서 브라우저 검수 인증을 다시 입력해야 하면 브라우저에서 `/?review-access=1`을 연다. 정적 PWA 파일은 서비스 워커의 자격 증명 없는 해시 검증에 필요하다. Spring API에는 검수 인증이 적용된다.

이 파일은 비공개 검수 환경 전용이다. Caddy가 브라우저 검수 인증을 통과한 이메일과 내부 키를 Spring에 전달한다. Spring은 브라우저에서 입력한 이메일, 이미 초기화된 예약 계정, 앱 세션의 소유자를 검증한다. Google OAuth와 일반 이메일 OTP 가입·로그인은 애플리케이션 설정과 검수 프록시에서 차단한다. 공동 DEMO의 장치별 편집권과 계정 관리 제한은 기존 서버 규칙을 따른다. 자동 DEMO 초기화는 이 수동 패키지에 포함되지 않는다.

중지할 때 각 터미널에서 Ctrl+C로 앱과 Caddy를 종료하고 필요하면 `docker compose --env-file review.env stop postgres`를 실행한다. DB 볼륨, 검수 계정과 운동 데이터는 후속 실행에서 재사용한다.

