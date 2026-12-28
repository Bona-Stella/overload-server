# 로컬 PostgreSQL · Flyway

로컬 DB를 준비하는 방법과 기준 운동 데이터를 다루는 방법을 적습니다. 어떤 환경을 쓸지는 [환경 선택](test-environment.md#환경-선택)에서 정합니다. 평소 화면 검수는 [공통 4175](test-environment.md#공통-4175)를 사용합니다.

| 환경 | DB | 용도 |
|---|---|---|
| 일반 개발 | `overload_dev`, 루프백 5433 | 아래 [준비](#준비-및-충돌-확인)부터 [중지](#중지-및-재시작)까지 |
| 전용 카탈로그 환경 | `overload_catalog_dev`, 루프백 16484 | 카탈로그 적재, 내부 개발 계정, 공개 체험 계정. 평소에는 없으며 필요할 때 [새로 만든다](#전용-환경-재현-windows와-macos) |
| 일회용 | Testcontainers가 만든 빈 DB | 통합 테스트와 기준 이력 재생 |

## 준비 및 충돌 확인

- JDK 25, 저장소의 Gradle Wrapper, 실행 중인 Docker Desktop Linux 엔진과 Docker Compose가 필요하다.
- Windows PowerShell에서 저장소 루트(`build.gradle` 위치)를 작업 디렉터리로 사용한다.
- WSL 배포판에 PostgreSQL을 설치하거나 WSL/Docker 시스템 설정을 바꿀 필요가 없다.

```powershell
docker version
docker compose version
wsl --status
wsl --list --verbose
docker ps -a --format '{{.Names}} {{.Image}} {{.Ports}} {{.Status}}'
docker volume ls
Get-NetTCPConnection -State Listen | Where-Object LocalPort -in 5432,5433
```

기존 컨테이너·볼륨·DB에는 접속하거나 마이그레이션하지 않는다. 이 구성의 기본 식별자는
프로젝트 `overload-local`, 서비스 `postgres`, 컨테이너 `overload-local-postgres-1`,
볼륨 `overload-local_postgres_data`다. 같은 식별자의 기존 리소스가 있다면 먼저 소유·용도를 확인한다.
기존 PostgreSQL이 흔히 사용하는 5432 대신 **127.0.0.1:5433**에만 공개한다.
5433도 사용 중이면 기존 서비스를 중지하지 말고 `.env`의 `POSTGRES_PORT`를 빈 포트로 변경한다.

## 비밀값 준비

`.env.example`은 비밀번호가 없는 설명 예시이며 `.env`는 Git에서 제외된다.
최초 한 번 아래 명령으로 로컬 전용 비밀번호를 생성한다. 기존 `.env`는 덮어쓰지 않는다.

```powershell
if (Test-Path .env) { throw '.env already exists; keep the existing file.' }
$localPassword = [Convert]::ToHexString([System.Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
$localConfig = (Get-Content .env.example -Raw).Replace('POSTGRES_PASSWORD=', "POSTGRES_PASSWORD=$localPassword")
[System.IO.File]::WriteAllText((Join-Path $PWD '.env'), $localConfig)
Remove-Variable localPassword,localConfig
git check-ignore .env
docker compose config --quiet
```

위 생성 명령은 PowerShell 7 / 최신 .NET 기준이다. 다른 셸에서는 `.env.example`을 `.env`로
복사하고 `POSTGRES_PASSWORD`에 로컬 전용 임의 값을 직접 입력해도 된다.
Compose dotenv와 Spring properties 양쪽에서 동일하게 해석되도록 값은 **따옴표 없이
영문·숫자·밑줄·하이픈만** 사용한다. `.env` 내용이나 비밀값이 펼쳐지는 `docker compose config`
출력을 공유하거나 Git에 추가하지 않는다. 설정 검사는 `--quiet`를 사용한다.

| 변수 | 용도 / 예시 기본값 |
|---|---|
| `POSTGRES_DB` | 새 로컬 개발 DB: `overload_dev` |
| `POSTGRES_USER` | 새 로컬 개발 사용자: `overload_dev` |
| `POSTGRES_PASSWORD` | 필수, 예시 파일에는 비어 있음 |
| `POSTGRES_PORT` | 호스트 루프백 포트: `5433` |

컨테이너 환경변수는 **빈 볼륨 최초 초기화** 때 DB/사용자/비밀번호를 만든다.
기존 볼륨이 있는 상태에서 `.env`만 바꿔도 DB 자격정보가 바뀌지는 않는다.
비밀번호를 분실하거나 접속이 실패해도 볼륨을 지우거나 기존 DB를 초기화하지 말고 원인을 확인한다.
공식 이미지의 초기 사용자는 로컬 개발용 관리자이므로 이 구성을 운영 배포에 그대로 사용하지 않는다.

## 실행 및 접속

```powershell
docker compose up -d --wait --wait-timeout 120 postgres
docker compose ps
.\gradlew.bat --no-daemon bootRun --args='--spring.profiles.active=local'
```

Java가 PATH에 없다면 실제 설치된 JDK 25 경로를 현재 터미널에만 지정한다.

```powershell
$env:JAVA_HOME = 'C:\path\to\jdk-25'
.\gradlew.bat --no-daemon --version
```

`local` 프로필은 루트 `.env`를 명시적으로 읽어 JDBC URL·사용자·비밀번호를 구성한다.
Spring Boot가 Compose를 자동 기동하지 않으므로 DB를 먼저 실행한다. 기본 앱 포트는 8080이다.
아래 접속은 새 Overload DB에만 수행한다(변수를 바꿨으면 그 값으로 대체).

```powershell
docker compose exec postgres psql -U overload_dev -d overload_dev
```

SQL 예시:

```sql
SELECT version, script, checksum, success FROM flyway_schema_history ORDER BY installed_rank;
SELECT count(*) FROM users;
```

`local` 이외의 실행에서는 `.env`를 자동으로 읽지 않는다. 표준 Spring 외부 설정
`SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD`를 제공한다.
이 표준 환경변수는 `local` 프로필에서도 우선하므로, 이전 터미널의 다른 DB 설정이 남아 있지 않은지
확인한다. 기존/운영 DB 주소를 사용하지 않는다. 연결정보가 없거나 DB에 연결할 수 없으면 시작이
실패하며 H2로 대체하지 않는다.

## 스키마 정책

일반 개발용 [Compose](../../compose.yaml)는 PostgreSQL 18과 전용 named volume을 사용한다. 현재 소스는 [Flyway V90](../database/schema.md)이며 공통 검수 4175는 별도의 컨테이너와 볼륨을 사용한다. [공통 검수](test-environment.md#공통-4175)

- Spring Boot가 시작할 때 Flyway가 `classpath:db/migration`의 버전 SQL을 적용·검증한다. Flyway clean과 자동 baseline은 비활성이다. Spring Session 스키마 자동 초기화는 끄고 JPA는 `ddl-auto=validate`를 사용한다.
- 실제 적용 전에 대상·이력·백업·복원 가능성·승인 범위를 확인한다. 적용한 SQL은 유지하고 후속 DDL에 새 버전을 사용한다. 비어 있지 않은 미관리 DB를 자동 baseline이나 초기화로 우회하지 않는다.
- 스키마의 제약, 함수, 제거된 구조는 [DB 설계서](../database/schema.md)와 [ERD](../database/erd.md), 계정·운동 연결은 [Backend 현황](backend.md#11-현재-개발-현황)을 따른다.

## 테스트와 빌드

```powershell
.\gradlew.bat --no-daemon test
.\gradlew.bat --no-daemon integrationTest
.\gradlew.bat --no-daemon build
git diff --check
```

- `test`: DB 없이 컨텍스트 배선·Health MVC·신원 입력·운영 초기값을 검증한다. DB 자동설정 제외와
  JdbcTemplate/트랜잭션 관리자 stub은 컨텍스트 배선 테스트에만 적용하며 실행용 설정에서 DB 오류를 숨기지 않는다.
- `integrationTest`: `postgres` 태그 테스트만 실행한다. Testcontainers PostgreSQL 18.6으로
  각 테스트의 새 컨테이너·빈 DB·임의 포트·임의 비밀번호를 사용한다. `.env` 개발 DB를 사용하지 않는다.
  테스트 클래스패스의 `application-local.yaml`은 개발 `.env` import를 제외하면서 기존 local 쿠키 설정만 유지한다.
  JPA/JDBC의 트랜잭션 경계는 [Backend 영속성 규칙](backend.md#7-jpa-및-트랜잭션-규칙), 인증 검증은 [테스트 환경](test-environment.md)을 따른다.
  최초 적용·V1 업그레이드·재시작 후 이력/사용자 보존, 스키마·제약·실제 HTTP Health,
  계정 중복 경쟁·전체 롤백·소유권/세대·운영 seed를 검증한다.
- `check`와 `build`는 통합 테스트도 포함하므로 Docker가 필요하다.
  Docker가 없으면 통합 테스트는 실패하며 조용히 건너뛰지 않는다.
- 초기 실행은 Gradle 의존성과 PostgreSQL/Ryuk 이미지 다운로드가 필요하다.
  `--offline`은 Gradle 캐시가 준비된 경우에만 사용하며 Docker 이미지 다운로드까지 막지는 않는다.
- 테스트가 만든 일회성 컨테이너·볼륨은 Testcontainers가 정리한다. 개발용 Compose 볼륨과 분리된다.

`local`에서만 HTTP 개발용 세션 쿠키 Secure 예외를 허용한다. 다른 프로필과 production/prod 혼합
프로필은 Secure를 강제한다. 실제 로그인 경로·세션/CSRF와 테스트 fixture의 경계는
[보안·세션 문서](security-session.md)를 따른다.
이메일 OTP의 Resend 실발송은 기본 비활성이다. [키 설정·실발송 승인 조건](email-otp.md)을 따른다.
JDBC 세션은 immediate flush로 저장하며 OTP 성공 응답 전 저장소 확인을 수행한다.
Google OIDC는 별도 [활성화·클라이언트 설정](google-oidc.md)을 사용한다.

Health 계약은 `GET /api/v1/health` → 200 / `{"status":"UP"}`, POST → 405이며
응답은 DB/외부 서비스 상태를 의미하지 않는다.

## 중지 및 재시작

앱 실행 터미널에서 `Ctrl+C`로 서버를 종료한 뒤 DB를 중지한다.

```powershell
docker compose stop postgres
docker compose ps -a
```

재개할 때는 `docker compose up -d --wait --wait-timeout 120 postgres`와 앱 실행 명령을 사용한다.
볼륨은 보존되며 Flyway가 같은 마이그레이션을 중복 적용하지 않는다.
PostgreSQL 18 공식 이미지의 데이터는 `/var/lib/postgresql`에 마운트한 전용 named volume에 저장한다.
컨테이너를 재생성해도 같은 볼륨을 재사용한다. 볼륨 삭제 옵션, prune, 기존 DB 초기화는 수행하지 않는다.
새 메이저 버전으로 이미지 태그만 바꿔 기존 볼륨을 재사용하지 않는다.

<a id="phase-1-04-카탈로그-전용-개발-db"></a>
<a id="phase-2-05-전용-검수-실행"></a>
<a id="phase-1-08-a-전용-앱-제공과-연결-추적"></a>

## 전용 환경 재현 Windows와 macOS

이 환경은 평소에 두지 않으며, 필요할 때 아래 순서로 빈 DB부터 새로 만듭니다. 공통 4175와 DB, 포트, 비밀값이 모두 다릅니다. 컨테이너는 `overload-catalog-dev-postgres-1`, 볼륨은 `overload-catalog-dev_postgres_data`입니다. PostgreSQL은 `127.0.0.1:16484`, Spring은 `127.0.0.1:18184`, PWA는 `http://127.0.0.1:15184`를 사용합니다.

1. 같은 상위 폴더에 두 저장소를 두고 같은 버전의 소스를 준비합니다. JDK 25, Docker, 잠금 파일에 맞는 Node가 필요합니다.
2. 서버 루트에서 `.env.example`을 참고해 Git에서 제외된 `.env.catalog-dev`를 만듭니다. `POSTGRES_DB`와 `POSTGRES_USER`는 `overload_catalog_dev`, `POSTGRES_PORT`는 `16484`입니다. `POSTGRES_PASSWORD`, `OTP_HMAC_KEY`, `ROUTINE_SHARE_HMAC_KEY`와 [이메일 보호 키](auth-deployment.md)는 이 파일에만 둡니다. 기존 볼륨을 이어 쓰면 그 환경의 값을 그대로 사용합니다.
3. DB를 켭니다.

```powershell
docker compose -p overload-catalog-dev --env-file .env.catalog-dev up -d --wait postgres
```

4. Spring을 켭니다. 빈 DB에는 시작할 때 Flyway가 적용됩니다. Windows에서는 다음을 실행합니다.

```powershell
.\gradlew.bat --no-daemon bootJar
$env:OVERLOAD_LOCAL_ENV_FILE = '.env.catalog-dev'
New-Item -Force -ItemType Directory logs/catalog-review | Out-Null
$env:SERVER_TOMCAT_ACCESSLOG_ENABLED = 'true'
$env:SERVER_TOMCAT_ACCESSLOG_DIRECTORY = (Resolve-Path 'logs/catalog-review').Path
$env:SERVER_TOMCAT_ACCESSLOG_PREFIX = 'spring-access'
$env:SERVER_TOMCAT_ACCESSLOG_MAX_DAYS = '3'
$env:SERVER_TOMCAT_ACCESSLOG_PATTERN = '%t %{x-overload-review-request}i %m %U %s %D'
java -jar build/libs/overload-server-0.0.1-SNAPSHOT.jar --spring.profiles.active=local --server.address=127.0.0.1 --server.port=18184 --logging.file.name=logs/catalog-review/spring.log --logging.logback.rollingpolicy.max-file-size=5MB --logging.logback.rollingpolicy.max-history=3 --logging.logback.rollingpolicy.total-size-cap=20MB
```

macOS에서는 Wrapper를 `sh gradlew`로 실행합니다.

```bash
sh gradlew --no-daemon bootJar
mkdir -p logs/catalog-review
OVERLOAD_LOCAL_ENV_FILE=.env.catalog-dev \
SERVER_TOMCAT_ACCESSLOG_ENABLED=true \
SERVER_TOMCAT_ACCESSLOG_DIRECTORY="$(pwd)/logs/catalog-review" \
SERVER_TOMCAT_ACCESSLOG_PREFIX=spring-access \
SERVER_TOMCAT_ACCESSLOG_MAX_DAYS=3 \
SERVER_TOMCAT_ACCESSLOG_PATTERN='%t %{x-overload-review-request}i %m %U %s %D' \
java -jar build/libs/overload-server-0.0.1-SNAPSHOT.jar --spring.profiles.active=local \
  --server.address=127.0.0.1 --server.port=18184 --logging.file.name=logs/catalog-review/spring.log \
  --logging.logback.rollingpolicy.max-file-size=5MB --logging.logback.rollingpolicy.max-history=3 \
  --logging.logback.rollingpolicy.total-size-cap=20MB
```

5. 카탈로그를 적재합니다. 계획에 나온 `confirmation` 값을 `<confirmation>` 자리에 넣습니다.

```powershell
./gradlew.bat catalogLoad '--args=validate --env-file=.env.catalog-dev'
./gradlew.bat catalogLoad '--args=plan --env-file=.env.catalog-dev'
./gradlew.bat catalogLoad '--args=apply --env-file=.env.catalog-dev --expect=<confirmation>'
```

6. PWA 루트에서 `npm ci`, `npm run build` 후 화면을 제공합니다. Windows에서는 같은 환경변수를 `$env:`로 지정합니다.

```bash
mkdir -p logs
OVERLOAD_DEV_API_TARGET=http://127.0.0.1:18184 OVERLOAD_CATALOG_REVIEW_LOG=logs/catalog-review-15184.jsonl \
  node node_modules/vite/bin/vite.js preview --host 127.0.0.1 --port 15184 --strictPort
OVERLOAD_DEV_API_TARGET=http://127.0.0.1:18184 OVERLOAD_CATALOG_REVIEW_LOG=logs/catalog-review-4175.jsonl \
  node node_modules/vite/bin/vite.js preview --host 127.0.0.1 --port 4175 --strictPort
```

iPhone은 [TLS 릴레이](../../../overload-pwa/scripts/catalog-review-tls.mjs)를 `node scripts/catalog-review-tls.mjs <현재 PC의 사설 IPv4>`로 켠 뒤 4176 HTTPS로 엽니다. 인증서와 키는 PWA의 Git 제외 경로 `.local-backups/common-review/lan-tls/`에 둡니다. 4175와 4176은 공통 검수도 사용하므로 동시에 켤 수 없습니다.

종료할 때는 해당 창에서 `Ctrl+C`를 누르고 DB는 같은 Compose 명령의 `stop postgres`로 멈춥니다. 볼륨은 지우지 않습니다. 오류가 나면 릴레이의 `requestId`와 Spring의 `X-Request-ID`를 [관측성 안내](../../../overload-pwa/docs/engineering/observability.md)에 따라 대조합니다.

### 적재 도구와 적용 영수증

단일 Gradle 작업 `catalogLoad`는 `CatalogLoadCommand`를 실행한다. `validate` 단독 실행은 원본 구조를 검사하며 `--env-file`을 주면 Flyway와 실제 근육·활동 참조, 공개·선택 결과를 검사한다. `plan`은 읽기 전용 트랜잭션으로 신규·동일·갱신·검토·충돌을 산출한다. `apply`는 전용 로컬 DB로 한정하고 대상 DB 식별자, 현재 관리 행, Flyway·참조 상태, 원본 해시와 실행 기록에 묶인 계획을 잠금 안에서 재확인한다. 쓰기와 최종 정합성 검사에는 하나의 DB 트랜잭션을 사용한다.

동일 판본과 동일 데이터는 SQL 갱신을 생략한다. 기록된 기존 판본보다 높은 판본은 `--prior=<직전에 적용한 두 Git JSON이 있는 폴더>`를 `plan`과 `apply`에 함께 제공한다. 직전 해시와 DB 관리 필드를 대조하고 변경 항목·필드를 계획에 표시한다. 원본에 없는 행은 검토 항목으로 표시하고 보존하며 부하 의미 변경과 관리 원본 불일치는 충돌로 중단한다.

성공·실패 영수증은 환경 파일 옆 Git 제외 경로 `.env.catalog-dev.receipts.jsonl`에 저장한다. 별도 DB 이력 테이블은 사용하지 않는다. 영수증에는 실제 파일 해시, 기준 Git 리비전과 원본 작업 트리 상태, 판본, 대상, UTC 시각과 수량을 남긴다. DB 커밋 후 영수증 쓰기 실패가 출력되면 DB 상태와 보존된 실행 기록을 확인한다. 영수증이 없는 비어 있지 않은 카탈로그는 다음 쓰기를 중단한다.

[표준 운동 원본 규격](standard-exercise-handoff.md#catalog-source-v1) · [카탈로그 API](../api/standard-exercise-catalog.md) · [카탈로그 적재 도구](../../src/main/java/com/overload/overload_server/catalog/CatalogLoadCommand.java)

<a id="phase-1-05-local-account"></a>

### 내부 개발 계정과 시연 영상

내부 계정은 `developer@overload.test`(`3c395d21-a451-47af-88fe-6951aaa4c5d7`)입니다. 실제 기록은 공통 검수 DB의 같은 계정에 쌓으며 자동으로 복원하지 않습니다. 새로 만든 전용 DB에는 이 계정이 [없습니다](#phase-1-09-b-02-내부-계정-기준-이력-적용). `.env.catalog-dev`에 다음 값을 설정하고 Spring을 다시 시작합니다.

| 키 | 설정 |
|---|---|
| `OVERLOAD_LOCAL_CATALOG_LOGIN_ENABLED` | 이 전용 환경에서만 `true`. 기본값은 `false`. |
| `OVERLOAD_LOCAL_CATALOG_LOGIN_CODE` | 로컬에서 정한 고정 6자리. 동일 파일에서만 확인한다. |
| `OTP_HMAC_KEY` | 기존 전용 DB용 서버 키를 재사용한다. |
| `OVERLOAD_EXERCISE_DEMO_RAPIDAPI_KEY` | 영상 사용 시 현재 구독의 서버 인증 키. |
| `OVERLOAD_EXERCISE_DEMO_ENABLED`, `OVERLOAD_EXERCISE_DEMO_CONFIRMED_FREE_PLAN` | 내부 시연 이용 권한과 무료 한도를 확인한 뒤 둘 다 `true`. |
| `OVERLOAD_EXERCISE_DEMO_REPRESENTATIVES` | 승인된 표준 UUID와 직접 작성한 `운동 검색명\|장비명` 조건을 담은 한 줄 JSON 객체. |

고정 코드는 단일 `local` 프로필, 전용 DB, 루프백 접속, 지정 이메일과 UUID가 모두 맞을 때만 동작합니다. 로그인과 대표 이메일 재인증이 같은 코드를 사용하며 메일을 보내지 않습니다.

영상은 PLUS 권한이 있는 일반 검수 계정으로 확인합니다. 예약 계정 developer와 demo는 TEST라서 PLUS를 줄 수 없습니다. 아래 SQL은 첫 로그인으로 확인한 회원 UUID에 적용합니다.

```powershell
Get-Content -Raw deploy/local/exercise-video-access.sql | docker exec -i overload-catalog-dev-postgres-1 psql -X -U overload_catalog_dev -d overload_catalog_dev -v user_id=<확인한-회원-UUID> -v grant_access=true
```

대표 영상은 [시연 영상 운영 안내](standard-exercise-handoff.md#대표-영상-매핑)를 따르며, 현재 연결한 운동은 다음과 같습니다.

| PPL | 적용 운동 | 검색명 및 장비 조건 |
|---|---|---|
| PUSH | 벤치 프레스 | 벤치 프레스 및 바벨 |
| PUSH | 숄더 프레스 | 앉아서 하는 숄더 프레스 및 덤벨 |
| PUSH | 사이드 레터럴 레이즈 | 레터럴 레이즈 및 덤벨 |
| PUSH | 푸시업 | 푸시업 및 맨몸 |
| PULL | 케이블 해머 컬 | 해머 컬 및 케이블 |
| PULL | 풀업 | 와이드 그립 풀업 및 맨몸 |
| PULL | 벤트오버 레터럴 레이즈 | 리어 델트 플라이 및 덤벨 |
| LEGS | 루마니안 데드리프트 | 루마니안 데드리프트 및 덤벨 |
| LEGS | 고블릿 스쿼트 | 고블릿 스쿼트 및 덤벨 |
| LEGS | 시티드 카프 레이즈 | 시티드 카프 레이즈 및 바벨 |

<a id="phase-1-09-a-기준-루틴-적용"></a>
<a id="phase-1-09-b-기준-운동-이력-생성-및-격리-적용"></a>

## 기준 운동 이력

원본은 `data/fixtures/baseline/`에 있습니다. [루틴](../../data/fixtures/baseline/overload-routines.json) 12개, [운동 매핑](../../data/fixtures/baseline/exercise-mapping.json), [설정](../../data/fixtures/baseline/settings.json), [이력 설정](../../data/fixtures/baseline/training-history.json)입니다. 기준일은 2026-12-07(`Asia/Seoul`)이며 직전 91일을 만듭니다. 월~토에 일정이 있고 일요일은 휴식입니다. 기준일 결과는 수행 85회, 완료 세트 1,225개, 승인 사건 152건입니다.

```powershell
.\gradlew.bat baselineTraining '--args=validate --date=2026-12-07'
.\gradlew.bat baselineTraining '--args=plan --date=2027-01-11'
.\gradlew.bat baselineTraining '--args=apply-isolated --date=2026-12-07 --db=overload_baseline_fixture --owner=baseline@fixture.invalid'
.\gradlew.bat test --tests '*BaselineTrainingPlanTests'
```

`validate`는 원본과 날짜별 계획을 검사하고 `plan`은 요약을 출력합니다. `apply-isolated`는 일회용 PostgreSQL을 만들어 실제 서비스 코드로 이력을 재생하고, 끝나면 함께 닫습니다. 일회용 DB와 fixture 계정만 받습니다.

일일 순환은 가장 오래된 날짜의 모든 기준 세션을 같은 요일의 새 날짜로 옮기고 나머지 90일을 보존한다. 기존 배치의 승인 중량에 해당 세트의 과거 실측값과 당시 승인 중량의 차이를 더한다. 보조 중량의 향상 방향을 반대로 적용하며 맨몸 0kg과 허용 중량 범위를 유지한다. 기준 날짜부터 28일마다 원본 분포를 같은 요일에 재배치한다. 중간 실행 기록 없이도 지정 날짜의 결과를 재현할 수 있다. 날짜 변경 시 실행 명령은 새 격리 DB에 해당 날짜의 계획을 재생한다. 원본이나 동일 날짜의 생성 결과가 바뀌면 데이터셋 판본을 갱신한다.

<a id="phase-1-09-b-02-내부-계정-기준-이력-적용"></a>

### 내부 계정에 적용

공통 검수의 내부 계정에는 실제 기록을 쌓고 있으므로 실행하지 않습니다. 새 전용 환경에서 필요하면 `baselineTraining`의 `apply-catalog-dev`를 사용하며, 대상 DB, 계정 UUID, 현재 운동 세대(`--expect-generation`)가 모두 맞아야 합니다. 지정 UUID의 이메일 신원이 이미 있어야 하며, 빈 DB에서 이 계정을 만드는 공식 명령은 없습니다.

<a id="phase-1-09-c-공개-체험-계정"></a>

## 공개 체험 계정

모두가 `demo@overload.test`(`19ba717d-5187-4386-bdaa-89945b66be68`) 계정 하나를 함께 씁니다. `OVERLOAD_PUBLIC_DEMO_LOGIN_ENABLED=true`일 때 메일과 OTP 없이 로그인하며, 기존 요청 제한, 쿠키 세션, CSRF를 적용합니다. [인증 정책](email-otp.md#공개-체험-계정)

루틴, 일정, 운동, 기록 정정, 통계, 일반 설정을 쓸 수 있습니다. 기기 관리, 신원과 연락처 변경, 전체 초기화, 탈퇴, 영상, Google 연결은 막습니다. 다른 로그인 세션은 같은 계정이어도 진행 중인 운동을 인계하거나 고칠 수 없습니다. [세션 API](../api/workout-sessions.md#공개-체험-계정의-운동-세션)

<a id="work18-public-demo"></a>

### 매일 자동 복원

```powershell
.\gradlew.bat baselineTraining '--args=maintain-public-demo --db=overload_catalog_dev --owner=demo@overload.test --account-id=19ba717d-5187-4386-bdaa-89945b66be68'
```

Spring과 별도인 프로세스로 계속 켜 둡니다. 시작할 때 오늘(KST) 복원이 필요한지 확인하고, 다음 자정에 다시 실행합니다. 실패하면 1분마다 다시 시도하고, 같은 날 이미 복원했으면 건너뜁니다. 운영 서버의 실행은 [배포 안내](../../deploy/production/PRIVACY-AND-RECOVERY.md#demo)를 따릅니다.

기존 세대 삭제·샘플 재생·판정 검증·완료 표시를 한 트랜잭션에서 커밋한다. 활성 운동은 과거 세대에 남지 않으며, 로그인 세션은 유지한다. 지연된 요청과 PWA 저장은 이전 세대로 되돌아갈 수 없다. 같은 계정·다른 로그인 세션에서는 유효한 ACTIVE를 인계하거나 수정할 수 없다. 일반 계정과 데이터, 로그인·연락처 권한을 변경하지 않는다. 기존 수동 복원은 같은 재생 경로를 사용하며, 성공한 날짜는 자동 작업에도 반영한다.

### 수동 복원

현재 운동 세대를 DB에서 확인한 뒤 실행합니다. 계정을 처음 만들 때는 기대 세대 0을 사용합니다.

```powershell
.\gradlew.bat baselineTraining '--args=restore-public-demo --db=overload_catalog_dev --owner=demo@overload.test --account-id=19ba717d-5187-4386-bdaa-89945b66be68 --expect-generation=<현재-운동-세대>'
```

세대가 다르면 중단합니다. 이미 적용한 요청을 다시 보내면 `UNCHANGED`로 끝납니다. 계정 UUID와 로그인은 유지되고, 이전 세대에서 온 쓰기는 `409 DATA_GENERATION_MISMATCH`로 거절합니다.
