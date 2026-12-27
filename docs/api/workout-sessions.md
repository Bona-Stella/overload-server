# 운동 세션 API — Task 009 / 표준 운동 V17

> **2026-11-29 제품 정책과 CD-02 적용.** 종료 당시 공식 평가·권고·승인 사건은 보존한다. 사후 정정·삭제는 실제 수행·현재 달성 및 통계를 갱신한다. 종료 평가를 사후 재계산하던 GET assessment는 폐기됐다. [최종 승인](../../../overload-pwa/docs/product/Overload_UI_Decision_Log_v0.9.md#workout-record-detail-final)

현행 세션 API는 START·takeover·전체 snapshot·FINISH, 종료 조회·정정·삭제·공식 승인과 실제 최근 수행 조회를 제공한다. 날짜별 달성은 최초 계획과 인정 가능한 대체 슬롯, 실제 유산소 측정 또는 거리 미입력 시 시간 근거로 계산한다. 공식 중량 평가는 별도 비교 문맥을 사용하며 종료 시 결과와 Benchmark를 봉인한다. [ST-19](../product/Overload_Statistics_and_Tracking_Design_Specification_v1.4.md#31-하루-종목-완료-기준) · [제품 오프라인 보호 정책](../../../overload-pwa/docs/product/Overload_UI_Decision_Log_v0.9.md#offline-workout-protection)

<a id="2026-11-16-확정-정책과-현행-코드의-차이"></a>
<a id="2026-11-13-후속-확정-정책과-구현-경계"></a>

## 이전 정책 점검과 적용

2026-11-13~16에 기록된 달성·평가·복구·목록의 미연결 범위는 CD-02~06으로 전환했다. 실제 확정된 과거 수행·감사·승인에 대해 기존 의미를 보존한다. V12~V15와 V17 개인 개발 적용은 당시 기록이다. [현행 서버와 PWA 보호 범위](../engineering/backend.md#12-진행-세션-api와-로컬-보호-연동) · [현행 DB와 실제 검수](../database/schema.md)

## 최종 중량 검토 UI와 정정·승인의 경계 — 2026-11-14

2026-11-14에는 설계·합성 시연 단계였으나, **2026-11-16 코드 확인(Backend `732e0c3`, Frontend `56993a0`)에서는 실제 종료 권고 봉인·전체/선택 승인 API가 구현됐다.** [Decision Log 10.23.5~6절](../../../overload-pwa/docs/product/Overload_UI_Decision_Log_v0.9.md#10235-중량-검토와-명시-승인)은 결정 기록으로 보존하고 현행 계약은 아래 V36 절을 사용한다.

- 선택·중량 수정·모달 확인은 초안이다. 최종 승인만 서버 쓰기를 발생시킨다. 권고만으로 승인값이나 성장 사건이 생기지 않는다.
- `PATCH /{id}/records`는 허용된 실제 수행값·논리 삭제만 처리한다. 최초 계획·장비·승인 문맥·최초 평가·종료 봉인 권고·웨이트 측정 구간은 보존한다. 현재 평가는 별도 계산하며 루틴 승인값·version·승인 사건을 바꾸지 않는다.
- `POST /{id}/closed-approval-resolutions`의 PENDING KEEP_CURRENT/REAPPROVE는 별도 기존 계약이다. 현재 출처·루틴 version/승인값을 검증하고, 재승인은 현재 시점의 새 사건으로 추가하며 후속 사건을 재작성하지 않는다.
- 화요일 95kg 기록 후 수요일 100kg 승인 시 목요일 기록 정정은 100kg과 수요일 사건을 보존한다. 신규 종료 검토 승인도 세션·루틴 version과 현재값=종료 당시 기준값을 검사하므로 오래된 95kg 작업으로 덮어쓸 수 없다. 변경 후 다시 95kg이 된 경우라도 최신 version·출처·사용자 명시 확인이 필요하다. 동일 적용 요청 재확인은 새 변경이 아니다.
- 현재 과거 상세의 SavedWeightReview는 readOnly이며 새 승인 버튼이 없다. 서버는 과거 날짜 자체를 금지 조건으로 쓰지 않는다. 미해결 PENDING의 유효한 재승인을 제거하는 정책으로 해석하지 않는다.

## 종료 후 중량 검토와 명시 승인 — V36

### 조회와 봉인

`GET /api/v1/workout-sessions/{id}/weight-review`는 본인 현재 세대의 세션에서 아래 값을 읽는다. 세션 상세의 최초 평가와 별도 응답이다. frozen은 이전 데이터·명시 FINISH가 없는 상태에서 null일 수 있으며 과거 평가를 소급 생성하지 않는다.

```text
View = {userId,dataGeneration,sessionId,version,frozen:Frozen|null,
        routineVersion:Counter|null,current:[Current],approvals:[Applied],loadSemanticsByExercise}
Frozen = {schemaVersion:1,sessionVersion,assessedAt,exercises:[Item]}
Item = {sessionExerciseId,sourcePlacementId,standardExerciseId,name,loadType,
        recommendedWeightKg:Decimal|null,guidance:ReviewExercise}
Current = {sessionExerciseId,approvedWeightKg:Decimal|null,available:boolean,approvalEventId:UUID|null}
Applied = {id,eventId,sessionExerciseId,sourcePlacementId,
           previousWeightKg,nextWeightKg,occurredAt,recordedAt,
           source:"WORKOUT_REVIEW"|"WORKOUT"|"CLOSED_PENDING_RESOLUTION"}
```

- FINISH에서 기존 completionAssessment와 별개로 당시 guidance와 recommendedWeightKg를 completion_weight_review_snapshot에 저장한다. 이후 실제 수행 정정·루틴 편집·승인으로 바뀌지 않는다.
- 원계획 종목 누락 또는 제조사/부하 방식 변경은 봉인 권고 전체를 SESSION_COMBINATION_CHANGED로 제외하고 디로딩은 DELOAD_SESSION으로 제외한다. 단순 종목 추가만으로는 제외하지 않는다. 원래 슬롯 대체 연결·공식 evaluate의 전체 제외는 [아직 남은 정책 차이](#2026-11-13-후속-확정-정책과-구현-경계)다.
- 정상 문맥에서 실제 수행이 없으면 NO_PERFORMED_SETS, 문맥/목표 불일치 등은 UNAVAILABLE이다. 미완료 또는 첫 N개 중 최소 반복 미달은 DECREASE, 모두 최대 이상은 INCREASE, 그 외는 MAINTAIN이다. 권고 폭은 PLATE/STACK 5kg·그 외 2kg이며 감량 하한은 0이다. 기준은 당시 승인 문맥이며 첫 실제 세트 중량이 아니다.
- current는 현재 원배치·표준 운동·제조사·부하 방식·세트/반복 목표의 일치와 최신 승인값을 나타낸다. approvals는 실제 APPLIED 요청과 progress_change_events가 연결된 사건만 반환한다. source는 이 응답의 출처이며 성장 Point.source의 ROUTINE_EDITOR/WORKOUT과 별개다.

### 최종 승인

`POST /api/v1/workout-sessions/{id}/weight-review-approvals`의 요청은 다음과 같다. 공통 쿠키·CSRF·엄격 JSON 규칙을 적용한다.

```text
{dataGeneration:Counter,expectedVersion:Counter,expectedRoutineVersion:Counter,
 confirm:true,
 approvals:[{id:UUID,sessionExerciseId:UUID,previousWeightKg:Decimal,nextWeightKg:Decimal,expectedApprovalEventId:UUID|null}]}
```

승인 목록은 비어 있지 않고 요청 ID·종목 ID가 각각 유일해야 한다. 각 항목의 expectedApprovalEventId는 필수 키이며 조회 응답 current의 approvalEventId를 전송한다. 이전 승인 사건이 없으면 null이다. 중량은 유효한 정규 십진 문자열이다. 전체/선택은 목록의 차이이며 별도 전체 승인 endpoint가 아니다. 수동 승인값은 권고 수치·방향과 같도록 강제하지 않으며 사용자 초안을 명시 확정한다.

1. 소유 계정 → 원루틴 → 세션 순서로 잠근다. 현재 dataGeneration을 검사한다.
2. 모든 ID가 이미 동일 final_review 요청(종목·이전/다음 값·expectedRoutineVersion 일치)이면 읽기 전용 재확인한다. 이후 세션 정정/루틴 변경이 있어도 같은 사건을 재적용하지 않는다. 기존 요청 일부와 새 요청을 섞거나 같은 ID의 내용을 바꾸면 충돌한다.
3. 새 쓰기는 비삭제 FINISHED 일반 세션·활성 원출처·쓰기 가능 상태, 현재 session.version과 routine.version, 봉인된 권고와 일치하는 원배치/조합/목표를 검사한다. V83 이후에는 권고 조회와 동일하게 `workout_review_evidence`를 통해 유효한 수행 참조와 최초 평가 당시 반복 수를 복원한다. 삭제로 권고 근거가 제거된 종목 및 이미 최종 승인됐거나 PENDING인 종목은 충돌이다.
4. previousWeightKg가 **현재 루틴 승인값과 봉인된 referenceWeightKg 모두**와 같고 nextWeightKg와 달라야 한다. 서버 현재 시각이 closedAt·해당 종목 선행 요청보다 앞서지 않는지 확인하고 순번 overflow를 막는다.
5. 선택 항목을 한 트랜잭션에서 final_review=true·created_after_closure=true·APPLIED로 저장하고 WORKOUT 승인 사건과 현재 루틴 값을 갱신한다. routine.version은 일괄 1회, session.version은 1 증가한다. 수행 기록·최초 계획·두 봉인 평가/권고·종료 시각은 변경하지 않는다. 응답은 최신 View다.

주요 실패는 SESSION_VERSION_CONFLICT, RESOLUTION_CONFLICT, SOURCE_NOT_APPROVABLE, APPROVAL_REQUEST_ID_CONFLICT 및 공통 소유권·세대·삭제·쓰기 제한 오류다. HTTP 상태·응답 형식은 기존 공통 오류 계약을 따른다. 실패 시 일부만 적용하지 않는다.

Frontend SavedWeightReview는 저장 후 GET을 다시 읽어 요청 ID·출처 WORKOUT_REVIEW·최종값을 확인한 뒤 승인 완료로 표시한다. 유실/실패 시 현황을 다시 읽고 초안·오류를 유지한다. 자동 POST 재전송을 보장하지 않으며 수동 재시도에서 새 요청 ID가 생성될 수 있으므로 서버 재조회 결과가 중요하다. 프리뷰의 메모리 승인은 이 계약과 무관하다.

### 구현 근거

[WorkoutReviewService](../../src/main/java/com/overload/overload_server/workoutsession/WorkoutReviewService.java)의 parse/freeze/get/approve/view, [WorkoutSnapshotService](../../src/main/java/com/overload/overload_server/workoutsession/WorkoutSnapshotService.java)의 FINISH, [V36](../../src/main/resources/db/migration/V36__persist_finished_weight_review.sql), [SavedWeightReview](../../../overload-pwa/src/features/workout-online/SavedWeightReview.tsx)를 대조했다. [WorkoutSessionIntegrationTests](../../src/test/java/com/overload/overload_server/workoutsession/WorkoutSessionIntegrationTests.java)의 eighthFinalApprovalStoresManualValueInsteadOfRecommendation, sixthReviewRejectsNewerApprovalVersionAndCannotRelabelRoutineEditorAsSessionApproval, sixthSelectedApprovalIsAtomicAndLeavesOtherExercisesUnapproved 및 시간 구간 보존/오류 테스트의 실제 assertion을 확인했다. 이번 문서 작업에서 실행하지 않았다.

## 웨이트 시간 구간 — V37

정책 3-3은 아래 A안을 유지하도록 확정했다. 백그라운드 시간 확장은 장기 검토이며 현재 요구가 아니다.

snapshot의 선택 `weightTiming`을 PUT snapshot과 FINISH에서 받으며 상세 snapshot에도 반환한다. 기존 AppliedPlan schemaVersion=2와 별개다. 생략은 기존 저장값을 유지하며 명시 null·잘못된 구조는 허용하지 않는다.

```text
weightTiming = {schemaVersion:1,complete:boolean,
                intervals:[{startedAt:Instant,endedAt:Instant}]}
```

- 각 구간은 end > start, 시각 오름차순·서로 겹치지 않으며 최대 10,000개·합계 최대 86,400,000ms다. 서버는 시작 전/서버 현재 이후 구간을 거부한다.
- 저장된 구간의 삭제·시작 변경·마지막 외 종료 변경·종료 단축을 거부한다. 마지막 구간은 연장 가능하며 새 구간을 뒤에 추가한다. complete=false는 true로 되돌릴 수 없다.
- FINISH의 endedAt 뒤 구간은 거부한다. 종료 후 정정/복구에서 이 값을 바꾸지 않으며 DB 트리거도 종료 상태의 구간 변경을 막는다. 구간을 새 종료 기록이나 승인 사건으로 해석하지 않는다.
- Frontend weight-timing은 워밍업 완료·선택된 미완료 WEIGHT·휴식 아님·화면 보임·종료 전을 측정한다. 숨김/유산소/휴식/워밍업은 제외한다. 복원·기기 인계에서 관찰 못 한 틈은 complete=false이며 실제 신체 동작 측정이나 백그라운드 시간 보장을 뜻하지 않는다.
- recordSummary는 전체=endedAt−startedAt, 웨이트=확인 가능한 구간 합, 유산소=현재 유효 COMPLETED activeMs 합, 비수행=전체−웨이트−유산소로 계산한다. 필요한 원본 누락/불완전·합계 초과는 미확인이며 임의 0·음수로 보정하지 않는다. 웨이트 유형 자체가 없을 때의 0과 측정 누락을 구분한다.
- 자동 타이머 원본·기록 시각·밀리초 정밀도는 보존한다. 최근 목록의 HH:MM 표시와 상세의 초 단위 표시는 원본 변경이 아니다.

근거: [WorkoutSnapshotRequests](../../src/main/java/com/overload/overload_server/workoutsession/WorkoutSnapshotRequests.java), [WorkoutSnapshotService](../../src/main/java/com/overload/overload_server/workoutsession/WorkoutSnapshotService.java)의 validateWeightTiming/finish, [V37](../../src/main/resources/db/migration/V37__persist_weight_activity_intervals.sql), [session-clock](../../../overload-pwa/src/features/workout-local/session-clock.ts), [record-summary](../../../overload-pwa/src/features/workout-online/record-summary.ts).

## 현재 제공 범위

V12는 `workout_sessions`를 추가한다. InitialPlan은 `initial_plan_snapshot` JSONB 하나가 유일한 원본이다.
V13은 현재 AppliedPlan과 수행·승인·정정 사실을 추가한다. V14는 명시 종료 시각·서버 종료 시각·최초 평가만 추가한다. 예정 세트 수만큼 수행 행이나 객체를 생성하지 않는다.
V15는 기존 테이블의 논리 삭제·복구 이력·승인 문맥만 확장한다. 종료·사후 정정과 이전 선택 복구 연결의 당시 근거는 [진행 운동의 로컬 보호](../../../overload-pwa/docs/engineering/frontend.md#12-진행-운동의-로컬-보호-및-복원)를 따른다. 종료된 세션의 ACTIVE 쓰기나 자동 재개는 제공하지 않는다.

## HTTP·인증

기존 SessionPrincipal의 userId, 세션 쿠키, 쓰기의 X-CSRF-TOKEN을 사용한다. userId를 입력받지 않는다.
별도 editorProof·기기 비밀 토큰·기기 인증 테이블은 없다. editorDeviceId는 인증 수단이 아닌 브라우저 인스턴스 UUID다.
종료 목록의 명시된 페이지 query 외 query는 지원하지 않으며 GET body도 거절한다. 쓰기의 Content-Type은 application/json이다.
성공·명시적 오류는 no-store, 기존 X-Request-ID를 유지한다. Entity를 반환하지 않는다.
UUID는 완전한 하이픈 표기(대소문자 허용), Counter는 0..9223372036854775807의 정규 십진 문자열이다.
JSON 중복 키·추가 필드·필수 필드 누락·명시적으로 허용하지 않은 null·잘못된 타입·후행 JSON을 거부한다.

| 메서드 | 경로 | 성공 |
|---|---|---|
| POST | /api/v1/workout-sessions | 신규201+Location, 동일 시작 재확인200 |
| GET | /api/v1/workout-sessions/active | 200, session은 상세 또는null |
| GET | /api/v1/workout-sessions/closed | 200, 본인 현재 세대 종료 메타의 제한 페이지 |
| POST | /api/v1/workout-sessions/recent-performance/lookup | 200 · 웨이트 조합의 최근 실제값과 반복 근거 |
| POST | /api/v1/workout-sessions/recent-cardio/lookup | 200 · 최근 실제 유산소 참고값 |
| GET | /api/v1/workout-sessions/{id} | 200, 본인 현재 세대 상세 |
| POST | /api/v1/workout-sessions/{id}/takeover | 200, 새 epoch 또는 동일 인수 확인 |
| PUT | /api/v1/workout-sessions/{id}/snapshot | 200, 전체 확정 상태 저장 또는 중복 ACK |
| POST | /api/v1/workout-sessions/{id}/approval-resolutions | 200, 미해결 승인 명시 해결 또는 결과 재확인 |
| POST | /api/v1/workout-sessions/{id}/finish | 200, 최종 snapshot·최초 평가·종료 또는 동일 종료 재확인 |
| PATCH | /api/v1/workout-sessions/{id}/records | 200, 종료 후 선택 수행 정정·명시 삭제 |
| DELETE | /api/v1/workout-sessions/{id} | 200, 종료 세션 전체 논리 삭제 |
| POST | /api/v1/workout-sessions/{id}/closed-approval-resolutions | 200, 종료 후 PENDING 해결 |
| GET | /api/v1/workout-sessions/{id}/progress-assessment | 200, ACTIVE 종목별 잠정 평가 |
| GET | /api/v1/workout-sessions/{id}/benchmarks | 200 · 비교 문맥별 Benchmark 읽기 |
| GET | /api/v1/workout-sessions/{id}/weight-review | 200, 종료 봉인 권고·현재 문맥·실제 승인 사건 |
| POST | /api/v1/workout-sessions/{id}/weight-review-approvals | 200, 명시 전체/선택 승인 또는 동일 요청 재확인 |
| GET | /api/v1/workout-sessions/{id}/record-change-events | 200, 본인 세션 변경 이력 |

START의 모든 필드:

```text
{id:UUID, dataGeneration:Counter, routineId:UUID, editorDeviceId:UUID,
 startedAt:Instant, workoutDate:LocalDate, startedTimeZone:IANA}
```

startedAt은 실제 사용자 시작 시각이다. UTC `YYYY-MM-DDTHH:mm:ss[.SSS]Z`, 소수초 최대3자리, 연도0001..9999다.
workoutDate는 실제 유효한 YYYY-MM-DD이며 시작 시각을 해당 IANA 시간대로 변환한 날짜와 일치해야 한다.
잘못된 JSON/날짜 형식은400, 시간대·현지 날짜 문맥 불일치는422 CLOCK_CONTEXT_INVALID다.
START의 startedAt은 서버 시각보다 최대 2분 빠를 수 있고, 이를 넘으면 422 CLOCK_CONTEXT_INVALID로 거절한다. 저장할 수 없는 운동이 시작되는 것을 막기 위한 기준이다. 디로딩 START에도 적용한다.
서버 업로드 시각으로 덮어쓰지 않는다.

takeover의 모든 필드:

```text
{dataGeneration:Counter, editorDeviceId:UUID, expectedWriterEpoch:Counter}
```

현재 epoch가 기대값이면 이전 기기 승인 없이 writerEpoch/version을 각각1 올리고 새 기기를 지정하며 localRevision=0으로 한다.
현재 epoch가 기대값+1이고 대상 기기가 같다면 직전 인수 응답 유실의 재확인으로200, 추가 변경 없음이다.
다른 인수가 끼어든 오래된 요청은409 EDITOR_OWNERSHIP_LOST다. Counter overflow도409이며 전체 롤백한다.
새 권한은 서버의 마지막 확정 상태를 사용한다. 이전 권한의 로컬 상태는 인계 대상에서 제외되며, 이전 기기는 권한 상실 확인 뒤 폐기한다. takeover는 lastWorkoutSyncedAt을 갱신하지 않는다. 별도 heartbeat·주기 송신은 없다.

## 응답·불변 계획

상세:

```text
{userId,dataGeneration,id,status:"ACTIVE"|"FINISHED"|"AUTO_CLOSED",version,startedAt,workoutDate,startedTimeZone,
 editorDeviceId,writerEpoch,localRevision,lastWorkoutSyncedAt,initialPlan,lastSnapshotSavedAt,snapshot,loadSemanticsByExercise,
 endedAt:Instant|null,closedAt:Instant|null,completionAssessment:CompletionAssessment|null,deletedAt:Instant|null}
initialPlan = {schemaVersion:2,routineId,routineName,routineVersion,
 weightExercises:[{sessionExerciseId,sourcePlacementId,standardExerciseId,exerciseName,
   manufacturerId:UUID|null,loadType:LoadType|null,setCount,minReps,maxReps,initialWeightKg,approvedWeightKg}],
 cardioActivities:[{sessionActivityId,sourcePlacementId,plan:CardioPlan}]}
```

Counter는 문자열, 계획 수는 JSON 정수, decimal은 기존 루틴 정규 문자열이다. 두 배열은 원래 배치 순서이며 루틴 version은 출처 정보일 뿐 비교 계보 key가 아니다.
세션 종목/활동에는 새 UUID를 부여하고 배치 UUID와 구별한다. 수행 슬롯이나 세트 UUID는 생성하지 않는다.
ACTIVE 응답은 `{userId,dataGeneration,session:상세|null}`이다. 호출 기기는 응답 editorDeviceId와 자신의 ID를 비교해 읽기 전용 여부를 표시한다. 인계 화면은 같은 계정의 [로그인 기기 목록](../engineering/security-session.md#로그인-기기와-원격-종료)에서 이 ID의 OS·브라우저·유형·실행 환경을 선택적으로 표시한다. 로그인 기기 목록에 편집 기기가 없거나 조회에 실패해도 기존 인계의 인증·편집권 검증은 적용한다.
snapshot 구조는 아래를 따른다. START·상세·takeover 및 ACTIVE 내부 상세는 같은 확장 DTO를 사용한다. `loadSemanticsByExercise`는 세션 종목 UUID를 키로 삼아 최초·추가·대체 웨이트와 기록이 남은 웨이트의 부하 의미를 전달한다. 비활성 표준 운동도 조회한다. PWA는 이를 로컬 세션에 보관한다. SNAPSHOT·FINISH의 본문·해시·ACK와 기기 인계의 writerEpoch 계약은 유지한다. 서버는 직접 조회한 의미로 ASSISTANCE의 적용 계획과 실제 수행이 STACK인지 검증한다.

START는 고정 UUID와 원래 요청을 사용한다. 이미 본인 현재 세대의 동일 ID가 있으면 루틴·최초 기기·시각·날짜·시간대 일치 확인 후 현재 세션을 반환한다.
이 재확인은 루틴 삭제 이후에도 가능하며 InitialPlan 재복사·편집권 재부여·시각 갱신을 하지 않는다. 다른 내용·타 소유자 ID 점유는409다.
동시 생성 PK/ACTIVE UNIQUE 경쟁은409 WRITE_CONFLICT이며 새 트랜잭션의 동일 START로 확인할 수 있다.

초기 version/writerEpoch/localRevision은0이다. 마지막 동기화 시각은 START의 서버 저장 시각이며 실제 시작 시각과 구별한다.
InitialPlan은 JPA updatable=false 및 PostgreSQL immutable-start trigger로 수정할 수 없다. 관계형 계획 사본은 없다.
루틴·종목 이름/목표/승인값 변경·배치 제거·루틴 논리 삭제가 이 JSONB를 바꾸지 않는다. 삭제 cascade는 없다.

## 제약·트랜잭션

ACTIVE 부분 UNIQUE는 **user_id 단독**이다. 세대가 바뀌어도 한 계정의 ACTIVE를 두 개 허용하지 않는다.
세션 owner/generation 및 source routine은 복합 FK다. 구 세대 연결·자동 세대 이관은 허용하지 않는다.
향후 reset은 users 배타 잠금 아래 기존 운동 데이터 정리·세대 증가·재구성을 원자 처리해야 한다. 현재 reset API는 없다.

G1부터 START는 workoutTransactionManager의 READ_COMMITTED 쓰기 트랜잭션 하나에서 users FOR UPDATE → routine FOR SHARE → 종목 UUID순 공유 잠금 → InitialPlan/세션 INSERT를 처리한다. owner 잠금 대기 이후 최신 커밋 상태를 읽고 루틴 PUT/DELETE·주간 일정 PUT과 직렬화한다.
관리 변경이 먼저 확정되면 START는 최신 계획을 복사하고, START가 먼저 확정되면 해당 원본 구성/삭제·주간 배정의 실제 변경은409 ACTIVE_SESSION_EXISTS다. 기존 세션 승인·snapshot/FINISH·ACK·임시 계획·정정/복구에는 새 관리 guard를 적용하지 않는다. 동시 START는 사용자 행에서 직렬화하고 ACTIVE UNIQUE도 유지한다. 경합 실패는409, 자동 재시도/병합 없음이다.
같은 트랜잭션에서 JDBC owner 조회와 JPA 잠금·삽입을 처리한다. takeover는 users 공유 잠금→본인 세션 FOR UPDATE로 직렬화한다.
세션 상세/ACTIVE는 예약 작업과 같은 후보 조건을 잠금 없이 먼저 확인한다. 만료 후보가 있을 때만 짧은 별도 users 공유 잠금→session 배타 잠금 트랜잭션에서 기한을 다시 판정하고 자동 만료를 확정한다. 그다음 기존 readOnly REPEATABLE_READ로 owner/generation 및 DTO를 일관되게 완성한다. 만료 전환 외 수행 변경·만료 연장·seed를 하지 않는다. Task 008 종목/설정 GET의 읽기 전용 경계는 변경하지 않는다.
기존 primary JDBC 관리자·Spring Session REQUIRES_NEW·CSRF·인증 수명 정책은 유지한다.

## 오류

본문은 `{code}`다. 기존401 AUTHENTICATION_REQUIRED와403 CSRF_INVALID/ACCESS_DENIED를 유지한다.
400 INVALID_REQUEST,404 SESSION_NOT_FOUND/ROUTINE_NOT_FOUND,422 CLOCK_CONTEXT_INVALID,
409 DATA_GENERATION_MISMATCH/SESSION_ID_CONFLICT/ACTIVE_SESSION_EXISTS/EDITOR_OWNERSHIP_LOST/SESSION_NOT_ACTIVE/WRITE_CONFLICT를 정의한다.
타 소유자 조회/인수는 미존재와 같은404이며 UUID 점유 응답에 소유자 정보를 넣지 않는다.
확인된 연결·timeout 오류는503 WORKOUT_DATA_UNAVAILABLE, 예상 밖 실패는500 WORKOUT_DATA_WRITE_FAILED다.
405/415 등 프로토콜 오류는 기존 MVC 경계를 유지한다. SQL·예외 원문·민감정보는 본문에 노출하지 않는다.

## V13 저장 경계

| 저장 위치 | 원본과 관계 |
|---|---|
| workout_sessions.applied_plan_snapshot | 현재 적용 목표·순서의 유일 원본 JSONB. InitialPlan과 별개의 변경 가능한 계획 |
| workout_sessions.last_snapshot_hash/saved_at | 현재 epoch의 마지막 수락 revision의 정규 요청 hash와 ACK 시각. 요청별 영수증 아님 |
| session_exercises | 세션 종목/활동 UUID와 종류·표준 운동 ID. 목표·승인값·원래 순서를 복제하지 않음 |
| performed_sets | 실제 완료 세트와 최초 저장 당시 승인 문맥, 명시 삭제 tombstone |
| cardio_results | completed/skipped 확정 결과와 원본 타이머·허용 정정값·tombstone |
| session_weight_approval_requests | 불변 승인 의도·종목별 sequence·선행 의존성과 적용/해결 사실 |
| record_change_events | 수행 정정·삭제 전후 값과 서버 기록 시각. 클릭/전송 로그 아님 |
| progress_change_events의 추가 출처 FK | 실제 승인 중량 변화만 WORKOUT 사건으로 추가. V11 사건·기존 컬럼값 보존 |

V12→V13은 기존 모든 컬럼값을 유지하고 InitialPlan에서 현재 계획과 종목 ID registry만 초기화한다. 초기 수행/승인 행을 만들지 않는다.
InitialPlan은 계속 유일한 최초 계획 원본이며 관계형 registry는 그 계획의 두 번째 사본이 아니다.
현재 AppliedPlan에는 목표·순서와 장비만, 실제 중량·반복·시간은 수행 테이블에만 저장한다.
새 WEIGHT 종목은 활성 상태이며 근육 타겟·분할 검수를 모두 완료한 SETS_REPS 표준 운동을 참조해야 한다. 기존에 저장된 종목은 활성·검수 상태가 바뀌어도 START 재확인·snapshot·복구에 사용할 수 있다.
새 세션 종목에는 출처 배치 입력 필드가 없다. InitialPlan에 출처가 있는 최초 종목만 원래 루틴 배치로 승인할 수 있다.

## 표준 운동·장비 단일 계약

InitialPlan/AppliedPlan/CompletionAssessment는 schemaVersion=2만 사용한다. 평가 ruleVersion은 기존 task009-completion-v1을 유지한다. /api/v1 경로와 외부 메타·writerEpoch/localRevision 계약은 유지하며 구 JSON codec은 없다.

InitialPlan.weightExercises의 각 항목은 기존 목표·출처·중량에 manufacturerId:UUID|null, loadType:LoadType|null을 포함한다. START가 루틴 값을 자동 복사하며 재선택 입력은 없다. AppliedPlan.weightExercises는 {sessionExerciseId,setCount,minReps,maxReps,manufacturerId,loadType}다. 모든 장비 키는 필수 nullable이며 LoadType은 PLATE/STACK/DUMBBELL/BODYWEIGHT만 허용한다.

진행 중 장비 변경은 AppliedPlan만 바꾼다. 루틴·InitialPlan·기존 완료 세트는 유지한다. performedSets/복구 SetValue에도 manufacturerId/loadType을 필수로 전송한다. 새 세트에는 완료 당시 값을 넣는다. 전체 snapshot에는 변경 전후 장비 세트가 함께 올 수 있으므로 현재 AppliedPlan과 일치를 강제하지 않는다. 서버는 존재하는 제조사 UUID를 검증하고, 저장된 세트의 장비 변경은422 IMMUTABLE_RECORD_CONTEXT로 거절한다. 없는 제조사는422 INVALID_SNAPSHOT이며 전체 요청을 롤백한다. 보존/미송신 완료 사실은 제조사 비활성만으로 거절하지 않는다. PostgreSQL도 수행 장비 불변 trigger를 적용한다.

장비 필드는 canonical snapshot hash·계획 동등성에 포함한다. 같은 revision의 장비 차이는409 REVISION_PAYLOAD_MISMATCH다. 장비 계획의 실제 변경은 lastWorkoutSyncedAt을 갱신하고 높은 revision의 동일 내용은 연장하지 않는다.

**장비 정책 적용 전 코드 이력.** 공식 비교 Context에는 standardExerciseId만 있고 제조사/부하는 비교 키·승인 조건에 없다. 장비만 바뀐 루틴 편집은 기존 version 경합 규칙상 PENDING/ROUTINE_CHANGED가 될 수 있지만 승인값을 유지한다. 현행 루틴 교체의 NEW 계약과 저장 전 원복의 소스 차이는 [루틴 계약](routine-management.md)을 따른다. 현재 공식 평가 문맥은 [벤치마크 조회](#workout-benchmarks-api)에서 확인한다.

사후 일반 정정은 장비를 입력받지 않고 원본을 유지한다. 복구에는 원본 장비를 포함하며 동일 UUID 내용 비교·감사 before/after에도 포함한다. UNVERIFIED 복구 역시 장비를 보존한다. 최초 계획·봉인 계획·최초 평가·FINISH 재확인은 변경하지 않는다. record-change-events.changeContext의 schemaVersion은 감사 문맥 자체의 기존1로서 계획 schema2와 별개다.

## snapshot 정확한 요청 계약

아래 모든 키는 필수다. nullable 값도 키를 생략하지 않는다. 배열은 비어 있을 수 있지만 AppliedPlan에는 최소 한 종목/활동이 있어야 한다.

```json
{
  "dataGeneration": "0",
  "editorDeviceId": "11111111-1111-4111-8111-111111111111",
  "writerEpoch": "0",
  "localRevision": "1",
  "snapshot": {
    "sessionExercises": [
      {"id": "22222222-2222-4222-8222-222222222222", "kind": "WEIGHT", "standardExerciseId": "33333333-3333-4333-8333-333333333333"}
    ],
    "appliedPlan": {
      "schemaVersion": 2,
      "weightExercises": [{"sessionExerciseId": "22222222-2222-4222-8222-222222222222", "setCount": 3, "minReps": 6, "maxReps": 10, "manufacturerId": null, "loadType": null}],
      "cardioActivities": []
    },
    "performedSets": [
      {"id": "44444444-4444-4444-8444-444444444444", "sessionExerciseId": "22222222-2222-4222-8222-222222222222", "ordinal": 1, "weightKg": "62.5", "reps": 8, "completedAt": "2026-10-31T16:02:00Z", "weightContext": {"kind": "APPROVAL_REQUEST", "requestId": "55555555-5555-4555-8555-555555555555"}, "manufacturerId": null, "loadType": null}
    ],
    "cardioResults": [],
    "deletedPerformedSetIds": [],
    "deletedCardioResultIds": [],
    "approvalRequests": [
      {"id": "55555555-5555-4555-8555-555555555555", "sessionExerciseId": "22222222-2222-4222-8222-222222222222", "sequence": "1", "previousRequestId": null, "expectedRoutineVersion": "0", "previousApprovedWeightKg": "60", "nextApprovedWeightKg": "62.5", "occurredAt": "2026-10-31T16:01:00Z"}
    ]
  }
}
```

`sessionExercises.kind`: WEIGHT는 standardExerciseId UUID 필수다. V33의 새 CARDIO는 표준 UUID를 저장하고, 기존 연결 없는 CARDIO는 null을 유지한다. ID·종류·표준 운동은 불변이며 누락된 기존 registry를 삭제하지 않는다. WEIGHT는 선택 `replacesInitialExerciseId`로 최초 슬롯을 가리킬 수 있다. snapshot은 종목별 시간 근거의 `weightTiming`·전체 시계의 `timeline` 및 조합 변경 표시 `originalCombinationChanged`를 선택 필드로 받는다.
AppliedPlan의 배열 순서가 현재 계획 순서다. CARDIO 항목은 `{sessionActivityId,plan}`이며 plan은 기존 [루틴 CardioPlan](routine-management.md)의 키·제약을 그대로 사용한다.
`setCount`와 종목별 확정 세트 수는 최대 100, 반복 목표와 실제 `reps`는 1~999의 JSON 정수다. `minReps`≤`maxReps`다. `ordinal`은 1~2147483647이며 계획 세트 수를 초과할 수 있다. snapshot·FINISH의 UTF-8 본문 상한은 6,000,000바이트다.
중량은 0~1000 kg, 소수 최대 6자리의 정규 문자열(불필요한 소수 끝0 없음)이다. 시각은 START와 같은 UTC 밀리초 이하 형식이다.

`weightContext`는 다음 중 하나다. 어떤 경우에도 실제 weightKg와 승인 중량을 동일하다고 추정하지 않는다.

- `{kind:"INITIAL_APPROVED",requestId:null}`: 최초 종목만 허용. InitialPlan 승인값을 최초 저장 문맥으로 고정.
- `{kind:"TODAY_ONLY",requestId:null}`: 오늘만 수행. 승인값 없음. 추가 종목에도 허용.
- `{kind:"APPROVAL_REQUEST",requestId:UUID}`: 본 세션·종목의 보존 요청 참조. 서버 최초 수행 저장 시의 요청 상태와 APPLIED일 때의 승인값을 고정.

CARDIO 확정 항목의 모든 키:

```text
{id,sessionActivityId,status:"COMPLETED"|"SKIPPED",startedAt:Instant|null,occurredAt:Instant,result:CardioResult|null}
CardioResult = {timerMs:Integer,activeMs:Integer,corrected:Boolean,distanceKm:Decimal|null,averageBpm:Integer|null,measurement?:Object|null}
```

COMPLETED는 startedAt/result 필수, SKIPPED는 result=null이며 미완료 값을 생성하지 않는다.
timerMs는 0..9007199254740991 범위의 불변 밀리초다. activeMs는 1000..86400000 범위의 1000의 배수다. corrected=false이면 24시간 이내 원본의 정수 초 반올림값과 일치해야 한다. [유산소 시간 계약](cardio-actual-measurements.md#b-02-r-유산소-시간-계약)
직접 거리 0.001~500 km, 계산 거리 0~500 km를 TREADMILL/BIKE/OUTDOOR에서 받는다. 평균 심박은 20~250이다. 속도·경사·거리 출처는 [실제 측정](cardio-actual-measurements.md)을 따른다.
초안·현재 running/paused 상태·타이머 앵커는 이 API에 저장하지 않는다.
모든 수행/승인 시각은 시작 이후, 유산소 종료는 시작 이후, timerMs는 해당 경과시간 이하여야 한다. 승인 문맥을 참조한 세트는 승인 요청 시각 이후여야 한다.
sequence가 뒤인 승인 시각이 선행 보존 요청보다 앞서면 CLOCK_CONTEXT_INVALID다. 서버 시각으로 보정하지 않는다.

### 교체·삭제·정정

- AppliedPlan은 전체 교체한다. 기존 완료 수행이 있는 종목을 빼려면 같은 snapshot에서 해당 수행 전부를 삭제 ID로 명시해야 한다. 완료 수행을 그대로 둔 제외는422 PERFORMED_EXERCISE_IN_USE다.
- 기존 유효 수행을 active 배열과 삭제 배열 양쪽에서 누락하면422 SNAPSHOT_INCOMPLETE다. 누락을 삭제 의도로 해석하지 않는다.
- 명시 삭제는 삭제 시각과 UUID를 남기고 실제 값과 이전 정정 이력을 파기한다. 이미 삭제한 ID 재확인은 무변경이다. 일반 snapshot은 삭제한 UUID를 부활시키지 않는다.
- 같은 ordinal/활동의 교체는 이전 UUID를 명시 삭제하고 새 UUID로 완료 사실을 추가한다. 기존 삭제 UUID의 재사용은 금지한다.
- 기존 세트 UUID·종목·ordinal·완료 시각·승인 참조/최초 승인 문맥·제조사·부하는 불변이다. 중량·반복만 정정하며 before/after audit를 남긴다.
- 유산소 UUID·활동·status·시작/완료 시각·timerMs는 불변이다. activeMs/정정 플래그/거리/BPM만 허용 범위 안에서 정정한다.
- 승인 요청·처리 결과와 registry는 서버 보존 사실이다. 후속 입력에서 빠져도 삭제/재적용하지 않는다.
- 원래 미완료 종목을 빼도 InitialPlan은 유지된다. 현재 계획 축소를 원계획 완료로 해석하지 않으며, 최초 종료 평가에서도 원계획 완료 여부를 별도로 확인한다.

### revision·ACK

현재 epoch에서 localRevision>0의 높은 값만 수락한다. 연속 번호일 필요는 없다.
동일 revision·동일 정규 요청은200 duplicate=true이며 운동 DML/시간/version 변경이 없다. 다른 본문은409 REVISION_PAYLOAD_MISMATCH, 낮은 revision은409 REVISION_STALE다.
객체 키 순서·UUID 대소문자·identity/수행/삭제 배열의 순서는 의미를 바꾸지 않는다. 계획 순서는 보존하고 승인 배열은 종목별 sequence로 정규화한다.
ACK 유실 시 같은 입력을 재전송한다. 응답/상세의 acceptedLocalRevision 또는 localRevision과 승인 결과를 확인한다.
높은 revision의 실제 무변경 저장은 수락 revision/hash·snapshotSavedAt·version만 갱신한다. lastWorkoutSyncedAt은 AppliedPlan/유효 수행/명시 삭제/허용 정정이 실제 달라진 경우만 갱신한다.
takeover는 localRevision=0/hash=null/lastSnapshotSavedAt=null로 새 epoch를 시작하며 계획·수행·승인 결과·lastWorkoutSyncedAt을 유지한다.

정확한 ACK 키(모든 Counter는 문자열):

```text
{userId,dataGeneration,sessionId,writerEpoch,acceptedLocalRevision,version,snapshotSavedAt,lastWorkoutSyncedAt,duplicate,approvalResults:[ApprovalResult]}
ApprovalResult = {id,sessionExerciseId,sequence,status:"APPLIED"|"PENDING"|"NOT_APPLIED",reason:String|null,
 approvalEventId:UUID|null,routineVersionBefore:Counter|null,routineVersionAfter:Counter|null,resolvedAt:Instant|null,resolvedByRequestId:UUID|null}
```

START/상세/takeover의 추가 `snapshot`은 `{state:위 snapshot 전체 구조,approvalResults:[ApprovalResult],recordedContexts:[{setId,approvalStateAtRecording,approvedWeightKgAtRecording:Decimal|null}]}`다.
state는 유효 수행·전체 삭제 ID·보존 요청을 반환한다. recordedContexts는 유효한 세트의 최초 문맥만 포함한다. 승인 상태는 서버 응답으로 제공한다.
lastSnapshotSavedAt은 아직 해당 epoch에서 snapshot을 수락하지 않았다면 null이다.

## 명시 승인 적용·충돌·온라인 해결

요청 UUID별 원문 의도를 보존한다. 같은 UUID의 다른 의도는409 APPROVAL_REQUEST_ID_CONFLICT다.
종목별 sequence는1부터 빈틈없이 증가한다. 점유 순번은409 APPROVAL_SEQUENCE_CONFLICT, 건너뜀은422 APPROVAL_SEQUENCE_GAP다.
previousRequestId는 같은 종목의 앞선 요청을 참조하며 그 next 중량과 새 previous 중량이 같아야 한다. 오프라인 연속 승인은 이 연결을 유지한다. 재조회로 확인한 새 독립 승인은 null로 표현한다.
같은 업로드는 잠금 당시 루틴 version을 공통 외부 기준으로 처리한다. 내부 각 승인을 순서대로 적용하고 실제 변화가 있으면 루틴 version은 트랜잭션당1 증가한다. 각 실제 변화 사건은 따로 보존한다.
ACK 유실 후 이어지는 요청은 이 세션의 APPLIED 요청에 저장한 versionBefore→versionAfter 연결이 기대값과 현재값 사이를 빠짐없이 설명하는 경우에만 자체 증가로 인정한다. 외부 변경으로 생긴 빈틈은 승인 충돌이다.

정상은 APPLIED다. 같은 중량의 명시 승인도 의도를 보존하지만 실제 변화 사건/루틴 version 증가는 없다.
루틴 변경(ROUTINE_CHANGED), 출처 삭제(SOURCE_REMOVED), 출처 없음(NO_SOURCE_PLACEMENT), 선행 미해결/미적용(PREDECESSOR_PENDING/PREDECESSOR_NOT_APPLIED)은 PENDING이다.
PENDING이 있어도 유효 수행과 현재 계획은 같은 트랜잭션에서 저장하고200 ACK한다. 승인된 것으로 표시하지 않는다. 저장소 실패/제약 오류를 PENDING으로 바꾸지 않는다.

온라인 해결 요청의 모든 키:

```json
{
  "dataGeneration": "0", "editorDeviceId": "11111111-1111-4111-8111-111111111111", "writerEpoch": "0",
  "expectedSessionVersion": "2", "expectedLocalRevision": "1",
  "sessionExerciseId": "22222222-2222-4222-8222-222222222222",
  "pendingRequestIds": ["55555555-5555-4555-8555-555555555555"],
  "decision": "KEEP_CURRENT", "occurredAt": "2026-10-31T16:05:00Z", "newApprovalRequest": null
}
```

pendingRequestIds는 그 종목의 현재 미해결 요청 전부와 일치해야 한다. session version/localRevision도 같아야 하며 불일치는409 RESOLUTION_CONFLICT다.
KEEP_CURRENT는 선택한 요청을 NOT_APPLIED/KEPT_CURRENT로 확정하고 현재 루틴 승인값을 유지한다.
REAPPROVE는 `decision:"REAPPROVE"`, `newApprovalRequest:{id:새UUID,sequence:다음Counter,expectedRoutineVersion:현재Counter,previousApprovedWeightKg:현재Decimal,nextApprovedWeightKg:Decimal}`를 보낸다.
새 요청의 종목/occurredAt은 해결 요청에서 가져오고 previousRequestId=null이다. 선택한 과거 요청은 NOT_APPLIED/REAPPROVED/resolvedByRequestId=새UUID로 확정한다.
루틴 현재 version/중량을 다시 검증하고 새 요청·새 사건을 지금 발생한 승인으로 원자 저장한다. 삭제/출처 없는 배치는409 SOURCE_NOT_APPROVABLE이며 KEEP_CURRENT만 가능하다.
과거 PENDING을 APPLIED로 소급 전환하거나 기존 수행 문맥·과거 사건을 고치지 않는다.

해결 응답은 `{userId,dataGeneration,sessionId,writerEpoch,localRevision,version,lastWorkoutSyncedAt,approvalResults:[ApprovalResult]}`다.
해결은 session version만 올리고 localRevision/hash/lastWorkoutSyncedAt을 바꾸지 않는다.
응답 유실 시 GET 상세의 status/reason/resolvedAt/resolvedByRequestId로 확인한다. 동일 해결 사실 재확인은200 무변경이다. 별도 영구 요청 영수증/요청 ID는 없다.

## snapshot 트랜잭션과 추가 오류

하나의 workoutTransactionManager READ_COMMITTED 트랜잭션에서 users FOR SHARE → 승인 포함 시 source routine FOR UPDATE → 표준 운동 UUID순 공유 잠금 → 본인 세션 FOR UPDATE → 하위 저장 순서다.
세션 출처 사전 조회는 스칼라 JDBC만 사용하고, 잠금 전에 JPA 세션을 캐시하지 않는다. routine PUT/DELETE와 같은 잠금 순서이며 takeover는 세션 잠금에서 직렬화한다.
수행·승인 요청·실제 변화 사건·정정 이력·계획·버전·ACK 메타는 하나의 커밋이다. 중간 SQL 오류/overflow/불변 문맥 위반은 전체 롤백한다.
CSRF·소유권·세대·편집 기기·epoch 검증은 중복 ACK와 해결 재확인에도 우회하지 않는다.

추가400 INVALID_REQUEST,404 RECORD_NOT_FOUND/EXERCISE_NOT_FOUND,409 RECORD_ID_CONFLICT(다른 문맥이 점유한 수행/종목 UUID),422 INVALID_SNAPSHOT/IMMUTABLE_RECORD_CONTEXT/RECORD_DELETED와 위 도메인 오류를 사용한다. 기존503/500 저장소 오류 경계는 유지한다.
위 snapshot/approval-resolutions는 ACTIVE 전용이다. 종료 후 수정은 아래 별도 계약을 사용한다.

<a id="종료-운동-목록--frontend-5d-최소-읽기-계약"></a>
<a id="월간-이력최근-7일검색-요구와-현행-목록의-차이"></a>

## 종료 운동 목록

`GET /api/v1/workout-sessions/closed`는 인증 principal과 현재 세대에 속한 삭제되지 않은 FINISHED/AUTO_CLOSED를 읽는다. 필수 query는 `view`다. `limit`는 기본 20, 1~50이고 `cursor`는 반환받은 `nextCursor`를 사용한다. 커서는 계정·세대·필터와 실제 범위에 묶인다. 중복·알 수 없는 query 또는 GET body는 400이다.

| view | 조건 |
| --- | --- |
| `MONTH` | `month=YYYY-MM` 필수. 운동 시작일인 `workoutDate`로 월 범위를 계산. |
| `RECENT_7_DAYS` | 스케줄 시간대 우선, 없으면 유효한 IANA `timeZone` 필수. 오늘 포함 7일을 실제 종료일(미확정 종료 시 `closedAt`)로 조회. |
| `ALL` | 전용 검수 스크립트의 전체 세션 순회 및 보존 비교. |
| `SEARCH` | `searchBy=ROUTINE\|EXERCISE`와 `target` 필수. 날짜 범위 없이 선택한 후보의 식별자로 조회. |
| `RECENT_PERFORMED` | 홈 최근 카드용 유효 수행 목록. |

200 응답은 `{userId,dataGeneration,range,sessions,nextCursor}`다. 각 `sessions`는 `id,version,routineId,routineName,status,startedAt,endedAt,closedAt,workoutDate,recordDate,displayTimeZone,achievement,timing,recordCorrected`다. `range`는 `fromDate,toDateExclusive,dateBasis,timeZone`를 전달한다. 목록은 `coalesce(ended_at, closed_at) DESC, id DESC`로 정렬한다. 단건 상세는 별도 GET을 사용한다. [query 파서](../../src/main/java/com/overload/overload_server/workoutsession/ClosedRecordQuery.java) · [응답 DTO](../../src/main/java/com/overload/overload_server/workoutsession/WorkoutSessionResponses.java)

### 전체 이력 검색 후보

`GET /api/v1/workout-sessions/closed/routine-candidates`는 `q`(선택, 빈 값 허용, 최대 100 코드 포인트), `limit`(1~50, 기본 20), `cursor`를 받는다. 인증 계정의 현재 세대에서 삭제되지 않은 FINISHED/AUTO_CLOSED를 사용하며 미수행 세션을 포함한다. 과거 START 이름을 정규화해 부분 검색하고, 같은 루틴 ID는 최신 종료 기록의 이름으로 한 번 표시한다. 논리 삭제된 루틴도 포함한다. 디로딩 후보는 세션에 저장된 디로딩 임시 계획 ID를 사용한다.

기록 탭은 종료 이력과 루틴 후보에 `sessionScope=GENERAL|DELOAD`를 지정한다. 서버는 기간 ID의 실제 귀속으로 구분하고, 지정 모드의 검색과 디로딩 목록에서는 실제 수행으로 기록이 남은 회차만 반환한다. 스코프는 커서에 포함된다. 종료 이력 및 상세 응답의 `timing.officialWorkoutMs`는 항상 0 이상 문자열이다. 미측정값은 `"0"`이며 타임라인·일부 측정 근거·운동 시작 및 종료 시각은 기존 저장 계약을 따른다.

응답은 `{userId,dataGeneration,items,nextCursor}`이고 항목은 `{key,name,lastClosedAt}`다. `lastClosedAt`은 종료 시각이며 AUTO_CLOSED에서는 실제 닫힌 시각이다. 루틴 후보 `key`는 루틴 UUID 또는 `deload:<임시 계획 UUID>`다. 그대로 `searchBy=ROUTINE&target=<key>`에 사용한다. 후보 정렬은 대표 세션의 종료 시각·세션 ID 내림차순이다.

운동 후보는 날짜 조건을 생략한 [수행 운동 API](statistics.md#수행-후보일별-추이선택-프리셋-계획)의 `kind=ALL&groupBy=EXERCISE`를 사용한다. `searchBy=EXERCISE&target=<key>`는 반환된 64자리 후보 키를 받으며, 표준 운동 ID가 없는 과거 유산소에도 같은 키 계산과 완료 근거를 적용한다. 두 후보 커서와 세션 커서는 각각 해당 조회와 계정·데이터 세대에 묶인다.

## 조합별 최근 수행 조회

`POST /api/v1/workout-sessions/recent-performance/lookup`과 `POST /api/v1/workout-sessions/recent-cardio/lookup`은 읽기 전용 성격의 JSON 요청이며 인증과 CSRF를 적용한다. 공통 본문은 `{items:[...]}`, 항목은 1~50개 및 고유 `key`를 요구한다. 응답은 `{userId,dataGeneration,items}`이고 근거가 없으면 해당 참고값은 null이다.

두 API는 요청·응답 구조를 유지하고 디로딩 소속이 없는 유효한 FINISHED만 읽는다. 같은 조합에 유효한 일반 실적이 없으면 기존대로 null이다. G6는 일반 최근값 캐시와 디로딩 조회를 공유하지 않고 디로딩 기본 목표를 해당 임시 계획에서 읽는다. [DL-66](../../../overload-pwa/docs/product/Overload_Deloading_Design_Specification_v1.8.md#10-운동-이력-통계-원본-루틴-보호)

- 웨이트 항목은 `key,standardExerciseId,manufacturerId,loadType,sourcePlacementId`를 받는다. 제조사·부하·배치의 미지정은 nullable이다. 같은 조합의 최신 수행 `latestWeight`와 같은 배치의 순번별 `previousRepetitions`를 구분한다.
- 유산소 항목은 `key,standardExerciseId,activityId,kind`를 받는다. `kind`는 TREADMILL, BIKE, OUTDOOR, STAIRS, OTHER이며 `previous`의 선택 거리·평균 심박·실제 속도를 반환한다. 참고 실적은 현재 실제값의 명시적 입력을 대신하지 않는다.

[검증](../../src/main/java/com/overload/overload_server/workoutsession/WorkoutSessionRequests.java) · [조회와 응답](../../src/main/java/com/overload/overload_server/workoutsession/RecentWorkoutPerformance.java)

## FINISH — 최종 snapshot과 최초 종료 평가

`POST /api/v1/workout-sessions/{id}/finish`, application/json. 요청의 정확한 필드는 기존 snapshot PUT의 `dataGeneration,editorDeviceId,writerEpoch,localRevision,snapshot`에 `endedAt:Instant` 하나를 추가한 것이다. snapshot 구조와 모든 필드·정규화·명시 삭제·허용 정정·승인 요청 규칙은 V13과 동일하다. userId·평가값·승인 처리 상태를 입력받지 않는다.

```json
{
  "dataGeneration": "0",
  "editorDeviceId": "11111111-1111-4111-8111-111111111111",
  "writerEpoch": "0",
  "localRevision": "1",
  "endedAt": "2026-10-31T16:10:00Z",
  "snapshot": {
    "sessionExercises": [{"id":"22222222-2222-4222-8222-222222222222","kind":"WEIGHT","standardExerciseId":"33333333-3333-4333-8333-333333333333"}],
    "appliedPlan": {"schemaVersion":2,"weightExercises":[{"sessionExerciseId":"22222222-2222-4222-8222-222222222222","setCount":3,"minReps":6,"maxReps":10,"manufacturerId":null,"loadType":null}],"cardioActivities":[]},
    "performedSets": [],
    "cardioResults": [],
    "deletedPerformedSetIds": [],
    "deletedCardioResultIds": [],
    "approvalRequests": []
  }
}
```

위 예시는 수행이 없는 부분 명시 종료다. 실제 종료 시각은 시작 이후이면서 최종 유효 세트/유산소의 발생 시각 이후여야 한다. 같은 finish에서 새로 제출한 승인 시각도 endedAt 이후일 수 없다. 기존 승인 해결 같은 후속 관리 시각이나 서버 업로드 시각으로 실제 endedAt을 덮어쓰지 않는다. 모순은422 CLOCK_CONTEXT_INVALID다.

하나의 workoutTransactionManager 트랜잭션에서 기존 snapshot 저장 로직을 재사용하여 최종 수행·승인 요청을 저장하고, 최초 공식 평가·V36 종료 권고 봉인·V37 시간 구간·FINISHED·endedAt·closedAt을 원자 확정한다. 같은 트랜잭션의 세션 version은1회만 증가한다. 유효 수행 부족·PENDING·비교 대상 없음은 종료를 막지 않는다. 미완료 세트나 유산소를 자동 완료/SKIPPED 처리하지 않는다.

응답의 정확한 필드:

```text
{userId,dataGeneration,sessionId,status:"FINISHED",writerEpoch,acceptedLocalRevision,version,currentVersion,deletedAt:Instant|null,
 snapshotSavedAt,lastWorkoutSyncedAt,endedAt,closedAt,duplicate,approvalResults:[ApprovalResult],
 completionAssessment:CompletionAssessment}
CompletionAssessment = {schemaVersion:2,ruleVersion:"task009-completion-v1",assessedAt,sessionVersion,
 overallWeightPlanComplete:Boolean|null,exercises:[ExerciseAssessment]}
ExerciseAssessment = {sessionExerciseId,eligible,reasonCodes:[String],comparisonContext:ComparisonContext|null,
 evaluatedPerformedSetIds:[UUID],evaluatedReps:[Count],repsSum:Counter,benchmarkEvidence:Benchmark|null,
 advice:"INCREASE"|"DECREASE"|"MAINTAIN"|"UNAVAILABLE",adviceReason:String}
ComparisonContext = {routineId,sourcePlacementId,standardExerciseId,plannedSetCount,minReps,maxReps,approvedWeightKg,unit:"KG"}
Benchmark = {sessionId,sessionVersion,endedAt,performedSetIds:[UUID],reps:[Count],repsSum:Counter,ruleVersion}
```

Counter는 기존과 같은 정규 문자열이다. 유산소만 있는 세션은 overallWeightPlanComplete=null, exercises=[]이며 가짜 웨이트 평가를 만들지 않는다.
APPLIED_PLAN은 기존 applied_plan_snapshot을 종료와 동시에 동결한다. V83부터 최초 평가·권고와 비교 근거는 선택한 세트의 UUID를 사용한다. 반복 수는 유효한 수행과 평가 리비전 이후의 첫 정정 이력에서 조합하고 합계는 응답에서 계산한다. Benchmark 검색 색인은 순위에 필요한 합계를 보관하며 관련 수행을 삭제하면 제거한다.
최초 평가의 sessionVersion 및 finish 응답 version은 최초 종료 version이다. 향후 허용 정정으로 현재 상세 version이 달라지더라도 최초 종료 결과를 바꾸지 않는다.
currentVersion은 현재 세션 version이다. approvalResults는 현재 승인 해결 결과를 반환한다. 최초 평가·endedAt·closedAt·종료 식별 hash/epoch/revision과 현재 승인 결과를 구분한다. 전체 논리 삭제 뒤에도 원래 FINISH 재확인은200이며 deletedAt을 함께 반환한다. 이는 저장·복원·평가 재실행이 아니고 삭제 기록을 다시 노출하는 근거가 아니다. 다른 종료 내용과 구 기기/epoch는 계속 거절한다.
START·snapshot·종료의 서버 저장 메타 시각은 PostgreSQL과 동일한 microsecond 정밀도로 기록하여 최초 응답과 재조회/중복 ACK를 일치시킨다. 클라이언트 실제 발생 시각은 기존 millisecond 입력 그대로 보존하며 서버 시각으로 보정하지 않는다. 만료 여부는 정밀도를 줄이기 전 서버 Clock으로 판정한다.

### 종료 중복·revision

- 높은 revision은 V13과 같이 검증·저장한다. 현재 revision과 동일하고 canonical snapshot hash가 같아도 최초 finish로 종료할 수 있다. 낮은 revision이나 같은 revision의 다른 snapshot은 기존409를 유지한다.
- START/takeover 직후 revision 0은 아직 확인된 snapshot hash가 없다. 최초 FINISH는 종료 선택이라는 새 로컬 확정 변경의 높은 revision을 사용한다. 재시도 때 revision을 새로 발급하지 않는다.
- FINISHED의 동일 `owner/generation/device/epoch/revision/canonical snapshot hash/endedAt`은200 duplicate=true다. 최초 평가·승인·수행·version·시각을 다시 저장하지 않는다.
- 위 중복 응답은 현재 서버의 멱등 처리 계약이다. 클라이언트는 종료 확정 뒤 보존 중이던 이전 FINISH 또는 스냅샷을 다시 보내지 않는다.
- 종료 식별에는 기존 snapshot hash·epoch·revision과 endedAt을 사용한다. 별도 finish 요청 ID·영구 영수증·추가 fingerprint 컬럼은 없다.
- 다른 내용·종료 시각·revision의 finish는409 FINISH_REQUEST_MISMATCH, 구 기기/epoch는409 EDITOR_OWNERSHIP_LOST다. 동일 종료 재확인은 24시간 이후에도 최초 결과를 반환한다.
- FINISHED 이후 일반 snapshot·takeover·ACTIVE 승인 해결은409 SESSION_NOT_ACTIVE다. 종료 후 승인 해결은 별도 온라인 API를 사용한다. 논리 삭제된 세션의 일반 쓰기는409 SESSION_DELETED다.
- AUTO_CLOSED에는 성공한 명시 finish가 없으므로409 SESSION_AUTO_CLOSED이며 허위 finish ACK를 만들지 않는다.

## 최초 공식 평가 — 확정 규칙

사용자가 2026-10-31 구현 중 A·B를 확정했다. 목표 반복 범위 밖의 양수 수행도 정상 문맥이면 후보로 허용한다(A). 승인 전 수행을 명시 삭제했더라도 이력과 당시 승인 문맥을 보존하면서 현재 유효 첫 N개로 판단하고, 그 삭제 이력만으로 영구 제외하지 않는다(B).

InitialPlan 대상 종목의 삭제되지 않은 완료 수행을 ordinal ASC→UUID ASC로 정렬해 처음 N개를 선택한다. 승인 검사는 선택 후에 한다. 임시/PENDING 수행을 건너뛰어 뒤의 정상 수행으로 바꾸지 않는다. N개 이후 수행은 모두 저장하지만 그 자체로 자격을 박탈하지 않는다.
전체 원계획 웨이트 완료 여부, 최종 목표 세트 수·반복 범위 일치, 수행 당시의 정상 승인 문맥과 실제 중량 일치를 검사한다. 중간 구조 변경 flag·루틴 이름·표시 정렬로 판단하지 않는다. 현재 루틴 승인값이나 나중의 재승인으로 최초 수행 문맥을 바꾸지 않는다.

제외 사유는 SESSION_COMBINATION_CHANGED, INCOMPLETE_INITIAL_WEIGHT_PLAN, INITIAL_EXERCISE_REMOVED, SET_COUNT_MISMATCH, COMPARISON_CONTEXT_MISMATCH, INSUFFICIENT_PERFORMED_SETS, TEMPORARY_WEIGHT, NO_APPROVED_CONTEXT, MIXED_WEIGHT다. 유산소 skip/미입력 자체를 웨이트 제외 사유로 사용하지 않는다.

과거 후보는 본인 현재 세대의 FINISHED 중 `candidate.endedAt <= current.startedAt`이고 비교 문맥이 같은 단일 세션이다. AUTO_CLOSED·현재 세션은 제외한다. 첫 N개 합계 DESC→실제 endedAt DESC→UUID ASC로 선택하며 여러 세션의 반복을 합성하지 않는다. V39의 workout_assessment_benchmarks에서 종료 시 봉인한 근거를 조회한다. 현재 수행을 수정해도 근거를 새로 계산하지 않는다.

이번 수행 권고는 후보 순위와 독립이다. 자격 미충족은 UNAVAILABLE/INELIGIBLE, 첫 N개 중 하나라도 하한 미달은 DECREASE/BELOW_MIN_REPS, 전부 상한 이상은 INCREASE/ALL_AT_OR_ABOVE_MAX_REPS, 나머지는 MAINTAIN/TARGET_NOT_EXCEEDED_BY_ALL_SETS다. 비교 대상이 없더라도 정상 수행 자체의 권고는 계산한다. 중량 변경 폭·1RM·최근 약한 수행과 최고 기준을 합친 새 공식은 만들지 않는다. 승인 중량/사건을 자동 변경하지 않는다.
이 산식은 2026-10-31 사용자가 확정한 초기 안내 정책이다. 결과는 사용자의 판단을 돕는 권고이며 승인 중량 변경은 별도의 명시적 승인을 통해서만 처리한다.

## 진행 중 종목별 잠정 평가

`GET /api/v1/workout-sessions/{id}/progress-assessment`는 로그인한 본인의 현재 세대 ACTIVE 세션에만 허용한다. query·GET 본문을 받지 않으며 응답은 no-store다. 다른 소유자/세대는 404, 종료된 세션은 409 SESSION_NOT_ACTIVE다.

응답은 `{userId,dataGeneration,sessionId,status:"ACTIVE",version,writerEpoch,localRevision,kind:"PROVISIONAL",reasonCodes,evaluation}`이다. Counter는 기존 십진 문자열 계약을 따른다. 일반 운동의 evaluation은 schemaVersion 2의 현행 공식 평가이며 sessionVersion은 외부 version과 일치한다. 디로딩은 reasonCodes=[DELOAD_SESSION], evaluation=null이다.

현재 서버에 저장된 수행으로 위의 첫 N개 선택·목표 일치·수행 당시 승인 문맥·실제 중량·반복 범위 규칙을 그대로 적용한다. **잠정 안내는 해당 종목 완료만 필요**하며 INCOMPLETE_INITIAL_WEIGHT_PLAN 사유를 적용하지 않는다. overallWeightPlanComplete는 실제 전체 원계획 상태를 그대로 반환한다. 미완료·오늘만 중량·PENDING·혼합 중량·변경 목표는 자격 제외이며 추가한 세션 전용 종목의 권고를 임의 생성하지 않는다.

읽기 전용 repeatable-read 트랜잭션으로 평가하며 과거 벤치마크 조회, 승인 변경, 세션 종료, 공식 평가 스냅샷 생성이나 동기화 기한 연장을 하지 않는다. FINISH의 공식 평가는 기존 전체 원계획 완료 요건과 최초 평가 보존 계약을 유지한다.

PWA는 CLEAN 및 localRevision=serverRevision인 사본에서만 요청한다. 응답의 사용자·세대·세션·writerEpoch·revision·version을 확인하고, 오래된 응답을 취소/배제한다. 세트 취소·목표·중량 변경 등 미전송 변경 동안 이전 권고를 숨긴다. 조회 실패는 수행 기록을 보존하며 명시적 재시도를 제공한다.

## 종료 화면의 중량 검토 권고 — 공식 평가와 분리

진행 잠정 평가와 종료 공식 평가의 INCREASE·MAINTAIN·DECREASE는 난이도 방향을 뜻한다. ASSISTANCE는 INCREASE에서 보조 중량을 5kg 낮추고 DECREASE에서 5kg 높인다. 감소 결과는 0kg까지 적용하며 현재와 같은 값 또는 1,000kg 초과는 변경 승인 후보에서 제외한다. FINISH의 검토 응답은 봉인된 kg와 표준 UUID에서 실시간 조회한 `loadSemanticsByExercise`를 함께 제공한다. 정정은 실제 수행과 그 통계를 갱신하며 봉인 평가·권고·승인 사건을 보존한다.

미완료 세트 감량 권고는 사용자가 확인하는 종료 검토에만 적용한다. FINISH는 최초 공식 평가와 종료 권고를 각각 봉인한다. 표시와 명시 승인은 [weight-review 계약](#종료-후-중량-검토와-명시-승인--v36)을 사용한다. 최초 공식 비교 자격과 이후 수행 정정은 별개다.

<a id="workout-benchmarks-api"></a>

`GET /api/v1/workout-sessions/{id}/benchmarks`는 유효한 ACTIVE의 본인·현재 세대에서 `{userId,dataGeneration,sessionId,version,writerEpoch,items}`를 반환한다. 각 항목은 `{sessionExerciseId,context,reasonCode,benchmark}`다. 현재 비교 문맥이 유효할 때 같은 조합으로 봉인한 비교 근거를 사용한다. 원래 조합의 변경·출처 없음·디로딩·후보 없음 등은 명시 사유이며 비교할 수 없는 근거는 null이다. [Benchmark 저장과 조회](../../src/main/java/com/overload/overload_server/workoutsession/WorkoutBenchmarks.java)

## 24시간 AUTO_CLOSED와 만료 경합

일반·내부 개발 계정은 `now >= lastWorkoutSyncedAt + Duration.ofHours(24)`를 세션 잠금 후 새로 읽은 서버 Clock으로 판정한다. 공개 계정의 2시간 절대 로그인 만료 기준은 아래 절을 따른다. 먼저 만료를 검사한 뒤 입력을 적용하므로 늦은 snapshot은 종료된 세션을 재개할 수 없다. GET·takeover·중복·높은 무변경 revision·승인 해결은 기한을 연장하지 않는다.

V14 추가 컬럼은 ended_at(사용자 실제 종료), closed_at(서버 종료 기록), completion_assessment_snapshot 세 개다. 상태별 제약:

| 상태 | ended_at | closed_at | completionAssessment |
|---|---|---|---|
| ACTIVE | null | null | null |
| FINISHED | 필수 | 필수 | 필수 |
| AUTO_CLOSED | null | 필수 | null |

AUTO_CLOSED는 현재 저장된 수행·유산소·PENDING·계획을 그대로 보존한다. 미전송 초안을 만들거나 운동 시간을 24시간으로 채우지 않는다. 종료 후 AppliedPlan·최초 평가·종료 시각·editor/epoch/revision/hash/동기화 메타는 DB trigger로 동결한다. InitialPlan trigger와 사용자 단독 ACTIVE UNIQUE도 유지한다.

snapshot/finish/takeover/승인 해결에서 만료 전환은 트랜잭션 결과로 반환해 **먼저 커밋한 뒤**409 SESSION_AUTO_CLOSED로 변환한다. 정상 만료에서 트랜잭션 내부 예외를 던져 종료를 롤백하지 않는다. 실제 DB 오류는 전체 롤백한다.
새 START는 기존 만료 ACTIVE를 닫고 flush하여 슬롯을 해제한 뒤 새 세션/registry를 같은 트랜잭션에 생성한다. 실패하면 함께 롤백한다. 동일 START 재조회는 기존 종료 상태를 반환하며 새 ACTIVE를 만들지 않는다.

예약 작업은 기존 Spring @Scheduled로 시작 시 실행하고 기본 fixed delay60초다. `overload.workout.expiry.enabled=false`로 비활성화할 수 있고 `overload.workout.expiry.delay-ms`로 간격을 지정한다. 계정별 고정 만료 기준은 설정으로 바꾸지 않는다.
후보는 잠그지 않고 최대1000개 조회하며 후보별 독립 트랜잭션에서 users FOR SHARE→session FOR UPDATE SKIP LOCKED 순으로 잠그고 재검사한다. 처리 실패는 경고를 기록하고 롤백하며 다음 실행에서 재시도한다. 기동 시 DB에서 만료 후보를 다시 읽으므로 별도 작업 영수증/메모리 만료 상태/분산 잠금은 없다.
요청과 작업이 경합하면 세션 잠금 아래 최신 상태·기한을 재확인한다. 기한 전에 잠금을 얻어 유효성을 확인한 저장/종료와 만료 후 전이를 구분한다. AUTO_CLOSED 이후의 오래된 업로드는 결과를 덮어쓰거나 재개하지 못한다.

### 공개 체험 계정의 운동 세션

공개 체험 계정의 일반·디로딩 ACTIVE는 현재 편집 로그인 기기의 최초 로그인 이후 2시간 경계에서 자동 종료된다. 유산소처럼 새 수행을 보내지 않는 측정 중에도 30분 비활동으로 종료하지 않는다. 어떤 요청도 2시간 경계를 연장하지 않는다. FINISH 최초 확정은 해당 로그인의 활동 시각을 종료 확정 시각으로 갱신해 요약 조회를 보호한다. 중복 FINISH는 갱신하지 않는다. 만료 발견 요청 및 기존 예약 작업은 해당 편집 기기의 서버 확정 수행만 보존하여 AUTO_CLOSED로 변경한다. 로그인 행이 사라진 편집 기기는 예약 작업에서 정리한다. 일반 계정의 `lastWorkoutSyncedAt` 기준은 유지한다. 역사적 기준 이력의 내부 재생은 운동 저장 시각 기준 30분을 쓴다. 공개 계정의 시작, 저장, 종료, 진행 중 승인 해결에 쓰는 `editorDeviceId`는 인증된 로그인 세션의 서버 발급 기기 ID와 일치해야 한다. 별도 브라우저 세션에서 발급된 ID로는 다른 기기의 운동을 수정하거나 끝낼 수 없다. 인계는 403 `ACCESS_DENIED`, 다른 기기의 유효한 진행 세션이 있을 때 신규 START는 409 `ACTIVE_SESSION_EXISTS`다. 일반·내부 계정은 기존 24시간과 기기 인계를 사용한다. [공개 체험 운영](../engineering/local-postgresql.md#phase-1-09-c-공개-체험-계정)

공개 계정의 디로딩 START·snapshot·FINISH·abandon도 서버가 발급한 현재 로그인 기기와 요청 기기를 대조한다. 다른 로그인 세션이 요청 기기 ID를 입력하더라도 `EDITOR_OWNERSHIP_LOST`로 거절한다. abandon은 디로딩 무수행 세션에만 적용되며 기존 편집권·버전·실제 수행 표식 검증을 거친다. [공통 무수행 정리](#무수행-세션-정리)

<a id="종료-후-정정삭제복구--v15"></a>

## 종료 후 정정·삭제

FINISHED와 AUTO_CLOSED에만 허용한다. 로그인·CSRF·principal 소유권·현재 dataGeneration과 expectedVersion을 검증한다. ACTIVE writerEpoch/localRevision 계약을 사용하거나 해당 필드를 받지 않는다. 모든 Counter·Decimal·UUID·실제 발생 시각의 형식과 수치 범위는 V13과 동일하다. 추가/중복/누락 필드와 중복 대상 UUID는400 INVALID_REQUEST다. 모든 경로는 query를 받지 않는다.

### 선택 수행 정정·삭제

PATCH records의 정확한 필드:

```json
{
  "dataGeneration":"0","expectedVersion":"7",
  "setCorrections":[{"id":"11111111-1111-4111-8111-111111111111","weightKg":"62.5","reps":8}],
  "cardioCorrections":[],"deletedPerformedSetIds":[],"deletedCardioResultIds":[]
}
```

`cardioCorrections`는 `id`와 함께 `activeMs,corrected,distanceKm,averageBpm,measurement` 중 하나 이상을 명시한다. 생략과 명시적 null은 [유산소 실측 정정](cardio-actual-measurements.md#사후-정정생략-필드의-보호)을 적용한다. 타이머 원본은 입력받지 않는다. COMPLETED 수치만 정정하며 corrected=false이면 Snapshot과 같은 정수 초 반올림 계약을 적용한다. 유산소 kind에 따른 거리 허용과 기존 범위도 검사한다.
배열 네 개는 필수이며 적어도 한 대상을 지정한다. 같은 종류의 UUID를 정정/삭제 양쪽에 넣지 않는다. 누락된 수행은 변경하지 않는다. UUID·종목·ordinal·실제 완료 시각·원래 weightContext·최초 승인 상태/중량과 유산소 status/시작·완료 시각/timerMs는 변경하지 않는다.
정정은 before/after 이력을 저장한다. 논리 삭제는 삭제 확인에 필요한 ID·시각·변경 버전을 보존하고 해당 수행의 전후 값과 정정 행을 파기한다. 영향을 받은 완료 평가·권고, 다른 운동의 Benchmark 참조 및 종료 타임라인 집계를 무효화한다. 같은 값 정정이나 이미 삭제된 ID의 삭제 확인은 expectedVersion이 현재일 때 changed=false이며 이력·version을 추가하지 않는다. tombstone의 값 정정은422 RECORD_DELETED다.

복수 웨이트·유산소 정정과 양쪽의 삭제 배열은 한 요청에 함께 전달할 수 있다. `WorkoutRecordService.edit`는 동일 세션 락과 버전에서 전체를 처리하며, 검증 실패 시 변경과 감사 행을 모두 롤백한다. 실제 변경 전후 행은 같은 새 `changeContext.sessionVersion`을 사용하고, 세션 버전은 한 번 증가한다. FRONT는 이 버전을 근거로 일괄 변경을 한 이력으로 표시한다.

### 누락 완료 수행 복구

**폐기된 HTTP 경로.** 과거 명시 복구 API `POST /api/v1/workout-sessions/{id}/recoveries`와 그 클라이언트 쓰기는 제거됐다. 과거 확정 수행·감사·공식 평가 근거는 보존한다. 현행 오프라인 복귀는 아직 유효한 ACTIVE와 편집권을 검증한 뒤 고정 요청을 이어 보내거나, 종료가 확인된 경우 기존 종료 결과를 읽는다. 동일 FINISH 재시도는 멱등 확인으로 남는다. [FINISH](#finish--최종-snapshot과-최초-종료-평가)

### 세션 전체 논리 삭제

DELETE body는 정확히 `{dataGeneration,expectedVersion}`이다. 세션과 하위 수행의 재사용을 차단할 식별자와 기존 START·FINISH 확인에 필요한 메타데이터를 보존한다. 수행값과 세션의 계획 상세·권고·비교 근거·타임라인을 제거하고, 실제 승인 사건은 운동 연결을 끊어 루틴 승인 이력에 보존한다. 사용자가 확정한 루틴과 현재 승인 중량을 수정하지 않는다. SESSION/DELETED 사건은 삭제 사실과 버전만 전달한다. 일반 쓰기는 SESSION_DELETED이며 원래 FINISH 확인은 재실행 없이 삭제 상태를 반환한다.

정정·전체 삭제의 성공 응답:

```text
{userId,dataGeneration,sessionId,status,version,changed,changeEventIds:[UUID],
 deletedAt:Instant|null,achievement}
```

### 종료 후 PENDING 해결

POST closed-approval-resolutions body는 `{dataGeneration,expectedVersion,sessionExerciseId,pendingRequestIds,decision,occurredAt,newApprovalRequest,expectedApprovalEventId}`다. newApprovalRequest의 키와 KEEP_CURRENT/REAPPROVE 의미는 ACTIVE 해결과 동일하다. 해당 종목의 현재 PENDING 전체를 명시해야 하며 재승인은 현재 루틴 version/승인값·활성 출처를 검증한 새 UUID/시각/순번이다.
성공 응답은 `{userId,dataGeneration,sessionId,status,version,changed,approvalResults}`다. 기존 요청의 NOT_APPLIED/해결 시각/새 참조는 보존한다. 종료 후 생성된 요청은 created_after_closure=true로 구분하여 과거 수행 승인 문맥으로 소급하지 않는다. 기존 수행 문맥과 최초 평가는 변경하지 않는다. 값이 같은 명시 재승인도 요청 사실은 보존하며 실제 중량 변화가 있을 때만 기존 V11 방식의 승인 사건과 루틴 version 변경을 만든다.

<a id="현재-평가변경-이력-조회"></a>

### 기록 변경 이력 조회

`GET /api/v1/workout-sessions/{id}/record-change-events`는 `{userId,dataGeneration,sessionId,version,events}`를 반환한다. 각 사건은 `id,recordKind,recordId,changeKind,before,after,changeContext,recordedAt`을 담는다. 이력은 시각과 ID 순이며 계정 전체 변경 feed가 아니다. 정정·삭제는 같은 세션 버전의 감사로 연결한다. 과거에 저장된 RECOVERED와 당시 `changeContext`는 그대로 조회하며 새 복구 경로는 없다.

현재 달성은 세션 상세의 `achievement`·`achievementDetails`와 정정 응답의 `achievement`로 읽는다. 최초 완료 평가·권고와 승인 사실은 detail·weight-review에서 보존한 값을 사용한다. 정정 뒤 새 공식 중량 평가를 별도 조회하는 경로는 폐기됐다.

### 동시성·롤백·응답 유실

실제 변경 트랜잭션당 세션 version/updatedAt만 한 번 갱신한다. InitialPlan·봉인 AppliedPlan·최초 평가·종료 시각·writerEpoch·localRevision·hash·lastSnapshotSavedAt·lastWorkoutSyncedAt은 변경하지 않는다. stale expectedVersion은 무변경/동일 재요청에도409 SESSION_VERSION_CONFLICT다. ACK 유실 시 상세·이력·승인 해결 사실을 재조회하고 사용자 확인 없이 새 version을 붙여 재적용하지 않는다. 새 영구 요청 영수증은 없다.
종료 후 정정·삭제는 사용자 행을 쓰기 잠근 뒤 세션을 잠근다. 재승인은 사용자 → 루틴 → 세션 순서를 사용한다. 동일 workoutTransactionManager에서 수행·이력·평가·버전·일별 및 주별 파생 판정을 함께 정리한다. 독립 원장은 같은 삭제 UUID 범위를 기록하고 복원에서 동일한 파기를 적용한다.
추가 오류는409 SESSION_NOT_CLOSED/SESSION_DELETED/SESSION_VERSION_CONFLICT/RECORD_SLOT_CONFLICT이다. 기존404 RECORD_NOT_FOUND·409 SOURCE_NOT_APPROVABLE/RESOLUTION_CONFLICT·422 RECORD_DELETED/CLOCK_CONTEXT_INVALID 및 인증·CSRF·소유권·세대·503 경계를 유지한다.

V33 유산소 Plan은 기존 optional activityId와 새 optional standardExerciseId를 최초·적용 계획에 전달한다. 신규 세션 종목은 Plan과 registry의 표준 UUID가 같고 신규 선택 조건을 만족해야 한다. 기존 종목은 서버에 저장된 종목 UUID와 당시 기록 설정·종류·이름으로 확인한다. 이미 저장된 루틴에서 START하는 경우도 최신 카탈로그 이름이나 활성 여부를 다시 요구하지 않는다. 연결 없는 과거 계획은 원래 JSON을 보존한다. 기존 schemaVersion=2, 고정 요청 본문·hash·ACK·writerEpoch 및 완료 수행의 불변 계약을 유지한다.

## G2~G3: START 일정 출처·일별 파생 판정

V24의 nullable schedule_version_at_start는 신규 START에서만 설정한다. 당시 시각의 구/신 버전 경계와 저장된 workoutDate의 요일로 예정 여부를 확인하며, 첫 예정 START의 세션 참조를 날짜별로 고정한다. 기존 null·InitialPlan/요청 JSON/날짜/시간대/hash는 backfill하지 않는다. 미수행이 먼저 확정된 날짜에 늦은 START가 와도 최초 미수행 근거를 교체하지 않는다.

원본 세션 상태/삭제 및 실제 수행의 변경에 대한 전용 DB trigger가 동일 workoutTransactionManager 트랜잭션에서 날짜를 dirty로 만든다. 동일 FINISH/snapshot ACK·GET·단순 높은 revision no-op은 일별 재검사나 원본 시각을 늘리지 않는다. 기존 24시간 만료와 종료 후 정정·삭제도 같은 방식으로 재검사한다. 과거 복구가 확정한 유효한 수행 기록도 재검사 원본에 포함한다. 자동 검사는 [일정·일별 계약](weekly-schedule.md)을 따르며 디로딩 소속 사실과 보호 날짜는 일반 G3 판정에서 제외한다.

### 현행 정책과 적용 범위

디로딩은 [v1.8](../../../overload-pwa/docs/product/Overload_Deloading_Design_Specification_v1.8.md) 기준이며 G4 분석, G5-1 기간 시작, G5-2 운동 세션과 G5-3 종료·재개가 구현되었다. 일반 계획 ST-17~23과 디로딩 후보는 분리하며 G3는 분석OFF여도 유지한다. 기존 격리 검토DB는 이전 확인 기준 V24이며, 이번에는 중지 상태를 유지하고 개인/운영DB를 조회하거나 변경하지 않았다.

### 다중 프리셋 자동 순환 연동

자동 전환은 START와 같은 사용자 행 잠금을 사용하고 ACTIVE 세션이 있으면 보류한다. 정상 FINISH 또는 마지막 실제 운동 동기화 기준 24시간 AUTO_CLOSED 이후의 tick에서 현재 로컬 주차를 계산한다. 최초 START·InitialPlan·일정 출처는 유지한다. 전환 전 실제 START와 유효한 ACTIVE 권한으로 확정된 동기화는 원래 세션의 근거로 처리한다. AUTO_CLOSED 뒤 기록은 위 만료·정정·논리 삭제 계약을 사용한다. 새 오프라인 START를 추가하지 않는다. [자동 순환 적용과 세션 보호](weekly-schedule.md#자동-순환-적용과-세션-보호)

## G5-1 ACTIVE 기간 보호

[디로딩 기간 계약](deload-periods.md)의 ACTIVE 기간과 직접 완료 당일 수동 복귀 전에는 새 일반 START를 `409 DELOAD_ACTIVE_PERIOD`로 차단한다. 당일 수동 복귀 성공 후에는 완료 시각 이후의 일반 START와 기록 쓰기를 허용한다. 다음 고정 로컬 날짜에는 기존 일반 권한을 사용한다. 당일의 일반 미수행·평가 제외는 유지한다. 무수행 취소는 즉시 일반 쓰기를 재개한다. 읽기와 이미 확정된 요청의 무변경 ACK는 유지한다. 기간 전이와 일반 쓰기는 기존 사용자 잠금으로 직렬화한다. 디로딩 소속 세션은 아래의 공통 운동 경로를 사용한다.

## G5-2 디로딩 세션

`POST /api/v1/workout-sessions/deload`는 기존 START의 인증·CSRF·세대·단일 ACTIVE·owner 잠금·ID 재시도를 공유한다. 요청에는 일반 `routineId` 대신 `planId`와 `expectedPlanVersion`이 필요하다. 기간과 세션 유형은 서버가 날짜별 배정 스냅샷으로 결정한다. V71의 디로딩 루틴 ID는 일정 관리에서만 사용하며, 기존 START의 `planId`·`expectedPlanVersion`은 날짜별 배정의 식별자와 버전이다. `periodId`, `userId`, `initialPlan`, 승인 중량을 입력받지 않는다.

```json
{"id":"00000000-0000-0000-0000-000000000001","dataGeneration":"0","planId":"00000000-0000-0000-0000-000000000002","expectedPlanVersion":"0","editorDeviceId":"00000000-0000-0000-0000-000000000003","startedAt":"2026-11-08T03:00:00Z","workoutDate":"2026-11-08","startedTimeZone":"Asia/Seoul"}
```

성공201, 동일 START 재전송200이다. 서버가 현재 사용자·세대의 ACTIVE 기간, 살아 있는 미수행 계획, 계획 버전, 저장된 기간 시간대, 서버의 오늘/예정일/최대 10일을 대조한다. 다른 기간·계정·세대·오래된 계획을 사용할 수 없다. 시작 이후 해당 계획은 편집·이동·삭제를 차단한다. 이미 생성된 START의 재시도는 처음 봉인한 출처를 확인하며 새 계획 또는 변경된 버전으로 시작하지 않는다.

V28에서 일반 세션의 `source_routine_id`는 기존 owner/generation 루틴 FK와 필수 조건을 유지한다. 디로딩만 이 필드와 일반 일정 version이 NULL이며 V27의 `deload_period_id`/`deload_plan_id` 소속 FK를 사용한다. 상세 및 ACTIVE 상세 객체에는 디로딩 소속의 두 ID를 반환하며 일반 상세 객체에서는 생략한다. 종료 목록의 요약은 디로딩에 `routineId=null`을 반환한다. 두 ID와 봉인 출처가 필요한 경우 상세를 조회한다.

디로딩 `InitialPlan`은 schemaVersion2, `routineId=null`, `routineName`=임시 이름, `routineVersion`=계획 version이다. `deloadOrigin`에 기간/계획/버전·날짜·시간대·현재 목표와 최초 편성 출처를 봉인한다. 압축형의 각 최초 항목은 해당 원본 루틴/배치/버전을 유지한다. 사용자 편집으로 추가한 항목은 현재 계획에만 있고 원본에서 가져온 것으로 꾸미지 않는다. 세션은 디로딩 루틴 정의와 독립된 날짜별 스냅샷을 봉인한다. 이후 정의를 편집·삭제해도 기존 일반 InitialPlan JSON, 디로딩 세션과 고정 요청 hash 형식은 보존한다. PHASE 2-04-A의 PWA는 상세·ACTIVE의 봉인 출처와 소속을 검증해 두 세션을 공통 저장·복원 경로에서 처리한다.

### 공통 진행, 평가와 이력

기존 snapshot·FINISH·takeover·AUTO_CLOSED·record 정정·논리 삭제를 그대로 사용한다. 이전 명시 복구 경로는 공통 폐기 대상이다. 디로딩 세트 문맥은 `TODAY_ONLY`만 사용하며 `approvalRequests`는 빈 배열이다. 일반 승인 문맥 및 승인 해결 시도는409 DELOAD_APPROVAL_FORBIDDEN이다. 편집 기기/epoch/revision·고정 요청 재전송·원본 장비/완료시각·종료 뒤 version 경계를 유지한다.

부분 수행도 FINISH 가능하다. 최초 평가 ruleVersion=`deload-record-only-v1`, `overallWeightPlanComplete=null`, 종목 advice=`UNAVAILABLE`, `DELOAD_SESSION` 사유다. 사후 평가 역시 일반 평가에서 제외한다. 실제 세트/유산소·근육 통계·전체 이력은 유지하며 일반 승인/성장 사건·일반 비교 후보·G3/G4 일반 계획에는 넣지 않는다.

`GET /api/v1/workout-sessions/deload/{period}`는 해당 사용자·현재 세대의 기간 소속 세션 상세만 반환한다. 무수행 명시 정리 세션은 전체 종료 목록과 이 조회에서 제외한다. 논리 삭제된 실제 기록은 기존대로 deletedAt을 표시하며 유효 실제 운동량에는 합산하지 않는다. 타 사용자/누락 기간은404 SESSION_NOT_FOUND다. GET은 query/body 없이 읽기 전용이다.

### 무수행 세션 정리

`POST /api/v1/workout-sessions/{id}/abandon`은 기간을 취소하지 않는다. 현재 편집 기기의 `dataGeneration`, `expectedVersion`, `editorDeviceId`, `writerEpoch`, `localRevision`, `confirm:true`가 일치하는 디로딩 세션에만 적용한다. 서버에 한 번이라도 실제 수행이 저장됐다면 논리삭제 이후에도409 DELOAD_ACTIVITY_RECORDED다. 성공 시 무수행 세션을 이력에서 제외하고 계획 잠금을 풀지만 봉인 출처를 지우지 않는다. 아직 ACTIVE면 AUTO_CLOSED로 정리하고 이미 종료됐다면 기존 FINISH/AUTO_CLOSED 사실은 유지한다. 동일 요청 재시도는 버전이나 시각을 다시 바꾸지 않는다.

클라이언트는 이 API 전 자신이 아는 미동기화 수행·고정 요청을 확인하고 정리 ACK가 오기 전 로컬 원본을 제거하지 않아야 한다. 서버는 아직 전송되지 않은 타 기기 사실을 추정하지 않는다. 동시 snapshot과 정리는 기존 owner 잠금/버전으로 직렬화한다. 유휴 만료는 일반 24시간·공개 로그인 절대 2시간의 공통 AUTO_CLOSED 정책이며 기간 종료는 별도 상태 전이다. 기간 자동 완료는 ACTIVE 세션이 있으면 기다린다. 기존 FINISH ACK의 서버 멱등 계약은 기간 종료 후에도 적용된다. 종료 확인 뒤 로컬 상태를 폐기한다.

FINISHED/AUTO_CLOSED가 확정된 무수행 세션은 [기간 취소 트랜잭션](deload-periods.md#완료취소자동-종료--g5-3)에서도 같은 정리 표식으로 제외할 수 있다. 명시적 기간 취소 요청, 해당 기간·세대의 소속, ACTIVE 부재와 최초 수행 표식을 확인한다. 기존 봉인 FINISH 재요청은 같은 ACK를 확인할 수 있다. 진행 중 세션의 정리는 현재 편집 로그인에서 처리하며, 일반·공개 계정 모두 동일한 기간 취소 절차를 사용한다.

실제 수행 표식 `had_deload_activity`는 유효 웨이트 세트 또는 양의 COMPLETED 유산소와 같은 트랜잭션에서 한 번 설정한다. V83에서 실제 최초 활동 시각을 파기하고 수행 여부만 일정 보호에 사용한다. START·SKIPPED·무수행 종료는 표식을 설정하지 않는다. 기록 저장이 롤백되면 표식도 롤백된다. 최초 수행 이후에는 정정·삭제·종료에 관계없이 기간의 일정 보호에 사용한다.

### 진행 중 운동 취소

`POST /api/v1/workout-sessions/{id}/abandon`은 일반 운동의 [운동 취소](../../../overload-pwa/docs/product/Overload_UI_Decision_Log_v0.9.md#workout-cancel)에도 사용한다. 요청 필드와 편집 기기·epoch·revision·version 확인은 위 디로딩 정리와 같다. 공개 체험 계정도 현재 로그인 기기에서 사용할 수 있다.

- ACTIVE 일반 세션을 한 트랜잭션에서 같은 시각의 `closedAt`·`deletedAt`을 가진 AUTO_CLOSED로 바꾸고 version을 1 올린다. 두 시각이 같은 AUTO_CLOSED가 취소의 표식이다. 기존 삭제 트리거가 계획과 수행값을 파기하며 `abandonedAt`은 설정하지 않는다.
- 취소한 세션은 ACTIVE·종료 목록·통계와 그날의 최초 시작 근거에서 제외한다. 이미 루틴에 반영한 승인 중량은 기록 삭제와 같이 유지한다.
- 같은 요청의 재시도는 최초 결과를 그대로 반환한다. 이미 종료된 세션은 409 SESSION_NOT_ACTIVE 또는 SESSION_AUTO_CLOSED, 삭제된 세션은 409 SESSION_DELETED다. 취소 뒤의 snapshot·FINISH도 409 SESSION_DELETED다.
- 디로딩 세션은 수행 기록이 있으면 기존대로 409 DELOAD_ACTIVITY_RECORDED다.

## 일반 운동 PWA 소비 확인 — 2026-11-13

당시의 일반 운동 평가·정정과 화면 연결 근거를 보존한다. 현재는 detail과 봉인 weight-review·변경 이력을 사용한다. 조합별 메모는 [독립 메모 API](workout-online-write.md#getput-apiv1exercise-combination-memosexerciseid)와 로컬 저장이 담당한다. [Frontend 현행 구현](../../../overload-pwa/docs/engineering/frontend.md#87-v09-적용-범위와-구현-상태)
