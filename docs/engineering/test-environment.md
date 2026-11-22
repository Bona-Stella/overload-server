# UI 검토와 API 통합 테스트 환경

UI 구현·Mock 시연·사용자 승인 순서는 [Frontend 기본 UI 개발 절차](../../../overload-pwa/docs/engineering/frontend.md#181-기본-ui-개발-절차)를 따른다. 실제 API 연결에 들어갈 때는 현행 [API 계약](../api/)과 이미 준비된 테스트 서버를 먼저 조사한다. 기존 환경의 소유자·격리·스키마·접근 경로가 모두 맞으면 재사용한다. 조건이 맞지 않으면 승인 범위를 확인한 뒤 기존 일회용 fixture를 사용한다.

## 환경 선택

| 환경 | 용도와 경계 |
| --- | --- |
| UI Mock 미리보기 | PWA의 개발 전용 화면에서 합성 데이터로 배치·조작을 검토한다. Backend·DB 준비 전에 사용할 수 있다. |
| 로컬 4173 PWA 검수 | 기본 브라우저 검수 환경이다. 기존 격리 V37 Spring·PostgreSQL과 전용 검수 계정에서 더미 루틴으로 실제 운동 START·저장·이어하기를 검증한다. [프런트엔드 실행과 검수 절차](../../../overload-pwa/docs/engineering/frontend.md#review-4173) |
| 보존된 홈·루틴 검토 환경 | 실제 Spring Boot·Vite·PostgreSQL과 검토 계정 데이터의 역사적 통합 환경이다. named volume과 PC 덤프를 보존한다. 마지막 DB 직접 확인은 V24였으며 최신 API 연동에는 버전 호환성 확인이 필요하다. |
| 일회용 PostgreSQL 자동 테스트 | JDK 25, Gradle Wrapper와 Docker Desktop Linux 엔진이 필요하다. `integrationTest`는 `postgres` 태그와 Testcontainers PostgreSQL 18.6을 사용한다. 빈 DB V1~V35 적용, 기존 스키마 전환, 서버 API와 합성 GIF의 Nginx 접근 제어를 검증한다. |
| 일회용 V35 브라우저 검증 | Backend test-classpath 진입점이 전용 DB, 실제 Spring API, 합성 계정·표본을 준비한다. 최신 PWA 프로덕션 빌드를 loopback에서 사용한다. |
| 승인 운동 데이터 검토 | 사용자와 합의한 운동 31종과 주간 루틴을 JSON에서 전용 V35 DB로 복원한다. 전용 계정에 구현된 앱 기능과 시연 대상 미디어 열람을 허용해 실제 경로를 검토한다. [시작·종료와 복원](../dev-data/overload-31-catalog/README.md#실제-운동-데이터로-검토) |
| 로컬 개발 DB / 개인 데이터 | Compose의 PostgreSQL 18.6은 기본 loopback 5433과 전용 named volume을 사용한다. 개인 기록의 실제 위치와 적용 이력을 별도로 확인한다. 통합 작업에는 테스트 전용으로 확인된 대상만 사용한다. |
| 운영 | 별도의 HTTPS 배포 및 운영 계정·DB다. 테스트 seed, 미리보기, 테스트 인증, 실험적 DB 적용은 격리 환경에서만 수행한다. |

로컬 개발의 `compose.yaml`, `.env.example`, `application-local.yaml`과 `docker compose ps`, `.\gradlew.bat --no-daemon bootRun --args='--spring.profiles.active=local'`은 로컬 개발용이다. 설정 키는 `POSTGRES_DB`, `POSTGRES_USER`, `POSTGRES_PASSWORD`, `POSTGRES_PORT`다. `bootRun`은 연결 대상에 대기 migration을 적용할 수 있으므로, 격리 환경을 확인하기 위해 실행부터 하지 않는다. 로컬 실행 및 종료 명령은 기존 안내를 참조한다. [로컬 PostgreSQL·Flyway](local-postgresql.md)

<a id="review-4173-backend"></a>

## 로컬 4173 PWA 검수의 Backend와 데이터

- PWA 저장소의 `logs/workout-api-review/recovery-current.json`이 가리키는 기존 실행을 사용한다. 그 실행의 `backend.json`에서 Spring loopback·제어 포트, 전용 PostgreSQL 컨테이너·named volume, `overload_v22_isolated`, Flyway V1~V37, 검수 계정 식별자를 확인한다. 4173 게이트웨이의 소유권 검사를 통과한 뒤 `/api/v1/health`, 전용 계정의 루틴·일정 및 ACTIVE 조회, 실제 START·저장을 확인한다. 현행 LAN 주소의 IndexedDB 편집 잠금과 기기 구분은 프런트엔드 검수 빌드에 적용된다. [4173 PWA 검수](../../../overload-pwa/docs/engineering/frontend.md#review-4173)
- 이미 Spring에 연결된다면 프런트엔드만 빌드한다. 기존 검수 Spring 재시작이 필요한 경우 같은 실행의 로그와 리스너를 확인하고, 정확한 전용 컨테이너와 기존 named volume을 재사용한다. 마운트·loopback 바인딩과 실패 이력 없는 V1~V37 적용을 확인한다. 기존 실행이 종료된 것을 확인한 뒤, 그 실행의 오래된 `backend.json` 및 존재하는 `stop-backend`·`backend-stopped`는 해당 로컬 실행 폴더에 이름을 바꿔 보관한다. 로컬 출력물 `build/workout-api-review/<run-id>/backend.args`에는 기존 검수 런타임과 같은 사본을 여는 옵션이 들어 있다. 아래 명령은 Backend 저장소의 검수 전용 셸에서 실행한다. 검수 셸에는 개인·운영용 `SPRING_*`, `OTP_*`, `RESEND_*`, `GOOGLE_*`, `AUTH_*`, `OVERLOAD_*` 설정을 상속하지 않는다.

```powershell
$reviewState = Get-Content -Raw -LiteralPath '../overload-pwa/logs/workout-api-review/recovery-current.json' | ConvertFrom-Json
$reviewArgs = (Resolve-Path -LiteralPath "build/workout-api-review/$($reviewState.runId)/backend.args").Path
& (Join-Path $env:JAVA_HOME 'bin/java.exe') "@$reviewArgs"
```

- 실행에는 JDK 25, 기존 클래스 산출물과 전용 `runtime.private.json`이 필요하다. `WORKOUT_API_REVIEW_READY`와 새 `backend.json`으로 동일 실행의 소유권·Health를 다시 확인한다. Spring이나 LAN IP가 바뀌면 실행 정보를 다시 읽는 기존 게이트웨이 스크립트로 4173을 시작한다. 초기화나 시드 추가는 정상 실행의 선행조건이 아니다.
- 2026-11-22에 같은 원본과 데이터 지문이 일치하는 중지된 **V37 검수 사본**에서 더미 루틴 12개와 11월 13일 종료 운동 13건(웨이트 수행 111개·유산소 9건)을 복구했다. 원본 볼륨을 읽기 전용으로 마운트하고 네트워크가 없는 임시 PostgreSQL 복제본에서 자료를 추출했다. 현재 검수 계정·세대에서 충돌 여부를 롤백 검증한 뒤 FK가 적용되는 단일 트랜잭션으로 추가했다. 기존 `Test` 루틴과 활성 일정은 유지했고, 복구한 일정은 두 번째 프리셋으로 추가했다. 예전 일정 버전이 현행 버전과 충돌하는 종료 운동은 연결 값을 비워 보존했다. [루틴·세션 계약](../api/workout-sessions.md)
- 추가 복구가 필요하면 PWA의 `logs/workout-api-review/validation-current.json`에 기록된 중지 V37 사본과 그 실행의 `recovery-after.json`을 확인한다. 현재 실행과 검수 계정이 일치하는지 먼저 대조하고, 루틴·종료 이력·수행·프리셋만 복구 대상으로 확인한다. 보존 사본에는 당시 자료까지만 있으므로 현재 4173의 추가 기록은 그대로 보존한다.
- 이후 UI 검수에는 이 데이터를 재사용한다. 새 운동 검증에 만든 ID만 기록하고 종료하며, 필요할 때 해당 시험용 기록을 앱에서 논리 삭제한다. 검수 전후 ACTIVE와 두 번째 탭의 읽기 전용 동작을 각각 확인하고, 일상 검수가 끝난 뒤 공유 더미데이터·기존 세션·보존 볼륨을 유지한다.

## Mock 미리보기

기존 Mock 검토 서버가 있으면 같은 주소를 사용한다. 새로 실행해야 하면 PWA 루트에서 Node.js 24, 설치된 의존성과 대상 포트를 확인한다. `/routine-preview`는 `npm run dev -- --mode ui-review`의 4173번 포트에서 사용한다. 같은 사설 LAN의 iPhone에 제공할 때는 PC의 실제 사설 IPv4를 `OVERLOAD_MOCK_LAN_IP`에 지정한다. `/ui-foundation`은 일반 Vite 개발 모드의 T01 미리보기이며 loopback에서 검토할 때 `npm run dev -- --host 127.0.0.1`의 3000번 포트를 사용한다. 검토는 개인 앱과 분리된 브라우저 프로필에서 진행한다. `/demo`는 기기에 데이터를 저장하는 별도 개발 데모다. [Vite 설정](../../../overload-pwa/vite.config.ts) · [미리보기 분기](../../../overload-pwa/src/main.tsx) · [검토 환경 유지 절차](../../../overload-pwa/docs/engineering/frontend.md#환경-재사용과-마감)

## 보존된 검토 서버 확인과 재개

- 구성은 Windows의 PWA와 Backend 형제 저장소, PowerShell 7, Node.js 24, JDK 25, Docker Desktop Linux 엔진, PostgreSQL named volume 및 Git에서 제외한 로컬 archive다. DB는 전용 loopback 포트를 사용한다. Backend test-classpath의 `HomeReviewResumeEnvironment`는 Spring을 동적 loopback 포트로 실행하고 PWA의 `home-review-server.mjs`는 Vite를 3000에서 제공한다. 시험용 메일 수신함과 제어 포트도 loopback이다.
- 2026-11-09에 상태 명령으로 보존 컨테이너의 **중지 상태**, named volume 연결과 원본 덤프 해시 일치를 확인했다. 당시 명령은 DB에 접속하지 않았다. 실제 Flyway 버전은 과거 읽기 전용 DB 조회의 **V24**가 마지막 확인 기록이다. T02-A 마감의 V22 복원과 T02-B V23 추가 적용 기록은 그보다 이전 상태다. [V24 직접 확인 기록](../../../overload-pwa/docs/tasks/deload-v17-backend-readiness-analysis.md#9-실제-db서버백업-보존-확인) · [백업·복원 근거](../../../overload-pwa/docs/tasks/ui-v09-t02a-closeout.md)
- 보존 DB 재개 전용 검토 서버는 `actualMigrations`가 정확히 V1~V24인 실행만 수용한다. 최신 V35 작업 트리와 조합하기 전에 호환 리비전과 API·스키마를 별도로 확인한다. 초기화, 자동 적용, 검사 우회로 버전 차이를 해소하지 않는다. [검토 Vite 버전 검사](../../../overload-pwa/scripts/home-review-server.mjs) · [Backend 수동 재개 진입점](../../src/test/java/com/overload/testfixture/HomeReviewResumeEnvironment.java)
- 실제 연동에 앞서 PWA 루트에서 `pwsh -NoProfile -File scripts/home-review-resume.ps1 -Action Status`를 사용한다. 이 명령은 아카이브·덤프 해시·컨테이너 라벨·볼륨·실행 상태를 읽는다. 상태 확인과 실제 재개는 별개다. 호환성 확인, T02-B 1차 UI 완료, 사용자의 명시적 재개 승인 후에만 같은 스크립트의 `-Action Start -AfterT02BFirstUi`를 수동으로 실행한다. `-JavaHome`에는 설치된 JDK 25, `-LanAddress`에는 필요한 경우 확인한 현재 사설 IPv4를 사용한다. `-MigrateT02BV23`은 당시 V23 전용 승인 옵션이다.
- 재개한 검토 앱은 PC에서 `http://127.0.0.1:3000/`, 승인된 동일 사설망 실기기에서는 확인한 LAN 주소의 3000으로 접근한다. `/__home_review`에서 실행 ID와 Backend origin을 확인한 뒤 검토 계정으로 로그인한다. LAN HTTP에서 Web Locks를 쓸 수 없으면 새 운동 START는 PC loopback으로 검증한다. 설치형 PWA 및 HTTPS 쿠키 검증은 별도 기록한다. [수동 재개 스크립트](../../../overload-pwa/scripts/home-review-resume.ps1)

<a id="v30-자동-테스트와-일회용-브라우저-fixture"></a>
<a id="v31-자동-테스트와-일회용-브라우저-fixture"></a>

## V35 자동 테스트와 일회용 브라우저 fixture

자동 회귀는 Backend 루트에서 `.\gradlew.bat --no-daemon integrationTest`를 실행한다. 단일 스키마 감사가 필요하면 `.\gradlew.bat --no-daemon integrationTest --tests '*PostgresMigrationTests'`로 범위를 좁힌다. V1~V30 신규 적용과 V24→V30 전환의 이전 검증 기록은 [Backend 12.5절](backend.md#125-다중-주간-일정-프리셋)에 있다. 자동 테스트와 브라우저 실제 연동 결과는 따로 기록한다. [Gradle 테스트 구성](../../build.gradle) · [마이그레이션 통합 테스트](../../src/test/java/com/overload/overload_server/database/PostgresMigrationTests.java)

이름을 유지한 `V22BrowserEnvironment` 진입점은 새 tmpfs DB, 전용 loopback 포트 및 V1~V35 Flyway 검증을 사용한다. 합성 계정은 테스트 전용 메일 발송기로 실제 OTP 인증을 거친다. `HomeReviewEnvironment`는 별도의 자동 표본 생성 진입점이고, 기존 DB·계정 보존이 필요한 경우에는 앞 절의 재개 조건을 따른다. [격리 실행 검증](../../src/test/java/com/overload/testfixture/V22BrowserEnvironment.java) · [홈 표본 생성](../../src/test/java/com/overload/testfixture/HomeReviewEnvironment.java)

승인된 일회용 실행의 Backend 루트 명령이다. Docker와 실제 설치된 `JAVA_HOME`을 확인하고, 개발·운영 설정이 유입되지 않는 별도 셸을 사용한다. fixture는 `SPRING_*`, `OTP_*`, `RESEND_*`, `GOOGLE_*`, `AUTH_*`, `OVERLOAD_*`가 상속된 실행을 거부한다. 새 UUID마다 독립 실행 디렉터리를 사용한다.

```powershell
.\gradlew.bat --no-daemon -I scripts/home-review.gradle homeReviewClasspath
if ($LASTEXITCODE -ne 0) { throw 'homeReviewClasspath failed' }
$reviewClasspath = (Get-Content -Raw -LiteralPath 'build/home-review/classpath.txt').Trim()
$reviewRun = [guid]::NewGuid().ToString()
& (Join-Path $env:JAVA_HOME 'bin/java.exe') -cp $reviewClasspath com.overload.testfixture.V22BrowserEnvironment $reviewRun
```

`V22_READY` 이후 `build/verification-v22/<run-id>/ready.json`에서 실행 ID, PID, `backendOrigin`, DB와 migration 근거를 확인한다. 로그·ready 파일의 인증 정보는 로컬 테스트 세션 안에서만 사용한다. PWA를 빌드한 뒤 그 저장소에서 `node tests/fixtures/verify-v22-pwa.mjs <run-id> sync` 또는 `boundaries` 모드를 실행한다. 이 검증기는 V35 이력과 서버 실행의 소유권을 확인한다. V30·V31 HOME 전용 Vite 실행기와 V24 재개 경로는 각 당시의 검토용이다. [test-classpath 작업](../../scripts/home-review.gradle) · [V35 브라우저 검증](../../../overload-pwa/tests/fixtures/verify-v22-pwa.mjs)

GIF의 로컬 Docker Nginx 검증은 별도 Compose와 합성 GIF를 사용한다. 실제 원본 경로·프록시 토큰은 저장소에 넣지 않는다. [GIF 검증과 배포 경계](standard-exercise-handoff.md#로컬-gif-제공)

## DB와 테스트 데이터 준비

1. 환경·컨테이너 라벨·마운트·loopback 포트·DB명·테스트 계정·데이터 세대를 먼저 확인한다. 이미 실행 중인 승인된 DB의 버전이 필요하면 확인된 대상에 **읽기 전용**으로 접속해 `flyway_schema_history`를 설치 순서대로 조회한다. 중지된 보존 DB의 버전 확인만을 위해 시작하지 않는다. 목표 스키마와 실제 적용 이력은 별개로 기록한다. [목표 스키마](../database/schema.md) · [ERD](../database/erd.md)
2. 최신 격리 환경은 성공 이력 V1~V35와 실패 유무를 확인한다. 보존·개발 DB의 변경은 대상·백업·복원 가능성·영향을 확인하고 별도로 승인받는다. V30 적용이나 기존 계정 로그인만으로 프리셋 상태가 생기지 않으며, 기존 미설정 계정의 G4 이행도 별도다. 새 테스트 계정을 정상 인증으로 생성하거나 사용 가능한 기존 전용 계정을 확인한다. [프리셋 전환](../api/weekly-schedule.md#v1-출시-전-전환) · [디로딩 분석 API](../api/deload-analysis.md)
3. 화면별 표본은 테스트 전용 계정과 현재 세대에서 API로 준비한다. 기존 fixture가 있으면 필요한 시나리오에 재사용한다. 추가 표본은 실행 ID·고정 요청 식별자 등으로 구분하고 재실행 시 같은 준비가 중복 운동을 만들지 않도록 현재 상태·버전·멱등성 계약을 확인한다. 데이터 보존이 필요한 환경에서는 기존 기록·백업을 그대로 두고 다른 작업의 계정·자료를 삭제하거나 재시드하지 않는다. 개인 브라우저의 IndexedDB·고정 요청·세션도 보호한다. [루틴 API](../api/routine-management.md) · [세션 API](../api/workout-sessions.md)

```sql
BEGIN READ ONLY;
SELECT current_database(), inet_server_port();
SELECT installed_rank, version, success FROM flyway_schema_history ORDER BY installed_rank;
COMMIT;
```

## 실제 브라우저 연동 검증

로컬 PWA의 운동 흐름은 위 [4173 기본 검수 환경](#review-4173-backend)에서 실제 START까지 확인한다. 아래 일반 Vite·일회용 검증은 별도 API 연동 시나리오에 적용한다.

1. 승인된 Backend의 loopback origin에서 `GET /api/v1/health`의 HTTP 200과 `status=UP`를 확인한다. Health는 HTTP 응답 확인이고, DB 이력과 인증된 데이터 조회는 별도 검증한다.
2. 일회용 V35 fixture나 확인된 loopback Backend에 일반 Vite를 연결할 때는 PWA 루트의 별도 셸에서 `OVERLOAD_DEV_API_TARGET`을 확인된 Backend origin으로 지정한 뒤 `npm run dev -- --host 127.0.0.1`를 실행한다. 프록시는 같은 origin의 `/api`와 Google 인증 경로를 전달한다. 다른 서비스가 이미 포트를 사용하면 그대로 두고 `--port`로 검증 전용 포트를 지정한다. `VITE_HOME_REVIEW`를 켜지 않은 상태에서 `/`의 실제 계정 경로를 분리된 테스트 브라우저 프로필로 연다.
3. 전용 테스트 계정으로 로그인하고 세션 쿠키와 CSRF 획득·갱신, 로그아웃과 재로그인을 기존 계약으로 확인한다. HTTP 쿠키 예외는 `local` 테스트에 한정한다. 일회용 홈 fixture의 경우 실제 UI의 OTP 요청을 사용하고, 같은 실행의 테스트 전달 경로만 사용한다. V31 전용 프록시는 loopback 제어 서비스에 연결한다. 보존 검토 fixture는 `inboxOrigin`과 일치하는 `X-Review-Run` 헤더를 사용한다. 운영 메일 발송이나 개인 Google 계정을 사용하지 않는다. 쿠키·토큰·OTP·비밀키·개인 계정 값은 커밋, 로그 공유, 캡처, 보고서에 남기지 않는다. [서버 세션·CSRF](security-session.md) · [PWA 인증](../../../overload-pwa/docs/engineering/authentication.md)
4. 브라우저 Network에서 실제 응답 상태와 필요한 필드만 확인한다. 표시·쓰기·새로고침·재조회가 같은 계정·세대를 유지하는지, 유효한 입력과 오류·권한·구버전 충돌을 구분하는지 검증한다. 홈 예시에서는 활성 프리셋·요일 배정·오늘 루틴·최근 운동을 응답과 비교한다. 미리보기의 합성 응답이나 fallback을 실제 앱 경로가 소비하지 않는지 확인한다. Job이나 모바일·오프라인 동작은 해당 경로를 실제로 실행한 결과를 따로 기록한다. fixture의 `integration` 프로필은 자동 review/expiry를 끈다. [통합 프로필](../../src/test/resources/application-integration.yaml)

<a id="home-routine-검토-종료-기록"></a>

## HOME·ROUTINE 검토 종료 기록

2026-11-10 종료 확인 당시 Mock Vite 4173과 실제 V31 Vite 4175, V31 Spring 5505·제어 5957·전용 PostgreSQL 32784를 정리했다. V30의 Vite 4174와 Spring 2755는 앞서 실행 기한이 끝났다. 통합 테스트가 끝난 뒤 검토 포트 해제와 일회용 테스트 컨테이너 정리를 확인했다. 개인 개발 DB·보존 DB·다른 프로젝트 서비스에는 조치하지 않았다. 위 포트는 종료 이력이며 활성 접속 주소로 사용하지 않는다.

## CATALOG 검토 종료 기록

2026-11-12 사용자가 실제 계정의 CATALOG-01·02, SETTING-01 및 머신 하이 로우 원본 GIF를 직접 확인하고 최종 승인했다. 전용 V35 tmpfs에서 공개 운동 31종과 검토 계정 1개·루틴 6개를 사용했다. 기존 보고의 Chrome 검증은 1280px·320px·393px에서 실제 상세와 반복 재생을 확인했다. 자동화의 실제 iPhone Safari 검증은 별도다. 최종 마감에서는 화면·테스트·Lint·타입 검사·빌드를 재실행하지 않았다.

실행 소유권과 포트·컨테이너 라벨을 확인한 뒤 프런트엔드 4180을 Ctrl+C, 미디어 Nginx 4181을 SIGQUIT, 루프백 미디어 Spring 3840을 JVM 정상 종료 훅으로 닫았다. V35 DB를 읽기 전용으로 `pg_dump`하고 PWA의 Git 제외 경로 `.local-backups/catalog-review/<run-id>/v35-review.dump`에 보존했다. 43개 테이블의 목록과 전체 SQL 읽기, 주요 행 수, SHA-256 및 별도 복원 JSON 3개를 확인했다. 새 DB 복원 실행은 하지 않았다. 그 뒤 해당 실행의 `review.ps1 -Action Stop`으로 Backend 3838·제어 1954·tmpfs DB 32778을 종료했다. 여섯 포트가 모두 해제됐으며 개인·보존·운영 DB와 볼륨은 건드리지 않았다.

## 종료와 보존

사용자 UI 검토 환경은 피드백과 최종 승인이 끝날 때까지 유지한다. 승인 후 범위에 필요한 검증을 마치면 아래의 환경별 절차로 안전하게 종료한다. 일회용 자동 검증 실행은 검증이 끝날 때 정리한다. [Frontend 마감 절차](../../../overload-pwa/docs/engineering/frontend.md#181-기본-ui-개발-절차)

- **Mock 및 일회용 실행.** 소유한 Vite를 실행 터미널에서 `Ctrl+C`로 종료한다. 일회용 Backend도 해당 터미널에서 정상 종료한다. 홈 fixture는 해당 `build/verification-v22/<run-id>/stop` 파일의 내용이 자신의 run ID와 일치할 때 정상 종료할 수 있다. JVM의 종료 루틴과 Testcontainers가 자신이 만든 임시 PostgreSQL을 정리한다. 종료 후 해당 run의 PID·포트·컨테이너만 확인한다. 브라우저 저장소 정리는 전용 프로필에 한정한다.
- **승인 카탈로그 검토 실행.** tmpfs의 현재 데이터까지 보존해야 할 때는 Stop 전에 확인된 컨테이너의 로컬 덤프를 Git 제외 경로에 저장하고 해시와 읽기 가능 여부를 확인한다. JSON은 기본 표본의 재구성 자료다. 복원 자료나 보존 조건을 확인할 수 없으면 DB를 폐기하는 Stop을 보류한다. 보호 미디어가 활성화된 실행은 소유권을 확인한 미디어 서비스도 종료한다.
- **보존된 검토 실행.** 수동 재개한 동일 run을 확인하고 PWA 루트에서 `pwsh -NoProfile -File scripts/home-review-resume.ps1 -Action Stop`을 사용한다. 이 경로는 프런트와 Spring을 닫은 뒤 보존 DB를 정지한다. 다시 `-Action Status`로 컨테이너·볼륨·덤프가 남아 있는지 확인한다. 구형 `home-review.ps1 -Action Stop`, 기존 볼륨 삭제·prune·덮어쓰기 복원은 피한다. 추가 검토 데이터의 백업이 승인되면 새 파일로 보존한다. [보존 및 장애 복원 기록](../../../overload-pwa/docs/tasks/ui-v09-t02a-closeout.md)
- **로컬 개발·개인·운영 환경.** 사용한 테스트 실행과 경계가 다른 컨테이너·볼륨·계정에는 정리 작업을 적용하지 않는다. 실제 데이터 삭제·초기화·migration은 [Backend AGENTS.md 15절](../../AGENTS.md#15-git-and-change-management)의 승인 절차를 따른다.

## 일반 운동 검토 종료 — 2026-11-13

사용자의 코드 마감 요청에 따라 검토 runId93028565-a41d-401a-8551-e74af9450991을2026-11-13 15:16 KST에 정지했다. 이전 PID를 맹목적으로 사용하지 않고 실행 명령·4173/2251 리스너·전용 런타임 식별자·컨테이너 라벨/마운트를 대조했다. Frontend28184는 헤드리스 프로세스의 정상 창 닫기가 불가능하여 대상 Node만 종료했고 Backend105916은 전용 stop marker로 정상 종료했다. 전용 PostgreSQL/미디어 컨테이너만 docker stop했으며4173/2251/1789/4181에서 더 이상 요청을 처리하지 않음을 확인했다.

DB 컨테이너 overload-workout-review-93028565와 media overload-workout-media-93028565는 정지 상태로 보존한다. named volume overload-workout-review-93028565-data, 기존 V35 덤프/백업 및 공유 read-only GIF 원본은 유지한다. Docker 엔진·공유 서비스·개인/보존 V24 환경은 중단하거나 변경하지 않았다. 삭제/재시드/볼륨 제거는 하지 않았다. 자동 재시드·구형 Stop을 통한 폐기 대신 재개 전 대상·백업·소유권과 사용자 요청을 확인한다.

종료 근거는 PWA Git 제외 .local-backups/workout-api-review 아래 code-stage-shutdown.json에 있으며 인증/DB 비밀값을 문서나 저장소로 옮기지 않는다. 이전 검토 주소는 실행 중 상태를 뜻하지 않는다. 코드 커밋과 이번 문서 동기화에서 테스트·검토 서버를 다시 실행하지 않았다. 당시 검증 수치는 [PWA 마감 기록](../../../overload-pwa/docs/tasks/ui-v09-workout-api-integration.md#최종-마감--2026-11-13)에 시점을 구분해 기록했다.
