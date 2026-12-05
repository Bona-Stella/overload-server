# Overload 표준 운동 카탈로그 인수인계

2026-11-11의 V35 통합 검증과 2026-11-12의 실제 계정 UI 마감을 보존한다. 현행 사용자 화면은 [카탈로그와 ExerciseDB V2 MP4 PoC](../api/standard-exercise-catalog.md)를 사용한다. 아래 단계별 검수는 당시 적용 기록이다.

**2026-11-13 근육 집계 후속 정책:** [ST-24~31·선택 프리셋 계획 분석](../product/Overload_Statistics_and_Tracking_Design_Specification_v1.4.md#4-근육별-세트-집계)이 현행 기준이다. 아래 3단계는 실제 참여 정수·실제 기여(1.0/0.5)·근육 그룹별 실제 중복 제거의 구현 기록이다. 계획 기여, 운동의 검수된 분류를 직접 사용하는 전면/후면·PPL·부위 독립 집계와 선택 프리셋 현재 계획 분석까지 완료한 기록은 아니다. [카탈로그 데이터 경계](../api/standard-exercise-catalog.md#세트-분석용-분류와-근육-매핑--2026-11-13)와 [통계 후속 계약](../api/statistics.md#분류별-독립-집계와-선택-프리셋-계획--2026-11-13)을 구현 단계에서 확인한다. 기존 디로딩 편성·실제 기록·공식 승인 정책은 유지하며 이번 갱신은 문서만 반영했다.

## 단계별 상태

| 단계 | 구현 범위 |
| --- | --- |
| 1 · V32 | 기존 표준 운동에 상세·독립 검수·분할을 추가했다. 안정 UUID의 표준 근육 40개, 순서 있는 복수 PRIMARY와 순서 없는 SECONDARY, 표준 운동과 원본의 다대일 연결을 지원한다. |
| 2 · V33 | 일반 카탈로그와 새 루틴 선택을 분리했다. 표준 유산소 UUID를 기존 유산소 기록 설정 ID와 별개로 유지하며 루틴·세션에 연결한다. |
| 3 | 완료 세트당 PRIMARY 1.0, SECONDARY 0.5로 근육별 기여를 계산한다. 동일 상위 근육군의 실제 세트는 한 번 센다. 과거 통계 조회는 현재 매핑을 사용하고 원본 기록은 보존한다. |
| 4-A | 인증 사용자의 공개 운동 상세 조회와 서버 내부 검수·수정 서비스를 구현했다. 기존 출처에서 대표 GIF 참조를 선택할 수 있다. |
| 4-B · V34 | 원본과 검수 초안을 공개 카탈로그와 분리했다. 원본 1,500건은 일회용 DB에서만 가져왔고 재실행 시 추가 저장과 누락이 각각 0건이었다. 중복·매핑·기록 방식은 검수 후 명시적으로 결정한다. |
| 4-C · V35 | 회원 UUID별 GIF 허용 목록과 로컬 Docker Nginx의 인증·정적 전송 경로를 구현했다. 기본 제공 설정은 꺼져 있다. |

[V32 표준 근육과 출처](../../src/main/resources/db/migration/V32__expand_standard_exercise_catalog.sql) · [V33 유산소](../../src/main/resources/db/migration/V33__link_standard_cardio_exercises.sql) · [V34 검수 대기](../../src/main/resources/db/migration/V34__stage_exercisedb_v1_candidates.sql) · [V35 GIF 열람 권한](../../src/main/resources/db/migration/V35__add_exercise_gif_access.sql)

40개 표준 타겟은 가슴 4, 등 7, 어깨 8, 팔 8, 하체 10, 코어 3이다. 한 운동의 여러 PRIMARY에는 1부터 순서를 지정한다. SECONDARY에는 순서를 지정하지 않으며 같은 운동·근육에 두 역할을 중복 지정하지 않는다. 공개 조건은 활성 상태와 근육·분할 검수 완료다. 분할을 의도적으로 미지정할 수 있다. 기록 미지원 운동도 공개 상세 조회가 가능하며, 신규 선택과 저장된 루틴·세션의 수행 경계는 독립적이다. [카탈로그 계약](../api/standard-exercise-catalog.md) · [통계 계약](../api/statistics.md)

디로딩 v1.7은 운동별 분할과 전체 PRIMARY를 사용하며 중복 없음, 부분 중복, 완전 중복 순으로 후보를 비교한다. 감량, 일일 상한, 일정, 종료, 승인 중량 보호를 유지한다. 분할·매핑을 수정해도 이미 시작한 기간의 확정 계획과 수행 기록은 보존한다. [디로딩 계약](../api/deload-periods.md)

## 확정 운영 정책과 데이터 관리

- 개발자가 코드·내부 서비스·검증된 SQL로 표준 운동, 분류, 연결 및 검수 상태를 관리한다. 관리자 계정·권한 체계·HTTP API·UI는 당분간 범위에서 제외한다.
- 원본 1,500건은 ExerciseDB V1 검수 대기 자료다. 가져오기 미리보기와 일회용 DB 저장 검증은 `exerciseDbIntake`를 사용한다. 원본과 가공 초안을 분리하고, 같은 원본의 재실행은 기존 초안과 연결을 보존한다. 개발자가 검수한 연결만 기존 표준 UUID에 추가하거나 새 표준 운동을 만든다. 새 운동은 두 검수가 미완료다. [원본 가져오기와 내부 검수](../api/standard-exercise-catalog.md#데이터-등록-경계)
- 내부 서비스로 검수할 때는 현재 판본으로 저장하고, 근력 운동을 근육 검수 완료로 바꾸기 전에 활성 PRIMARY와 순서를 확인한다. 승인된 직접 SQL을 사용할 때도 같은 공개·검수·참조 규칙을 적용한다.
- 일반 공개 목록과 상세는 활성 상태 및 두 검수 완료를 요구한다. `SETS_REPS`는 웨이트 선택, `CARDIO`는 활성 기록 설정과 선택 조건을 만족할 때 유산소 선택에 들어간다. `HOLD_DURATION`과 `UNSPECIFIED`는 공개 상태이면 정보 조회가 가능하다. 검수 취소는 신규 선택을 막으며, 저장된 루틴·세션의 참조는 보존한다. 유산소의 표준 운동 UUID와 기존 `activityId`는 역할이 서로 다르므로 모두 유지한다. [공개·선택 계약](../api/standard-exercise-catalog.md#일반-카탈로그와-유산소-선택)
- 영상 권한은 운동 정보 조회와 독립적인 회원 UUID 허용 목록이다. 시연은 기본 비활성이며 정식 배포 범위는 별도 확정 대상이다.

## 실제 DB 적용 상태

공통 4175는 2026-12-02에 V55를 적용했다. V32~V35와 ExerciseDB 원본 가져오기는 당시 일회용 PostgreSQL에서 검증했다. 개인 개발 DB의 마지막 승인 적용 기록은 2026-11-02의 V17이다. 보존 검토 DB의 마지막 직접 확인은 V24다. 개인 개발·보존·운영 DB의 현재 적용 여부는 별도로 확인한다. 실제 적용 전 대상 DB·현재 Flyway 이력·백업과 복원 가능성·승인 범위를 확인한다. 앱 시작 시 대기 migration이 자동 실행될 수 있으며, 기존 표준 운동은 V32 검수 상태를 확인하기 전까지 신규 선택에서 제외될 수 있다. [테스트 환경과 보존 경계](test-environment.md)

<a id="로컬-gif-제공"></a>
<a id="후속-순서와-배포-경계"></a>

## 시연 영상 운영 범위

서버 기본값은 비활성이다. 공통 검수에서 승인된 영상 PoC는 초기화된 기존 데이터의 `start --port 4175 --exercise-demo`로 연다. 실행기는 Backend의 Git 제외 파일 `.env.exercise-demo.local`에서 `OVERLOAD_EXERCISE_DEMO_RAPIDAPI_KEY`를 읽고 테스트 Spring에 활성화와 무료 플랜 확인을 설정한다. 일반 실행에서는 외부 영상 API가 비활성이다. 활성화에는 `ENABLED`, `CONFIRMED_FREE_PLAN`, 서버 전용 `RAPIDAPI_KEY`와 허용 행이 필요하다. `EXERCISE_ID`, `DAILY_LIMIT`(기본 20), `MONTHLY_LIMIT`(기본 200)는 서버 설정이다. 키와 시연 설정 파일은 로컬 비밀 파일에 두고 Git·클라이언트 번들·로그에 포함하지 않는다. 관리 SQL은 승인된 DB와 회원 UUID에만 적용하며 권한 테이블은 V54 이름을 사용한다. [공통 실행기](../../../overload-pwa/scripts/review/COMMON-REVIEW.md) · [권한 부여·회수 SQL](../../deploy/local/exercise-video-access.sql) · [서버 설정](../../src/main/resources/application.yaml)

공개 운동 상세의 사용 방법과 근육 정보는 영상 사용량에 영향을 받지 않는다. 재생 주소를 제공하는 V2 PoC와 V1 원본 검수는 독립적이다. V35의 로컬 GIF/Nginx 설정, 내부 권한 HTTP와 브라우저 전송 테스트는 삭제됐다. 실제 운영의 동영상 권리·요금제·공급자 사용 범위와 HTTPS·캐시 정책은 배포 전에 별도로 확정한다.

## 최종 검증 결과

2026-11-11에 이전 결과를 재사용하지 않고 Backend 단위 446건, 전체 통합 871건과 패키징을 다시 실행했다. 실패와 건너뜀은 각각 0건이었다. PWA lint·프로덕션 빌드·자동 테스트 549건도 통과했다.

- 기존 웨이트·유산소의 선택·저장, 검수 취소 후 기존 참조, 승인 중량·수행 기록, 통계와 봉인된 디로딩 계획을 재검증했다.
- 같은 원본 파일을 V35 일회용 DB에 처음 저장한 결과는 1,500건이었다. 재실행의 추가 저장, 누락, 새 표준 운동과 출처 연결은 모두 0건이었다.
- 실제 Nginx에서 합성 GIF의 응답 바이트와 no-store, 권한 부여·회수, 로그아웃·만료, 비공개·비대표 출처, Backend 장애와 비활성화를 재검증했다. 실제 Chrome은 격리 계정의 SESSION 쿠키로 200을 받았고 쿠키가 없을 때는 401을 받았다.
- 실제 Chrome의 별도 `sync`와 `boundaries` 실행에서 오프라인 재시작, 동일 Snapshot·FINISH 재전송, 무중복 저장, 계정·세션 경계와 이전 편집 기기 차단을 재검증했다. PWA의 근육 기여 1.5세트와 실제 3세트 분리 표시도 실제 응답으로 확인했다.

위 V35 결과와 당시 하이 로우 검토 기록은 이전 전송 구조의 이력이다. 현행 제공의 운영 기준은 [시연 영상 운영 범위](#시연-영상-운영-범위)에 있다.

## 실제 운동 데이터 검토

더미 데이터 대신 실제 운동 데이터로 화면을 확인할 때는 원본31개 기구 참조를 현재 표준30종으로 정규화한 검토 자료를 사용한다(아래 현행 표준화 절). 당시 전용 V35 검토 DB에 계정과 월~토 루틴·활성 일정, 회원별 GIF 권한을 복원했다. 현행 데이터 검수는 공통 4175를 사용한다. 개인 개발·보존·운영 DB에는 적용하지 않는다. 원본 운동 정보와 요일별 적용값은 DB 밖의 JSON에 보관한다. [검토 시작·종료 및 초기화 후 복원](../dev-data/overload-31-catalog/README.md#실제-운동-데이터로-검토)

<a id="다음-작업인-사용자-ui-연결"></a>

## 사용자 UI 연결과 후속 범위

1. 실제 계정의 CATALOG-01·02는 공개 목록과 표준 UUID 상세를 조회하고 SETTING-01에서 진입한다. 상세 화면은 `instructionSteps`, 순서 있는 PRIMARY, SECONDARY와 분할을 표시한다. 조회 가능 여부와 `selectableForRoutine`은 독립적이다. 제조사·부하 방식 선택은 루틴 배치와 세션에 속한다. 사용자는 2026-11-12 이 범위를 직접 확인하고 승인했다. [운동 상세 API](../api/standard-exercise-catalog.md#get-apiv1standard-exercisesexerciseid)
2. 당시 V35 전용 검토 DB에서 머신 하이 로우 한 종목에 원본 `nZZZy9m.gif`를 대표로 지정했다. 4180 프런트엔드의 검토 전용 매핑이 동일 출처의 정규 보호 요청을 4181 루프백 Nginx로 전달했다. Nginx는 같은 격리 DB에 연결된 3840 루프백 Spring 권한 검사기를 사용했고, 원본 파일 한 개를 읽기 전용으로 마운트했다. 기존 3838 Backend는 일반 계정 API를 제공했다. 파일의 비상업적 프로토타입 이용 조건을 확인하고 AscendAPI 출처를 표시했다. [ExerciseDB V1 이용 조건](https://oss.exercisedb.dev/docs) · [종료 기록](test-environment.md#catalog-검토-종료-기록)
3. 현재 시연의 계정 권한·MP4 제공과 제한은 [영상 API](../api/standard-exercise-catalog.md#get-apiv1standard-exercisesdemo-video)를 따른다.
4. Overview의 `cardioByCategory`는 Backend 응답에 있고 현행 PWA 통계 화면은 `cardioByKind`를 사용한다. 이 통계 연결은 카탈로그 마감과 별도다. [프런트엔드 개발 절차](../../../overload-pwa/docs/engineering/frontend.md#181-기본-ui-개발-절차)

## 일반 운동 검수 후 표준화 — 2026-11-13

표준 운동은 운동 종류 자체이며 제조사/장비 모델별 복제 단위가 아니다. 검토 원본31개 기구 참조의 머신 숄더 프레스2개를 표준 UUID f6fc6164-3d3c-863e-83d2-0068d1da9aac 하나로 통합하여 현재 검토 시드는30종(웨이트28·유산소2)이다. 이는 전체 운영 카탈로그의 고정 총수를 뜻하지 않는다. 제조사는 독립 manufacturer이고 routine_weight_placements와 AppliedPlan/완료 수행의 manufacturerId/loadType에 보존한다. 이름/별칭은 표준 검색용이며 제조사를 운동 식별자로 추론하지 않는다.

Arsenal Strength·Hammer Strength와 PLATE·STACK은 같은 표준 운동의 서로 다른 루틴 배치 장비다. 아이소래터럴 등 모델 특성은 이번 사용자 결정으로 제외했고 별도 모델 선택 필드/API를 추가하지 않았다. 공개 설명/별칭에서 중복을 다시 선택 옵션으로 노출하지 않는다. 신규 선택 자격과 과거 수행/UUID 상세 조회는 독립이다.

코드·실행형 시드는 a56103e에 포함됐고 Flyway 이력/DB 스키마는 바꾸지 않았다. 기존 보존 백업을 최신 시드로 자동 덮어쓰지 않는다. 이전31개 적용 보고는 당시 이력이다. 현재 구조는 [카탈로그 API](../api/standard-exercise-catalog.md), [DB 설계](../database/schema.md)를 따른다.
