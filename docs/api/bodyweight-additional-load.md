# Bodyweight Additional Load — Phase 2E

2026-11-03 (Asia/Seoul). [Statistics and Tracking v1.4](../product/Overload_Statistics_and_Tracking_Design_Specification_v1.4.md) ST-36·37의 구현 계약이다. 제품 정책과 기준서 버전을 변경하지 않는다. 기존 [세션 계약](workout-sessions.md), [통계 API](statistics.md), [2D 유산소 측정](cardio-actual-measurements.md)을 유지한다.

## DB와 기록 근거

`V22__add_bodyweight_additional_load.sql`은 `performed_sets.bodyweight_load JSONB NULL` 한 컬럼과 CHECK만 추가한다. UPDATE·기본값·백필·과거 weight 재해석은 없다. V1~V21은 수정하지 않는다. 기존 `weight`, 승인 중량/문맥, 완료 당시 장비, InitialPlan·AppliedPlan, 최초 평가와 hash는 보존한다.

현행 V38 이후 BODYWEIGHT 수행의 `bodyweight_load`는 `{"additionalWeightKg":"10.000001"}`처럼 0~1000 kg의 정규 십진 문자열을 가진 객체다. 명시적 `"0"`은 유효한 값이다. 다른 장비는 컬럼을 비워 둔다. [DB 설계서](../database/schema.md#performed_sets)

## 기존 API의 선택 필드 확장

다음 세션 계약의 확정 BODYWEIGHT 세트에 `bodyweightLoad`를 사용한다.

| 경로 | 확장 위치 |
| --- | --- |
| `PUT /api/v1/workout-sessions/{id}/snapshot` | `snapshot.performedSets[]` |
| `POST /api/v1/workout-sessions/{id}/finish` | `snapshot.performedSets[]` |
| `PATCH /api/v1/workout-sessions/{id}/records` | `setCorrections[]` |
| `GET /api/v1/workout-sessions/{id}` | `snapshot.state.performedSets[]` |
| `GET /api/v1/workout-sessions/{id}/record-change-events` | SET 변경의 `before`/`after` |

```json
{
  "id": "11111111-1111-4111-8111-111111111111",
  "weightKg": "80",
  "reps": 8,
  "bodyweightLoad": { "additionalWeightKg": "10" }
}
```

위는 정정 원소의 예다. `weightKg=80`을 추가 중량으로 사용하지 않으며 해당 세트의 통계는 `10×8=80kg`다. 일반 웨이트는 기존 `weightKg×reps`를 사용한다. 세션 수행 원소는 기존 id/종목/순번/시각/승인 문맥/장비 필드가 그대로 필요하다.

- snapshot과 FINISH는 BODYWEIGHT에서 `bodyweightLoad.additionalWeightKg`를 요구한다. 다른 장비는 객체를 보내지 않는다. 객체 또는 값의 명시적 null은 현재 쓰기에서 거부한다.
- 기존 BODYWEIGHT 수행 정정에서 객체를 생략하면 저장된 추가 부하를 보존한다. 새 값을 명시하면 수행값을 변경한다.

- `weightKg`, reps, context의 원래 평가 규칙은 변경하지 않는다. 추가 중량은 승인 사건이나 자동 증량을 만들지 않고 공식 승인 중량 성장선에도 합치지 않는다. 봉인 공식 평가 및 현재 승인 기록은 보존한다.
- 정정은 기존 expectedVersion·세션 잠금·트랜잭션/감사 이력을 사용한다. 추가 중량만 바뀌어도 before/after를 남긴다. 잘못된 형식/비BODYWEIGHT 확장은 400 INVALID_REQUEST이며 원래 인증·소유자/세대·CSRF·편집권·충돌/삭제 오류 경계를 유지한다.

## 집계와 표시

`StatisticsRepository`는 관계형 미삭제 현재 세트의 `bodyweight_load->>'additionalWeightKg'`만 읽고, 웨이트 합계와 공통 분류가 같은 유효 수행 근거를 사용한다. 현재 통계 overview의 주/월 범위에 같은 공식이 적용된다.

- BODYWEIGHT + 명시적 값: `additionalWeightKg × 실제 reps`.
- 추가 중량이 없는 현행 완료 세트는 명시적 `"0"`을 저장한다. Overview와 운동량 추이는 이 값을 계산 가능한 0 kg으로 집계한다.
- 저장된 과거 수행에 추가 부하 근거가 없으면 세트·반복은 남기고 볼륨에서 제외한다.
- 그 외 장비/기존 nullable 장비: 기존 `weight × 실제 reps` 유지.

사용자 체중·현재 승인 중량·계획 중량·의미 불명확한 과거 weight로 추가 부하를 만들지 않는다. `setsWithoutVolume`은 추가 중량 근거가 없는 BODYWEIGHT 세트 수이고, 계산 가능한 세트가 없으면 `volumeLoadKg=null`이다. 일부만 알면 알려진 소계와 제외 안내를 표시한다. 명시적0만 있는 경우의 합계0과 근거 없는 null을 구분한다. 실제 기록 범위·시작일 귀속·추가 종목 포함·PRIMARY 다중 매핑·group/role 중복 제거·SECONDARY 별도 표시는 그대로다.

공통 WeightChart는 모든 행이 null이면 총중량 전환을 숨기며 세트·반복만 표시한다. 혼합 화면의 null 행도 `0 kg` 대신 `중량 기록 없음`으로 표시한다. 개별 완료 기록과 감사 이력은 원래 weight를 보존하면서 별도의 명시적 추가 중량/근거 없음 문구를 보여 준다.

운동 현황의 선택 기간 전체 총중량 카드는 정상 Overview 응답의 null 합계를 `0 kg`으로 표시한다. 일별·종목별 통계 및 원본 기록은 각각의 증거를 유지한다. [검수 D 결정](../../../overload-pwa/docs/product/Overload_UI_Decision_Log_v0.9.md#prelaunch-review-d)

## Frontend와 오프라인

현행 BODYWEIGHT 입력은 완료할 때 확정한 중량을 별도의 `additionalWeightKg`로 기록한다. 0을 정상 허용한다. 세트 정정에서 중량이 바뀐 경우에만 명시 부하 객체를 보내고 반복만 정정할 때는 저장된 부하를 유지한다. [완료 입력](../../../overload-pwa/src/features/workout-local/completion-input.ts) · [기록 정정](../../../overload-pwa/src/features/workout-online/record-correction.ts)

진행 문서는 IndexedDB 3·문서 2와 고정 snapshot/FINISH 원문, 계정·세대·편집권, ACK 확인 경계를 유지한다. [오프라인 계약](../../../overload-pwa/docs/engineering/frontend.md#12-진행-운동의-로컬-보호-및-복원)

V22의 신규 컬럼과 개인 개발 적용은 당시 기록이다. 현행 공통 검수의 스키마와 실제 적용 경계는 [공통 검수 환경](../engineering/test-environment.md)을 따른다.
