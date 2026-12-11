# 표준 운동 카탈로그 API

카탈로그는 표준 운동 UUID, 독립 제조사, 유산소 기록 설정을 사용한다. 검색 응답의 `schemaVersion: 1`은 운동 계획·평가와 등록 원본의 스키마 버전과 독립적이다. [현행 DB 설계](../database/schema.md) · [작성·적재 규격](../engineering/standard-exercise-handoff.md#catalog-source-v1) · [루틴](routine-management.md) · [세션](workout-sessions.md)

V16~V18 도입과 2026-11-02 개인 개발 DB V17 적용은 [로컬 PostgreSQL 안내](../engineering/local-postgresql.md)에 기록했다. 현행 시연은 V53·V54에서 도입된 계정 권한·사용량 계약을 적용한다. [DB 적용 이력](../engineering/test-environment.md#공통-4175) · [카탈로그 인수인계](../engineering/standard-exercise-handoff.md)

검색·일반 카탈로그·상세 및 서버 내부 검수는 표준 UUID의 불변 속성인 `loadSemantics`를 제공한다. SETS_REPS는 RESISTANCE 또는 ASSISTANCE이며 다른 기록 방식은 null이다. ASSISTANCE는 루틴과 세션에서 STACK만 저장할 수 있다. 카탈로그의 조회·선택 조건과 API schemaVersion은 유지한다. 기존 참조에서 비활성 운동의 의미를 읽을 때는 루틴·세션·성장 조회를 사용한다. [제품 정책](../../../overload-pwa/docs/product/Overload_UI_Decision_Log_v0.9.md#assisted-weight-policy)

## 인증·HTTP

기존 세션 쿠키 인증을 사용한다. 익명/만료 세션은401 AUTHENTICATION_REQUIRED다. 공용 목록이므로 사용자별 사본·userId/dataGeneration 필드가 없다. 인증 정책·CSRF 설정을 바꾸지 않았다.

카탈로그는 인증된 GET을 제공한다. query와 GET body는 400 INVALID_REQUEST로 거부하며 이름·별칭 검색은 클라이언트가 처리한다. 모든 성공·명시적 오류는 Cache-Control: no-store, 기존 X-Request-ID·보안 헤더를 유지한다. 개발자가 내부 서비스·검증된 SQL로 데이터를 관리한다. 관리자 계정·조회/쓰기 HTTP 경로·UI는 현행 범위에서 제외한다.

## GET /api/v1/standard-exercises/search-data

```json
{
  "schemaVersion": 1,
  "exercises": [
    {
      "id": "11111111-1111-4111-8111-111111111111",
      "name": "불가리안 스플릿 스쿼트",
      "aliases": ["bulgarian split squat", "불스스"],
      "loadSemantics": "RESISTANCE",
      "muscles": [
        {"id": "d3200000-0000-4000-8000-000000000028", "groupCode": "LEGS", "name": "대퇴사두근", "role": "PRIMARY"}
      ],
      "pplSplit": "LEGS",
      "frontBackSplit": "FRONT",
      "reviewedRegionCode": "LEGS",
      "firstPrimaryMuscleId": "d3200000-0000-4000-8000-000000000028"
    }
  ]
}
```

- 아래 공개 조건을 만족한 `SETS_REPS` 운동을 UUID 오름차순으로 반환한다. 이름이 같은 서로 다른 UUID는 별도 운동이다.
- 각 항목은 id/name/aliases/muscles와 선택적인 분류값 pplSplit/frontBackSplit/reviewedRegionCode/firstPrimaryMuscleId를 반환한다. 제조사, ExerciseDB 원본 ID, GIF 주소·참조 키, 개인 운동은 포함하지 않는다.
- 별칭은 해당 운동의 normalized_alias 오름차순이며 표시는 원래 alias 문자열이다. 서로 다른 운동의 같은 별칭은 허용한다.
- 별칭이 없는 운동의 aliases는 빈 배열이다. 카탈로그가 비면 `{"schemaVersion":1,"exercises":[]}`다.
- 운동·별칭·근육 관계를 같은 read-only REPEATABLE_READ 트랜잭션에서 조회한다. 운동당 별도 조회나 서버 캐시는 없다.

## 일반 카탈로그와 유산소 선택

- 공개에는 활성 상태와 근육 타겟·분할 검수 완료가 필요하다. `SETS_REPS`는 추가로 PPL·전후면·검수된 대표 부위가 모두 입력되어 있고 순서상 첫 PRIMARY가 활성 근육이어야 한다. 신규 운동 행의 DB 기본값은 미검수다. 다른 기록 방식은 분할·근육 정보가 비어 있어도 검수를 완료할 수 있다.
- `GET /api/v1/standard-exercises/catalog`는 공개 조건을 충족한 운동을 `{exercises:[...]}`로 반환한다. 각 항목은 기존 이름·별칭·근육과 함께 `exerciseType`, `recordMethod`, nullable `instructionsKo`, `equipmentDescription`과 검색 데이터와 동일한 분류 필드를 제공한다. 신규 선택이 가능한 유산소에는 `cardioKind`를 반환하며 나머지 목록 항목에는 null을 반환한다. 미연결 유산소와 조회 전용 운동도 공개 조건을 충족하면 포함한다.
- `GET /api/v1/standard-exercises/cardio-choices`는 공개된 `CARDIO` 표준 운동 중 활성 유산소 기록 설정에 연결되고 표준명이 100자 이하인 항목을 `{activities:[{id,activityId,category,name,kind,aliases}]}`로 반환한다. `id`는 표준 운동 UUID이고 `activityId`는 기존 기록 설정 UUID다. 여러 운동이 한 기록 설정을 공유할 수 있다. 신규 배치 저장 시 서버는 이 두 ID 및 선택 당시의 이름·`kind` 일치를 검증한다.
- `search-data`는 기존 세트·반복 선택 전용 계약이다. 설정의 일반 검색과 루틴·세션의 유산소 선택에는 서로 다른 응답을 사용한다. 검색은 한국어명과 별칭을 기존 NFKC·공백·대소문자 규칙으로 정규화하며 UUID별로 결과를 유지한다.
- V64의 계단 오르기와 스텝밀은 각각 별도의 표준 UUID로 응답하고 활성 WALKING/STAIRS 활동 UUID를 공유한다. 상세의 `selectableForRoutine`에도 같은 신규 선택 판정을 사용한다. [원본과 판본](../engineering/standard-exercise-handoff.md#catalog-source-phase-1-03-a)
- 세 경로 모두 인증 세션과 `no-store` 응답을 사용한다. 일반 카탈로그에는 원본 ID와 GIF 참조를 포함하지 않는다.

## GET /api/v1/standard-exercises/{exerciseId}

카탈로그와 동일한 공개 조건을 충족한 운동을 인증 세션에서 UUID로 조회한다. 비공개·존재하지 않는 UUID는 같은 `404 EXERCISE_NOT_FOUND`를 반환한다. 잘못된 UUID는 `400 INVALID_REQUEST`다. 응답에 출처, 원본 운동 ID, GIF 주소·저장 키를 포함하지 않는다.

```json
{
  "id": "11111111-1111-4111-8111-111111111111",
  "name": "바벨 벤치프레스",
  "aliases": ["bench press", "벤치"],
  "exerciseType": "WEIGHT",
  "recordMethod": "SETS_REPS",
  "loadSemantics": "RESISTANCE",
  "equipmentDescription": "바벨",
  "jointType": "COMPOUND",
  "primaryMuscles": [
    {"id": "d3200000-0000-4000-8000-000000000002", "groupCode": "CHEST", "name": "대흉근 중부", "primaryOrder": 1}
  ],
  "secondaryMuscles": [
    {"id": "d3200000-0000-4000-8000-000000000023", "groupCode": "ARMS", "name": "삼두근"}
  ],
  "pplSplit": "PUSH",
  "frontBackSplit": "FRONT",
  "reviewedRegionCode": "CHEST",
  "firstPrimaryMuscleId": "d3200000-0000-4000-8000-000000000002",
  "instructionSteps": ["바를 잡는다.", "바를 민다."],
  "selectableForRoutine": true
}
```

- `equipmentDescription`, `jointType`, `pplSplit`, `frontBackSplit`, `reviewedRegionCode`, `firstPrimaryMuscleId`는 nullable이다. 별칭·근육·운동 방법이 없으면 해당 배열은 비어 있다. PRIMARY는 저장 순서로 반환하며 SECONDARY에는 순서 필드가 없다.
- 운동 방법은 기존 `instructions_ko`의 비어 있지 않은 줄을 원래 순서대로 반환한다. 줄의 앞뒤 공백을 제거하고, 번호·문장부호로 내용을 분할하지 않는다.
- `selectableForRoutine`은 공개된 `SETS_REPS` 또는 위 유산소 선택 조건을 만족한 `CARDIO`에서 true다. `HOLD_DURATION`, `UNSPECIFIED` 및 선택 조건을 충족하지 않는 유산소는 공개 상태에서 상세 조회가 가능하며 선택 값은 false다.

## 서버 내부 검수 서비스

`CatalogReviewService.get`은 비공개 운동을 포함해 UUID, 현재 내용, 검수 상태, 활성 상태, V33 기록 설정 ID와 연결 출처를 조회한다. 여러 ExerciseDB 출처가 한 UUID에 연결될 수 있다. 각 출처의 원본 ID·영문명·GIF 참조와 대표 GIF 키는 서버 내부에서만 반환한다.

`replace`는 읽어 온 `updatedAt`과 전체 수정 내용을 받는다. 수정 가능한 내용은 이름·별칭, 운동 유형과 기록 방식, 기구 설명·관절 분류·한국어 운동 방법, 순서 있는 PRIMARY UUID 목록과 SECONDARY UUID 목록, 두 분할값·대표 부위와 두 검수 상태다. 운동 UUID, 활성 상태, 기존 유산소 기록 설정 ID와 원본 출처 메타데이터는 읽기 전용이다.

- `SETS_REPS`의 근육 검수 완료에는 활성 첫 PRIMARY가 필요하다. 두 검수를 완료하려면 PPL·전후면·검수된 대표 부위를 함께 입력한다. 유산소 등 다른 기록 방식은 근육·분할 없이도 두 검수를 완료할 수 있다.
- 대표 GIF 선택은 해당 운동에 연결된 원본 출처의 ID로만 지정한다. GIF 참조가 있어야 하며 검증한 참조를 V32 대표 GIF 키에 저장한다. 선택에 NULL을 주면 기존 대표 키를 해제한다.
- 동일 운동의 동시 편집은 행 잠금과 `updatedAt` 비교로 처리하며 이미 바뀐 판본은 내부 `WRITE_CONFLICT`로 거절한다. 운동 상세·별칭·근육 연결·검수 상태는 한 트랜잭션에서 저장한다.
- 검수 취소는 신규 공개·선택에 즉시 반영한다. 저장된 루틴·세션 참조와 수행 기록은 계속 사용할 수 있다.

## GET /api/v1/manufacturers

```json
{
  "manufacturers": [
    {"id": "22222222-2222-4222-8222-222222222222", "name": "파나타"}
  ]
}
```

활성 제조사만 UUID 오름차순으로 id/name을 반환한다. 운동 등록 여부와 독립적이다. 비면 `{"manufacturers":[]}`다. 단일 JPA 조회이며 루틴/진행 계획에서 선택할 nullable 제조사 ID를 제공한다.

## 오류

기존 운동 읽기 오류 처리기를 카탈로그 조회에도 적용한다. 본문은 `{code}`다.

| HTTP | code | 조건 |
| --- | --- | --- |
| 400 | INVALID_REQUEST | query·GET body 등 |
| 401 | AUTHENTICATION_REQUIRED | 기존 인증 실패·만료 |
| 403 | ACCESS_DENIED / CSRF_INVALID | 기존 Security 경계 |
| 404 | EXERCISE_NOT_FOUND | 상세 UUID 없음 또는 비공개 |
| 503 | WORKOUT_DATA_UNAVAILABLE | 확인된 연결/timeout 등 일시 DB 장애 |
| 500 | WORKOUT_DATA_READ_FAILED | 예상 밖 조회·매핑·SQL 오류 |

SQL·예외 원문을 응답에 포함하지 않는다. Security 예외와 MVC의405/415 같은 프로토콜 응답은 기존 처리에 맡긴다.

## 데이터 등록 경계

### ExerciseDB V1 검수 대기

원본 및 후보는 공개 카탈로그와 별개의 V34 대기 테이블에 있다. 원본 ID·영어명·기구·부위·주동근·보조근·영어 안내 단계·GIF URL을 유지하며, SHA-256은 입력 파일의 바이트 기준으로 계산한다. 검수 대기 서비스는 원본과 후보를 읽고 한국어명·방법, 별칭, 기구 설명, 운동 유형·기록 방식, 근육의 후보 초안을 별도로 저장한다. 후보 점검 및 가져오기에는 번역이나 외부 URL 조회가 필요하지 않다.

백엔드 저장소에서 `gradlew.bat exerciseDbIntake --args='"<exercises.json 경로>"'`로 미리보기를 실행한다. 명시적인 저장 검증은 같은 인자에 `--sha256=<기대 SHA-256> --store-isolated`를 추가한다. 저장 검증은 새 일회용 PostgreSQL에만 쓰며 종료 시 정리된다. 파일 불일치나 중복 원본 ID는 거절한다. 저장 트랜잭션은 저장 행 수와 누락·불일치 ID를 비교한다. 같은 입력을 다시 실행하면 기존 원본·초안·연결은 보존하고 누락된 원본만 저장한다.

정확한 이름, 정규화 이름, 동일 단계, 제한된 변형명, 근육 태그 불일치와 동작·기록 단서 충돌은 검수 근거다. V1 원본 후보 판정은 수집 당시 분류를 사용한다. 신규 등록은 V45의 현행 32종 근육 UUID를 확인한다. 이름, 안내, 자동 후보에 의해 연결·병합·공개 상태가 바뀌지 않는다.

내부 연결은 기존 표준 UUID를 선택하거나 저장한 초안을 명시적으로 새 UUID로 생성한다. 기존 UUID 연결은 해당 표준 운동의 이름·별칭·매핑·기록 설정을 유지하며, 이미 다른 운동에 연결된 원본 ID는 거절한다. 새 표준 운동은 두 검수가 미완료다. 출처의 GIF URL은 내부 대표 참조 메타데이터로 보존하며 사용자 응답에 포함되지 않는다.

V16 migration 자체는 데이터를 INSERT하지 않는다. [개발용 등록 SQL](../dev-data/standard-exercise-catalog.sql)은 승인된 V17 개발 환경에서 사용한 역사적 자료다. 실제 DB의 적용·등록에는 대상, 이력, 백업, 승인 범위를 별도로 확인한다. [운영 정책과 적용 상태](../engineering/standard-exercise-handoff.md#실제-db-적용-상태)

별칭 정규화 규칙은 NFKC→Unicode 공백열을 단일 공백으로→앞뒤 공백 제거→Locale.ROOT 소문자화다. `ExerciseAlias.create`가 이를 적용하고 표시용 원문은 유지한다. 예: `　ＢＥＮＣＨ  PRESS　` → `bench press`.

DB의 PK `(standard_exercise_id,normalized_alias)`는 같은 운동의 정규화 키 중복을 차단한다. 비공백 CHECK가 정규화를 대신하지 않으므로 **직접 SQL 등록자는 동일 규칙으로 생성한 normalized_alias를 공급해야 한다.** 다른 운동의 같은 키는 허용한다. 이름/별칭만으로 UUID를 병합하지 않는다.

muscle.group_code는 CHEST/BACK/SHOULDERS/ARMS/LEGS/CORE, exercise_muscle.role은 PRIMARY/SECONDARY다. 같은 운동의 복수 PRIMARY를 허용하며 기여율 컬럼·집계표는 없다. 정확한 표준 목록·근육 매핑은 이번 테스트 fixture로 확정한 것이 아니다.

## 근육과 기록 방식

`GET /api/v1/standard-exercises/search-data`의 schemaVersion=1과 id/name/aliases는 유지하며 각 운동에 `muscles:[{id,groupCode,name,role}]`를 추가한다. 실제 exercise_muscle와 muscle 관계를 조회하며 PRIMARY/SECONDARY를 구분한다. PRIMARY는 관리자가 저장한 순서대로 먼저 반환한다. SECONDARY는 순서를 저장하지 않는다. 매핑이 없는 항목은 빈 배열이다. 프론트는 PRIMARY만 주된 설명으로 쓰며 별칭이나 이름으로 분류하지 않는다.

V32의 `CARDIO`, `HOLD_DURATION`, `UNSPECIFIED`는 표준 카탈로그에 저장할 수 있다. 이 세 방식은 현행 세트·반복 선택 API에서 제외한다. [기존 루틴 계약](routine-management.md)과 [세션 계약](workout-sessions.md)은 저장된 참조를 계속 사용할 수 있게 한다. V32는 기존 표준 운동을 일괄 검수하지 않으므로 적용 직후에는 기존 운동도 두 검수를 마칠 때까지 신규 선택 목록에서 제외된다. 현행 MP4 열람 권한은 운동 상세 조회와 독립적이다. [시연 영상 운영 범위](../engineering/standard-exercise-handoff.md#시연-영상-운영-범위)

유산소 신규 선택은 [cardio-choices](#일반-카탈로그와-유산소-선택)를 사용한다. 구형 독립 유산소 목록은 폐기됐다.

### 세트 분석용 분류와 근육 매핑 — 2026-11-13

[ST-24~31](../product/Overload_Statistics_and_Tracking_Design_Specification_v1.4.md#4-근육별-세트-집계)은 기존 표준 UUID와 관리자 근육 매핑을 재사용한다. 세부 근육에 계획/실제 원본별 PRIMARY 1.0 / SECONDARY 0.5 기여를 적용하며 복수 PRIMARY를 유지한다. 고정 기여 계수용 운동별 입력·저장 컬럼은 요구하지 않는다. 같은 운동·근육의 역할 중복 방지와 PRIMARY 저장 순서는 기존 계약을 따른다.

상위 세 수준은 운동 자체의 `front_back_split`·`ppl_split`·`reviewed_region_code`를 원본 세트에 직접 적용한다. `muscle.group_code`는 근육의 소속 부위이며, 첫 PRIMARY·근육 기여 합·근육 기본 분할·이름으로 운동 부위를 추정하지 않는다. 분류 누락과 저장된 대체 근거의 처리는 [현행 통계 계약](statistics.md) 및 [세션 계약](workout-sessions.md)을 따른다.

<a id="보호-gif-전송과-ui-계약"></a>

## GET /api/v1/standard-exercises/demo-video

공통 검수에서 사용한 ExerciseDB V2 고정 대상 PoC 경로다. 서버의 명시적 대상 설정이 필요하며 현재 기본 대상은 비어 있다. 앱의 UUID별 조회는 [아래 계약](#standard-exercise-demo-by-id)을 사용한다. 두 API 모두 쿼리와 본문 없이 호출하며 `AccountTiers`에서 로그인 계정이 PLUS인지 먼저 확인한 후 기존 활성화·무료 플랜 확인 플래그와 유효한 서버 자격 증명을 검증한다. 권한과 일·월 사용량은 로그인 계정 UUID 단위다. 시간대는 Asia/Seoul이며 기본값은 하루 20회·월 200회다. 허용된 외부 호출 시도를 먼저 별도 트랜잭션으로 확정하므로 이후 공급자 오류도 사용량에 포함된다. 공급자 조회 후 URL 반환 직전에 PLUS 권한을 다시 확인한다.

| HTTP | 응답 |
| --- | --- |
| 200 | `{userId,videoUrl}`. 서버가 승인한 HTTPS CDN 호스트·MP4 경로에 한해 반환한다. |
| 204 | PLUS에 대해 본문 없음. 비활성·잘못된 환경 설정 등으로 영상 미제공. |
| 400 | `INVALID_REQUEST`. query·GET body. |
| 401 | `AUTHENTICATION_REQUIRED`. 로그인 없음·만료. |
| 403 | `EXERCISE_VIDEO_PLUS_REQUIRED`. TEST·FREE 또는 발급 직전 권한 회수. 영상 URL과 메타데이터 없이 반환한다. |
| 405 | `METHOD_NOT_ALLOWED`. GET 이외 요청. |
| 429 | `EXERCISE_VIDEO_LIMIT`과 `Retry-After`(초). 계정 제한으로 외부 호출하지 않음. |
| 429 | `EXERCISE_VIDEO_PROVIDER_LIMIT`. 공급자 429. |
| 502 | `EXERCISE_VIDEO_UNAVAILABLE`. 공급자·연결·응답 검증 오류. |
| 503 | `EXERCISE_VIDEO_UNAVAILABLE`. DB·트랜잭션 장애. |

응답은 `no-store`다. 브라우저는 승인된 CDN에서 MP4를 재생하고 공급자 키는 서버에만 둔다. Service Worker는 영상 요청을 캐시하지 않는다. 이전 V35 보호 GIF/Nginx HTTP 계약은 폐기됐다. ExerciseDB V1 원본의 GIF 메타데이터는 내부 검수용으로 보존한다. [운영 범위](../engineering/standard-exercise-handoff.md#시연-영상-운영-범위) · [DB 권한과 사용량](../database/schema.md#exercise_video_access) · [구현](../../src/main/java/com/overload/overload_server/catalog/ExerciseDemoVideoService.java)

<a id="standard-exercise-demo-by-id"></a>

## GET /api/v1/standard-exercises/{id}/demo-video

`id`는 공개 표준 운동 UUID다. 200 응답은 `{userId, standardExerciseId, videoUrl, demoExerciseName, fallback}`이다. `standardExerciseId`는 요청한 UUID다. `demoExerciseName`에는 실제로 시연한 표준 운동의 표시명을, `fallback`에는 대체 영상 여부를 반환한다. 공개 운동 상세 응답과 영상 사용량은 독립적이다.

명시적으로 승인한 정확 일치 영상이 우선이다. 해당 매핑이 없으면 같은 PPL의 공개 대표 운동 중 두 UUID로 안정적으로 고른 한 종목을 사용한다. 같은 판본과 승인 후보 목록에서 결과가 유지된다. 없는 UUID, 비공개 운동, 같은 PPL의 대표 영상이 없는 운동은 204다. PPL 없이 정확 일치 매핑이 없는 운동도 204다. Basic 검색 매핑은 매번 공급자 검색과 상세를 조회하며, 이름이 일치하는 ID가 하나이고 상세 장비가 기대 조건과 같을 때만 최신 URL을 제공한다. 이 두 외부 호출은 앱의 계정별 영상 요청 한 건에 해당한다. 외부 응답이 실패하면 위 오류를 반환한다. 기존 권한·한도·CDN 검증과 `no-store`를 그대로 적용한다. [승인 매핑 운영](../engineering/standard-exercise-handoff.md#대표-영상-매핑)

### PLUS 수동 지정 및 해제

1. 대상 계정이 인증된 브라우저의 `GET /api/v1/auth/session`에서 `userId`를 확인한다. 관리자가 대상 DB에서 `SELECT id FROM users WHERE id = '<확인한 UUID>'::uuid;`로 계정을 확인한다.
2. 승인된 DB와 권한을 사용해 기존 [psql 스크립트](../../deploy/local/exercise-video-access.sql)를 `-X -v user_id=<확인한 UUID> -v grant_access=true -f deploy/local/exercise-video-access.sql`로 실행한다. 회수는 `grant_access=false`다. 스크립트가 트랜잭션에서 현재 행과 변경 결과를 출력한다. TEST에는 부여가 거절된다.
3. 같은 브라우저에서 세션 조회와 영상 요청을 다시 확인한다. 부여나 회수는 DB 트랜잭션 커밋 후 새 요청에 반영된다. 이미 반환된 CDN 주소의 만료는 공급자가 제어한다.

스크립트의 핵심 SQL은 `INSERT INTO exercise_video_access(user_id) VALUES ($1) ON CONFLICT DO NOTHING`, 회수는 `DELETE FROM exercise_video_access WHERE user_id = $1`이다. 승인된 계정 UUID를 사용한다. 운영 권한 변경은 운영 절차를 통해 처리한다.

## 일반 운동 UI의 표준 운동·장비 분리 — 2026-11-13

공개 catalog와 UUID 상세는 조회용, search-data와 cardio-choices는 신규 선택용이다. 일반 운동은 기존 메서드/DTO를 그대로 소비하며 새 검색·제조사 엔드포인트를 추가하지 않았다. 공통 ExerciseSearch는 설정 공개 목록과 루틴·세션 선택의 외형만 공유하고 조회/선택 자격을 혼합하지 않는다.

제조사는 독립 manufacturer이며 운동 UUID를 제조사나 장비 모델에 따라 중복 생성하지 않는다. 장비는 배치·AppliedPlan·완료 세트의 manufacturerId/loadType으로 기록한다. 머신 숄더 프레스 검토 시드 표준화와30종 수량은 [인수인계 현행 절](../engineering/standard-exercise-handoff.md#일반-운동-검수-후-표준화--2026-11-13)의 개발 자료 범위다. 장비 모델을 별도 식별자로 도입하지 않았다. 조합별 메모는 [운동 설정·메모 API](workout-online-write.md#getput-apiv1exercise-combination-memosexerciseid)를 사용한다.

## PHASE 1-07 제조사 분류와 계정 선택

`GET /api/v1/manufacturers`는 활성 공용 카탈로그를 반환한다. 제조사 응답의 `originRegion`은 `DOMESTIC`, `FOREIGN`, 또는 `null`이다. 국내는 대한민국을 기준으로 한다. 출처가 미확정인 행은 전체 목록 및 선택 후보에 포함된다. 카탈로그 5판부터 제조사 응답의 `englishName`은 출처를 확인한 영문 표기 또는 `null`이다. `name`은 기존 한글 표시명이며 드롭다운과 다른 화면은 이 값을 사용한다.

`GET /api/v1/workout-settings/manufacturers`는 쿠키 세션의 계정에 대한 `{userId,dataGeneration,version,useAll,selectedIds,lockedIds,routineCounts}`를 반환한다. 버전·세대는 정규 십진 문자열이다. 최초 조회는 버전 `"0"`, `useAll:true`, `selectedIds:[]`이며 전체 모드에는 새로 추가된 활성 공용 제조사도 포함된다. 개별 모드의 빈 배열은 명시적으로 전부 해제한 상태다. 카탈로그 제조사 후보에서 사용자 선택을 적용하며 미지정은 클라이언트가 항상 제공한다.

`PUT /api/v1/workout-settings/manufacturers`는 CSRF와 `{dataGeneration,expectedVersion,useAll,selectedIds}`를 받는다. 전체 모드에는 빈 배열을 전송한다. UUID 중복, 잘못된 값 및 존재하지 않는 UUID는 400이다. 현재 목록 전체를 한 요청으로 교체하며 성공 응답은 GET과 같다. 세대가 달라지면 `409 DATA_GENERATION_MISMATCH`, 설정 버전이 달라지면 `409 MANUFACTURER_PREFERENCES_CONFLICT`, 현재 루틴에서 사용 중인 제조사를 개별 선택에서 빠뜨리면 `409 MANUFACTURER_IN_USE`다. 성공과 오류에 `no-store`를 적용한다.

`routineCounts`는 제조사 UUID를 키로 갖는 객체다. 현재 계정·세대의 삭제되지 않은 루틴과 웨이트 배치를 제조사별로 한 번 집계한다. 동일 루틴의 중복 할당은 1개로 계산한다. 일정 미배정 루틴도 포함하며, 수행 기록과 제조사 미지정 배치는 집계에서 제외한다. 객체에서 빠진 제조사의 루틴 수는 0이다. 양수인 UUID 집합을 `lockedIds`로 반환한다. 계정 행 잠금 아래 루틴 생성·변경·가져오기와 선택 저장을 직렬화한다. 유효한 루틴 할당은 개별 선택에 제조사를 추가한다. 마지막 할당이 사라지면 잠금이 풀리고 선택값은 유지된다. 운동 기록·중량·메모·통계는 공용 참조를 유지한다. 전체 운동 초기화 후 계정 선택은 유지되며 루틴 잠금은 새 세대에서 계산한다. 탈퇴 시 계정 FK로 삭제한다.
