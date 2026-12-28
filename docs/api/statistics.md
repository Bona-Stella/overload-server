# Statistics API — Overview

현행 통계 API는 Overview, 실제 수행 운동 검색, 선택 대상 일별 추이, 선택 프리셋 근육 계획과 [승인 성장](approved-weight-growth.md)을 제공한다. 현행 완료 판정은 최초 계획과 인정된 대체 슬롯을 적용한다. 거리 미입력은 시간 근거를 사용하며 거리 0은 명시 측정값이다. 디로딩 E/N과 과거 일정 이력은 각각의 계약을 따른다. [ST-19](../product/Overload_Statistics_and_Tracking_Design_Specification_v1.4.md#31-하루-종목-완료-기준) · [주간 일정](weekly-schedule.md) · [종료 검색](workout-sessions.md#종료-운동-목록)

## 기록 탭 조회

기록 탭은 `overview`, `trend`, `performed-exercises`에 동일한 `sessionScope=GENERAL|DELOAD`를 보낸다. 모드는 `workout_sessions.deload_period_id`의 실제 귀속을 사용한다. 범위를 생략하면 전체 실제 수행을 사용한다. 일반과 디로딩의 실제 수행 집계 산식은 동일하다. 디로딩의 계획은 날짜별 디로딩 배정을 사용하고 달성 판정은 배정 ID가 일치하는 시작 스냅샷과 실제 수행을 사용한다. 두 기록 보기의 성장 추적은 같은 공식 승인 중량 사건을 조회한다. 디로딩 Overview의 `plannedDays[].plan.weightPlacements[].approvedWeightKg`는 임시 계획에서 공식 승인값을 사용하지 않으므로 `null`일 수 있다. 일반 루틴 상세에는 확정 승인 중량 계약을 적용한다.

수행 후보는 실제 기록이 있는 후보만 반환한다. `primaryMuscleName`은 카탈로그의 활성 PRIMARY 순서에서 첫 번째 이름이며 근거가 없으면 `null`이다. 기존 별칭과 근육 이름 검색을 지원한다. `GET /api/v1/statistics/deload-record-dates`는 query와 body를 받지 않으며 `200 {userId,dataGeneration,dates}`를 반환한다. `dates`는 현재 운동 세대에서 실제 디로딩 수행이 있는 날짜를 오름차순으로 담는다. 완전 휴식의 이동과 강조는 기간 이력의 날짜를 사용한다.

`statistics.officialWorkoutMs`는 0 이상 문자열이다. 완전한 전체 시간 측정값을 합산하며 미측정 회차의 전체 시간은 0이다. 유산소 거리·속도와 계획 시간의 미측정 의미는 해당 지표 계약을 따른다.

## 수행 후보·일별 추이·선택 프리셋 계획

모두 인증된 GET, 현재 계정·세대, 본문 없음, no-store다. query는 경로별 허용 필드만 각 1개를 받는다. 잘못된 범위·UUID·필터·커서는 400 `INVALID_REQUEST`다.

| 경로 | query | 200 응답 |
| --- | --- | --- |
| `/api/v1/statistics/performed-exercises` | 선택 날짜 쌍 `fromDate,toDateExclusive`, `kind`(ALL/WEIGHT/CARDIO), `groupBy`(EXERCISE/COMBINATION), `sessionScope`(ALL/GENERAL/DELOAD), `q`, `regionCode`, `limit`(1~50, 기본 20), `cursor` | `{userId,dataGeneration,range,items,nextCursor}`. 항목은 `key,kind,standardExerciseId,name,aliases,manufacturerId,loadType,cardioActivityId,regionCode,hasMuscleInfo,primaryMuscleName,lastPerformedAt`. |
| `/api/v1/statistics/trend` | 필수 날짜 쌍과 `dimension`, 선택 `sessionScope`(기본 ALL). ALL에는 target 없음, EXERCISE/MUSCLE은 UUID, FRONT_BACK/PPL/REGION은 해당 코드 `target` 필요. | `{userId,dataGeneration,range,dimension,target,days,totals}`. 일별 `date,completedSets,volumeKg`와 기간 합계. `volumeKg`가 null이어도 `completedSets`가 `"0"`이면 PWA는 0kg으로 표시한다. 완료 세트가 있는데 null이면 계산할 중량 근거가 없는 것이다. |
| `/api/v1/statistics/weekly-muscle-plan` | `presetId` UUID 필수. | `{userId,dataGeneration,presetId,presetVersion,scheduleVersion,routineVersions,plannedSets,plannedWorkoutDays,byDimension,muscleGroupSubtotals}`. 선택 당시 현재 배정과 루틴 계획. |

일반 홈은 `performed-exercises`의 하루 날짜 범위와 `sessionScope=GENERAL&limit=1`을 사용한다. 날짜 범위는 종료 시각과 별개인 저장된 `workoutDate`에 적용한다. 인증 계정·현재 운동 세대의 삭제되지 않은 FINISHED·AUTO_CLOSED 안에서 남아 있는 웨이트 수행 세트 또는 COMPLETED 유산소를 읽는다. 조회 성공의 빈 후보 목록은 해당 날짜와 모드에서 유효한 후보를 찾지 못한 결과다. [홈 전환](../../../overload-pwa/docs/engineering/screen-transitions.md#work03-home-record-return)

수행 후보의 기본값은 날짜 제한 없음, ALL 및 EXERCISE다. 전체 운동 이력의 운동별 검색에서는 반환된 `key`를 [종료 기록 검색](workout-sessions.md#종료-운동-목록)의 `target`으로 사용한다. 기간 쌍은 지정 시 1~366일이다. 후보와 추이는 실제 유효 수행을 사용하며 최근 검색의 북마크는 계정·세대·조건에 묶인다. 전면/후면·PPL·부위·근육은 독립 기준이고, 근육별 참여·기여와 공식 총중량은 분리한다. 선택 프리셋 계획은 적용 이력이나 실제 수행량을 바꾸지 않는다. [query와 응답](../../src/main/java/com/overload/overload_server/statistics/ActivityQuery.java) · [근육 계획 DTO](../../src/main/java/com/overload/overload_server/statistics/ClassifiedSets.java)

수행 후보의 세션 범위 기본값은 `ALL`이다. `GENERAL` 또는 `DELOAD` 지정 시 서버는 후보 그룹화와 페이지 생성 전에 해당 범위의 세션으로 제한한다. 커서는 발급된 조회 범위에서만 재사용한다.

## 분류별 집계

[ST-24~31 및 4.3절](../product/Overload_Statistics_and_Tracking_Design_Specification_v1.4.md#4-근육별-세트-집계)을 적용한다.

- 전면/후면·PPL·부위는 검수된 운동 분류로 계획 세트와 실제 세트를 각각 직접 센다. 세부 근육의 기여 합을 상위 분류로 올리지 않는다.
- 세부 근육만 PRIMARY 1.0, SECONDARY 0.5의 기여를 계산한다. 참여 세트는 정수로 따로 보존한다. 총중량에는 기여율을 곱하지 않는다.
- 분류 근거가 없으면 임의 값으로 채우지 않고 미분류로 표시한다.
- 선택 프리셋의 현재 계획, 과거에 적용한 주간 계획, 실제 완료량, 디로딩 임시 계획은 서로 섞지 않는다. [프리셋 계약](weekly-schedule.md#선택-프리셋의-주간-계획-분석) · [카탈로그 분류](standard-exercise-catalog.md#세트-분석용-분류와-근육-매핑)
- 화면의 ✓/△/×/– 표시는 `achievement.displayStatus`를 사용한다. `status`, `reviewStatus`, `effectiveWorkoutDays`를 기호로 바꾸지 않는다. [표시 기준](../../../overload-pwa/docs/product/Overload_UI_Decision_Log_v0.9.md#10244-홈과-기록의-날짜별-달성-표시)

## GET /api/v1/statistics/overview

ASSISTANCE의 유효 수행은 총중량에 0kg을 기여한다. Overview·일별 추이·운동별 및 근육별 합계에 같은 규칙을 적용하며 ASSISTANCE만 수행한 총중량은 0이다. 수행 원시 kg, 세트·반복·수행 횟수, 근육과 분류, 계획 대비 달성 판정은 기존 계약을 사용한다. [제품 정책](../../../overload-pwa/docs/product/Overload_UI_Decision_Log_v0.9.md#assisted-weight-policy)

필수 query는 `fromDate=YYYY-MM-DD&toDateExclusive=YYYY-MM-DD` 두 개뿐이다. 종료일 배타 범위, 1~366일을 허용한다. 이는 조회량을 제한하는 기술 계약이며 주/월 보정 정책이 아니다. 기간 전체 성장은 별도 후속 계약이며 이 API의 366일 제한을 전체 성장 이력의 제품 제한으로 사용하지 않는다.

실제 달력 날짜를 검사하고 중복 query·미지정 query·다른 query·GET body는 400 INVALID_REQUEST다. 익명/만료는 기존 인증 경계의 401이다. 기존 읽기 오류 규약 `{code}`, Cache-Control no-store·X-Request-ID·보안 헤더를 재사용한다. DB 연결/timeout은 503 WORKOUT_DATA_UNAVAILABLE, 예상 밖 조회 오류는 500 WORKOUT_DATA_READ_FAILED이며 내부 SQL·예외를 응답에 노출하지 않는다.

인증 principal의 현재 세대에서 읽기 전용 REPEATABLE_READ로 조회한다. 세션 만료·takeover·승인·운동 동기화 시각은 바뀌지 않는다.

`hasCompletedWorkout`은 현재 계정·운동 세대의 전체 날짜와 모드에 유효한 완료 이력이 있는지 나타낸다. 수동 종료와 자동 종료 중 삭제되지 않은 세션을 포함한다. `completedSessions`는 요청 기간·`sessionScope`에서 같은 종료 조건을 충족한 세션 수다. 같은 날 여러 번 운동하면 각각 센다. 입력 기간에서 완료 회차를 찾지 못했을 때만 기존 종료 기록 인덱스를 사용하는 `EXISTS`로 전체 이력을 확인한다.

`noPlannedWorkouts`는 선택 기간에 계획이 없는 것으로 확인됐을 때 참이다. 일반 일정 등록 근거가 전혀 없는 계정, 계획일 0이 확인된 일반·디로딩 조회가 여기에 해당한다. 등록된 일정의 이력에 근거가 빠진 경우에는 거짓이며 기존 `unknownPlanDays`와 nullable 집계 규칙을 유지한다.

```text
{ statistics: StatisticsResponse,
  hasCompletedWorkout: boolean, completedSessions: integer, noPlannedWorkouts: boolean,
  effectiveWorkoutDays: Decimal|null,
  unknownPlanDays: integer, unverifiableDays: integer,
  plannedDays: [{ date, status, scheduleVersion, plan: RoutineDetail|null,
                  reviewStatus, reviewRevision,
                  achievement: { plannedExercises, completedExercises, selectedSessionId,
                                 officialFraction: {numerator,denominator}|null, displayStatus } }],
  cardioByKind: [{ kind, activeMs, distanceKm, manualDistanceKm, calculatedDistanceKm,
                  unknownSourceDistanceKm, manualRecords, calculatedRecords,
                  unknownSourceRecords, recordsWithoutDistance }],
  cardioByCategory: [{ category, activeMs, distanceKm, recordsWithoutDistance }],
  plannedCardioMs, plannedGroups, actualGroups }
```

### statistics 응답과 실제 집계

```text
userId, dataGeneration, fromDate, toDateExclusive
planCoverage, plannedWorkoutDays, routineAchievementPercent
summary: Weight
cardioActiveMs, cardioWorkoutDays
days: [{ date, weights: Weight, cardioActiveMs }]
exercises: [{ standardExerciseId, name, weights: Weight }]
cardio: [{ kind, name, activeMs, distanceKm, recordsWithoutDistance }]
officialWorkoutMs

Weight = { plannedSets, completedSets, reps, volumeLoadKg, setsWithoutVolume }
```

- 중량·거리·합계 Counter는 정확한 십진 문자열이다. 의도적으로 알려지지 않은 값은 null로 구분한다. `plannedWorkoutDays`는 정수 또는 null이다. 날짜는 ISO date, 시각은 UTC Instant다. `officialWorkoutMs`는 완전하게 측정된 회차의 합계이며 미측정 회차는 0으로 합산한다.
- 운동 귀속은 시작 시각의 계정 운동일 `workout_date`다. 본인·현재 세대의 삭제되지 않은 종료 세션과 유효 완료 수행을 집계한다. 정정과 논리 삭제는 다음 조회에 반영하며 불변 계획·종료 평가·승인 사건은 보존한다. 실제 볼륨은 중량×반복과 [맨몸 추가 부하](bodyweight-additional-load.md), 유산소 값은 [실제 측정·거리 출처](cardio-actual-measurements.md)를 따른다.
- Overview와 운동량 추이에서 맨몸 추가 중량 `"0"`은 유효한 총중량 근거다. 계산 가능한 웨이트 세트가 없는 총중량 합계는 API에서 null을 사용한다. 선택 기간 전체 총중량 카드에서만 정상 응답의 null을 `0 kg`으로 표시한다. [검수 D 결정](../../../overload-pwa/docs/product/Overload_UI_Decision_Log_v0.9.md#prelaunch-review-d)
- `plannedGroups`와 `actualGroups`는 `byDimension` 및 `unknownByDimension`을 담는다. `byDimension`의 전면/후면·PPL·부위는 검수된 운동 분류로 독립 집계한다. 근육의 참여 세트와 PRIMARY 1.0·SECONDARY 0.5 기여는 분리하며 총중량에 기여율을 곱하지 않는다. 정책과 검수의 미분류 근거는 `unknownByDimension`에서 읽는다. [응답 DTO](../../src/main/java/com/overload/overload_server/statistics/StatisticsResponse.java) · [분류 모델](../../src/main/java/com/overload/overload_server/statistics/ClassifiedSets.java)

### 날짜별 계획과 달성률

- 직접 완료 당일에 계정이 수동 복귀한 날짜는 해당 날짜의 계획을 `REST`로 표시하고 일반 주간 달성률의 예정일 분모에서 제외한다. 원본 일정 및 디로딩 실제 수행 집계는 기존 소스를 사용한다. [기간 계약](deload-periods.md#완료취소자동-종료--g5-3)

- 시작 시점의 `InitialPlan`에 부하 의미가 없는 웨이트 배치는 `plannedDays[].plan.weightPlacements[]`의 `loadSemantics`를 생략한다. 현재 루틴 상세의 확정 부하 의미와 과거 계획 스냅샷의 사실을 구별한다. 이 직렬화 규칙은 ASSISTANCE의 수행 세트 및 총중량 집계에 영향을 주지 않는다.

- 날짜별로 해당 날짜에 유효한 최신 일정 version을 찾는다. 최초 등록은 당일 즉시 적용하며 최초 등록일보다 앞선 모든 날짜와 일정을 한 번도 등록하지 않은 계정의 모든 날짜는 BEFORE_REGISTRATION으로 제외한다. 그 날짜에는 적용 계획·완료 근거가 없고 unknownPlanDays를 증가시키지 않는다. 휴식 또는 소급 계획을 만들지 않는다. UNKNOWN은 등록 이후 날짜의 일정 또는 배정 루틴의 계획 이력이 없는 경우에만 사용하며 과거 분모를 추정하지 않는다. 명시적 휴식 일정은 REST다.
- 일반 홈의 당일 기록 안내는 같은 오늘 날짜의 `plannedDays`가 `status: REST`, `plan: null`일 때 휴식일 문구를 사용한다. 시작 당시 배정 계획이 보존된 날에는 현재 등록된 루틴이나 프리셋 배정이 없어도 기록 탭을 안내한다. [홈 화면 조작](../../../overload-pwa/docs/product/ui-ux.md#31-홈--home)
- 예정일에 해당 루틴을 시작한 증거가 있으면 가장 이른 시작의 불변 InitialPlan을 그날 계획 표시/계획 세트 원본으로 사용한다. 삭제/ACTIVE 세션도 시작 계획의 증거는 유지하며 실제 수행 분자에는 기존처럼 미삭제 종료 세션만 사용한다. 시작한 세션이 없으면 당시 계획 이력의 현지 날짜 종료 이전 최신값을 사용한다. 미래/오늘 계획에는 현재 확인된 최신 자료만 반영하며 지난 날짜를 이후 편집으로 바꾸지 않는다.
- routine_plan_history는 조회 구간의 날짜별 마지막 계획과 구간 직전 기준만, 일정은 적용일별 마지막 version·구간 직전 기준·최초version1을 읽는다. 최초 이력은 같은 SQL의 UNION으로 확보하여 최근20개 편집에 의존하지 않는다. 세션/근육별 N+1 없이 추가 최대3개 고정 query를 사용한다. 적용 계획의 세트에는 **운동하지 않은 예정일**도 포함한다. 근육별 분류·중복 제거는 위의 실제 집계와 같은 기준이다.
- 완료 후보는 해당 날짜의 미삭제 FINISHED/AUTO_CLOSED 일반 세션 중 그 날짜에 유효한 일정에 배정된 루틴을 수행한 세션이다. 배정 요일과 반복 횟수는 묻지 않는다. 일정에 없는 루틴은 후보가 아니다. [결정](../../../overload-pwa/docs/product/Overload_UI_Decision_Log_v0.9.md#flexible-weekly-achievement) 각 후보의 **자기 InitialPlan**과 현재 유효 수행을 비교한다. 웨이트는 원래 슬롯 또는 ST-18이 인정하는 대체 슬롯의 유효 완료 세트 수와 최초 setCount를 비교한다. AppliedPlan 축소나 순수 추가 종목은 분자/분모를 바꾸지 않는다. 반복·승인 중량 성과 평가를 이 달성률 산식에 섞지 않는다.
- 후보별 완료 계획 종목/최초 계획 종목의 정확한 유리수를 비교하여 **단일 최고값**만 사용한다. 서로 다른 세션의 부분 세트/종목을 합치지 않는다. 예정일에 수행이 없으면 유효 운동일0이다. 휴식일에 일정의 루틴을 FULL 또는 PARTIAL로 수행하면 같은 월~일 주에서 수행이 없는 예정일 하나를 그 세션의 달성률로 채운다. 달성률이 높은 휴식일 운동부터, 앞선 예정일부터 채우며 한 번의 운동은 한 날짜만 채운다. 일정에 없는 루틴과 순수 추가 운동은 계획 분자를 채우지 않으며 실제 운동량에는 남는다. 인정된 대체는 원계획 슬롯을 채우며 분모를 늘리지 않는다. 일일 최대1과 부분 완료율(3/3=1, 4/5=0.8)을 유지한다. 유리수 합계는 BigInteger로 유지하고 표시할 때만 반올림한다.
- CARDIO는 최초 시간·거리 목표와 실제 activeMs/distance를 비교한다. 거리 미입력 시 확인 가능한 시간 기준을 적용한다. 명시한 0은 거리 비교에 사용한다. 확인된 목표 미달은 미완료이며 필요한 다른 근거가 불명확하면 UNVERIFIABLE로 남긴다. 불확실한 후보의 가능한 최고값이 확실한 최상 후보를 넘지 못하면 그날은 확실한 결과를 사용할 수 있다.
- 채움은 조회 기간과 관계없이 온전한 주를 읽어 판정하고 집계만 조회 기간으로 제한한다. 월간과 주간 조회의 같은 날짜는 결과가 같다. 매 조회 시 다시 계산하며 별도로 저장하지 않는다.
- `achievement.displayStatus`의 `MADE_UP`은 미수행으로 검사된 예정일이 같은 주의 휴식일 운동으로 채워진 상태다. 아직 검사되지 않은 예정일은 `SCHEDULED`를 유지한다. 휴식일 운동은 `status: REST`, `plan: null`을 유지하고 `displayStatus`를 FULL 또는 PARTIAL로 반환한다. 부분 기준에 못 미친 휴식일 운동은 REST로 둔다.
- `achievement.performedRoutine`은 선택된 세션의 루틴 `{id,name,tag}`이며 선택된 세션이 없으면 null이다. `plan`은 배정된 루틴을 유지하므로 둘이 다를 수 있다. 계획 세트와 근육별 계획은 `plan`을 기준으로 한다.
- plannedDays.status는 UNKNOWN/BEFORE_REGISTRATION/REST/PLANNED/UNVERIFIABLE/PENDING이다. PENDING은 해당 날짜 ACTIVE의 판정 대기이며 unverifiableDays에 포함한다. PENDING과 UNVERIFIABLE에서 plannedExercises는 계획 종목 수를 유지하며, 완료 후보가 있으면 선택 후보의 InitialPlan 종목 수를 사용한다. 판정 대기 또는 확인 불가를 나타낼 때 `achievement`의 완료 수치나 공식 분수가 null일 수 있다. 표시 계획과 최고 후보의 InitialPlan 버전이 다른 같은 날짜의 경우, plan은 최초 시작 계획, plannedExercises/completedExercises/selectedSessionId는 최고 후보의 최초 계획 기준임을 구분한다.
- statistics.planCoverage는 FULL_SCHEDULE_HISTORY 또는 PARTIAL_SCHEDULE_HISTORY다. UNKNOWN 날짜가 있으면 plannedWorkoutDays·routineAchievementPercent·effectiveWorkoutDays는 null이다. 등록 전 날짜는 계획이 없었던 것이 확인되므로 FULL_SCHEDULE_HISTORY이며 등록 전 기간의 계획일은 0이다. 최초 등록 주는 등록일~일요일 예정일만 분모에 포함한다. 목요일 월·목·금·토 등록/목·금 완료의 경우 계획일3·유효일2·달성률66.666667%다. 다음 주는 전체4일이다. 모든 날짜의 근거가 있고 계획일이0이면 계획일0/달성률null이다. 숫자가 없는 과거 분모를0이나 현재 루틴으로 채우지 않는다.
- 모든 날짜의 계획이 알려져도 UNVERIFIABLE 날짜가 있으면 전체 유효일/달성률은 null이다. 확인 가능한 날짜의 상세는 유지한다. 현재 유산소 실제값과 계획값은 독립적으로 저장하며 없는 증거를 채우지 않는다.
- 월요일부터 정확히7일인 조회만 주간 루틴 달성률 `min(100, 유효일 합계 / 계획일 ×100)`를 반환한다. 다른 날짜 범위는 계획일/일별 상태만 제공하고 새로운 월간 달성률 정책을 만들지 않는다. 주간 달성률은 소수6자리, 유효일은 소수12자리까지 표시한다.
- actual 세트·볼륨·유산소·날짜는 위의 실제 집계 원본을 사용한다. 홈 최근 3건과 오늘 포함 최근 7일, 전체 과거 검색은 [종료 세션 조회](workout-sessions.md#종료-운동-목록)를 사용한다. 정정·삭제 이후 다음 조회에서 재계산하며 최초 평가·승인 중량·운동 동기화 시각은 변경하지 않는다. 통계는 오프라인 미반영 사실을 추정하지 않는다.

## 화면에서 쓰는 방법

홈·기록 탭은 같은 계정·세대·기간의 진행 중 Overview 요청을 공유할 수 있다. 운동 현황은 공통 기간·달력과 선택 대상의 실제 추이를 사용하고, 주간 근육 통계는 선택 주(기본 이번 주), 근육 계획은 선택 프리셋을 사용한다. 성장의 1/3/6개월·전체 조회는 [승인 성장 계약](approved-weight-growth.md)을 따른다. 유산소 표시는 `cardioByKind`를 사용하고 출처와 기간을 보존한다. [FRONT 통계 전송](../../../overload-pwa/src/features/statistics/api.ts)

## 계획과 일별 검사 근거

[통계·추적 v1.4](../product/Overload_Statistics_and_Tracking_Design_Specification_v1.4.md)와 [주간 일정·적용 이력](weekly-schedule.md)을 적용한다. 최초 실제 적용과 활성 일정 변경은 실제 적용 시각부터 효력이 발생한다. 모든 일정 버전은 recorded_at과 version으로 읽는다. 날짜별 마지막 버전/구간 직전 기준과 START·최초 MISS가 직접 참조하는 버전을 함께 읽으며, 최근 20개 화면 이력에 의존하지 않는다. 첫 예정 START의 계획은 당일 이후 배정 변경에도 유지하고 미시작일은 날짜 종료 직전 이력으로 판단한다.

plannedDays의 reviewStatus와 reviewRevision은 비어 있을 수 있다. reviewStatus는 PERFORMED/MISSED/PENDING_ACTIVE/UNKNOWN/EMPTY 또는 재검사 중 PENDING이며, 해당 일별 행이 없으면 null이다. 최초 MISS는 늦은 실제 기록에 의해 삭제되지 않는다. 일반 계획 이행률 후보는 위의 일정 루틴 기준을 따르며, 일정에 없는 루틴의 실제 세트·유산소는 실제 운동량으로 남긴다. PERFORMED는 종목 전체 완료를 뜻하지 않는다. PWA는 검사 전 또는 재검사 중인 0을 자동 미수행으로 확정 표시하지 않는다.

일반 계획에서 시작 시점 루틴의 태그는 해당 버전의 보존 계획에서 조회한다. 디로딩 배정의 표시용 미수행은 배정 기간의 시간대로 다음 날 04시가 지났고, 확정 배정에 진행 운동과 확정 후보가 없을 때 `MISSED`를 반환한다. 활성 후보는 `PENDING`을 반환한다. 운동 후보는 날짜와 배정 ID의 일치를 사용한다. 이 분류는 공식 완료율과 유효일 계산에 영향을 주지 않는다.

읽기 전용 REPEATABLE_READ를 유지한다. 일별 검사는 별도의 자동 작업으로 처리한다. 디로딩 E/N·누적·설정·기간 계산은 이 API에 없다.

### 디로딩 기록의 처리

[G5-2 디로딩 세션](workout-sessions.md#g5-2-디로딩-세션)의 유효 실제 세트·유산소·볼륨·근육 집계는 이 API에 포함된다. 일반 계획 ST-17~23의 후보, G3 일반 실제 수행과 G4 후보에는 불변 기간 소속을 기준으로 제외한다. 성장선은 별도 승인 사건 계약을 따른다. G3는 분석 OFF와 독립이고 기간의 보호 날짜에서 일반 검사는 정지한다. 완료 다음 로컬 날짜부터 재개하며 취소된 날짜의 미수행을 소급 생성하지 않는다. 지연 자동 완료로 일반 접근이 잠겼던 온전한 날짜도 보호한다.

<a id="work-e-weekly-muscle-statistics"></a>

## 주간 근육 통계

`GET /api/v1/statistics/overview?fromDate=YYYY-MM-DD&toDateExclusive=YYYY-MM-DD&sessionScope=GENERAL|DELOAD`에서 선택한 월요일~다음 월요일 범위를 조회한다. 계정·세대 및 별도 모드 범위를 검증한다. `statistics.summary.completedSets`는 선택 범위의 유효 실제 웨이트 원본 세트 수이며, `statistics.summary.plannedSets`는 `StatisticsService`가 날짜별 적용 계획의 웨이트 setCount를 합산한 값이다. `planCoverage=FULL_SCHEDULE_HISTORY`(`unknownPlanDays=0`)일 때 전체 계획 수치를 사용한다. 부분 이력의 분모는 미확인이다. 디로딩 계획은 해당 날짜의 임시 계획으로 집계한다. 과거의 현재 프리셋 대체와 종료 세션 계획의 합계 대체는 허용하지 않는다. 프런트는 양수 계획으로 실제/계획 세트 달성률을 표시하며 기존 일수 달성률과 근육별 기여 및 승인 정책은 그대로 적용한다.
