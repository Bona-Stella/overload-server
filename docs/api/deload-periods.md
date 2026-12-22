# 디로딩 기간·임시 계획 API — G5

> **2026-11-13 정책 정합성 확인:** G5 임시 계획은 원본 정규 루틴 배치의 공식 승인 중량을 기준으로 편성한다. [조합 선택 시 최근 실제 중량 조회](routine-management.md#후속-조회메모-api-설계-범위)는 G5 기준값을 대체하지 않는다. 디로딩 수행은 일반 승인 중량을 변경하거나 일반 공식 증감 평가·성장 사건을 만들지 않는다. 대체 수행의 일반 유효 운동일 인정은 [DL-08/G4 후속 연결](deload-analysis.md)의 범위이며 이 문서의 기간·편성 계산식은 유지한다.

G4/G5 도입 계약과 2026-12-08 PHASE 2-03의 [제품 v1.8](../../../overload-pwa/docs/product/Overload_Deloading_Design_Specification_v1.8.md) 보완을 반영한다. 디로딩 운동은 [공통 세션 계약](workout-sessions.md#g5-2-디로딩-세션)을 사용한다. 현행 PWA는 기간·루틴·편성·복귀를 [디로딩 API 클라이언트](../../../overload-pwa/src/features/deload/api.ts)에서 호출한다.

## 인증·읽기·쓰기

모든 API는 principal의 사용자와 현재 dataGeneration만 처리한다. GET은 read-only REPEATABLE_READ이며 본문을 허용하지 않으며 쿼리는 이력의 `offset`과 옵션의 `presetId`만 지원한다. POST·PUT·DELETE는 application/json·세션 쿠키·X-CSRF-TOKEN이 필요하고 query를 허용하지 않는다. 미지원/누락 필드·중복 JSON 키·비정규 Counter·조작된 userId/epoch/승인 중량/시작 시각은 거절한다. 성공200, 성공/오류 모두 no-store, 오류는 code-only다.

| Method/경로 | 결과 |
|---|---|
| GET /api/v1/deload-periods/eligibility | userId/dataGeneration, eligibility, activePeriod |
| GET /api/v1/deload-periods/options?presetId={UUID} | 선택 원본의 ID·버전 및 method/split/suggestedDates/available/issues. 생략 시 현재 활성 프리셋 사용 |
| POST /api/v1/deload-periods/preview | 자격·불변 출처·선택 날짜·편성 결과·previewToken |
| POST /api/v1/deload-periods | 자격/출처 재검증 후 ACTIVE 기간과 최초 임시 계획 원자 생성 |
| GET /api/v1/deload-periods/current | userId/dataGeneration/period. ACTIVE를 우선 반환하고 활성 기간이 없으면 고정 시간대 기준 완료 당일의 COMPLETED를 반환한다. 그 밖에는 period=null이다. |
| GET /api/v1/deload-periods/{period} | 현재 세대의 기간 상세. 다른 사용자·세대의 기간이나 없는 ID는 404. |
| GET /api/v1/deload-periods/history?offset=0 | 종료 이력 요약 최대 50개를 closedAt과 ID 내림차순으로 반환한다. 응답에 userId, dataGeneration, periods, nextOffset이 있다. |
| POST /api/v1/deload-periods/{period}/complete | 직접 완료 또는 마감 경과 시 자동 완료와 같은 경계로 종료. |
| POST /api/v1/deload-periods/{period}/cancel | 실제 수행 없는 기간을 취소. |
| PUT /api/v1/deload-periods/{period}/return-to-general | `{dataGeneration}`. 직접 완료한 당일의 같은 세대에 서버 복귀를 저장한다. 같은 날 재요청은 변경 없이 같은 응답을 반환한다. |

분석 설정이나 시간대 부재를 성공한 기본값으로 채우지 않는다. 시간대 미확정이면 자격 조회에 AWAITING_TIME_ZONE을 반환하며 옵션/미리보기/시작은 거절한다. 분석 OFF와 누적0은 자격 차단 이유가 아니다.

## 자격

eligibility는 eligible/timeZone/today/recentActual/afterPreviousCompletion/todayClear/activeSessionClear/reasons/revision을 제공한다. activePeriod는 네 조건과 별도 상태 제약이다.

1. today-7~today-1의 저장된 workout_date에 실제 일반 수행 존재.
2. 최근 COMPLETED 디로딩이 있으면 그 closed_at 이후 새 실제 일반 수행 존재. 완료와 같은 날짜라도 실제 수행 시각이 완료 후라면 인정하며, 시작하려는 오늘의 실제 수행은 3번에서 차단한다.
3. 오늘의 실제 일반 수행 없음.
4. ACTIVE 일반 세션 없음. 수행 없는 ACTIVE도 차단한다.

서버가 예약 developer·demo UUID로 판정한 TEST에는 1~3과 완료 당일 재시작 제한을 적용하지 않는다. `recentActual`, `afterPreviousCompletion`, `todayClear`는 실제 증거를 반환하며 `eligible`과 `reasons`가 예외를 반영한다. 자격 조회·미리보기·시작 재검증에 같은 판정을 사용한다. 자율 구성과 완전 휴식은 배정일 없이 시작할 수 있다. 날짜가 포함된 계획의 입력·기간 검증, 고정 시간대, 진행 운동·활성 기간 중복 차단, 요청·버전·계정·세대 보호는 공통으로 적용한다. 8주 추천은 [분석 API](deload-analysis.md)에서 다룬다.

실제 수행은 미삭제 세션의 미삭제 WEIGHT performed_set 또는 미삭제 COMPLETED cardio_result의 active_ms>0이다. START만 있음·무수행 종료·SKIPPED·논리 삭제·명시적 디로딩 소속은 인정하지 않는다. 유산소 목표 완료율과 실제 활동 존재는 별개다. 현재 분석 시간대의 오늘과 저장된 운동 날짜를 사용하며 168시간으로 환산하지 않는다.

reasons: RECENT_GENERAL_ACTIVITY_REQUIRED / POST_COMPLETION_ACTIVITY_REQUIRED / TODAY_GENERAL_ACTIVITY / ACTIVE_GENERAL_SESSION / AWAITING_TIME_ZONE / DELOAD_COMPLETED_TODAY. revision은 자격 증거의 서버 해시이며 클라이언트가 직접 지정하지 않는다.

FREE와 PLUS에서 기간의 고정 시간대 기준 완료 당일에는 자격 조회와 미리보기가 `DELOAD_COMPLETED_TODAY`와 `eligible=false`를 반환한다. 같은 날 일반 모드로 수동 복귀해도 새 디로딩 시작은 `409 DELOAD_COMPLETED_TODAY`를 반환하며, 일반 운동의 START 허용 여부는 복귀 계약을 따른다.

## 미리보기와 시작

```json
{"dataGeneration":"0","presetId":"11111111-1111-4111-8111-111111111111","method":"THREE","split":"EQUAL","dates":[]}
```

method: KEEP/THREE/TWO/FREE/REST, split: ORIGINAL/PPL/FRONT_BACK/UPPER_LOWER/EQUAL/FREE/REST. dates=[]면 편성 방식에서 추천 날짜를 사용한다. KEEP은 원본 요일을 시작일부터 첫7일에 대응시키며 THREE는 +0/+2/+4, TWO는 +0/+3이다. 사용자 날짜는 해당 방식의 슬롯 개수와 일치해야 하고, 서로 달라야 하며 시작일~+6 안에 있어야 한다. 배열 순서가 각 분할의 날짜 대응이다. FREE/FREE와 REST/REST는 빈 날짜 배열만 받는다.

`TWO/UPPER_LOWER`는 기존 주 2일 자격을 적용한다. 원본 루틴 종목의 표준 PPL 분류를 Push·Pull → `UPPER`, Legs → `LOWER`로 묶고 이 순서로 두 날짜에 대응시킨다. 양쪽 후보가 있으면 Push 또는 Pull 중 하나만 있어도 가능하다. 한쪽이 비면 옵션과 미리보기에서 기존 `SPLIT_UNAVAILABLE` 사유를 제공한다. 미지정 배치, PRIMARY와 중복 제어, 정렬·상한·감량·유산소는 주 2일 편성 경로를 사용한다. V86은 기존 두 방식·분할 제약에 이 조합을 추가한다. 현재 기간과 이력이 이 값을 반환할 수 있으므로 이를 읽는 클라이언트가 필요하다.

[DL-23](../../../overload-pwa/docs/product/Overload_Deloading_Design_Specification_v1.8.md#4-선택-가능한-디로딩-방식)에 따라 주간 운동일 4일 이상은 KEEP/THREE/TWO, 3일은 KEEP/TWO, 1~2일은 KEEP 편성을 제공한다. 7일 KEEP은 일곱 요일의 원본 배치를 최초 7일에 대응시키고, 2일형과 3일형은 기존 분할·평균·상한 규칙을 사용한다. FREE와 REST는 주간 운동일 수와 관계없이 선택할 수 있다.

시작과 방식 재선택의 옵션 목록은 FREE와 REST를 공통 제공한다.

preview 응답에는 source(프리셋 ID·내용 버전·배정 요일·루틴 Detail·승인 중량·표준 운동 PRIMARY/jointType), choice(정규화 날짜), generated(plans/issues), previewToken이 있다. plans의 weights/cardio는 original과 감량 target을 함께 담는다. 자격이 없어도 미리보기는 가능하며 시작 가능 여부를 성공한 것처럼 표시하지 않는다. issues가 있으면 해당 선택은 시작 불가다. options.available은 편성 가능 여부이며 네 자격/ACTIVE 기간 부재와는 별개다. 빈 운동일은 임시 계획으로 만들지 않으므로 선택 슬롯 수보다 실제 생성 계획이 적을 수 있고, 부족분을 새 운동으로 채우지 않는다.

```json
{"dataGeneration":"0","requestId":"00000000-0000-0000-0000-000000000001","presetId":"11111111-1111-4111-8111-111111111111","previewToken":"0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef","method":"THREE","split":"EQUAL","dates":["2026-11-08","2026-11-10","2026-11-12"]}
```

옵션·미리보기·시작의 `presetId`는 선택 필드이며 생략하면 현재 활성 프리셋을 읽는다. 토큰은 형식 버전 4, 원본·자격 revision·오늘·정규화 선택 및 자동 편성의 유효 감량 비율 세 개를 SHA-256으로 결합한다. 권장 유효 주수와 수치 저장 버전은 감량 증거에서 제외한다. 자격·원본·기간 또는 감량 결과의 근거가 다르면 `DELOAD_PREVIEW_STALE`로 다시 확인한다. 형식 버전 3 이전의 토큰도 새 시작에서 이 오류를 받는다. 이미 성공한 요청 ID와 동일 본문은 기존 기간을 반환한다. 명시 선택한 원본의 표시 순번이나 포함 여부만 바뀌면 토큰은 유지된다. 원래 미리보기 요청과 같은 dates 표현 또는 정규화된 dates를 첫 시작에 쓸 수 있고, 멱등 재시도에는 첫 시작의 정확한 요청 표현을 유지한다.

시작은 사용자 FOR UPDATE로 일반 START·일정/원본 쓰기와 직렬화한다. 배정 원본/표준 분류는 공유 잠금으로 검증한다. requestId는 사용자/세대 내 유일하고 같은 ID+같은 요청은 기존 기간을 반환하며 새 기간을 만들지 않는다. G5-2 계획 변경이 적용된 뒤라면 같은 기간의 현재 표현을 반환한다. 다른 요청 내용의 재사용은 충돌이다. ACTIVE 유일 인덱스가 최종 중복을 차단한다. 자격·출처를 재확인한 뒤 기간과 모든 자식 계획을 한 트랜잭션에서 저장하며 일부 생성 실패는 전체 rollback한다.

period에는 id/userId/dataGeneration/version/status/startedAt/startDate/timeZone/recommendedEndDate/maximumEndDate/method/split/sourceHash/source/plans가 있다. version은 십진 문자열이며 최초0이다. 권장 종료일=start+6, 최대 종료일=start+9다. 자동 종료는 아래 G5-3 전이를 따른다. 원본 routine/assignments/승인 중량을 수정하지 않으며, 원본 JSON·소속·요청·시작 경계는 DB UPDATE trigger로 보존한다.

## 자동 편성 경계

WORK 09의 [계정별 수치 계약](deload-analysis.md#put-apiv1deload-analysispolicy)을 적용한다. 옵션, 최초 미리보기·시작, 방식 재선택, 일반 루틴 불러오기는 같은 엔진을 사용한다. 최초 시작과 방식 변경은 소유자 잠금 아래 감량 증거를 다시 읽는다. 재선택은 기간 버전과 생성 결과를 토큰에 계속 포함한다. 불러오기 일괄 작업은 소유자 잠금 아래 세 비율을 한 번 조회한다. 기존 저장 배정, 보관 루틴, 직접 생성·편집 및 실제 운동의 최초 계획은 새로운 감량 대상에서 제외한다.

압축형은 현재 선정된 전체 PRIMARY UUID 집합에 대해 중복 없음, 부분 중복, 완전 중복 순으로 후보를 비교한다. 같은 등급에서는 원본 순서를 사용한다. 완전 중복은 비어 있는 명시적 분할 또는 균등형 운동일을 채울 필요가 있을 때 후순위로 사용한다. 한 운동은 한 날에만 배치한다. 균등형은 라운드로빈을 유지하고 최종 일별 순서는 COMPOUND→ISOLATION, 같은 관절 유형은 원본 순서다.

PPL과 전후면은 운동별 `ppl_split`과 `front_back_split`을 사용한다. PPL 순서는 원본 요일의 첫 메인에 지정된 분할의 최초 등장 순서다. NULL 운동은 정규 분할을 성립시키는 근거로 쓰지 않는다. 정규 분할이 성립하면 원본 요일 메인의 분할을 우선하고, 여유가 없거나 메인 분할이 없으면 명시적 운동을 위한 자리를 보존하며 종목 수가 적은 날에 한 번 배치한다. 동률은 편성 날짜 순서다. 필요한 분할이나 순서가 성립하지 않으면 해당 옵션은 `ready=false`와 사유를 반환한다. 균등 편성이 가능한 경우 별도의 `EQUAL` 옵션으로 선택한다.

새 미리보기의 출처에 운동별 분할과 전체 PRIMARY를 포함한다. START 전 근거가 바뀌면 기존 토큰 검증을 적용한다. 시작한 기간의 봉인 출처·최초/현재 계획에는 이후 변경을 소급 적용하지 않는다.

여전히 적용하는 편성·감량 경계

- 압축 하루 종목 상한: 3일형 min(floor(원본 평균 종목수+1),6), 2일형 min(floor(평균+2),7). 세트 상한 floor(원본 평균 세트×0.7), 1 미만일 때만 최소1 예외. 우선순위 낮은 종목의 세트를 최소1까지 줄인 후에도 넘으면 해당 종목을 제외하며 반복 수를 다시 늘리지 않는다.
- 웨이트 세트 ceil(원본/2), 최소1. 홀수 세트의 반복 범위 각 경계는 roundHalfUp(원본 세트×반복/(2×새 세트)), 최소1. 3×6~10→2×5~8, 3×10→2×8, 5×10→3×8.
- 웨이트 장비 단위와 0kg 방지, 어시스트 보조 중량은 [DL-40~41](../../../overload-pwa/docs/product/Overload_Deloading_Design_Specification_v1.8.md#6-웨이트-운동량-감량)을 적용한다. 양의 BODYWEIGHT 추가 부하는 일반 웨이트의 85%·1kg 내림과 소중량 보호를 공유하고 0kg은 유지한다.
- 유산소 배치 슬롯은 DL-47~53을 따른다. 압축형은 원본 최초 유산소를 하루 최대 1개 사용한다. 원본 유산소 1일이면 첫 허용 슬롯, 2일 이상이면 두 슬롯이며 PPL의 LEGS는 제외한다. KEEP은 원본 배정을 따른다.
- PRIMARY/jointType 부재는 `CLASSIFICATION_REQUIRED`, 필수 분할 부재는 `SPLIT_UNAVAILABLE`, PPL 메인 순서 불명은 `SPLIT_ORDER_UNRESOLVED`다. 감량 시간이 0분으로 반올림되는 경우는 `CARDIO_TIME_ROUNDS_TO_ZERO`로 해당 편성을 보류하며 REST는 유지한다.

**유산소 목표.** [DL-48과 WORK 09 보완](../../../overload-pwa/docs/product/Overload_Deloading_Design_Specification_v1.8.md#work09-deload-policy)을 기존 계획 DTO로 반환한다. 시간은 적용률을 곱해 분 단위 HALF_UP 한 후 정수 초로 보내고, SPEED는 속도 적용률을 곱해 소수 1자리 HALF_UP을 사용한다. PACE(min/km)는 속도 적용률로 나눈다. PACE와 거리(km)는 십진수 최대 6자리 HALF_UP과 정규형을 적용한다. 강도 목표가 있으면 정규화한 새 시간·속도 또는 페이스와 원본 값으로 거리를 계산한다. 강도 목표가 없으면 거리에 시간의 명목 적용률을 적용한다. 예를 들어 기본 설정에서 원래 5km, 40분, 8km/h는 `5 × (20/40) × (6.8/8) = 2.125km`다. [공통 루틴 계약](routine-management.md#수치-계약--이번-사용자-승인으로-확정)

경사·저항·심박·케이던스는 저장된 원본을 보존한다. 생성 결과가 공통 루틴 범위를 벗어나면 기존 `generated.issues` 배열의 `CARDIO_TARGET_OUT_OF_RANGE`로 해당 선택을 보류한다. 예를 들어 변경 후 60분/km를 넘는 페이스나 0.001km 미만으로 줄어든 거리다. 값이나 목표를 임의 보정하거나 삭제하지 않는다.

## 기간 중 기존 기능 보호

ACTIVE 기간 중 새 일반 START, 원본 루틴 생성/수정/삭제, 주간 일정 저장, 일반 기록 정정/논리삭제/승인 해결 및 새 일반 snapshot/FINISH 쓰기는409 DELOAD_ACTIVE_PERIOD다. 이미 확정된 동일 요청 ACK와 일반 조회는 유지한다. 소속이 디로딩인 세션은 공통 운동 쓰기를 사용하며 일반 승인·성장 평가에서는 제외한다. 읽기와 분석 ON/OFF는 허용하고 OFF/새 epoch가 기간을 종료하지 않는다.

G3는 기간 날짜에 새 MISS를 만들거나 기존 최초 MISS를 수정하지 않고 cursor만 전진할 수 있다. 정지된 과거 dirty는 그대로 보존하며 반복 검사 대상으로 재선택하지 않는다. G4는 ON 평가 구간과 ACTIVE 기간이 겹치는 주를 DELOAD_PERIOD 사유로 PENDING 처리한다. N0 RESET/ADD를 생성하지 않고 후속 누적 공개를 막는다. GET은 가능한 마지막 확정 prefix와 PAUSED/blockedAt/추천false를 반환한다. 더 이른 보류가 있으면 그 기존 상태가 우선이다. OFF/시간대 부재도 기존 우선순위다.

형식 오류는 `400 INVALID_REQUEST`다. 옵션·미리보기에서 현재 사용자·세대에 원본이 없으면 `404 DELOAD_SOURCE_PRESET_NOT_FOUND`다. 시작 때 원본이 바뀌거나 삭제되면 `409 DELOAD_PREVIEW_STALE`이다. 기타 `409` 오류는 `DATA_GENERATION_MISMATCH`, `DELOAD_ACTIVE_PERIOD`, `DELOAD_REQUEST_CONFLICT`, `DELOAD_NOT_ELIGIBLE`, `DELOAD_PLAN_REQUIRES_POLICY`, `DELOAD_SOURCE_CHANGED`, `AWAITING_TIME_ZONE`이다. DB 경합은 `409 WRITE_CONFLICT`, 데이터 접근 장애는 `503 DELOAD_DATA_UNAVAILABLE` 또는 `500 DELOAD_DATA_FAILED`다. 설정 누락 오류는 분석 API와 같다.

### 공개 체험 계정의 기간 관리

[DL-91](../../../overload-pwa/docs/product/Overload_Deloading_Design_Specification_v1.8.md#106-공개-체험-계정)에 따라 같은 계정·세대의 기간과 루틴 관리 경로를 공유한다. 공개 DELETE의 디로딩 예외는 `DELETE /api/v1/deload-periods/{period}/routines/{routine}`과 같은 삭제 범위의 일괄 경로 `DELETE /api/v1/deload-periods/{period}/routines`다. 세션 편집권, 타 로그인 강제 종료 금지와 일반 삭제 차단은 [공개 체험 세션 계약](workout-sessions.md#공개-체험-계정의-운동-세션)을 적용한다.

## 디로딩 루틴과 일정 관리 — G5-2

ACTIVE의 `period.routines`는 계정·운동 세대의 디로딩 루틴 정의 목록이다. 각 항목은 `id,version,retained,content`를 반환한다. `content`의 `label,weights,cardio`에는 디로딩 목표가 담긴다. ACTIVE의 `period.plans`는 살아 있는 날짜 배정 스냅샷이다. 각 항목은 `id,position,plan,version,plannedDate,current,deletedAt,routineId`를 반환한다. 루틴 정의를 삭제한 과거 배정은 `routineId=null`로 남을 수 있다. 종료 상세는 삭제된 배정과 스냅샷도 반환하며 현재 루틴 목록은 빈 배열이다. `performedDates`는 최초 수행 표식이 저장된 날짜 집합이고 `hasActivity`는 그 존재 여부다.

아래 경로의 접두어는 `/api/v1/deload-periods/{period}`이다. 상태를 변경하는 요청은 `dataGeneration,expectedVersion,requestId`를 받는다. 기간과 운동 세대, 계정 잠금, 버전을 확인한다. 마지막 변경의 동일 ID·본문은 현재 응답을 반환하고, 다른 내용이면 `DELOAD_REQUEST_CONFLICT`다. 오래된 버전은 거절한다. 방식 옵션 GET과 읽기 전용 편성 미리보기의 입력은 표의 개별 계약을 따른다.

| 메서드 및 경로 | 본문 필드와 동작 |
|---|---|
| POST /routines | `name,weightPlacements,cardioPlacements`와 선택 필드 `tag`로 날짜 없는 루틴을 만든다. 직접 생성은 보관, 자동 폼 입력은 선택 필드 `automatic=true`로 미보관한다. 일반 루틴 불러오기는 공통 필드와 `sourceRoutineIds` 배열로 요청한다. |
| PUT /routines/{routine} | `name,weightPlacements,cardioPlacements`로 내용을 교체한다. 보관 상태는 유지하며 아직 시작하지 않은 오늘 이후 배정에만 목표를 반영한다. |
| PUT /routines/{routine}/retention | `retained` 불리언으로 보관 여부만 저장한다. |
| DELETE /routines/{routine} | 루틴과 아직 시작하지 않은 오늘 이후 배정을 목록에서 제거한다. 과거 또는 이미 시작한 배정과 세션은 보존한다. |
| DELETE /routines | 버전이 일치하는 복수 루틴을 같은 범위에서 한 번에 제거한다. |
| PUT /schedule | `assignments:[{date,routineId}]`로 명시된 날짜만 원자적으로 변경한다. `routineId=null`은 휴식이며 동일 루틴의 복수 날짜 배정은 허용한다. 수동 편집은 과거·영속 수행일을 보호하며 ACTIVE 운동 중 거절한다. 오늘부터 1~7일차에는 권장 종료일까지, 8~10일차에는 최대 종료일까지 편집한다. `swap:true`는 아래 교환 계약을 적용한다. |
| GET /method/options | 현재 기간·버전과 원본, 오늘, `availableDates`, 옵션의 추천 날짜·가능 여부를 반환한다. |
| POST /method/preview | `dataGeneration,expectedVersion,method,split,dates`를 받아 현재 보호 날짜를 기준으로 새 편성과 `previewToken`을 반환한다. 읽기 전용이다. |
| PUT /method | `method,split,dates,previewToken`으로 적용한다. 기존 루틴을 유지하고 새 추천은 새 ID의 미보관 루틴으로 추가한다. 변경 가능한 날짜만 재배정한다. |

일괄 삭제는 공통 변경 필드와 `routines: [{id, expectedVersion}]`을 받는다. 대상은 하나 이상이며 UUID가 중복될 수 없다. 각 임시 루틴의 버전이 다르면 `409 DELOAD_ROUTINE_VERSION_CONFLICT`를 반환한다. 모든 대상을 검사한 뒤 보관 여부와 관계없이 지정된 임시 정의를 제거하고, 기존 단건 계약에 따라 오늘 이후의 미시작 배정을 정리한다. 일반 원본과 기존 운동 세션은 보존한다. 성공 시 기간 버전이 한 번 올라가며 동일 요청 재시도에는 마지막 변경 보호를 적용한다.

**WORK 10 날짜 교환.** `swap:true`와 서로 다른 실제 날짜의 배정 두 개를 보낸다. 두 값은 교환 전 상대 날짜의 루틴 ID 또는 휴식의 `null`과 일치해야 한다. 서버 기간 시간대의 1~7일차에는 최초 7일, 8~10일차에는 연장 3일 안에서만 교환할 수 있다. 범위를 벗어나면 `DELOAD_DATE_CONFLICT`이며, 기간 마감 이후에는 `DELOAD_PERIOD_WINDOW_CLOSED`다. 지원 구간의 과거일, 수행일, 진행 중인 운동의 날짜도 가능하다. 기존 배정을 논리 종료하고 저장된 내용과 출처를 복사해 새 날짜에 배정한다. 세션의 배정 참조, 수행 기록, 원본과 종료 표식은 그대로 두며 무수행 회차 정리를 호출하지 않는다. 이미 시작한 회차의 통계는 원래 배정을 사용한다. 계정·세대·기간 버전과 요청 ID 보호를 적용하며, 이 쓰기는 V75를 사용한다.

`sourceRoutineIds`는 중복 없는 일반 루틴 UUID 한 개 이상이다. 서버는 같은 계정·운동 세대의 원본 각각에 기존 감량을 적용하고 원본의 태그를 복사해 새 UUID의 미보관·미배정 루틴을 만든다. 원본 하나라도 사용할 수 없으면 전체를 롤백한다. 성공하면 기간 버전을 한 번 올리고 최신 기간 전체를 반환한다. 같은 `requestId`와 본문의 재시도는 기존 요청 보호를 적용한다. 새 `requestId`를 사용하는 다음 요청에서는 같은 이름과 원본도 각각 새 루틴으로 추가할 수 있다.

직접 생성·편집은 [공통 루틴 태그](routine-management.md)의 값과 `null`을 사용한다. 태그는 루틴 정의의 `content.tag`에 저장되며 보관한 정의와 함께 이어진다. KEEP은 원본의 태그를, PPL과 전면·후면은 확정된 분할을 사용한다. 균등 분할의 A/B/C에는 새 분류를 부여하지 않는다. 기존 태그가 없는 정의는 미선택으로 표시한다.

FREE와 REST는 모두 자동 추천·배정 없이 시작한다. 배정이 없는 날짜는 휴식으로 계산한다. 방식은 시작 이후 루틴 관리나 START 권한을 제한하지 않는다. 기간 첫 7일의 재편성은 권장 종료일까지, 8~10일차는 최대 종료일까지 계산한다. 원본 주간 일정 자격과 남은 배정 가능 날짜 수를 함께 검사한다. 이전 실제 수행은 분할 운동 횟수에서 차감하지 않는다. 진행 세션은 `DELOAD_METHOD_FROZEN`, 부족한 날짜는 `DELOAD_INSUFFICIENT_DATES`, 보호 날짜의 배정 수정은 `DELOAD_PLAN_FROZEN`을 반환할 수 있다. 교체 날짜의 무수행 종료는 봉인 출처·종료 사실을 유지한 채 기존 무수행 정리 규칙을 사용한다.

연장 기간은 날짜별 배정이 없는 휴식 상태로 시작한다. 권장 기간의 기존 배정과 루틴 정의·보관 상태는 보존한다. 사용자가 연장 날짜에 저장한 배정은 이후 조회와 날짜 경계에서도 유지한다.

## 저장과 후속 책임

V71은 독립 `deload_routines`와 기존 날짜 배정의 소속 FK를 추가한다. 일반 루틴과 주간 일정에는 쓰지 않는다. 새 디로딩 시작이 성공할 때 이전 미보관 루틴 정의를 제거하고 보관 정의는 동일한 ID·설정값으로 제공한다. 이전 날짜는 가져오지 않으며 보관 루틴에 감량을 다시 적용하지 않는다. 완료·취소에서 루틴 정리를 수행하지 않는다. 세션은 기존 기간·날짜 배정 FK와 START 스냅샷을 유지한다.

## 완료·취소·자동 종료 — G5-3

### 권장 기간 경과 안내

`POST /api/v1/deload-periods/{period}/completion-notice`는 인증·CSRF와 본문 `{dataGeneration,requestId}`를 확인한다. 응답은 `{userId,dataGeneration,periodId,show}`다. ACTIVE 기간의 저장 시간대에서 8~10일차이며 진행 운동이 없을 때 첫 요청만 표시를 예약한다. 같은 계정·세대·기간의 다른 로그인에는 `show=false`를 반환한다. 응답 유실 후 같은 요청 ID로 재시도할 수 있다. 안내 예약은 기간 버전과 완료·취소·편집권을 바꾸지 않으며 계정 운동 데이터 복원 시 기존 기간과 함께 제거된다.

### 완료 및 취소 요청

두 명령은 동일한 요청 구조를 쓴다.

```json
{"dataGeneration":"0","expectedVersion":"2","requestId":"00000000-0000-0000-0000-000000000001"}
```

- **직접 완료.** 수행 유무와 무관하며 ACTIVE 운동이 남아 있으면 `409 ACTIVE_SESSION_EXISTS`다. 마감 전 직접 완료의 상태는 COMPLETED, `endReason=MANUAL_COMPLETION`이다. 완료 당일은 고정 시간대 기준 디로딩 휴식일이다. 새 일반 START는 서버 현재 시각과 요청의 실제 시작 시각을 기간의 고정 시간대로 검사한다. 복귀가 확인되기 전에는 차단하며, 당일 수동 복귀에 성공하거나 다음 로컬 날짜가 되면 새 일반 START가 열린다.
- **완료 당일 수동 복귀.** 전용 PUT은 세션·CSRF와 계정·세대 잠금을 적용한다. 같은 세대의 직접 완료 기간을 고정 시간대의 완료 당일에만 허용한다. 일반 및 공유 계정은 같은 계약을 사용한다. `current`는 해당일의 COMPLETED와 `returnedToGeneral=true`를 반환한다. 일반 관리 쓰기와 새 일반 START가 다시 열린다. 완료 시각 전의 START와 과거 보호 날짜의 START는 계속 차단한다. 복귀 뒤 허용되는 운동은 일반 세션이며 완료 당일의 평가 제외는 유지한다. 종료 시간·버전, 기록, 분석 epoch, 활성 프리셋·순환을 갱신하지 않는다. 기간·날짜 불가 시 `409 DELOAD_RETURN_UNAVAILABLE`, 다른 세대는 `409 DATA_GENERATION_MISMATCH`다.
- **무수행 취소.** ACTIVE 운동이 없고 어느 연결 세션에도 영속 활동 표식이 없어야 한다. 취소는 CANCELLED 및 `endReason=USER_CANCELLED`로 즉시 일반 기능을 연다. 취소 전에 시작된 일반 요청으로 보호 기간의 기록을 만들 수 없다. 남은 연결 회차가 FINISHED/AUTO_CLOSED이고 모두 무수행이면 기간 취소 트랜잭션에서 기존 무수행 정리 표식을 남긴다. 종료 상태·시각·봉인 출처·기존 FINISH ACK를 보존한다. 진행 중 무수행 세션은 현재 편집 로그인에서 [명시적으로 정리](workout-sessions.md#무수행-세션-정리)해야 한다.
- **자동 완료.** 7일은 권장 기간이다. 10일차 종료는 저장된 IANA 시간대의 11일차 첫 순간으로 계산한다. 기존 일별 검사 tick이 기간 종료 → 자동 순환 → G3 → G4 순으로 처리한다. `closedDate`는 10일차이고 `closedAt`은 그 날짜의 마지막 마이크로초다. `processedAt`은 실제 처리 시각이다. 마감 이후에도 ACTIVE 세션이 있으면 일반 START를 잠근 채 재시도한다. 기존 FINISH 또는 계정별 공통 AUTO_CLOSED(일반 24시간, 공개 로그인 비활동 30분 및 절대 2시간) 이후에 종료할 수 있다. 지연으로 일반 접근이 잠겼던 11일차 이후의 온전한 날짜에도 소급 MISS를 만들지 않는다. FREE·PLUS의 마감 이후 취소는 `DELOAD_AUTO_COMPLETION_DUE`다. 마감 후에도 ACTIVE인 TEST 기간은 진행 중인 운동과 실제 수행이 없을 때 취소할 수 있다. V73은 이때 기간의 마감 날짜와 실제 처리 시각을 구분하고, 일반 접근이 잠겼던 날짜와 시작 시각을 보호한다. 마감 이후 완료 요청으로 종료가 성립하는 경우도 서버는 자동 완료로 기록한다.

수동 복귀가 확인된 기간은 일반 주간 Overview에서 시작일부터 완료일까지 `REST`로 반환한다. 복귀 당일 사용자가 시작한 일반 운동은 세션과 수행 기록에 보존한다.

성공은 current와 같은 형식으로 해당 기간을 반환한다. 상세의 `closedAt`, `closedDate`, `endReason`, `processedAt`은 ACTIVE에서 null이다. 이전 스키마에서 이미 종료된 기간은 근거 없는 종료 사유를 채우지 않는다. 종료된 상세는 삭제한 임시 계획의 `deletedAt`과 원본도 제공한다. 종료 상태에서는 임시 계획의 편집 및 새 디로딩 START가 차단된다. 기존 세션의 고정 FINISH ACK는 기존 세션 계약을 따른다. 명시적 기록 복구 경로는 공통 폐기 대상이다.

사용자 잠금 아래에서 세대, 기간 버전, 세션 상태, 영속 수행을 검증한다. 성공한 `requestId`와 동일한 명령 및 버전은 재실행 없이 같은 기간의 현재 표현을 반환한다. 동일 ID의 다른 종료 명령·버전·기간은 `DELOAD_REQUEST_CONFLICT`다. 자동 작업이 먼저 완료했으면 직전 버전의 직접 완료 요청은 해당 자동 완료를 확인할 수 있다. 직접 완료와 작업의 경쟁에서도 종료 및 분석 경계는 각각 최대 한 번 기록된다.

추가 오류는 `ACTIVE_SESSION_EXISTS`, `DELOAD_ACTIVITY_RECORDED`, `WRITE_CONFLICT`, `DELOAD_PERIOD_VERSION_CONFLICT`, `DELOAD_PERIOD_NOT_ACTIVE`다. 종료, 영향 주간 재검사 표시, 필요한 새 epoch 생성과 순환 기준 복원은 원자적이다. [분석 재개 계약](deload-analysis.md#g5-3-완료와-취소-후-분석-재개)이 누적과 날짜 범위를 정의한다.

<a id="주간-일정-프리셋-연동-검토--미구현"></a>

## 주간 일정 프리셋과 순환 복귀

일반 활성 프리셋 A, 선택 편성 원본 B, 기간 내 임시 계획을 구분한다. `/options`는 `sourcePresetId`와 `sourcePresetVersion`을 반환한다. 미리보기·시작 응답의 `source`는 `presetId`, `presetVersion`, 루틴 상세와 표준 분류를 고정한다. 이전 기간에 저장된 `scheduleVersion`은 역사적 출처로 유지한다. B는 순환 제외 프리셋도 가능하다. 선택과 기간 시작은 B를 활성화하거나 일반 적용 이력을 추가하지 않는다. 임시 계획 재편성도 불변 원본을 재사용한다.

시작은 사용자 잠금 아래 원본과 자격을 재검증하고 변경·삭제된 원본에는 `409 DELOAD_PREVIEW_STALE`을 반환한다. 성공한 요청 재시도는 같은 기간을 반환한다. 시작·임시 계획 저장과 함께 ON 순환의 `nextRotationAt`을 비우며, G5 중에는 읽기가 가능하고 프리셋 쓰기는 차단된다. A와 순환 ON/OFF는 유지되고 중간 월요일은 소비하지 않는다.

직접 완료는 다음 로컬 날짜, 무수행 취소는 취소 당일, 자동 완료는 실제 처리가 이루어져 일반 접근이 열린 로컬 날짜에 A를 사용한다. 복귀일이 월요일이어도 A를 유지한다. ON이면 종료 트랜잭션에서 복귀 날짜보다 뒤의 첫 월요일을 다음 기준으로 저장하고 A 다음 순서를 진행한다. 기존 보호 날짜와 실제 처리 시각을 구별하며 과거에 새 적용 이력을 만들지 않는다. [자동 순환 설정](weekly-schedule.md#자동-순환-설정)
