# UI 검토와 API 통합 테스트 환경

UI를 만들고 승인받는 순서는 [Frontend 개발 절차](../../../overload-pwa/docs/engineering/frontend.md#181-기본-ui-개발-절차), 요청과 응답은 [API 계약](../api/README.md)을 따른다. 실행 전에 환경의 소유자, 격리, 스키마, 접속 경로를 확인한다. 실행할 때마다 달라지는 버전, 주소, 데이터 건수는 이 문서에 적지 않고 작업 보고에 남긴다.

## 환경 선택

| 환경 | 용도와 경계 |
| --- | --- |
| 합성 UI 미리보기 | 화면만 확인할 때 사용한다. PWA에서 `npm run review:lan`을 실행한다. 실제 API와 DB를 쓰지 않는다. [화면 Preview](../../../overload-pwa/docs/engineering/frontend.md#common-preview) |
| 공통 검수 | 실제 앱을 직접 써 볼 때 사용한다. PC 4175와 LAN HTTPS 4176. 기존 전용 계정과 데이터를 재사용한다. [공통 4175](#공통-4175) |
| 일회용 PostgreSQL 자동 테스트 | JDK 25와 로컬 Docker로 `integrationTest`를 실행한다. Testcontainers를 사용하며 공통 DB와 분리된다 |
| 일회용 브라우저 검증 | 임시 DB에 실제 Spring, 테스트 인증 코드, Chrome, 프로덕션 앱을 연결한다. [실행 방법](#v62-자동-테스트와-일회용-브라우저-fixture) |
| 기준 이력 재생 | 일정·기록·통계처럼 여러 날짜가 필요한 확인에 91일 이력을 재생한다. [기준 원본과 명령](local-postgresql.md#phase-1-09-b-기준-운동-이력-생성-및-격리-적용) |
| 전용 실제 앱 검수 | `overload_catalog_dev`, PC 15184. 누적 데이터가 있는 내부 계정과 공개 체험 계정을 사용한다. [전용 환경](local-postgresql.md#phase-2-05-전용-검수-실행) |
| 관리자 검수 | PC 4180, Spring 15190, DB 15490, 컨테이너 `overload-admin-review`. 공통 검수와 분리한다. 실행 방법은 `overload-admin` 저장소의 README를 따른다 |
| 일반 개발 | Compose는 loopback 5433, Spring은 8080, Vite는 3000을 사용한다. [로컬 PostgreSQL](local-postgresql.md) |

<a id="공통-4175"></a>

## 공통 4175

실행, 종료, 옵션, iPhone 접속은 [공통 검수 실행 안내](../../../overload-pwa/scripts/review/COMMON-REVIEW.md) 하나만 따른다. 스키마를 바꾸는 경우에는 아래를 추가로 지킨다.

1. 실행 상태가 가리키는 컨테이너, 볼륨, 클러스터가 대상과 같은지 확인한다.
2. 기존 볼륨을 백업하고 일회용 PostgreSQL에 복원해 새 마이그레이션을 먼저 적용해 본다.
3. 진행 중인 운동이 없는지 확인한 뒤 앱과 서버를 함께 바꾼다.
4. 바꾸기 전후로 사용자, 루틴, 일정, 운동, 세트의 건수를 비교한다.

V1 출시 전에는 개발 데이터의 호환을 유지하지 않는다. 데이터를 초기화하기로 정했으면 공통 검수의 `reset`을 사용한다.

## 보존된 검토 서버 확인과 재개

2026-11의 홈 검토 DB(V24)는 중지한 상태로 보존돼 있다. 이 DB는 V1~V24만 받는 전용 실행기로 열리며 현재 앱과는 맞지 않는다. 상태는 PWA 루트에서 `pwsh -NoProfile -File scripts/home-review-resume.ps1 -Action Status`로 확인한다. 이 명령은 DB를 시작하지 않는다. 2차 통합이 끝나면 실행기와 보존 자료를 함께 정리한다. [백업 근거](../../../overload-pwa/docs/tasks/ui-v09-t02a-closeout.md)

<a id="v62-자동-테스트와-일회용-브라우저-fixture"></a>

## 자동 테스트와 일회용 브라우저 검증

Backend 루트의 `sh gradlew test`는 비-`postgres` FAST 전체, `sh gradlew integrationTest`는 격리 PostgreSQL·Spring 전체입니다. PATCH에는 `--tests '*StatisticsIntegrationTests'`처럼 관련 도메인과 Migration을 지정합니다. 주요 변경과 WORK 마감에서는 관련 의존성과 도메인 간 검증으로 범위를 넓힙니다. V1 출시 전 또는 영향으로 승격하여 전체 검증이 필요하면 `sh gradlew test integrationTest`를 실행합니다. 패키징까지 포함하는 `sh gradlew build`는 `check`와 두 Test 태스크를 실행합니다. Windows에서는 `.\gradlew.bat`를 사용합니다. [검증 등급](../../AGENTS.md#13-testing-and-verification) · [서버 명령](backend.md#141-gradle-wrapper)

`PostgresMigrationTests`와 `AccountProvisioningIntegrationTests`는 클래스마다 자체 Testcontainers 인스턴스를 하나 사용하고 사례마다 새 DB를 생성합니다. Migration 검사는 빈 DB에서 각 이력을 적용하고 가입 검사는 클래스에서 Flyway를 적용한 템플릿을 복사해 개별 Spring 컨텍스트, 실제 커밋·잠금 및 스키마 변경을 유지합니다. V22 런처는 테스트 리소스 표식과 로컬 설정이 같은 리소스 루트에 있는 경우에만 시작합니다. 테스트 출력 경로를 옮겨도 난수 자격증명, 전용 loopback DB, 가짜 발송 대역과 정리 계약은 유지합니다.

Chrome 브라우저 검증은 공통 4175와 다른 전용 실행이다. 아래는 macOS/Linux의 예시이며 Backend·PWA 작업 디렉터리를 구분한다. Windows의 `.\gradlew.bat`, PowerShell의 `[guid]::NewGuid()` 및 설치 JDK의 `bin/java.exe`도 같은 인자를 사용한다.

```sh
# Backend 루트. 다음 java 명령을 실행한 터미널을 유지한다.
sh gradlew --no-daemon -I scripts/home-review.gradle homeReviewClasspath
review_run="$(uuidgen | tr '[:upper:]' '[:lower:]')"
printf 'Review UUID: %s\n' "$review_run"
"$JAVA_HOME/bin/java" -cp "$(cat build/home-review/classpath.txt)"   com.overload.testfixture.V22BrowserEnvironment "$review_run"
```

진입점 이름의 V22는 유지된 실행 이름이다. `V22_READY`가 나오면 `build/verification-v22/<run-id>/ready.json`을 통해 전용 DB·프로세스·제어 경로를 확인한다. 각 모드는 새 실행 UUID와 임시 DB로 검증할 수 있다. 제품 빌드, Node.js 24, 설치 Chrome, 빈 loopback 포트가 필요하다.

```sh
# PWA 루트. Backend가 출력한 UUID를 붙여넣고 Enter를 누른다.
read -r review_run
npm run build
node tests/fixtures/verify-v22-pwa.mjs "$review_run" sync 3000
# 같은 형식으로 다른 전용 실행에서 boundaries, finish 또는 cardio를 선택한다.
```

| 모드 | 검증 범위 |
| --- | --- |
| `cardio` | 트레드밀 정수 초 완료·계산 거리·정정·자동 원복, 개별 완료·종료 요약·기록 상세의 실제값과 2열 배치, 고정 요청 재전송 |
| `sync` | 오프라인 자동 복원, 동일 snapshot 바이트·중복 ACK, 재연결·유산소 저장·통계·기록 정정 |
| `boundaries` | 세션 만료 401, 계정·세대 보호, 동일 계정 복구, 기기 인계와 과거 편집권 409 |
| `finish` | 오프라인 종료 의도 보존, 실제 FINISH 커밋 뒤 ACK 유실, 동일 요청·revision의 중복 ACK, 홈·기록 상세 반영 |

같은 일회용 실행에서 기능별 확인도 할 수 있다. `<run-id>`는 Backend가 출력한 UUID다.

| 명령 | 확인하는 것 |
| --- | --- |
| `node tests/fixtures/verify-c02-growth.mjs <run-id> 3000` | 성장 추적의 승인 이력과 모바일 그래프 |
| `node tests/fixtures/verify-c03-record-search.mjs <run-id> 3000` | 전체 운동 이력 검색 |
| `node tests/fixtures/verify-l02-rest.mjs <run-id> 3012` | 반복 수에 따른 휴식 구간 |
| `node tests/fixtures/verify-m02-account-devices.mjs <run-id> 3094` | 두 브라우저의 기기 정보와 운동 인계 |
| `verify-n03-routine-files.mjs` · `verify-n04-workout-reset.mjs` · `verify-n05-account-withdrawal.mjs` | 루틴 파일, 운동 초기화, 회원 탈퇴. 인자는 각 파일의 첫 부분에서 확인한다 |

실행기는 실행 소유권을 확인하고 격리 DB의 적용 이력을 서버 체크아웃의 마이그레이션 목록과 순서까지 비교한다. Chrome 프로필과 프록시는 종료할 때 정리된다. Backend는 실행 터미널에서 Ctrl+C를 누르거나 `build/verification-v22/<run-id>/stop`에 같은 UUID를 넣어 종료하고, 포트와 컨테이너가 정리됐는지 확인한다. [격리 Spring](../../src/test/java/com/overload/testfixture/V22BrowserEnvironment.java) · [테스트 클래스패스](../../scripts/home-review.gradle) · [브라우저 실행기](../../../overload-pwa/tests/fixtures/verify-v22-pwa.mjs)

<a id="work08-isolated-sessions"></a>

### 로그인·기기 집중 검증과 세션 정리

공통 PC·LAN HTTPS의 자동 확인은 PWA의 `npm run review:common -- smoke`로 공개 상태와 정적 배포 산출물을 조회한다. 인증이 필요한 집중 검증은 새 V22 실행의 합성 계정과 일회용 DB에서 수행한다. PWA 루트에서 `node tests/fixtures/verify-work08-sessions.mjs <run-id> 3086 - dist`를 실행한다. Worker 교체까지 확인하려면 마지막 두 인자에 기존에 검증된 이전·현재 정적 산출물 디렉터리를 각각 지정한다. 별도의 프로덕션 빌드 없이 기존 산출물을 재사용할 수 있다.

V22 드라이버는 해당 브라우저로 발급된 세션을 메모리에서만 추적한다. 종료 전에 현재 브라우저의 소유 세션을 앱의 정상 로그아웃으로 종료하고, 발급했던 세션들이 실제 인증에 사용할 수 없는지 확인한다. 미전송 운동·미확정 요청, 앱 종료, 연결 실패 등으로 확인할 수 없으면 현재 브라우저 프로세스는 닫되 프로필을 보존하고 정리 실패를 보고한다. 보존 홈 환경과 기존 사용자 계정을 자동 로그인·로그아웃 대상에 포함하지 않는다. 일회용 검증의 DB 종료는 테스트가 소유한 컨테이너에만 적용한다. [공통 검수 계정 사용](../../../overload-pwa/scripts/review/COMMON-REVIEW.md#자동-검수와-로그인-세션)

## DB와 테스트 데이터 준비

1. 컨테이너 라벨, 볼륨, 포트, DB 이름, 테스트 계정, 데이터 세대를 먼저 확인한다. 실행 중인 DB의 버전은 읽기 전용으로 조회한다. 중지된 보존 DB를 버전 확인만을 위해 시작하지 않는다. [목표 스키마](../database/schema.md) · [ERD](../database/erd.md)
2. 공유 DB나 보존 DB를 바꾸려면 대상, 백업, 복원 가능성을 확인하고 별도로 승인받는다.
3. 화면별 표본은 테스트 전용 계정과 현재 세대에서 API로 만든다. 기존 fixture가 있으면 재사용한다. 다시 실행해도 같은 운동이 중복으로 생기지 않게 한다. [루틴 API](../api/routine-management.md) · [세션 API](../api/workout-sessions.md)

```sql
BEGIN READ ONLY;
SELECT current_database(), inet_server_port();
SELECT installed_rank, version, success FROM flyway_schema_history ORDER BY installed_rank;
COMMIT;
```

쓰기, 연결 실패, 응답 유실, 계정 경계는 공통 검수가 아니라 일회용 실행에서 확인한다. 일반 개발 프록시를 쓸 때는 확인한 loopback Backend만 `OVERLOAD_DEV_API_TARGET`에 지정한다. 쿠키, 인증 코드, 키 원문은 실행 증빙에 남기지 않는다. 데스크톱 Chrome, iPhone Safari, 설치형 PWA의 결과는 각각 적는다.

## 종료와 보존

사용자 UI 검토 환경은 피드백과 최종 승인이 끝날 때까지 유지한다. 승인 후 범위에 필요한 검증을 마치면 아래의 환경별 절차로 안전하게 종료한다. 일회용 자동 검증 실행은 검증이 끝날 때 정리한다. [Frontend 마감 절차](../../../overload-pwa/docs/engineering/frontend.md#181-기본-ui-개발-절차)

- **Mock 및 일회용 실행.** 소유한 Vite를 실행 터미널에서 `Ctrl+C`로 종료한다. 일회용 Backend도 해당 터미널에서 정상 종료한다. 홈 fixture는 해당 `build/verification-v22/<run-id>/stop` 파일의 내용이 자신의 run ID와 일치할 때 정상 종료할 수 있다. JVM의 종료 루틴과 Testcontainers가 자신이 만든 임시 PostgreSQL을 정리한다. 종료 후 해당 run의 PID·포트·컨테이너만 확인한다. 브라우저 저장소 정리는 전용 프로필에 한정한다.
- **공통 4175.** 실행 ID와 소유권을 확인한 뒤 [공통 실행 안내](../../../overload-pwa/scripts/review/COMMON-REVIEW.md)의 종료 경로를 사용한다. 전용 DB 볼륨과 검수 표본을 보존한다.
- **보존된 검토 실행.** 수동 재개한 동일 run을 확인하고 PWA 루트에서 `pwsh -NoProfile -File scripts/home-review-resume.ps1 -Action Stop`을 사용한다. 이 경로는 프런트와 Spring을 닫은 뒤 보존 DB를 정지한다. 다시 `-Action Status`로 컨테이너·볼륨·덤프가 남아 있는지 확인한다. 구형 `home-review.ps1 -Action Stop`, 기존 볼륨 삭제·prune·덮어쓰기 복원은 피한다. 추가 검토 데이터의 백업이 승인되면 새 파일로 보존한다. [보존 및 장애 복원 기록](../../../overload-pwa/docs/tasks/ui-v09-t02a-closeout.md)
- **로컬 개발·개인·운영 환경.** 사용한 테스트 실행과 경계가 다른 컨테이너·볼륨·계정에는 정리 작업을 적용하지 않는다. 실제 데이터 삭제·초기화·migration은 [Backend AGENTS.md 15절](../../AGENTS.md#15-git-and-change-management)의 승인 절차를 따른다.
