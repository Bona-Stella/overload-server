# Statistics API — Overview

현행 통계 API는 Overview, 실제 수행 운동 검색, 선택 대상 일별 추이, 선택 프리셋 근육 계획과 [승인 성장](approved-weight-growth.md)을 제공한다. 현행 완료 판정은 최초 계획과 인정된 대체 슬롯을 적용한다. 거리 미입력은 시간 근거를 사용하며 거리 0은 명시 측정값이다. 디로딩 E/N과 과거 일정 이력은 각각의 계약을 따른다. [ST-19](../product/Overload_Statistics_and_Tracking_Design_Specification_v1.4.md#31-하루-종목-완료-기준) · [주간 일정](weekly-schedule.md) · [종료 검색](workout-sessions.md#종료-운동-목록)

## WORK 03 기록 탭 조회

기록 탭은 `overview`, `trend`, `performed-exercises`에 동일한 `sessionScope=GENERAL|DELOAD`를 보낸다. 모드는 `workout_sessions.deload_period_id`의 실제 귀속을 사용한다. 기존에 범위를 생략한 조회의 응답은 전체 실제 수행을 사용한다. 일반과 디로딩의 실제 수행 집계 산식은 동일하다. 디로딩의 계획은 날짜별 디로딩 배정을 사용하고 달성 판정은 배정 ID가 일치하는 시작 스냅샷과 실제 수행을 사용한다. 두 기록 보기의 성장 추적은 같은 공식 승인 중량 사건을 조회한다. 디로딩 Overview의 `plannedDays[].plan.weightPlacements[].approvedWeightKg`는 임시 계획에서 공식 승인값을 사용하지 않으므로 `null`일 수 있다. 일반 루틴 상세에는 확정 승인 중량 계약을 적용한다.

수행 후보는 실제 기록이 있는 후보만 반환한다. `primaryMuscleName`은 카탈로그의 활성 PRIMARY 순서에서 첫 번째 이름이며 근거가 없으면 `null`이다. 기존 별칭과 근육 이름 검색을 지원한다. `GET /api/v1/statistics/deload-record-dates`는 query와 body를 받지 않으며 `200 {userId,dataGeneration,dates}`를 반환한다. `dates`는 현재 운동 세대에서 실제 디로딩 수행이 있는 날짜를 오름차순으로 담는다. 완전 휴식의 이동과 강조는 기간 이력의 날짜를 사용한다.

`statistics.officialWorkoutMs`는 0 이상 문자열이다. 완전한 전체 시간 측정값을 합산하며 미측정 회차의 전체 시간은 0이다. 유산소 거리·속도와 계획 시간의 미측정 의미는 해당 지표 계약을 따른다.

## 수행 후보·일별 추이·선택 프리셋 계획

모두 인증된 GET, 현재 계정·세대, 본문 없음, no-store다. query는 경로별 허용 필드만 각 1개를 받는다. 잘못된 범위·UUID·필터·커서는 400 `INVALID_REQUEST`다.

| 경로 | query | 200 응답 |
| --- | --- | --- |
| `/api/v1/statistics/performed-exercises` | 선택 날짜 쌍 `fromDate,toDateExclusive`, `kind`(ALL/WEIGHT/CARDIO), `groupBy`(EXERCISE/COMBINATION), `sessionScope`(ALL/GENERAL/DELOAD), `q`, `regionCode`, `limit`(1~50, 기본 20), `cursor` | `{userId,dataGeneration,range,items,nextCursor}`. 항목은 `key,kind,standardExerciseId,name,aliases,manufacturerId,loadType,cardioActivityId,regionCode,hasMuscleInfo,primaryMuscleName,lastPerformedAt`. |
| `/api/v1/statistics/trend` | 필수 날짜 쌍과 `dimension`, 선택 `sessionScope`(기본 ALL). ALL에는 target 없음, EXERCISE/MUSCLE은 UUID, FRONT_BACK/PPL/REGION은 해당 코드 `target` 필요. | `{userId,dataGeneration,range,dimension,target,days,totals}`. 일별 `date,completedSets,volumeKg`와 기간 합계. `volumeKg`가 null이어도 `completedSets`가 `"0"`이면 PWA는 0kg으로 표시한다. 완료 세트가 있는데 null이면 계산할 중량 근거가 없는 것이다. |
| `/api/v1/statistics/weekly-muscle-plan` | `presetId` UUID 필수. | `{userId,dataGeneration,presetId,presetVersion,scheduleVersion,routineVersions,plannedSets,plannedWorkoutDays,byDimension,muscleGroupSubtotals}`. 선택 당시 현재 배정과 루틴 계획. |

WORK 03-C-03 일반 홈은 `performed-exercises`의 하루 날짜 범위와 `sessionScope=GENERAL&limit=1`을 사용한다. 날짜 범위는 종료 시각과 별개인 저장된 `workoutDate`에 적용한다. 인증 계정·현재 운동 세대의 삭제되지 않은 FINISHED·AUTO_CLOSED 안에서 남아 있는 웨이트 수행 세트 또는 COMPLETED 유산소를 읽는다. 조회 성공의 빈 후보 목록은 해당 날짜와 모드에서 유효한 후보를 찾지 못한 결과다. [홈 전환](../../../overload-pwa/docs/engineering/screen-transitions.md#work03-home-record-return)

수행 후보의 기본값은 날짜 제한 없음, ALL 및 EXERCISE다. 전체 운동 이력의 운동별 검색에서는 반환된 `key`를 [종료 기록 검색](workout-sessions.md#종료-운동-목록)의 `target`으로 사용한다. 기간 쌍은 지정 시 1~366일이다. 후보와 추이는 실제 유효 수행을 사용하며 최근 검색의 북마크는 계정·세대·조건에 묶인다. 전면/후면·PPL·부위·근육은 독립 기준이고, 근육별 참여·기여와 공식 총중량은 분리한다. 선택 프리셋 계획은 적용 이력이나 실제 수행량을 바꾸지 않는다. [query와 응답](../../src/main/java/com/overload/overload_server/statistics/ActivityQuery.java) · [근육 계획 DTO](../../src/main/java/com/overload/overload_server/statistics/ClassifiedSets.java)

수행 후보의 세션 범위 기본값은 `ALL`이다. `GENERAL` 또는 `DELOAD` 지정 시 서버는 후보 그룹화와 페이지 생성 전에 해당 범위의 세션으로 제한한다. 커서는 발급된 조회 범위에서만 재사용한다.

## 2026-11-16 정책 확정과 남은 연결

**당시 조사 기록.** 현행 판정과 검색·일별 추이는 위 현행 계약을 적용한다.

[정책 3-1·3-5·3-7·3-8](../../../overload-pwa/docs/product/Overload_UI_Decision_Log_v0.9.md#1025--2026-11-16-최신-정책-확정과-구현-경계)을 적용한다. 달성의 공통 InitialPlan·거리 미입력 시간 비교는 [ST-19](../product/Overload_Statistics_and_Tracking_Design_Specification_v1.4.md#31-하루-종목-완료-기준)가 기준이다. 전체/부분의 기존 임계값은 유지하되 실제 거리가 없으면 시간만, 있으면 존재하는 시간/거리 목표를 함께 비교한다. 미입력만으로 UNVERIFIABLE로 만들지 않는다. 다른 측정 보호는 유지한다.

현재 InitialPlanCompletion → PlanningCalculator → DailyTrainingReviewService와 DeloadCandidateCalculator는 공통 원계획 판정을 사용하지만 거리null을 unknown으로 처리한다. Frontend cardioComplete/partialAchievement/achievementReasons와 summaryData도 정책 전환이 필요하다. 이는 정책 재논의가 아니라 **정책 확정 / 일부 구현** 상태다. 기존 테스트의 거리null unknown 기대는 이전 규칙이며 최신 정책 충족 증거가 아니다. G4의 E/N·날짜 후보·단일 최고·일일 상한 등 계산식을 새로 바꾸는 요구가 아니다.

서버 필터/페이지 기반 전체 과거 검색, 검수 운동 분류의 독립 집계·선택 운동/분류/근육의 실제 일별 추이는 확정 요구다. 현재 없는 데이터를 기간 합계 임의 분배·전체 이력 일괄 다운로드·근육 group_code 역산으로 대체하지 않는다. 새 endpoint/DTO/오류·테이블을 이 문서에서 확정하지 않는다.

## 1차 Frontend 연결과 계산의 실제 범위 — 2026-11-16

Backend `732e0c3`·Frontend `56993a0` 코드 기준이다. 아래 2026-11-13~14 정책/당시 조사에서 ‘구현 필요’였던 사항 중 현재 연결된 범위를 구분한다. 정책상 네 수준 집계를 전부 완료한 상태는 아니다.

| 기능·원본 | 현재 계산·상태 전환 | 미확인/미연결 경계 |
|---|---|---|
| 선택 프리셋 현재 주간 계획 | PWA plannedAnalysis가 선택 프리셋의 월~일 배정 루틴을 출현마다 합산. 반복 배정도 각각 포함하고 조회 선택은 활성 프리셋 변경을 발생시키지 않음 | 서버 Overview의 당시 적용 계획과 별도. 전체 근육 마스터·권장 범위는 연결되지 않음 |
| 현재 계획 분류 | 카탈로그 전면/후면·PPL을 원본 계획 세트에서 집계. 분류 누락 시 해당 수준을 미확인 처리 | 부위 계획은 null. 근육 group_code를 운동의 단일 대표 부위로 확정하지 않음 |
| 세부 근육 계획 | 계획 세트 × PRIMARY 1.0 / SECONDARY 0.5. 분류 근거 누락은 임의 계수로 채우지 않음 | 전체 보기 OFF는 확인된 0만 숨기며 미확인과 구별. 탭·프리셋 변경 시 선택 유지 |
| 이번 주 실제 근육 | Overview muscles[].contributionSets 사용. 실제 참여 정수(weights.completedSets)와 구별 | 실제 전면/후면·PPL·검수 운동 부위의 독립 집계는 PWA에서 null |
| 당시 계획 대비 실제 | planCoverage가 FULL_SCHEDULE_HISTORY일 때 근육 weights.plannedSets에 역할 계수를 적용해 PWA가 계획 기여 계산. 소계는 세부 기여 합 | 부분/미확인 계획은 미확인. 정확히 계획0은 계획 없음/—이며 상위 분류 독립 물리 세트로 소계를 전용하지 않음 |
| 세트/총중량 | 근육 세트 기여와 실제 중량×반복을 분리. 총중량에는 보조근 0.5를 곱하지 않음 | 맨몸 추가 부하는 명시적 실제값만 사용. 결측을 체중/계획 중량으로 채우지 않음 |
| 운동 현황 | 공통 주간/월간 기간을 요약·전체 days 추이·날짜 판정·유산소에 공유. 기간 변경 시 해당 API 범위를 다시 읽음 | exercises/groups/muscles는 기간 합계. 특정 후보의 실제 일별 추이는 미연결이며 합계를 날짜로 나누지 않음 |
| 날짜별 달성 | plannedDays의 selectedSessionId 상세와 같은 display-achievement 함수를 홈/기록에서 재사용. 전체 우선, 50%·min(2, 계획 세트)·유산소 각 목표 AND 적용 | UI 파생 상태이며 서버 status/effectiveDay/G4에 저장하지 않음. 미래·대기·근거 부족은 중립. 이 행의 대체 슬롯 미연결은 2026-11-16 당시 상태이며 현재 서버 연결은 [G4 분석 계약](deload-analysis.md) 참조 |
| 기록 조회 | 최근7일/월간은 closed cursor+detail, 같은 기록의 시간·세트·총중량은 공통 recordSummary | 완전한 월/전체 검색과 실제 운동명 검색은 [현재 이력 경계](workout-sessions.md#월간-이력최근-7일검색-요구와-현행-목록의-차이) |

서버 StatisticsCalculator의 `groups`는 근육 매핑의 부위·역할별 참여 집계이고 `groupActuals`는 실제 세트마다 연결 부위의 중복을 제거한 정수 집계다. **검수된 운동 부위 직접 분류에 의한 ST-27 독립 집계와 같지 않다.** 근육별 연결을 단일 대표 운동 부위로 해석하거나 세부 기여 합을 상위 분류로 올리지 않는다. 전면/후면·PPL 실제 응답도 없다. 기존 원본 참여 값은 보존하며 이 차이를 미구현으로 남긴다.

실제 조작·달성 이유·검색 X와 실패 처리의 공통 설명은 [UI/UX 기능 흐름](../../../overload-pwa/docs/product/ui-ux.md#1차-기능의-실제-동작과-연결-범위--2026-11-16), 승인 사건의 성장선은 [성장 API](approved-weight-growth.md)로 분리한다. RecordChart는 설치된 Recharts를 사용하되 데이터 없는 일자·미확인 측정·승인 사건 사이의 단절을 임의로 채우지 않는다.

근거: [StatisticsCalculator](../../src/main/java/com/overload/overload_server/statistics/StatisticsCalculator.java), [PlanningCalculator](../../src/main/java/com/overload/overload_server/statistics/PlanningCalculator.java), [StatisticsPanel](../../../overload-pwa/src/features/statistics/StatisticsPanel.tsx), [muscle-analysis](../../../overload-pwa/src/features/statistics/muscle-analysis.ts), [display-achievement](../../../overload-pwa/src/features/statistics/display-achievement.ts), [record-summary](../../../overload-pwa/src/features/workout-online/record-summary.ts). 이번 확인은 코드 조사이며 테스트 재실행이 아니다.

## 분류별 독립 집계와 선택 프리셋 계획 — 2026-11-13

**제품 정책 확정 / 일부 구현·후속 확장 필요.** [ST-24~31 및 4.3절](../product/Overload_Statistics_and_Tracking_Design_Specification_v1.4.md#4-근육별-세트-집계)을 적용한다. 전면/후면·PPL·부위는 검수된 운동 분류와 원본 계획/실제 세트를 각각 직접 집계한다. 세부 근육만 계획·실제 원본별 PRIMARY 1.0 / SECONDARY 0.5 기여를 계산한다. 상위를 하위 기여 합으로 만들지 않으며 전체 물리적 세트와 실제 참여 세트는 정수로 보존한다. 0.5는 근사 기여 계수이며 반복·총중량에는 적용하지 않는다.

| 확인한 현재 구현 | 후속 구현 경계 |
|---|---|
| `muscles[].contributionSets`는 실제 참여에 PRIMARY 1.0 / SECONDARY 0.5를 적용한다. `weights.completedSets`는 실제 참여 정수, `weights.plannedSets`는 가중하지 않은 계획 참여 정수다. | 계획 기여 세트도 계산·표현해야 한다. 기존 참여 필드를 소수 기여로 덮어쓰지 않는다. |
| `groups`는 근육 매핑의 부위·역할별 집계, `groupActuals`는 같은 실제 세트를 매핑된 부위별 한 번 센 결과다. 전면/후면·PPL 응답은 없다. | 현재 근육 그룹 참여 집계를 검수된 운동 분류의 직접 집계와 동일시하지 않는다. 네 수준의 입력·누락 분류·계획/실제 표현을 연결해야 한다. |
| Overview는 날짜 범위·당시 적용 일정·InitialPlan 근거를 사용한다. 선택 프리셋의 현재 주간 계획을 분석하는 조회 계약은 없다. | 활성/비활성 중 선택한 프리셋의 월~일 배정 루틴을 출현별로 읽는다. 동일 루틴의 월·목 배정을 모두 포함하며 프리셋에 운동·중량을 복제하지 않는다. |

선택 프리셋 현재 계획, 과거 적용 주간 계획, 실제 완료량, 디로딩 임시 계획을 혼합하지 않는다. [주간 프리셋 계약](weekly-schedule.md#선택-프리셋의-현재-주간-계획-분석--2026-11-13)과 [카탈로그 분류 경계](standard-exercise-catalog.md#세트-분석용-분류와-근육-매핑--2026-11-13)를 재사용한다. 추가 HTTP 경로·query·DTO·오류 코드는 이번에 확정하지 않는다. 아래 GET의 허용 query·현재 응답은 그대로이며 이 문서 반영만으로 구현 완료로 표시하지 않는다. 기존 대체 슬롯·공식 평가·G4·정정/삭제/복구 계약은 유지한다.

<a id="최종-분석-ui와-현재-api의-경계--2026-11-14"></a>

## 기록 탭 최종 UI의 지원 범위 — 2026-11-14

**2026-11-14 당시 조사. 현행 연결은 상단의 현행 계약을 적용한다.** [10.24절](../../../overload-pwa/docs/product/Overload_UI_Decision_Log_v0.9.md#1024--기록-탭-최종-개편--2026-11-14)을 적용한다. 주간 근육 계획은 선택 프리셋 현재 반복 계획, 주간 근육 통계는 이번 주 월~일 실제/당시 계획 고정이다. 전자는 기간 UI가 없고 후자에서 주간/월간·기간 이동·달력을 제거한다. 운동 현황은 하나의 주간/월간·이전/다음·달력을 요약·추이·달성·하단 유산소에 공유한다.

| 기능 | 확인한 현재 구현 | 재사용·후속 요구 |
|---|---|---|
| 기간 전체·전체 일별 운동량 | Overview는 fromDate/toDateExclusive 두 query만 허용(1~366일). summary/days/exercises/muscles/groups 및 cardioByKind 등을 반환 | 운동 현황의 공통 기간·웨이트 요약·전체 추이·하단 유산소 출처는 재사용 가능. 근육 통계 이번 주 범위도 기존 기간 조회 사용 |
| 선택 운동·분류·근육 추이 | exercises/muscles/groups는 기간 집계이고 days는 전체 일별 값. 항목 선택 query와 항목별 일별 교차 시계열 없음 | 기존 기간 합계의 선택 표시는 가능하나 날짜별 선택 추이·상위 검수 운동 분류·계획 기여·누락 표현은 조회 보완 필요 |
| 검색 후보 | 기존 인증 GET /api/v1/standard-exercises/search-data·GET /api/v1/standard-exercises/catalog의 이름/별칭·근육 매핑 활용 가능. 이 경로는 query/body 없이 목록을 읽고 클라이언트가 검색 | 공통 검색 UI에 기존 카탈로그를 재사용하되 과거 비활성 운동명·전체 세부 근육 마스터·검수 부위 후보 범위는 추가 확인. 후보 제한과 선택 후 통계 조회를 분리하고 입력마다 이력을 집계하지 않음 |
| 홈/기록 날짜 기호 | plannedDays는 당시 계획·상태·완료 종목·effectiveDay·selectedSessionId·검사 근거를 제공. UI △ 전용 결과나 원계획 종목별 부분 수행 세트/시간·거리 근거를 제공하지 않음 | 전체 완료·휴식·미확정과 단건 detail의 실제 근거를 재사용 가능. 최소 세트/각 목표 50%·복수 세션/대체 후보 선택·여러 날짜 조회 비용·공통 표시 판정 전달은 후속 확인. status나 effectiveDay를 △로 변환하지 않음 |
| 최근 7일·월간 이력 | recentSessions는 날짜 범위와 별개인 시작 시각 내림차순 최근3건. 종료 목록은 별도 closedAt cursor | 최근3건을 최근7일 전체로 간주하지 않음. 기간/이름 필터·종료 정렬·카드 요약·전체 과거 검색은 [종료 목록 경계](workout-sessions.md#월간-이력최근-7일검색-요구와-현행-목록의-차이) 검토 |

현재 기간/카탈로그/단건 상세를 우선 재사용한다. 선택 항목의 일별 값을 여러 일별 Overview 요청으로 조합할 가능성도 있으나 호출 수·부하·요청 간 일관성을 검토해야 하며 이를 기본 연동으로 확정하지 않는다. 직접 시계열·목록 필터/요약의 추가 조회 또는 응답 확장은 검토 사항이지 새 API 경로를 확정한 요구가 아니다.

조사 근거: [StatisticsQuery](../../src/main/java/com/overload/overload_server/statistics/StatisticsQuery.java), [응답](../../src/main/java/com/overload/overload_server/statistics/StatisticsResponse.java), [일별 계획 응답](../../src/main/java/com/overload/overload_server/statistics/StatisticsOverview.java), [PlanningCalculator](../../src/main/java/com/overload/overload_server/statistics/PlanningCalculator.java), [최근 조회](../../src/main/java/com/overload/overload_server/statistics/StatisticsRepository.java), [카탈로그 계약](standard-exercise-catalog.md). 현재 코드 읽기 조사이며 DB 실행·구현 검증을 의미하지 않는다.

- 통합 검색 범위는 전체/운동별/분류별/근육별이며 후보 선택·해제와 기간·세트/총중량을 함께 적용한다. 후보 없음·수행 없음·조회 실패를 분리한다. 근육 기여 0.5를 총중량이나 상위 물리 세트에 적용하지 않는다.
- 날짜 기호는 기존 전체 완료 우선 후 UI 부분 달성으로 판단한다. 실제 거리 미입력 처리만 2026-11-16 정책/ST-19로 보완하며 나머지 임계값은 유지한다. 웨이트 세트/전체 종목 각각 ≥50%, 웨이트 인정 min(2, 원계획 세트), 유산소의 계획 시간/거리 각각 ≥50%(AND), 혼합/유산소 전용 예외는 [10.24.4절](../../../overload-pwa/docs/product/Overload_UI_Decision_Log_v0.9.md#10244-홈과-기록의-날짜별-달성-표시)을 따른다. 미래·대기·근거 부족은 중립/미확정이며 공식 완료율·유효일·G4는 유지한다.
- 선택 프리셋 계획·과거 적용 계획·실제 수행·디로딩 임시 계획을 혼합하지 않는다. HTML 권장 수치·날짜·후보 수·임시 상태를 API 필드나 enum으로 승격하지 않는다. 새 경로·DTO·오류·서버 검색 limit·페이지 크기는 이번에 확정하지 않는다.

## GET /api/v1/statistics/overview

ASSISTANCE의 유효 수행은 총중량에 0kg을 기여한다. Overview·일별 추이·운동별 및 근육별 합계에 같은 규칙을 적용하며 ASSISTANCE만 수행한 총중량은 0이다. 수행 원시 kg, 세트·반복·수행 횟수, 근육과 분류, 계획 대비 달성 판정은 기존 계약을 사용한다. [제품 정책](../../../overload-pwa/docs/product/Overload_UI_Decision_Log_v0.9.md#assisted-weight-policy)

필수 query는 `fromDate=YYYY-MM-DD&toDateExclusive=YYYY-MM-DD` 두 개뿐이다. 종료일 배타 범위, 1~366일을 허용한다. 이는 조회량을 제한하는 기술 계약이며 주/월 보정 정책이 아니다. 기간 전체 성장은 별도 후속 계약이며 이 API의 366일 제한을 전체 성장 이력의 제품 제한으로 사용하지 않는다.

실제 달력 날짜를 검사하고 중복 query·미지정 query·다른 query·GET body는 400 INVALID_REQUEST다. 익명/만료는 기존 인증 경계의 401이다. 기존 읽기 오류 규약 `{code}`, Cache-Control no-store·X-Request-ID·보안 헤더를 재사용한다. DB 연결/timeout은 503 WORKOUT_DATA_UNAVAILABLE, 예상 밖 조회 오류는 500 WORKOUT_DATA_READ_FAILED이며 내부 SQL·예외를 응답에 노출하지 않는다.

인증 principal의 현재 세대에서 읽기 전용 REPEATABLE_READ로 조회한다. 세션 만료·takeover·승인·운동 동기화 시각은 바뀌지 않는다.

`hasCompletedWorkout`은 현재 계정·운동 세대의 전체 날짜와 모드에 유효한 완료 이력이 있는지 나타낸다. 수동 종료와 자동 종료 중 삭제되지 않은 세션을 포함한다. `completedSessions`는 요청 기간·`sessionScope`에서 같은 종료 조건을 충족한 세션 수다. 같은 날 여러 번 운동하면 각각 센다. 입력 기간에서 완료 회차를 찾지 못했을 때만 기존 종료 기록 인덱스를 사용하는 `EXISTS`로 전체 이력을 확인한다.

`noPlannedWorkouts`는 선택 기간에 계획이 없는 것으로 확인됐을 때 참이다. 일반 일정 등록 근거가 전혀 없는 계정, 계획일 0이 확인된 일반·디로딩 조회가 여기에 해당한다. 등록된 일정의 이력에 근거가 빠진 경우에는 거짓이며 기존 `unknownPlanDays`와 nullable 집계 규칙을 유지한다. 이 세 필드는 기존 응답에 추가한다.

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

## 현재 Frontend 연결과 기간·시간 표시

홈·기록 탭은 같은 계정·세대·기간의 진행 중 Overview 요청을 공유할 수 있다. 운동 현황은 공통 기간·달력과 선택 대상의 실제 추이를 사용하고, 주간 근육 통계는 선택 주(기본 이번 주), 근육 계획은 선택 프리셋을 사용한다. 성장의 1/3/6개월·전체 조회는 [승인 성장 계약](approved-weight-growth.md)을 따른다. 유산소 표시는 `cardioByKind`를 사용하고 출처와 기간을 보존한다. [FRONT 통계 전송](../../../overload-pwa/src/features/statistics/api.ts)

## G2~G3 현재 계획·검사 근거

[통계·추적 v1.4](../product/Overload_Statistics_and_Tracking_Design_Specification_v1.4.md)와 [주간 일정·적용 이력](weekly-schedule.md)을 적용한다. 최초 실제 적용과 활성 일정 변경은 실제 적용 시각부터 효력이 발생한다. 원래 구 버전은 effective_from, 즉시 적용 버전은 전환 기준 version과 recorded_at/version으로 읽는다. 날짜별 마지막 버전/구간 직전 기준과 START·최초 MISS가 직접 참조하는 버전을 함께 읽으며, 최근20개 화면 이력에 의존하지 않는다. 첫 예정 START의 계획은 당일 이후 배정 변경에도 유지하고 미시작일은 날짜 종료 직전 이력으로 판단한다.

plannedDays에 nullable reviewStatus/reviewRevision을 추가한다. reviewStatus는 PERFORMED/MISSED/PENDING_ACTIVE/UNKNOWN/EMPTY 또는 재검사 중 PENDING이며, 해당 일별 행이 없으면 null이다. 최초 MISS는 늦은 실제 기록에 의해 삭제되지 않는다. 일반 계획 이행률 후보는 위의 일정 루틴 기준을 따르며, 일정에 없는 루틴의 실제 세트·유산소는 실제 운동량으로 남긴다. PERFORMED는 종목 전체 완료를 뜻하지 않는다. PWA는 검사 전 또는 재검사 중인0을 자동 미수행으로 확정 표시하지 않는다.

WORK 02-G. 일반 계획에서 시작 시점 루틴의 태그는 해당 버전의 보존 계획에서 조회한다. 디로딩 배정의 표시용 미수행은 배정 기간의 시간대로 다음 날 04시가 지났고, 확정 배정에 진행 운동과 확정 후보가 없을 때 `MISSED`를 반환한다. 활성 후보는 `PENDING`을 반환한다. 운동 후보는 날짜와 배정 ID의 일치를 사용한다. 이 분류는 공식 완료율과 유효일 계산에 영향을 주지 않는다.

읽기 전용 REPEATABLE_READ를 유지한다. 일별 검사는 별도의 자동 작업으로 처리한다. 디로딩 E/N·누적/설정/기간 계산을 이 API에 추가하지 않았다.

### 2026-11-07 현행 정책과 적용 범위

[G5-2 디로딩 세션](workout-sessions.md#g5-2-디로딩-세션)의 유효 실제 세트·유산소·볼륨·근육 집계는 이 API에 포함된다. 일반 계획 ST-17~23의 후보, G3 일반 실제 수행과 G4 후보에는 불변 기간 소속을 기준으로 제외한다. 성장선은 별도 승인 사건 계약을 따른다. G3는 분석 OFF와 독립이고 기간의 보호 날짜에서 일반 검사는 정지한다. 완료 다음 로컬 날짜부터 재개하며 취소된 날짜의 미수행을 소급 생성하지 않는다. 지연 자동 완료로 일반 접근이 잠겼던 온전한 날짜도 보호한다. 실제 DB 적용과 PWA 연결은 별도다.

<details>
<summary>2A 과거 계약과 당시 구현 범위</summary>

아래 SECONDARY 0.5 미적용 설명은 2A 당시 참여량 계약의 역사 기록이다. 현재 실제 기여는 위 Overview 계약, 계획/실제 네 수준 분석의 확정 정책은 ST-24~31을 따른다. 과거의 미적용 문구를 현재 기여 세트 금지로 적용하지 않는다.

## 2A 구현 기록 — 과거 계약

아래 2A의 `/api/v1/statistics` 및 당시 미구현 설명은 역사적 기록이다. 현재 호출·계획 범위는 아래 overview 절과 위 2C~2E 계약을 따른다.

2026-11-02 도입 당시 설명이다. 현재 통계 정책은 [통계·추적 v1.4](../product/Overload_Statistics_and_Tracking_Design_Specification_v1.4.md), 디로딩은 [제품 v1.8](../../../overload-pwa/docs/product/Overload_Deloading_Design_Specification_v1.8.md)을 적용한다.

## 구현 범위와 데이터 안전

신규 HTTP 읽기 API만 추가했다. 별도 집계 테이블·캐시·migration·쓰기 API는 없다. 개인 DB에는 접속하거나 V18을 적용하지 않았다. 운영 카탈로그의 정확한 PRIMARY/SECONDARY·joint_type 검증은 남아 있으며 현재 연결을 집계할 수 있다는 사실과 분류 정확성을 구분한다.

기존 principal·현재 dataGeneration, workoutTransactionManager의 read-only REPEATABLE_READ 트랜잭션을 사용한다. 요청의 userId/generation 입력은 받지 않는다. 조회가 세션 만료·takeover·승인·운동 동기화 시각을 갱신하지 않는다. Spring Session의 기존 인증/쿠키/CSRF 정책은 유지한다.

## 과거 2A 계약 기록 — GET /api/v1/statistics (제거됨)

필수 query는 `fromDate=YYYY-MM-DD&toDateExclusive=YYYY-MM-DD` 두 개뿐이다. 종료일 배타 범위, 1~366일을 허용한다. 이는 조회량을 제한하는 기술 계약이며 주/월 보정 정책이 아니다. 기간 전체 성장은 별도 후속 계약이며 이 API의 366일 제한을 전체 성장 이력의 제품 제한으로 사용하지 않는다.

실제 달력 날짜를 검사하고 중복 query·미지정 query·다른 query·GET body는 400 INVALID_REQUEST다. 익명/만료는 기존 인증 경계의 401이다. 기존 읽기 오류 규약 `{code}`, Cache-Control no-store·X-Request-ID·보안 헤더를 재사용한다. DB 연결/timeout은 503 WORKOUT_DATA_UNAVAILABLE, 예상 밖 조회 오류는 500 WORKOUT_DATA_READ_FAILED이며 내부 SQL·예외를 응답에 노출하지 않는다.

### 원본과 필터

- `workout_sessions.workout_date`는 시작 시각+당시 IANA 시간대에 대응하는 불변 날짜다. 완료 시각·업로드 날짜로 분할/재귀속하지 않는다.
- 본인·현재 세대·FINISHED/AUTO_CLOSED·미삭제 세션의 현재 미삭제 performed_sets, COMPLETED cardio_results만 조회한다. ACTIVE·SKIPPED·삭제 사실은 집계하지 않는다.
- 승인 상태·TODAY_ONLY·UNVERIFIED·장비·표준 운동 활성 여부로 실제 기록을 제외하지 않는다. 현재 활성 muscle 연결을 참고 분류로 사용한다.
- 정정·삭제·명시 누락 복구 이후 매 조회에서 관계형 수행을 읽는다. record_change_events를 수행으로 더하지 않고 삭제 UUID를 복구하지 않는다. InitialPlan과 봉인 AppliedPlan·평가·승인 사건은 변경하지 않는다.
- 고정 SQL 6개(소유자/세대, 기간 세션, 세트, 유산소, 근육 연결, 최근3건)로 조회하며 운동/근육별 N+1은 없다. 집계는 정확한 BigDecimal/정수로 처리한다.

### 응답

Counter와 총중량·거리는 정확한 JSON 문자열이다. `weight × reps` 합계는 개별 중량의 허용 자릿수를 초과할 수 있으므로 프론트에서는 합계를 Number로 변환하지 않는다. 날짜는 ISO date, 시각은 UTC Instant다.

```text
userId, dataGeneration, fromDate, toDateExclusive
planCoverage = "STARTED_SESSIONS_ONLY"
plannedWorkoutDays = null
routineAchievementPercent = null
summary: Weight
cardioActiveMs, unmappedCompletedSets: Counter
days: [{ date, weights: Weight, cardioActiveMs }]
exercises: [{ standardExerciseId, name, weights: Weight }]
muscles: [{ id, name, groupCode, role, weights: Weight }]
groups: [{ groupCode, role, weights: Weight }]
cardio: [{ kind, name, activeMs, distanceKm, recordsWithoutDistance }]
recentSessions: [{ id, routineName, workoutDate, startedAt, status }]

Weight = { plannedSets, completedSets, reps, volumeLoadKg, setsWithoutVolume }
```

- `plannedSets`는 **조회 대상 종료 세션의 불변 InitialPlan에 보존된 웨이트 계획 세트**만 더한다. 주간 전체 예정일의 계획이 아니다. AppliedPlan 축소·현재 루틴 변경으로 바꾸지 않는다. 이 제한은 모든 하위 Weight에 동일하다.
- 실제 계정용 주간 일정/적용 시점 이력이 없으므로 전체 계획 운동일·주간 루틴 달성률은 null이다. 현재 루틴으로 과거 미시작 날짜의 분모를 생성하거나 0/100%를 반환하지 않는다.
- `completedSets`, `reps`는 실제 유효 완료 세트·실제 반복 합계다. 추가 종목·추가 세트를 포함하며 계획을 초과해도 잘라내지 않는다. 계획0/실제양수는 계획 없음으로 표시한다.
- `volumeLoadKg = Σ(각 세트의 실제 weight × 실제 reps)`. BODYWEIGHT는 기존 수치가 추가 중량인지 체중인지 구분되지 않아 이번 단위에서 제외한다. 제외한 세트 수가 `setsWithoutVolume`이고 집계 가능한 세트가 전혀 없으면 volumeLoadKg=null이다. 일부만 계산 가능하면 확인 가능한 세트의 소계임을 함께 표시한다. 명시적 추가 부하 구분과 합산은 후속 구현이다.
- 세부 muscle에는 역할별 각 세트를 전부 반영한다. group에서는 같은 실제 세트/대분류/role 조합을 한 번만 센다. SECONDARY는 별도 참여량이며 0.5 환산이나 PRIMARY와 합산하지 않는다. 전체 summary는 muscle JOIN과 무관하게 실제 세트를 한 번씩만 센다. 총중량에도 동일 중복 제거 원칙을 적용한다.
- `unmappedCompletedSets`는 활성 PRIMARY 연결이 없는 실제 세트 수이며 전체 실제 세트에는 남긴다. 카탈로그 검토 완료 수치가 아니다.
- days는 조회 범위의 모든 날짜를 오름차순으로 포함한다. 운동이 없는 날의 실제 세트/시간은0이며 근거 없는 계획은 만들지 않는다.
- 유산소는 kind+당시 계획의 name별로 분리한다. AppliedPlan을 우선하고 보존 InitialPlan을 대안으로 삼는다. 확인 불가 메타는 UNCLASSIFIED로 분리한다. 웨이트 세트와 합치지 않는다. 시간은 전체 actual active_ms이며 거리 미입력은 recordsWithoutDistance로 표시하고 거리 합계에서 제외한다. 모든 거리가 미입력이면 distanceKm=null이다. 서로 다른 종목 거리를 하나로 합산하지 않는다.
- 기존 직접 입력 distance를 그대로 합산한다. 계획 속도로 실제 거리를 만들거나 사용자가 수정한 거리를 덮어쓰지 않는다. 실제 속도/계산 거리 출처는 현재 V21 측정 계약으로 구현돼 있다. 거리 미입력의 달성 정책 전환과 이 저장 기능의 구현 상태는 구분한다.
- recentSessions는 기간과 별도로 본인·현재 세대의 미삭제 종료 기록 중 시작 시각 DESC/UUID ASC 최신3건이다. 상세는 기존 workout-sessions API를 사용한다.

## 실제 계정 화면

오프라인 운동 입력과 별개로 온라인 실제 계정 화면에 통계 요약을 연결했다. 진행 세션 입력 중에는 표시하지 않는다. 기본 이번 주(월~일) 요약 → 운동 현황/근육별 상세, 주/월 이전·다음, 세트/총중량 전환을 제공한다. 대시보드의 최근3건/전체보기는 기존 상세·이력 화면으로 연결하며 기존 exit guard를 유지한다.

계정/세대/기간 검증·AbortSignal을 사용하고 계정 전환이나 unmount 후 이전 응답을 표시하지 않는다. API·통계 데이터는 IndexedDB/localStorage/SW에 캐싱하지 않는다. 기존 DB3/schema2·고정 snapshot/finish 원문·타이머·오프라인 permit을 변경하지 않는다. 서버 미반영 로컬 실적은 포함되지 않음을 화면에 안내한다.

## 아직 구현하지 않은 2단계 요구사항

주간 일정·적용 시점별 계획 이력과 미시작 날짜의 분모(ST-10·15·17~23), 전체 계획 대비 유산소 목표/달성 비교, 승인 중량 성장선·검색(ST-38~42), 실제 유산소 속도·자동 거리/출처·수정 보존(ST-50~51), BODYWEIGHT 명시적 추가 부하(ST-36)가 남아 있다. 디로딩 기간 표시·분모/승인 평가 분리는 3단계 도메인 연결 전이며 완료로 표시하지 않는다. 이번 구현은 통계 기능 전체 완료가 아니다.

위 문단은 2A 당시의 잔여 항목이다. 주간 일정·계획 이력·미시작 예정일 분모와 최초 계획 달성 비교는 후속2B에서 구현했으며 범위/한계는 다음과 같다.

</details>

<a id="work-e-weekly-muscle-statistics"></a>

## WORK E 주간 근육 통계

기존 `GET /api/v1/statistics/overview?fromDate=YYYY-MM-DD&toDateExclusive=YYYY-MM-DD&sessionScope=GENERAL|DELOAD`에서 선택한 월요일~다음 월요일 범위를 조회한다. 계정·세대 및 별도 모드 범위를 검증한다. `statistics.summary.completedSets`는 선택 범위의 유효 실제 웨이트 원본 세트 수이며, `statistics.summary.plannedSets`는 `StatisticsService`가 날짜별 적용 계획의 웨이트 setCount를 합산한 값이다. `planCoverage=FULL_SCHEDULE_HISTORY`(`unknownPlanDays=0`)일 때 전체 계획 수치를 사용한다. 부분 이력의 분모는 미확인이다. 디로딩 계획은 해당 날짜의 임시 계획으로 집계한다. 과거의 현재 프리셋 대체와 종료 세션 계획의 합계 대체는 허용하지 않는다. 프런트는 양수 계획으로 실제/계획 세트 달성률을 표시하며 기존 일수 달성률과 근육별 기여 및 승인 정책은 그대로 적용한다. 서버 API·DTO·DB 변경은 없다.
