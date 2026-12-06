# Actual Cardio Speed and Distance — Phase 2D

<a id="2026-11-16-달성-정책-보완과-구현-차이"></a>

## 완료 판정과 실제값

[ST-19](../product/Overload_Statistics_and_Tracking_Design_Specification_v1.4.md#31-하루-종목-완료-기준)와 현행 완료 판정은 실제 거리가 비어 있을 때 확인 가능한 시간 목표를 비교한다. 실제 거리 0은 명시 측정으로 비교한다. 저장된 실제값을 계획값이나 추정값으로 채우지 않는다. 공식 완료·날짜별 달성은 [세션과 통계](statistics.md)를 따른다.

## 선택적인 수행 결과 확장

Snapshot/FINISH의 COMPLETED 유산소 `result`, PATCH records의 유산소 correction에 다음 **선택 필드**를 추가한다. 기존 필수 필드·endpoint·인증/CSRF·version/epoch/revision은 유지한다.

```json
{
  "timerMs": 1800000,
  "activeMs": 1800000,
  "corrected": false,
  "distanceKm": "4",
  "averageBpm": null,
  "measurement": { "actualSpeedKmh": "8", "distanceSource": "CALCULATED", "actualInclinePercent": "3" }
}
```

- actualSpeedKmh는 사용자가 기록한 실제 0~100 km/h의 nullable decimal 문자열이다. 계획 intensity SPEED/PACE를 이 값으로 복사하지 않는다.
- distanceSource는 MANUAL/CALCULATED/null이다. null은 출처 미확인/거리 없음이며 과거 값에 MANUAL을 소급 지정하지 않는다. snapshot의 `measurement` 객체에는 nullable `actualSpeedKmh`·`distanceSource`가 필수이고, `actualInclinePercent`는 선택이다. 실제 경사도는 TREADMILL에서 0~50%를 허용한다.
- 직접 입력 거리 우선이다. MANUAL은 0.001~500km를 허용한다. 실제 속도가 있어도 직접 입력/정정한 비어 있지 않은 거리를 계산값으로 덮지 않는다.
- 거리 없이 CALCULATED를 지정하고 실제 속도와 유효 activeMs가 있으면 `speed × activeMs / 3,600,000`으로 계산한다. 분/시간 전환과 같은 공식이다. DB numeric20,6에 맞춰 소수6자리 HALF_UP, 서버 BigDecimal/클라이언트 BigInt를 사용한다. CALCULATED가 이미 전송된 경우 동일 공식과 일치해야 한다. 미입력 상태로 전송하면 서버가 정규화한 뒤 원래의 동일 요청을 반복 수용한다.
- 계산 거리0은 알려진 계산 결과이며 미입력null과 다르다. 계산 결과는 0~500 km이며 초과는 입력 오류다. 실제 속도도 기존 decimal 문자열 정밀도/저장 범위를 따른다. 생리적 추정 속도·실제 속도 기본값은 추가하지 않는다.
- COMPLETED의 실제 시간은 1초~24시간의 정수 초이다. 부족한 속도/시간으로 거리를 만들지 않는다. 타이머 일시정지는 제외하고 직접 정정한 activeMs를 사용한다. 원본 timerMs·startedAt·occurredAt은 불변이다.
- 거리/속도를 받는 종목은 기존 거리·SPEED/PACE 계약의 TREADMILL/BIKE/OUTDOOR다. STAIRS와 OTHER는 실제 시간과 선택 평균 심박수를 기록한다. V64에서 계단 오르기와 스텝밀에 공통 STAIRS 설정을 연결했으며 완료 확인·기록 정정에 같은 계약을 적용한다. [카탈로그](standard-exercise-catalog.md#일반-카탈로그와-유산소-선택)

기존 JSON의 measurement 생략/null은 계속 수용한다. CardioValue의 null measurement는 JSON에서 **필드 자체를 생략**하여 과거5필드 직렬화/lastSnapshotHash를 유지한다. 기존 고정 snapshot/finish 바이트·schemaVersion2·최초/봉인 계획을 재작성하지 않는다. 동일 요청 재전송/낮은 revision/충돌 계약은 그대로다.

<a id="저장-구조--v21"></a>

## 저장 구조 — V21과 V40

`cardio_results.measurement JSONB NULL` 한 컬럼만 추가한다. V40 이후 DB는 위 키·형식·COMPLETED 여부, 평균 심박 20~250, 500 km 거리 상한, CALCULATED 수식·0 허용, 트레드밀의 실제 경사도를 검증한다.

**백필/과거 행 UPDATE는 없다.** V1~V20 SQL·세션 JSON·승인 사건·수행/정정 이력·고정 hash를 보존한다. populated V20→V21 검증은 새 NULL 컬럼을 제외한 기존 모든 행과 migration 이력의 동일성을 검사한다. 이 검증은 임의 포트의 일회성 Testcontainers DB뿐이며 개인 DB 적용 승인이 아니다.

## 사후 정정·생략 필드의 보호

새 UI는 CALCULATED 거리를 직접 입력란의 값으로 가장하지 않는다. 실제 속도/시간을 수정하면 재계산 미리보기를 표시하며, 거리 입력란에 값을 넣으면 MANUAL로 잠근다. 과거 출처 미확인 거리의 입력란을 건드리지 않았다면 미확인 상태를 유지한다. 명시적 실제 속도/거리 제거도 별도 measurement 객체로 기록한다. 실패한 요청은 입력과 고정 원문을 유지한다.

PATCH에서 생략한 필드는 저장값을 유지한다. 명시한 null은 해당 실측을 지우며 `measurement:null`은 속도·경사 입력을 비운다. 기존 계산 거리에서 시간이나 속도를 바꾸면서 거리를 생략하면 계산 거리·출처를 지운다. 새 계산을 저장하려면 거리 키와 `distanceSource: CALCULATED`를 함께 보낸다. 거리를 명시하고 출처를 생략한 값은 MANUAL이다. 정정의 전·후를 감사 이력에 보존한다.

새 metadata를 제공한 수정은 요청의 명시 내용을 사용한다. 어떤 경우에도 기존 승인 중량, InitialPlan/봉인 AppliedPlan·최초 평가·lastSnapshotHash/종료 사실·기록된 장비/승인 문맥을 바꾸지 않는다. 실제 snapshot 변경 외 메타 조회로 마지막 운동 동기화 시각을 연장하지 않는다.

## 오프라인 계약

Frontend CardioResult/RecordEdit에 optional measurement, CardioTimer에 optional speed 초안만 추가한다. IndexedDB3/local schema2를 유지하며 upgrade/rewrite/자동 기본값 채우기를 하지 않는다. 현재 계약의 타이머·취소 기록·고정 pendingSnapshot/finish·사후 쓰기 원문을 그대로 읽는다. 읽기 validator는 데이터를 정규화하지 않는다.

새 완료 기록은 실제 속도·활동 시간으로 계산한 값과 출처를 고정 snapshot에 함께 담는다. 이후 초안 입력이 바뀌어도 pending 원문은 바뀌지 않는다. ACK 유실은 기존 detail 확인/동일 바이트 재전송으로 처리한다. 취소·정정 비교에는 실제 속도와 출처를 포함한다. 확정된 기존 수행의 감사 근거는 보존한다.

## 실제 통계와 계획 비교

현재 endpoint는 `GET /api/v1/statistics/overview`다. 제거된 `GET /api/v1/statistics`를 호출하지 않는다. 응답의 `statistics.cardio`는 kind+당시 name별 실제 내역이고, 최상위 `cardioByKind`는 이름이 달라도 같은 kind의 실제 시간·거리·출처를 합친 배열이다. Frontend의 종류별 표시는 `cardioByKind`를 사용하며 이전 배열로 대체하지 않는다.

`{kind,activeMs,distanceKm,manualDistanceKm,calculatedDistanceKm,unknownSourceDistanceKm,manualRecords,calculatedRecords,unknownSourceRecords,recordsWithoutDistance}`

시간/횟수는 Counter 문자열, 거리 합계는 decimal 문자열이며 해당 출처의 근거가 없으면null이다. 전체 유산소 실제 시간은 기존 cardioActiveMs로 합산하지만 **서로 다른 종류의 거리를 합친 총 km는 만들지 않는다**. 같은 종류의 서로 다른 이름·추가 유산소는 종류별 합계에 포함한다. 과거 거리는 합계에 남기되 출처 미확인 소계로 구분한다. 계획에 실제 속도/거리를 저장하거나, 계획값을 실제 수행으로 간주하지 않는다.

ST-48의 활동 상세 시간 비교는 같은 조회 기간의 `statistics.cardioActiveMs`와 서버의 `plannedCardioMs`를 사용한다. 계획은 당시 일정·불변 시작 계획/계획 이력에서 서버가 반환한 날짜별 자료이며 현재 루틴으로 재구성하지 않는다. 전체 계획 근거가 있을 때만 합산하고 REST·BEFORE_REGISTRATION은 제외한다. PARTIAL_SCHEDULE_HISTORY, UNKNOWN 또는 필요한 plan 부재는 `계획 시간 확인 불가`, 확인된 유산소 목표가 없으면 `계획 없음`이다. UNVERIFIABLE은 목표 달성 증거 부족이므로 알려진 시간 목표까지 지우지 않는다.

실제 누적에는 계획 외 유산소도 포함된다. `실제 누적 / 계획`은 기간 전체의 시간 비교이며 종목별 완료·달성률 판정이 아니다. BigInt로 초→밀리초를 변환·합산하고 밀리초 합산 후 화면에는 가장 가까운 정수 초를 표시한다. 실제 합계 문자열 `"0"`은 유효하지만 누락/null을 0으로 보충하지 않는다. 개별 계획 targetSeconds는1~86400의 정수라 명시적0은 허용하지 않는다. 비교에 새 API·응답 필드·비율·속도/거리 추정을 추가하지 않는다. 화면의 기간·응답 범위는 [통계 계약](statistics.md)을 따른다.

선택 measurement/bodyweightLoad의 생략·명시적 제거와 canonical JSON 보존은 현재 부분 수정·JSONB 복원·고정 요청의 동일성을 지키는 처리다. 이를 구버전 클라이언트 지원 전용으로 취급하지 않는다. 현행 IndexedDB 물리 버전 3과 진행 문서 스키마 2는 [로컬 저장 계약](../../../overload-pwa/docs/engineering/frontend.md#121-범위와-로컬-저장)을 따른다.

최초 계획의 완료 판정은 시간과 존재하는 실제 거리의 목표 비교를 사용한다. 속도·경사도는 실측으로 보존하고 심박·케이던스 범위 및 강도·저항 목표는 루틴 계획의 별도 필드다.

기존 session.workout_date 기준으로 자정 이후 유산소도 시작일에 귀속한다. 정정·삭제 또는 유효한 진행 운동의 동기화 뒤 서버 확정값을 다시 집계한다. 과거 복구로 확정된 수행도 집계 원본에 포함한다. 추가·디로딩 유산소에도 동일한 실제 기록 집계 원칙을 적용하며 별도 정상/디로딩 필터를 넣지 않았다. 디로딩 구분/기간/임시 루틴 도메인 자체는3단계에서 연결하고 혼재 검증을 완료했다고 표시하지 않는다.

오류/권한은 기존 세션 API 그대로다. 잘못된 source/계산 주장/범위는400 INVALID_REQUEST, 시각·종목 모순은 기존422이며 DB 오류 원문은 노출하지 않는다.

## B-02-R 유산소 시간 계약

| 필드 | 허용값 |
|---|---|
| `timerMs` | 불변 자동 측정 원본. 0~9007199254740991 범위의 정수 밀리초이며 측정 경과시간 이하여야 한다. |
| `activeMs` | 1000~86400000 범위의 1000의 배수. 계산 거리·달성·통계에 사용하는 확정 활동 시간이다. |
| `corrected=false` | 원본이 24시간 이내이고 `activeMs = floor((timerMs + 500) / 1000) × 1000`이어야 한다. 반올림 결과가 0이면 자동 완료와 원복을 제한한다. |
| `corrected=true` | 사용자가 직접 확정한 정수 초를 밀리초로 저장한다. 원본이 0이거나 24시간을 초과해도 원본 유효 범위 안에서 직접 입력할 수 있다. |

Snapshot·FINISH·기록 정정 PATCH는 같은 계약을 검사한다. 유효하지 않은 시간은 HTTP 400 `INVALID_REQUEST`로 거부한다. PATCH는 생략한 필드를 현재 기록에서 가져온 뒤 검사한다. 명시적 원복은 원본을 반올림하고 `corrected=false`를 적용한다. 계산 거리는 확정된 `activeMs`를 사용한다.

V57은 기존 행까지 검사한다. 위반 행이 있으면 마이그레이션 트랜잭션이 실패한다. 실제 데이터 변경은 대상과 영향을 확인하고 별도 승인받는다. [V57 제약](../../src/main/resources/db/migration/V57__enforce_whole_second_cardio_time.sql) · [PWA 시간 정책](../../../overload-pwa/docs/product/Overload_UI_Decision_Log_v0.9.md#b02-cardio-time)
