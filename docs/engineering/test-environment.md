# UI 검토와 API 통합 테스트 환경

UI 구현·시연·사용자 승인은 [Frontend 개발 절차](../../../overload-pwa/docs/engineering/frontend.md#181-기본-ui-개발-절차), 요청과 응답은 [API 계약](../api/)을 적용한다. 기존 환경의 소유자·격리·스키마·접근 경로를 먼저 확인한다.

## 환경 선택

| 환경 | 용도와 경계 |
| --- | --- |
| PHASE 1 전용 실제 앱 검수 | `overload_catalog_dev`, PostgreSQL **18.6**, Flyway **V68**, 카탈로그 **6판**. PC 15184·LAN HTTPS 4176에서 내부 개발 계정과 공유 공개 계정을 사용한다. 누적 운동 데이터가 있는 내부 계정은 실제 사용·사용자 검수용이다. [전용 환경과 계정](local-postgresql.md#phase-2-05-전용-검수-실행) |
| 공통 검수 실행기 | **4175** 루프백 HTTP와 **4176** LAN TLS, PostgreSQL **18.6 / V75**. Node 게이트웨이·Java Spring은 호스트에, PostgreSQL은 기존 Docker 컨테이너·named volume에 둔다. 기존 전용 계정과 표본을 재사용한다. |
| 합성 UI 미리보기 | `npm run review:lan`과 테스트 전용 fixture를 사용한다. 일반 Vite `ui-review`는 제품 루트를 위한 모드이며 `/routine-preview`, `/auth-preview`, `/ui-foundation`, `/demo` 등 직접 진입은 차단한다. [LAN 실행기](../../../overload-pwa/scripts/lan-review-server.mjs) · [Vite 설정](../../../overload-pwa/vite.config.ts) |
| 일회용 PostgreSQL 자동 테스트 | JDK 25와 로컬 Docker 엔진으로 `integrationTest`를 실행한다. `postgres` 태그와 Testcontainers PostgreSQL 18.6을 사용하며 공통 DB와 분리한다. |
| 일회용 브라우저 검증 | 현행 실행기는 V1~V68을 확인하는 별도 tmpfs DB에 실제 Spring, 테스트 OTP, Chrome과 프로덕션 앱을 연결한다. `sync`·`boundaries`·`finish`·`cardio`를 사용한다. |
| 기준 이력 재생 | `baselineTraining apply-isolated`로 일회용 PostgreSQL에 기준 루틴·91일 이력과 승인 사건을 재생한다. 일정·기록·통계처럼 여러 날짜가 필요한 확인에 사용한다. [기준 원본과 명령](local-postgresql.md#phase-1-09-b-기준-운동-이력-생성-및-격리-적용) |
| 이전 검토·보존 환경 | 4173 V37 검수 이력, 4174 V37 복원 검수, V24 보존 홈 환경 및 과거 승인 카탈로그는 별도다. [과거 4173 기록](#review-4173-backend) · [4174 복원 검수](../../../overload-pwa/docs/engineering/frontend.md#review-4174-mac) |
| 일반 개발·운영 | 개발용 Compose는 loopback 5433, 기본 Spring 8080, 일반 Vite 3000을 사용한다. 운영은 별도 HTTPS·계정·DB이며 실제 설치 환경과 버전은 배포 때 확인한다. [로컬 PostgreSQL](local-postgresql.md) |

<a id="공통-4175"></a>

## 공통 4175

WORK 02-G의 developer 공통 검수는 초기화된 전용 볼륨에서 정상 일별 검토 스케줄을 실행한다. 초기 합성 표본 준비와 일회용 테스트는 기존 고정 클록 및 명시적 판정 호출을 사용한다. 4175·4176의 로컬 실메일 경로는 [공통 실행](../../../overload-pwa/scripts/review/COMMON-REVIEW.md#work-02-g-공통-실메일-검수)의 명시적 옵션으로 연다.

2026-12-18 공개 전 UI/UX 검수 B의 공통 서버 교체는 기존 전용 PostgreSQL 18.7 컨테이너·볼륨·클러스터를 재사용했다. Spring 재기동에서 `V84__admin_management.sql`과 `V85__admin_demo_reset_and_notice_history.sql`이 적용됐다. PC 4175·LAN HTTPS 4176에서 Spring Health 및 v0.15.15 검수 번들을 확인했다. [프론트 검수 현황](../../../overload-pwa/docs/engineering/frontend.md#87-v09-적용-범위와-구현-상태)

검수 C의 PC 4175·LAN HTTPS 4176은 같은 전용 PostgreSQL 18.7에서 v0.15.16을 제공한다. 교체 전후 DB 클러스터 식별자와 V84·V85 체크섬이 일치하며, 최신 Flyway V85와 성공 이력 85건을 확인했다. [프론트 검수 현황](../../../overload-pwa/docs/engineering/frontend.md#87-v09-적용-범위와-구현-상태)

2026-12-19 검수 D의 v0.15.17 적용도 동일 전용 PostgreSQL 18.7의 Flyway V85 성공 이력 85건과 V84·V85 체크섬을 확인했다. 공통 검수에서는 종료 수행의 누락·집계 영향만 읽기 전용으로 조사했고, 수행 입력·정정 테스트는 일회용 환경에서 진행했다. [프론트 검수 현황](../../../overload-pwa/docs/engineering/frontend.md#87-v09-적용-범위와-구현-상태)

2026-12-14 WORK 10의 v0.9.3과 Flyway V75를 기존 Windows 검수 볼륨에 적용했다. PC 4175 및 기존 신뢰 CA의 LAN HTTPS 4176에서 Spring과 번들을 확인했다. 백업의 격리 복원을 검증하고 적용 전후 14개 테이블의 지문을 대조했다. [WORK 10 배포 및 데이터 검증](../../../overload-pwa/docs/engineering/reports/WORK10-PHASE-B-WEEKLY-SCHEDULE-DRAG.md#배포와-인수인계)

WORK 11 Phase B-R02 Windows 검수는 PC 4175, 기존 CA의 LAN HTTPS 4176, 호스트 Spring과 Docker PostgreSQL 18.6/V74를 사용한다. 제품·검수 제어·Actuator 관리는 각각 별도 루프백 포트다. 아래 세대별 포트·Flyway 값은 당시 적용 이력이다. [운영 관측성](../../../overload-pwa/docs/engineering/observability.md) · [WORK 11 R02](../../../overload-pwa/docs/engineering/reports/WORK11-PHASE-B-R02-LIBRARY-ADOPTION.md)

2026-12-23 WORK 03-C-01~02-R01은 기존 PostgreSQL 18.7·Flyway V87의 같은 검수 볼륨에서 PWA v0.15.75를 제공한다. PC 4175 HTTP와 같은 호스트의 4176 신뢰 CA 기반 LAN HTTPS에서 Spring Health UP, 최소 지원 v0.15.66 및 정적 자산을 확인했다. 교체 전후 회원·운동·세션 등 23개 테이블의 건수와 지문이 일치한다. 실제 실행 상태와 접속 주소는 검수 직전에 확인한다. [공통 실행과 적용 근거](../../../overload-pwa/scripts/review/COMMON-REVIEW.md#work03-c-r01-common-review) · [카탈로그](../database/catalog-v87.md)

2026-12-24 WORK 03-C-01~02-R02에서 같은 PostgreSQL 18.7·Flyway V87 볼륨으로 PWA v0.15.76을 제공한다. PC 4175 및 검수 CA의 LAN HTTPS 4176에서 Spring Health UP을 확인했다. 회원·루틴·일정·운동·세션을 포함한 23개 테이블의 건수와 지문이 교체 전후 일치했다. 실제 생성, 삭제, START 및 FINISH는 격리 DB에서 검증했다. [R02 실행과 적용 근거](../../../overload-pwa/scripts/review/COMMON-REVIEW.md#work03-c-r02-common-review)

- PC `http://127.0.0.1:4175/`, 현행 LAN `http://192.168.0.9:4175/`. `GET /api/v1/health`의 `200 {"status":"UP"}`와 별도로 실제 DB의 Flyway 이력을 확인한다. Spring과 제어 포트, DB 호스트 매핑은 실행마다 달라질 수 있으므로 실행 상태를 참조한다. LAN에 공개하는 앱 포트는 4175다. 3D 대조 시점의 loopback 포트는 Spring 59708, 제어 59709, PostgreSQL 32835였다.
- 2026-12-02 전환 작업은 V53 백업을 격리 DB에 복원 검증한 후 기존 컨테이너·볼륨에 V54·V55를 적용했다. 전환 기록상 기존 계정, 운동 기록 40건, 설정, 영상 허용 및 사용량을 보존했다. Chrome PC와 LAN 모바일 뷰포트에서 기존 계정 OTP, 홈·루틴·기록 상세·카탈로그·기기 관리·휴식과 알림을 확인했고, 해당 검수의 외부 영상 API 호출은 0건이다.
- 3D에서는 Docker와 호스트 리스너를 확인하고 해당 DB의 읽기 전용 카탈로그에서 V1~V55 55건 성공을 재확인했다. 4175를 정상 사용하기 위해 계정·볼륨의 재시드나 초기화가 필요하지 않다. 실행에 관한 단일 절차는 [공통 검수 실행 안내](../../../overload-pwa/scripts/review/COMMON-REVIEW.md)를 따른다. iPhone Safari와 설치형 PWA는 미검증이며 LAN HTTP와 신뢰된 HTTPS는 검증 조건이 다르다.

N-04B 통합 검증 후 공통 4175를 V61과 최신 FRONT로 전환했다. 기존 V60 볼륨을 백업하고 격리 복제본에서 V61을 검증한 뒤 원래 볼륨을 재사용했다. 전환 후 기존 휴식 설정을 포함한 32개 테이블과 루틴 파일 서명 키의 지문이 일치했다. 공통 확인은 읽기와 최종 확인 취소로 진행했다. [접속·공통 전환 기록](../../../overload-pwa/scripts/review/COMMON-REVIEW.md#n04b-common-v61)

N-05B는 공통 V61 볼륨 백업을 일회용 PostgreSQL 18.6에 복원해 V62 전환을 먼저 검증했다. 기존 볼륨과 HMAC 서명 키를 재사용하고 FRONT·BACKEND를 함께 적용했으며, 기존 인증 신원·계정·운동 데이터 등 39개 테이블과 이전 Flyway 체크섬이 일치했다. PC/LAN 4175 HTTP와 신뢰 CA의 4176 HTTPS에서 Spring Health가 UP이다. 공통 Chromium은 회원 탈퇴 확인 취소까지만 실행했다. 실제 삭제는 격리 합성 계정에 적용했다. [공통 실행 기록](../../../overload-pwa/scripts/review/COMMON-REVIEW.md#n05b-common-v62)

### 2026-12-09 Mac developer 기준 이력

Mac 공통 실행기의 `--developer-baseline` 옵션은 독립된 PostgreSQL 18.6 볼륨과 `common-review` 테스트 클래스패스를 사용한다. Flyway V69에서 기준일 2026-12-07의 원본 1판을 재생하고 `developer@overload.test`의 공식 검수 UUID, 카탈로그 운동 136개·제조사 41개, 루틴 12개, 계획일 78일, 수행 85건, 완료 1,225세트와 공식 승인 사건 152건을 확인했다. 기존 공통 볼륨은 보존했다. 이 검수 환경의 합성 인증과 운동 데이터는 로컬에서 준비했다. [기준 이력 원본](local-postgresql.md#phase-1-09-b-02-내부-계정-기준-이력-적용) · [Mac 실행 명령](../../../overload-pwa/scripts/review/COMMON-REVIEW.md#developer-공식-기준-데이터-검수)

<a id="m02-m03-common"></a>

<a id="n03-common-v60"></a>

### N-02·N-03B 공통 V60 · 2026-12-04

이 실행 호스트의 전용 V58 볼륨을 백업하고 일회용 PostgreSQL 18.6 복제본에서 V59·V60을 복원 검증했다. 이후 같은 볼륨에 FRONT와 BACKEND를 함께 적용했다. 전환 직후 사용자·루틴·운동 기록·메모·일정 등 20개 관련 테이블의 기존 행 수와 지문이 일치했다. 공통 Chromium에서 실제 파일 다운로드와 가져오기를 확인하고 시험으로 생성한 루틴만 API로 논리 삭제했다. 4175 HTTP와 신뢰 CA를 사용한 4176 HTTPS가 모두 Spring Health `UP`을 반환했다. 검수 데이터셋의 루틴 파일 서명 키는 비공개 상태 디렉터리에서 재사용한다. [공통 실행 상태](../../../overload-pwa/scripts/review/COMMON-REVIEW.md#n03-common-v60) · [FRONT 검증](../../../overload-pwa/docs/engineering/frontend.md#n02-n03b-routine-file-status)

### M-02·M-03 공통 V59 · 2026-12-04

이 PC의 기존 검수 포인터는 V40 전용 볼륨이었다. 해당 클러스터를 확인해 백업을 일회용 PostgreSQL에 복원했고 V41~V59 적용 후 운동 9건·웨이트 세트 19건을 비교했다. 기존 전용 볼륨에 같은 마이그레이션을 적용하고 `--scenarios none`으로 최신 FRONT·BACKEND를 시작했다. HTTP 4175와 LAN HTTPS 4176 스프링 Health를 확인했다. 이 PC의 LAN 주소는 `192.168.0.3`이며 과거 검수 주소는 아래 이력에 남긴다. [공통 실행](../../../overload-pwa/scripts/review/COMMON-REVIEW.md#m02-m03-common-v59)

격리 환경에서는 `node tests/fixtures/verify-m02-account-devices.mjs <run-id> 3094`로 인접 포트의 두 Chromium 프로필, 실제 Spring·OTP 대역과 두 기기 정보를 확인한다. 공통 검수 계정과 실기기·외부 이메일은 사용하지 않는다.

### L-02 공통 V58 · 2026-12-04

같은 전용 볼륨을 사용해 FRONT 가변 휴식 구간과 BACKEND V58을 함께 실행했다. 기존 V57 백업을 별도 PostgreSQL에 복원해 운동 50건·웨이트 세트 111건, 설정과 주요 읽기 데이터를 전환 직후 비교했다. 공통 4175·4176의 Health는 `UP`이다. Safari 실기기 검수는 후속이다. [공통 환경 전환과 접속 안내](../../../overload-pwa/scripts/review/COMMON-REVIEW.md#2026-12-04-l-02-v58-전환)

<a id="common-review-v57"></a>

### 공통 4175 통합 실사용 정상화 · 2026-12-04

- L-01 종료 검수 시 실행 상태의 Flyway V57과 `GET /api/v1/health`의 `{"status":"UP"}`를 확인했다. V58은 일회용 PostgreSQL에만 적용했다. 공통 검수에 적용할 때 L-02 PWA와 V58을 함께 전환한다. [L-02 인계](../../../overload-pwa/docs/engineering/frontend.md#l02-variable-rest-handoff)
- 실행 중이던 V55 전용 DB의 Docker 라벨·볼륨·loopback 연결·PostgreSQL 클러스터 식별자를 확인했다. 유산소 완료 데이터 3행이 V57 계약과 달라 승인된 `reset`으로 새 전용 볼륨을 초기화했고 기존 볼륨의 컨테이너는 중지했다.
- PostgreSQL 18.6에 Flyway V1~V57 57건 성공·실패 0건을 확인했다. 2026-12-04 기준 전체 합성 시나리오와 기존 전용 검수 계정을 구성했다. 달성 표본은 실제 거리가 없으면 시간 기준을 적용하고, 실제 계산 거리가 목표에 못 미치면 현행 부분 판정을 확인하도록 조정했다.
- PC loopback, LAN HTTP, LAN HTTPS에서 Spring Health·검수 OTP·기본 API와 주요 탭에 접속했다. HTTPS에서 운동 START·종료 요약과 PWA Service Worker·설치 요건을 Chromium으로 확인했다. iPhone Safari·홈 화면 앱의 실제 동작은 검수 기기에서 확인한다. [공통 실행과 접속 안내](../../../overload-pwa/scripts/review/COMMON-REVIEW.md#2026-12-04-통합-검수-실행)

<a id="b05-common-review"></a>

### B-05 공통 4175 확인 · 2026-12-03

- `npm run review:common -- status`는 중지 상태였다. 이 PC의 유선 LAN은 `192.168.0.3`이며 `npm run review:common -- check --port 4175 --lan 192.168.0.3`이 통과했다. 기동 후 확인할 주소는 PC `http://127.0.0.1:4175/`, 동일 Wi-Fi의 iPhone Safari `http://192.168.0.3:4175/`다. 현재 4175 Health와 검수용 신뢰된 HTTPS URL은 제공되지 않는다.
- 로컬 `current`가 지정한 초기화된 공통 전용 컨테이너를 잠시 시작해 읽기 전용으로 조회했다. Flyway V40, 성공 40건·실패 0건, 종료 세션 9건, 유산소 완료 행 12건 중 V57 제약 위반 0건이었다. 컨테이너 라벨·named volume·loopback 바인딩과 클러스터 식별자가 로컬 실행 상태와 일치했다. Spring은 연결하지 않았으며 조회 후 컨테이너를 중지했다. 이 로컬 DB는 위 2026-12-02 V55 기록의 데이터와 다르다.
- 문서에 기록된 V55 전용 DB와 백업을 먼저 확인한다. 이 PC의 V40 DB를 사용하려면 백업 및 격리 복원 검증으로 V41~V57의 영향을 확인하고 기존 데이터 변경 승인을 받는다. 중간 V50은 기존 휴식시간 컬럼을 제거하고 새 기본값을 적용하며, V52는 `exercise_definitions`가 비어 있어야 적용된다. 대상 확인과 승인이 끝난 뒤 기존 계정·표본으로 4175를 기동하고, 성공한 V1~V57 이력과 루트·`/api/v1/health`를 확인한다. [공통 실행 안내](../../../overload-pwa/scripts/review/COMMON-REVIEW.md) · [V50](../../src/main/resources/db/migration/V50__unify_account_workout_settings.sql) · [V52](../../src/main/resources/db/migration/V52__drop_unused_exercise_definitions.sql)
- 기동 확인 후 Safari에서 **검토 계정으로 로그인**하고 `유산소 · 러닝머신`으로 측정 → 완료 확인 → 기록 확정 → 종료 요약 → 기록 상세의 시간 정정·자동 원복을 확인한다. `유산소 · 직접 거리, 계산 거리, 미측정`과 `유산소 · 계단 및 기타 시간 기록` 표본에서 종목별 행 수도 확인한다. 설치형 PWA는 검수용으로 신뢰된 HTTPS 경로에서 Safari 공유 메뉴의 **홈 화면에 추가**로 설치한다. 홈 화면에서 실행해 필요하면 검수 계정으로 다시 로그인하고 같은 흐름을 확인한다. B-05에서는 두 실기기 검사를 실행하지 않았다. [B-05 격리 통합 결과](../../../overload-pwa/docs/engineering/frontend.md#b05-cardio-integration-status)

<a id="review-4173-backend"></a>

## 과거 4173 V37 검수와 4174 복원

2026-11-22의 기존 4173에서는 V37 사본으로부터 더미 루틴 12개, 종료 운동 13건(웨이트 기록 111개·유산소 9개)을 복구했다. 기존 `Test` 루틴과 활성 일정은 유지하고 복원 일정은 두 번째 프리셋에 추가했다. 이 기록의 V37 Gateway와 4174 복원 서버는 별도 소유 환경이며, 공통 4175의 DB·포트·지침과 합치지 않는다. [복원 실행기](../../../overload-pwa/scripts/recovered-data-review-server.mjs) · [Mac 4174 기록](../../../overload-pwa/docs/engineering/frontend.md#review-4174-mac)

## 보존된 검토 서버 확인과 재개

- 구성은 Windows의 PWA와 Backend 형제 저장소, PowerShell 7, Node.js 24, JDK 25, Docker Desktop Linux 엔진, PostgreSQL named volume 및 Git에서 제외한 로컬 archive다. DB는 전용 loopback 포트를 사용한다. Backend test-classpath의 `HomeReviewResumeEnvironment`는 Spring을 동적 loopback 포트로 실행하고 PWA의 `home-review-server.mjs`는 Vite를 3000에서 제공한다. 시험용 메일 수신함과 제어 포트도 loopback이다.
- 2026-11-09에 상태 명령으로 보존 컨테이너의 **중지 상태**, named volume 연결과 원본 덤프 해시 일치를 확인했다. 당시 명령은 DB에 접속하지 않았다. 실제 Flyway 버전은 과거 읽기 전용 DB 조회의 **V24**가 마지막 확인 기록이다. T02-A 마감의 V22 복원과 T02-B V23 추가 적용 기록은 그보다 이전 상태다. [백업·복원 근거](../../../overload-pwa/docs/tasks/ui-v09-t02a-closeout.md)
- 보존 DB 재개 전용 검토 서버는 `actualMigrations`가 정확히 V1~V24인 실행만 수용한다. 현행 작업 트리와 조합하기 전에 호환 리비전과 API·스키마를 별도로 확인한다. 초기화, 자동 적용, 검사 우회로 버전 차이를 해소하지 않는다. [검토 Vite 버전 검사](../../../overload-pwa/scripts/home-review-server.mjs) · [Backend 수동 재개 진입점](../../src/test/java/com/overload/testfixture/HomeReviewResumeEnvironment.java)
- 실제 연동에 앞서 PWA 루트에서 `pwsh -NoProfile -File scripts/home-review-resume.ps1 -Action Status`를 사용한다. 이 명령은 아카이브·덤프 해시·컨테이너 라벨·볼륨·실행 상태를 읽는다. 상태 확인과 실제 재개는 별개다. 호환성 확인, T02-B 1차 UI 완료, 사용자의 명시적 재개 승인 후에만 같은 스크립트의 `-Action Start -AfterT02BFirstUi`를 수동으로 실행한다. `-JavaHome`에는 설치된 JDK 25, `-LanAddress`에는 필요한 경우 확인한 현재 사설 IPv4를 사용한다. `-MigrateT02BV23`은 당시 V23 전용 승인 옵션이다.
- 재개한 검토 앱은 PC에서 `http://127.0.0.1:3000/`, 승인된 동일 사설망 실기기에서는 확인한 LAN 주소의 3000으로 접근한다. `/__home_review`에서 실행 ID와 Backend origin을 확인한 뒤 검토 계정으로 로그인한다. LAN HTTP에서 Web Locks를 쓸 수 없으면 새 운동 START는 PC loopback으로 검증한다. 설치형 PWA 및 HTTPS 쿠키 검증은 별도 기록한다. [수동 재개 스크립트](../../../overload-pwa/scripts/home-review-resume.ps1)

<a id="v30-자동-테스트와-일회용-브라우저-fixture"></a>
<a id="v31-자동-테스트와-일회용-브라우저-fixture"></a>

<a id="v35-자동-테스트와-일회용-브라우저-fixture"></a>

<a id="v55-자동-테스트와-일회용-브라우저-fixture"></a>

## V62 자동 테스트와 일회용 브라우저 fixture

회원 탈퇴는 일회용 PostgreSQL 18.6과 실제 Spring HTTP에서 검증한다. N-05B 격리 완료 후 공통 4175에 V62와 FRONT를 함께 적용했다. [API](../api/account-withdrawal.md)

Backend 루트의 `sh gradlew test`는 비-`postgres` FAST 전체, `sh gradlew integrationTest`는 격리 PostgreSQL·Spring 전체입니다. PATCH에는 `--tests '*StatisticsIntegrationTests'`처럼 관련 도메인과 Migration을 지정합니다. 주요 변경과 WORK 마감에서는 관련 의존성과 도메인 간 검증으로 범위를 넓힙니다. V1 출시 전 또는 영향으로 승격하여 전체 검증이 필요하면 `sh gradlew test integrationTest`를 실행합니다. 패키징까지 포함하는 `sh gradlew build`는 `check`와 두 Test 태스크를 실행합니다. Windows에서는 `.\gradlew.bat`를 사용합니다. [검증 등급](../../AGENTS.md#13-testing-and-verification) · [서버 명령](backend.md#141-gradle-wrapper)

`PostgresMigrationTests`와 `AccountProvisioningIntegrationTests`는 클래스마다 자체 Testcontainers 인스턴스를 하나 사용하고 사례마다 새 DB를 생성합니다. Migration 검사는 빈 DB에서 각 이력을 적용하고 가입 검사는 클래스에서 Flyway를 적용한 템플릿을 복사해 개별 Spring 컨텍스트, 실제 커밋·잠금 및 스키마 변경을 유지합니다. V22 런처는 테스트 리소스 표식과 로컬 설정이 같은 리소스 루트에 있는 경우에만 시작합니다. 테스트 출력 경로를 옮겨도 난수 자격증명, 전용 loopback DB, 가짜 발송 대역과 정리 계약은 유지합니다.

Chrome 브라우저 검증은 공통 4175와 다른 전용 실행이다. 아래는 macOS/Linux의 예시이며 Backend·PWA 작업 디렉터리를 구분한다. Windows의 `.\gradlew.bat`, PowerShell의 `[guid]::NewGuid()` 및 설치 JDK의 `bin/java.exe`도 같은 인자를 사용한다.

```sh
# Backend 루트. 다음 java 명령을 실행한 터미널을 유지한다.
sh gradlew --no-daemon -I scripts/home-review.gradle homeReviewClasspath
review_run="$(uuidgen | tr '[:upper:]' '[:lower:]')"
printf 'Review UUID: %s
' "$review_run"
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

C-02 성장 추적은 같은 일회용 실행에서 `node tests/fixtures/verify-c02-growth.mjs <run-id> 3000`으로 검증한다. 실제 OTP, 루틴 편집 승인과 논리 삭제를 거쳐 종목 이력·모바일 그래프·같은 위치의 사건 선택을 확인한다. 캡처는 PWA의 `logs/verification-v22/<run-id>/c02-mobile-growth.png`에 남긴다.

L-02 가변 휴식은 같은 일회용 실행에서 `node tests/fixtures/verify-l02-rest.mjs <run-id> 3012`로 검증한다. 실제 V58·OTP·설정 PATCH와 운동 세트 완료를 사용한다. 별도 Chromium 인스턴스가 인접 포트 3013에서 계정·기기 조회도 검증한다.

C-03 전체 운동 이력은 같은 일회용 실행에서 `node tests/fixtures/verify-c03-record-search.mjs <run-id> 3000`으로 검증한다. 실제 OTP와 종료 세션을 사용하며 캡처는 PWA의 `logs/verification-v22/<run-id>/c03-mobile-*.png`에 남긴다.

| 모드 | 검증 범위 |
| --- | --- |
| `cardio` | 트레드밀 정수 초 완료·계산 거리·정정·자동 원복, 개별 완료·종료 요약·기록 상세의 실제값과 2열 배치, 고정 요청 재전송 |
| `sync` | 오프라인 자동 복원, 동일 snapshot 바이트·중복 ACK, 재연결·유산소 저장·통계·기록 정정 |
| `boundaries` | 세션 만료 401, 계정·세대 보호, 동일 계정 복구, 기기 인계와 과거 편집권 409 |
| `finish` | 오프라인 종료 의도 보존, 실제 FINISH 커밋 뒤 ACK 유실, 동일 요청·revision의 중복 ACK, 홈·기록 상세 반영 |

현재 실행기는 준비 기록과 살아 있는 Spring·제어 채널의 소유권, 실제 격리 DB의 적용 이력을 서버 체크아웃의 마이그레이션 목록과 순서까지 비교하고, 영상 테이블과 제거한 함수의 상태를 대조한다. 현재 체크아웃에는 V73까지 있다. Chrome 프로필과 프록시는 실행 종료 시 정리된다. Backend는 실행 터미널에서 Ctrl+C 또는 해당 실행의 `build/verification-v22/<run-id>/stop`에 동일 UUID를 넣어 종료하고, 종료 결과·포트·컨테이너를 확인한다. 증빙 환경변수는 필요한 검증에서만 사용한다. [격리 Spring](../../src/test/java/com/overload/testfixture/V22BrowserEnvironment.java) · [테스트 클래스패스](../../scripts/home-review.gradle) · [브라우저 실행기](../../../overload-pwa/tests/fixtures/verify-v22-pwa.mjs)

<a id="work08-isolated-sessions"></a>

### 로그인·기기 집중 검증과 세션 정리

공통 PC·LAN HTTPS의 자동 확인은 PWA의 `npm run review:common -- smoke`로 공개 상태와 정적 배포 산출물을 조회한다. 인증이 필요한 집중 검증은 새 V22 실행의 합성 계정과 일회용 DB에서 수행한다. PWA 루트에서 `node tests/fixtures/verify-work08-sessions.mjs <run-id> 3086 - dist`를 실행한다. Worker 교체까지 확인하려면 마지막 두 인자에 기존에 검증된 이전·현재 정적 산출물 디렉터리를 각각 지정한다. 별도의 프로덕션 빌드 없이 기존 산출물을 재사용할 수 있다.

V22 드라이버는 해당 브라우저로 발급된 세션을 메모리에서만 추적한다. 종료 전에 현재 브라우저의 소유 세션을 앱의 정상 로그아웃으로 종료하고, 발급했던 세션들이 실제 인증에 사용할 수 없는지 확인한다. 미전송 운동·미확정 요청, 앱 종료, 연결 실패 등으로 확인할 수 없으면 현재 브라우저 프로세스는 닫되 프로필을 보존하고 정리 실패를 보고한다. 보존 홈 환경과 기존 사용자 계정을 자동 로그인·로그아웃 대상에 포함하지 않는다. 일회용 검증의 DB 종료는 테스트가 소유한 컨테이너에만 적용한다. [공통 검수 계정 사용](../../../overload-pwa/scripts/review/COMMON-REVIEW.md#자동-검수와-로그인-세션) · [WORK 08 집중 검증](../../../overload-pwa/docs/engineering/reports/WORK08-PHASE-A-SESSION-AUDIT.md#work08-phase-b)

## 확인한 이전 실행 결과

| 확인한 이력 | 결과 |
| --- | --- |
| 3C-B BACKEND | 단위 426건, PostgreSQL·Spring 통합 915건. 실패·스킵 0. |
| 3C-Final FRONT | 전체 688건, 브라우저 실행기 집중 9건. lint·TypeScript·프로덕션 빌드 통과. |
| 3C-Final BACKEND 집중 | 32건 통과. 빈 V1→V55, V53→V55, 영상 권한 보존·사용량 제한, 초기화 함수 제거. |
| 3C-Final 격리 브라우저 | 실제 Chrome·Spring·PostgreSQL에서 `sync`·`boundaries`·`finish` 각각 통과 및 일회용 환경 종료. |
| 3C 환경 적용 후 | 공통 V55에서 PC와 LAN Chrome 확인. iPhone Safari·설치형 PWA와 F01~F03 장기 실사용은 미완료. |

3D에서는 위 실행 이력, Gradle·Node 기동점, 현재 검수 DB와 문서 정합성을 대조했다. 제품 빌드와 전체 회귀는 이번 문서 작업에서 재실행하지 않았다.

## DB와 테스트 데이터 준비

공통 환경과 일회용 검증은 서로 다른 데이터와 실행 ID를 사용한다.

1. 환경·컨테이너 라벨·마운트·loopback 포트·DB명·테스트 계정·데이터 세대를 먼저 확인한다. 이미 실행 중인 승인된 DB의 버전이 필요하면 확인된 대상에 **읽기 전용**으로 접속해 `flyway_schema_history`를 설치 순서대로 조회한다. 중지된 보존 DB의 버전 확인만을 위해 시작하지 않는다. 목표 스키마와 실제 적용 이력은 별개로 기록한다. [목표 스키마](../database/schema.md) · [ERD](../database/erd.md)
2. 현행 일회용 검증 환경은 성공 이력 V1~V68과 실패 유무를 확인한다. 보존·개발 DB의 변경은 대상·백업·복원 가능성·영향을 확인하고 별도로 승인받는다. V30 적용이나 기존 계정 로그인만으로 프리셋 상태가 생기지 않으며, 기존 미설정 계정의 G4 이행도 별도다. 새 테스트 계정을 정상 인증으로 생성하거나 사용 가능한 기존 전용 계정을 확인한다. [프리셋 전환](../api/weekly-schedule.md#v1-출시-전-전환) · [디로딩 분석 API](../api/deload-analysis.md)
3. 화면별 표본은 테스트 전용 계정과 현재 세대에서 API로 준비한다. 기존 fixture가 있으면 필요한 시나리오에 재사용한다. 추가 표본은 실행 ID·고정 요청 식별자 등으로 구분하고 재실행 시 같은 준비가 중복 운동을 만들지 않도록 현재 상태·버전·멱등성 계약을 확인한다. 데이터 보존이 필요한 환경에서는 기존 기록·백업을 그대로 두고 다른 작업의 계정·자료를 삭제하거나 재시드하지 않는다. 개인 브라우저의 IndexedDB·고정 요청·세션도 보호한다. [루틴 API](../api/routine-management.md) · [세션 API](../api/workout-sessions.md)

```sql
BEGIN READ ONLY;
SELECT current_database(), inet_server_port();
SELECT installed_rank, version, success FROM flyway_schema_history ORDER BY installed_rank;
COMMIT;
```

## 실제 브라우저 연동 검증

공통 환경은 [4175](#공통-4175)와 전용 계정을 사용한다. 검증 대상이 별도 쓰기·연결 실패·ACK 유실·계정 경계이면 [일회용 실행](#v62-자동-테스트와-일회용-브라우저-fixture)에서 수행한다. 일반 개발 프록시를 사용하는 경우에는 확인된 loopback Backend만 `OVERLOAD_DEV_API_TARGET`에 지정한다.

1. 앱 루트·Health, 승인된 컨테이너의 DB 이력과 계정 범위를 확인한다.
2. 전용 합성 계정으로 OTP·쿠키·CSRF와 화면·쓰기·재조회·오류·소유권·세대 경계를 검증한다. 쿠키·OTP·키 원문을 실행 증빙에 저장하지 않는다.
3. 데스크톱 Chrome, LAN HTTP, iPhone Safari와 설치형 PWA의 결과를 명시한다. 공통 4175의 이전 Chrome 탐색 검수와 격리 모드의 실제 데이터 쓰기는 각각 해당 실행 기록을 따른다.

다음 검토 종료 절에 등장하는 V30~V37, 구형 게이트웨이와 Nginx는 당시 이력이다.

<a id="home-routine-검토-종료-기록"></a>

## HOME·ROUTINE 검토 종료 기록

2026-11-10 종료 확인 당시 Mock Vite 4173과 실제 V31 Vite 4175, V31 Spring 5505·제어 5957·전용 PostgreSQL 32784를 정리했다. V30의 Vite 4174와 Spring 2755는 앞서 실행 기한이 끝났다. 통합 테스트가 끝난 뒤 검토 포트 해제와 일회용 테스트 컨테이너 정리를 확인했다. 개인 개발 DB·보존 DB·다른 프로젝트 서비스에는 조치하지 않았다. 위 포트는 종료 이력이며 활성 접속 주소로 사용하지 않는다.

## CATALOG 검토 종료 기록

2026-11-12 사용자가 실제 계정의 CATALOG-01·02, SETTING-01 및 머신 하이 로우 원본 GIF를 직접 확인하고 최종 승인했다. 전용 V35 tmpfs에서 공개 운동 31종과 검토 계정 1개·루틴 6개를 사용했다. 기존 보고의 Chrome 검증은 1280px·320px·393px에서 실제 상세와 반복 재생을 확인했다. 자동화의 실제 iPhone Safari 검증은 별도다. 최종 마감에서는 화면·테스트·Lint·타입 검사·빌드를 재실행하지 않았다.

실행 소유권과 포트·컨테이너 라벨을 확인한 뒤 프런트엔드 4180을 Ctrl+C, 미디어 Nginx 4181을 SIGQUIT, 루프백 미디어 Spring 3840을 JVM 정상 종료 훅으로 닫았다. V35 DB를 읽기 전용으로 `pg_dump`하고 PWA의 Git 제외 경로 `.local-backups/catalog-review/<run-id>/v35-review.dump`에 보존했다. 43개 테이블의 목록과 전체 SQL 읽기, 주요 행 수, SHA-256 및 별도 복원 JSON 3개를 확인했다. 새 DB 복원 실행은 하지 않았다. 그 뒤 해당 실행의 `review.ps1 -Action Stop`으로 Backend 3838·제어 1954·tmpfs DB 32778을 종료했다. 여섯 포트가 모두 해제됐으며 개인·보존·운영 DB와 볼륨은 건드리지 않았다.

## 종료와 보존

사용자 UI 검토 환경은 피드백과 최종 승인이 끝날 때까지 유지한다. 승인 후 범위에 필요한 검증을 마치면 아래의 환경별 절차로 안전하게 종료한다. 일회용 자동 검증 실행은 검증이 끝날 때 정리한다. [Frontend 마감 절차](../../../overload-pwa/docs/engineering/frontend.md#181-기본-ui-개발-절차)

- **Mock 및 일회용 실행.** 소유한 Vite를 실행 터미널에서 `Ctrl+C`로 종료한다. 일회용 Backend도 해당 터미널에서 정상 종료한다. 홈 fixture는 해당 `build/verification-v22/<run-id>/stop` 파일의 내용이 자신의 run ID와 일치할 때 정상 종료할 수 있다. JVM의 종료 루틴과 Testcontainers가 자신이 만든 임시 PostgreSQL을 정리한다. 종료 후 해당 run의 PID·포트·컨테이너만 확인한다. 브라우저 저장소 정리는 전용 프로필에 한정한다.
- **공통 4175.** 실행 ID와 소유권을 확인한 뒤 [공통 실행 안내](../../../overload-pwa/scripts/review/COMMON-REVIEW.md)의 종료 경로를 사용한다. 전용 DB 볼륨과 검수 표본을 보존한다.
- **예전 승인 카탈로그 검토 실행.** tmpfs의 현재 데이터까지 보존해야 할 때는 Stop 전에 확인된 컨테이너의 로컬 덤프를 Git 제외 경로에 저장하고 해시와 읽기 가능 여부를 확인한다. JSON은 기본 표본의 재구성 자료다. 복원 자료나 보존 조건을 확인할 수 없으면 DB를 폐기하는 Stop을 보류한다. 보호 미디어가 활성화된 실행은 소유권을 확인한 미디어 서비스도 종료한다.
- **보존된 검토 실행.** 수동 재개한 동일 run을 확인하고 PWA 루트에서 `pwsh -NoProfile -File scripts/home-review-resume.ps1 -Action Stop`을 사용한다. 이 경로는 프런트와 Spring을 닫은 뒤 보존 DB를 정지한다. 다시 `-Action Status`로 컨테이너·볼륨·덤프가 남아 있는지 확인한다. 구형 `home-review.ps1 -Action Stop`, 기존 볼륨 삭제·prune·덮어쓰기 복원은 피한다. 추가 검토 데이터의 백업이 승인되면 새 파일로 보존한다. [보존 및 장애 복원 기록](../../../overload-pwa/docs/tasks/ui-v09-t02a-closeout.md)
- **로컬 개발·개인·운영 환경.** 사용한 테스트 실행과 경계가 다른 컨테이너·볼륨·계정에는 정리 작업을 적용하지 않는다. 실제 데이터 삭제·초기화·migration은 [Backend AGENTS.md 15절](../../AGENTS.md#15-git-and-change-management)의 승인 절차를 따른다.

## 일반 운동 검토 종료 — 2026-11-13

사용자의 코드 마감 요청에 따라 검토 runId93028565-a41d-401a-8551-e74af9450991을2026-11-13 15:16 KST에 정지했다. 이전 PID를 맹목적으로 사용하지 않고 실행 명령·4173/2251 리스너·전용 런타임 식별자·컨테이너 라벨/마운트를 대조했다. Frontend28184는 헤드리스 프로세스의 정상 창 닫기가 불가능하여 대상 Node만 종료했고 Backend105916은 전용 stop marker로 정상 종료했다. 전용 PostgreSQL/미디어 컨테이너만 docker stop했으며4173/2251/1789/4181에서 더 이상 요청을 처리하지 않음을 확인했다.

DB 컨테이너 overload-workout-review-93028565와 media overload-workout-media-93028565는 정지 상태로 보존한다. named volume overload-workout-review-93028565-data, 기존 V35 덤프/백업 및 공유 read-only GIF 원본은 유지한다. Docker 엔진·공유 서비스·개인/보존 V24 환경은 중단하거나 변경하지 않았다. 삭제/재시드/볼륨 제거는 하지 않았다. 자동 재시드·구형 Stop을 통한 폐기 대신 재개 전 대상·백업·소유권과 사용자 요청을 확인한다.

종료 근거는 PWA Git 제외 .local-backups/workout-api-review 아래 code-stage-shutdown.json에 있으며 인증/DB 비밀값을 문서나 저장소로 옮기지 않는다. 이전 검토 주소는 실행 중 상태를 뜻하지 않는다. 코드 커밋과 이번 문서 동기화에서 테스트·검토 서버를 다시 실행하지 않았다. 당시 검증 수치는 [Frontend 현행 구현](../../../overload-pwa/docs/engineering/frontend.md#87-v09-적용-범위와-구현-상태)에 시점을 구분해 기록했다.

## 관리자 전용 검수 · 2026-12-18

관리자 프론트와 Spring API, 별도 DEMO 비웹 워커, PostgreSQL 18.7 V85를 기존 공통 PWA 검수 환경과 분리한다. 관리자 PC 4180, Spring 15190, DB 15490, 컨테이너 overload-admin-review 및 DB overload_admin_review를 사용한다. 기존 공통 PWA의 4175를 유지한다. 계정·메일·운동 데이터는 격리 합성 픽스처로 검증한다. [실행 안내](../../../overload-admin/README.md) · [검증 기록](../../../overload-admin/docs/verification.md)

2026-12-26에 같은 컨테이너와 볼륨을 V85에서 V87로 전환했다. 전환 전 덤프를 만들었고 회원 3명, 공지 2건, 활동 기록 517건, 표준 운동 136건이 전환 후에도 같았다. 실행기는 검수할 서버 체크아웃을 `-Server`로 받는다. 같은 날 회원 문의용 V88도 이 환경에만 적용했고 기존 건수는 유지됐다.

## WORK 02-F 공통 검수 · 2026-12-22

공통 검수의 PostgreSQL 18.7을 V86에서 V87로 전환했다. 운동 125건·수행 세트 1,387건·루틴 17건·주간 프리셋 3건·로그인 기기 29건·세션 속성 105건과 신원 소유 정보의 전후 지문이 일치했다. [PC](http://127.0.0.1:4175/)와 [LAN HTTPS](https://192.168.0.3:4176/)에서 Spring UP, v0.15.64, Worker `ce6568c62d83c457168cc080`, 정적 파일 40개 해시를 확인했다. v0.15.62에서 최초 전환한 v0.15.63의 Google 가입 종료 상태를 정리한 후 최종 번들을 교체했다. 구 인증 계약 종료로 최소 지원은 v0.15.37에서 v0.15.64로 상향했다. 미전송 운동 및 IndexedDB 초기화는 없다. 실메일·실제 Google·iPhone·운영 전환은 수행하지 않았다.
