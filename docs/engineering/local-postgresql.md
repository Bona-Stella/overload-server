# 로컬 PostgreSQL · Flyway

PWA 실제 API 연동에 사용할 격리 환경의 선택, 검토 서버 재개, 전용 테스트 데이터 준비는 [테스트 환경 안내](test-environment.md)를 따릅니다. 이 문서는 로컬 개발용 Compose와 자동 통합 테스트 명령을 설명합니다.

> **개인 개발 DB의 마지막 확인 기록:** 2026-11-01 승인된 V15 재구성 뒤 2026-11-02 승인된 V16·V17 적용과 소량의 검증 데이터 등록이 있었습니다. PHASE 1-04의 신규 전용 DB는 아래 절에서 확인합니다. 이후 문서의 V18~V22 미적용 표기는 당시 기록입니다. 6A에서는 개인 DB에 접속하지 않았으며 현재 실행·데이터·Flyway 상태를 재확인하지 않았습니다. 아래 실행 예시를 개인 DB에 적용하면 대기 migration이 실행될 수 있으므로 대상·영향과 별도 승인을 먼저 확인합니다.

Task 007의 개발 환경이다. Windows/WSL에 PostgreSQL을 직접 설치하지 않는다.
내부 계정·휴식 기본값은 [프로비저닝 문서](account-provisioning.md)를 따른다. 개인 운동 seed는 중단됐다.
운영 서버 연결·배포 설정이 아니다. 이메일 OTP와 선택적 Google OIDC 서버 인증은 구현했으며,
공개 임의 계정 생성 API는 없으며, 운동 루틴·세션·기록·통계는 현재 각 [API 계약](../api/workout-sessions.md)에 구현돼 있다. 아래 환경 안내와 과거 검증 기록을 새 검증 결과로 간주하지 않는다.

## PHASE 1-04 카탈로그 전용 개발 DB

Windows에서는 기존 Compose 파일을 프로젝트 `overload-catalog-dev`와 Git에서 제외된 `.env.catalog-dev`로 실행한다. 신규 컨테이너는 `overload-catalog-dev-postgres-1`, named volume은 `overload-catalog-dev_postgres_data`다. PostgreSQL 18.6은 `127.0.0.1:16484`에서 `overload_catalog_dev`를 제공한다. Backend는 `127.0.0.1:18184`, PWA는 `127.0.0.1:15184`를 사용한다. 공통 검수의 실행 설정은 별도다.

기존 개인 개발 리소스 `overload-local-postgres-1`과 `overload-local_postgres_data`는 보존한다. 전환 전 기존 컨테이너는 정지 상태였고 설정상 호스트 포트는 `127.0.0.1:5433`이었다. 기존 DB의 Flyway 현행 버전은 재조회하지 않았다. 상단 V17은 당시 확인 기록이다.

2026-12-07 04:49:19 KST에 Windows 전용 DB에 V1~V64와 카탈로그 3판을 확인했다. 원본 기준은 BACKEND `7acc7ca7ab3852d456d129e4e9f4416f5b6bd12a`의 변경 없는 카탈로그 디렉터리다. 표준 운동 136종, 제조사 41개, 별칭 433개, 근육 매핑 342개, 기준 근육 32종, 유산소 활동 9종이었다. 신규 선택 134종과 공개 조회 전용 2종을 확인했다. 동일 원본 재적용은 변경 0건이며 카탈로그 행과 생성·수정 시각의 재적용 전후 지문이 같았다. [3판 해시](standard-exercise-handoff.md#catalog-source-phase-1-03-a)

인증된 Backend API에서 운동 목록과 136종의 상세, 웨이트 선택 124종, 유산소 선택 10종 및 제조사 41개를 확인했다. Windows 격리 Chromium에서 실제 PWA 설정 카탈로그를 열어 `천국의 계단` 별칭으로 스텝밀과 계단 아이콘·상세가 표시됨을 확인했다. 테스트용 이메일 발송기만 사용했고 인증은 기존 OTP와 세션 경로를 사용했다. 임시 계정은 대표 이메일 재인증 후 회원 탈퇴 API로 정리했다. 사용자·인증 신원·세션·루틴·일정·수행·승인 이력은 모두 0건이다. 공유 OTP 제한 기록은 탈퇴 계약에 따라 유지됐다. 검증을 마친 뒤 이번에 실행한 로컬 Backend·PWA와 신규 PostgreSQL을 정지했다. 신규·기존 컨테이너와 두 볼륨은 보존했다. [계정 탈퇴 API](../api/account-withdrawal.md)

### 새 PC에서 재현

1. 두 Git 저장소에서 이 구성과 카탈로그를 포함한 리비전을 확보한다. 카탈로그 JSON은 LF로 고정되어 두 OS에서 바이트 해시가 동일하다. Docker Desktop과 JDK 25가 필요하다.
2. 기존 `.env`를 보존하고 `.env.example`을 별도 `.env.catalog-dev`로 복사한다. `POSTGRES_DB`와 `POSTGRES_USER`는 `overload_catalog_dev`, `POSTGRES_PORT`는 사용 가능한 별도 루프백 포트를 지정한다. `POSTGRES_PASSWORD`, `OTP_HMAC_KEY`, `ROUTINE_SHARE_HMAC_KEY`는 개발 PC에서 각각 새로 생성해 그 파일에 저장한다. 셸의 기존 `POSTGRES_*`나 `SPRING_DATASOURCE_*`, `SPRING_FLYWAY_*` 재정의가 섞이지 않도록 확인한다.
3. BACKEND 루트에서 `docker compose -p overload-catalog-dev --env-file .env.catalog-dev up -d --wait postgres`를 실행한다. `docker compose -p overload-catalog-dev --env-file .env.catalog-dev ps`로 대상과 포트를 확인한다. 첫 사용에서는 새 별도 볼륨이어야 한다.
4. PowerShell에서 `$env:OVERLOAD_LOCAL_ENV_FILE = ".env.catalog-dev"`를 설정하고 `./gradlew.bat --no-daemon bootRun '--args=--spring.profiles.active=local --server.address=127.0.0.1 --server.port=18184'`를 실행한다. macOS에서는 `OVERLOAD_LOCAL_ENV_FILE=.env.catalog-dev ./gradlew --no-daemon bootRun '--args=--spring.profiles.active=local --server.address=127.0.0.1 --server.port=18184'`를 사용한다. 새 DB의 Flyway와 Health를 확인한다.
5. BACKEND 루트의 다른 터미널에서 아래 도구를 실행한다. macOS는 `./gradlew.bat`를 `./gradlew`로 바꾼다. `--offline`은 로컬 캐시가 준비됐을 때 붙일 수 있다. 계획 출력의 URL, 수량, 해시, 충돌 유무를 확인한 뒤 같은 계획의 `confirmation` 값을 `apply`에 전달한다.

```powershell
./gradlew.bat catalogLoad '--args=validate --env-file=.env.catalog-dev'
./gradlew.bat catalogLoad '--args=plan --env-file=.env.catalog-dev'
./gradlew.bat catalogLoad '--args=apply --env-file=.env.catalog-dev --expect=<confirmation>'
```

6. FRONT 루트에서 `OVERLOAD_DEV_API_TARGET`을 `http://127.0.0.1:18184`로 설정하고 `npm run dev -- --host 127.0.0.1 --port 15184 --strictPort`를 실행한다. 앱과 카탈로그를 확인한다. macOS에서는 이 절차를 재현할 수 있으며 실제 실행은 이번 단계에서 수행하지 않았다. OS 간 DB 파일이나 볼륨을 복사하지 않는다.

중지할 때는 두 앱 터미널을 `Ctrl+C`로 종료하고 `docker compose -p overload-catalog-dev --env-file .env.catalog-dev stop postgres`를 실행한다. 같은 프로젝트를 다시 시작하면 전용 볼륨을 재사용한다.

### 적재 도구와 적용 영수증

단일 Gradle 작업 `catalogLoad`는 `CatalogLoadCommand`를 실행한다. `validate` 단독 실행은 원본 구조를 검사하며 `--env-file`을 주면 Flyway와 실제 근육·활동 참조, 공개·선택 결과를 검사한다. `plan`은 읽기 전용 트랜잭션으로 신규·동일·갱신·검토·충돌을 산출한다. `apply`는 전용 로컬 DB로 한정하고 대상 DB 식별자, 현재 관리 행, Flyway·참조 상태, 원본 해시와 실행 기록에 묶인 계획을 잠금 안에서 재확인한다. 쓰기와 최종 정합성 검사에는 하나의 DB 트랜잭션을 사용한다.

동일 판본과 동일 데이터는 SQL 갱신을 생략한다. 기록된 기존 판본보다 높은 판본은 `--prior=<직전에 적용한 두 Git JSON이 있는 폴더>`를 `plan`과 `apply`에 함께 제공한다. 직전 해시와 DB 관리 필드를 대조하고 변경 항목·필드를 계획에 표시한다. 원본에 없는 행은 검토 항목으로 표시하고 보존하며 부하 의미 변경과 관리 원본 불일치는 충돌로 중단한다.

성공·실패 영수증은 환경 파일 옆 Git 제외 경로 `.env.catalog-dev.receipts.jsonl`에 저장한다. 별도 DB 이력 테이블은 사용하지 않는다. 영수증에는 실제 파일 해시, 기준 Git 리비전과 원본 작업 트리 상태, 판본, 대상, UTC 시각과 수량을 남긴다. DB 커밋 후 영수증 쓰기 실패가 출력되면 DB 상태와 보존된 실행 기록을 확인한다. 영수증이 없는 비어 있지 않은 카탈로그는 다음 쓰기를 중단한다.

[표준 운동 원본 규격](standard-exercise-handoff.md#catalog-source-v1) · [카탈로그 API](../api/standard-exercise-catalog.md) · [카탈로그 적재 도구](../../src/main/java/com/overload/overload_server/catalog/CatalogLoadCommand.java)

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

일반 개발용 Compose는 `postgres:18.6-alpine`과 전용 named volume을 사용한다. 현행 목표는 [Flyway V64](../database/schema.md)이며 공통 검수 4175는 별도의 기존 컨테이너·볼륨을 사용한다. [공통 검수](test-environment.md#공통-4175)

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

## 근거

- [Spring Boot 4.1.2 의존성 관리](https://docs.spring.io/spring-boot/appendix/dependency-versions/coordinates.html)
- [Spring Boot Flyway 초기화](https://docs.spring.io/spring-boot/how-to/data-initialization.html)
- [PostgreSQL 공식 이미지 · 18 데이터 경로](https://hub.docker.com/_/postgres)
- [Testcontainers PostgreSQL 모듈](https://java.testcontainers.org/modules/databases/postgres/)
