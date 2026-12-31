# 운동 계정 설정과 기구 세팅 메모 API

운동 진행과 기록 쓰기는 [운동 세션](workout-sessions.md), 루틴 편집은 [루틴 관리](routine-management.md)가 담당한다. 이 문서는 로그인 계정의 운동 설정과 조합별 메모를 정의한다.

<a id="patch-apiv1workout-settings"></a>

## GET·PATCH /api/v1/workout-settings

두 메서드는 세션에서 소유자와 현재 데이터 세대를 확인하며 query를 허용하지 않는다. GET은 본문 없이 설정 전체를 읽는다. PATCH는 JSON과 [세션 CSRF 헤더](../engineering/security-session.md)를 요구한다. 성공은 모두 200, `Cache-Control: no-store`와 같은 응답 형식이다.

```json
{
  "userId": "11111111-1111-4111-8111-111111111111",
  "dataGeneration": "0",
  "version": "0",
  "rest": [
    {"minReps": 1, "maxReps": 10, "seconds": 180},
    {"minReps": 11, "maxReps": 12, "seconds": 150},
    {"minReps": 13, "maxReps": 15, "seconds": 120},
    {"minReps": 16, "maxReps": null, "seconds": 90}
  ],
  "restMode": "INTERVALS",
  "uniformRestSeconds": 120,
  "alerts": {"visual": "FLASH", "top": true, "bottom": true, "thresholdSeconds": 5,
             "endSound": true, "middleSound": false, "middleAtSeconds": 30, "volume": 70}
}
```

위 GET 응답은 신규 가입의 기본값이며, 전체 초기화 후에도 같은 기본값을 새 세대에 생성한다. `AccountRepository`가 이 값을 저장한다. [전체 초기화 API](workout-reset.md) `rest`는 시작 반복 횟수 순서로 나열한 구간 목록이다. 각 항목은 `minReps`, `maxReps`, `seconds`를 모두 포함한다. `uniformRestSeconds`는 모든 운동에 똑같이 쓰는 시간이고, `restMode`가 둘 중 사용할 시간을 정한다. `UNIFORM`이면 `uniformRestSeconds`, `INTERVALS`이면 `rest`를 쓴다. 사용하지 않는 쪽의 값도 저장해 둔다.

- 최소 한 구간이 필요하다. 첫 시작은 1이며 유한 구간의 끝은 시작 이상이다. 다음 시작은 이전 끝 + 1이다. 양쪽 경계는 포함되며, 빈 범위·중복·순서 오류를 거부한다.
- 반복 경계는 양의 JSON 정수로 signed 32-bit 정수 범위에서 표현한다. 마지막 항목만 `maxReps: null`이며 한 구간만 있으면 1회 이상 전체를 포함한다. 구간 개수에 별도 제품상 상한은 없다.
- `seconds`와 `uniformRestSeconds`는 0~3600의 JSON 정수다. 0초는 해당 구간 또는 모든 운동의 자동 휴식을 끈다. `restMode`는 `UNIFORM|INTERVALS`다. 문자열·소수·누락·알 수 없는 필드를 거부한다.
- `alerts.visual`은 `OFF|DIM|FLASH`, `top`·`bottom`·`endSound`·`middleSound`는 boolean, `thresholdSeconds`는 3·5·10초, `middleAtSeconds`는 20·30·60초, `volume`은 0~100 정수다.

PATCH는 음이 아닌 정수의 정규 문자열 `dataGeneration`과 `expectedVersion` 및 변경할 설정을 요구한다. `rest`를 보내면 배열 전체를 검증하고 교체한다. 생략하면 저장된 배열을 유지한다. `restMode`와 `uniformRestSeconds`도 보낸 것만 바꾼다. `alerts`는 보낸 필드만 수정한다. `maxReps`의 마지막 구간을 제외한 명시적 null과 알 수 없는 필드는 거부한다. 추가·삭제·경계 변경은 PWA 초안에서 처리하고 저장 시 한 번의 PATCH로 적용한다.

예를 들어 신규 계정에서 1~7회는 0초, 8회 이상은 90초로 저장한다.

```json
{
  "dataGeneration": "0",
  "expectedVersion": "0",
  "rest": [
    {"minReps": 1, "maxReps": 7, "seconds": 0},
    {"minReps": 8, "maxReps": null, "seconds": 90}
  ]
}
```

성공한 PATCH와 이어지는 GET의 응답은 다음과 같다.

```json
{
  "userId": "11111111-1111-4111-8111-111111111111",
  "dataGeneration": "0",
  "version": "1",
  "rest": [
    {"minReps": 1, "maxReps": 7, "seconds": 0},
    {"minReps": 8, "maxReps": null, "seconds": 90}
  ],
  "restMode": "INTERVALS",
  "uniformRestSeconds": 120,
  "alerts": {"visual": "FLASH", "top": true, "bottom": true, "thresholdSeconds": 5,
             "endSound": true, "middleSound": false, "middleAtSeconds": 30, "volume": 70}
}
```

계정 세대 확인, 설정 행 잠금, 예상 버전 비교와 저장을 한 트랜잭션에서 처리한다. 검증이나 저장이 실패하면 설정 전체를 보존한다. 실제 변경 후에만 버전이 증가한다. 현재 버전의 동일한 값은 그대로 반환하고 오래된 버전은 `409 WRITE_CONFLICT`를 반환한다. 충돌 시 최신 GET으로 버전을 확인하고 초안과 비교한 뒤 명시적으로 다시 저장한다.

자동 휴식은 PWA 세트 완료 시점에 정한다. `UNIFORM`이면 `uniformRestSeconds`를, `INTERVALS`이면 현재 계획의 목표 반복 상한 `plan.maxReps`가 속한 구간의 시간을 쓴다. 위 설정에서는 상한 7회에 0초, 8회에 90초가 적용된다. 이미 시작한 타이머는 시작 때 계산한 종료 시각을 사용한다. [저장 구조](../database/schema.md#user_workout_settings) · [PWA 구현](../../../overload-pwa/docs/engineering/frontend.md#87-v09-적용-범위와-구현-상태)

| HTTP | code | 조건 |
| --- | --- | --- |
| 400 | INVALID_REQUEST | query, GET 본문, 잘못된 PATCH 필드·형식·범위 |
| 401 | AUTHENTICATION_REQUIRED | 인증 또는 현재 계정 확인 실패 |
| 403 | CSRF_INVALID / ACCESS_DENIED | 보안 경계에서 거부 |
| 409 | DATA_GENERATION_MISMATCH | PATCH의 데이터 세대 불일치 |
| 409 | WRITE_CONFLICT | PATCH의 예상 버전 불일치. 최신 설정을 다시 조회한다. |
| 500 | WORKOUT_SETTINGS_MISSING | 현재 계정·세대의 설정 행 누락 |
| 500 | WORKOUT_DATA_READ_FAILED / WORKOUT_DATA_WRITE_FAILED | 예기치 않은 DB 읽기·쓰기 실패 |
| 503 | WORKOUT_DATA_UNAVAILABLE | 일시적 DB 접근 실패 |

## GET·PUT /api/v1/exercise-combination-memos/{exerciseId}

표준 운동 UUID와 선택적 query `manufacturerId`·`loadType`으로 조합을 식별한다. `loadType`은 `PLATE`, `STACK`, `DUMBBELL`, `BODYWEIGHT` 중 하나다. 각 query의 생략은 조합에서 NULL을 뜻한다. GET은 본문 없이 현재 계정·세대의 `{userId,dataGeneration,text,version,updatedAt}`을 200으로 반환한다. 최초 미저장은 `text: null`, `version: "0"`, `updatedAt: null`이다.

PUT은 CSRF와 JSON `{dataGeneration,writerId,writerRevision,text}`를 요구한다. `writerId`는 UUID, `writerRevision`은 양의 정수 문자열이고 `text`는 최대 500 유니코드 코드포인트다. null과 공백만 있는 문자열은 삭제로 정규화한다. 성공은 GET 필드에 `outcome`을 더한다. 새 writer 또는 높은 writer revision은 `APPLIED`다. 같은 writer·revision과 동일한 정규 본문은 `CONFIRMED`, 낮은 revision은 `SUPERSEDED`로 현재 응답을 반환한다. 같은 revision에 다른 본문은 409 `MEMO_REVISION_CONFLICT`다. 세대 불일치 409, 운동·제조사 미확인 404(`MEMO_EXERCISE_NOT_FOUND`, `MEMO_MANUFACTURER_NOT_FOUND`), 잘못된 입력 400을 공통 오류 본문 `{code}`로 반환한다. 응답은 no-store다. [메모 테이블과 writer](../database/schema.md#exercise_combination_memos) · [요청 파서](../../src/main/java/com/overload/overload_server/workout/CombinationMemoRequests.java) · [저장 및 결과](../../src/main/java/com/overload/overload_server/workout/CombinationMemoService.java)

## 개인 운동은 만들 수 없음

`POST /api/v1/exercises`와 `PATCH /api/v1/exercises/{id}`는 없으며 Security가 403으로 막는다. 운동은 [표준 카탈로그](standard-exercise-catalog.md)에서 고른다.
