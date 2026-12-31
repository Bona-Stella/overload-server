# Overload 표준 운동 카탈로그 인수인계

표준 운동과 제조사 원본을 고치고 적재하는 방법, 분류의 근거, 시연 영상 운영 범위를 적습니다. 조회와 선택 규칙은 [카탈로그 API](../api/standard-exercise-catalog.md), 근육 집계는 [통계 계약](../api/statistics.md)을 따릅니다.

## 현재 카탈로그

<a id="catalog-source-phase-1-03"></a>
<a id="catalog-source-phase-1-03-a"></a>

원본은 [표준 운동](../../data/catalog/standard-exercises.json)과 [제조사](../../data/catalog/manufacturers.json) 두 파일이며 현재 6판입니다. 이전 판본은 Git 이력에서 확인합니다.

| 항목 | 수량 |
|---|---:|
| 표준 운동 | 136 (가슴 16, 등 22, 어깨 12, 팔 24, 하체 36, 코어 16, 유산소 10) |
| 새로 선택 가능 | 134 (웨이트 124, 유산소 10) |
| 공개 조회 전용 | 2 (플랭크, 사이드 플랭크) |
| 제조사 | 41 |

- 어시스트 풀업과 어시스트 딥스의 부하 의미는 `ASSISTANCE`입니다. 보조 중량은 낮아질수록 어려워지며 총중량에서 제외합니다. 나머지 세트·반복 운동은 `RESISTANCE`입니다.
- 계단 오르기와 스텝밀은 V64의 활동 `ca000000-0000-4000-8000-000000000009` 하나를 함께 사용합니다. 러닝머신 걷기와 마이마운틴은 실내 걷기 설정을 함께 사용하고 경사를 입력합니다. 등산은 경사 입력을 지원하지 않습니다.
- 머신 하이 로우는 정확한 시연 후보가 없어 같은 PULL의 대체 영상을 보여 줍니다.

## 확정 운영 정책과 데이터 관리

- 표준 운동, 분류, 연결, 검수 상태는 개발자가 코드, 내부 서비스, 검증된 SQL로 관리합니다. 관리자 화면에는 카탈로그 편집이 없습니다.
- ExerciseDB V1 원본 1,500건은 검수 대기 자료이며 `exerciseDbIntake`로 미리 봅니다. 개발자가 검수한 연결만 표준 운동에 추가합니다. [원본 가져오기와 내부 검수](../api/standard-exercise-catalog.md)
- 근력 운동을 근육 검수 완료로 바꾸기 전에 활성 PRIMARY와 순서를 확인합니다.
- 표준 운동은 운동 종류 자체입니다. 제조사나 장비 모델마다 복제하지 않습니다. 제조사와 부하 방식은 루틴 배치와 수행 기록이 가집니다.
- 분류나 매핑을 고쳐도 이미 시작한 디로딩 계획과 수행 기록은 보존합니다.
- 적용 전에 대상 DB의 실제 Flyway 이력과 설치된 판본을 확인합니다.

<a id="catalog-source-v1"></a>

## 표준 운동 원본과 적재 규격

분류, 제조사 범위, 영상 정책은 [제품 결정](../../../overload-pwa/docs/product/Overload_UI_Decision_Log_v0.9.md#phase-1-02-catalog-policy)을 적용합니다. 이 절은 작성 형식과 적재 절차의 기준입니다.

### 파일 위치와 판본

| 대상 | 저장 위치와 기준 |
|---|---|
| 운동 원본 | BACKEND `data/catalog/standard-exercises.json`. 최상위 키는 `format`(`overload-standard-exercises`), `schemaVersion`, `catalogVersion`, `exercises` |
| 제조사 원본 | BACKEND `data/catalog/manufacturers.json`. 최상위 키는 `format`(`overload-manufacturers`), `schemaVersion`, `catalogVersion`, `manufacturers` |
| 근육·기본 유산소 기록 설정 | V45 표준 근육 32종과 V23·V64 유산소 설정 9종의 누적 Flyway 결과. 원본은 기준 UUID를 참조 |
| 루틴과 테스트 데이터 | 루틴은 공식 파일 v1을 사용. 테스트 계정의 일정·이력·시나리오는 별도 자료로 관리하며 동일 목적의 기존 fixture와 원본을 먼저 확인 |

두 파일은 UTF-8 JSON 객체다. 현행 `schemaVersion`은 운동 2, 제조사 3이다. `catalogVersion`은 두 파일이 공유하는 양의 정수이며 현행은 6이다. 내용 변경 시 두 파일에 같은 새 판본을 올리고 한 Git 변경으로 검토한다. 형식 변경 시에만 `schemaVersion`을 올린다. Git 리비전과 파일별 SHA-256으로 입력을 식별한다. 루트와 행에서 중복 키·미지원 필드를 거부하고, 행 배열은 UUID 오름차순으로 저장한다. PRIMARY 배열의 순서는 검수 순서를 보존한다. 실행 환경의 접속 정보·비밀값·계정·세션 및 PC별 절대 경로는 원본에서 제외한다.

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
2. 기존 [로컬 PostgreSQL 구성](local-postgresql.md) 또는 격리 검수 환경에서 새 볼륨을 준비하고, 선택한 Git 리비전의 현행 Flyway를 빈 DB에 적용한다. 해당 버전의 성공 이력과 실패 없음, V45 근육 32종·V23 및 V64 기본 활동 9종의 UUID와 코드값을 확인한다. 첫 적재 전 표준 운동·제조사와 계정이 비어 있어야 한다. 기존 migration 파일을 그대로 사용한다.
3. 같은 판본의 두 JSON을 읽어 형식·해시·UUID·부하 의미 조합과 불변성·정규화 별칭·근육/활동 참조·검수 조건을 검증한다. DB 대상·적용 이력·입력 판본·추가/변경/동일 건수와 충돌을 실행 전 확인한다. 한 트랜잭션에서 제조사, 운동, 별칭·근육 매핑 순서로 쓰고 공개/선택 예정 집합과 실제 행이 일치해야 커밋한다. 적재 중에는 다른 카탈로그 쓰기를 배제한다.
4. 같은 판본을 다시 적용할 때는 DB의 관리 필드와 별칭·근육 집합을 정규화해 비교한다. 일치 행은 SQL 갱신과 `updated_at` 변경을 생략한다. 같은 UUID의 내용이 다르면 재실행에서 덮어쓰지 않고 충돌로 보고한다. 새 판본 적용은 이전 Git 원본을 기대 상태로 삼아 기존 DB와 대조한 후 리뷰된 변경만 적용한다. 누락된 행을 자동 삭제하지 않으며 신규 선택에서 내릴 항목은 `isActive: false`로 명시한다. 트랜잭션 실패 시 전부 롤백한다. 적용한 리비전·판본·두 해시·Flyway 버전·행 수를 실행 기록에 남긴다.
5. 새 DB에서 동일 원본을 다시 적용해 무변경을 확인하고 카탈로그 목록·상세·제조사 및 웨이트/유산소 선택을 확인한다. 테스트 계정과 기준 루틴·일정·이력은 이 판본에 맞는 기존 자료를 우선 재사용해 이후에 구성한다. [루틴 파일](../api/routine-management.md#n03a-routine-file) · [테스트 환경](test-environment.md)

적재는 `catalogLoad` 작업이 맡는다. 두 원본을 검증하고, 읽기 전용 계획을 확인한 뒤 승인한 전용 로컬 DB에 한 트랜잭션으로 반영한다. 내부 `CatalogReviewService`는 기존 운동의 검수 편집에 쓴다. 새 HTTP 경로나 관리 테이블은 두지 않는다. [실행과 적용 영수증](local-postgresql.md#phase-1-04-카탈로그-전용-개발-db) · [검수 서비스](../../src/main/java/com/overload/overload_server/catalog/CatalogReviewService.java)

### 대표 영상 매핑

[UUID별 영상 API](../api/standard-exercise-catalog.md#standard-exercise-demo-by-id)를 사용한다. 서버 비공개 설정의 `OVERLOAD_EXERCISE_DEMO_REPRESENTATIVES`는 표준 운동 UUID와 직접 작성한 `운동 검색명|장비명` 조건을 담는 한 줄 JSON 객체다. 키와 값은 중복을 허용하지 않는다. 운동명·PPL·공개 상태는 표준 운동에서 읽는다. 정확히 일치하는 대표 운동이 우선이며 같은 PPL의 대체 영상은 요청 운동과 후보의 두 UUID로 고정한다. PPL 미지정 운동은 정확 일치 매핑이 있을 때에만 제공한다.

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

<a id="로컬-gif-제공"></a>

## 시연 영상 운영 범위

서버 기본값은 꺼짐입니다. 영상 API는 PLUS 계정만 사용할 수 있고, 예약 계정(TEST)은 사용할 수 없습니다. [등급 지정과 회수](../api/standard-exercise-catalog.md#plus-수동-지정-및-해제) · [전용 환경 설정](local-postgresql.md#phase-1-05-local-account)

사용 방법과 근육 정보는 영상 사용량과 관계없이 보입니다. 2차 테스트 배포에서는 최고 관리자가 지정한 PLUS 계정에 시험용으로 제공합니다. [제품 결정](../../../overload-pwa/docs/product/Overload_UI_Decision_Log_v0.9.md#release2-closing-decision) · [배포 선행 조건](../../deploy/production/CI-HANDOFF.md#demo-video) 정식 출시에서 쓸 영상 권리와 요금제는 그때 따로 정합니다.

## 제조사 구분과 근거

제조사 원본 스키마 2의 `originRegion`은 제조사 또는 기존 카탈로그 항목이 가리키는 장비 브랜드의 귀속을 나타낸다. 대한민국을 기준으로 분류했다. OEM 공장 위치와 이후 인수 기업의 국적은 분류 근거에서 제외한다. 기존 제조사 이름·UUID 41개를 유지한다. 이카리안과 매그넘은 기존 장비 시리즈/브랜드 항목으로 유지한다. [Precor의 이카리안 이력](https://www.precor.com/en-US/about-us) · [Magnum의 인수 전 근거](https://images.jhtassets.com/c60c524541768c42779e4028961ecedb729ce072/#page=1)

| 구분 | 제조사 | 근거 |
| --- | --- | --- |
| 국내 9 | 개선스포츠, 스트렝스라이프, 렉스코, 블랙벳, 이고진, MG 스포츠, 디랙스, IKK 스포츠, 뉴텍 | [개선스포츠](https://kaesunsports.co.kr/product/list.html?cate_no=110) · [스트렝스라이프 기구 사업](https://www.imaeil.com/page/view/2024072309281274053) · [렉스코](https://capa.ai/factory/20925/%28%EC%A3%BC%29%EB%A0%89%EC%8A%A4%EC%BD%94) · [블랙벳](https://blackbatsports.com/) · [이고진 자료](https://egojin.com/egojin_catalog_2021.pdf#page=3) · [MG스포츠](https://mgsports.co.kr/) · [디랙스 지정업체 자료](https://www.sports.or.kr/sports/cmmn/file/fileDown.do?atchFileId=0735cf5d5aa645319bd7f7b9b6af9a77&fileSn=3&menuNo=200023#page=1) · [IKK](https://ikksports.com/shopinfo/company.html) · [뉴텍](https://newtechworldwide.com/ko) |
| 해외 30 | 너틸러스, DHZ, 매트릭스, 짐레코, 아틀란티스, 파라마운트, 프라임 피트니스, 바디솔리드, 테크노짐, 플렉스, 왓슨, 라이프 피트니스, 짐80, 부티빌더, 스타트랙, 레전드 피트니스, 아스날 스트렝스, 해머 스트렝스, 엘리코, 프리코, 프리모션, 싸이벡스, 파나타, 호이스트, 로그 피트니스, 바디마스터, 임펄스, 이카리안, 매그넘, 로저스 | [Life Fitness 브랜드](https://www.lifefitness.com/en-us/brands) · [Matrix의 JHT 이력](https://www.johnsonhealthtech.com/my/eng/about-us/our-story) · [Gymleco](https://gymleco.com/sv) · [Atlantis](https://atlantisstrength.com/contact) · [Paramount](https://sgbonline.com/true-fitness-acquires-paramount-fitness/) · [플렉스와 스타트랙](https://www.leisuremanagement.co.uk/detail.cfm?codeID=9662&pagetype=detail&subject=news) · [PRIME](https://www.primefitnessusa.com/pages/about-us) · [Body-Solid](https://bodysolid.com/about) · [왓슨](https://watsongym.co.uk/world-of-watson/careers/) · [파나타](https://panattasport.com/en/company) · [부티빌더](https://bootybuilder.com/history-of-the-hip-thrust-machine/) · [Body Masters](https://www.govcb.com/government-vendors/profile-PRE00000000001474242-body-masters-sports-Rayne-LA.htm) · [로저스](https://store.rogersathletic.com/pendulum/) |
| 미확정 2 | 메덱스, 몬스터 스트렝스 | 메덱스는 동명 표기와 기존 장비 항목의 관계를 확인할 직접 근거가 부족하다. 몬스터 스트렝스는 국내 유통 활동과 사업장을 확인했으며 기존 등록 항목의 독립 장비 브랜드 출처는 확인이 필요하다. [MEDEX 상하지 운동기구](https://medicsports.co.kr/type6/index/index.htm) · [몬스터 스트렝스 공식 판매 페이지](https://monsterstrength.shop/) |

미확정은 원본과 API에서 `null`이며 UI의 전체 필터에서만 표시합니다.

### 영문 표기 근거

41개 제조사 모두 영문 표기가 있습니다. 메덱스는 **MedX**, 몬스터 스트렝스는 **Monster Strength**입니다. 두 항목의 국내·해외 구분은 아직 확인하지 못했습니다.

- 브랜드 표기 근거. [Nautilus](https://www.nautilus.com/pages/about-us) · [Life Fitness·Hammer Strength·Cybex](https://www.lifefitness.com/en-us/brands) · [Matrix Fitness](https://www.matrixfitness.com/) · [테크노짐](https://www.technogym.com/en-INT/category/all-exercise-equipment/) · [Gymleco](https://gymleco.com/sv) · [Atlantis Strength](https://atlantisstrength.com/) · [DHZ Fitness](https://dhz-gigafactory.com/en/pages/dhz-gerateserien) · [PRIME Fitness](https://www.primefitnessusa.com/pages/about-us) · [Watson Gym Equipment](https://watsongym.co.uk/) · [Legend Fitness](https://www.legendfitness.com/) · [Arsenal Strength](https://www.myarsenalstrength.com/who-we-are) · [Panatta](https://panattasport.com/en/company) · [HOIST Fitness](https://www.hoistfitness.com/) · [Rogue Fitness](https://www.roguefitness.com/about-us) · [Rogers Athletic](https://rogersathletic.com/catalogs/)
- 국내 브랜드 및 이전 시리즈 근거. [개선스포츠](https://sexyzoo.ai/portfolio/kaesun-sports/) · [LEXCO](https://lexco.co.jp/) · [BLACK BAT](https://blackbatsports.com/) · [IKKSPORTS](https://ikksports.com/shopinfo/company.html) · [EGOJIN](https://egojin.co.kr/) · [MG SPORTS](https://mgsports.co.kr/) · [Newtech Wellness](https://newtechworldwide.com/ko) · [스타트랙·플렉스](https://www.leisuremanagement.co.uk/detail.cfm?codeID=9662&pagetype=detail&subject=news) · [Precor·이카리안](https://www.precor.com/en-US/about-us) · [매그넘](https://johnsonjapan.com/pdf/2023-2024_Matrix_Catalog_Magnum.pdf#page=1) · [Body Masters](https://www.gympart.com/TSB/Partdocs/BP16-1300%234~Cable%20and%20Belt%20Warning%20Document.pdf#page=1)

## 기준 루틴의 운동 매핑

[기준 운동 이력](local-postgresql.md#phase-1-09-b-기준-운동-이력-생성-및-격리-적용)의 루틴은 이 카탈로그의 UUID를 사용합니다. 원문과 표준 운동이 다른 항목은 다음과 같이 정했습니다.

- D.Y. Row, Multi Row, Circular Row 및 Rogers Hip Press는 카탈로그의 전용 항목을 사용한다. Panatta의 컨버전트 랫풀다운은 카탈로그 별칭에 따라 랫풀다운으로, Hammer Strength MTS 전면 풀다운은 독립 레버의 프론트 풀다운으로 연결한다. [Hammer Strength D.Y. Row](https://www.youtube.com/watch?v=27AgbqjwmOs) · [MTS Front Pulldown](https://shop.lifefitness.com/products/hammer-strength-mts-iso-lateral-front-pulldown-outlet) · [Arsenal Strength 장비 목록](https://www.myarsenalstrength.com/product-listing-1-3) · [Panatta Fit Evo 카탈로그](https://www.panattasport.com/en/catalog/page/9/) · [Rogers Hip Press](https://rogersathletic.com/products/hip-press/)
- Panatta Super Vertical Chest Press는 체스트 프레스, Dips Press는 딥스 프레스, Technogym Pullover는 머신 풀오버다. 뉴텍 M-Torture Incline Press와 두 브랜드의 전용 숄더 프레스는 머신 동작에 해당하는 국내 카탈로그 이름을 사용한다. [Panatta 카탈로그](https://panattasport.com/download/panatta-general-catalogue.pdf#page=31) · [Technogym Pullover](https://www.technogym.com/en-INT/product/pure-strength-pullover_MG90.html) · [Newtech 장비](https://newtechworldwide.com/ko)
- Arsenal Incline Fly, Smith Romanian Deadlift, 뉴텍 플레이트 Overhead Extension은 운동 동작 기준으로 각각 인클라인 플라이, 루마니안 데드리프트, 트라이셉스 오버헤드 익스텐션을 사용한다. 카탈로그 설명의 예시 장비는 각각 덤벨, 바벨·덤벨, 덤벨·바벨이고 이 장비 변형에 대응하는 더 구체적인 표준 UUID는 없다. 배치의 PLATE와 실제 제조사를 그대로 보존한다. 스미스 머신 데드리프트의 시작 동작과 일반 머신 삼두 익스텐션의 팔 위치는 원본 동작과 다르다. [Arsenal Incline Fly](https://theshop.myarsenalstrength.com/products/arsenal-strength-reloaded-incline-fly) · [Newtech Overhead Extension](https://newtechworldwide.com/ko/products/over-head-extension)
- 사용자가 확인한 뉴텍 100kg 카프 레이즈는 어깨 패드형 머신 스탠딩 카프 레이즈다. 화요일 20kg STACK 레터럴 레이즈는 머신 레터럴 레이즈로, 금요일 6kg DUMBBELL은 사이드 레터럴 레이즈로 매핑한다. 금요일의 뉴텍 제조사 표기도 원본대로 유지한다. 목요일 Rear Delt Fly는 머신 후면 플라이 동작인 리버스 펙덱 플라이로 기록하며 원본의 STACK을 유지한다. [Newtech Standing Lateral Raise](https://newtechworldwide.com/ko/products/standing-lateral-raise)
