# BACKEND C·D — API 요구사항 및 기능별 통합 개발 설계

2026-11-29. FRONT `9a1c20055be1e06def5e896c7a435abf029ba389`, BACKEND `a6c1d8242a20ba893d00a66b27907aca44c853f3` 기준이다. 두 HEAD 모두 A단계 최종 조사와 같다. 착수 시 FRONT는 깨끗했고 BACKEND에는 미추적 A단계 문서 두 개가 있었다. 현행 기준선은 HTTP 89개, Flyway V1~V37 기본 테이블 42개, 추적 A-01~41이다. 아래 계약과 물리 모델은 사용자 검토용 목표 설계다. [A단계 조사](backend-a-architecture-audit.md) · [현행 API·스키마·사용처](backend-a-inventory.md)

**2026-12-02 구현 대조.** 아래는 C·D의 당시 목표, 승인 근거와 추적표다. 현재 구현은 [BACKEND 현황](../engineering/backend.md#11-현재-개발-현황)과 [FRONT 현황](../../../overload-pwa/docs/engineering/frontend.md#87-v09-적용-범위와-구현-상태), [공통 4175 V55 및 기존 검증](../engineering/test-environment.md)을 적용한다. CD-10A의 GIF/Nginx 목표는 ExerciseDB V2 MP4 PoC로 대체됐다. CD-11 이후는 별도 승인 범위다.

## 1. 적용 기준

1. 이번 B단계 확정 사항과 A단계에 반영된 기존 사용자 확정을 우선한다. A-01의 실제 종료 순서·배치 선택, A-04의 입력 상한, A-20의 네 구간 기본값, A-37의 최초 평가·PENDING 경계, A-38·41의 기기/로그아웃 정책을 적용한다. [확정 사항 요약](backend-a-architecture-audit.md#추가-확정-정책과-개발-경계)
2. 화면·조작은 통합 최종 승인과 해당 화면의 최신 결정, 일반 완료/통계는 정책 3-1~3-8 및 ST-17~37, 저장·인계는 최신 오프라인 보호, 인증은 현행 쿠키·CSRF·검증/회전 계약을 적용한다. 이전 명세와 다른 상한·완료·메모 동기화·평가/복구 정책은 위 확정 범위에서 전환한다. [통합 승인](../../../overload-pwa/docs/product/Overload_UI_Decision_Log_v0.9.md#front-integration-final) · [Decision Log](../../../overload-pwa/docs/product/Overload_UI_Decision_Log_v0.9.md#1025--2026-11-16-최신-정책-확정과-구현-경계) · [UI/UX](../../../overload-pwa/docs/product/ui-ux.md) · [통계 v1.4](../product/Overload_Statistics_and_Tracking_Design_Specification_v1.4.md) · [오프라인 보호](../../../overload-pwa/docs/product/Overload_UI_Decision_Log_v0.9.md#offline-workout-protection)
3. V1 전에는 목표 계약으로 양쪽을 교체하고 호환 전용 어댑터·병행 API·과거 데이터용 fallback을 정리한다. 확정 수행·최초 계획·봉인 평가/권고·승인·감사, 현재 계약의 부분 수정·멱등성·오프라인 원본은 제품 데이터다. 실제 DB 적용 및 데이터 손실 위험 작업은 대상별 승인과 복원 근거를 확인한다. [서버 현황](../engineering/backend.md#11-현재-개발-현황) · [FRONT 현황](../../../overload-pwa/docs/engineering/frontend.md#87-v09-적용-범위와-구현-상태) · [서버 작업 규칙](../../AGENTS.md#15-git-and-change-management)

## 2. 페이지별 데이터 요구사항

| 페이지·기능 | 서버가 공급하는 데이터와 정책 | FRONT 적용과 상세 계약 |
| --- | --- | --- |
| 홈 · 오늘 일정/시작·이어가기/최근 3건 | 적용 프리셋·대상 루틴, ACTIVE/편집권, G3 날짜 근거, 공식 달성/시간, 유효 실제 수행이 있는 최근 카드. 오늘의 표시와 START 가능 여부는 기존 보호 적용. A-08·26·28·31·35 | 일정·START·takeover를 유지한다. 루틴 목록의 일정 요약, Overview 날짜 결과, `closed?view=RECENT_PERFORMED&limit=3` 사용. CD-03B·04B·06A·06C |
| 루틴 목록·상세·생성·편집 | 현재 버전, 웨이트/유산소 전체 배치, 제거 배치, NEW/EDIT/RESTORE, 조합별 새 중량/메모. A-01~04·06·07·12 | 루틴/카탈로그 기존 경로, 숫자·배치 검증 개선, 최근 수행/메모 조회. CD-01·03A·05·07 |
| 주간 일정·주간 근육 계획 | 적용/선택 프리셋·요일 배정과 현재 루틴 계획의 네 분류. 과거 날짜는 당시 일정/InitialPlan 유지. A-15·28·35 | 편집·순환은 유지. 선택 presetId 계획 조회는 활성 프리셋 변경 없이 제공. CD-04A·06C |
| 웨이트·유산소 진행 | 불변 InitialPlan·현재 계획, 유효 최신 동일 순번 반복, 진행 잠정 평가/공식 Benchmark, 메모, 공식 시간 근거·실측, 타이머 정책. A-01~05·07·08·13~15·19~21·25·31·32·37 | 기존 ACTIVE·snapshot·FINISH·인계와 신규 조회. 입력 확정·시계·복원은 로컬 보호를 사용. CD-02~05·07·08 |
| 종료 요약·기록 상세·정정 | 최초 계획 대비 현재 달성·실제 시간/수행, 종료 당시 봉인 권고, 승인 가능 상태/사건, 버전별 감사. A-03~05·08·13·16·30·36·37 | detail·weight-review·changes·일괄 PATCH 재사용. 같은 요약으로 기록 카드 표시. CD-02·03·04B |
| 기록 메인·전체 이력 | 최근 7일·선택 월·전 기간 이름 검색과 커서, 공통 카드, 이번 주 공식 집계. A-08·09·26 | 목록 서버 필터, 카드 상세 추가 호출 제거. 월 복귀·주차 구분선 유지. CD-06A·06C |
| 운동 현황·성장 추적·주간 근육 통계 | 실제 수행 종목/조합 검색, 날짜별 완료 세트/총중량, 날짜 달성, 주간 실제/당시 계획, 웨이트 승인 이력. A-05·09~11·14·15·26·27 | Overview·선택 대상 추이·실제 후보 공급. 성장의 승인 전용 후보와 승인 이력, 과거 미분류 기록 유지. CD-06B·06C |
| 운동 종목 탐색/선택·보호 미디어 | 표준명·별칭·검수 분류·운동법, 공개 조회/신규 선택 자격, 별도 GIF 인가. A-15·23·24 | 기존 카탈로그 재사용, 시연의 당시 설계는 [CD-10 이력](#cd-10--보호-미디어-미사용-구조-잔여-재현) 참고. CD-04A·10 |
| 휴식 시간·알림 | 계정별 네 구간과 알림 옵션·판본. A-20·21 | 단일 GET/PATCH, 마지막 성공 설정의 계정/세대별 캐시. CD-08 |
| 로그인·계정·기기·공개 화면 | 검증된 인증/연결 수단·절대 만료, 현재 기기와 유효 로그인 기기, 지정 범위 무효화. A-29·38~41 | 기존 로그인/로그아웃 및 재인증·공개 문서 진입을 유지하고 기기 API 및 저장 확인을 연결. CD-09 |

## 3. 목표 HTTP 계약

### 3.1 공통 형식과 오류

- 아래 경로의 공통 접두사는 `/api/v1`이다. 내부 GIF 인가와 기존 OAuth 리다이렉트는 원래 경로를 사용한다. `UUID`, `Instant`(UTC ISO-8601, 밀리초), `LocalDate`(YYYY-MM-DD), `Counter`(0~signed bigint 최대의 문자열), `Decimal`(정규 십진 문자열)을 사용한다. 저장 중량과 유산소 십진량은 최대 소수 6자리, 집계는 정밀 타입으로 합산하고 표시에서만 반올림한다. 집계 횟수·ms는 Counter, 개별 세트 순번·반복·설정/측정 입력 정수는 JSON integer다. null·0·빈 목록은 각각 의미를 명시한다.
- 인증 쿠키와 principal을 계정 원본으로 사용하고 사용자 소유 조회/쓰기는 서버가 해석한 현재 세대를 사용한다. 업무 쓰기의 `dataGeneration`·대상 소유권을 검증한다. 응답에 `userId,dataGeneration`을 포함하는 업무 경로는 이를 대조하고, 목록·공유 읽기 캐시는 세대로 격리한다. Auth와 공용 표준 카탈로그 데이터는 자체 소유 범위를 따른다. `no-store`, 요청 ID, 쓰기와 JSON POST의 CSRF, 정확한 입력 키와 범위 검증을 적용한다.
- 잘못된 입력·조합별 범위 초과는 400, 인증 만료는 401, CSRF/인가 실패는 기존 403, 소유하지 않거나 없는 대상은 404, 세대·버전·권한·시간 경합은 기존 도메인 409/422를 적용한다. 범위를 잘라 보정하거나 조회 실패를 없음으로 치환하지 않는다. 읽기 실패 시 마지막 유효 화면/재시도, 쓰기 실패 시 초안을 보호한다. 네트워크 실패와 서버가 확정한 인증·운동 권한 상실을 구별한다.
- version은 서버 상태 일치, writerEpoch는 ACTIVE 편집권, localRevision과 고정 body/hash는 한 epoch의 송신 순서/중복 검증에 사용한다. 루틴·설정·정정·계정 관리에 운동 revision을 공유하지 않는다. snapshot ACK와 FINISH 결과는 고정 요청/서버 상세로 확인한다. 종료 정정·삭제는 온라인이며 expectedVersion과 고정 요청/감사 이력으로 결과를 대조한다. [세션 계약](../api/workout-sessions.md) · [보안 세션](../engineering/security-session.md)

### 3.2 API 변경 분류

| 판정 | 경로 및 범위 |
| --- | --- |
| 유지 | `GET /health`, 일정/프리셋 전체, 루틴 상세·삭제·제거 배치 조회, `GET /workout-sessions/active`, `POST /workout-sessions`, takeover, progress-assessment, record-change-events, 기존 인증 확인/CSRF·OTP 발급·계정 증명/연결·해제, 카탈로그 목록/선택·제조사, 내부 GIF 인가. 유지 API의 전체 계약은 [인벤토리](backend-a-inventory.md#http-api와-사용처)에서 참조한다. |
| 개선 | `GET/POST /routines`, `PUT /routines/{id}`, `GET /workout-sessions/closed`와 `/{id}`, `PUT /{id}/snapshot`, `POST /{id}/finish`, `PATCH /{id}/records`, `DELETE /{id}`의 공통 ACK, 진행·종료 PENDING 해결 및 종료 명시 승인, 종료 weight-review의 현재 승인 근거, `GET /statistics/overview`, `GET /statistics/growth/exercises`, `GET /standard-exercises/{exerciseId}`와 분류 메타, OTP/Google 로그인 성립 경로와 현재 로그아웃의 기기 연결. 세션 접미 경로의 기준은 `/workout-sessions`다. |
| 신규 | `GET /workout-sessions/{id}/benchmarks`, `POST /workout-sessions/recent-performance/lookup`, `GET /statistics/performed-exercises`, `GET /statistics/trend`, `GET /statistics/weekly-muscle-plan`, `GET/PUT /exercise-combination-memos/{exerciseId}`, `GET /auth/devices`, `POST /auth/devices/logout`. |
| 통합 | `GET/PATCH /workout-settings`에 4구간 휴식과 알림 통합. `GET /workout-sessions/closed`와 V1 공통 카드 응답에 홈·기록의 조회 방식을 통합한다. 별도 홈 페이지 전용 API를 추가하지 않는다. |
| 삭제 | `POST /workout-sessions/{id}/recoveries` 및 교체 완료 뒤 `GET /workout-sessions/{id}/assessment`. `GET /cardio-activities`는 CD-10B에서 지원 소비를 확인한 후 폐기 경로를 적용한다. |
| 범위 제외 | 디로딩 전용 경로, PWA 업데이트 활성화, 배포용 인증/법적 정책. 성장 배치별 승인 목록과 승인 사건의 공식 계약은 유지한다. |

## 4. 기능별 계약, 물리 모델 및 완료 기준

각 단위는 서버 기능 → FRONT 교체 → 현행 대체 경로 제거 → 집중 검증으로 닫는다. 제품 검수는 승인된 화면의 실제 사용 흐름을 대상으로 한다. 테이블·인덱스는 PostgreSQL 기준의 목표 정의이며, 배치된 값과 조회 계획은 구현 단계 격리 DB에서 확인한다.

### CD-01 · 공통 검증과 루틴 저장

**A-03·06·07·12.** 선행 없음. 후속 CD-02·03·04B·05·08. [루틴 계약](../api/routine-management.md) · [맨몸 추가 부하](../api/bodyweight-additional-load.md)

- 기존 Create/Update DTO의 UUID·`dataGeneration`·`expectedVersion`·배치 상태/명시 승인 목록을 사용한다. 신규/교체된 조합은 NEW UUID, 변경되지 않은 조합의 편집은 기존 `mode:EXISTING`, 복원은 동일 원배치·조합의 RESTORE다. 조합은 표준 운동 UUID·nullable 제조사 UUID·nullable 부하 방식이다. 두 nullable 값의 null은 미지정 조합 값이며 wildcard가 아니다. 조합을 바꾼 EDIT/RESTORE는 400, stale version/활성 운동 제한은 기존 충돌을 적용한다. 초기값의 표시나 루틴 NEW로 과거 승인 사건을 승계하지 않는다.
- 중량 최대 1,000kg, 반복 최대 999, 계획/세션 내 종목별 세트 최대 100, 휴식 최대 3,600초. 기존 입력별 최솟값·양수 정수 및 소수 6자리, min≤max를 유지한다. BODYWEIGHT 완료에는 `additionalWeightKg:Decimal` 0~1,000 필수, 0kg을 명시 확정한다. 미조작·미측정은 완료 0과 구별한다. PATCH에서 미지정 필드는 보존하되, 목표 계약의 변경 완료 행은 유효해야 한다. 입력 오류는 계정 쓰기 전에 거부하고 DB CHECK로 범위를 보강한다.
- `routine_weight_placements` 및 `performed_sets`의 관련 숫자와 `session_weight_approval_requests`/승인 사건의 업무 입력에 범위 제약을 적용한다. 저장 정밀도 `NUMERIC(20,6)`를 유지한다. 맨몸에만 추가 부하를 허용하는 V22 표현에 완료 조건을 더한다. [현행 물리 모델](backend-a-inventory.md#물리-데이터-모델--flyway-v1v37-목표)
- A-06은 동일 계정→루틴 잠금 및 기존 전체 저장 경계에서 논리 삭제를 먼저 flush하고 남은 활성 행을 타입별로 충돌 없는 임시 위치에 stage/flush한 뒤 최종 순서를 적용한다. 임시 위치는 잠금을 잡은 상태의 DB 활성 최대값과 최종 목표 위치 전부의 최대값보다 크게 예약하고 overflow를 검증한다. 신규/복원은 최종 배치에 반영한다. 기존 부분 UNIQUE, 계획 이력과 승인 원자성을 유지한다.
- **완료 기준.** 두 유산소 중 마지막 삭제, 앞/중간 삭제·동시 재정렬·복원과 웨이트 혼합 저장이 한 버전에 반영된다. stale 저장과 오류 시 모든 변경이 롤백된다. NEW/EDIT/RESTORE, 0kg/NULL, 최대/초과/정밀도를 루틴·스냅샷·정정·명시 승인에서 검증한다. 사용자는 조합 변경 후 새 배치 및 승인 초안을, 마지막 종목 삭제 후 재조회/재시작을 확인할 수 있다.

### CD-02 · 공식 평가와 Benchmark 전환, 종료 복구 폐기

**A-13·25·36·37, 유지 A-16·17·30.** CD-01 이후 공식 평가를 전환한다. 복구 전용 계약의 소비·감사 분리는 독립적으로 확인할 수 있다. CD-05 이후 공유 이력 로더 제거. [V36](../api/workout-sessions.md#종료-후-중량-검토와-명시-승인--v36) · [서버 후속 범위](../engineering/backend.md#workout-record-server-follow-up)

- 명시 FINISH 트랜잭션에서 현재 최종 수행을 반영한 뒤 최초 공식 평가, V36 권고, 종료 시 유효한 PENDING 근거를 한 번 확정한다. 같은 FINISH 재시도는 저장된 결과를 확인한다. 표준 운동·제조사·부하 방식의 오늘만 변경/대체가 원계획에 발생한 세션은 공식 중량 증감 평가 전체를 제외한다. 계획 외 단순 추가는 기존 규칙을 따른다. 디로딩은 기존 일반 승인/공식 비교 제외를 유지한다. 조합 문맥을 전체 비교 키에도 포함한다.
- `GET /workout-sessions/{id}/benchmarks`는 ACTIVE 일반 세션의 최초/현재 계획 및 현재 승인 문맥으로 배치별 공식 참조를 한 번에 반환한다. query/body 없음. `{userId,dataGeneration,sessionId,version,writerEpoch,items:[{sessionExerciseId,context,reasonCode,benchmark:Evidence|null}]}`. `context`는 루틴/원배치/표준 운동/nullable 제조사 UUID, nullable loadType, 계획 setCount/minReps/maxReps, 승인 중량 Decimal과 단위다. `Evidence={sessionId,sessionVersion,endedAt,performedSetIds,reps,repsSum:Counter,ruleVersion}`는 봉인 당시 자료다. 자격·근거 없으면 null과 사유, 없는/타인 세션은 404, ACTIVE 종료 경합은 기존 상태 충돌로 처리한다. `progress-assessment`는 별도 진행 잠정 안내로 유지한다.
- 후보는 그 운동 시작 시각 이하에 실제 종료된 본인 현재 세대의 비삭제 일반 FINISHED에서 비교 키가 같은 공식 자격 행이다. 첫 N개 완료 세트 총 반복 DESC → `endedAt DESC` → 세션 UUID ASC. 정정된 현재 세트나 저장/정정 시각을 읽어 순위를 다시 만들지 않는다. 세션 전체 논리 삭제는 이후 선택 후보의 자격에서 제외하되 기존 평가에 봉인된 인용·증거는 유지한다. 과거에 봉인 근거가 없는 기록에는 평가를 합성하지 않는다.
- 공식 원본 `workout_sessions.completion_assessment_snapshot`과 `completion_weight_review_snapshot`의 종료 후 불변 트리거를 유지한다. 검색용 `workout_assessment_benchmarks`는 자격 행만 저장하는 좁은 파생 인덱스다. `(session_id,session_exercise_id)` PK, `(user_id,data_generation,session_id)` 세션 FK, `kind text NOT NULL CHECK (kind='WEIGHT')`를 두고 기존 (session_id, id, kind) 종목 키를 FK로 쓴다. `context_key text NOT NULL`은 정규 문맥 필드의 결정적 인코딩이며 `rule_version text NOT NULL, reps_sum bigint NOT NULL CHECK (reps_sum>0), ended_at timestamptz NOT NULL`을 저장한다. 범위·문맥 키·규칙 버전·총 반복 DESC·끝 시각 DESC·세션 UUID ASC 인덱스를 만들고, NULL 제조사·부하 방식을 명시적 구성요소로 정규화한다. 정확한 문맥은 동등 비교하고 증거 배열은 승자들의 봉인 JSON에서만 읽는다. projection은 동일 FINISH 트랜잭션에서 생성하고 수정하지 않는다. DB 제약과 규칙은 평가 schemaVersion과 맞춘다.
- 종료 PENDING은 기존 `POST /{id}/closed-approval-resolutions`의 `dataGeneration,expectedVersion,sessionExerciseId,pendingRequestIds,decision,occurredAt` 및 정책상 정식 재승인 증거를 쓴다. 최초 공식 평가의 `pendingApprovals:[{sessionExerciseId,requestIds,sourcePlacementId,combination,approvalEventId}]`에 당시 유효 PENDING의 ID와 판단 문맥을 봉인한다. 종료 시 실제 PENDING이었던 선택만 KEEP_CURRENT/REAPPROVE로 한 번 명시 처리한다. 기존 해결의 귀속 요청·사건만 허용한다. 사후 평가에서 신규 PENDING·권고·자동 승인 항목을 생성하지 않는다. `weight-review-approvals`는 기존 V36 봉인 항목을 명시 승인한다.
- 승인 적용 시 계정→원루틴→세션 잠금으로 현재 조합·배치·expectedVersion·최신 루틴 version/승인값을 대조한다. V36 봉인 권고에는 당시 최신 승인 사건 UUID(nullable 최초 상태)를 저장한다. `weight-review.current`의 `approvalEventId:UUID|null`과 요청의 `expectedApprovalEventId`를 봉인 사건 및 현재 사건과 대조한다. 값이 바뀌었다가 같아진 경우도 봉인 이후 새 사건이 있으면 충돌한다. PENDING KEEP_CURRENT는 현재값을 유지한다. REAPPROVE가 필요하면 최신 문맥을 다시 읽고 사용자가 현재값을 기준으로 명시 선택한 새 해결 요청을 받는다. 요청의 `expectedApprovalEventId`를 현재 사건과 비교하여 오래된 제안/요청으로 새 승인을 덮어쓰지 않으며 과거 수행 문맥에는 소급하지 않는다. 같은 요청의 재확인은 이미 적용된 사실로 처리한다. 감사용 현재 기록의 정정·삭제와 실제 집계/달성 갱신을 유지한다.
- 서버의 봉인 기반 Benchmark 공급으로 진행 `reference-reminder`의 `currentAssessment`/동일 루틴별 평가 순회를 교체한다. 동일 scope·session/version/epoch에만 표시하고 조합·승인 문맥이 바뀌면 재조회한다. 교체 확인 후 GET assessment와 현재 평가 DTO/서비스/테스트를 제거한다. 사용자 권고와 실제 수행의 기존 상세/changes 소비는 유지한다.
- A-36은 POST recoveries, parser·DTO·실행 분기와 전용 테스트를 제거한다. 공통 `WorkoutRecordData.Ack`는 세션 scope·version·변경 사건·삭제 상태를 유지하고 복구 전용 `recovered`/`present` 목록을 제거한다. 계보 검증·감사 표시가 쓰는 과거 `RECOVERED`와 `UNVERIFIED`, 실제 확정된 수행을 보존한다. V15에서 도입한 공용 기록·승인 구조도 유지한다. 정상 ACK·인계·만료·정정 결과 확인에는 기존 API를 사용한다.
- **완료 기준.** 최초 완료/동일 FINISH·쿼리와 정정 전후 평가/권고/인용 불변, 실제 달성 변화, 정정 후 동일 Benchmark 근거, 삭제한 후보 제외, 동률·경계 시각·조합 변경 전체 제외·디로딩, PENDING 중복/새 승인과의 경합을 검증한다. 진행 참고와 종료 중량 검토가 서로 독립적으로 정상 표시되고 사후 재평가·복구 endpoint의 성공 경로가 없어야 한다.

### CD-03A · 유산소 목표·실측·정정

**A-04·19.** CD-01의 공통 검증 뒤, CD-04B ST-19보다 먼저 반영한다. [계획 계약](../api/routine-management.md) · [실측 계약](../api/cardio-actual-measurements.md) · [승인 입력](../../../overload-pwa/docs/product/ui-ux.md#유산소-진행과-완료-기록)

| 값 | 목표/실측 입력 계약 | 적용 |
| --- | --- | --- |
| 시간 | `targetSeconds:int` 1~86,400, `activeMs:int` 1~86,400,000. 원본 `timerMs`와 정정 여부 별도 | 기존 기록 가능 유형 |
| 거리 | `targetDistanceKm,distanceKm:Decimal\|null`, 직접 입력 0.001~500km | TREADMILL/BIKE/OUTDOOR |
| 속도/페이스 | 목표 intensity는 SPEED 0.1~100km/h 또는 PACE 0.1~60분/km 택1, Decimal. `actualSpeedKmh:Decimal\|null` 최대 100, 기존 실측 최솟값 0 | TREADMILL/BIKE/OUTDOOR. 실제 페이스 표시가 필요한 곳은 유효 실제 속도 역수로 산출하며 새로운 직접 입력을 추가하지 않는다. |
| 경사/저항 | 목표 `inclinePercent` 0~50%, `resistance` 1~100, Decimal. `actualInclinePercent:Decimal\|null` 0~50% | 경사는 트레드밀, 저항 목표는 실내 사이클. 실제 경사는 기존 승인 입력 위치에 연결한다. |
| 심박수/케이던스 | `averageBpm:int\|null` 20~250. 목표 범위의 최대는 250 BPM 및 300 SPM/RPM, 입력 가능한 범위에서는 min≤max와 유형별 단위 검증 | 기존 실제 평균 심박수 입력을 유지한다. Preview 전용 목표 범위와 승인 근거가 없는 실측 저항·케이던스 등은 운영 DTO/저장/입력의 이번 추가 대상에서 제외한다. 추후 승인된 사용처에도 확정 상한을 적용한다. |

- 루틴 POST/PUT의 유산소 배치와 snapshot/FINISH의 적용 계획에 같은 목표 검증을 사용한다. response의 InitialPlan은 START 당시 목표, AppliedPlan은 현재 목표다. 타입별로 허용되지 않은 non-null 필드, 역전된 범위, 초과값은 400. 속도/페이스 전환·휠 격자·표시 반올림은 승인 UI를 유지한다. 표시의 정규 격자는 유효 직접 입력의 소수 6자리 보존을 바꾸지 않는다.
- 기존 COMPLETED `result`와 records PATCH의 유산소 correction에서 `activeMs,distanceKm,averageBpm,measurement:{actualSpeedKmh,distanceSource,actualInclinePercent}`를 사용한다. 평균 심박수/경사도는 입력값만 저장한다. 거리의 MANUAL/CALCULATED/null 출처를 보존하고 직접 거리가 우선이다. 거리 공란이며 실제 속도·유효 시간이 있으면 서버가 `speed×activeMs/3,600,000`을 6자리 HALF_UP으로 계산한다. 결과가 500km를 넘는 완결 요청은 검증 오류로 돌려준다. 유효한 계산 0과 미입력 null을 구별한다. 타이머 원본·측정 시작/완료 시각은 정정으로 바꾸지 않는다.
- `routine_cardio_placements`의 시간·거리·강도·경사·저항 CHECK를 목표 범위에 맞추고, 최초/적용 JSON에 같은 도메인 검증을 적용한다. `cardio_results`의 기존 `active_ms,timer_ms,distance_km,average_bpm,measurement`를 유지한다. V21 JSONB의 경사 키를 nullable Decimal 문자열로 정의하고 COMPLETED·트레드밀 조건을 공용 검증과 DB 제약에서 검사한다. 직접 경사 입력은 입력 방식 자체가 출처다. 기록 정정 감사의 전후 값에 측정값과 거리 출처를 넣는다.
- PATCH는 미지정 필드 보존과 명시 null 해제를 구분한다. CALCULATED 거리의 입력 근거만 변경되면 새 근거로 계산하고, MANUAL은 명시 수정까지 보존한다. 사용자가 거리·속도를 지우고 계산 근거가 없으면 null이다. 저장은 기존 snapshot ACK 또는 온라인 배치 PATCH의 원자적 트랜잭션이다. 적용 이후 detail/요약/기간 통계를 다시 읽는다.
- **완료 기준.** 종목별 허용/거부, 최솟값·상한·초과·역전 범위, 계획/실측 불일치, 직접/계산/출처 불명·NULL·0 및 500km 계산 경계, 고정 요청 재시도·정정 이력을 검증한다. 완료/정정 UI의 실제 경사 미지원 안내와 저장 대체 계산을 제거하고 실제 응답·원본 정밀도를 확인한다.

### CD-03B · 공식 운동 시간과 진행 시계

**A-08, 유지 A-18·31·32.** CD-01 이후, CD-03A와 병행 가능하다. CD-06A·06C의 카드·기간 합계에 선행한다. [현행 V37](../api/workout-sessions.md#웨이트-시간-구간--v37) · [세션 시계](../../../overload-pwa/src/features/workout-local/session-clock.ts)

- snapshot·FINISH에 세션 시작부터 해당 checkpoint까지의 확정 시간 근거를 담는다. `timeline={schemaVersion:1,throughAt:Instant,complete:boolean,phases:[{phase,startedAt,endedAt,sessionExerciseId:UUID|null}]}`의 phase는 PREPARE_OR_MOVE, WEIGHT, REST, CARDIO, COMPLETED_WAIT다. 구간은 시각 순서·겹침 금지·반열림이며 이어진 동일 상태는 합칠 수 있다. 시작 시점/완료 대기 진입·재개 등 상태가 바뀔 때 로컬 저장하고 기존 송신 계기에 포함한다. 활성 상태의 마지막 구간은 관찰 checkpoint까지 닫아 보낸다. 같은 기기의 유효 ACTIVE 복원에서는 앵커가 연속인 진행 상태의 배경/단절 시간을 전체 시간에 포함한다.
- 세션의 공식 전체는 수행·휴식·이동/준비(및 진행 중 확인된 단절)를 포함하고 모든 운동 완료 후 대기를 뺀 비중복 구간 합이다. 추가/재개는 새 포함 구간을 연다. `startedAt`, 실제 `endedAt`, 서버 `closedAt`의 의미를 보존한다. AUTO_CLOSED에는 마지막 서버 확정 시간 근거만 사용한다. 공백을 휴식/수행이나 서버 만료까지의 시간으로 채우지 않는다. 공식 시간이 완결되지 않으면 `officialWorkoutMs:null`과 `timingStatus:PARTIAL|UNAVAILABLE`, 확인분은 `knownWorkoutMs:Counter|null`로 구분한다. 0은 완결된 0으로만 표현한다.
- V37 웨이트 측정은 보이는 실제 구간에 한정한다. `weightTiming`의 관찰 구간마다 `sessionExerciseId,setOrdinal`을 붙여 현재 진행 구간과 완료된 세트의 관찰 시간을 구분한다. 같은 순번의 취소·재수행을 구별하도록 수행을 시작할 때 부여한 고정 세트 시도 UUID도 구간에 붙이고, 완료하면 같은 UUID를 수행 레코드 ID로 사용한다. 완료되지 않은 시도는 시간 근거만 남는다. 웨이트 세트 중 좌측은 모든 종목의 닫힌 관찰 구간과 현재 열린 세트 구간의 누적, 우측은 현재 세트 시간이다. 그 외에는 승인 상태별 타이머 표시를 사용한다. REST는 timeline 구간, 유산소 활동은 기존 `timerMs/activeMs`가 원본이다. CARDIO 상태 시간과 실제 활동시간을 중복 합산하지 않으며 진행 표시와 공식 서버 집계를 구별한다. 유산소 실측을 정정해도 독립 시간축의 원본과 종료 시각은 고정된다.
- `workout_sessions`의 `workout_timeline jsonb`를 서버 checkpoint로 사용하고 V37 컬럼을 관찰 웨이트 구간 원본 하나로 유지한다. scope와 세션 자체가 소유권이다. DB 검사에서 shape/schemaVersion과 종료 이후 불변을, 서버에서 phase enum·시작/종료 시간 범위·세션 종목 참조·순서/중첩/비음수·등록 구간 한도와 ACK 연속성을 검사한다. V37의 최대 구간 수와 시각 허용치는 유지한다. timeline도 최대 10,000 구간·고정 요청 크기 제한을 적용한다. 이미 닫힌 구간은 고정하고 같은 마지막 활성 구간의 연장 또는 미래 구간 추가만 가능하다. 확인 못 한 기간은 완결 플래그로 보존한다. 측정 정보가 없는 과거 데이터에 공식 시간을 채우지 않는다.
- 인계에서는 확인된 구간과 시간까지 새 epoch로 보내며 기존 미전송 구간을 재사용하지 않는다. 새 기기가 확인한 앵커부터 기록하고 인계 전후 확인 불가 틈은 미확인으로 남긴다. 기존 세대/기기/epoch/revision/hash 및 ACK 잠금 안에서 시간 근거를 저장한다. tick, 백그라운드 heartbeat, 타 기기 미전송 시간 강제 합치기는 도입하지 않는다.
- 서버의 공통 시간 계산을 detail/FINISH 뒤 상세 조회·목록/Overview에 사용한다. `timing={officialWorkoutMs,knownWorkoutMs,timingStatus,observedWeightMs,cardioActiveMs}`로 제공한다. 주간 합은 공식 시간이 있는 세션을 합산하고 `sessionsWithoutCompleteTiming:Counter`로 누락을 드러낸다. 기간 내 전부 미확인이면 공식 합계 null, 세션 없음은 0이다. 목록·상세의 `endedAt-startedAt` 및 기간의 중복 합산을 제거하고 로컬 실시간 타이머를 유지한다.
- **완료 기준.** 완료 후 대기/추가/재개 반복, 자정·휴식 건너뛰기·동일 기기 단절/복원·새 epoch·clock 경계·AUTO_CLOSED, 겹침/위조 시각 및 종료 후 정정 불변을 검증한다. 사용자는 세트 누적·현재 세트 표시 및 한 기록의 상세/카드/주간 합계 일치를 확인할 수 있다.

### CD-04A · 검수 분류와 선택 프리셋 계획

**A-15, 유지 A-28.** 분류 모델은 CD-04B의 선행이다. 선택 프리셋 계획 읽기는 분류 모델 뒤 독립 가능하다. [통계 ST-24~31](../product/Overload_Statistics_and_Tracking_Design_Specification_v1.4.md#4-근육별-세트-집계) · [일정](../api/weekly-schedule.md)

- `standard_exercise.reviewed_region_code text NULL`을 가슴·등·어깨·팔·하체·코어 CHECK로 추가한다. 검수 완료의 기존 분할 근거 안에서 전면/후면·PPL과 함께 명시 관리한다. `exercise_muscle`의 역할 및 PRIMARY 순번 유일성에서 첫 PRIMARY를 읽는다. 값 미기입은 미확인이다. 개발자 내부 검수·등록 경로와 운동상세/검색 메타를 보강한다. 관리자 계정·HTTP/UI는 기존 범위 밖이다.
- 세 가지 상위 분류는 각각 해당 수준의 검수 코드로 원본 세트를 집계하고 동일 세트를 같은 수준/버킷 안에서 한 번 계산한다. 세부 근육의 참여 세트는 정수, 기여는 PRIMARY 1.0·SECONDARY 0.5, 승인 정책의 총중량은 기여 가중치와 분리한다. 계획과 실제는 서로 독립이며 계획 총중량을 만들지 않는다. 분류·근육 증거 없는 항목은 미확인으로 표시하되 전체 실적에서 누락하지 않는다.
- `GET /statistics/weekly-muscle-plan?presetId=UUID`는 본인 현재 세대의 프리셋과 현재 배정 루틴을 한 읽기 트랜잭션에서 집계한다. `{userId,dataGeneration,presetId,presetVersion,scheduleVersion,routineVersions:[{routineId,version}],plannedSets:Counter,byDimension,unknownByDimension}`. 각 분류는 `{code,plannedSets:Counter}`, 근육은 `{muscleId,participatingSets:Counter,contributionSets:Decimal}`. 주중 같은 루틴을 반복 배정하면 요일별로 센다. 빈 편성은 확인된 0, 미확인 분류는 별도 카운트다. 정렬은 기존 UI의 분류/부위/근육 순서, 페이지 없음. 타인/삭제 프리셋은 404.
- 프리셋 분석용 계획 사본은 저장하지 않는다. 일정/프리셋 version과 소속 루틴 version으로 읽기 결과를 격리하고 루틴·프리셋 편집, 적용/순환, 분류 변경 후 갱신한다. 과거 주간 실적의 당시 계획은 Overview의 기존 근거를 사용한다. 승인 화면의 전체 보기/빈 상태 및 프리셋 선택을 계속 사용한다.
- **완료 기준.** 다중 PRIMARY·SECONDARY·NULL·0·반복 배정, 다른 프리셋 읽기와 적용 상태 불변, 당시 계획과 현재 계획의 분리 및 실제 디로딩 수행의 일반 통계 포함을 검증한다. 사용자는 선택 프리셋과 네 분류에서 서버 합계를 확인한다.

### CD-04B · 최초 계획 대비 완료·달성 및 대체 원슬롯

**A-05·14·26, 유지 A-30·31.** CD-03A·04A가 선행하고 CD-06A·06C가 소비한다. [ST-17~23 및 날짜 표시](../product/Overload_Statistics_and_Tracking_Design_Specification_v1.4.md#3-루틴-달성률-및-계획-운동일)

- `InitialPlanCompletion`에 공식 종목 완료/날짜별 입력의 단일 구현을 둔다. 최신 유효 실제만 최초 계획 분모와 비교한다. 유산소는 시간과 실제 거리 근거가 모두 있을 때 존재하는 목표와 AND, 실제 거리 없으면 확인 가능한 시간으로 비교한다. 목표/실측 부재, 별도 강도·경사/저항의 기존 미확인 보호는 유지한다. 선택 목표 범위를 새 판정 조건으로 추가하지 않는다.
- 대체할 때 세션의 원계획 슬롯 ID를 snapshot에 명시한다. `session_exercises.replaces_initial_exercise_id uuid NULL`을 같은 세션의 종목으로 연결하고, 계정/세대는 부모 세션과 일치한다. 기존 종목 UNIQUE를 참조하는 복합 FK `(session_id,replaces_initial_exercise_id,kind)`와 WEIGHT·자기 참조 금지 CHECK를 둔다. 활성 계획 여부가 JSON에만 있으면, 별도 상태 복제 없이 세션 잠금의 snapshot 검증으로 원슬롯 하나당 활성 대체 최대 하나를 강제한다. 서버는 InitialPlan에 있는 원종목·원 권한의 허용 대체인지 확인한다. 다시 대체할 때 해당 원슬롯을 직접 연결한다. `replacement_classification jsonb NULL`에는 수락 시 같은 검수본에서 읽은 양쪽의 검수 코드 3개와 첫 PRIMARY UUID 및 시각을 담고, 같은 잠금/트랜잭션에서 원슬롯 관계와 근거를 확정한다. 이후 조회는 저장 당시 증거를 사용한다. 미검수/누락은 null로 두고 자동 인정하지 않는다.
- 네 일치 및 원계획 세트 수 충족이면 원슬롯 1개 완료. 대체 부분 입력은 네 근거가 인정될 때만 원슬롯의 실제 세트로 비교한다. 원슬롯과 대체 수행을 합쳐 목표를 만들지 않으며 물리적 수행은 실제 종목으로 한 번 집계한다. 최초 계획 외 단순 추가는 공식 분모·분자 밖이다. G3 PERFORMED는 기존 유효 실적 존재, 공식 달성/일별 표시와 별도다. G4는 고유 적격 후보와 주간/dirty 경계를 유지한 채 공통 종목 판정만 재사용한다.
- 세션 detail과 공통 카드에 `achievement={plannedExercises:Counter,completedExercises:Counter,unverifiableExercises:Counter,performedExercises:Counter,displayStatus:FULL|PARTIAL|BELOW|UNVERIFIABLE}`를 제공한다. detail의 `achievementDetails:[{sessionExerciseId,initialSlotId,reasonCodes:[string]}]`로 최초 목표 대비 세트/시간/거리 부족·근거 불명 설명을 공급한다. 일별 Overview는 기존 `selectedSessionId`와 공식 fraction의 분자/분모, UI 표시 상태 `FULL|PARTIAL|BELOW|REST|PENDING|UNVERIFIABLE`를 제공한다. 최고 **단일** 유효 세션의 공식 분수를 정확히 비교하고 동률은 기존 `PlanningCalculator`의 안정 순서를 유지한다. 부분 표시가 필요할 때 같은 날의 유효 단일 세션들 중 전체를 먼저, 이후 부분 후보를 본다. 부분은 전체 계획 종목의 인정 비율 ≥50%와, 웨이트가 있으면 원계획 세트로 상한을 둔 수행 세트 비율 ≥50%를 함께 요구한다. 웨이트 종목 인정은 min(2, 계획 세트 수), 유산소는 실제 거리 존재 여부에 따라 시간/거리 각각 ≥50%다. 여러 세션을 합성하지 않는다. 공식 유효일/달성률에는 △를 추가하지 않는다.
- 기록 정정·삭제·서버 ACK에 따른 현재 달성과 날짜 dirty/revision을 기존 트랜잭션에 연동한다. 최초 공식 평가와 봉인 권고는 변경 없이 조회한다. FRONT의 AppliedPlan 분모 및 날짜 달성 추가 상세/대체 계산을 서버 결과로 교체한다.
- **완료 기준.** 거리 없는 목표의 시간만 충족·50% 경계, 거리 존재 AND, 강도 근거 불명, 분류 네 일치/불일치/NULL과 반복 대체, 단일 날짜 복수 세션·정정/삭제·G3/G4/G5 회귀를 검증한다. 사용자는 홈/현황의 날짜 상태와 세션 상세의 원계획 분모, 대체 실제 수행이 한 번만 반영됨을 확인한다.

### CD-05 · 조합별 최근 수행과 숫자 초기값

**A-01.** CD-01의 조합/숫자 계약 이후. CD-02와 API 교체가 끝나면 공유 이력 로더를 제거한다. [숫자 확정 정책](../../../overload-pwa/docs/product/Overload_UI_Decision_Log_v0.9.md#front18-stage7-decision)

- `POST /workout-sessions/recent-performance/lookup`는 CSRF가 있는 읽기 전용 묶음 조회다. `{items:[{key:string,standardExerciseId:UUID,manufacturerId:UUID|null,loadType:LoadType|null,sourcePlacementId:UUID|null}]}`, 1~50개 고유 key. 결과는 입력 순서의 `{userId,dataGeneration,items:[{key,latestWeight,previousRepetitions}]}`. 조합은 엄격히 일치하며 요청된 배치 ID는 선호 힌트다. 공용 카탈로그의 현재 활성 여부로 본인 과거 유효 기록을 지우지 않는다. 입력에 대한 서버 보정은 없다.
- 동일 계정·세대에서 비삭제 유효 FINISHED와 비삭제 유효 실제 완료 웨이트로 범위를 한정한다. 실제 `endedAt DESC, session UUID ASC`로 최신 한 세션을 고른다. 서버 closed/정정 시각의 최신 여부는 순서에 영향이 없다. ACTIVE·AUTO_CLOSED는 제외한다. weight와 repetition은 같은 세션의 선택된 서로 다른 공급 목적이다.
- `latestWeight:{sessionId,endedAt,performedSetId,weightKg:Decimal}|null`은 새 루틴/조합에 공급하는 해당 세션의 최종 유효 세트다. `completedAt DESC, ordinal DESC, performedSet UUID ASC`로 결정한다. `previousRepetitions:{sessionId,endedAt,sessionExerciseId,sourcePlacementId:UUID|null,sets:[{ordinal:int,reps:int}]}|null`는 선택한 **한 배치**의 유효 세트만 순번 오름차순으로 공급한다. 정확한 조합의 동일 원배치가 있으면 우선한다. 그 배치가 현재 유효한 동일 순번을 공급하지 못해도 같은/이전 세션의 타 배치를 섞지 않는다. 동일 배치가 없으면 해당 세션에서 유효 세트의 최종 completedAt가 가장 늦은 정확한 조합 배치, 동률은 sessionExercise UUID ASC를 선택한다. 동일 회차의 과거 정정된 유효값을 읽는다.
- 현재 세션/세트/종목 행을 읽는 scope 조인과 집합 조회로 처리한다. 종료 후보는 `(user_id,data_generation,ended_at DESC,id ASC)`의 비삭제 FINISHED 부분 인덱스, 수행은 실제 저장 조합·세션·완료 시각의 비삭제 부분 인덱스를 사용한다. 표준 운동 ID의 종목 FK와 제조사/부하 방식의 실제 조합을 확인한다. nullable 제조사와 부하 방식은 NULL 안전 동등 비교를 한다. query마다 전체 이력이나 단건 상세를 보내지 않고 일관된 읽기 snapshot에서 처리한다.
- 정상 없음에만 새 조합 중량 0kg 제안, 미존재 순번은 기존 루틴 반복 범위 평균/확정 기본값을 적용한다. 진행 중 현재 작업 중량·승인 중량·사용자 조작/복원값을 보호한다. 조회 실패와 늦은 응답은 계정/세대·조합·배치·필드 요청 차수로 격리한다. 기록 저장 확인/정정/삭제 뒤 관련 최근값 캐시를 무효화하고 새 사실을 미조작 필드에만 제공한다. `workout-history.ts`의 closed 전 페이지/상세 조회와 임시 후보, A-25의 공유 소비 제거를 함께 확인한다.
- **완료 기준.** 지연 FINISH, 동일 실제 종료, 동일 조합 다중 배치·동일 순번 없음, 더 최신 저장의 더 오래된 실제 운동, 정정/삭제·맨몸·무기록/실패를 검증한다. 사용자는 루틴 NEW 중량과 진행 반복이 다른 기존 정책을 따르며 편집값을 덮지 않음을 확인한다.

### CD-06A · 기록 검색과 홈·기록 공통 카드

**A-09·26.** CD-03B·04B 이후. CD-06B와 동일한 유효 수행 범위를 재사용한다. [기록 화면](../../../overload-pwa/docs/product/ui-ux.md#기록-탐색정정통계-연결) · [종료 목록 계약](../api/workout-sessions.md#종료-운동-목록--frontend-5d-최소-읽기-계약)

- `GET /workout-sessions/closed`는 `view=MONTH|RECENT_7_DAYS|ALL|SEARCH|RECENT_PERFORMED`를 받는다. MONTH는 `month=YYYY-MM`의 `workoutDate`, RECENT_7_DAYS는 서버 Clock 기준 현재 일정 시간대 오늘 포함 7일의 **종료일**을 사용한다. 일정 시간대가 미설정이면 RECENT_7_DAYS에서 받은 검증된 브라우저 `timeZone:IANA`를 사용한다. 휴식일/자정 이후 종료와 일광절약시간은 현지 날짜 경계를 UTC 반열림 범위로 해석한다. ALL·SEARCH·RECENT_PERFORMED는 전 기간이다. SEARCH에만 `searchBy=ROUTINE|EXERCISE,q,match?:EXACT|CONTAINS`를 받으며 선택 월과 결합 요청은 400이다. 검색어는 trim·NFKC·공백/대소문자 정규화, 1~100자다. 기반 이름은 당시 루틴/실제 웨이트·유산소 종목명이며 검색은 일치하는 세션을 한 번 반환한다. 루틴 계획에만 있거나 삭제된 실제 종목은 검색 근거가 될 수 없다.
- 비삭제 FINISHED/AUTO_CLOSED를 리스트 대상으로 한다. RECENT_PERFORMED와 EXERCISE 검색에는 미삭제 실제 웨이트 완료 또는 COMPLETED 유산소 실적이 필요하다. 날짜/정렬의 `recordOrderAt=endedAt ?? closedAt`은 AUTO_CLOSED 목록 귀속에만 종료 처리 시각을 쓰는 정렬 키다. 시간 집계/최근값/Benchmark의 실제 종료에는 사용하지 않는다. `recordOrderAt DESC,id DESC` 키셋, `limit` 1~50 기본 20, 홈은 limit=3. `cursor`는 동일 조회 조건·시간대·계정/세대 및 pair를 묶은 opaque cursor이고 다른 필터·범위와 섞지 않는다. 매 페이지 필터를 먼저 적용한 뒤 limit+1을 읽는다.
- `{userId,dataGeneration,range:{fromDate:LocalDate|null,toDateExclusive:LocalDate|null,dateBasis:WORKOUT_DATE|RECORD_END_DATE|null,timeZone:IANA|null},sessions:[Summary],nextCursor:string|null}`. `Summary={id,version,routineId:UUID|null,routineName,status,startedAt,endedAt:Instant|null,closedAt,workoutDate,recordDate,displayTimeZone,achievement,timing}`. `recordDate`는 RECENT_7_DAYS는 일정 시간대 종료일, 다른 방식은 운동 시작일 귀속이다. 카드 시각은 기존 화면별 시간대/날짜 표현을 따른다. SEARCH는 `suggestions:[{name:string}]`으로 매칭 이름 제안(중복 제거, 이름·ID 안정순, 최대 20개)을 같은 필터의 서버 집합에서 제공한다. 제안 선택 시 `match=EXACT`를 사용하며 직접 입력은 CONTAINS다. 제안과 세션 페이지는 서로의 limit에 의존하지 않는다.
- `workout_sessions` 비삭제 종료의 `(user_id,data_generation,(coalesce(ended_at,closed_at)) DESC,id DESC)`, 월/통계의 `(user_id,data_generation,workout_date,id)` 부분 인덱스를 사용한다. 기존 계획/종목 라벨을 서버의 동일 정규화로 검색한다. 수행·이름 매칭은 EXISTS와 페이지 세션 ID 일괄 조회로 처리한다. V1에서는 기존 FK/index와 범위 제한부터 검증하고, 문자열 포함 검색 전용 인덱스는 대표 데이터의 계획/비용을 확인한 뒤 도입 여부를 판단한다. 각 페이지의 메타·요약은 동일 읽기 snapshot이다. 커서 사이의 정정·삭제는 기록 갱신 시 첫 페이지에서 재시작하고 페이지 결과는 ID로 중복 제거한다.
- 홈의 최대 3페이지 탐색 및 상세, RecordFeed 로드 범위 필터/상세 요청 및 검색 미지원 분기, 카드 시간/완료 대체 로직을 제거한다. 실제 상세 화면의 detail·changes는 유지한다. 확정 저장/정정/삭제 시 리스트·카드와 날짜 캐시를 무효화하고 기존 선택 월/검색 상태·명시 재시도·스크롤을 보존한다.
- **완료 기준.** 페이지 뒤 이름 검색, 실제 운동명과 계획에만 있는 운동, 동일 시각/복수 세션/월 경계/최근 일곱 날/자동 종료 순서, 정정·삭제 뒤 새 검색/목록과 타인·다른 세대 cursor를 검증한다. 사용자는 월→전체 기간 검색→해제의 월 복귀, 최근 7일·홈 세 건, 동일 카드의 상세 일치를 확인한다.

### CD-06B · 운동 현황 실제 후보·일별 추이와 성장 검색

**A-10·11·15.** CD-04A의 검수 분류와 CD-06A의 범위 원칙 이후. [Overview](../api/statistics.md) · [성장](../api/approved-weight-growth.md) · [승인 검색 UI](../../../overload-pwa/docs/product/Overload_UI_Decision_Log_v0.9.md#10182-화면별-펼침닫힘과-선택-범위)

- `GET /statistics/performed-exercises`는 `fromDate,toDateExclusive`를 쌍으로(1~366일, 생략 시 전체 유효 이력), `kind=WEIGHT|CARDIO|ALL`(기본 ALL), `groupBy=EXERCISE|COMBINATION`(기본 EXERCISE), `q,regionCode,limit,cursor`를 받는다. limit 1~50 기본 20. `{userId,dataGeneration,range,items:[{kind,standardExerciseId:UUID|null,name,aliases:[string],manufacturerId:UUID|null,loadType:null|LoadType,cardioActivityId:UUID|null,regionCode:null|Region,hasMuscleInfo:boolean,lastPerformedAt:Instant}],nextCursor}`. 세대 내 비삭제 종료의 실제 수행만 포함하고, 웨이트 실제 조합은 표준/제조사/부하 방식을 읽는다. 유산소는 확정 표준 UUID와 기록 설정을 쓰고, 표준 연결이 없는 유효 실제 기록은 유형·보존 라벨/기록 설정 기준의 식별 키로 제공한다. 표준 UUID를 추정하지 않는다. 후보의 전체 항목 식별자는 scope 안의 정확한 타입별 키이며 API가 opaque `key:string`으로 돌려준다. 정렬은 마지막 실제 수행 DESC, key ASC다.
- 운동 현황의 세트/총중량 운동 선택은 승인대로 해당 기간 WEIGHT 실제 후보만 조회한다. 유산소 실제 후보는 유산소 기록 공급에 재사용할 수 있다. 웨이트 전용 그래프에 유산소·조합 필터를 신규 노출하지 않는다. 이름/별칭/검수 부위로 필터하고 과거 비활성 기록과 미분류를 전체에 남긴다. 이름 후보는 이후 조회가 가능한 표준 ID 또는 실제 기록 키를 반환한다. 성장 `GET /statistics/growth/exercises`는 기존 period/timeZone·페이지를 유지하며 이름/별칭·검수 부위를 페이지 **전에** 적용한다. 응답에 `aliases,regionCode,hasMuscleInfo`를 추가한다. 기존 실제 웨이트 또는 공식 승인 사건 자격의 합집합을 보존하고 FRONT의 `lastPerformedAt` 강제 필터를 제거한다. 근육 정보 없는 자격 후보도 전체에 남기며 부위 검색에서는 검수 근거를 요구한다. 승인 배치 및 점 경로의 정렬·연결은 기존 계약대로다.
- `GET /statistics/trend?fromDate=DATE&toDateExclusive=DATE&dimension=ALL|EXERCISE|FRONT_BACK|PPL|REGION|MUSCLE&target=...`은 Overview와 동일한 현지 `workoutDate` 범위(1~366일)의 일별 실제 운동량이다. ALL은 target을 생략한다. EXERCISE/MUSCLE의 target은 UUID, 나머지는 승인 분류 코드다. 기간/대상/조합 오류 400, 선택 가능한 대상의 기간 내 실적 없음은 유효 빈 기간. `{userId,dataGeneration,range,dimension,target,days:[{date,completedSets:Counter,volumeKg:Decimal|null}],totals:{completedSets:Counter,volumeKg:Decimal|null}}`. 날짜 오름차순으로 모든 날짜, 별도 페이지 없음. 근육별 세트 지표는 해당 근육의 실제 참여 세트이며 주간 계획/통계가 보여 주는 자극 기여와 분리한다. 집계는 기존 ST-33~37의 실제 중량×반복 및 맨몸 추가 부하를 쓴다. 수행 없는 날은 카운트 0. 볼륨 산출 가능한 중량 근거가 없으면 null이고, 근거가 있는 기간의 무수행일은 시계열에서 0으로 표시할 수 있다. 명시 맨몸 0은 원본에 보존하며 맨몸 비부하만 있는 선택의 총중량 표시 규칙은 ST-36~37을 따른다.
- 현재 실제 행을 세션 FK와 날짜·scope로 읽고 동일 세트를 한 버킷에서 한 번 집계한다. 날짜/기간 조건을 먼저 적용하고 추이·후보 저장소를 중복 생성하지 않는다. 후보의 시간/조합 keyset과 참여/볼륨은 대표 데이터의 실행 계획으로 검증한다. 유효 저장·정정·삭제·승인 적용 후 영향 후보/추이/성장 캐시를 무효화하고 선택 값과 현재 조회 조건을 보존한다.
- **완료 기준.** 기간 일치, 데이터 없는 날짜, 비활성/누락 분류, alias와 부위 필터, 승인만 있는 후보/삭제 배치, 맨몸 0과 null·디로딩 실제 수행·같은 세트 중복 방지, 정정/삭제 이후 날짜와 합계를 검증한다. 사용자는 선택 종목·근육의 기간과 세트/총중량이 일관되고 공식 승인 이력은 별도로 연결됨을 확인한다.

### CD-06C · Overview와 홈 일정 조회

**A-08·11·15·26·35, 유지 A-28.** CD-03B·04A·04B 및 공통 기록 요약 뒤. [기존 Overview](../api/statistics.md) · [루틴·일정](../api/weekly-schedule.md)

- `GET /statistics/overview`의 기존 기간 쿼리와 계획/실제/일정 근거를 유지한다. `plannedDays[].achievement`에 CD-04B의 단일 세션·공식 분수·UI 상태를 추가하고, `statistics`에 CD-03B 공식 시간 합과 누락 수, `plannedGroups,actualGroups`에 CD-04A의 수준별 독립 집계를 공급한다. 기존 응답의 `cardioByKind`의 시간/거리·출처와 계획 시간 비교를 유지한다. 날짜·종목 조회는 같은 읽기 snapshot에서 필요한 행을 한 번 범위 공급하고 G3 상태·현재 실제 운동량·계획 분수를 독립적으로 산출한다.
- `GET /routines`의 요약 각 항목에 `scheduleSummary:{weightExerciseCount:int,cardioExerciseCount:int,plannedWeightSets:Counter,representativeExerciseNames:[string]}`를 넣어 홈 일정 선택/목록을 한 응답으로 채운다. 기존 이름·ID·태그·version·정렬을 유지한다. 집계는 현재 활성 배치로 계산하고 계정/세대·루틴 version으로 격리한다. 대표 운동명은 기존 표시와 같이 활성 웨이트→유산소의 배치 순서에서 최대 2개를 반환한다. 배정 요일은 이미 읽은 프리셋에서 얻는다. 오늘 기본 루틴과 새로 선택한 한 루틴만 상세를 읽고 최신 버전·유효 종목·서버 쓰기 보호를 확인한 뒤 START를 활성화한다. 기존 정보가 더 낮은 버전이면 다시 읽는다. START·활성 보호의 서버 계약 및 일괄 선택 UI를 유지한다.
- 저장 ACK·FINISH·논리 삭제·정정 이후 recordsRevision으로 Overview/기간/카드를 갱신한다. 주간 적용/순환, 루틴 편집, 데이터 세대/시간대 전환은 관련 일정/계획 캐시 키를 바꾼다. FRONT의 날짜별 판정 detail, 근육 집계를 위한 임시 조립, 모든 루틴 detail 선조회와 전용 로딩 상태·테스트를 제거한다. 정상 루틴 ID/version detail 캐시는 유지한다.
- **완료 기준.** 변경 전후 같은 규모의 루틴·세션으로 요청 수, 응답량, 관련 SQL 실행 계획/시간을 기록한다. 홈 초기·새로고침에서 루틴별 detail 팬아웃이 없고, Overview 날짜 표시가 별도 세션 상세를 요구하지 않는다. 사용자 승인 화면에서 계획/실제·✓△×·휴식/미확인, 이번 주 공식 시간, 최신 일정 편집이 일관되게 갱신돼야 한다.

### CD-07 · 기구 세팅 메모

**A-02.** CD-01의 조합 모델 이후 독립 진행 가능하다. [현행 대체 인벤토리](backend-a-inventory.md#front-대체제거-인벤토리)

- `GET/PUT /exercise-combination-memos/{exerciseId}`에 선택 query `manufacturerId=UUID,loadType=PLATE|STACK|DUMBBELL|BODYWEIGHT`를 쓰고 각 생략은 해당 값의 null이다. GET은 `{userId,dataGeneration,text:string|null,version:Counter,updatedAt:Instant|null}`. 미저장 시작은 null·0·null, 삭제는 null과 갱신된 version/시각이다. PUT은 `{dataGeneration,writerId:UUID,writerRevision:Counter,text:string|null}`, 같은 결과와 `outcome:APPLIED|CONFIRMED|SUPERSEDED`를 돌려준다. writerRevision은 1부터 증가한다. 줄바꿈을 보존하고 500 Unicode 코드포인트까지 받는다. 빈 내용/공백뿐인 내용은 삭제. FK와 종류 자격을 확인하되 사용 중인 저장 조합의 조회는 신규 선택 가능 여부와 분리한다.
- PostgreSQL의 `exercise_combination_memos`는 surrogate UUID PK, (user_id,data_generation) 복합 FK, 표준 운동·nullable 제조사 FK, nullable load_type 및 enum CHECK, `UNIQUE NULLS NOT DISTINCT(user_id,data_generation,exercise_id,manufacturer_id,load_type)`, `text NULL` 500자 CHECK, `version bigint`, `updated_at timestamptz`를 둔다. 사용자가 읽는 최신 원본은 조합당 한 행이다. 삭제 tombstone은 순서/유실 확인에만 남긴다. `exercise_combination_memo_writers`는 (memo_id,writer_id) PK/FK, 마지막 처리한 revision 및 정규 body hash를 저장한다. 모든 명령/버전이나 본문 이력은 저장하지 않는다.
- 최초 upsert와 memo 행 잠금 이후 순서를 확정한다. 같은 작성자 동일 revision/동일 본문은 중복 확인, 다른 본문은 409, 더 낮은 revision은 무효한 재전송으로 최신 응답만 반환한다. 유효한 새 revision은 서버 커밋 순으로 LWW를 적용하고 version을 한 번 올린다. 다른 기기가 앞서 저장했어도 나중에 커밋된 새 편집이 우선이다. 브라우저 시각은 사용하지 않는다. 삭제 뒤 오래된 동일 요청을 재전송해도 텍스트가 부활하지 않는다.
- 루틴·운동 진행은 하나의 계정/세대/조합별 IndexedDB 메모 문서를 공유한다. 입력 초안과 고정 중인 요청 및 최신 미전송 값 하나를 트랜잭션으로 보호하고 탭 간 같은 writer의 revision 발급을 직렬화한다. blur/이동/조합 변경 또는 동일 계정 재연결 시 전송한다. 고정 요청 ACK 전에는 다음 요청을 덮어 보낼 수 없다. 오프라인 화면·재로그인은 scope 확인 후 복원, 늦은 조회/ACK는 작성 중 더 최신 초안을 덮지 않는다. 로그아웃·다른 계정에는 접근을 차단한다. 승인·루틴 version·운동 snapshot과 독립인 메모 저장만 추가한다.
- 작성 중 메모 UI와 타이핑 상태를 유지하고 마운트 Map/운동 로컬 메모를 계정 원본으로 삼던 경로를 제거한다. 성공/실패·오프라인 상태와 마지막 유효 확인을 양 화면에서 공유한다.
- **완료 기준.** 두 기기 동시 수정/삭제, 커밋 뒤 응답 유실과 이전 요청, 여러 탭·조합 전환·계정 변경·오프라인 재연결, 500자·줄바꿈·빈 값이 일관돼야 한다. 사용자는 루틴에서 수정한 메모가 진행 화면과 다른 기기에 반영되고 실패 시 초안이 유지됨을 확인한다.

### CD-08 · 계정 휴식 시간·알림 설정

**A-20·21.** CD-01 공통 입력 검증 이후 독립 진행 가능하다. [현행 휴식 API](../api/workout-online-write.md) · [승인 알림 UX](../../../overload-pwa/docs/product/ui-ux.md#휴식-타이머-알림)

- 기존 `GET/PATCH /workout-settings`를 통합 계약으로 교체한다. GET/성공 PATCH는 `{userId,dataGeneration,version,rest:{reps1To5Seconds,reps6To10Seconds,reps11To12Seconds,reps13PlusSeconds},alerts:{visual,top,bottom,thresholdSeconds,endSound,middleSound,middleAtSeconds,volume}}`. 네 휴식값은 각 0~3,600 int, 신규 계정 기본 180/150/120/90. `visual:OFF|DIM|FLASH`, top/bottom/endSound/middleSound는 boolean, thresholdSeconds 3/5/10, middleAtSeconds 20/30/60, volume 0~100 int. 기존 FRONT 알림 기본값인 FLASH/상·하 ON/5초/종료음 ON/중간음 OFF/30초/볼륨 70을 초기값으로 채택한다. 방식 OFF와 보존된 세부 선택은 독립이다.
- PATCH는 `{dataGeneration,expectedVersion,rest?:Partial<Rest>,alerts?:Partial<Alerts>}`의 명시 변경만 받고 하나 이상 요구한다. 없는 키는 보존, null/범위 밖은 400. 계정→설정 행 잠금에서 scope/version을 대조한다. 같은 유효 값의 no-op은 버전 유지, 오래된 판본은 409와 GET 재검토로 처리한다. 저장 유실 후 최신 GET이 제출한 값과 일치하면 서버 확인을 표시하고 다른 값이면 사용자 초안을 보존해 다시 확인한다. 자동 재기준화해 덮어쓰지 않는다.
- `user_workout_settings`의 사용자 PK/FK를 사용한다. 세 구간 컬럼을 네 개 integer NOT NULL/DEFAULT/CHECK 컬럼으로 교체, `version bigint NOT NULL DEFAULT 0 CHECK (version>=0)` 추가. 알림 상태는 기존 행에 `visual text`, `top,bottom,end_sound,middle_sound boolean`, `threshold_seconds,middle_at_seconds,volume integer`를 각각 NOT NULL과 위 기본값/CHECK로 둔다. 신규 프로비저닝의 계정 생성과 설정 초기화는 한 트랜잭션이다.
- FRONT는 시작에서 현재 네 구간 정책을 보존하고 기존 기준인 계획 최대 반복으로 매핑한다. 진행 중 REST 앵커·예약 재생을 설정 조회 때문에 초기화하지 않는다. 기기 간 변경은 설정/운동 진입·온라인 복귀·명시 새로고침으로 읽는다. 오프라인은 동일 계정/세대의 마지막 성공 설정, 온라인 저장 실패는 기존 오류와 초안 보존을 적용한다. 브라우저 전용 알림은 마지막 동기화 캐시로 전환한다. 미리듣기/testMode·오디오 권한·활성 휴식/재생은 기기 상태다.
- **완료 기준.** 정확한 신규 계정 기본값과 5/6/10/11/12/13회 경계, 0/3,600초, 동시 PATCH/실패, 두 기기 조회·오프라인 캐시 및 재로그인, 타이머/오디오 미리보기를 검증한다. 사용자는 승인된 네 구간과 알림을 같은 계정의 다른 기기에서 확인한다.

### CD-09 · 로그인 기기와 미전송 보호 로그아웃

**A-38·41, 유지 A-29·31·33.** 먼저 기기 계약과 인증 세션 무효화를 구현하고, 그 뒤 같은 단위에서 FRONT 종료와 저장 결과를 연결한다. [JDBC 세션·회전](../engineering/security-session.md) · [FRONT 인증](../../../overload-pwa/docs/engineering/authentication.md) · [오프라인 보호](../../../overload-pwa/docs/product/Overload_UI_Decision_Log_v0.9.md#offline-workout-protection)

- 브라우저/PWA 인스턴스의 안정 UUID를 로그인 기기 ID로 쓴다. 기존 IndexedDB의 브라우저 UUID를 동일 인스턴스 식별에 재사용할 수 있다. 인증 세션의 기기 멤버십과 WorkoutSession의 편집 epoch·권한 검사는 독립이다. OTP 검증 성공 요청은 `deviceId:UUID`를 함께 받으며 Google 로그인 최초 진입은 `deviceId`를 기존 OAuth state와 서버 시작 세션에 묶는다. 콜백은 저장된 원본을 사용한다. 재인증/세션 회전은 원래 기기와 절대 만료를 승계한다. ID는 계정에 로그인한 브라우저의 라벨용 식별이며 인증 proof가 아니다.
- `GET /auth/devices`는 query/body 없이 `{userId,currentDeviceId,devices:[{deviceId,current:boolean,status:SIGNED_IN,os:string|null,browser:string|null,deviceType:DESKTOP|MOBILE|TABLET|null,loginStartedAt:Instant,lastAuthenticatedAt:Instant}]}`. 본인 계정의 유효 인증 세션을 deviceId별로 묶고 현재 기기 우선, 나머지 최근 인증 활동 DESC/UUID ASC다. 최신 인증 활동 행의 신뢰 가능한 브라우저 정보만 반환하고 모르는 값은 null이다. `loginStartedAt`은 그 기기에서 현재 유효한 로그인 중 가장 오래된 시작, 최근 시각은 서버 인증 필터가 확인한 최대 시각이다. 무제한 로그인 기기를 지원하며 상태는 유효 로그인 존재를 뜻한다. 인증된 목록을 한 번 읽고 실시간 온라인 상태·heartbeat·WebSocket은 두지 않는다.
- `POST /auth/devices/logout`는 CSRF와 `{scope:DEVICE|OTHERS|ALL,deviceId?:UUID}`를 받는다. DEVICE는 ID 필수며 자기 계정의 그 기기 모든 세션, OTHERS는 현재 기기 전부를 제외한 자기 계정, ALL은 현재 포함 자기 계정 전부다. 응답 `{userId,revokedDeviceCount:Counter,revokedSessionCount:Counter,currentSessionRevoked:boolean}`. 대상이 이미 없으면 0이며 타 계정의 존재를 노출하지 않는다. 멤버십을 무효화한 커밋 뒤 성공을 반환하고 현재 포함 시 쿠키·서버 인증을 정리한다. 기존 POST /auth/logout은 현재 세션만 무효화한다. 응답 유실 시 현재 인증 여부/기기 목록으로 확인하고 OTHERS/ALL을 자동 재전송해 새 로그인을 종료하지 않는다.
- `auth_device_sessions`는 서버가 부여한 로그인 인스턴스 UUID PK, `user_id uuid NOT NULL` FK, `device_id uuid NOT NULL`, `spring_session_primary_id char(36) UNIQUE NOT NULL` FK ON DELETE CASCADE, `login_started_at,last_authenticated_at timestamptz NOT NULL`, 확인 가능한 OS/browser/device_type nullable이다. `(user_id,device_id,last_authenticated_at DESC)`로 범위 조회한다. JDBC 저장과 새 멤버십 등록을 같은 인증 확정 경계에서 처리하고 principal·유효 절대 만료·현재 JDBC 세션과 일치하는 멤버십이 있을 때만 인증을 인정한다. 로그인·회전·무효화는 계정 단위 잠금과 동일 잠금 순서를 사용한다. 회전은 새 JDBC 행→멤버십 FK 이동→이전 행 삭제를 한 트랜잭션에서 수행한다. 선택 범위 JDBC 세션을 무효화·삭제하면 멤버십도 제거된다. 뒤늦은 인증 요청 저장은 멤버십을 생성하지 않아 종료된 인증을 되살릴 수 없다. 정상 만료의 JDBC 정리도 같은 FK를 사용한다. 목록·무효화는 인증 계정 수명에 속하며 운동 dataGeneration 리셋·인계를 트리거하지 않는다.
- 현재 기기를 종료하는 경로(일반/기기/전체)는 미전송 보호 UI를 통과한다. 로컬 유지 후 종료·취소를 유지한다. ‘동기화 후 로그아웃’은 동일 계정·세대의 ACTIVE 편집권 확인 뒤 최신 전체 확정 snapshot/기존 종료 의도가 있으면 해당 정상 FINISH의 서버 ACK를 확인한다. 현재 기기의 편집 잠금과 로컬 저장 전이를 사용해 탭 간 새 확정 쓰기를 직렬화한다. 고정 ACK가 최신 확정 revision과 일치하고 새 확정 쓰기가 없는지 종료 직전 확인하고 로그아웃 결과가 확정될 때까지 새 편집을 보류한다. 미확정 입력은 기존 로컬 정책에 따른다. 불일치/실패면 로그아웃을 중단하고 재시도하며 새 FINISH·인계를 만들지 않는다.
- 다른 기기의 원격 로그아웃은 해당 인증만 무효화한다. 다음 서버 요청에서 확인된 401을 받은 기기는 전송/화면 접근을 막고 동일 계정/세대의 미전송을 보존한다. 동일 계정 재로그인 후 실제 세션/epoch/권한이 계속 유효할 때만 로컬 복원·동기화한다. 다른 기기 인계 또는 FINISHED/AUTO_CLOSED 확인 뒤 무효 상태를 폐기한다. 다른 계정은 이전 원본에 접근할 수 없다. 기존 15초 운동 상태 조회·snapshot ACK·handoff·고정 요청을 활용하며 타 기기의 미전송을 강제 전송하지 않는다.
- **완료 기준.** 동일 기기의 복수 세션/회전, 브라우저 두 대·두 계정, DEVICE/OTHERS/ALL과 마지막 현재 세션, 만료 및 회전/원격 종료 경합·늦은 저장, CSRF와 비노출을 확인한다. ACTIVE/원격 401/동일 계정 복원, 인계/만료 뒤 폐기, ACK 실패 시 앱 유지와 정상 ACK 후 로그아웃을 검증한다. 사용자는 현재 기기와 다른 기기, 확인 가능한 정보·최근 인증 시각 및 승인된 로그아웃 흐름을 확인한다.

### CD-10 · 보호 미디어, 미사용 구조, 잔여 재현

**A-23·24·34.** CD-10A의 기술 검증은 독립 가능하다. CD-10B의 삭제는 사용처 확인 이후, CD-10C의 재현은 어느 단계든 진행할 수 있다. [현행 카탈로그·영상](../api/standard-exercise-catalog.md#get-apiv1standard-exercisesdemo-video) · [A-34 근거](backend-a-inventory.md#보류와-개선-후보)

| 작업 | 목표 계약·구조 및 FRONT 전환 | 집중 검증과 완료 기준 |
| --- | --- | --- |
| CD-10A · A-23 · 대체된 목표 | `GET /standard-exercises/{exerciseId}`의 현행 공개/선택 자격은 유지한다. 서버 플래그·회원 열람권·대표 출처 조건이 맞을 때만 `media:{kind:GIF,url:string}\|null`의 기존 동일 출처 보호 상대 경로를 제공한다. V32 대표 출처·V35 회원 권한과 Nginx→Spring 실제 파일 요청 재인가를 재사용한다. 목록에 외부 주소/파일 키를 추가하지 않는다. FRONT는 기술 플래그 안에서 상세만 연결하며 오류 시 기존 상세가 유지된다. 신규 DB 구조 없음. | 합성 파일로 권한 부여/회수, 대표 출처 변경·비활성/404·동일 출처·응답 `no-store`, Service Worker 비캐시를 확인한다. 정식 권리/주소와 운영 활성화 전에는 기본 비활성 상태를 유지한다. |
| CD-10B · A-24 | `GET /cardio-activities`의 지원 소비를 확인한 뒤 Controller/DTO/전용 계약·기대를 제거하고 FRONT는 `cardio-choices`를 유지한다. 여러 도메인이 참조하는 `cardio_activity_catalog`는 유지한다. `exercise_definitions`는 V17 이후 업무 참조가 없으나 격리 픽스처/테스트 소비가 확인된다. 외부 지원 소비·FK/뷰/시드·검수 도구 및 실제 적용 이력을 확인하고 폐기 전용 소비를 정리한 뒤 후속 migration으로 drop한다. 미연결 SettingsScreen/HealthPanel은 참조 확인 뒤 제거하고 공개 health를 유지한다. | 정식 소비 전환, FK/SQL 참조 감사, 새 격리 DB와 승인된 전환 경로, 현재 카탈로그·운동·인증의 데이터 세대 및 소유권 회귀를 검증한다. 독립 지원 소비가 확인되면 현행 지원 의무와 전환 범위를 설계 승인에 기록한다. |
| CD-10C · A-34 | 휴식일 선택 잠김+START 활성 및 과거 세션 저장 간헐 실패를 각각 재현한다. 실제 앱의 선택 날짜/적용 프리셋/보호 상태, START/스냅샷 결과 코드, 편집권·시각 경계·권한 확인 시점을 기존 요청 ID와 묶어 확인한다. 과거 A-32의 시각 경계 수정은 확인 기준이다. API/DB 및 버그 수정의 범위는 재현 원인이 확인된 경로로 한정한다. | 재현 시 최소 입력·상태 순서를 기록하고 기존 경계 회귀와 분리한 집중 테스트를 지정한다. 재현이 없으면 확인한 조건과 남은 재현 상태를 기록한다. 승인 화면에서 오늘/휴식일 보호와 정상 저장을 확인한다. |

## 5. 통합 순서와 변경 관리

| 최종 순서 | 작업 | 순서 근거와 경계 |
| --- | --- | --- |
| 1 | CD-01 | 검증과 조합/버전이 루틴·저장·정정·승인 변경의 선행이다. |
| 2 | CD-02 | A-13·37의 공식 불변 근거가 A-25 조회를 선행한다. 서버 공급·FRONT 교체 뒤 사후 재평가를 제거하고, 종료 복구 폐기는 독립 경로로 검증한다. |
| 3 | CD-03A → CD-03B | 실측의 타입/출처와 공식 시간은 분리해 검증한다. 시간은 실측과 병행 구현 가능하며 ST-19는 실측 계약을 사용한다. |
| 4 | CD-04A → CD-04B | A-15 검수 분류가 A-14 원슬롯이고 A-04 실측이 A-05 완료다. A-08 공식 시간과 함께 이후 카드/날짜 조회의 데이터 기반을 마친다. |
| 5 | CD-05 | 정확한 조합 초기값을 교체한다. 이 단계와 CD-02가 끝나면 공유 전체 이력 로더를 제거하고 남은 import/테스트를 확인한다. |
| 6 | CD-06A → CD-06B → CD-06C | 목록·공통 카드와 실제 후보/추이/주간 Overview를 분리한다. 공식 완료·시간·분류 준비 후 팬아웃을 제거하고 필요 측정과 회귀를 묶는다. |
| 7 | CD-07 | 공통 조합 모델 이후 독립이다. 자체 최신값·로컬 보호·멱등성을 검수한다. |
| 8 | CD-08 | 4구간·알림을 같은 계정 설정으로 전환한다. |
| 9 | CD-09 | 기기 세션을 먼저 연결하고 실제 ACK 연동 로그아웃을 검증한다. |
| 10 | CD-10A → CD-10B, CD-10C | 기술 미디어·정리·재현의 경계를 유지한다. 정식 미디어 결정과 무관하게 기술 검증 가능하다. 재현 조사는 조기 진행 가능하다. |

### 저장·배포 전환

- 적용된 V1~V37은 유지한다. 구현 순서에 따라 V38 이후 Flyway로 제약/컬럼 추가·전환, 불변 원본/파생 조회 인덱스 추가, 폐기 계약의 참조 제거와 drop을 수행한다. 작업 ID별 SQL의 실제 번호는 병합 순서에 따라 정한다. 필수 제약 추가·컬럼 삭제 전에 현재 사용자/계정 scope와 FK/뷰/테스트/운영 도구를 확인한다.
- 새 V1 계약은 목표 DTO와 IndexedDB 형식 하나를 사용한다. 미지원 이전 형식을 위해 신구 API/래퍼/이전 데이터 전용 fallback을 두지 않는다. 대상 DB의 제품 데이터에는 최초 평가·승인·수행/감사·현재 유효 로컬 원본이 안전한지 점검한다. 기존 유효 사실을 바탕으로 검증 가능한 파생 조회 근거만 채우고, 과거 완료/평가·측정/분류와 실제값을 만들어 내지 않는다. 값 손실/기존 값의 제약 위반이나 미전송 형식 전환이 생기면 적용 전에 대상별 정리/보존 절차를 승인받는다.
- 구현 완료 시 빈 격리 DB의 전체 Flyway와 대표 승인 fixture의 단계 전환, 제약·롤백/복원 수단, 정상 진입 경로의 API와 FRONT 소비·제거 경로를 확인한다. 실제 환경 적용과 Breaking API 전환은 저장소 기준 승인 범위다. 활성/미전송이 있는 환경에는 사전 안전 전환과 복원 확인을 적용한다. 승인 UI 이후 구현 단위별 API/엔지니어링 문서와 현황 갱신 규칙을 따른다. [테스트 환경](../engineering/test-environment.md) · [데이터 규칙](../database/schema.md) · [승인 기준](../../AGENTS.md#15-git-and-change-management)

## 6. A-01~41 추적 관계

‘개발’은 목표 설계에 포함됨을, ‘해결/유지’는 A단계 기준의 기존 기능을 뜻한다. 후자의 관련 작업에서는 공통 경로 회귀를 확인한다. [A단계 증거 및 상태](backend-a-inventory.md#보류와-개선-후보)

| 추적 | 처리 | 작업과 범위 |
| --- | --- | --- |
| A-01 | 개발 | CD-05 최근 유효 세션·배치·동일 순번 |
| A-02 | 개발 | CD-07 조합별 서버 메모·오프라인 |
| A-03 | 개발 | CD-01 완료 맨몸 추가 부하 필수 |
| A-04 | 개발 | CD-03A 유산소 목표·실측·정정 |
| A-05 | 개발 | CD-04B ST-19 최초 목표 완료 |
| A-06 | 개발 | CD-01 루틴 삭제/재정렬 409 |
| A-07 | 개발 | CD-01·03A·08 공통 경계값 |
| A-08 | 개발 | CD-03B·06A·06C 공식 시간·기간 집계 |
| A-09 | 개발 | CD-06A 서버 검색·페이지 |
| A-10 | 개발 | CD-06B 실제 수행 후보·성장 검색 |
| A-11 | 개발 | CD-06B·06C 선택 대상 일별 운동량 |
| A-12 | 개발 | CD-01 조합 변경 NEW |
| A-13 | 개발 | CD-02 공식 조합 변경 세션 제외 |
| A-14 | 개발 | CD-04B 대체 원슬롯 |
| A-15 | 개발 | CD-04A·06B·06C 네 독립 집계·주간 계획 |
| A-16 | 해결/유지 | CD-02 현재 V36 명시 승인 회귀 |
| A-17 | 해결/유지 | CD-02 공식 Benchmark 동률 |
| A-18 | 해결/유지 | CD-03B V37 관찰 웨이트 보호 |
| A-19 | 유지 | CD-03A 거리 실측·출처의 기존 원칙 |
| A-20 | 개발 | CD-08 휴식 4구간 |
| A-21 | 개발 | CD-08 계정 알림 |
| A-22 | 범위 제외 | G6 전용, 기존 공통 보호 회귀 |
| A-23 | 개발/운영 제외 | CD-10A 보호 미디어 기술 연동 |
| A-24 | 폐기 검증 | CD-10B 미사용 API/DB/FRONT |
| A-25 | 개발 | CD-02 봉인 Benchmark 조회 |
| A-26 | 개발 | CD-04B·06A·06C 날짜 결과/홈 카드 |
| A-27 | 범위 제외 | 디로딩 전용 통계·그래프, 일반 실제 포함 회귀 |
| A-28 | 해결/유지 | CD-04A·06C 다중 일정·자동 순환 |
| A-29 | 유지 | CD-09 기존 인증·재인증·연결 |
| A-30 | 해결/유지 | CD-02·03·04B 일괄 PATCH·감사 |
| A-31 | 해결/유지 | CD-03B·09 인계·현재 권한 복원 |
| A-32 | 해결/유지 | CD-03B·10C V37 시각 경계 |
| A-33 | 기존 폐기 유지 | CD-02·09 ACK/전체 snapshot 유지, 범용 운동 Outbox/feed 폐기 |
| A-34 | 재현 대기 | CD-10C 두 현상 개별 재현 |
| A-35 | 개발 | CD-06C 홈 루틴 일괄 요약 |
| A-36 | 폐기 | CD-02 종료 후 누락 복구 API 및 전용 로직 |
| A-37 | 개발/폐기 | CD-02 공식 종료 근거와 사후 재평가 제거 |
| A-38 | 개발 | CD-09 유효 로그인 기기/원격 무효화 |
| A-39 | 범위 제외 | 배포용 약관·개인정보·가입 정책 |
| A-40 | 범위 제외 | PWA 업데이트 실제 활성화 |
| A-41 | 개발 | CD-09 미전송 보호·ACK 후 로그아웃 |

## 7. 범위와 검증 한계

- 디로딩 G6·전용 API·그래프·통계·정책과 A-39·40, 외부 센서, 신규 시간 분석 화면, 승인되지 않은 UI는 별도 범위다. 일반 저장/완료/평가/집계 변경으로 영향을 받는 기존 디로딩 보호와 실제 수행 포함은 작업별 회귀에 넣는다.
- A-23의 정식 영상 제공·라이선스·운영 범위는 배포 단계의 사용자 결정이다. 현행 V2 PoC는 기본 비활성이다. A-34는 원인 미확인 상태의 재현 과제다.
- **C·D 구현 범위에서 신규 사용자 제품 정책 논의는 없다.** B단계의 확정 사항을 그대로 적용했다. 구현 전 설계 승인과 위험 작업별 승인, 범위 밖의 법적·미디어 운영 결정은 별도다.
- 이번에는 두 HEAD와 작업 트리, A단계 조사, 관련 공식 문서/소스·기존 테스트 경계 및 세 산출물의 링크·추적·의존성을 확인했다. 실제 API/DB 적용, Flyway 실행, 사용자 환경·실기기, 빌드/회귀·성능 측정은 구현 검증 범위다. 현행 구조의 팬아웃·반복 호출·후보 재평가는 소스 근거이며 SQL N+1·시간·비용을 실측 결과로 간주하지 않는다.
