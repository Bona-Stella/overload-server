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
  "rest": {"reps1To5Seconds": 180, "reps6To10Seconds": 150, "reps11To12Seconds": 120, "reps13PlusSeconds": 90},
  "alerts": {"visual": "FLASH", "top": true, "bottom": true, "thresholdSeconds": 5,
             "endSound": true, "middleSound": false, "middleAtSeconds": 30, "volume": 70}
}
```

위 값은 신규 계정 기본값이다. 네 휴식 구간은 현재 웨이트 계획의 목표 반복 상한 1~5, 6~10, 11~12, 13 이상으로 나뉜다. 각 값은 0~3600초 정수이고 0초는 해당 구간 자동 휴식 비활성이다. `visual`은 `OFF|DIM|FLASH`, `top`·`bottom`·`endSound`·`middleSound`는 boolean, `thresholdSeconds`는 3·5·10초, `middleAtSeconds`는 20·30·60초, `volume`은 0~100 정수다.

PATCH는 음이 아닌 정수의 정규 문자열 `dataGeneration`과 `expectedVersion`, `rest` 또는 `alerts` 아래의 변경 필드 하나 이상을 요구한다. 예를 들어 `{"dataGeneration":"0","expectedVersion":"0","alerts":{"volume":40}}`은 볼륨만 바꾼다. 생략한 필드와 객체는 유지한다. 명시적 null과 알 수 없는 필드는 거부한다. 계정 세대 확인과 설정 행 잠금, 예상 버전 비교와 저장을 한 트랜잭션에서 처리한다. 실제 변경 후 버전이 증가하며 현재 버전의 같은 값은 변경 없이 반환한다. 기기 오디오 준비와 유산소 임시 추정은 별도 클라이언트 상태다. [FRONT의 설정 사용과 휴식 앵커](../../../overload-pwa/docs/engineering/frontend.md#t035-휴식-타이머-시각효과음-알림) · [V50 저장 구조](../database/schema.md#user_workout_settings)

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

<a id="v17-현재-접근-경계"></a>

## 폐기된 개인 운동 HTTP 경계

개인 운동의 GET·생성·수정 구현은 제거했다. `POST /api/v1/exercises`와 `PATCH /api/v1/exercises/{id}`는 기존 Security에서 403으로 차단하며, 새 운동 선택은 [표준 카탈로그](standard-exercise-catalog.md)를 사용한다. V52는 비어 있던 정의 테이블을 제거했다. [현행 DB](../database/schema.md#exercise_definitions)
