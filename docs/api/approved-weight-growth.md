# 공식 승인 중량 성장 API

C-02/F-01부터 표준 운동 한 종목의 모든 공식 승인 사건을 조회한다. 2026-12-26부터 배치별 [첫 운동 기록](#첫-운동-기록)을 시작점으로 함께 반환한다. 공식 승인값은 루틴 배치별로 저장하며 제조사와 부하 방식이 바뀌어 새 배치를 만들 때에도 각 배치의 승인 이력을 보존한다. 성장 API는 `progress_change_events`를 배치 FK로 연결하여 종목 ID를 구한다. 현재 루틴 목록이나 배치의 활성 상태는 조회 조건에 들어가지 않는다.

## 공통 계약

쿠키 인증의 본인과 현재 데이터 세대를 사용한다. 응답은 `Cache-Control: no-store`와 요청 ID를 전달한다. GET body, 미지정·중복 query, 클라이언트 소유자·세대 입력은 400이다. `period=1|3|6|all`과 유효한 IANA `timeZone`이 필수다. 기간은 요청 시간대의 오늘에서 달력 1/3/6개월 전 00:00 이상, 다음 날 00:00 미만이다. 전체는 하한이 없다. 사건 발생 시각 `occurred_at`을 적용하고 서버 기록 시각은 별도로 전달한다.

공통 응답 필드는 `userId,dataGeneration,period,range:{fromDate,toDateExclusive,timeZone}`이다.

## GET /api/v1/statistics/growth/exercises

선택 query는 `q`, `offset`, `groupCode`다. 선택 기간에 공식 사건이나 첫 운동 기록이 있는 종목만 반환한다. 당시 기록의 운동 이름, 현재 표준 이름과 별칭을 정규화해 부분 검색한다. `%`와 `_`는 문자 그대로 처리한다. 부위는 검수된 `reviewed_region_code`를 사용하며 `OTHER`에는 미분류가 포함된다. 전체 부위는 `groupCode`를 생략한다.

`{...공통,query,offset,exercises:[{standardExerciseId,name,aliases,regionCode,primaryMuscleName,lastApprovalAt}],nextOffset}`

`primaryMuscleName`은 수행 후보와 같게 카탈로그의 활성 PRIMARY 순서 첫 이름을 반환한다. 근거가 없으면 `null`이다. 공식 후보 자격과 성장 이력의 범위는 두 기록 보기에서 같다.

`lastApprovalAt`은 선택 기간의 마지막 승인 시각이며 첫 운동 기록만 있으면 null이다. 승인과 첫 운동 기록을 합한 최근 시각 내림차순, 종목 UUID 오름차순으로 50개씩 반환한다. 조건이 바뀌면 offset 0부터 다시 요청한다.

## GET /api/v1/statistics/growth/exercises/{standardId}

선택 query는 `cursor`다. `{...공통,standardExerciseId,loadSemantics,points,nextCursor}`를 반환한다. `points`는 `occurred_at DESC, id DESC` 순으로 최대 100건이다. 다음 페이지는 마지막 사건의 발생 시각과 ID를 경계로 읽는다. 커서는 계정·세대·종목·기간·시간대와 실제 날짜 범위에 묶인다. 범위가 바뀌거나 커서가 유효하지 않으면 400이며 첫 페이지부터 다시 조회한다. 동일 시각과 중량을 가진 별개의 사건은 각각 반환한다. UUID는 동률의 정렬 기준이다.

부하 의미는 비활성 운동을 포함해 표준 UUID에서 조회한다. 그래프 좌표와 표시 변화량은 저장된 승인 kg와 그 부호를 사용한다. ASSISTANCE는 보조 중량 감소를 향상, 증가를 난이도 완화로 표현한다.

한 사건은 `{id,placementId,routineName,previousWeightKg,approvedWeightKg,performedWeightKg,occurredAt,recordedAt,source,sessionId}`다. 루틴명은 승인 당시의 이름이며 중량은 정확한 십진 문자열이다. `source`는 `ROUTINE_EDITOR`, `WORKOUT` 또는 `FIRST_WORKOUT`이다. 승인 사건의 `performedWeightKg`는 null이다. 연결할 세션이 없거나 논리 삭제되었으면 `sessionId`는 null이다. 승인 사건 자체는 유효하게 남는다.

현재 세대에 해당 종목의 승인 이력이나 첫 운동 기록이 있고 선택 기간 안에 없으면 빈 `points`를 반환한다. 둘 다 없으면 404 `GROWTH_EXERCISE_NOT_FOUND`다. 배치 목록과 배치별 상세 경로는 폐기되었다.

## 첫 운동 기록

루틴 배치마다 그 배치로 처음 종료한 일반 운동 하나를 `source=FIRST_WORKOUT`으로 반환한다. 저장하지 않고 조회할 때 현재 유효한 기록에서 구하므로 운동 삭제와 정정이 바로 반영된다.

- 배치는 START 최초 계획의 `sourcePlacementId`로 연결한다. 종료(`FINISHED`·`AUTO_CLOSED`)했고 삭제·취소하지 않은 운동의 완료 세트만 사용하며 디로딩 운동은 제외한다.
- `performedWeightKg`는 그 운동에서 완료한 세트의 최대 중량이다. ASSISTANCE는 최소 보조 중량, BODYWEIGHT는 추가 중량을 사용한다. 배치에 정한 제조사·부하 방식과 다른 세트는 제외한다.
- `id`는 세션 운동 ID, `occurredAt`은 첫 세트 완료 시각, `recordedAt`은 운동 종료 확정 시각이다. `previousWeightKg`와 `approvedWeightKg`는 null이다.

## 공식 사건의 경계

루틴 편집에서 공식 승인값을 바꾸거나, 운동의 명시적 승인·재승인·종료 검토가 성공하여 값이 바뀌었을 때 사건이 생성된다. 초기값 설정·현재 승인값·계획값·첫 운동 기록 이후의 일반 수행 중량·당일 한정 중량·미승인 권고·디로딩 수행은 성장점에 들어가지 않는다. 기존 [루틴 승인](routine-management.md)과 [운동 승인·종료 검토](workout-sessions.md#종료-후-중량-검토와-명시-승인--v36) 계약을 적용한다. [F-01 화면 정책](../../../overload-pwa/docs/product/Overload_UI_Decision_Log_v0.9.md#c02-growth-decision)

두 조회는 workoutTransactionManager의 읽기 전용 일관된 스냅샷에서 처리한다. 사용자·세대가 바뀐 응답은 프론트가 폐기한다.
