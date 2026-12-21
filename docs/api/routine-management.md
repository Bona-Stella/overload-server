# 루틴 관리 온라인 API — Task 009

<a id="2026-11-13-후속-확정-정책과-현재-http의-경계"></a>
<a id="1차-frontend의-실제-저장-경로--2026-11-16"></a>
<a id="후속-조회메모-api-설계-범위"></a>

## 현행 루틴과 조회 경계

웨이트·유산소 루틴은 표준 운동 UUID를 사용한다. [확정 정책](../../../overload-pwa/docs/product/Overload_UI_Decision_Log_v0.9.md#10212-최근-실제-중량과-루틴-저장)상 저장 전 A→B→A는 원래 A 배치를 유지하고 NEW를 만들지 않는다. A→B를 저장하면 A를 논리 제외하고 새 B를 저장한다. 이후 B→A를 저장하면 새 A를 만들고 과거 A의 승인 중량과 평가 이력을 자동 복원하지 않는다. 논리 제외된 배치의 승인·평가 근거는 과거 기록으로 보존한다. 승인 중량을 바꾸는 요청은 기존 배치의 명시적 승인 필드를 사용하며 조회 결과의 최근 중량이 승인을 발생시키지 않는다. 숫자 참고와 메모는 [최근 수행 조회](workout-sessions.md#조합별-최근-수행-조회)와 [기구 조합 메모](workout-online-write.md#getput-apiv1exercise-combination-memosexerciseid)의 독립 계약이다. 초기 UI와 API 연결은 V17 당시 기록이다. 최근 공통 적용 범위는 [검수 환경](../engineering/test-environment.md#공통-4175)에서 확인한다.

## 기록 탭 계획·날짜 표시의 소비 경계

[최신 기록 UI 10.24절](../../../overload-pwa/docs/product/Overload_UI_Decision_Log_v0.9.md#1024--기록-탭-최종-개편--2026-11-14)의 주간 근육 계획은 선택 프리셋의 현재 월~일 배정과 현재 루틴 계획을 읽는다. 조회로 활성화·순환·루틴 PUT을 호출하지 않는다. 과거 날짜 통계와 홈/기록의 완료·△는 당시 적용 일정·InitialPlan 근거이며 현재 편집 루틴으로 과거 분모를 바꾸지 않는다.

웨이트/유산소 부분 인정의 50%·min(2, 원계획 세트)·계획 시간/거리 비교(실제 거리 없으면 시간만, 있으면 존재하는 목표 AND)는 UI 날짜 표시이며 이 API의 목표·승인 중량·version·기존 G4 산식을 변경하지 않는다. 대체 슬롯은 10.21.4절의 검수 분류·첫 PRIMARY·원계획 세트와 원래 슬롯 연결이 필요하다. 기존 배치·최초 계획만으로 새 부분 판정 근거가 충분한지, 현재 대체 근거와 공식 달성은 [세션](workout-sessions.md) 및 [통계](statistics.md)가 처리한다. 조합별 최근 실제값·NEW·공유 메모와 공식 배치별 승인 원본 정책은 유지한다.

## HTTP 및 인증

기존 쿠키 세션과 쓰기의 `X-CSRF-TOKEN`을 사용한다. userId는 요청받지 않는다. 성공·명시적 오류는 no-store이며 기존 X-Request-ID를 유지한다.
아래 경로는 query를 받지 않는다. GET 본문도 거부한다. 쓰기 Content-Type은 application/json이고 DELETE도 JSON 본문이 필수다.

| 메서드 | 경로 | 성공 |
|---|---|---|
| POST | /api/v1/routines | 201, 상세 및 Location |
| POST | /api/v1/routines/export | 200, 루틴 JSON 파일 |
| POST | /api/v1/routines/import | 201, 신규 루틴 ID와 메모 처리 결과 |
| GET | /api/v1/routines | 200, 현재 세대 비삭제 루틴 목록 |
| GET | /api/v1/routines/{id} | 200, 활성 배치 상세 |
| PUT | /api/v1/routines/{id} | 200, 저장한 활성 배치 상세 |
| DELETE | /api/v1/routines/{id} | 204 |
| DELETE | /api/v1/routines | 204, 선택한 루틴 일괄 논리 삭제 |
| GET | /api/v1/routines/{id}/removed-placements | 200, 같은 루틴의 삭제 배치 상세 |

UUID는 하이픈을 포함한 완전한 UUID 문자열이다. UUID 대소문자는 허용하되 응답은 정규형이다. dataGeneration·version·expectedVersion은 `0` 또는 선행 0 없는 양의 long 십진 문자열이며 상한은 9223372036854775807이다.
이름은 비공백·NUL 없음·유효 Unicode를 검사하고 원래 공백과 Unicode를 보존한다. 루틴 이름 중복을 허용하며 임의 길이 제한·trim·이름 UNIQUE는 없다. 유산소 이름은 기존 Java/JS UTF-16 길이 100 이하도 검사한다.
JSON 중복 키·미지원 필드·필수 필드 누락·부적절한 타입·null을 거부한다. 명시적으로 nullable인 manufacturerId/loadType·유산소 선택값·응답 deletedAt은 예외다.

<a id="n03a-routine-file"></a>

## 루틴 파일 내보내기·가져오기 · N-03A

파일 v1은 현재 루틴 구성의 개인 보관과 계정 간 공유에 사용한다. 설정의 진입 위치와 초기화·탈퇴의 별도 정책은 [제품 결정](../../../overload-pwa/docs/product/Overload_UI_Decision_Log_v0.9.md#n03a-routine-sharing)을 따른다.

두 API는 기존 쿠키 세션, `X-CSRF-TOKEN`, `Content-Type: application/json`, 응답 `Cache-Control: no-store`와 `X-Request-ID`를 사용한다. query는 받지 않는다. 요청 전체는 UTF-8 6,000,000바이트까지 받는다. 기존 Snapshot의 6,000,000바이트 상한을 사용하며, 아래 예시처럼 배치당 수백 바이트인 일반 루틴을 여러 개 담을 수 있다. 루틴 개수에 별도 상한을 두지 않는다. 다운로드 파일은 가져오기 요청 본문의 바깥 필드 공간 256바이트를 남긴 5,999,744바이트 이하로 제공한다.

### POST /api/v1/routines/export

```json
{
  "dataGeneration": "0",
  "routineIds": ["6264f7f8-63d6-4d7d-a5a2-a0a74089c039"],
  "includeEquipmentMemos": true
}
```

`routineIds`는 하나 이상의 서로 다른 UUID다. 요청 순서대로 내보낸다. `includeEquipmentMemos`는 선택 boolean이며 기본값은 `false`다. 서버는 인증 계정의 현재 세대와 일치하는 활성 루틴을 하나의 PostgreSQL 읽기 스냅샷에서 읽는다. 루틴·배치·메모에 쓰기가 발생하지 않는다. 요청에 소유하지 않은 루틴, 삭제된 루틴 또는 존재하지 않는 루틴이 하나라도 있으면 404 `ROUTINE_NOT_FOUND`다.

성공은 `200 OK`, `Content-Type: application/json`, `Content-Disposition: attachment; filename="overload-routines.json"`이며 본문 자체가 파일이다. 아래 예시는 검증 문자열을 설명용으로 표시한다.

```json
{
  "format": "overload-routines",
  "version": 1,
  "routines": [
    {
      "name": "웨이트와 러닝",
      "tag": "MIXED",
      "weightPlacements": [
        {
          "standardExerciseId": "0fc9ef15-9f7a-4e60-8383-f5af924efeb6",
          "manufacturerId": null,
          "loadType": null,
          "setCount": 3,
          "minReps": 6,
          "maxReps": 10,
          "startingWeightKg": "62.123456"
        }
      ],
      "cardioPlacements": [
        {
          "plan": {
            "kind": "TREADMILL",
            "name": "러닝머신",
            "targetSeconds": 600,
            "targetDistanceKm": "0.001",
            "intensity": {"mode": "SPEED", "value": "6.5"},
            "inclinePercent": "0",
            "resistance": null,
            "activityId": "ca000000-0000-4000-8000-000000000001",
            "standardExerciseId": "2ec22019-fa56-4f13-88c4-f111c1662f92",
            "heartRateBpm": {"min": 120, "max": null},
            "cadence": {"min": 70, "max": 90}
          }
        }
      ]
    }
  ],
  "equipmentMemos": [
    {
      "standardExerciseId": "0fc9ef15-9f7a-4e60-8383-f5af924efeb6",
      "manufacturerId": null,
      "loadType": null,
      "text": "등받이 3번"
    }
  ],
  "memoProof": "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"
}
```

- 두 배치 배열은 필수이며 합쳐서 하나 이상의 활성 배치가 있어야 한다. 배열 순서가 배치 순서다. 웨이트와 유산소 각각의 순서를 보존하고 웨이트를 먼저 표시하는 기존 앱 구성을 유지한다. `tag`는 기존 태그 또는 null이며 가져올 때 생략할 수 있다. 유산소 계획은 [CardioPlan](#요청-dto)의 현재 필드를 그대로 사용한다. 신규 선택은 표준 운동과 활동의 현행 조합·이름을 검증한다.
- `startingWeightKg`는 내보내는 시점의 **현재 승인 중량**이다. 가져오면 일반 생성의 최초 중량과 승인 중량이 이 값으로 시작한다. 숫자 정밀도와 범위는 [기존 루틴 API](#수치-계약--이번-사용자-승인으로-확정)를 따른다.
- 메모 기본 미포함 파일은 `equipmentMemos`와 `memoProof`가 생략된다. 메모 포함을 선택했지만 확정된 텍스트가 없으면 `equipmentMemos: []`만 반환한다. 선택한 웨이트 조합의 확정 텍스트만 조합마다 한 번 포함한다. 기존 최초 중량, 계정·데이터 세대·루틴·배치의 내부 ID 및 변경 이력, 실제 수행, 승인 사건, 평가·성장, 주간 일정·프리셋, 디로딩, 휴식·알림, 인증 정보는 파일 범위에서 제외한다.

### POST /api/v1/routines/import

요청 본문은 `{dataGeneration: String, requestId: UUID, file: RoutineFileV1}`이다. `file` 필드에는 위 파일의 JSON 객체 전체를 넣는다. 소유권과 저장 세대는 서버가 인증 계정과 현재 DB에서 확인한다. 가져오기 전에 별도로 호출할 검증 또는 Preview API는 없다. 프런트는 파일을 로컬에서 읽어 표시하고, 최종 POST 때 원본 JSON 객체의 텍스트를 `file`에 담아 중복 키와 원래 숫자 표기가 서버까지 전달되게 한다.

성공은 새 저장과 같은 요청의 재확인 모두 `201 Created`다. `routineIds`는 파일 순서대로 반환한다. 여러 루틴 응답에는 `Location`이 없다.

```json
{
  "routineIds": ["8b4c1923-a824-4d7b-a859-d2068882ab5b"],
  "memoStatus": "VERIFIED",
  "restoredMemoCount": 1,
  "preservedMemoCount": 0
}
```

| `memoStatus` | 의미 |
| --- | --- |
| `NOT_INCLUDED` | 메모 배열이 없거나 비어 있다. 두 개수는 0이다. |
| `VERIFIED` | 인증 계정으로 서명을 확인했다. `restoredMemoCount`는 신규 메모 행 수, `preservedMemoCount`는 기존 행을 보존한 수다. 기존 NULL 삭제 상태도 보존한다. |
| `SKIPPED_UNVERIFIED` | 다른 계정의 파일, 서명 누락·변조, 서버 키 불일치 등으로 메모를 건너뛰었다. 루틴은 저장되고 두 개수는 0이다. |

- 유효한 모든 루틴에 신규 루틴·배치 UUID와 버전 0의 일반 계획 이력을 만든다. 기존 이름 정책대로 중복 이름을 허용한다. 활성·검수·기록 방식 요건을 더 이상 충족하지 않는 종목이나 비활성 제조사는 신규 루틴 규칙에 따라 거부한다. 이름 기반 자동 대체, 일정 자동 배정, 승인 사건 및 공식 평가·성장·운동 기록 생성은 생략한다.
- 메모 배열은 UTF-8 기준으로 유효한 1~500 코드 포인트의 확정 텍스트를 받는다. 공백만인 값, NUL, 중복 조합, 파일의 활성 웨이트 계획에 없는 조합은 `INVALID_REQUEST`다. 메모 구조 검증은 서명 확인 여부와 관계없이 실행한다. 정상 메모는 V49 유일 키의 조건부 INSERT로 행이 없을 때만 생성한다.
- 파일 구조 및 숫자를 먼저 검사한다. 공용 참조 검증과 신규 루틴·이력·허용된 신규 메모, 가져오기 결과 저장은 한 트랜잭션에서 처리하며 실패하면 모든 DB 쓰기가 롤백된다. 계정 행 잠금은 세대 변경과 동시 가져오기를 보호하고 기존 메모 쓰기와 같은 잠금 순서를 사용한다.
- 응답 유실 또는 재시도에서는 같은 `requestId`, 같은 `dataGeneration`, 같은 파일을 보낸다. 서버는 인증 계정·현재 세대·요청 UUID와 정규화한 파일의 SHA-256을 대조하고 최초 저장 결과를 반환한다. 이후 루틴의 이름·버전, 논리 삭제 상태 또는 메모가 달라져도 최초 결과를 반환한다. 같은 UUID를 다른 파일로 쓰면 409 `ROUTINE_IMPORT_REQUEST_CONFLICT`다. 사용자가 의도적으로 다시 가져오면 새 UUID를 발급하고 성공 후 현재 계정의 일반 루틴 목록을 재조회한다.

### 메모 증명 및 오류

서버는 고유 계정 UUID와 정규화한 v1 파일 내용(메모 포함 및 증명 필드 제외)을 용도 구분 HMAC-SHA256으로 서명한다. 파일에는 URL-safe Base64 서명만 기록한다. UUID, 이메일, 데이터 세대, 서명 키나 로그인 자격은 파일에 넣지 않는다. 속성 순서와 JSON 포맷 공백은 정규화하며 배열과 텍스트의 내용은 검증에 포함한다. 동일 계정의 운동 데이터 초기화 후에도 현재 세대로 가져올 수 있다. 탈퇴 후 같은 이메일이나 Google 계정으로 재가입하면 신규 UUID가 발급되어 이전 계정의 서명은 확인되지 않는다.

서버 설정 `ROUTINE_SHARE_HMAC_KEY`에 디코딩 후 32바이트 이상의 독립 Base64 비밀을 넣고 같은 환경의 서버 인스턴스가 같은 값을 사용한다. 지속적으로 동일 값을 사용해야 이전 파일도 확인할 수 있다. 유효 키가 없을 때 내보낼 확정 메모가 있으면 503 `ROUTINE_MEMO_PROOF_UNAVAILABLE`이며, 메모가 없는 내보내기는 사용할 수 있다. 유효 키 부재나 교체로 검증할 수 없는 기존 파일은 루틴만 정상적으로 가져온다.

| HTTP | 코드 및 처리 |
| --- | --- |
| 400 | `INVALID_REQUEST` 형식·배열·계획값·조합 검증 실패, 비활성 제조사·유산소 신규 선택 등. `UNSUPPORTED_ROUTINE_FILE`은 지원하지 않는 format 또는 정수 버전. |
| 401 / 403 | 기존 `AUTHENTICATION_REQUIRED` / `CSRF_INVALID` 처리 사용. |
| 404 | 내보내기 `ROUTINE_NOT_FOUND`, 가져오기 `EXERCISE_NOT_FOUND`는 신규 선택할 수 없는 표준 웨이트 참조. |
| 409 | `DATA_GENERATION_MISMATCH`, `ROUTINE_IMPORT_REQUEST_CONFLICT`, `DELOAD_ACTIVE_PERIOD`, 기존 `WRITE_CONFLICT` 등. 세대가 다르면 이전 확인 요청을 새 세대에 자동 제출하지 않는다. |
| 413 | `ROUTINE_FILE_TOO_LARGE`. 요청 또는 다운로드 파일이 크기 상한을 초과했다. 작은 묶음으로 다시 선택할 수 있다. |
| 503 | `ROUTINE_MEMO_PROOF_UNAVAILABLE` 또는 기존 `WORKOUT_DATA_UNAVAILABLE`. |

## 요청 DTO

POST의 필수 필드:

```text
{id, dataGeneration, name, weightPlacements: WeightNew[], cardioPlacements: CardioNew[]}
WeightNew = {id, standardExerciseId, manufacturerId:UUID|null, loadType:LoadType|null, setCount, minReps, maxReps, initialWeightKg}
CardioNew = {id, plan: CardioPlan}
```

PUT의 필수 필드:

```text
{dataGeneration, expectedVersion, name, weightPlacements: WeightInput[],
 cardioPlacements: CardioInput[], weightApprovals: Approval[]}

WeightInput NEW = {mode:"NEW", ...WeightNew}
WeightInput EXISTING/RESTORE = {mode:"EXISTING"|"RESTORE", id, manufacturerId:UUID|null, loadType:LoadType|null, setCount, minReps, maxReps}
CardioInput = {mode:"NEW"|"EXISTING"|"RESTORE", id, plan: CardioPlan}
Approval = {placementId, nextApprovedWeightKg, occurredAt}
```

POST·PUT은 선택 `tag`를 함께 받는다. 허용 태그는 PUSH, PULL, LEGS, FRONT, BACK, FULL, UPPER, LOWER, CARDIO, MIXED 또는 null이다. PUT에서 생략하면 저장값을 유지한다.

DELETE는 `{dataGeneration, expectedVersion}`를 받는다.

`DELETE /api/v1/routines`는 `{dataGeneration, routines: [{id, expectedVersion}]}`를 받는다. 대상은 하나 이상이며 UUID가 중복될 수 없다. 현재 계정과 운동 세대의 모든 대상에 대해 버전과 삭제 가능 여부를 확인한다. 하나라도 충돌하면 전체가 롤백된다. 응답이 유실되면 동일한 대상과 버전으로 재시도한다. 전체가 요청한 버전의 다음 버전에서 논리 삭제된 상태라면 204를 반환하고 이력을 추가하지 않는다. 삭제된 대상과 살아 있는 대상이 섞인 요청은 버전 충돌로 거절한다. 공개 DEMO의 일반 루틴 삭제 제한은 일괄 경로에도 적용한다.

두 구성 배열과 승인 배열의 누락·null은 400이다. 빈 배열은 명시 입력이다. 최종 웨이트+유산소가 최소 하나 있어야 한다.
배열 순서가 저장 순서이며 position을 입력받지 않는다. 제출된 전체 구성에서 빠진 기존 활성 배치는 논리 삭제한다.
배치 ID는 요청의 두 배열 전체에서 중복될 수 없다. 같은 표준 운동을 여러 번 배치할 수 있으며 각 배치 ID·승인 계보는 독립이다.
EXISTING/RESTORE에는 표준 운동 ID·최초 중량·현재 승인 중량을 입력할 수 없다. 종목 교체는 제거+NEW다.
RESTORE는 같은 사용자·세대·루틴의 지정된 삭제 ID만 허용한다. 활성 ID를 RESTORE로 보내거나 삭제 ID를 EXISTING으로 보내면409다.
복원 시 계획 세트/목표 또는 유산소 계획은 명시 입력대로 적용하되 최초·승인 중량은 보존한다.

Approval 대상은 최종 구성에 포함된 EXISTING/RESTORE 웨이트다. NEW에는 최초 중량을 입력한다.
동일 대상의 중복 승인 입력은400이며, 삭제되는 배치를 승인할 수 없다.
occurredAt은 사용자가 루틴 저장으로 승인한 UTC 시각(`YYYY-MM-DDTHH:mm:ss[.SSS]Z`, 소수초 최대3자리)이다. 서버 recordedAt과 별도로 보존하며 충돌 우선순위에 사용하지 않는다.

CardioPlan의 모든 필드:

```text
{kind:"TREADMILL"|"BIKE"|"OUTDOOR"|"STAIRS"|"OTHER", name, targetSeconds,
 targetDistanceKm:Decimal|null, intensity:{mode:"SPEED"|"PACE",value:Decimal}|null,
 inclinePercent:Decimal|null, resistance:Decimal|null,
 activityId?:UUID, standardExerciseId?:UUID, heartRateBpm?:Range|null, cadence?:Range|null}
Range = {min:Integer|null, max:Integer|null}
```

STAIRS의 계단 오르기와 스텝밀은 각 표준 운동 UUID·이름과 동일한 WALKING 활동 UUID를 사용한다. 목표 시간은 필수이며 목표 심박수 범위는 선택이다. 다른 목표값은 기존 STAIRS 제약을 적용한다. 루틴 JSON은 현행 v1을 사용한다. [카탈로그 선택 계약](standard-exercise-catalog.md#일반-카탈로그와-유산소-선택)

## 장비 선택과 보존

루틴 상세의 웨이트 배치는 비활성 운동을 포함하여 표준 UUID의 `loadSemantics`를 반환한다. 새 배치, 수정, 조합 변경과 JSON 가져오기는 ASSISTANCE에서 STACK만 허용한다. 조합 키와 루틴 JSON v1은 유지하며 파일에 부하 의미를 추가하지 않는다. 서버가 파일의 표준 UUID를 조회해 검증하며 ASSISTANCE의 `startingWeightKg`는 보조 중량이다. 0kg과 양수 kg에 기존 입력 범위와 정밀도를 적용한다.

LoadType은 PLATE/STACK/DUMBBELL/BODYWEIGHT 또는 JSON null만 허용한다. manufacturerId/loadType은 NEW·EXISTING·RESTORE 모두 필수 nullable 키다. 표준 UUID는 공용 카탈로그를 참조하며 개인 정의 UUID를 받지 않는다. NEW는 [신규 웨이트 선택 조건](standard-exercise-catalog.md#일반-카탈로그와-유산소-선택)을 충족한 SETS_REPS 표준 운동을 사용한다. 이미 저장된 배치는 표준 운동의 활성·검수 상태가 이후 바뀌어도 편집·RESTORE·START할 수 있다.

제조사 신규 선택은 활성 카탈로그 ID를 사용한다. 현재 배치에 보존된 제조사 ID는 비활성화 후에도 동일 값의 저장·복원을 허용한다. EXISTING·RESTORE에서 별도 제조사나 부하 방식으로 변경하면 400 `INVALID_REQUEST`다. 최종 조합이 원본과 다르면 원배치를 제외하고 새 UUID의 NEW 배치를 보낸다. 서버는 제출된 최종 배치 ID와 모드를 검증한다. 저장 전 선택 이력은 받지 않으므로 원복 시 기존 ID 유지 여부는 PWA에서 결정한다. 오늘만 변경은 세션의 적용 계획과 별도 평가 계약을 따른다.

## 수치 계약 — 이번 사용자 승인으로 확정

decimal은 JSON 문자열·Java BigDecimal·PostgreSQL NUMERIC(20,6)이다. 정규형은 `0`, `61.3`, `0.000001`처럼 지수·부호+·선행0·불필요한 후행0 없는 평문이다.
JSON 숫자·음수/음수0·NaN/Infinity·공백·소수점6자리 초과는400이다. UI 초안 정규화는 제출 전 수행하며 서버는 반올림하지 않는다.
API에서 먼저 범위·scale을 검증하여 DB NUMERIC의 암묵적 반올림에 의존하지 않는다. 실제 수행·환산값을 계획에서 생성하지 않는다.

| 값 | 범위 |
|---|---|
| initialWeightKg, nextApprovedWeightKg | 0~1000 kg |
| setCount | JSON 정수 1~100 |
| minReps, maxReps | JSON 정수 1~999, minReps≤maxReps |
| targetSeconds | JSON 정수 1..86400초 |
| targetDistanceKm | 0.001~500 km 또는 null |
| SPEED | 0.1..100km/h |
| PACE | 0.1~60분/km |
| inclinePercent | 0..50 또는null, TREADMILL만 |
| resistance | 1~100 또는 null, 실내 BIKE만, 소수 허용 |
| heartRateBpm | 1~250 정수, 선택 범위 |
| cadence | 1~300 정수, TREADMILL/BIKE/OUTDOOR의 선택 범위 |

거리·강도와 케이던스는 TREADMILL/BIKE/OUTDOOR에서만 허용한다. 심박·케이던스의 두 경계는 개별 nullable이고 모두 있으면 min≤max다. 부적합 값을 자동 제거하지 않는다.
분→정수 초 변환은 기존 UI 정책의 책임이다. 서버는 정수 초만 받는다. planned setCount/min/max 크기에 비례한 예정 세트 생성·반복은 없다.

## 응답

목록은 `{userId,dataGeneration,routines}`다. 각 요약의 `id,name,version,tag,createdAt,firstCardioExerciseName`와 `scheduleSummary`를 사용한다. `scheduleSummary`의 `weightExerciseCount,cardioExerciseCount,plannedWeightSets,representativeExerciseNames`는 홈의 일정 표시용이다. 선택한 루틴의 계획 상세는 별도 GET을 읽고 START에서 최종 조건을 확인한다. [응답 DTO](../../src/main/java/com/overload/overload_server/routine/RoutineResponses.java)

상세/삭제 후보는 `{userId,dataGeneration,id,version,name,weightPlacements,cardioPlacements,tag,createdAt}`다.
웨이트 항목은 `{id,standardExerciseId,exerciseName,manufacturerId,loadType,setCount,minReps,maxReps,initialWeightKg,approvedWeightKg,deletedAt}`다.
유산소 항목은 `{id,plan:CardioPlan,deletedAt}`다. 정상 상세의 deletedAt은null이다.
두 배열은 position·UUID 오름차순이다. 삭제 후보에는 보존된 계획·중량·삭제 시각을 반환하며 이름으로 후보를 자동 선택하지 않는다.
승인값은 서버 응답으로 확인한다. 응답은 Entity가 아닌 DTO이며 decimal·counter의 문자열 정밀도를 유지한다.

## 중복·버전·트랜잭션

- POST는 고정 UUID로 생성하고 version=0이다. UUID 점유·삭제 ID 재사용은409다. 동시 PK 경쟁도409이며 덮어쓰지 않는다. 응답 유실 후 고정 UUID GET으로 확인한다.
- PUT은 현재 기대 버전이 먼저 일치해야 한다. 이전 버전의 동일 본문도409다. 영구 영수증을 보관하지 않는다.
- 현재 버전의 실제 무변경 PUT은200이며 version/updated_at/승인 사건을 바꾸지 않는다.
- 실제 변경은 여러 자식/승인 변경이 있어도 부모 version을 정확히1 올린다. 복원·논리 제거도 변경이다.
- DELETE는 활성 루틴에서 버전을 확인하고 논리 삭제+version1 증가. 본인 현재 세대의 이미 삭제된 루틴은204, 추가 변경 없음. GET/PUT은404다.
- 버전 overflow는409 WRITE_CONFLICT이며 전체 롤백한다. 자동 재시도·자동 병합은 없다.

단일 workoutTransactionManager/JPA 트랜잭션 안에서 소유자→루틴→종목 UUID 순 잠금으로 처리한다. G1부터 PUT/DELETE는 START와 직렬화하기 위해 users FOR UPDATE를 먼저 사용하고, 쓰기 격리 수준은 READ_COMMITTED다. 신규 POST는 기존 users FOR SHARE를 유지한다. routine FOR UPDATE 및 자식 변경·사건·부모 버전의 원자성은 유지한다.
루틴 version은 행 잠금 아래 서비스가 한 번 증가시키는 단일 카운터다. 이 Entity에는 @Version을 추가하지 않아 수동 증가와 이중 적용되지 않는다. 기존 종목/설정 @Version은 유지한다.
부분 UNIQUE의 순서 교환은 겹치지 않는 양수 임시 위치로 flush 후 최종 위치로 저장한다. 숫자 overflow를 검사하며 임시 상태가 별도로 커밋되지 않는다.
조회는 기존과 같은 readOnly REPEATABLE_READ 트랜잭션에서 소유자·세대·DTO 전체를 일관되게 완성한다.

신규 배치는 최초·승인 중량을 같은 값으로 초기화하되 두 컬럼을 구분하며 최초값은 이후 변경하지 않는다.
명시 승인에서 값이 달라질 때만 이전/다음 승인 중량·당시 이름·사용자 발생 시각·서버 기록 시각·ROUTINE_EDITOR 출처를 불변 사건으로 기록한다.
동일 값·복원만으로는 사건이 없으며 루틴 화면 승인은 이미 시작한 세션의 상태를 변경하지 않는다.

## 보존 및 후속 세션 경계

루틴 삭제는 부모 deleted_at만 설정하며 자식·승인 사건은 보존한다. 활성 여부에는 부모 삭제도 포함한다.
FK에는 기록 삭제 cascade가 없다. 승인 사건은 Hibernate Immutable 및 모든 필드 updatable=false이며 update/delete API가 없다.
출처 UUID·최초/승인 중량은 유지한다. 미래 세션은 새 세션 종목 ID와 출처 배치 ID를 구분하고 시작 당시 전체 계획을 복사해야 한다.
START는 같은 users→routine 잠금 순서와 users FOR UPDATE/routine FOR SHARE, READ_COMMITTED 쓰기 트랜잭션에서 읽기·InitialPlan·세션 생성을 원자 처리한다. 경합 실패는 전체 실패로 처리한다. 구현 범위는 [세션 계약](workout-sessions.md)을 따른다. 루틴과 세션 모두 V17 단일 표준 계약을 사용한다.
루틴 version을 공식 비교 계보에 추가하거나 이름/순서 변경으로 과거 수행을 수정하지 않는다.

2B의 [주간 일정·계획 이력 계약](weekly-schedule.md)에 따라 생성·실제 편집·명시 승인·세션 승인 반영·삭제의 최종 계획을 같은 트랜잭션의 `routine_plan_history`에 기록한다. 무변경 쓰기는 이력을 늘리지 않는다. 논리 삭제는 모든 저장 프리셋에서 해당 루틴의 배정을 해제하고, 영향을 받은 프리셋 버전을 갱신한다. 활성 프리셋 배정이 달라지면 실제 적용 이력도 함께 추가한다. 첫 예정 START/이미 지난 날짜의 계획과 실제 기록을 지우지 않는다. 이력 또는 일정 기록 실패 시 루틴 삭제도 롤백한다. 원래 세션 InitialPlan·승인 사건·현재 승인 중량 계약은 유지한다.

## 오류

본문은 `{code}`뿐이다. 401 AUTHENTICATION_REQUIRED와403 CSRF_INVALID/ACCESS_DENIED는 기존 Security 처리를 유지한다.
400 INVALID_REQUEST, 404 ROUTINE_NOT_FOUND/PLACEMENT_NOT_FOUND/EXERCISE_NOT_FOUND, 409 DATA_GENERATION_MISMATCH/ROUTINE_VERSION_CONFLICT/ROUTINE_ID_CONFLICT/PLACEMENT_ID_CONFLICT/PLACEMENT_STATE_CONFLICT/ACTIVE_SESSION_EXISTS/WRITE_CONFLICT를 사용한다.
소유권 없는 대상은 미존재와 같은404다. 사전 조회 뒤의 동시 PK/UNIQUE 경쟁·교착·직렬화 충돌은409 WRITE_CONFLICT다.
확인된 연결·timeout 오류는503 WORKOUT_DATA_UNAVAILABLE, 예상 밖 실패는500 WORKOUT_DATA_WRITE_FAILED다. SQL/예외 원문은 본문에 노출하지 않는다.
405/415 등 프로토콜 오류와 필터·컨테이너 경계 전체를 code-only로 보장하지 않는다.

## DB 적용 상태

V11은 위 네 테이블만 추가하며 V1~V10을 수정하지 않는다. 기존 계정·종목·설정 재시드나 변환은 없다.
V11 구현 당시 검증 대상은 격리 Testcontainers PostgreSQL뿐이었다. 이후 개인 로컬 V11 적용·기존 데이터 보존은 사용자 확인 사항이다. 신규 V12는 개인 로컬에 적용하지 않으며 실제 DB 대상 앱을 실행하지 않는다.

위 적용 설명은 V11 단계 당시 기록이다. 이후 V17 적용/V18~V22 미적용이라는 마지막 보고가 있으며6A에서는 개인 DB 상태를 재확인하지 않았다. [DB 안내](../engineering/local-postgresql.md)에 따라 격리 migration 검증과 실제 DB 적용 승인을 구분한다.
## T02-B V23 추가 계약 (2026-11-06)

- 기존 루틴 CRUD endpoint, 사용자 소유권, dataGeneration, expectedVersion, CSRF와 트랜잭션을 유지한다.
- 생성/수정 요청에 nullable `tag`를 추가한다. 허용값은 PUSH/PULL/LEGS/FRONT/BACK/FULL/UPPER/LOWER/CARDIO/MIXED 하나다. 생성 생략은 null, 수정 생략은 기존값 보존, 명시 null은 해제다. 잘못된 값은400이며 추정/기본 태그를 부여하지 않는다.
- 목록/상세에 `tag`, 기존 저장 시각 `createdAt`을 응답한다. 목록은 created_at DESC, id DESC이며 수정일로 정렬하지 않는다. 과거 저장된 계획 이력에 필드를 백필하지 않는다.
- V33 이후 신규 유산소 배치는 선택 API에서 받은 `standardExerciseId` 및 `activityId`를 Plan에 함께 전송한다. 서버가 현재 공개 상태, CARDIO 기록 방식, 활성 설정, 측정 종류와 표준 운동명을 검증한다. 기존 배치 편집·복원은 저장된 식별과 당시 이름을 유지한다. 새 종목을 선택하려면 기존 배치를 제거하고 새 ID로 추가한다.
- 기존 Plan의 표준 UUID와 활동 ID는 없을 수 있다. 없던 키는 응답에서 생략하며 저장된 기존 계획에 ID를 추정해 채우지 않는다.
- 카탈로그는 RUNNING/WALKING/CYCLING과8개 세부 종목 관계를 저장한다. 기존 배치ID/세션ID는 독립적이다. 기존 종목을 이름으로 매핑하거나 과거 기록·snapshot/hash를 다시 쓰지 않는다.
- V23은 routines.tag와 routine_cardio_placements.activity_id의 nullable 추가 및 독립 catalog 테이블/관계만 추가한다. V1~V22 이력은 변경하지 않는다. 현재 적용은 격리 보존 검토 DB만이며 개인/운영 DB에는 적용하지 않는다.
- 루틴과 Weekly Schedule은 별도 API다. UI는 루틴 성공/일정 실패를 알리고 고정 요청·expectedVersion·현재 assignments로 일정만 확인/재시도한다. 다른 버전의 일정을 자동 병합하지 않는다. G2의 저장 즉시 적용과 ROUTINE-03 교체 확인을 사용한다.

## G1 원본 관리 보호 (2026-11-06)

현재 세대 ACTIVE 세션의 sourceRoutineId와 같은 원본에 대해 실제 종목 추가/제거/복원/순서·세트/반복 목표·장비·유산소 계획 변경과 논리 삭제를409 ACTIVE_SESSION_EXISTS로 거절한다. 다른 원본의 구성 관리나 신규 루틴 생성은 이 guard로 막지 않는다. 다만 다른 루틴 삭제가 최신 주간 배정의 제외를 발생시키면 같은 ACTIVE 주간 일정 guard로409이며, 삭제·계획 이력도 함께 롤백한다. 배정에 영향 없는 다른 루틴 삭제는 허용한다. 이름/태그만 변경하거나 구성 no-op/승인 중량만 처리하는 요청은 기존 계약대로 허용한다. 실제 구성 변경과 승인을 함께 보내면 전체 요청을 롤백한다. 먼저 소유권·세대·expectedVersion을 검증하며, stale 버전은 no-op에도 충돌한다.

세션 만료는 기존 expiry·세션 접근 경로가 확정한다. 루틴 관리 API에는 별도 만료나 다른 기기의 상태 감지를 추가하지 않는다. 일정 즉시 적용과 과거 이력의 경계는 [주간 일정 계약](weekly-schedule.md)을 확인한다.

## G5-1 ACTIVE 기간 보호

[디로딩 기간 계약](deload-periods.md)의 ACTIVE 기간과 COMPLETED 당일에는 루틴 생성·수정·삭제를 409 DELOAD_ACTIVE_PERIOD로 차단한다. 읽기와 기존 확정 요청의 무변경 ACK는 유지한다. 기간 시작과 일반 쓰기는 기존 사용자 잠금으로 직렬화하며 [G5-2 임시 계획](deload-periods.md#임시-계획-관리--g5-2)은 별도 저장하고 일반 루틴 목록을 변경하지 않는다. 완료 다음 로컬 날짜 또는 무수행 취소 직후에 일반 루틴 쓰기를 재개한다. 기존 검토 DB와 서버에는 새 기능을 배포하지 않는다.

## 일반 운동 화면의 소비 확인 — 2026-11-13

PWA15a0f6b는 GET 목록/상세의 안정 배치ID·표준 운동ID·승인 중량·장비·목표를 START와 이후 세션 InitialPlan의 출처로 사용한다. 운동 중 순서·세트·추가/교체는 해당 세션 AppliedPlan/snapshot에 저장하며 루틴 PUT을 몰래 호출하지 않는다. 명시 진행 중량 승인은 기존 세션 승인 요청/결과와 충돌 해결 계약을 재사용한다. 제조사별 표준 운동 복제가 아니라 배치의 manufacturerId/loadType을 사용한다. 기존 DTO·nullable·버전·오류는 이 문서가 소유하며 이번 연동에서 새 루틴 엔드포인트/스키마를 만들지 않았다. [세션 소비](workout-sessions.md#일반-운동-pwa-소비-확인--2026-11-13)

### 2026-11-16 조합 왕복 편집의 추가 코드 확인 — 정책 3-4

2026-12-06 소스에서는 저장 전 조합을 되돌리면 PWA가 원배치의 ID·승인 문맥을 복원한다. 다른 조합의 최종 저장은 NEW 배치다. [원조합 복원 코드](../../../overload-pwa/src/features/workout-online/routine-weights.ts) · [후속 검증 기록](../../../overload-pwa/docs/engineering/frontend.md#o03-routine-equipment-status)

**2026-12-02 소스 재대조 당시 차이.** RoutineForm의 EquipmentFields.onChange는 장비를 A→B로 변경할 때 NEW ID·승인 문맥으로 전환한다. 저장 전 B→A로 돌려도 최초 배치 ID와 비교해 복원하는 처리가 없고, routine-weights.updatedWeights는 approvedWeightKg=null인 초안을 NEW로 제출한다. 최초 중량을 입력해 저장하면 최종 조합이 원래와 같아도 불필요한 NEW가 될 수 있다. 전체 폼 취소 시 원본을 보존하는 동작은 별개다. 당시 브라우저 요청·응답 및 저장 검증은 별도 후속이었다.

근거: [RoutineForm](../../../overload-pwa/src/features/workout-online/RoutineForm.tsx), [updatedWeights](../../../overload-pwa/src/features/workout-online/routine-weights.ts).
