# 로컬 PostgreSQL · Flyway

이 문서는 PHASE 1 전용 개발·검수 환경과 기준 데이터의 실행 절차를 설명한다. 일반 개발용 Compose, 공통 검수, 일회용 통합 검증은 [환경 선택](test-environment.md#환경-선택)을 따른다.

**V88 소스와 실제 환경.** [계정별 가이드 상태](../database/schema.md#user_guide_states)는 일회용 PostgreSQL에서만 검증했다. 현행 공지·기준 데이터·공개 체험 정비·복원 도구의 스키마 검사도 V88이다. 기존 공통·개인·보존 DB에 V88이 적용됐다고 추정하지 않는다. 이전 적용 기록을 재현할 때는 해당 리비전의 도구와 DB를 짝지어 사용한다. 실제 전환은 별도 적용 범위다.

## PHASE 2-05 전용 검수 실행

PHASE 2-06-A-01에서 같은 전용 DB에 V69를 적용했다. 최신 Spring과 PWA가 아래 PC·LAN HTTPS 주소에서 Health UP을 반환한다. 계정·세대·루틴·일정·운동·승인·디로딩 기간과 계획의 수량 및 지문을 적용 전후 대조했다. [2-06-A-01 작업 기록](../plans/phase-2-deloading.md#2-06-a-01-공통-ui-피드백-및-완료-당일-수동-복귀)

Windows의 기존 전용 DB에 Flyway V68을 적용하고 최신 Spring과 PWA를 실행했다. PC는 [127.0.0.1:15184](http://127.0.0.1:15184/), LAN HTTPS는 [192.168.0.3:4176](https://192.168.0.3:4176/)을 사용한다. 양쪽에서 같은 빌드와 Spring Health UP을 확인했다. Spring과 PostgreSQL은 기존 루프백 18184·16484를 유지한다. LAN은 기존 CA와 TLS 릴레이를 사용한다.

V67→V68 전후 계정 ID·운동 세대 2개, 루틴 24개, 활성 일정 상태 2개, 운동 세션 170개, 공식 승인 사건 304개의 수량과 지문이 일치했다. 자동 검수의 운동 쓰기와 복원은 일회용 DB에서 실행했다. iPhone은 PC와 같은 LAN에서 기존 검수 CA를 신뢰한 뒤 Safari 또는 설치형 앱으로 연다. [실제 검수 결과](../plans/phase-2-deloading.md#2-05-검수-결과)

## PHASE 1 최종 상태

2026-12-08 문서 대조 기준 BACKEND는 `e2f5435`, FRONT는 `400748b`와 기존 PHASE 1-09-C 작업 트리 변경이다. Windows 전용 환경의 마지막 검증은 PostgreSQL 18.6, Flyway V67, 카탈로그 6판(운동 136종·제조사 41개)이다. DB·Spring은 각각 루프백 16484·18184, PC는 15184, LAN HTTPS는 4176을 사용한다. 공통 4175의 V62는 별도 환경의 마지막 전환 이력이다. [실행·요청 추적](#phase-1-08-a-전용-앱-제공과-연결-추적)

| 단계 | 완료 범위 |
| --- | --- |
| 1-09-A | 기준 루틴 12개와 운동·제조사 매핑, 기본 PPL 일정 및 계정 설정 구축 |
| 1-09-B | 원본 1판, 91일 이력 생성, 일일 순환과 28일 재배치 및 격리 재생 검증 |
| 1-09-B-02 | Windows 내부 개발 계정에 기준 이력 적용 및 DB·API·Chromium 검증. 이후 운동은 누적 |
| 1-09-C | Windows PC·LAN 검수 범위에서 공유 공개 계정 로그인, 권한·운동 세션 보호 및 수동 복원 적용 |

최종 대조는 소스·Git 이력·설정과 기존 검증 기록을 사용했다. Mac에서 이 전용 환경을 처음부터 구성하는 검수와 남은 iPhone Safari·설치형 PWA 실기기 검수는 미완료다. 실제 인터넷 공개·서버 배포, Google OAuth·이메일 실발송 연동 검수, 공개 계정의 한국 시간 00:00 자동 복원은 PHASE 3 범위다. 간헐적 조회 경고와 과거 `ECONNRESET`의 근본 원인은 미확정이며 확인 범위는 연결 추적 절의 기록을 따른다.

PHASE 2는 [디로딩 v1.8](../../../overload-pwa/docs/product/Overload_Deloading_Design_Specification_v1.8.md)과 [개발·검수 계획](../plans/phase-2-deloading.md)을 따른다. 기준 이력으로 검증 가능한 범위를 먼저 확인하고 원본에 없는 발동 조건과 경계에 최소 표본을 사용한다.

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

## 전용 환경 재현 Windows와 macOS

### 저장소와 PostgreSQL 준비

1. 같은 상위 폴더에 `overload-server`와 `overload-pwa`를 두고 카탈로그·fixture·공개 계정의 서버와 PWA 변경을 모두 포함한 동일 소스를 준비한다. Git HEAD와 필요한 작업 트리 변경을 함께 대조한다. JDK 25, Docker Linux 엔진과 Compose, 프로젝트 잠금 파일에 맞는 Node/npm을 사용한다.
2. 각 호스트의 BACKEND 루트에서 `.env.example`을 참고하여 전용 `.env.catalog-dev`를 준비하고 기존 `.env`를 보존한다. `POSTGRES_DB`·`POSTGRES_USER`는 `overload_catalog_dev`, `POSTGRES_PORT`는 `16484`를 사용한다. `baselineTraining`의 실제 적용 모드가 이 DB와 포트를 검사한다. 새 환경의 `POSTGRES_PASSWORD`, `OTP_HMAC_KEY`, `ROUTINE_SHARE_HMAC_KEY`는 해당 호스트의 비공개 파일에 설정한다. 기존 볼륨이나 서명된 파일을 이어 쓰는 경우에는 그 환경의 설정을 확인한다. 셸의 `POSTGRES_*`·`SPRING_DATASOURCE_*`·`SPRING_FLYWAY_*` 재정의가 대상에 섞이지 않게 한다.
3. BACKEND 루트에서 두 OS 모두 `docker compose -p overload-catalog-dev --env-file .env.catalog-dev up -d --wait postgres`를 실행하고 같은 명령 접두어의 `ps`로 매핑을 확인한다. Compose의 PostgreSQL 18.6은 루프백에 바인딩된다. 각 호스트는 자기 컨테이너와 named volume을 사용한다. 같은 Git 소스·기준 판본·대상 날짜는 동일한 논리적 기준 데이터를 재현하며 이후 루틴·운동 변경은 호스트별로 독립적으로 누적된다.

### Spring·카탈로그·기준 이력

Windows는 [전용 Spring 기동과 요청 추적](#phase-1-08-a-전용-앱-제공과-연결-추적), macOS는 아래 셸 명령을 사용한다. Windows의 Wrapper는 `.\gradlew.bat`, Mac은 실행 비트가 없는 Wrapper를 `sh gradlew`로 실행한다. 빈 전용 DB는 Spring 시작 때 Flyway가 적용된다. Health와 [현재 Flyway 버전](../database/schema.md)을 확인한 뒤 카탈로그를 준비한다.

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

다른 BACKEND 터미널에서 카탈로그 6판을 검증하고 계획을 확인한다. 새 DB에 적용할 때 계획의 `confirmation` 값을 `<confirmation>` 자리에 넣는다. 기존 전용 볼륨에서는 설치된 판본과 영수증을 먼저 확인한다. 아래는 Windows 표기이며 Mac에서는 명령의 Wrapper 부분만 바꾼다.

```powershell
./gradlew.bat catalogLoad '--args=validate --env-file=.env.catalog-dev'
./gradlew.bat catalogLoad '--args=plan --env-file=.env.catalog-dev'
./gradlew.bat catalogLoad '--args=apply --env-file=.env.catalog-dev --expect=<confirmation>'
```

계정과 데이터 적재는 다음 경로를 사용한다.

- **공개 계정**은 [수동 복원 명령](#phase-1-09-c-공개-체험-계정)의 `--expect-generation=0`으로 빈 환경에 생성하고 같은 트랜잭션에서 기준 이력을 적용할 수 있다. 해당 호스트에 허용된 경우 공개 체험 플래그를 설정한 뒤 Spring을 기동하거나 재기동한다.
- **내부 개발 계정**의 현재 고정 OTP와 `apply-catalog-dev`는 지정 UUID에 연결된 기존 이메일 신원을 요구한다. 적용 명령은 지정 대표 연락처의 `LOCAL_TEST` 증명 출처도 확인한다. 빈 Mac DB에서 이 내부 계정을 초기 구성하는 공식 명령은 없다. 승인된 기존 신원이 준비된 환경에서만 [내부 계정 절차](#phase-1-09-b-02-내부-계정-기준-이력-적용)를 사용한다. 이 TEST 계정은 디로딩 검수에 사용한다. 영상은 승인된 공급자 설정과 별도의 일반 PLUS 검수 계정을 사용한다.
- **일회 검증**은 날짜를 지정할 수 있는 [`validate`, `plan`, `apply-isolated`](#phase-1-09-b-기준-운동-이력-생성-및-격리-적용)를 사용한다. 실제 적용 모드는 한국 시간의 오늘만 받는다. 이전 날짜를 비교할 때는 계획 또는 격리 재생을 사용한다.

### PWA와 iPhone HTTPS

FRONT 루트에서 새 체크아웃의 의존성은 `npm ci`로 준비하고 `npm run build`를 실행한다. Windows는 [기존 Vite preview·TLS 실행](#phase-1-08-a-전용-앱-제공과-연결-추적)을 따른다. Mac에서는 아래 preview 명령을 각 터미널에서 하나씩 실행한다.

```bash
mkdir -p logs
OVERLOAD_DEV_API_TARGET=http://127.0.0.1:18184 OVERLOAD_CATALOG_REVIEW_LOG=logs/catalog-review-15184.jsonl \
  node node_modules/vite/bin/vite.js preview --host 127.0.0.1 --port 15184 --strictPort
OVERLOAD_DEV_API_TARGET=http://127.0.0.1:18184 OVERLOAD_CATALOG_REVIEW_LOG=logs/catalog-review-4175.jsonl \
  node node_modules/vite/bin/vite.js preview --host 127.0.0.1 --port 4175 --strictPort
```

Mac의 현재 사설 LAN IPv4를 확인한다. 전용 [TLS 릴레이](../../../overload-pwa/scripts/catalog-review-tls.mjs)는 전달 대상이 루프백 4175이며 같은 /24 및 Origin 제한을 적용한다. 이 호스트 IP를 SAN에 포함하고 iPhone이 신뢰하는 서버 인증서와 개인 키를 FRONT의 Git 제외 경로 `.local-backups/common-review/lan-tls/server.pem`과 `server-key.pem`에 준비한다. Mac 인증서 발급과 신뢰 설정은 추가 준비 항목이다. iPhone에는 서명 CA의 공개 인증서만 설치하고 신뢰를 설정한다. FRONT 루트에서 `node scripts/catalog-review-tls.mjs <현재-호스트-IPv4>`를 실행하고 PC는 `http://127.0.0.1:15184/`, iPhone은 `https://<현재-호스트-IPv4>:4176/`에서 확인한다. Windows의 IP나 절대 경로 대신 각 호스트의 값을 사용한다.

터미널 실행은 해당 PWA·TLS·Spring 창에서 `Ctrl+C`로 종료한다. Windows에서 분리 기동한 프로세스는 [리스너 확인 절차](#phase-1-08-a-전용-앱-제공과-연결-추적)를 따른다. PostgreSQL은 BACKEND 루트에서 `docker compose -p overload-catalog-dev --env-file .env.catalog-dev stop postgres`로 중지하고 동일 프로젝트의 `up -d --wait postgres`로 재실행한다. 기존 볼륨을 재사용한다. Mac 명령은 현재 Wrapper·Compose·실행기 계약에 맞춰 기록했으며 실제로 실행하지 않았다.

### 적재 도구와 적용 영수증

단일 Gradle 작업 `catalogLoad`는 `CatalogLoadCommand`를 실행한다. `validate` 단독 실행은 원본 구조를 검사하며 `--env-file`을 주면 Flyway와 실제 근육·활동 참조, 공개·선택 결과를 검사한다. `plan`은 읽기 전용 트랜잭션으로 신규·동일·갱신·검토·충돌을 산출한다. `apply`는 전용 로컬 DB로 한정하고 대상 DB 식별자, 현재 관리 행, Flyway·참조 상태, 원본 해시와 실행 기록에 묶인 계획을 잠금 안에서 재확인한다. 쓰기와 최종 정합성 검사에는 하나의 DB 트랜잭션을 사용한다.

동일 판본과 동일 데이터는 SQL 갱신을 생략한다. 기록된 기존 판본보다 높은 판본은 `--prior=<직전에 적용한 두 Git JSON이 있는 폴더>`를 `plan`과 `apply`에 함께 제공한다. 직전 해시와 DB 관리 필드를 대조하고 변경 항목·필드를 계획에 표시한다. 원본에 없는 행은 검토 항목으로 표시하고 보존하며 부하 의미 변경과 관리 원본 불일치는 충돌로 중단한다.

성공·실패 영수증은 환경 파일 옆 Git 제외 경로 `.env.catalog-dev.receipts.jsonl`에 저장한다. 별도 DB 이력 테이블은 사용하지 않는다. 영수증에는 실제 파일 해시, 기준 Git 리비전과 원본 작업 트리 상태, 판본, 대상, UTC 시각과 수량을 남긴다. DB 커밋 후 영수증 쓰기 실패가 출력되면 DB 상태와 보존된 실행 기록을 확인한다. 영수증이 없는 비어 있지 않은 카탈로그는 다음 쓰기를 중단한다.

[표준 운동 원본 규격](standard-exercise-handoff.md#catalog-source-v1) · [카탈로그 API](../api/standard-exercise-catalog.md) · [카탈로그 적재 도구](../../src/main/java/com/overload/overload_server/catalog/CatalogLoadCommand.java)

<a id="phase-1-05-local-account"></a>

## PHASE 1-05 내부 개발 계정과 시연 영상

일반 내부 계정은 `developer@overload.test`다. Windows 전용 DB에서 기존 OTP 로그인으로 생성한 회원 UUID는 `3c395d21-a451-47af-88fe-6951aaa4c5d7`이다. 같은 볼륨을 이어 쓰면 이메일 로그인 신원과 계정 UUID를 유지한다. [기준 이력 적용](#phase-1-09-b-02-내부-계정-기준-이력-적용) 이후 실제 루틴·운동 데이터를 누적한다. 승인된 영상 접근과 일반 운동 기능, 24시간 유휴 만료 및 기존 기기 인계 정책을 사용한다. 일일 복원 대상은 공개 계정이다.

기존 전용 DB에는 위 절의 DB·서버·PWA 기동 명령을 사용한다. Backend 루트의 Git 제외 파일 `.env.catalog-dev`에서 다음 값을 비공개 편집기로 설정한다. OTP 숫자는 앞자리 0을 포함한 6자리 문자열이다.

| 키 | 설정 |
|---|---|
| `OVERLOAD_LOCAL_CATALOG_LOGIN_ENABLED` | 이 전용 환경에서만 `true`. 기본값은 `false`. |
| `OVERLOAD_LOCAL_CATALOG_LOGIN_CODE` | 로컬에서 정한 고정 6자리. 동일 파일에서만 확인한다. |
| `OTP_HMAC_KEY` | 기존 전용 DB용 서버 키를 재사용한다. |
| `OVERLOAD_EXERCISE_DEMO_RAPIDAPI_KEY` | 영상 사용 시 현재 구독의 서버 인증 키. |
| `OVERLOAD_EXERCISE_DEMO_ENABLED`, `OVERLOAD_EXERCISE_DEMO_CONFIRMED_FREE_PLAN` | 내부 시연 이용 권한과 무료 한도를 확인한 뒤 둘 다 `true`. |
| `OVERLOAD_EXERCISE_DEMO_REPRESENTATIVES` | 승인된 표준 UUID와 직접 작성한 `운동 검색명\|장비명` 조건을 담은 한 줄 JSON 객체. |

Backend는 단일 `local` 프로필, `OVERLOAD_LOCAL_ENV_FILE=.env.catalog-dev`, 서버 및 요청 원격 주소 `127.0.0.1`, 전용 `overload_catalog_dev` 연결, 지정 이메일과 기존 사용자 UUID를 확인한다. 설정 변경 후 Backend를 다시 시작한다. PWA `http://127.0.0.1:15184/`에서 기존 6자리 OTP 화면을 사용한다. PHASE 1-06부터 로그인과 대표 테스트 이메일 재인증은 같은 고정 코드를 사용하며 메일 발송, 일반 발급 카운터와 재발급 대기시간을 적용하지 않는다. 목적별 챌린지, 오답 보호, 세션 보안과 민감 작업의 최종 확인은 유지한다. 기존 지정 계정은 로그인 시 검증용 대표 연락처를 등록하고 민감 작업 전에 별도의 재인증으로 `LOCAL_TEST` 증명을 발급받는다. 이 증명의 범위는 지정 테스트 이메일이다. [이메일 OTP 계약](email-otp.md#지정-카탈로그-개발-계정의-공통-이메일-otp)

영상 검수는 일반 검수 계정에 PLUS를 부여해 진행한다. 첫 로그인 후 세션의 UUID와 대상 DB의 회원을 확인하고 아래 SQL을 실행한다. 예약 developer·demo는 TEST이므로 영상용 PLUS 부여가 거절된다. macOS에서는 같은 `docker exec -i` 명령에 `< deploy/local/exercise-video-access.sql`을 사용한다. 새 DB의 회원 UUID는 첫 로그인 결과에서 확인한다.

```powershell
Get-Content -Raw deploy/local/exercise-video-access.sql | docker exec -i overload-catalog-dev-postgres-1 psql -X -U overload_catalog_dev -d overload_catalog_dev -v user_id=<확인한-회원-UUID> -v grant_access=true
```

대표 영상 후보 및 매핑은 [시연 영상 운영 안내](standard-exercise-handoff.md#대표-영상-매핑)를 따른다. 바벨 벤치 프레스는 `OVERLOAD_EXERCISE_DEMO_REPRESENTATIVES={"c2171c1a-e648-425d-992f-c42b198906f4":"bench press|barbell"}` 형태로 연결한다. Git 제외 `.env.exercise-demo.local`은 기존 공통 검수 실행기에서 읽으며 전용 개발 Backend에는 위의 `.env.catalog-dev`를 사용한다.

2026-12-07 Windows에서는 기존 V64·카탈로그 3판으로 고정 코드 로그인, 오답 거부와 기존 일반 이메일 경로, 동일 UUID 재로그인, 로그아웃을 확인했다. PWA에서는 하이 로우의 별칭 검색·부위 필터·상세 복귀와 정사각형 미제공 상태를 확인했다. 표준 운동 136종과 제조사 41개를 확인했고 계정·이메일 신원·영상 권한은 각각 한 건을 보존했다. 대표 이메일, 활성 브라우저 세션, 루틴, 운동 세션, 영상 사용량은 각 0건이었다. 공급자 키가 기존 로컬 설정에 없어 실제 영상 확보와 외부 MP4 재생은 검증하지 못했다. macOS는 같은 파일명과 환경변수로 재현한다. 실제 macOS 실행과 누적 데이터 복제는 별도 확인이 필요하다.

같은 날 공급자 설정을 추가한 뒤 RapidAPI에서 활성 Basic과 월 2,000회 한도를 확인했다. 동작·장비와 MP4 주소를 확인한 표준 운동 10종을 전용 환경에 연결했다. 136종 중 정확 일치 10종, 동일 PPL 대체 114종, PPL 미지정 미제공 12종이다. 이는 현재 카탈로그와 대표 설정으로 계산한 건수다. 매 요청에서 공급자 검색·상세가 일치할 때만 실제 재생 주소를 제공한다.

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

격리 Chromium의 실제 PWA에서는 벤치 프레스·고블릿 스쿼트·풀업의 정확 일치 영상과 하이 로우의 동일 PULL 대체 영상인 벤트오버 레터럴 레이즈를 재생했다. 플랭크는 기존 미제공 상태, 비로그인 요청은 401을 확인했다. HTML·CSS·JavaScript는 정적 셸에 있었고 영상 API 및 MP4는 Cache Storage에서 제외됐다. CDN의 실제 부분 응답은 `206`과 `Cache-Control: max-age=14400`을 반환했다. 검수 재생에서 디스크 캐시 적중은 없었으며 일반 브라우저의 HTTP 캐시는 CDN 응답 정책을 따른다.

PHASE 1-05-B에서는 포화된 일반 발급 카운터를 사용하는 격리 DB에서 지정 계정의 즉시 재발급과 로그인을 확인했다. Windows 전용 DB의 PWA에서도 오답 거부, 즉시 재발급, 로그아웃 직후 동일 회원 UUID로 로그인, 변경 전후 일반 OTP 카운터 일치를 확인했다. 앱의 영상 사용량은 일·월 각각 4회였다. RapidAPI의 Basic 사용량은 확인 기간에 0.65%에서 3.30%로 변했고 구독 변경 없이 월 무료 한도 내에서 검증했다.

외부 공개 테스트 계정의 인증과 복원은 [PHASE 1-09-C](#phase-1-09-c-공개-체험-계정)를 따른다. 내부 계정의 일회 기준 이력 적용과 이후 기록 누적은 [PHASE 1-09-B-02](#phase-1-09-b-02-내부-계정-기준-이력-적용)를 따른다.

## PHASE 1-06 전용 DB 루틴 파일·운동 데이터 초기화

2026-12-07 Windows 전용 `overload_catalog_dev`에 Flyway V65를 적용했다. 지정 계정 `developer@overload.test` (UUID `3c395d21-a451-47af-88fe-6951aaa4c5d7`)는 기존 이메일 신원과 영상 접근 권한을 유지했다. 대표 테스트 이메일은 `LOCAL_TEST`로 기록한다. 실제 영상 호출은 하지 않았으며 영상 사용량의 저장된 일·월 값은 각각 4회였다. 표준 운동 136종과 제조사 41개를 보존했다.

PWA에서 최초 v1 JSON을 가져와 웨이트 6종과 유산소 4종을 확인했다. 루틴 이름·구성·장비·목표와 주간 일정 1개를 변경하고, 벤치 프레스 42.5kg × 8회 한 세트를 수행한 뒤 운동을 종료했다. 루틴 편집 승인 두 건과 종료 검토 승인 한 건이 성장에 반영됐다. 최종 벤치 프레스 승인값 37.5kg과 어시스트 풀업 보조값 22.5kg을 포함한 v1 파일을 PWA에서 다운로드했다.

대표 이메일 재인증에서 즉시 재요청과 오답 거부를 확인하고 지정 계정의 공식 UI 최종 확인을 한 번 실행했다. 세대 `0 → 1`에서 루틴·일정 배정·수행·성장 내역이 사라졌고 이전 세대 가져오기는 `409 DATA_GENERATION_MISMATCH`였다. PWA에서 다운로드 파일을 다시 가져와 루틴 1개, 웨이트 6종, 유산소 4종, 세트·반복·승인 중량·유산소 목표를 보존했다. 루틴·배치 내부 UUID가 새로 발급됐고 승인 사건, 수행 기록, 통계 수행 집계, 일정 배정은 0건이다. 기본 운동 설정과 배정 없는 기본 일정 프리셋 1개가 있다. 실제 PWA의 홈·기록·통계·성장 화면을 재확인했고 지정 계정 로그인 전후 일반 OTP 카운터 지문이 같았다. Backend 집중 통합 검사 7건과 PWA 집중 검사 81건·타입 검사·프로덕션 빌드를 통과했다.

검증 파일은 Windows 사용자 폴더의 `.codex/visualizations/2026/12/06/01a24b0b-129f-7a61-8d3c-c847902551ce/phase-1-06/` 아래 `phase-1-06-input.json`과 `edited-export/overload-routines.json`이다. 실제 회원 탈퇴, Google OAuth, iPhone·Mac과 설치형 PWA는 이번 검증 범위 밖이다. PHASE 1-09의 외부 계정 및 기준 데이터 판본은 별도 확정한다. [운동 초기화](../api/workout-reset.md) · [루틴 파일](../api/routine-management.md#n03a-routine-file)

## PHASE 1-07 제조사 선택 검수 환경

2026-12-07, 전용 DB `.env.catalog-dev` 환경에 Flyway V66과 카탈로그 4판을 적용했다. BACKEND `421b63f`와 FRONT `e489c9d`의 변경 작업 트리 기준이다. V65 적용 전 백업을 `.local-backups/phase-1-07/overload_catalog_dev-v65.dump`에 저장했고 `pg_restore -l`로 읽을 수 있음을 확인했다. 3판 영수증에 기록된 두 원본 해시를 비교한 뒤 적재 계획에서 제조사 구분만 변경되는 것을 확인했다. 공용 운동 136종과 제조사 41개의 이름과 UUID를 보존했다. 계정 UUID, 데이터 세대 1, 루틴 1개와 기존 영상 권한을 확인했고 루틴 행 지문은 적용 전후에 일치했다.

실제 Chromium 320·393·1250px에서 필터 행·고정 너비 버튼·목록 스크롤·편집 푸터를 검증했다. 체크 조작 중 쓰기 0회, 정상 저장의 PUT 1회, 재로그인 후 선택 유지와 루틴 드롭다운 반영을 확인했다. 한 번의 합성 503에서 초안 보존과 재시도를 확인했다. 검수 후 내부 계정은 원래의 전체 선택 모드로 복원했다. iPhone 실기기 검수는 남아 있다.

기존 PC `http://127.0.0.1:15184/`와 iPhone `https://192.168.0.3:4176/`는 같은 Spring·전용 DB에 연결된다. PC도 빌드된 PWA를 루프백에서 제공한다. 반복 종료가 확인된 LAN HTTP 개발 서버는 이번 검수 경로에서 제외했다. 4176은 기존 LAN TLS 릴레이와 신뢰 CA를 사용한다. [제조사 API](../api/standard-exercise-catalog.md#phase-1-07-제조사-분류와-계정-선택)

### 1차 UI 검수 반영

2026-12-07, 전용 DB에 Flyway V67과 카탈로그 5판을 적용했다. 4판 원본 해시를 적용 영수증과 대조하고 V66 시점의 PostgreSQL 백업을 보존했다. 적재 실행은 제조사 영문명 39건만 갱신했다. 제조사 41개, 표준 운동 136개, 계정·세대·영상 권한과 루틴·수행 기록의 지문은 적용 전후 일치했다. [카탈로그 원본과 근거](standard-exercise-handoff.md#phase-1-07-1차-ui-검수--카탈로그-5판)

같은 PC 및 iPhone HTTPS 주소에서 갱신된 정적 앱과 서비스 워커를 제공한다. 기존 검수용 미리보기와 TLS 릴레이를 사용한다. Spring과 PostgreSQL을 계속 실행한다.

### 추가 UI 검수 반영

2026-12-07, Flyway V67의 전용 DB에 카탈로그 6판을 적용했다. 5판 원본과 V67 백업을 `.local-backups/phase-1-07-feedback-2/`에 보존했다. 적재 계획과 적용 영수증에서 메덱스와 몬스터 스트렝스의 영문명 두 건만 갱신된 것을 확인했다. 제조사 41개 모두 영문명이 있으며 표준 운동 136종과 제조사 UUID·한글명·구분, 기존 계정·루틴·수행 데이터의 지문은 적용 전후 일치했다. PC·iPhone HTTPS 경로에서 동일한 최신 PWA와 서비스 워커 및 Spring 상태 응답을 확인했다. [카탈로그 원본과 근거](standard-exercise-handoff.md#phase-1-07-추가-검수--카탈로그-6판)

### PHASE 1-08-A 전용 앱 제공과 연결 추적

PC `http://127.0.0.1:15184/`는 Vite preview가 `dist`를 직접 제공한다. iPhone `https://192.168.0.3:4176/`은 기존 신뢰 CA의 TLS 릴레이를 통해 루프백 `4175`의 Vite preview에 연결한다. 양쪽 API 프록시는 `127.0.0.1:18184`의 Spring으로 전달하고 Spring은 `127.0.0.1:16484`의 `overload_catalog_dev`를 사용한다. PostgreSQL 18.6, Flyway V67, 카탈로그 6판을 유지한다. 동일 인증·CSRF·Origin 정책과 기존 LAN 제한을 적용한다.

재기동이 필요할 때는 리스너와 명령을 확인한 뒤 해당 프로세스만 종료한다. 현재 Spring은 JDK 25에서 `bootJar` 산출물로 실행하며 BACKEND 루트에서 다음 설정을 사용한다. PowerShell 창과 분리해서 실행할 때는 같은 작업 디렉터리와 인자를 `Start-Process -WindowStyle Hidden`에 넘긴다.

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

FRONT 루트에서 `npm run build` 후 `logs` 디렉터리를 준비한다. `OVERLOAD_DEV_API_TARGET=http://127.0.0.1:18184`를 설정하고 포트별로 `OVERLOAD_CATALOG_REVIEW_LOG=logs/catalog-review-<포트>.jsonl`을 지정하여 `node node_modules/vite/bin/vite.js preview --host 127.0.0.1 --port <포트> --strictPort`를 `15184`, `4175` 각각에 실행한다. 같은 루트에서 `node scripts/catalog-review-tls.mjs 192.168.0.3`으로 4176을 실행한다. 기존 비공개 인증서 경로는 `.local-backups/common-review/lan-tls/`다. 포트 소유는 `netstat -ano -p tcp`와 `Get-CimInstance Win32_Process -Filter "ProcessId=<PID>"`로 확인한다. 종료할 때는 확인된 PID만 `Stop-Process -Id <PID>`로 종료하고 PostgreSQL은 기존 Compose의 `stop postgres`를 사용해 볼륨을 보존한다.

```powershell
# FRONT에서 PC, 4175 또는 TLS 파일을 선택한다.
Get-Content logs/catalog-review-tls.jsonl -Tail 40 -Wait
Get-Content logs/catalog-review-4175.jsonl -Tail 40
Get-Content logs/catalog-review-15184.jsonl -Tail 40
# BACKEND에서 실행한다.
Get-Content logs/catalog-review/spring.log -Tail 60
Get-ChildItem logs/catalog-review/spring-access.*.log | Sort-Object LastWriteTime -Descending | Select-Object -First 1 | Get-Content -Tail 40
docker logs --since 15m --tail 60 overload-catalog-dev-postgres-1
```

오류가 나면 발생 시각·경로와 릴레이의 `requestId`를 해당 프록시와 Spring 접근 로그에서 대조한다. Spring 응답을 받은 경우 브라우저 `X-Request-ID`와 JSONL `springRequestId`로 서버 dispatch 및 예외를 찾는다. `downstream_close`는 응답 완료 전 하위 연결 종료이므로 브라우저 취소 여부를 함께 확인한다. `pwa_connect_error`·`pwa_response_error`는 TLS와 PWA 사이, `spring_connect_error`·`spring_response_error`는 PWA와 Spring 사이의 오류다. 프로세스 시작 및 정상 종료는 해당 JSONL에서 보고 Windows 강제 종료는 리스너와 PID를 비교한다. JSONL은 서비스별 최대 약 2MiB 파일 두 개를 유지하며 요청 본문·인증 헤더·쿼리는 기록하지 않는다. Spring 접근 로그는 3일 보관하고 애플리케이션 로그 보관 용량은 20MB로 제한한다.

검수에서는 이전 프로세스들이 실행 중이었고 PostgreSQL 재시작 횟수는 0이었다. 두 경로의 실제 브라우저 검수에서 기능을 중단시킨 연결 장애는 재현되지 않았다. PC의 `GET /api/v1/auth/session` 한 건은 Spring 200과 브라우저 취소 뒤 같은 ID로 `downstream_close`, `ECONNRESET: aborted`가 기록됐다. 과거 리셋 시각에 대응하는 계층별 로그가 없어 반복 보고의 원인은 미확정이다. 격리 포트에서 유도한 upstream 리셋은 `ECONNRESET`·502가 같은 요청 ID로 남고 쿼리가 기록되지 않음을 확인했다. 홈·기록의 실제 오류는 별도로 HTTP 200 응답의 과거 계획 `loadSemantics: null` 검증 실패로 재현했다. 브라우저에 Overview 503을 한 번 주입했을 때 기존 일정 일곱 칸이 유지됐으며 다음 정상 갱신에서 안내가 해제됐다. [통계 계약](../api/statistics.md#날짜별-계획과-달성률)

### PHASE 1-09-A 기준 루틴 적용

Git 관리 원본은 `data/fixtures/baseline/`에 있다. [루틴 JSON v1](../../data/fixtures/baseline/overload-routines.json)에 실제 사용자 6개(34배치, 100세트)와 테스트 6개를 담는다. [운동 매핑](../../data/fixtures/baseline/exercise-mapping.json)에 원본 영문명과 표준 한글명·UUID·제조사·부하 방식을 기록한다. [기준 설정](../../data/fixtures/baseline/settings.json)에는 월~토 루틴명, 일요일 미배정, `Asia/Seoul`, 자동 전환 OFF 및 제조사 개별 선택의 기준 UUID 6개를 둔다. 루틴 JSON의 복원 범위와 별도이며 계정·루틴 내부 UUID나 로그인 정보는 원본에 넣지 않는다. [카탈로그 매핑 근거](standard-exercise-handoff.md#phase-1-09-a-기준-루틴의-카탈로그-참조)

재사용할 때는 대상 계정·현재 세대와 동일 이름의 루틴 존재 여부를 먼저 읽는다. 전부 없을 때 설정의 `루틴 가져오기`에서 JSON을 한 번 적용한다. 이미 12개가 있으면 각 루틴의 순서와 값이 원본에 맞는지 확인하고 재등록을 건너뛴다. 일부 이름이 존재하거나 같은 이름에 다른 상세가 있으면 확인 후 누락분만 적용한다. HTTP 재시도에서는 기존 계약에 따라 같은 `requestId`·세대·파일을 사용한다. 생성된 루틴의 실제 UUID를 조회해 새 프리셋에 배정하고 활성화한다. 이전 프리셋과 일정 이력은 보존한다. 제조사 설정은 기존 선택을 보존하면서 기준 제조사가 선택 및 잠금 상태인지 확인한다. [루틴 파일 API](../api/routine-management.md#n03a-routine-file) · [주간 일정 API](../api/weekly-schedule.md#2단계-api-계약)

전용 V67·카탈로그 6판 환경에서 기존 내부 계정에 PWA로 12개를 일괄 가져왔다. `기준 PPL 주간 일정`을 기존 프리셋과 별도로 만들고 월~토 6개만 연결하여 적용 버전 2로 활성화했다. 다음 주 Overview에서 월~토 계획 및 일요일 REST를 확인했다. 이미 수행 기록이 있는 날짜의 과거 기준은 기존 스냅샷을 따른다. 기준 제조사 6개는 기존 개별 선택 모드에서 자동 선택·잠금됐다. 이전 계정·세대·루틴·운동과 영상 권한을 보존했다.

루틴 12개의 상세 응답을 파일의 배치 순서, 최초·승인 중량, 반복 및 유산소 목표와 대조했다. 393px LAN HTTPS Chromium에서 활성 프리셋, 표준 한글명·제조사, 레그 익스텐션 60·55kg, 맨몸 0kg, 어시스트 보조 중량 및 스텝밀 목표 표기를 확인했다. PWA 파일 계약 검사 4건을 통과했다. 이전 계정·루틴·배치·수행·적용 이력·영상 권한·공용 카탈로그의 읽기 전용 지문은 적용 전후 일치했다.

### PHASE 1-09-B 기준 운동 이력 생성 및 격리 적용

[기준 이력 설정](../../data/fixtures/baseline/training-history.json) 1판은 `Asia/Seoul`의 2026-12-07을 기준으로 삼는다. PHASE 1-09-A의 루틴·매핑·설정과 카탈로그 6판을 읽어 기준일 직전 91일을 생성한다. 기준일에는 운동을 배치하지 않는다. 월~토 78일에 일정이 있고 일요일 13일은 휴식이다. 기준 루틴 6개의 마지막 배치별 승인 중량은 원본의 사용자 제공값을 사용한다.

정식 원본 네 파일과 대표 수행 범위는 [기준 데이터 관리](standard-exercise-handoff.md#phase-1-09-a-기준-루틴의-카탈로그-참조)에서 확인한다.

2026-09-07~12-06 검증 결과는 85회(정상 완료 74, 부분 완료 7, 기준 미달 4), 완료 세트 1,225개, 승인 사건 152건이다. 웨이트 수행은 83회, 유산소 수행은 3회이며 복합 1회가 양쪽에 포함된다. 유산소는 실제 지원 측정값과 활동 시간으로 저장한다. 어시스트의 보조 중량은 낮아질 때 난이도가 높아지며 통계 총중량에서 제외한다. 실제 사용자 루틴의 맨몸 배치는 0kg을 유지한다. 393px Chromium에서 생산 PWA의 홈 일정, 기록 상세, 지난주 운동 현황 및 일반·어시스트 성장 차트를 격리 데이터로 확인했다.

백엔드 저장소 루트에서 실행한다. `validate`는 원본과 날짜별 계획을 검사하고 `plan`은 요약을 출력한다. 전체 계획이 필요한 경우 이미 존재하는 디렉터리 아래의 **새 파일**을 `--output=build/baseline-plan.json`으로 지정한다.

```powershell
.\gradlew.bat baselineTraining '--args=validate --date=2026-12-07'
.\gradlew.bat baselineTraining '--args=plan --date=2027-01-11'
.\gradlew.bat baselineTraining '--args=apply-isolated --date=2026-12-07 --db=overload_baseline_fixture --owner=baseline@fixture.invalid'
.\gradlew.bat test --tests '*BaselineTrainingPlanTests'
```

`apply-isolated`는 Docker로 일회용 PostgreSQL 18.6을 생성하고 V69 및 카탈로그 6판을 확인한다. 일정·운동 시작 및 종료·정식 승인·일별 검토·Overview·성장 서비스와 G4의 확정 누적 및 주간 판정 출력을 사용한다. 생성은 계정 단위 트랜잭션으로 적용하고 동일 계획의 재시도는 별도 쓰기 없이 끝난다. 검증 종료 시 Spring과 격리 DB가 함께 닫힌다. 이 격리 모드는 일회용 DB·fixture 계정만 받는다. 실제 계정 적용·복원은 아래 각 계정 절의 명령을 사용한다.

일일 순환은 가장 오래된 날짜의 모든 기준 세션을 같은 요일의 새 날짜로 옮기고 나머지 90일을 보존한다. 기존 배치의 승인 중량에 해당 세트의 과거 실측값과 당시 승인 중량의 차이를 더한다. 보조 중량의 향상 방향을 반대로 적용하며 맨몸 0kg과 허용 중량 범위를 유지한다. 기준 날짜부터 28일마다 원본 분포를 같은 요일에 재배치한다. 중간 실행 기록 없이도 지정 날짜의 결과를 재현할 수 있다. 날짜 변경 시 실행 명령은 새 격리 DB에 해당 날짜의 계획을 재생한다. 원본이나 동일 날짜의 생성 결과가 바뀌면 데이터셋 판본을 갱신한다.

최초 격리 검증 시 실제 내부 계정의 일정은 2026-12-07에 시작했다. 실제 계정의 과거 예정·달성 이력은 아래 승인된 운동 세대 전환으로 다시 구성했다.

### PHASE 1-09-B-02 내부 계정 기준 이력 적용

2026-12-07 명시적 승인에 따라 `overload_catalog_dev` V67·카탈로그 6판의 `developer@overload.test`(`3c395d21-a451-47af-88fe-6951aaa4c5d7`) 운동 세대를 `1 → 2`로 전환했다. 이전 루틴 13개와 수행 2건을 초기화하고, 1판 기준 루틴 12개와 2026-09-07~12-06의 수행 85건을 적재했다. 계획 78일, 일요일 휴식 13일, 미수행 계획일 2일, 정상 74건·부분 7건·기준 미달 4건, 완료 1,225세트, 유산소 7종목 결과, 공식 승인 사건 152건을 확인했다. 12월 7일의 합성 수행은 0건이다.

백엔드 저장소 루트에서 실행한 명령은 다음과 같다.

```powershell
.\gradlew.bat baselineTraining '--args=apply-catalog-dev --db=overload_catalog_dev --owner=developer@overload.test --account-id=3c395d21-a451-47af-88fe-6951aaa4c5d7 --expect-generation=1'
```

실행기는 `.env.catalog-dev`에서 전용 PostgreSQL 연결 값을 읽고, 날짜는 기본적으로 한국 시간의 오늘을 사용한다. DB·카탈로그·로컬 테스트 신원·계정 UUID·기대 세대를 확인하고 대상 계정의 행을 잠근다. 기존 운동 초기화와 동일한 세대 전환, 새 세대 이력 재생, 대상 계정의 일별 검토 및 공식 통계 검사를 하나의 트랜잭션에 묶는다. 동일 요청의 재실행은 `UNCHANGED`를 반환했다. 1은 승인 당시의 기대 세대이며, 이후 자체 운동 기록을 누적하는 내부 계정에서 값을 올려 적용을 반복하지 않는다. PHASE 1-09-C에서는 대상 지정, 잠금·세대 전환과 실패 시 전부 롤백하는 재생 경로를 재사용할 수 있다.

기존 UUID와 고정 OTP 로그인, 대표 인증 연락처 및 영상 권한을 확인했다. 실제 LAN HTTPS PWA의 393px Chromium에서 당일 운동 시작 버튼, 주간 일정, 기록, 일반·어시스트 성장 그래프와 실내·야외 유산소 및 복합 상세를 확인했다. 실제 Overview 응답은 완료 1,225세트, 총중량 512,406kg, 공식 운동 시간 45:28:05와 일치했다. 화면 전환 때 서버 조회 경고가 다시 남았다. 기존 추적 로그에서 동시간대 `downstream_close`와 정상 응답을 확인했으며 브라우저에 전달된 5xx는 없었다. 실기기 Safari와 영상 공급자 호출은 이번 검증에 포함하지 않았다.

### PHASE 1-09-C 공개 체험 계정

공개 체험은 `demo@overload.test`(`19ba717d-5187-4386-bdaa-89945b66be68`) 한 계정을 공유한다. Spring은 루프백에서 실행하고 사용자가 승인한 기존 PC·LAN HTTPS 검수 주소를 제공한다. Git 제외 파일 `.env.catalog-dev`의 `OVERLOAD_PUBLIC_DEMO_LOGIN_ENABLED=true`를 읽는다. WORK 18-R01부터 기존 이메일 화면의 **데모 시작하기**로 로그인한다. 메일과 OTP 없이 기존 요청 제한, 쿠키 세션 및 CSRF를 적용한다. 내부 개발 계정은 별도의 기존 OTP를 사용한다. [인증 정책](email-otp.md#공개-체험-계정)

루틴·일정 편집, 가져오기·내보내기, 운동, 기록 정정, 승인, 통계 및 일반 설정을 지원한다. 로그인된 기기 관리, 신원·연락처 변경, 독립 삭제, 전체 초기화, 탈퇴, 영상 및 Google 연결을 제한한다. 세션의 기기 ID는 서버에서 발급한다. 같은 로그인 세션의 앱 재접속은 운동을 이어갈 수 있고, 다른 로그인 세션은 같은 계정이어도 인계하거나 편집할 수 없다. 공개 운동은 현재 편집 로그인 기기의 30분 비활동 또는 2시간 절대 경계에서 자동 종료한다. WORK 02-F-03부터 적용한다. [세션 API](../api/workout-sessions.md#공개-체험-계정의-운동-세션)

수동 복원 전에 DB에서 공개 계정의 현재 운동 세대를 확인한다. 최초 생성은 기대 세대 0을 사용한다.

```powershell
.\gradlew.bat baselineTraining '--args=restore-public-demo --db=overload_catalog_dev --owner=demo@overload.test --account-id=19ba717d-5187-4386-bdaa-89945b66be68 --expect-generation=<현재-운동-세대>'
```

같은 날짜에 새로 생긴 편집·수행을 제거하려면 현재 세대를 명시한다. 동일 요청을 직전 기대 세대로 재시도하면 적용한 기준 세션의 존재를 확인하고 `UNCHANGED`로 끝난다. 기대 세대가 다르고 적용 여부도 확인되지 않으면 중단한다. 대상 확인, 진행 중 운동 포함 기존 세대 삭제, 세대 전환, 원본 재생과 정합성 확인을 한 트랜잭션에서 처리한다. UUID와 로그인 세션을 유지하며 구세대 쓰기는 기존 서버 경계에서 거절한다. 실제 계정의 변경은 기준 원본에 자동 반영하지 않는다. 한국 시간 00:00 자동 복원은 PHASE 3의 배포 범위다.

공개 디로딩은 이 수동 복원 경로를 재사용한다. 2-03에서는 일회용 DB에서 같은 운동 세대 초기화 호출을 사용해 구세대 기간·임시 계획·세션·분석 제거, 새 세대 기본 ON과 epoch 0, 같은 로그인에서의 구세대 쓰기 거절을 확인했다. 91일 기준 이력 재생과 실제 PWA 검수는 2-05에 기록한다. [공개 권한과 복원 검수](../plans/phase-2-deloading.md#공개-계정의-세션과-정리-경계)

적용일은 2026-12-08, 원본 1판의 범위는 2026-09-08~12-07이다. 기준 루틴 12개, 수행 85건, 예정 78일, 휴식 13일, 완료 1,225세트, 총중량 513,824.5kg 및 승인 사건 152건을 적용했다. 당일 합성 수행은 비어 있다.

오답 거절과 두 독립 로그인, 같은 계정의 다른 세션을 통한 시작·인계·저장·강제 종료 차단, 허용된 일반 조회를 실제 API에서 확인했다. 실제 393px Chromium에서 동일 세션의 이어가기, 다른 세션의 홈 안내와 기록·설정 접근을 확인했다. A가 한 세트를 저장해 운동을 종료한 뒤 B가 시작했고, 루틴 이름 편집과 B의 진행 중 운동을 포함한 세대를 수동 복원했다. 최종 세대는 3이며, 적용된 기대 세대 2의 재시도는 `UNCHANGED`, 복원 전 저장은 `409 DATA_GENERATION_MISMATCH`였다. 기존 로그인 세션을 유지했으며 내부 계정의 루틴·수행·설정·로그인 신원·영상 권한 지문이 일치했다. 격리 Clock 집중 검사는 무변경 저장·조회 후 10분 만료, 신규 시작, 구 운동 수신 거절 및 일반 계정의 24시간 만료를 확인했다. 신뢰 CA를 사용하는 LAN HTTPS에서 공개 로그인과 복원된 루틴 조회를 확인했다. iPhone 실기기 검수는 남아 있다.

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

일반 개발용 Compose는 `postgres:18.6-alpine`과 전용 named volume을 사용한다. 현행 소스 기준은 [Flyway V73](../database/schema.md)이며 공통 검수 4175는 별도의 기존 컨테이너·볼륨을 사용한다. [공통 검수](test-environment.md#공통-4175)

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

<a id="work18-public-demo"></a>
## WORK 18 공개 체험 자동 초기화

기존 공개 로그인과 같은 예약 계정 UUID 및 전용 `overload_catalog_dev`를 사용한다. 별도 UI나 HTTP 초기화 엔드포인트를 사용하지 않는다. 전용 환경에는 PostgreSQL 18.6, Flyway V78, 카탈로그 6판과 V72 이후 이메일 보호 키를 마련한다. 전용 Spring에서 `OVERLOAD_PUBLIC_DEMO_LOGIN_ENABLED=true`를 설정한다. [전용 PC 주소](http://127.0.0.1:15184/)의 기존 이메일 화면에서 `demo@overload.test`를 입력하고 **데모 시작하기**를 누른다.

```powershell
.\gradlew.bat baselineTraining '--args=maintain-public-demo --db=overload_catalog_dev --owner=demo@overload.test --account-id=19ba717d-5187-4386-bdaa-89945b66be68'
```

전용 DB 및 Spring 준비 후 위 작업을 상시 프로세스로 시작한다. 기존 재생이 과거 운동 시각을 사용하는 동안 실제 Spring의 시계에 영향을 주지 않도록 작업은 별도 비웹 JVM에서 실행한다. 기동 시 오늘 KST 초기화가 필요한지 확인하고 다음 KST 00:00에 다시 실행한다. 작업 실패 시 1분마다 다시 시도한다. 호스트가 꺼진 동안 자정이 지났으면 기동 시 현재 KST 날짜로 한 번 복원한다. 같은 날 이미 복원된 세대는 건너뛴다.

기존 세대 삭제·샘플 재생·판정 검증·완료 표시를 한 트랜잭션에서 커밋한다. 활성 운동은 과거 세대에 남지 않으며, 로그인 세션은 유지한다. 지연된 요청과 PWA 저장은 이전 세대로 되돌아갈 수 없다. 같은 계정·다른 로그인 세션에서는 유효한 ACTIVE를 인계하거나 수정할 수 없다. 일반 계정과 데이터, 로그인·연락처 권한을 변경하지 않는다. 기존 수동 복원은 같은 재생 경로를 사용하며, 성공한 날짜는 자동 작업에도 반영한다.

기존 V71 전용 DB에 평문 이메일 신원이 있으면 V72가 마이그레이션을 차단한다. 현행 전용 DB는 빈 상태에서 초기화하고 카탈로그 6판을 적용한 뒤 같은 예약 공개 계정을 준비한다. 검수 시 기존 DB는 이름을 바꿔 보존할 수 있다. 개발자 공통 4175·LAN HTTPS 4176과 Google·이메일 3000은 검수 빌드를 공유한다. 전용 DEMO 검수 URL과 공통 검수 DB는 서로 다른 기존 환경이다.