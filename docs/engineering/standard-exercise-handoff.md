# Overload 표준 운동 카탈로그 인수인계

현행 조회·선택 계약과 ExerciseDB V2 MP4 시연은 [카탈로그 API](../api/standard-exercise-catalog.md)를 따른다. 신규 표준 데이터에는 [PHASE 1-02 작성·적재 규격](#catalog-source-v1)을 적용한다. 2026-11-11의 V35 통합 검증과 2026-11-12의 실제 계정 UI 마감은 당시 적용 기록이다.

근육 집계는 [ST-24~31](../product/Overload_Statistics_and_Tracking_Design_Specification_v1.4.md#4-근육별-세트-집계)과 [현행 통계 계약](../api/statistics.md)을 적용한다. 아래 3단계는 실제 참여 정수와 실제 기여(1.0/0.5), 당시의 근육 그룹별 중복 제거를 다룬 초기 구현 기록이다.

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

V32 도입 당시의 근육 40종은 V45에서 32종으로 정리됐다. 현행 근육 UUID와 권장량은 V45, 공개·신규 선택 조건은 카탈로그 API를 적용한다. [V45 표준 근육](../../src/main/resources/db/migration/V45__rebuild_standard_muscle_catalog.sql) · [카탈로그 계약](../api/standard-exercise-catalog.md)

디로딩 v1.7은 운동별 분할과 전체 PRIMARY를 사용하며 중복 없음, 부분 중복, 완전 중복 순으로 후보를 비교한다. 감량, 일일 상한, 일정, 종료, 승인 중량 보호를 유지한다. 분할·매핑을 수정해도 이미 시작한 기간의 확정 계획과 수행 기록은 보존한다. [디로딩 계약](../api/deload-periods.md)

## 확정 운영 정책과 데이터 관리

- 개발자가 코드·내부 서비스·검증된 SQL로 표준 운동, 분류, 연결 및 검수 상태를 관리한다. 관리자 계정·권한 체계·HTTP API·UI는 당분간 범위에서 제외한다.
- 원본 1,500건은 ExerciseDB V1 검수 대기 자료다. 가져오기 미리보기와 일회용 DB 저장 검증은 `exerciseDbIntake`를 사용한다. 원본과 가공 초안을 분리하고, 같은 원본의 재실행은 기존 초안과 연결을 보존한다. 개발자가 검수한 연결만 기존 표준 UUID에 추가하거나 새 표준 운동을 만든다. 새 운동은 두 검수가 미완료다. [원본 가져오기와 내부 검수](../api/standard-exercise-catalog.md#데이터-등록-경계)
- 내부 서비스로 검수할 때는 현재 판본으로 저장하고, 근력 운동을 근육 검수 완료로 바꾸기 전에 활성 PRIMARY와 순서를 확인한다. 승인된 직접 SQL을 사용할 때도 같은 공개·검수·참조 규칙을 적용한다.
- 일반 공개와 신규 선택에는 카탈로그 API의 기록 방식별 조건을 적용한다. 저장된 루틴·세션의 참조는 각각의 API 계약에 따른다. [공개·선택 계약](../api/standard-exercise-catalog.md#일반-카탈로그와-유산소-선택)
- 영상 권한은 운동 정보 조회와 독립적이며 기존 회원 UUID 허용 행이 PLUS를 나타낸다. TEST UUID가 우선한다. 영상 공급자 설정은 기본 비활성이다.

## 실제 DB 적용 상태

공통 4175의 2026-12-02 V55와 N-05B V62 적용은 각 전환 시점의 기록이다. PHASE 1-01에서 직접 조회한 별도 로컬 검수 DB는 V59였다. 소스의 최신 버전과 대상 DB의 실제 이력은 적용 전 각각 확인한다. [테스트 환경과 적용 이력](test-environment.md#공통-4175)

<a id="catalog-source-v1"></a>

## PHASE 1-02 표준 운동 원본과 적재 규격

서비스용 카탈로그의 분류·제조사 범위·영상 정책은 [제품 결정](../../../overload-pwa/docs/product/Overload_UI_Decision_Log_v0.9.md#phase-1-02-catalog-policy)을 적용한다. 이 절은 작성 형식과 재현 절차의 기준이다. 최초 원본의 검증 결과는 [PHASE 1-03](#catalog-source-phase-1-03), 어시스트 지원 이력은 [PHASE 1-03-B-02](#catalog-source-phase-1-03-b-02), 현행 판본과 해시는 [PHASE 1-03-A](#catalog-source-phase-1-03-a)에 기록한다.

### 파일 위치와 판본

| 대상 | 저장 위치와 기준 |
|---|---|
| 운동 원본 | BACKEND `data/catalog/standard-exercises.json`. 최상위 키는 `format`(`overload-standard-exercises`), `schemaVersion`, `catalogVersion`, `exercises` |
| 제조사 원본 | BACKEND `data/catalog/manufacturers.json`. 최상위 키는 `format`(`overload-manufacturers`), `schemaVersion`, `catalogVersion`, `manufacturers` |
| 근육·기본 유산소 기록 설정 | V45 표준 근육 32종과 V23 유산소 설정 8종의 누적 Flyway 결과. 원본은 기준 UUID를 참조 |
| 루틴과 테스트 데이터 | 루틴은 공식 파일 v1을 사용. 테스트 계정의 일정·이력·시나리오는 별도 자료로 관리하며 동일 목적의 기존 fixture와 원본을 먼저 확인 |

두 파일은 UTF-8 JSON 객체다. 현행 `schemaVersion`은 운동 2, 제조사 1이다. `catalogVersion`은 두 파일이 공유하는 양의 정수이며 현행은 3이다. 내용 변경 시 두 파일에 같은 새 판본을 올리고 한 Git 변경으로 검토한다. 형식 변경 시에만 `schemaVersion`을 올린다. Git 리비전과 파일별 SHA-256으로 입력을 식별한다. 루트와 행에서 중복 키·미지원 필드를 거부하고, 행 배열은 UUID 오름차순으로 저장한다. PRIMARY 배열의 순서는 검수 순서를 보존한다. 실행 환경의 접속 정보·비밀값·계정·세션 및 PC별 절대 경로는 원본에서 제외한다.

운동·제조사 UUID는 최초 작성 시 각각 UUIDv4로 한 번 발급해 Git 원본에 고정한다. 환경 구성 또는 이름·별칭 변경으로 재발급하지 않는다. 운동 또는 브랜드의 의미가 달라지면 신규 UUID를 배정하고 기존 항목의 상태를 명시적으로 관리한다. 기존 개발용 더미 UUID는 신규 원본의 재사용·변환 대상에서 제외한다. 근육과 유산소의 고정 UUID는 [V45](../../src/main/resources/db/migration/V45__rebuild_standard_muscle_catalog.sql)와 [V23](../../src/main/resources/db/migration/V23__routine_tag_and_cardio_catalog.sql)을 사용한다.

### 운동·제조사 행의 작성 규칙

| 운동 필드 | 형식과 작성 조건 |
|---|---|
| `id`, `name` | 필수. 표준 운동 UUID와 비공백 한글 표준명. 이름이나 별칭 일치로 기존 UUID를 병합하지 않는다. |
| `exerciseType`, `recordMethod` | 필수. 유형은 `WEIGHT/CARDIO/STATIC_HOLD/STRETCH/OTHER`, 기록 방식은 `SETS_REPS/CARDIO/HOLD_DURATION/UNSPECIFIED`. 각 동작에 해당하는 코드로 명시한다. |
| `loadSemantics` | 필수 키. SETS_REPS는 RESISTANCE 또는 ASSISTANCE, 다른 기록 방식은 명시적 null. ASSISTANCE의 저장 부하 방식은 STACK으로 제한한다. 같은 UUID의 부하 의미 변경은 충돌로 중단한다. |
| `aliases` | 필수 배열. 영문명·한국어 검색어를 원문으로 작성하고 없으면 빈 배열. 적재 시 서버와 동일한 NFKC → Unicode 공백열 한 칸 → 양끝 공백 제거 → `Locale.ROOT` 소문자 변환으로 `normalized_alias`를 계산한다. 정규화 후 빈 값과 같은 운동 안의 중복을 거부한다. 운동 간 같은 별칭은 허용한다. |
| `primaryMuscleIds`, `secondaryMuscleIds` | 필수 UUID 배열. V45 근육만 참조. 두 배열을 통틀어 같은 근육은 한 번만 등장한다. PRIMARY 배열 위치에 1을 더해 `primary_order`를 입력한다. SECONDARY 순서는 DB에서 NULL이다. 없으면 빈 배열을 사용한다. |
| `pplSplit`, `frontBackSplit`, `reviewedRegionCode` | 선택. 각각 `PUSH/PULL/LEGS`, `FRONT/BACK`, `CHEST/BACK/SHOULDERS/ARMS/LEGS/CORE`. 운동 자체의 검수값을 쓰며 근육의 소속이나 이름으로 추정하지 않는다. 부위를 입력하면 `splitsReviewed=true`가 필요하다. |
| `jointType`, `instructionsKo`, `equipmentDescription` | 선택. 관절은 `COMPOUND/ISOLATION/OTHER`. `OTHER`는 해당 없음, NULL은 미확정. 방법은 간결한 한국어 단계별 문장을 줄바꿈으로 구분하고, 장비 설명은 동작을 이해하는 데 필요한 수준으로 작성한다. |
| `cardioActivityId` | 선택 UUID. `CARDIO` 기록 방식에만 설정하며 V23의 8개 기준 행 또는 V64의 공통 STAIRS 행을 참조한다. 신규 선택할 종목에는 필수다. 공통 설정에 없는 기록 방식은 별도 계약 검토를 거친다. |
| `isActive`, `muscleTargetsReviewed`, `splitsReviewed` | 필수 boolean. 검수자는 미검수 상태를 명시하고 실제 완료 후 해당 값을 true로 설정한다. `SETS_REPS` 근육 검수 완료에는 활성 첫 PRIMARY, 두 검수 완료에는 PPL·전후면·대표 부위도 필요하다. |

선택 필드의 생략과 명시적 JSON null은 모두 DB NULL로 해석한다. 필수 배열은 null을 받지 않으며 텍스트는 공백뿐인 값, NUL, 비정상 Unicode를 거부한다. 운동·제조사 스칼라 필드는 각 테이블의 같은 이름에 대응하며 camelCase는 snake_case로 변환한다. 배열은 `exercise_alias`와 `exercise_muscle` 행으로 펼친다. DB 시각과 정규화 키는 적재 시 생성한다. 제조사·부하 선택, 공급자·시연 매핑과 계정별 영상 접근 상태는 운동 원본 필드에서 제외한다. 공개·신규 선택은 [카탈로그 API](../api/standard-exercise-catalog.md#일반-카탈로그와-유산소-선택)의 판정을 사용한다. 유산소 표준명은 선택할 때 Java UTF-16 길이도 100 이하로 맞추며, 루틴은 표준 UUID·활동 UUID·종류·표준명을 함께 검증한다.

제조사 행의 필수 필드는 `id`(독립 제조사 UUID), `name`(사용자에게 표시할 비공백 브랜드명), `isActive`(boolean)다. 같은 브랜드의 표기 변형은 작성 검수에서 중복을 찾는다. 독립 브랜드는 같은 기업 소속이어도 별도 UUID를 쓴다. 사용자 미지정은 배치의 NULL로 표현한다. 브랜드 수와 모델 목록은 제품 정책에 따른다.

#### 작성 예시

아래 신규 UUID는 형식 설명용이다. 근육과 유산소 참조에는 실제 Flyway 기준 UUID를 사용했다. 어시스트 운동은 WEIGHT/SETS_REPS에 ASSISTANCE를 기록한다. STACK은 이 표준 운동을 사용하는 루틴·세션 조합에 적용된다.

```json
{
  "format": "overload-standard-exercises",
  "schemaVersion": 2,
  "catalogVersion": 3,
  "exercises": [
    {
      "id": "11702618-4855-4e08-9f66-a3b24dbca10e",
      "name": "벤치 프레스",
      "exerciseType": "WEIGHT",
      "recordMethod": "SETS_REPS",
      "loadSemantics": "RESISTANCE",
      "aliases": ["벤치프레스", "바벨 벤치 프레스", "덤벨 벤치 프레스", "플랫 벤치 프레스", "Bench Press", "Barbell Bench Press", "Dumbbell Bench Press", "Flat Bench Press"],
      "primaryMuscleIds": ["d3200000-0000-4000-8000-000000000002"],
      "secondaryMuscleIds": ["d3200000-0000-4000-8000-000000000012", "d3200000-0000-4000-8000-000000000023"],
      "pplSplit": "PUSH",
      "frontBackSplit": "FRONT",
      "reviewedRegionCode": "CHEST",
      "jointType": "COMPOUND",
      "instructionsKo": "벤치에 누워 발을 바닥에 고정한다.\n중량을 가슴 쪽으로 내린 뒤 밀어 올린다.",
      "equipmentDescription": "플랫 벤치, 바벨 또는 덤벨",
      "isActive": true,
      "muscleTargetsReviewed": true,
      "splitsReviewed": true
    },
    {
      "id": "2966a088-5851-4a0a-981d-8f39d8bd7b4c",
      "name": "러닝머신",
      "exerciseType": "CARDIO",
      "recordMethod": "CARDIO",
      "loadSemantics": null,
      "aliases": ["트레드밀", "Treadmill"],
      "primaryMuscleIds": [],
      "secondaryMuscleIds": [],
      "cardioActivityId": "ca000000-0000-4000-8000-000000000001",
      "isActive": true,
      "muscleTargetsReviewed": true,
      "splitsReviewed": true
    }
  ]
}
```

```json
{
  "format": "overload-manufacturers",
  "schemaVersion": 1,
  "catalogVersion": 3,
  "manufacturers": [
    {
      "id": "f264594c-4422-4972-8bec-e44257c0843f",
      "name": "해머 스트렝스",
      "isActive": true
    }
  ]
}
```

### 깨끗한 환경과 재현 절차

1. 후속 실행에서 초기화 대상 호스트·컨테이너·볼륨과 교체 승인을 확인한다. 승인된 기존 개발 데이터의 범위는 더미 운동·제조사·루틴·일정·운동 기록·계정·인증을 포함한다. 기존 DB를 변환하지 않고 **새 빈 전용 DB와 볼륨**으로 교체한다. 잘못된 대상에 적용했을 때 복구할 수 있도록 기존 볼륨의 폐기 또는 임시 보관은 대상 전환과 별도로 확인한다. 합성 시나리오 자동 시드는 끈다. 새 DB에서는 새 브라우저 프로필을 사용하거나 승인된 이전 검수 프로필의 사이트 데이터를 정리한다.
2. 기존 [로컬 PostgreSQL 구성](local-postgresql.md) 또는 격리 검수 환경에서 새 볼륨을 준비하고, 선택한 Git 리비전의 현행 Flyway를 빈 DB에 적용한다. 문서 작성 기준은 V1~V64이며 해당 버전의 성공 이력과 실패 없음, V45 근육 32종·V23 및 V64 기본 활동 9종의 UUID와 코드값을 확인한다. 첫 적재 전 표준 운동·제조사와 계정이 비어 있어야 한다. 기존 migration 파일을 그대로 사용한다.
3. 같은 판본의 두 JSON을 읽어 형식·해시·UUID·부하 의미 조합과 불변성·정규화 별칭·근육/활동 참조·검수 조건을 검증한다. DB 대상·적용 이력·입력 판본·추가/변경/동일 건수와 충돌을 실행 전 확인한다. 한 트랜잭션에서 제조사, 운동, 별칭·근육 매핑 순서로 쓰고 공개/선택 예정 집합과 실제 행이 일치해야 커밋한다. 적재 중에는 다른 카탈로그 쓰기를 배제한다.
4. 같은 판본을 다시 적용할 때는 DB의 관리 필드와 별칭·근육 집합을 정규화해 비교한다. 일치 행은 SQL 갱신과 `updated_at` 변경을 생략한다. 같은 UUID의 내용이 다르면 재실행에서 덮어쓰지 않고 충돌로 보고한다. 새 판본 적용은 이전 Git 원본을 기대 상태로 삼아 기존 DB와 대조한 후 리뷰된 변경만 적용한다. 누락된 행을 자동 삭제하지 않으며 신규 선택에서 내릴 항목은 `isActive: false`로 명시한다. 트랜잭션 실패 시 전부 롤백한다. 적용한 리비전·판본·두 해시·Flyway 버전·행 수를 실행 기록에 남긴다.
5. 새 DB에서 동일 원본을 다시 적용해 무변경을 확인하고 카탈로그 목록·상세·제조사 및 웨이트/유산소 선택을 확인한다. 테스트 계정과 기준 루틴·일정·이력은 이 판본에 맞는 기존 자료를 우선 재사용해 이후에 구성한다. [루틴 파일](../api/routine-management.md#n03a-routine-file) · [테스트 환경](test-environment.md)

기존 30종 SQL의 입력 검증·의존 순서·트랜잭션 구조를 참고한다. 기존 승인 Fixture는 검토 전용 운동·루틴과 실행 환경을 전제로 하므로 공통 JSON 쌍의 범용 적재에 바로 사용할 수 없다. 내부 `CatalogReviewService`는 기존 운동의 검수 편집에, V1 intake는 공급자 원본 후보에 사용한다. PHASE 1-04의 공통 `catalogLoad` 작업은 두 원본을 검증하고, 읽기 전용 계획 확인 뒤 승인한 전용 로컬 DB에 트랜잭션으로 반영한다. 실행·적용 영수증·플랫폼별 재현은 [로컬 PostgreSQL 안내](local-postgresql.md#phase-1-04-카탈로그-전용-개발-db)를 사용한다. 기존 SQL과 검증 코드를 재사용하고 새 서비스·HTTP·관리 테이블은 두지 않는다. 기존 Flyway를 축약하면 빈 DB 부트스트랩은 짧아질 수 있지만 적용 이력·체크섬과 누적 제약의 검증 비용이 생긴다. 통합 여부는 별도 결정이다. [기존 적재 SQL](../dev-data/overload-31-catalog/catalog-plan.sql) · [검수 서비스](../../src/main/java/com/overload/overload_server/catalog/CatalogReviewService.java)

### 대표 영상 매핑

PHASE 1-05에서는 [UUID별 영상 API](../api/standard-exercise-catalog.md#standard-exercise-demo-by-id)를 사용한다. 서버 비공개 설정의 `OVERLOAD_EXERCISE_DEMO_REPRESENTATIVES`는 표준 운동 UUID와 직접 작성한 `운동 검색명|장비명` 조건을 담는 한 줄 JSON 객체다. 키와 값은 중복을 허용하지 않는다. 운동명·PPL·공개 상태는 표준 운동에서 읽는다. 정확히 일치하는 대표 운동이 우선이며 같은 PPL의 대체 영상은 요청 운동과 후보의 두 UUID로 고정한다. PPL 미지정 운동은 정확 일치 매핑이 있을 때에만 제공한다.

3판의 초기 검토 후보는 아래와 같다. UUID는 [카탈로그 원본](../../data/catalog/standard-exercises.json)을 따른다. Basic에서는 ID 보존 권한이 명시된 근거를 확인할 수 없어 검색 결과의 ID를 요청 안에서만 사용한다. 이름이 일치하는 단일 결과의 상세를 조회해 ID·이름·장비를 다시 확인하고 최신 영상 URL을 반환한다. ID 직접 지정은 별도 보존 권한과 동작 일치를 확인한 구성에서만 사용한다. 공급자 ID·응답·미디어를 영구 보존하거나 영상 URL을 캐시하지 않는다. [ExerciseDB 이용 조건](https://exercisedb.notion.site/ExerciseDB-API-Terms-of-Use-226983b728ca8090bf7be79564e4b356) · [AscendAPI 캐싱 규정](https://docs.ascendapi.com/guides/caching)

| PPL | 종목 | 표준 UUID |
|---|---|---|
| PUSH | 체스트 프레스 | `bbff754d-2aa8-4cda-bc72-370f42fbf05c` |
| PUSH | 숄더 프레스 | `67aec46c-41b2-4263-b62b-e511b323fafb` |
| PUSH | 사이드 레터럴 레이즈 | `d43b316b-46ae-47b1-9f4c-14e8815bd5f1` |
| PUSH | 트라이셉스 푸시다운 | `8462428d-497f-4047-8346-86d3059aa768` |
| PULL | 랫풀다운 | `d97ad385-3fc6-454b-ba6b-299cf9e2f424` |
| PULL | 하이 로우 | `bcc72c1a-a2ad-4633-b10d-93ada92b1820` |
| PULL | 시티드 로우 | `39e3301a-2b7d-438c-9a69-c9078169f30e` |
| PULL | 바이셉스 컬 | `1069a497-75e0-48b8-81e5-4b2f553f031e` |
| LEGS | 스쿼트 | `0e3ec9df-85ac-4cef-8827-18d4c78ba3a8` |
| LEGS | 루마니안 데드리프트 | `71fad8ec-9f49-4ced-b94b-2c7029e7bccc` |
| LEGS | 레그 익스텐션 | `88d562c5-2f1a-4857-8741-2f43ff98e600` |
| LEGS | 시티드 레그 컬 | `1388c16b-a341-4765-bd2f-67d28a3702dc` |

기존 공통 검수 PoC의 머신 하이 로우 UUID는 이전 개발 카탈로그용이다. 기존 기본 공급자 ID가 실제 V2에서 벤치 프레스를 반환해 하이 로우의 기본 연결을 제거했다. 정확한 머신 하이 로우 후보를 확인할 때까지 3판의 하이 로우는 PULL 대표 영상과 대체 표시를 사용한다. 기존 고정 대상 API는 명시적으로 검증된 서버 설정이 있을 때 열 수 있다. [개발 환경과 현재 확보 결과](local-postgresql.md#phase-1-05-local-account) · [서버 설정](../../src/main/resources/application.yaml)

<a id="catalog-source-phase-1-03"></a>

## PHASE 1-03 초기 카탈로그 1판 원본

확정 목록대로 가슴 16·등 22·어깨 12·팔 24·하체 36·코어 16·유산소 10종과 제조사 41개를 작성했다. 아래 해시는 `schemaVersion=1`, `catalogVersion=1` 시점의 기록이다. 링크는 저장소의 현행 원본 위치를 가리킨다. 원본 작성과 정적 검증을 완료했으며 DB 적용은 후속이다.

| 원본 | 수량 | SHA-256 |
| --- | ---: | --- |
| [표준 운동](../../data/catalog/standard-exercises.json) | 136 | `b29e4fa896c1b819b95bf4101ea46f1eaf8f4cb5e11b83c3c86b115db9aff819` |
| [제조사](../../data/catalog/manufacturers.json) | 41 | `b5c099946bf1a2abd646352911e44e31b9f7e24c79d5e16054c3cd8de6f2cee0` |

일회성 검사에서 두 파일의 UTF-8 JSON, 확정 목록·부위 수량, UUIDv4 177개와 오름차순, 이름·필드·타입·허용값, 별칭 433개의 정규화와 충돌, V45 근육과 V23 유산소 참조, PRIMARY 순서 및 역할 중복을 확인했다. 기준 근육 32종 중 31종이 쓰였다. 운동별 3줄 설명과 장비, 통합 별칭과 구분이 필요한 종목, 근육 역할·분할을 검토했다. PPL이 여러 방식으로 편성될 수 있는 코어는 반복 동작에 맞춰 하체 거상·데드 버그를 LEGS, 롤아웃을 PULL, 몸통 굴곡·측굴·회전 및 팔로프 프레스를 PUSH 보조로 분류했다. 이 분류는 현행 계획 집계와 대체 판정에 사용하는 카탈로그 값이다.

| 현행 조건을 원본에 대입한 결과 | 수량 | 근거와 예외 |
| --- | ---: | --- |
| 공개 가능 | 134 | 신규 선택 130종과 조회 전용 4종 |
| 신규 선택 가능 | 130 | `SETS_REPS` 122종, `CARDIO` 8종. 팔로프 프레스는 반복 프레스, 데드 버그는 좌우 반복 동작을 기록 |
| 공개 조회 전용 | 4 | 플랭크·사이드 플랭크는 `STATIC_HOLD/HOLD_DURATION`. 계단 오르기·스텝밀은 별도 표준 운동이며 V23에 `STAIRS` 설정 행이 없어 활동 UUID를 비움 |
| 비공개 보류 | 2 | 어시스트 딥스·어시스트 풀업은 분류 검수를 마친 `WEIGHT/SETS_REPS`로 남기고 `isActive=false`로 설정. 보조량이 높을수록 실제 부하는 낮아지므로 양의 중량 증감 권고나 맨몸 추가 부하 계약을 그대로 적용할 수 없음 |

러닝머신 걷기와 마이마운틴은 `WALKING/TREADMILL`의 실내 걷기 설정을 공유하고 기존 경사 입력을 사용한다. 등산은 V23의 `WALKING/OUTDOOR` 등산 설정을 사용하며 경사 입력은 지원하지 않는다. 실내 자전거는 저항 입력을 사용할 수 있고 야외 자전거는 현행 예외를 적용한다. 계단 오르기와 스텝밀의 기록 지원은 기존 `STAIRS` 계약에 맞는 활동 행을 마련할지 후속 판단한다. [유산소 기록 설정](../../src/main/resources/db/migration/V23__routine_tag_and_cardio_catalog.sql) · [신규 유산소 선택](../../src/main/java/com/overload/overload_server/catalog/StandardCardioCatalog.java) · [계획 입력 계약](../api/routine-management.md#수치-계약--이번-사용자-승인으로-확정) · [종료 중량 검토 구현](../../src/main/java/com/overload/overload_server/workoutsession/WorkoutReviewService.java) · [맨몸 추가 부하 계약](../api/bodyweight-additional-load.md)

특화 머신의 궤도와 장비 설명은 제조사 자료를 대조했다. 프론트 풀다운은 독립 레버형, 하이 로우는 위쪽에서 사선으로 당기는 동작, DY 로우는 언더핸드 레버형으로 작성했다. 서큘러 로우·멀티 로우·힙 프레스는 각각 독립 행이다. [Hammer Strength 프론트 풀다운](https://www.lifefitness.com/en-hk/catalog/strength-training/plate-loaded/plate-loaded-iso-lateral-front-lat-pulldown) · [하이 로우](https://www.lifefitness.com/en-us/catalog/strength-training/plate-loaded/plate-loaded-iso-lateral-high-row) · [DY 로우](https://www.lifefitness.com/en-us/catalog/strength-training/plate-loaded/plate-loaded-iso-lateral-d-y-row) · [Panatta 서큘러 로우](https://www.panattasport.com/en/fit-evo/rowing-machine-circular/) · [Arsenal Strength 멀티 로우](https://www.myarsenalstrength.com/strength-equipment/reloaded/upper-body-reloaded/reloaded-multi-row) · [Rogers 힙 프레스](https://rogersathletic.com/products/hip-press/) · [Technogym 풀오버](https://www.technogym.com/en-SG/product/pure-strength-pullover_MG90.html) · [DRAX 마이마운틴](https://drax.co.jp/product/my-mountain/)

제조사 표시명은 확정 목록을 유지했다. 이카리안·매그넘은 각각 Precor·Matrix의 기구 시리즈 표기가 확인된다. 몬스터 스트렝스는 공개 기구 유통 활동을 확인했으나 독립 제조 브랜드의 공식 제품 목록은 확인하지 못했다. 모두 확정 목록에 따라 별도 표시 항목으로 원본에 남겼다. [Precor 이카리안 카탈로그](https://static.precor.com/catalog/Precor-2018-Spec-Tables_US%20Version_Final.pdf#page=51) · [Matrix 매그넘 카탈로그](https://johnsonjapan.com/pdf/2023-2024_Matrix_Catalog_Magnum.pdf#page=1) · [몬스터 스트렝스 공개 채널](https://www.youtube.com/channel/UCCOpcyyBX57zkdMC8hmZ95w) · [기구 유통 영상](https://www.youtube.com/watch?v=xbI0aC2Zgd0)

<a id="catalog-source-phase-1-03-b-02"></a>

## PHASE 1-03-B-02 어시스트 지원과 카탈로그 2판

어시스트 풀업과 어시스트 딥스에 ASSISTANCE를 지정하고 기존 UUID로 활성화했다. 일반 SETS_REPS는 RESISTANCE, 다른 기록 방식은 NULL이다. 이름·별칭·설명·근육·유산소 참조와 제조사 41개는 1판과 동일하다. 원본의 활성·검수·참조 상태를 현행 선택 조건과 대조한 결과 신규 선택 132종, 공개 조회 전용 4종, 비공개 보류 0종이다. 플랭크·사이드 플랭크·계단 오르기·스텝밀은 조회 전용이다.

| 원본 | 스키마 / 카탈로그 판본 | 수량 | 파일 SHA-256 |
| --- | --- | ---: | --- |
| [표준 운동](../../data/catalog/standard-exercises.json) | 2 / 2 | 136 | `6e71bdc618f14f2080eeaced2daae925d9afb43e479fbae6fb775403d538e1d9` |
| [제조사](../../data/catalog/manufacturers.json) | 1 / 2 | 41 | `7b476ae28e4931fdd0e3d9e8d636c458abaa35a732500a8b61da9dc3faaf685d` |

격리 PostgreSQL에서 V63과 카탈로그 검수, 루틴 JSON v1 왕복, 세션 STACK 검증·권고 봉인·정정·기기 인계, 단독 및 혼합 통계를 확인했다. PWA는 타입 검사·빌드와 집중 테스트 276건을 통과했다. 격리 Chromium은 공통 부하 방식 드롭다운과 카탈로그가 없는 로컬 IndexedDB의 복원을 검증했다. 실제 개발·공통 검수·운영 DB에 대한 V63 적용과 카탈로그 적재는 수행 전이다. [V63](../../src/main/resources/db/migration/V63__add_exercise_load_semantics.sql) · [제품 결정](../../../overload-pwa/docs/product/Overload_UI_Decision_Log_v0.9.md#assisted-weight-policy)

<a id="catalog-source-phase-1-03-a"></a>

## PHASE 1-03-A 계단 기록 설정과 카탈로그 3판

V64의 단일 WALKING/STAIRS 활동 `ca000000-0000-4000-8000-000000000009`를 계단 오르기와 스텝밀이 공유한다. 표준 UUID, 기존 운동 내용과 제조사 41개 목록을 유지했다. 제조사 원본은 공통 카탈로그 판본만 올렸다. 최신 원본 기준 전체 136종, 신규 선택 134종, 공개 조회 전용 2종, 비공개 보류 0종이다. 플랭크와 사이드 플랭크는 공개 조회 전용이다. [V64](../../src/main/resources/db/migration/V64__add_stairs_cardio_activity.sql)

| 원본 | 스키마 / 카탈로그 판본 | SHA-256 |
| --- | --- | --- |
| [표준 운동](../../data/catalog/standard-exercises.json) | 2 / 3 | `ca89d38c82de275c51da01e8daf6de0d8a82612ffb8ae150ff956454c5ae63f6` |
| [제조사](../../data/catalog/manufacturers.json) | 1 / 3 | `1040644be1b13bbd12a0d5a69d6921b79371153ca2e4a654e9c53b5acdf2bab8` |

일반 카탈로그와 유산소 선택에는 같은 기록 방식이 쓰인다. 표준 UUID와 이름은 루틴·세션에 개별 저장되며 실제 시간과 선택 평균 심박수를 기존 계약으로 처리한다. 격리 PostgreSQL에서 V64, 두 원본의 선택·상세, 루틴 생성·수정, 세션 시작·완료·정정과 시간 통계를 검증했다. PWA 집중 테스트 177건은 격리 Chromium의 두 운동 아이콘·목표·완료 표시를 포함해 통과했다. 타입 검사와 프로덕션 빌드도 통과했다. 범용 워크스페이스 브라우저 테스트는 초기 화면 대기에서 종료됐다. PHASE 1-03-A 완료 당시 카탈로그 3판과 V64는 실제 DB 적용 전이었다. Windows 개인 개발 DB의 PHASE 1-04 적용 결과는 [로컬 PostgreSQL 안내](local-postgresql.md#phase-1-04-카탈로그-전용-개발-db)에 기록한다. [STAIRS 제품 결정](../../../overload-pwa/docs/product/Overload_UI_Decision_Log_v0.9.md#stairs-cardio-choice) · [원본 아이콘 규격](../../../overload-pwa/docs/product/assets/exercise-icons/README.md)

<a id="로컬-gif-제공"></a>
<a id="후속-순서와-배포-경계"></a>

## 시연 영상 운영 범위

서버 기본값은 비활성이다. 현행 영상 API는 PLUS 계정만 허용하며 TEST는 예약 계정 전용 디로딩 검수 등급이다. [등급 지정·회수](../api/standard-exercise-catalog.md#plus-수동-지정-및-해제) 과거 공통 검수 PoC 실행기 `start --port 4175 --exercise-demo`는 Backend의 Git 제외 파일 `.env.exercise-demo.local`에서 `OVERLOAD_EXERCISE_DEMO_RAPIDAPI_KEY`를 읽었다. 현재 고정 하이 로우 기본 ID가 제거되어 이 실행기의 키 설정만으로는 영상이 열리지 않는다. 전용 개발 DB는 [PHASE 1-05 설정](local-postgresql.md#phase-1-05-local-account)을 사용한다. 활성화에는 `ENABLED`, `CONFIRMED_FREE_PLAN`, 서버 전용 `RAPIDAPI_KEY`, 허용 행과 승인 매핑이 필요하다. `DAILY_LIMIT`(기본 20)과 `MONTHLY_LIMIT`(기본 200)는 서버 설정이다. 키와 시연 설정 파일은 로컬 비밀 파일에 두고 Git·클라이언트 번들·로그에 포함하지 않는다. 관리 SQL은 승인된 DB와 회원 UUID에만 적용하며 권한 테이블은 V54 이름을 사용한다. [공통 실행기](../../../overload-pwa/scripts/review/COMMON-REVIEW.md) · [권한 부여·회수 SQL](../../deploy/local/exercise-video-access.sql) · [서버 설정](../../src/main/resources/application.yaml)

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

## PHASE 1-07 제조사 구분 · 카탈로그 4판

제조사 원본 스키마 2의 `originRegion`은 제조사 또는 기존 카탈로그 항목이 가리키는 장비 브랜드의 귀속을 나타낸다. 대한민국을 기준으로 분류했다. OEM 공장 위치와 이후 인수 기업의 국적은 분류 근거에서 제외한다. 기존 제조사 이름·UUID 41개를 유지한다. 이카리안과 매그넘은 기존 장비 시리즈/브랜드 항목으로 유지한다. [Precor의 이카리안 이력](https://www.precor.com/en-US/about-us) · [Magnum의 인수 전 근거](https://images.jhtassets.com/c60c524541768c42779e4028961ecedb729ce072/#page=1)

| 구분 | 제조사 | 근거 |
| --- | --- | --- |
| 국내 9 | 개선스포츠, 스트렝스라이프, 렉스코, 블랙벳, 이고진, MG 스포츠, 디랙스, IKK 스포츠, 뉴텍 | [개선스포츠](https://kaesunsports.co.kr/product/list.html?cate_no=110) · [스트렝스라이프 기구 사업](https://www.imaeil.com/page/view/2024072309281274053) · [렉스코](https://capa.ai/factory/20925/%28%EC%A3%BC%29%EB%A0%89%EC%8A%A4%EC%BD%94) · [블랙벳](https://blackbatsports.com/) · [이고진 자료](https://egojin.com/egojin_catalog_2021.pdf#page=3) · [MG스포츠](https://mgsports.co.kr/) · [디랙스 지정업체 자료](https://www.sports.or.kr/sports/cmmn/file/fileDown.do?atchFileId=0735cf5d5aa645319bd7f7b9b6af9a77&fileSn=3&menuNo=200023#page=1) · [IKK](https://ikksports.com/shopinfo/company.html) · [뉴텍](https://newtechworldwide.com/ko) |
| 해외 30 | 너틸러스, DHZ, 매트릭스, 짐레코, 아틀란티스, 파라마운트, 프라임 피트니스, 바디솔리드, 테크노짐, 플렉스, 왓슨, 라이프 피트니스, 짐80, 부티빌더, 스타트랙, 레전드 피트니스, 아스날 스트렝스, 해머 스트렝스, 엘리코, 프리코, 프리모션, 싸이벡스, 파나타, 호이스트, 로그 피트니스, 바디마스터, 임펄스, 이카리안, 매그넘, 로저스 | [Life Fitness 브랜드](https://www.lifefitness.com/en-us/brands) · [Matrix의 JHT 이력](https://www.johnsonhealthtech.com/my/eng/about-us/our-story) · [Gymleco](https://gymleco.com/sv) · [Atlantis](https://atlantisstrength.com/contact) · [Paramount](https://sgbonline.com/true-fitness-acquires-paramount-fitness/) · [플렉스와 스타트랙](https://www.leisuremanagement.co.uk/detail.cfm?codeID=9662&pagetype=detail&subject=news) · [PRIME](https://www.primefitnessusa.com/pages/about-us) · [Body-Solid](https://bodysolid.com/about) · [왓슨](https://watsongym.co.uk/world-of-watson/careers/) · [파나타](https://panattasport.com/en/company) · [부티빌더](https://bootybuilder.com/history-of-the-hip-thrust-machine/) · [Body Masters](https://www.govcb.com/government-vendors/profile-PRE00000000001474242-body-masters-sports-Rayne-LA.htm) · [로저스](https://store.rogersathletic.com/pendulum/) |
| 미확정 2 | 메덱스, 몬스터 스트렝스 | 메덱스는 동명 표기와 기존 장비 항목의 관계를 확인할 직접 근거가 부족하다. 몬스터 스트렝스는 국내 유통 활동과 사업장을 확인했으며 기존 등록 항목의 독립 장비 브랜드 출처는 확인이 필요하다. [MEDEX 상하지 운동기구](https://medicsports.co.kr/type6/index/index.htm) · [몬스터 스트렝스 공식 판매 페이지](https://monsterstrength.shop/) |

미확정은 원본과 API에서 `null`이며 UI의 전체 필터에서 표시한다. V66에서 분류 컬럼을 추가하고 적재 도구로 3판 영수증과 이전 바이너리 해시를 대조한 뒤 4판의 분류만 갱신한다. 운동 원본은 공통 판본 번호가 바뀌며 운동 레코드는 그대로다. 이전 제조사 스키마 1은 3판 영수증과 비교하는 데 사용된다.

### PHASE 1-07 1차 UI 검수 · 카탈로그 5판

제조사 원본 스키마 3에 필수 nullable 키 `englishName`을 추가했다. 공식 사이트, 과거 제품 카탈로그 및 업계 자료에서 확인된 브랜드·시리즈 영문 표기 39개를 적용한다. 메덱스와 몬스터 스트렝스는 등록된 장비 항목과 공식 영문 표기의 연결이 확정되지 않아 `null`을 유지한다. V67의 스키마에 반영하고 4판 영수증과 동일한 원본을 `--prior`로 사용해 영문명만 갱신한다. 41개 기존 제조사 UUID·한글명·국내외 분류와 운동 136개를 보존한다. 제조사 선택과 저장 계약은 동일하다.

- 브랜드 표기 근거. [Nautilus](https://www.nautilus.com/pages/about-us) · [Life Fitness·Hammer Strength·Cybex](https://www.lifefitness.com/en-us/brands) · [Matrix Fitness](https://www.matrixfitness.com/) · [테크노짐](https://www.technogym.com/en-INT/category/all-exercise-equipment/) · [Gymleco](https://gymleco.com/sv) · [Atlantis Strength](https://atlantisstrength.com/) · [DHZ Fitness](https://dhz-gigafactory.com/en/pages/dhz-gerateserien) · [PRIME Fitness](https://www.primefitnessusa.com/pages/about-us) · [Watson Gym Equipment](https://watsongym.co.uk/) · [Legend Fitness](https://www.legendfitness.com/) · [Arsenal Strength](https://www.myarsenalstrength.com/who-we-are) · [Panatta](https://panattasport.com/en/company) · [HOIST Fitness](https://www.hoistfitness.com/) · [Rogue Fitness](https://www.roguefitness.com/about-us) · [Rogers Athletic](https://rogersathletic.com/catalogs/)
- 국내 브랜드 및 이전 시리즈 근거. [개선스포츠](https://sexyzoo.ai/portfolio/kaesun-sports/) · [LEXCO](https://lexco.co.jp/) · [BLACK BAT](https://blackbatsports.com/) · [IKKSPORTS](https://ikksports.com/shopinfo/company.html) · [EGOJIN](https://egojin.co.kr/) · [MG SPORTS](https://mgsports.co.kr/) · [Newtech Wellness](https://newtechworldwide.com/ko) · [스타트랙·플렉스](https://www.leisuremanagement.co.uk/detail.cfm?codeID=9662&pagetype=detail&subject=news) · [Precor·이카리안](https://www.precor.com/en-US/about-us) · [매그넘](https://johnsonjapan.com/pdf/2023-2024_Matrix_Catalog_Magnum.pdf#page=1) · [Body Masters](https://www.gympart.com/TSB/Partdocs/BP16-1300%234~Cable%20and%20Belt%20Warning%20Document.pdf#page=1)

### PHASE 1-07 추가 검수 · 카탈로그 6판

5판에서 누락된 두 영문 표기를 보완했다. 메덱스의 장비 브랜드 표기는 공식 제조사 사이트와 국내 장비 자료의 **MedX**를 적용한다. 몬스터 스트렝스는 공식 판매 사이트와 연계 채널의 영문 표기에 따라 **Monster Strength**를 적용한다. 국내·해외 분류는 별도 검수 근거를 사용하며 두 행의 `originRegion`은 `null`로 유지한다. 제조사 원본 스키마 3과 저장 스키마 V67을 재사용한다. 기존 39개 영문 표기와 전체 제조사 UUID·한글명, 표준 운동 136개의 내용을 보존한다. [MedX 공식 제조사](https://www.medx.rehab/) · [국내 MedX 장비 사용 자료](https://health.chosun.com/site/data/html_dir/2018/07/19/2018071900832.html) · [몬스터 스트렝스 공식 판매 사이트](https://monsterstrength.shop/) · [Monster Strength 공식 채널](https://www.youtube.com/channel/UCCOpcyyBX57zkdMC8hmZ95w)

### PHASE 1-09-A 기준 루틴의 카탈로그 참조

기준 루틴은 카탈로그 6판의 표준 운동 및 제조사 UUID를 참조한다. [루틴 JSON v1](../../data/fixtures/baseline/overload-routines.json)은 실제 사용자 6개와 `TEST-01`~`TEST-06`을 순서대로 담는다. [운동 매핑](../../data/fixtures/baseline/exercise-mapping.json)은 실제 사용자 배치의 원문·표준명·UUID·제조사·부하 방식을 담는다. [기준 설정](../../data/fixtures/baseline/settings.json)은 프리셋의 요일과 루틴명, 제조사 6개를 담는다. 새 계정에 적용할 때 해당 계정에 생성된 루틴 UUID와 설정 버전을 공식 조회로 확인한다.

[기준 이력 설정](../../data/fixtures/baseline/training-history.json)은 원본 1판, 기준 날짜·시간대, 91일 범위와 28일 재배치를 정의한다. 이력 생성기는 위 세 원본의 UUID, 신규 선택 가능 상태, 부하 방식과 유산소 목표를 카탈로그 6판 및 루틴 계약으로 검증한다.

1판의 검증 표본은 사용자 루틴 6개(운동 배치 34개·주간 계획 100세트), 추가 테스트 루틴 6개, 실제 수행 85건·완료 세트 1,225개·승인 사건 152건이다. 일반 웨이트와 어시스트, 맨몸, 실내·야외 유산소, 복합 운동, 정상·부분·미달 판정 및 증가·유지·감소 이력을 포함한다. 이 수치는 기준 판본의 검증 결과다. 순환 후 결과나 실제 계정의 누적 수치는 대상 날짜와 적용 상태에서 확인한다. [격리 재생](local-postgresql.md#phase-1-09-b-기준-운동-이력-생성-및-격리-적용) · [내부 적용](local-postgresql.md#phase-1-09-b-02-내부-계정-기준-이력-적용) · [공개 복원](local-postgresql.md#phase-1-09-c-공개-체험-계정)

- D.Y. Row, Multi Row, Circular Row 및 Rogers Hip Press는 카탈로그의 전용 항목을 사용한다. Panatta의 컨버전트 랫풀다운은 카탈로그 별칭에 따라 랫풀다운으로, Hammer Strength MTS 전면 풀다운은 독립 레버의 프론트 풀다운으로 연결한다. [Hammer Strength D.Y. Row](https://www.youtube.com/watch?v=27AgbqjwmOs) · [MTS Front Pulldown](https://shop.lifefitness.com/products/hammer-strength-mts-iso-lateral-front-pulldown-outlet) · [Arsenal Strength 장비 목록](https://www.myarsenalstrength.com/product-listing-1-3) · [Panatta Fit Evo 카탈로그](https://www.panattasport.com/en/catalog/page/9/) · [Rogers Hip Press](https://rogersathletic.com/products/hip-press/)
- Panatta Super Vertical Chest Press는 체스트 프레스, Dips Press는 딥스 프레스, Technogym Pullover는 머신 풀오버다. 뉴텍 M-Torture Incline Press와 두 브랜드의 전용 숄더 프레스는 머신 동작에 해당하는 국내 카탈로그 이름을 사용한다. [Panatta 카탈로그](https://panattasport.com/download/panatta-general-catalogue.pdf#page=31) · [Technogym Pullover](https://www.technogym.com/en-INT/product/pure-strength-pullover_MG90.html) · [Newtech 장비](https://newtechworldwide.com/ko)
- Arsenal Incline Fly, Smith Romanian Deadlift, 뉴텍 플레이트 Overhead Extension은 운동 동작 기준으로 각각 인클라인 플라이, 루마니안 데드리프트, 트라이셉스 오버헤드 익스텐션을 사용한다. 카탈로그 설명의 예시 장비는 각각 덤벨, 바벨·덤벨, 덤벨·바벨이고 이 장비 변형에 대응하는 더 구체적인 표준 UUID는 없다. 배치의 PLATE와 실제 제조사를 그대로 보존한다. 스미스 머신 데드리프트의 시작 동작과 일반 머신 삼두 익스텐션의 팔 위치는 원본 동작과 다르다. [Arsenal Incline Fly](https://theshop.myarsenalstrength.com/products/arsenal-strength-reloaded-incline-fly) · [Newtech Overhead Extension](https://newtechworldwide.com/ko/products/over-head-extension)
- 사용자가 확인한 뉴텍 100kg 카프 레이즈는 어깨 패드형 머신 스탠딩 카프 레이즈다. 화요일 20kg STACK 레터럴 레이즈는 머신 레터럴 레이즈로, 금요일 6kg DUMBBELL은 사이드 레터럴 레이즈로 매핑한다. 금요일의 뉴텍 제조사 표기도 원본대로 유지한다. 목요일 Rear Delt Fly는 머신 후면 플라이 동작인 리버스 펙덱 플라이로 기록하며 원본의 STACK을 유지한다. [Newtech Standing Lateral Raise](https://newtechworldwide.com/ko/products/standing-lateral-raise)
