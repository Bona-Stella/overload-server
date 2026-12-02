# BACKEND A단계 인벤토리

## 최종 기준과 조사 범위

2026-11-29 A-2·A-3 최종 인벤토리. FRONT `main`의 `9a1c20055be1e06def5e896c7a435abf029ba389`, BACKEND `main`의 `a6c1d8242a20ba893d00a66b27907aca44c853f3`를 기준으로 한다. A-1의 FRONT `d5974c6`·BACKEND `5a12b1c` 이후 차이를 조사했다. FRONT는 인계 `7df8c9c`, 기록 `bf069bb`, PWA·인증 `7e231cf` 통합과 최종 UI 승인 `1d95881`을 반영했다. BACKEND `a6c1d82`에 통합된 `c548dbb`는 문서만 변경했다. A-1의 미추적 두 문서는 착수 시 BACKEND 작업 트리에 있었고 FRONT 작업 트리는 깨끗했다. [최종 조사 보고서](backend-a-architecture-audit.md) · [FRONT 통합 승인](../../../overload-pwa/docs/product/Overload_UI_Decision_Log_v0.9.md#front-integration-final) · [BACKEND 개발 현황](../engineering/backend.md#11-현재-개발-현황)

A-29~31을 현재 흐름과 계약까지 조사했다. 일반 운동과 관련된 디로딩 공통 코드의 영향은 추적한다. 디로딩 G6·전용 API·그래프·통계·정책은 별도 후속이다. V1.0 배포 전 목표 계약에는 이전 스키마·데이터·API·메서드·FRONT 호출 구조를 위한 호환 어댑터·래퍼·병행 경로·분기를 두지 않는다. 현행 정책에서 업무 원본으로 쓰는 확정 수행·평가·승인·정정/감사 사실과 사용자 소유권, 현재 운동의 저장·복원·오프라인 안전은 보존 대상이다. 실제 데이터 변경과 적용된 Flyway 변경에는 별도 승인이 필요하다.

2026-11-29 B단계 추가 확정을 아래 추적 행에 반영했다. HTTP와 Flyway 표는 같은 HEAD의 현행 조사 결과다. 목표 DTO·스키마·제거 목록은 [C·D 통합 개발 설계](backend-cd-development-plan.md), 항목별 담당 작업은 [C·D 추적 관계](backend-cd-development-plan.md#6-a-0141-추적-관계)를 참조한다.

## HTTP API와 사용처

현재 HTTP 엔드포인트는 89개다. 운동 등 일반 매핑 62개와 인증·계정 27개를 합산했다. 인증은 Controller 애너테이션 25개 중 경로 두 개를 담은 Google 매핑을 펼친 26개와 Security 필터 logout 1개다. 공개 health와 내부 GIF 인가를 포함한다. 목표에 따라 폐기할 현행 매핑도 포함한다. 기능별 표의 기준 경로에 접미 경로를 붙인다. health 외 사용자 API는 기존 세션 principal을 사용하며, 사용자 소유 레코드는 현재 `dataGeneration`으로 범위를 제한한다. 변경 요청은 기존 CSRF·JSON 검증을 적용한다. 명시한 필터 외 query와 GET 본문을 거부하는 경로가 많으며, 컨트롤러와 각 계약이 예외를 정의한다. 문자열 Counter·decimal 정밀도와 개인정보 응답의 `no-store`를 후속 변경에서도 확인한다. [API 계약](../api/) · [공통 규칙](../engineering/backend.md#9-rest-api-설계-규칙)

### 루틴·일정·카탈로그·설정 — 23개

| HTTP | 입력 → 응답·조회 조건 | 서비스와 FRONT 사용처 |
| --- | --- | --- |
| GET `/api/v1/health` | 공개 상태, health 응답 | `HealthController`. 검수 health. FRONT의 HealthPanel API는 미연결 SettingsScreen에만 남아 있으며 운영 셸의 호출은 확인되지 않았다. |
| GET `/api/v1/routines` | 현재 세대 루틴 요약(ID·이름·버전·태그·생성일), 생성일 최신순 | `RoutineService.list`. `WorkoutApi.bootstrap/routines`, 홈·루틴 목록·프리셋 배정. |
| POST `/api/v1/routines` | 고정 루틴/배치 UUID·세대·이름·태그·웨이트/유산소 전체 배치 → 201 상세 | `RoutineRequests.Create` → `RoutineService`. 루틴 추가. 활성 표준 운동·장비·양의 세트 및 반복 범위 확인. |
| GET `/api/v1/routines/{id}` | UUID → 활성 웨이트/유산소 배치와 version | `RoutineService`. 루틴 상세·편집·일정 진입. |
| PUT `/api/v1/routines/{id}` | 세대·expectedVersion·NEW/EDIT/RESTORE 전체 배치·명시 승인 → 상세 | `RoutineService`. 루틴 저장과 승인. 생략된 활성 배치 논리 삭제. A-06·A-12. |
| DELETE `/api/v1/routines/{id}` | 세대·expectedVersion → 204 | `RoutineService`. 루틴 목록/상세 삭제. 배치·승인·수행 근거 보존. |
| GET `/api/v1/routines/{id}/removed-placements` | UUID → 논리 삭제된 배치 상세 | `RoutineService`. 제거 배치 조회·복원 편집. |
| GET `/api/v1/weekly-schedule` | 무쿼리 → 프리셋·배정·active/applied/schedule version·순환 상태 | `WeeklyScheduleService/Store`. 홈 요일, 루틴 일정, 주간 근육 계획 선택. |
| POST `/api/v1/weekly-schedule/presets` | 세대·일정 버전 → 201 일정 전체. 서버가 빈 프리셋 생성 | 같은 서비스. 루틴의 프리셋 추가. |
| PUT `/api/v1/weekly-schedule/presets/{id}/assignments` | 세대·일정/프리셋 버전·선택 시간대·월~일 dayOfWeek/routineId → 일정 전체 | 프리셋 편집과 활성 프리셋 계획 이력. |
| PUT `/api/v1/weekly-schedule/active` | 세대·대상 프리셋·일정 버전·선택 시간대 → 일정 전체 | 활성 전환. ACTIVE·G5 보호와 잠금 경계 적용. |
| PUT `/api/v1/weekly-schedule/presets/{id}/name` | 세대·일정/프리셋 버전·비공백 이름 → 일정 전체 | V31 이름 편집. |
| PUT `/api/v1/weekly-schedule/rotation` | 세대·일정 버전·선택 시간대·순환 설정 → 일정 전체 | 순환 포함과 실행 상태를 저장하고 다음 월요일 산정. |
| DELETE `/api/v1/weekly-schedule/presets/{id}` | 세대·일정/프리셋 버전 → 일정 전체 | 논리 삭제와 기존 적용 이력 보존. |
| GET `/api/v1/standard-exercises/search-data` | 무쿼리 → schemaVersion·신규 웨이트 선택 후보, 이름·별칭·근육 | `CatalogReadService`. 루틴·진행 운동 검색, 표시 보조. |
| GET `/api/v1/standard-exercises/catalog` | 무쿼리 → 공개 검수 목록과 표시 정보 | `CatalogReadService`. 설정의 운동 종목 탐색. 기록 가능 여부와 공개 조회 조건은 다르다. |
| GET `/api/v1/standard-exercises/{exerciseId}` | UUID → 근육·분할·장비·설명·선택 가능 여부 | `CatalogReadService`. 공개 운동 상세와 선택 정보. 상세 탭과 공유하는 경우에도 카탈로그 공개 자격을 적용한다. |
| GET `/api/v1/standard-exercises/cardio-choices` | 무쿼리 → 표준 UUID·활동 ID·기록 종류·이름·별칭 | `CatalogReadService`. 루틴·세션 유산소 선택. |
| GET `/api/v1/manufacturers` | 무쿼리 → 활성 제조사 목록 | `CatalogReadService`. bootstrap과 장비 선택. |
| GET `/api/v1/cardio-activities` | 무쿼리 → 활성 활동 설정 ID·이름·종류 | `CardioCatalogController`. 현 FRONT는 `cardio-choices`를 호출한다. 문서화된 별도 계약. A-24. |
| GET `/internal/media/exercise-gif/authorize` | Nginx 내부 인가 요청 → 전송 여부 | `ExerciseGifAuthorizationService`. UUID·대표 출처·회원별 허용 확인. FRONT는 내부 API 대신 미디어 URL을 요청한다. A-23. |
| GET `/api/v1/workout-settings` | 무쿼리 → 현재 세대와 휴식 3구간 초 | `WorkoutReadService`. bootstrap·휴식 설정·진행 운동. |
| PATCH `/api/v1/workout-settings` | `ChangeRest` 세대·3개 값 → `WorkoutSettingsResponse` | `WorkoutWriteService`. 휴식 설정 온라인 쓰기. 알림 효과 설정은 브라우저 저장. A-20·A-21. |

[루틴 계약](../api/routine-management.md) · [일정 계약](../api/weekly-schedule.md) · [카탈로그 계약](../api/standard-exercise-catalog.md) · [휴식 설정 계약](../api/workout-online-write.md) · [FRONT 운동 API](../../../overload-pwa/src/features/workout-online/api.ts) · [일정 API 소비](../../../overload-pwa/src/features/statistics/weekly-schedule.ts)

### 운동 세션 — 20개

기준 경로는 `/api/v1/workout-sessions`다. 세션 변경에 쓰는 version·epoch·revision은 역할이 다르다. body는 서버 요청 파서에서 세대, UUID, 시각, 정확한 필드 및 상태별 조건을 검증한다.

| HTTP 접미 경로 | 입력 → 응답·조회 조건 | 서비스와 FRONT 사용처 |
| --- | --- | --- |
| POST 기준 경로 | `Start` 고정 UUID·루틴 UUID·시작 기기·시각/날짜/시간대 → `Detail`, 201/동일 요청 200 | `WorkoutSessionService`. 홈 일반 시작과 로컬 START 확인. |
| GET `/active` | 무쿼리 → 현재 계정·세대와 ACTIVE `Detail` 또는 null | 같은 서비스. 홈 상태·일반 복원, 인계 전 재확인과 START 결과 확인에도 사용. |
| GET `/closed` | limit 1~50(기본 20), 쌍으로 제출하는 beforeClosedAt/beforeId → `ClosedPage` | 같은 서비스·Repository. `closedAt DESC, id DESC` 키셋. FRONT 20개씩, 홈 최근·기록 목록·초기값. 삭제 메타 포함, 포기 제외. A-01·A-09. |
| GET `/{id}` | UUID → `Detail`과 최초/적용 계획·현재 전체 수행 | 같은 서비스. 공통 조회·저장 확인·홈 최근·초기값·날짜 근거. 상세 데이터·인계 폴링·유실 확인에도 사용(15초 폴링 및 복귀). |
| PUT `/{id}/snapshot` | `Save` 세대·기기·epoch·localRevision·전체 확정 스냅샷 → `Ack` | `WorkoutSnapshotService`. 온라인 송신/재연결·중복 판정. |
| POST `/{id}/finish` | `Finish` 최종 전체 스냅샷·종료 시각 → `FinishAck` | 같은 서비스. 같은 원문 재시도/최초 평가·권고 봉인. |
| POST `/{id}/approval-resolutions` | 활성 승인 요청의 명시 선택·서버 문맥 → `Resolution` | 같은 서비스. 진행 중 PENDING 해결. |
| GET `/{id}/progress-assessment` | 무쿼리 → `ProgressAssessment` | `WorkoutRecordService/WorkoutAssessment`. 진행 잠정 안내. |
| GET `/{id}/weight-review` | 무쿼리 → `WorkoutReviewService.View` | `WorkoutReviewService`. 종료 요약의 봉인 권고/현재 승인 가능 상태. 기록 상세의 봉인 권고/승인 자료에도 사용. |
| POST `/{id}/weight-review-approvals` | 세대·세션 버전·선택 항목·최신 루틴 버전/승인값 → 같은 View | 같은 서비스. 명시 선택/전체 승인, 승인 사건과 중복 보호. |
| PATCH `/{id}/records` | 수행 정정·삭제 ID·expectedVersion → `WorkoutRecordData.Ack` | `WorkoutRecordService`. 종료 요약·상세에서 혼합 일괄 정정/세트 삭제에 사용. 한 version으로 감사 사건 그룹화. |
| POST `/{id}/recoveries` | 명시 복구할 수행·버전·원 문맥 → 같은 Ack | 같은 서비스. FRONT 소비 제거. 서버 매핑·전용 서비스 및 검증 폐기 후보 A-36. |
| DELETE `/{id}` | 세대·expectedVersion → 같은 Ack | 같은 서비스. 종료 기록 삭제 확인 및 목록·통계 갱신. |
| POST `/{id}/closed-approval-resolutions` | 종료된 PENDING 처리·현재 승인 문맥 → `ResolutionAck` | `WorkoutSnapshotService`. 현재 ClosedApproval의 KEEP_CURRENT/REAPPROVE. V36 일반 승인·사후 재평가와 별도. |
| GET `/{id}/assessment` | 무쿼리 → `Assessment` | `WorkoutRecordService`. 종료 화면은 호출하지 않는다. 진행 Benchmark 참고만 현재 평가의 실제 소비로 확인. A-37. |
| GET `/{id}/record-change-events` | 무쿼리 → `Changes`, 세션 변경 이력 | 같은 서비스. 종료 요약·상세 이력 및 쓰기 결과 대조. 과거 RECOVERED 사건 표시. |
| POST `/deload` | 고정 세션 UUID·세대·임시 계획/버전·운동 시작 근거 → `Detail` | `WorkoutSessionService`. 서버 구현, 운영 PWA G6 미연결. |
| GET `/deload/{period}` | 기간 UUID → 해당 기간의 (포기 제외) 세션 목록, 시작순 | 같은 서비스. G6 미연결. |
| POST `/{id}/abandon` | 세대·version·기기·epoch·revision·confirm → `Detail` | 같은 서비스. 디로딩 세션 포기·재개 조건, G6 미연결. |
| POST `/{id}/takeover` | 세대·기기·expectedWriterEpoch → `Detail` | 같은 서비스. 홈에서 명시 인계. 고정 요청과 재조회로 유실 확인, 새 epoch의 서버 확정 상태 복원. A-31. |

[세션 컨트롤러](../../src/main/java/com/overload/overload_server/workoutsession/WorkoutSessionController.java) · [세션 계약](../api/workout-sessions.md) · [FRONT WorkoutApi](../../../overload-pwa/src/features/workout-online/api.ts) · [로컬 보호](../../../overload-pwa/docs/engineering/frontend.md#12-진행-운동의-로컬-보호-및-복원)

### 통계·성장·디로딩 — 19개

| HTTP | 입력 → 응답·조회 조건 | 서비스와 FRONT 사용처 |
| --- | --- | --- |
| GET `/api/v1/statistics/overview` | fromDate/toDateExclusive 1~366일 → `StatisticsOverview`, 날짜·수행/계획·근육·유산소 합계 | `StatisticsService`. 홈/운동 현황·주간 근육 분석. 기간은 FRONT가 주·월 기준으로 계산. |
| GET `/api/v1/statistics/growth/exercises` | period/timeZone, q/groupCode/offset → 표준 운동 후보, 최근 수행/승인 | `GrowthService`. 성장 추적 검색의 `lastPerformedAt` 결과 사용. 50개 단위. |
| GET `/api/v1/statistics/growth/exercises/{standardId}` | UUID와 기간·시간대 → 운동과 배치/승인 요약 | 동일 서비스. 운동 선택 후 배치 선택. |
| GET `/api/v1/statistics/growth/exercises/{standardId}/placements/{placementId}` | 두 UUID·기간/시간대·offset → 해당 배치 승인 사건 | 동일 서비스. 100개 단위, 발생 시각/ID 최신순. 배치 계보와 논리 삭제 근거 유지. |
| GET `/api/v1/deload-analysis` | 무쿼리 → 분석 상태·주간 확정 값·추천 | `DeloadAnalysisService`. 홈 보호·추천 표시. |
| PUT `/api/v1/deload-analysis/settings` | 세대·설정 버전·enabled·timeZone → 분석 설정/상태 응답 | 동일 서비스. 서버 경로, 운영 PWA 쓰기 미연결. |
| GET `/api/v1/deload-periods/eligibility` | 무쿼리 → G5 시작 자격·실제 일반 수행·ACTIVE 여부·판정 근거 | `DeloadPeriodService`. G6 미연결. |
| GET `/api/v1/deload-periods/options` | 선택 presetId → 해당 편성 옵션·불가 근거 | 동일 서비스. G6 미연결. |
| GET `/api/v1/deload-periods/current` | 무쿼리 → 현재 기간 또는 null | 동일 서비스. 홈 일반 쓰기 보호에 사용. |
| GET `/api/v1/deload-periods/{period}` | UUID → 기간·임시 계획 | 동일 서비스. G6 상세 미연결. |
| GET `/api/v1/deload-periods/history` | offset → 현재 세대 기간 이력, closedAt/ID 내림차순, 최대 50개 | 동일 서비스. G6 미연결. |
| POST `/api/v1/deload-periods/preview` | 세대·원본 프리셋·편성 choice → 미리보기 | 동일 서비스. G6 미연결. |
| POST `/api/v1/deload-periods` | 세대·기간/방법·프리셋 및 최신 원본 근거 → 생성된 기간 | 동일 서비스. G6 미연결. |
| PUT `/api/v1/deload-periods/{period}/plans/{plan}` | UUID·버전·임시 계획 내용 → 변경 계획/기간 뷰 | `DeloadTemporaryPlans`. G6 미연결. |
| PUT `/api/v1/deload-periods/{period}/plans/{plan}/date` | UUID·버전·날짜 → 이동된 계획/기간 뷰 | 동일 서비스. G6 미연결. |
| DELETE `/api/v1/deload-periods/{period}/plans/{plan}` | UUID·버전 → 임시 계획 논리 삭제와 변경 뷰 | 동일 서비스. G6 미연결. |
| PUT `/api/v1/deload-periods/{period}/method` | 세대·기간 버전·새 편성 근거 → 적용 방법·계획 | 동일 서비스. G6 미연결. |
| POST `/api/v1/deload-periods/{period}/complete` | 세대·기간 버전 → 완료 기간과 일반 복귀 근거 | `DeloadPeriodLifecycle`. G6 미연결. |
| POST `/api/v1/deload-periods/{period}/cancel` | 세대·기간 버전 → 활동 전 취소 상태 | 동일 서비스. G6 미연결. |

[통계](../api/statistics.md) · [성장](../api/approved-weight-growth.md) · [G4](../api/deload-analysis.md) · [G5](../api/deload-periods.md) · [FRONT 실제 소비와 G6](../../../overload-pwa/docs/engineering/backend-ui-v0.9.md)

기존 문서의 `/api/v1/statistics`는 2A 기록이고 현재 매핑은 `/overview`다. 개인 운동 생성/이름 수정은 현행 차단 계약이다. 운영/외부 API는 PWA 호출 유무와 별개로 관리한다. [통계 과거 계약과 현행](../api/statistics.md) · [현행 쓰기 범위](../api/workout-online-write.md)

### 인증·계정 — 27개

| HTTP | 주요 입력 → 응답 | 서버·FRONT 소비 |
| --- | --- | --- |
| GET `/api/v1/auth/session` | 인증 → userId, 없으면 401 | AuthSessionController. 앱 부팅·세션 재확인·쓰기 계정 확인. 세대는 인증 응답과 별도로 업무 API에서 얻는다. |
| GET `/api/v1/auth/csrf` | 익명/인증 → headerName/token | CsrfController. 인증 포함 쓰기, 성공/회전/오류 후 새 토큰. |
| POST `/api/v1/auth/logout` | 현재 CSRF → 204 | SecurityConfiguration. 현재 브라우저 세션 무효화. PWA 초안 보존 확인 후 호출. |
| POST `/api/v1/auth/email-otp/request` | email → 202/challengeId | EmailOtpService. 로그인/가입, 재발송·시도·만료 제한은 서버. |
| POST `/api/v1/auth/email-otp/verify` | email/challengeId/code → 204 후 세션 재조회 | EmailOtpService/VerifiedSessionLogin. 명시 제출, 자동 재제출 방지. |
| GET `/oauth2/authorization/google` · GET `/login/oauth2/code/google` · GET `/auth/google/failure` | 로그인 이동·콜백·실패 | GoogleLoginController/보안 필터. 브라우저 이동, 실제 활성화 설정에 따름. |
| GET `/api/v1/auth/identities` | 본인 → 연결 수단 목록 | EmailReauthenticationController. 계정 설정 및 최소 한 수단 경계. |
| GET `/api/v1/auth/reauth/email/contact` | 본인 → 대표 재인증 이메일·등록 상태 | EmailReauthenticationService. 설정과 등록 절차. |
| POST `/api/v1/auth/reauth/email/request` · POST `/api/v1/auth/reauth/email/verify` | 대표 이메일 서버 결정·요청 / challengeId·code 검증 → 최신 세션 | EmailReauthenticationService. 민감 조작을 위한 동일 계정 검증. |
| POST `/api/v1/auth/reauth/email/registration/request` · POST `/api/v1/auth/reauth/email/registration/verify` · POST `/api/v1/auth/reauth/email/registration/cancel` | 후보 ID·코드 확인/취소 → 후보 및 연락처 상태 | 같은 서비스. 후보를 확정하기 전에 소유권 검증. |
| POST `/api/v1/auth/identities/email/link` · POST `/api/v1/auth/identities/email/unlink` | 서버 검증된 증명/해제 identityId | EmailIdentityService. 연결/해제 및 최근 재인증·마지막 수단 보호. |
| POST `/api/v1/auth/identities/google/unlink` | 해제 identityId | GoogleIdentityService. 같은 해제 보호와 이후 계정 재조회. |
| POST `/oauth2/reauth/google` · GET `/login/oauth2/code/google-reauth` · GET `/auth/google/reauth/failure` | 최근 Google 증명·콜백·실패 | 서버 선택적 재인증 경로. 운영 PWA의 대표 이메일 OTP 흐름과 구별. |
| POST `/oauth2/contact/google` · GET `/login/oauth2/code/google-contact` · GET `/auth/google/contact/failure` | Google 연락처 후보 설정·콜백·실패 | 대표 이메일 등록의 Google 신원 단계, 자체 OTP로 최종 확인. |
| POST `/oauth2/link/google` · GET `/login/oauth2/code/google-link` · GET `/auth/google/link/failure` | 연결 후보·콜백·실패 | 계정 설정 Google 연결, 최근 동일 계정 증명·충돌 방지. |

인증 실패 401, CSRF_INVALID와 ACCESS_DENIED 403을 구분한다. OAuth 시작·콜백/실패는 서버 기능 플래그·세션과 목적별 증명 범위가 있다. 설치/공개 문서·이메일 시안은 FRONT 자산이다. 로그인 기기 목록·원격 종료 API는 A-38, 배포용 가입/법적 문서는 A-39 참조. [FRONT 인증 연동](../../../overload-pwa/docs/engineering/authentication.md) · [서버 세션 계약](../engineering/security-session.md) · [OTP](../engineering/email-otp.md) · [계정 프로비저닝](../engineering/account-provisioning.md)

## 서비스·모듈과 데이터 흐름

| 패키지 | 책임과 저장소 | 경계 및 유지할 부분 |
| --- | --- | --- |
| `routine` | RoutineController → RoutineService/Requests/Responses → RoutineRepository/JPA + JDBC. WeeklyScheduleController → WeeklyScheduleService/Store·WorkoutCalendarRepository. | 사용자 행·세대·expectedVersion, 전체 배치/이력/승인 사건, 활성 적용 이력과 편집용 프리셋 분리. 소프트 삭제·순환과 G5 보호. |
| `workoutsession` | WorkoutSessionController → Session/Snapshot/Record/Review Service → Session/Snapshot Repository. InitialPlan·SnapshotData/Entities·RecordData·Assessment. WorkoutExpiryJob 처리. | START 사용자 락·ACTIVE 유일성, 저장 시 세션 락·epoch/revision/hash/출처, 동일 FINISH, 24시간 AUTO_CLOSED, 정정/복구와 최초 평가 보존. A-30·A-31의 최신 소비, A-36·A-37의 폐기/전환 추적. |
| `completion` · `statistics` | InitialPlanCompletion/ExactFraction → PlanningCalculator·G4 입력. StatisticsService → StatisticsRepository·PlanningRepository → StatisticsCalculator. GrowthService → GrowthRepository. DailyTrainingReviewJob/Service. | REPEATABLE_READ 조회, 실제 운동과 공식 달성/승인 추세를 분리. G3는 사실 존재/미수행·dirty 근거를 저장하고 G4 확정은 동일 완료 입력을 사용한다. |
| `deload` | Analysis/Period Controller → AnalysisService, PeriodService, TemporaryPlans, PeriodLifecycle → Analysis/Period/Weekly/Candidate Repository; PlanGenerator, WeeklyCandidates/Finalization/Policy. | 읽기·설정 버전, 주간 확정, 자격·시작 및 원본/임시 계획, 기간 종료·분석 epoch 재개. 일반 승인과 디로딩 실적 분리, G6 대기. |
| `catalog` | CatalogReadService/Responses·StandardCardioCatalog → 표준 운동/별칭/근육/제조사/출처 Repository. CatalogReviewService, ExerciseDbIntakeService, ExerciseMuscleService. | 공개/신규 선택/이미 저장된 참조 구별. 수집 후보 격리, 카탈로그 관리자 HTTP/UI는 승인 범위 밖. 내부 GIF 인가 유지. |
| `workout` · `workoutsettings` | WorkoutRead/Write Service → WorkoutOwnerRepository/UserWorkoutSettingsRepository → UserWorkoutSettings. | 휴식 3구간과 scope; 카탈로그나 운동 기록과 독립. |
| `persistence` · `health` · `http` | WorkoutPersistenceConfiguration·TransactionExecution, HealthController/Response, RequestIdConfiguration/Filter. 각 도메인의 Failure/Errors가 HTTP 에러를 매핑. | JPA+JDBC 동일 쓰기 경계, 읽기 snapshot과 rollback. RequestId/상태/구간 로깅과 공개 health. |
| `account` · `auth` · `security` | 계정·인증 원본·세션 principal·공통 HTTP 보호·가입 시 계정 초기화. | VerifiedSessionLogin 및 계정 프로비저닝이 기존 principal/쿠키/CSRF를 유지한다. 데이터 세대, 휴식/분석 초기값 및 GIF 권한의 전제. A-29·A-38·A-39. |

[서버 소스](../../src/main/java/com/overload/overload_server/) · [엔지니어링 규칙](../engineering/backend.md) · [테스트 환경](../engineering/test-environment.md)

## 물리 데이터 모델 — Flyway V1~V37 목표

SQL의 생성·삭제를 대조해 남는 기본 테이블은 42개다. 여기에는 Spring Session 2개가 포함되며 Flyway 자체 이력 테이블을 포함하면 43개다. `deload_analysis_contexts` 일반 뷰 1개가 별도다. 아래는 현행 소스의 테이블 전체와 조사의 핵심 컬럼·제약이다. 전체 컬럼의 타입·기본값·FK·인덱스는 [스키마 설계서](../database/schema.md)와 [ERD](../database/erd.md)를 참조한다. 설계서의 V31 실측 컬럼/인덱스 수는 V37 실측값으로 사용하지 않았다. [Flyway SQL](../../src/main/resources/db/migration/)

| 테이블 | 주요 필드·제약·보존 |
| --- | --- |
| `users` | UUID PK·data_generation·생성 시각. (id, generation)은 개인 운동 데이터 복합 소유 FK의 원본. 계정 수명과 인증 저장소는 A-29. |
| `auth_identities`, `user_reauthentication_emails`, `reauth_email_candidates`, `google_identity_change_versions` | 계정·인증 참조. 연결 삭제/재인증/감사 정책은 A-29. |
| `email_otp_limits`, `email_otp_challenges`, `email_otp_login_claims`, `email_otp_rate_limits`, `spring_session`, `spring_session_attributes` | OTP 및 HTTP 세션 인프라. 운동 편집 epoch와 별개. A-29의 인증·접근 원본. |
| `user_workout_settings` | 사용자 PK/FK, 정수 휴식 초 3구간, 0 허용·계정 초기값. A-20·A-21. |
| `standard_exercise`, `exercise_alias`, `muscle`, `exercise_muscle`, `exercise_source` | 표준 UUID, 활성·두 검수, 기록 방식, nullable 관절·운동 분할. 별칭 정규화 키, 운동/근육과 PRIMARY 순번 유일성, 출처 FK/출처 ID. 근육 부위 연결과 검수된 운동 자체 부위는 구별. |
| `exercise_db_v1_candidate`, `exercise_gif_access` | V34 원본·검수 초안/상태 격리. V35 사용자 PK/FK와 부여 시각. 개인 수행의 도메인 저장에 포함되지 않는다. |
| `manufacturer`, `cardio_activity_catalog`, `exercise_definitions` | 장비 ID/활성, 활동 종류와 nullable 표준 UUID 연결, V17 교체 이전 정의의 잔존 테이블. 소스 소비 조사 A-24. |
| `routines`, `routine_weight_placements`, `routine_cardio_placements`, `routine_plan_history` | 사용자·세대·version과 deletedAt; 배치 소유 FK, 표준 운동/장비/활동, 웨이트 `NUMERIC(20,6)` 중량·정수 세트/반복, 유산소 시간/nullable 거리·강도·경사·저항. 각 종류의 활성 (routine, position) 부분 UNIQUE. 계획 이력 scope·시각 인덱스와 당시 JSON 스냅샷. |
| `weekly_schedule_presets`, `weekly_schedule_state`, `weekly_schedule_versions` | 배정·프리셋 버전·순환 포함, V31 nullable 비공백 이름. 계정·세대별 상태 및 next_rotation_at로 순환 대상을 찾고, 적용 시점/시간대/버전 이력은 별도 보존. |
| `workout_calendar_control`, `daily_training_assessments` | 시간대·일별 처리 커서, (user, generation, workout_date), 최초 MISS·dirty·revision·재시도 시각. V24 수행/종료 변경 트리거와 재검사 부분 인덱스. |
| `workout_sessions` | 계정/세대·루틴 또는 기간/임시 계획·시작일·시각·시간대·상태, 서버 closed_at·사용자 ended_at 구분, nullable 삭제/포기. START 근거·InitialPlan·AppliedPlan JSON, snapshot hash/revision·활동 시각. 한 사용자 ACTIVE 부분 UNIQUE·만료 인덱스·디로딩 임시 계획당 live UNIQUE. V36 최초 권고·V37 웨이트 시간 nullable JSON의 형태 및 종료 후 불변 트리거. |
| `session_exercises`, `performed_sets`, `cardio_results` | 소유·종류·세션 FK. 수행 시점 종목/장비/승인 문맥, ordinal·중량 `NUMERIC(20,6)`·반복·completedAt, 유산소 activeMs/timerMs·거리·nullable 평균 BPM·상태. 미삭제 세트 ordinal·유산소 당 결과 부분 UNIQUE, 세션 인덱스. V22 맨몸·V21 실제 측정 nullable JSON CHECK와 원본 0/null 구분. |
| `session_weight_approval_requests`, `progress_change_events`, `record_change_events` | 승인 요청·결과 및 version/배치 근거; V36 종료 확정은 종목당 부분 UNIQUE. 승인 사건은 배치와 당시 값·라벨 보존, 정정 이력은 전후 값·기록 시각·세션 인덱스. 취소/삭제를 기존 사실의 물리 소거로 처리하지 않는다. |
| `deload_analysis_versions`, `deload_weekly_assessments`, `deload_analysis_contexts` (뷰) | 버전·epoch·시간대·분수·확정 및 source revision, 뷰는 완료 기간 이후 resume_date를 계산한다. |
| `deload_periods`, `deload_temporary_plans` | 계정/세대 FK, 기간별 단일 ACTIVE, 원본 프리셋/버전·계획 사본/효과 시각, 임시 계획의 버전·논리 삭제·live position 유일성. 세션은 같은 계정/세대/기간의 계획을 참조하고 일반 승인 사건을 금지한다. |
| `flyway_schema_history` | Flyway 메타데이터. 적용 버전·체크섬·성공 상태, 실제 환경 적용은 별도 증거가 필요하다. |

V10의 범용 명령/동기화 테이블 3개는 제거됐다. V11~V24 운동·일정과 조회 근거, V25~V31 디로딩·다중 일정, V32~V35 카탈로그, V36~V37 봉인과 시간 변경은 각 시점의 보존 조건을 갖는다. 최신 목표에 맞춰 불필요한 레거시 구조와 NULL 분기를 정리할 수 있다. 실제 레코드에는 임의 값을 채우지 않으며 현재 요청의 멱등성과 실제 저장 사실은 지킨다. [Flyway 변경 이력](../database/schema.md#9-flyway-변경-이력) · [V36·V37](../database/schema.md#1차-개발의-저장-모델--v36v37)

## 보류와 개선 후보

A-1 ID를 유지했다. 상태는 최종 조사 기준의 제품·구현 차이다. 해결은 좁은 적용 범위를 뜻하며 A-2·A-3에서 기능을 실행해 검증했다는 뜻은 아니다. A-01·02·03·04·07·08·12·15·20·21의 기존 확정과 B단계의 A-01·04·20·37·38·41 추가 확정을 적용한다. [확정 정책](backend-a-architecture-audit.md#추가-확정-정책과-개발-경계) [FRONT 공식 보류](../../../overload-pwa/docs/engineering/frontend.md#front18-backend-followup) · [기록 상세 서버 후속](../engineering/backend.md#workout-record-server-follow-up) · [통계·추적 v1.4](../product/Overload_Statistics_and_Tracking_Design_Specification_v1.4.md)

| ID | 출처·상태 | 주 분류 · 관련 분류 | 증거·예상 영향과 검증 경계 |
| --- | --- | --- | --- |
| A-01 | 부분 구현 | 신규 공급 · 책임 이전 | 동일 사용자·현재 세대·표준 운동 ID/제조사/부하 방식의 정확한 조합. 실제 endedAt 기준 최신 유효 FINISHED, 삭제·AUTO_CLOSED 제외, 정정된 유효 사실 사용. 신규 중량의 마지막 유효 완료 세트와 최신 회차의 동일 순번 반복을 서버가 고른다. 동일 순번이 없으면 승인 초기값 정책을 적용하고 오래된 세트로 보충하지 않는다. 표시·입력 확정은 FRONT. 실제 종료 동률은 고정 세션 UUID 순, 같은 세션에서 동일 원배치 우선, 없으면 같은 조합의 마지막 유효 수행 배치를 사용한다. 서버 저장/정정 시각은 순서를 바꾸지 않는다. [CD-05](backend-cd-development-plan.md#cd-05--조합별-최근-수행과-숫자-초기값) [현재 이력 조회](https://github.com/Bona-Stella/overload-pwa/blob/9a1c20055be1e06def5e896c7a435abf029ba389/src/features/workout-online/workout-history.ts) |
| A-02 | 미구현 | 신규 읽기/쓰기 · DB | 사용자·정확한 조합별 최신 메모 하나, 루틴 편집·운동 진행 공유. 최대 500자·줄바꿈 허용, 입력 종료 자동 저장, 빈 내용 삭제, 서버 반영 순서 최신값, 기기 간 동기화. 실패/오프라인 수정은 보존해 복구 후 동기화하며 늦은 응답이 최신 초안을 덮지 않게 한다. 계정/세대 격리, 루틴 버전·승인·평가와 독립. 추가 관리 UI·이력은 범위 밖. 기존 온라인 전용 정책은 대체됐다. [현재 메모](../../../overload-pwa/src/features/workout-online/CombinationMemo.tsx) |
| A-03 | 부분 구현 | 로직 · DB | 완료 BODYWEIGHT 세트의 추가 중량 필수, 기본 0kg, 0~1,000kg. 음수와 완료 NULL 거부를 서버·DB에서 강제한다. V22는 선택 필드를 수용하고 NULL 체계를 제공한다. 이전 데이터 전용 fallback은 정리 후보. 완료 세트 정정과 볼륨 합계의 값·정밀도를 확인한다. [V22 계약](../api/bodyweight-additional-load.md) |
| A-04 | 부분 구현 | API · 검증/DB | 시간·거리·속도/페이스·경사·저항·심박수·케이던스 중 승인 범위를 운동 유형별로 반영한다. 목표와 실측 분리, 미측정 NULL, 임시 속도/목표값의 실측 승격 금지, 시간·거리·속도·페이스 관계와 출처 보존. 운영 목표는 시간/거리/속도 또는 페이스/러닝머신 경사/자전거 저항, BPM·케이던스 범위는 승인 Preview의 BPM·SPM/RPM. 실제는 시간/거리/속도/평균 BPM 구현, 러닝머신 실제 경사 저장 미지원. B단계 상한은 시간 24시간·거리 500km·속도 100km/h·페이스 60분/km·경사 50%·저항 100·심박수 250BPM·케이던스 300SPM/RPM이다. 기존 최솟값/정밀도·유형별 허용·min≤max를 유지하며 미승인 입력과 외부 센서는 제외한다. [CD-03A](backend-cd-development-plan.md#cd-03a--유산소-목표실측정정) [실측 입력](../../../overload-pwa/src/features/workout-online/CardioActualFields.tsx) · [Preview](../../../overload-pwa/docs/tasks/front-18-5-3-final-refinement.md#목표-심박수케이던스-지원-조사) · [V21](../api/cardio-actual-measurements.md) |
| A-05 | 기존 · 부분 구현 | 비즈니스 로직 개선 | ST-19/3-1. 서버 `InitialPlanCompletion`은 목표 거리 있고 실제 null이면 unknown, `PlanningCalculator`·G4 `DeloadCandidateCalculator`에 전파된다. FRONT 홈 날짜/부분 인정과 종료 요약의 분모도 통일 필요. G3 PERFORMED는 실적 존재이므로 완료로 대체하지 않는다. 동일 날짜의 세션 합성 금지, 거리 있음의 AND, 별도 강도·시간/유효성 보호 필요. 기존 단위 테스트가 옛 거리 null 기대를 가진다. [판정 코드](../../src/main/java/com/overload/overload_server/completion/InitialPlanCompletion.java) · [통계](../api/statistics.md) · [G4](../api/deload-analysis.md) |
| A-06 | 기존 · 부분 구현 | 버그 수정 · DB 제약 관련 | 유산소 두 배치 중 마지막 삭제 시 기존 Spring 직접 409 재현. 현 HEAD의 `RoutineService`는 in-memory에서 삭제된 행을 stage 대상에서 제외하고 나머지 활성 최대값으로 임시 위치를 계산한다. 삭제 표시·임시 순번이 같은 flush여서 DB상 아직 활성인 삭제 행의 위치와 겹칠 수 있다. 활성 위치 부분 UNIQUE, 재정렬·복원·계획 이력·승인 원자성을 함께 검증. 현재 HEAD에서 재현 실행은 생략했다. [저장 코드](../../src/main/java/com/overload/overload_server/routine/RoutineService.java#L144) · [V11](../../src/main/resources/db/migration/V11__create_routine_management.sql#L65) |
| A-07 | 미구현 | 공통 검증 | 중량 최대 1,000kg, 반복 999회, 세트 100개, 휴식 3,600초. FRONT/BACKEND 동일 범위, 서버 최종 검사, 입력별 기존 최솟값과 승인 정밀도 유지, 임의 잘라내기 금지. 범위 공급 API와 레거시 값 분기는 불필요. 서버의 현재 루틴/스냅샷/정정/승인·휴식 입력을 함께 확인한다. [루틴](../api/routine-management.md) · [세션](../api/workout-sessions.md) · [휴식](../api/workout-online-write.md) |
| A-08 | 부분 구현 | 시간 모델 · API/집계 | 공식 전체 시간은 시작부터 수행·휴식·이동·준비와 진행 중 백그라운드/단절을 누적하고 모든 운동 완료 뒤 대기를 제외하며 추가·재개 시 다시 누적. 실제 startedAt/endedAt과 분리하고 AUTO_CLOSED 처리 시각은 실측이 아니다. 세트별 진행·휴식·이동/준비·유산소 실제 시간·완료 대기를 저장할 근거로 검토한다. 웨이트 세트 중 좌측은 모든 종목의 누적 웨이트 실제 시간(현재 세트 포함), 우측은 현재 세트, 그 외 좌측은 전체·우측은 상태별 기존 값. 유산소는 기존 탭, 내부 전체 누적 지속. 웨이트 누적은 원 구간에서 계산, 카드·상세·주간 합계 동일 기준, 신규 분석 화면 제외. 현행 로컬 완료 대기·V37·endedAt−startedAt의 차이를 검증하며 중복/미측정 구간을 임의 보완하지 않는다. [진행 시계](../../../overload-pwa/src/features/workout-local/session-clock.ts) · [현재 기록](../../../overload-pwa/src/features/workout-online/record-summary.ts) |
| A-09 | 기존 · 부분 구현 | 기존 API 개선 | 기록 월/최근 7일·전체 목록. 루틴명은 불러온 메타만 검색, 실제 운동명은 운영 미연결. closed는 시각/UUID 페이지뿐이고 정렬 시각과 운동일 귀속이 다르다. 최근 7일·월 범위·전체 검색에서 페이지/정렬·삭제·AUTO_CLOSED·동일 날짜 복수·정정 후 결과의 일관성이 필요하다. 전체 목록을 내려받는 방법은 정책과 다르다. [FRONT 기록 피드](../../../overload-pwa/src/features/history/RecordFeed.tsx) · [세션 계약](../api/workout-sessions.md) |
| A-10 | 기존 · 부분 구현 | 기존 API 개선 · 신규 API/조회 개선 검토 | 활동은 선택 기간 Overview의 양수 완료 웨이트, 성장 UI는 Growth 후보에서 lastPerformedAt이 있는 것만 표시한다. Growth는 기간 all·검색·offset을 지원하지만 표준 운동별 수행/승인 합집합이며 웨이트 전용이다. 서버 페이지 이후 FRONT 필터는 승인 전용 후보를 제외한다. 제품 10.18.5의 별칭·부위/근육 메타 및 근육 정보 없는 과거 운동 표시와 전체 유효 실제 종목/조합·유산소 포함 범위, 과거 비활성·정정·삭제와 인덱스/페이지 의미 확인 필요. A-09 세션 검색·A-01 최근값과 데이터 근거는 공유한다. [성장 계약](../api/approved-weight-growth.md) · [FRONT 후보 필터](../../../overload-pwa/src/features/statistics/GrowthPanel.tsx) |
| A-11 | 기존 · 미구현 | 기존 API 개선 · 신규 API/집계 검토 | 운동 현황의 선택 종목/분류/근육 일별 완료 세트·총중량. Overview는 전체 날짜 배열과 항목별 기간 합계를 반환하며 조합된 차원이 없다. 데이터 없는 날·NULL 총중량, 계획/실측 범위와 제조사별 집계의 후속 범위, 일반 운동 집계 변경이 기존 디로딩 실적에 미치는 영향만 검증한다(A-27). [통계 계약](../api/statistics.md) · [운동 현황](../../../overload-pwa/src/features/statistics/StatisticsPanel.tsx) |
| A-12 | 부분 구현 | 로직 · 루틴 | 표준 운동 ID·제조사·부하 방식 변경은 NEW, 기존 ID EDIT 요청은 서버에서 거부. 기존 승인·평가 계보 자동 승계 금지. 중량·세트·반복·순서는 기존 EDIT·승인 보호 적용. RESTORE는 기존 배치/조합의 복원 정책을 따르고 A-01/02는 새 조합으로 조회한다. RoutineForm과 서버/통합 테스트의 차이는 그대로 남아 있다. [루틴 계약](../api/routine-management.md) |
| A-13 | 기존 · 부분 구현 | 비즈니스 로직 개선 | 3-5 공식 평가. V36 권고는 조합 변경 시 전체를 제외하나 공식 `WorkoutAssessment.evaluate`와 comparison Context는 제조사/부하 조합 및 세션 전체 제외를 강제하지 않는다. V36 승인을 공식 평가와 혼합하지 않는다. 최초 종료 평가·Benchmark 입력과 일반 승인 문맥에서 검증한다. 사후 재평가는 A-37, 종료 복구는 A-36에서 정리한다. [평가 코드](../../src/main/java/com/overload/overload_server/workoutsession/WorkoutAssessment.java) · [세션 계약](../api/workout-sessions.md) |
| A-14 | 기존 · 미구현 | 비즈니스 로직 개선 · DB 근거 검토 | 3-5/ST-18/DL-08의 원슬롯 완료. 원래 sessionExerciseId에 묶인 `InitialPlanCompletion`에 대체 원슬롯 연결·검수 부위·첫 PRIMARY의 증거가 없다. 실제 대체 운동은 실제 집계에서 한 번만 센다. 분류 원본 A-15와 홈·통계·G4 재판정에 의존. [완료 코드](../../src/main/java/com/overload/overload_server/completion/InitialPlanCompletion.java) · [통계 v1.4](../product/Overload_Statistics_and_Tracking_Design_Specification_v1.4.md) |
| A-15 | 부분 구현 | 조회/집계 · 분류 근거 | 승인된 전면/후면·PPL·검수 운동 부위·세부 근육 독립 집계. 세부 근육 PRIMARY 1.0/SECONDARY 0.5 기여와 실제 참여를 구별한다. 선택 주간 일정의 계획, 당시 적용 일정 기반 과거 계획, 유효 실제 수행을 각각 계산한다. 현행 연결 근육 그룹은 검수 운동 부위 원본과 차이가 있다. A-14 원슬롯 판정의 분류 선행 근거. [통계](../api/statistics.md) · [일정](../api/weekly-schedule.md) |
| A-16 | 기존 · 해결 완료(일반 종료 요약) | 유지 | V36 봉인 GET·명시 승인 POST와 실제 `SavedWeightReview`가 존재한다. 현재 루틴 버전/승인값, 중복 및 불변 보존과 PENDING 처리 분리가 핵심이다. 과거 HTML의 일반 일괄 승인 미지원은 해당 종료 요약에 남지 않았다. 공식 제외는 A-13, 상세의 봉인 권고 연결도 확인했다(A-30). [V36 계약](../api/workout-sessions.md#종료-후-중량-검토와-명시-승인--v36) · [FRONT 종료 검토](../../../overload-pwa/src/features/workout-online/SavedWeightReview.tsx) |
| A-17 | 기존 · 해결 완료(동률 규칙) | 유지 | 3-2 Benchmark는 총 반복 내림차순, 실제 종료 최신, UUID 순. FRONT 참고와 서버 `benchmarkOrder`가 일치한다. 옛 동률 기존 유지 설명은 최신 정책으로 대체됐다. 초기값용 동률은 A-01 별도다. [평가](../../src/main/java/com/overload/overload_server/workoutsession/WorkoutAssessment.java) · [FRONT 참고](https://github.com/Bona-Stella/overload-pwa/blob/9a1c20055be1e06def5e896c7a435abf029ba389/src/features/workout-online/reference-reminder.ts) |
| A-18 | 기존 · 해결 완료(측정 구간) | 유지 | 3-3/V37: 보이는 웨이트 실제 구간, 누락/불완전 null, 종료 후 원본 불변. 준비/휴식·공식 전체 경과·동작 감지 확장과 범위가 다르다. 서버 HEAD는 구간 시각 보정 A-32도 포함한다. [V37 계약](../api/workout-sessions.md#웨이트-시간-구간--v37) |
| A-19 | 기존 · 기존 구현 존재 | 유지 | V21 실제 속도·시간 기반 거리, MANUAL/CALCULATED/미확인과 과거 null, 정정 시 값·출처 재검증, 종류별 통계 구현이 있다. 계획 속도/거리와 실측은 별도다. 확장 측정 A-04·달성 A-05와 보류 중복을 제거한다. [측정 계약](../api/cardio-actual-measurements.md) · [서버 계산과 검증](../../src/main/java/com/overload/overload_server/workoutsession/CardioMeasurements.java) |
| A-20 | 부분 구현 | 설정 API/DB | 4구간 휴식 0~3,600초를 A-21과 하나의 계정 API에 통합. 운영은 1~10/11~12/13회 이상 3구간, 승인 4열 Preview와 같은 1~5/6~10/11~12/13회 이상을 채택하며, B단계가 180/150/120/90초를 신규 계정 정식 기본값으로 확정했다. 기존 3구간 호환 경로는 폐기한다. [CD-08](backend-cd-development-plan.md#cd-08--계정-휴식-시간알림-설정) [운영 설정 UI](../../../overload-pwa/docs/product/ui-ux.md#휴식-타이머-알림) · [4열 Preview 코드](../../../overload-pwa/tests/fixtures/review/ControlFoundationPreview.tsx) |
| A-21 | 미구현 | A-20 API 통합 | 알림 ON/OFF와 방식(어둡게/위치별 깜빡임), 알림 시점, 종료음·중간음과 시점, 볼륨 등 승인 설정을 계정에 저장·기기 간 동기화. 오프라인은 마지막 동기화 설정 사용. 효과음 재생·타이머·미리듣기·오디오 권한과 활성 시연 상태는 FRONT 소유. [설정 UI](../../../overload-pwa/src/features/settings/RestAlertSettings.tsx) · [알림 상태](../../../overload-pwa/src/features/workout-flow/rest-alerts.ts) |
| A-22 | 범위 제외 | 별도 G6 후속 | 기존 G4/G5 서버와 홈 기간·분석/일반 쓰기 보호는 가동 경로. G6 전용 연동·API·정책은 별도. 일반 저장/완료/시간/정정을 바꿀 때 보호·분류·집계 회귀만 확인한다. [G6](../../../overload-pwa/docs/engineering/backend-ui-v0.9.md#g6-실제-연동-선행조건) |
| A-23 | 기존 · 부분 구현 | 기존 API 개선 검토 · 사용자 논의 | 표준 상세·V35 보호 GIF 내부 인가는 구현. 실제 대표 미디어 주소 전달과 권리·정식 제공, 캐시/HTTPS 등 운영 경계는 별도. 카탈로그 검수·데이터 적용 확인도 별도다. [표준 운동 인수인계](../engineering/standard-exercise-handoff.md#사용자-ui-연결과-후속-범위) |
| A-24 | 신규 · 기존 구현 존재 | 폐기 검토 | V17 이후 `exercise_definitions`에 대한 제품 Java 참조는 확인되지 않았다. `GET /cardio-activities`는 현행 문서·서버에 있고 FRONT는 `cardio-choices`를 쓴다. 둘은 별개 자산이다. V1.0 기준으로 폐기 후보. FK/SQL 도구·지원 소비·실제 적용 이력 확인 뒤 정리 범위를 결정한다. 미연결 SettingsScreen/HealthPanel은 FRONT 정리 후보이며 공개 서버 health를 사용하는 운영 검수는 유지한다. [V17](../../src/main/resources/db/migration/V17__connect_standard_exercises_to_workouts.sql) · [카탈로그 계약](../api/standard-exercise-catalog.md) |
| A-25 | 신규 · 기존 구현 존재 | 기존 API 개선 · 성능 검토 | 공식 Benchmark의 `finishedBefore`는 과거 FINISHED 세션 목록을 포함하고, set 조회는 UUID 배치로 묶지만 Java에서 각 후보를 재평가한다. 일반 진행 참고는 전체 이력 로드 완료 뒤 루틴 상세 1회+동일 루틴 세션별 `assessment`도 호출한다. A-37의 평가 불변 전환과 함께 후보 근거·비교 문맥을 정리한다. 후보 수·메모리·쿼리/종료 지연을 측정할 가치가 있다. 전체 이력 스캔 비용은 추정이다. [평가 코드](../../src/main/java/com/overload/overload_server/workoutsession/WorkoutAssessment.java) · [FRONT 참고 조회](../../../overload-pwa/src/features/workout-online/WorkoutWorkspace.tsx#L646) |
| A-26 | 기존 · 부분 구현 | 기존 API 개선 · 책임 이전 검토 | 홈/운동 현황의 날짜 표시는 Overview의 selectedSessionId와 실제 수행을 추가 조회해 공통 함수로 평가한다. 홈 최근 카드는 별도 최대 3페이지의 메타+상세 조회를 사용한다. 조회용 근거 축소나 재사용 가능성을 A-05·A-09 뒤에 비교한다. △는 공식 완료 입력이나 G3 상태와 별개. [통계 계약](../api/statistics.md) · [홈 최근 조회](../../../overload-pwa/src/features/home/recent.ts) · [날짜 판정](../../../overload-pwa/src/features/statistics/display-achievement.ts) |
| A-27 | 범위 제외 | 별도 디로딩 통계 후속 | 디로딩 전용 그래프/통계와 기간 표시는 후속. 일반 운동의 A-05·08·11·14·15 변경에서 기존 디로딩 실제 수행의 통계 포함과 공식 일반 평가·G4 근거 구별을 점검한다. [기존 범위](../../../overload-pwa/docs/product/Overload_UI_Decision_Log_v0.9.md#10186-운동량-추이와-디로딩-표시) |
| A-28 | 기존 · 해결 완료(다중 일정 서버/계정 연동) | 유지 | 과거 단일 일정의 다중 프리셋·자동 순환 보류는 V30/V31 서버/PWA에서 구현했다. 격리 PC 검증 이력과 최신 iPhone 검증 대기는 구별한다. 선택 프리셋의 분석 확장 A-15는 별도다. [일정 계약](../api/weekly-schedule.md) · [FRONT 일정 연결](../../../overload-pwa/docs/engineering/backend-ui-v0.9.md) |
| A-29 | 기존 구현 유지 | 인증 연동 · 설정 후속 | 이메일 OTP/Google 로그인·가입·최근 재인증 및 연결/해제의 서버 계약 유지. 시안과 /terms·/privacy 진입, 설치/업데이트 UI만 통합. 인증 사용자·동일 세대, 쿠키/재인증 회전, timeout 뒤 동일 계정 판정 범위를 유지한다. 기기 조회/원격 종료 A-38, 법적 문서/가입 제한 A-39, 업데이트 A-40. 명시 로그아웃은 로컬 초안 저장/접근 차단을 유지하며 동기화 후 로그아웃은 A-41. [FRONT 인증](../../../overload-pwa/docs/engineering/authentication.md) |
| A-30 | 해결 완료 | 일괄 정정·변경 이력 유지 | 최종 승인 UI가 기존 PATCH와 세션 버전 단위 이력을 연결했다. 종료 요약·상세는 detail/봉인 권고/승인/changes를 사용하며 현재 평가 조회를 제거했다. 종료 권고/승인 보호, 사후 실측 집계 재계산은 유지한다. 실제 경사 A-04, 1-3 폐기 A-36, 사후 서버 재평가 A-37은 별도. [상세 마감](../../../overload-pwa/docs/engineering/frontend.md#workout-record-detail-closeout) |
| A-31 | 해결 완료 | 인계·유효 진행 복원 유지 | 3-1/3-2 통합 인계, 고정 요청·기존 takeover·ACTIVE 확인, 새 epoch·서버 확정 상태로 복원, 이전 기기의 확인 후 폐기. 시각/시간의 서버 데이터 추가는 A-08, 종료 후 복구 폐기는 A-36. 인계 표시에서 타 기기 실시간 접속이나 OS·브라우저를 추정하지 않는다. [인계 FRONT](../../../overload-pwa/docs/engineering/frontend.md#workout-handoff-front-status) |
| A-32 | 기준 HEAD 반영 · 해결 완료(구간 시각 경계) | 유지 | `5a12b1c`의 웨이트 구간은 서버 현재 시각에 5초 허용치를 적용하고 FINISH 실제 종료 뒤 구간은 계속 차단한다. 경계 통합 테스트 소스를 확인했다. 일반 과거 저장 간헐 실패 전체의 원인 확정 근거는 아니다. [서비스](../../src/main/java/com/overload/overload_server/workoutsession/WorkoutSnapshotService.java) · [기존 테스트](../../src/test/java/com/overload/overload_server/workoutsession/WorkoutSessionIntegrationTests.java) |
| A-33 | 기존 정책 변경으로 불필요 | 유지 | V9 범용 운동 명령·Outbox/동기화 feed는 V10·Task 009에서 제거됐다. 현재 권한의 전체 확정 스냅샷과 로컬 원본의 ACK/복원을 유지한다. [Task 009](task-009-redesign-v1.0.md) · [DB 이력](../database/schema.md#9-flyway-변경-이력) |
| A-34 | 기존 · 재현 대기(원인 미확인) | 버그 수정 검토 | 5단계에 휴식일 루틴 선택 잠김과 START 활성의 동시 발생 및 과거 운동 저장 간헐 실패 기록이 있다. 6-5는 오늘만 루틴 선택·START 활성 정상 일부를 검증했다. A-32는 특정 시각 경계의 수정이다. 현재 공유 보호/쓰기 상태와 관련된 별도 재현이 필요하며 서버 결함이나 해결로 단정할 증거가 없다. [FRONT 5단계](../../../overload-pwa/docs/product/Overload_UI_Decision_Log_v0.9.md#front18-stage5-decision) · [6단계 검증](../../../overload-pwa/docs/engineering/frontend.md#front18-stage6) |
| A-35 | 신규 · 기존 구현 존재 | 기존 API 개선 · 성능 검토 | 홈 일정은 루틴 요약에서 배정 루틴을 우선 조회하고 나머지 전체 루틴도 최대 네 슬롯으로 읽는다. Map의 키는 루틴 ID와 version이므로 정상 재사용이 있다. 많은 루틴의 초기/새로고침에서 실제 요청 수·응답량을 측정하고 기존 목록/detail의 축소·재사용 가능성을 비교한다. 시연 문제나 서버 SQL N+1 판정 근거는 없다. [홈 데이터 로딩](../../../overload-pwa/src/features/home/load.ts) · [루틴 계약](../api/routine-management.md) |
| A-36 | 폐기 예정 | API/서비스 제거 | FRONT에서 누락 완료 수행 복구 UI·호출·이전 권한 사본 재사용은 제거됐다. 서버 POST recoveries, Recovery parser/DTO·recover/recoverContext·전용 분기·테스트·전용 ACK 필드 후보를 점검한다. 현재 정정/삭제·현재 감사 표시에 필요한 RECOVERED 자료, 공용 snapshot/동기화, 권한 및 24시간 처리와 정정 응답 유실 확인을 유지한다. [서버 후속](../engineering/backend.md#workout-record-server-follow-up) |
| A-37 | 부분 구현 | 평가 계약 전환 · 호출 제거 | 최초 FINISH 평가·봉인 권고 및 승인 사건을 고정. PATCH·삭제 후 실제 통계/달성만 갱신. 현 서버 GET assessment는 currentAssessment를 계산하고 공식 Benchmark도 과거 세션의 현재 세트를 재평가한다. 진행 FRONT reference-reminder가 currentAssessment를 전제로 해 즉시 endpoint 삭제는 동작을 끊는다. A-25와 공식 기준 조회를 교체한 뒤 사후 평가/FRONT 보조 상태 제거. 종료 당시 유효한 PENDING은 기존 공식 정책의 명시 해결을 유지한다. 중복·더 새 승인 덮어쓰기·이전 조합 적용을 막고, 사후 재평가에서 신규 권고나 승인 항목을 만들지 않는다. 기존 Benchmark 순위에 현재 실측 정정을 사용하지 않는다. [CD-02](backend-cd-development-plan.md#cd-02--공식-평가와-benchmark-전환-종료-복구-폐기) [서버 후속](../engineering/backend.md#workout-record-server-follow-up) · [활성 참고](https://github.com/Bona-Stella/overload-pwa/blob/9a1c20055be1e06def5e896c7a435abf029ba389/src/features/workout-online/reference-reminder.ts) |
| A-38 | 미구현 | 기기/원격 세션 API | 계정 UI의 기기 목록·상태·시각과 개별/다른/전체 로그아웃은 미연결. B단계는 브라우저/PWA UUID로 유효 인증 세션을 묶고 현재 기기, 확인 가능한 OS·브라우저·기기 유형, 최근 인증 활동을 제공하도록 확정했다. 기기 수 제한과 실시간 접속 추적 없이 개별/다른 모든/전체 로그아웃을 지원하며 운동 편집권은 독립이다. [CD-09](backend-cd-development-plan.md#cd-09--로그인-기기와-미전송-보호-로그아웃) [기기 연동 경계](../../../overload-pwa/docs/engineering/backend-ui-v0.9.md#로그인된-기기-관리-연동-경계) |
| A-39 | 범위 제외 | 배포 준비 | 공개 약관/개인정보 페이지 운영 본문은 준비 중, 미리보기는 검토용 예시다. 실제 동의, 가입 제한/사전 등록, 인증 두 방식의 공통 적용, 테스트 계정, OTP 이메일 배포본은 배포 준비에서 범위를 결정한다. 현행 가입 정책과 이메일 전송 계약은 유지. [PWA·인증 정책](../../../overload-pwa/docs/product/Overload_UI_Decision_Log_v0.9.md#pwa-auth-policy) |
| A-40 | 부분 구현 | PWA 후속 · 공통 안전 | 승인된 사용자가 선택하는 업데이트/활성화는 표준 waiting과 안전 종료 안내까지 구현되어 있다. 실제 적용·자동 재로드는 별도 FRONT 작업. 진행 운동·저장/인계·타 탭 상태 보호를 검증한다. 현재 hasPendingWorkoutWrites는 로컬 운동과 종료 쓰기를 읽으며 고정 인계는 별도 meta 경로와 ACTIVE 상태에 걸친다. 활성화 구현 시 함께 확인한다. 현재 새 BACKEND API 의무는 확인되지 않았다. [PWA 정책](../../../overload-pwa/docs/product/Overload_UI_Decision_Log_v0.9.md#pwa-auth-policy) · [worker](../../../overload-pwa/src/pwa/worker.js) |
| A-41 | 미구현 | 인증/운동 경계 | 동기화 후 로그아웃은 승인 연동 후속이다. 현재 모달은 현재 기기 보존 확인과 취소를 제공한다. 현재 기기의 동기화 후 종료는 동일 계정·세대·유효 편집권과 서버 ACK를 확인한다. 실패하면 종료를 중단한다. 원격 인증 무효화는 다음 통신에서 확인하며 미전송을 보호하고 동일 계정 재인증·권한 확인 뒤 복원한다. 인계/종료 확인 시 무효 사본을 폐기하고 다른 계정 접근 및 타 기기 강제 동기화를 차단한다. [CD-09](backend-cd-development-plan.md#cd-09--로그인-기기와-미전송-보호-로그아웃) [인증 문서](../../../overload-pwa/docs/engineering/authentication.md#유지하는-인증-정책과-공개-문서) |

## FRONT 대체·제거 인벤토리

각 행은 서버 구현과 FRONT 호출 교체, 임시 구현 제거, 해당 회귀 확인을 함께 진행하는 단위다. 현행 입력·실시간 표시와 현재의 오프라인 안전장치는 계속 검증한다.

| ID · 실제 위치 | 현행 의존 및 승인 근거 | 후속 서버 기능 → FRONT 교체·제거 | 집중 검증 |
| --- | --- | --- | --- |
| A-01 · [workout-history](https://github.com/Bona-Stella/overload-pwa/blob/9a1c20055be1e06def5e896c7a435abf029ba389/src/features/workout-online/workout-history.ts), [RoutineForm](../../../overload-pwa/src/features/workout-online/RoutineForm.tsx), [flow-data](../../../overload-pwa/src/features/workout-local/flow-data.ts) | 루틴·진행의 중량/이전 반복을 위해 전체 closed 커서·상세의 FINISHED 묶음과 조합 매칭을 사용한다. 실제 종료 시각·고정 UUID와 동일 배치 우선의 B단계 기준이 확정됐다. | 조합별 최신 유효 기록 공급 → 루틴 NEW와 진행 초기값을 단건/묶음 조회로 변경 → 초기값 전용 상세 순회·검색·조기 게시 상태와 그 테스트 제거. A-25/37 참고의 공유 의존도 함께 교체되면 전체 이력 로더를 제거할 수 있다. | 늦은 동기화, 동률, 동일 순번 없음, 삭제·정정·AUTO_CLOSED, 오류·초안 비덮어쓰기. |
| A-02 · [CombinationMemo](../../../overload-pwa/src/features/workout-online/CombinationMemo.tsx) | 마운트 Map과 미저장 안내. 이번 확정의 오프라인 복구 및 서버 LWW가 필요하다. | 최신 메모 읽기·저장·삭제와 순서/실패 확인 → 루틴/진행의 메모 로더/저장 연결 → 메모리만으로 공유 원본을 만들던 Map과 임시 안내/기대값 제거. 작성 중 초안과 미전송 보호는 유지. | 500자·줄바꿈, 빈 삭제, 오프라인 재연결, 계정 전환, 동시 기기와 오래된 응답. |
| A-04·05·08 · [CardioActualFields](../../../overload-pwa/src/features/workout-online/CardioActualFields.tsx), [record-summary](../../../overload-pwa/src/features/workout-online/record-summary.ts), [summary-data](../../../overload-pwa/src/features/workout-online/summary-data.ts), [session-clock](../../../overload-pwa/src/features/workout-local/session-clock.ts) | 실제 경사 제한 안내, 시간/속도→거리 파생, 최초/적용 계획에 따른 서로 다른 판정 및 경과식. | 승인 실측·완료 근거·공식 시간을 제공 → 요약·상세·카드·달성 표시 교체 → 미지원 안내와 기록 공식값을 대신한 경과/판정 분기·낡은 스냅샷 기대를 제거. 로컬 추정과 확정값, 타이머 실시간 표시·보존은 분리. | 실측 NULL·출처·정정, ST-19 거리 AND, 백그라운드/단절·완료 대기와 재개·인계·AUTO_CLOSED 측정. |
| A-09~11·15·26 · [RecordFeed](../../../overload-pwa/src/features/history/RecordFeed.tsx), [StatisticsPanel](../../../overload-pwa/src/features/statistics/StatisticsPanel.tsx), [Home 로딩](../../../overload-pwa/src/features/home/load.ts) | 로드 범위 필터/운동명 미지원, 기간 요약에서 후보 파생, 일별 보조 근거 상세 요청, 근육 계획 일부 조립. | 조회 범위/검색/분류·일별·선택 프리셋의 서버 결과 → 화면별 조건 전달 → 잘린 후보 필터/미지원 placeholder 및 대체용 상세 요청·테스트 제거. 조회 상태·페이지/화면 위치·공유 캐시는 유지. | 월/최근7일/전체, 날짜 귀속, 중복·비활성 종목, 정정 시 무효화, 세대 불일치. |
| A-20·21 · [RestSettings](../../../overload-pwa/src/features/settings/RestSettings.tsx), [알림 설정](../../../overload-pwa/src/features/settings/RestAlertSettings.tsx) | 고정 3구간·브라우저 알림 원본·4구간 합성 시연. | 계정 4구간·알림 통합 설정 → 운영의 휴식 선택기/Settings 교체 → 고정 3구간 상태·로컬 전용 원본과 테스트 갱신. 장비 오디오 권한·재생·미리보기 및 마지막 동기화 캐시 유지. | 0/3,600, 경계 반복, 여러 기기, 오프라인·권한 없는 재생. |
| A-25·37 · [WorkoutWorkspace](../../../overload-pwa/src/features/workout-online/WorkoutWorkspace.tsx#L623), [reference-reminder](https://github.com/Bona-Stella/overload-pwa/blob/9a1c20055be1e06def5e896c7a435abf029ba389/src/features/workout-online/reference-reminder.ts), [closed-controller](../../../overload-pwa/src/features/workout-online/closed-controller.ts) | 진행 참고가 동일 루틴별 currentAssessment를 읽고 비교한다. 종료 화면은 상세·이력과 봉인값을 이미 읽는다. | 공식 종료 근거 기반 Benchmark 조회 → 진행 참고를 교체하고 중복 평가 호출/DTO·닫힌 화면의 선택적 currentAssessment 상태 제거 → 서버의 과거 재평가 선택 폐기. progress-assessment·종료 명시 승인·변경 이력의 별도 계약 유지. | 동률, 배치 계보 변경, 과거 정정 전후 최초 평가/권고·승인 사건 불변, 현재 실제 통계는 변경. |
| A-36 · [WorkoutStore](../../../overload-pwa/src/features/workout-online/storage.ts), [세션 컨트롤러](../../src/main/java/com/overload/overload_server/workoutsession/WorkoutSessionController.java) | 종료/구권한 누락 수행 복구는 FRONT에 제거됨. | recoveries 및 전용 요청/응답·서비스·테스트 제거 후보. 공유 ACK 필드/감사 대조는 사용처 확인 뒤 정리. 신규 FRONT API 연결은 필요 없다. | 새 권한과 예전 원본 격리, AUTO_CLOSED 뒤 폐기, 현재 기록 읽기·정정·삭제, 기존 감사의 사실 표시와 멱등성. |
| A-38·41 · [SettingsMain](../../../overload-pwa/src/features/settings/SettingsMain.tsx), [인증 Controller](../../../overload-pwa/src/features/auth/controller.ts) | 기기 수/상태 미제공과 원격 종료 비활성, 동기화 후 로그아웃 미연결. | 확정된 인증 기기/종료 계약으로 계정 데이터를 연결하고 비활성 안내를 교체한다. 서버 ACK에 이어 현재 기기 로그아웃을 연결한다. 브라우저 실행 환경 자체의 표시와 현재 세대 격리는 유지. | 계정 단절/전환, 원격 종료, ACTIVE 로컬 저장, 마지막 로그인 수단과 세션 재인증. |

## 통합이 공통 경로에 미친 영향

| 통합 영역 | 확인된 호출·데이터 영향 | 결론이 달라진 항목 |
| --- | --- | --- |
| 로그인·PWA | 인증 transport는 START·FINISH·takeover·snapshot의 유실 가능 응답에서 도달 가능할 때 같은 세션을 재확인한다. 실제 단절·다른 계정은 다른 경계다. 일정은 응답에 계정 ID가 없어서 세션을 전후 확인한다. | 기존 계정/세대 범위를 A-01·02·09·10·21·23·26에서 계속 적용한다. PWA 활성화와 원격 종료는 A-38·40이며 신규 운동 전환 API의 근거는 없다. |
| 기록 상세 | 초기 detail/변경 이력을 버전으로 대조하고 차이가 나면 상세를 다시 읽는다. 이력 오류는 별도 표시하고 저장은 보호한다. 성공 후 `observeClosedRecord`와 recordsRevision으로 최근 운동·이력·통계의 읽기 키를 갱신한다. 서버에서 정정/삭제 후 유효 수행을 다시 집계한다. | A-16의 상세 권고 소비 확인. A-05·08·09·13·26의 공통 근거는 유지. A-25 평가 소비가 진행 운동에 남아 있어 A-37 선행. A-36으로 종료 복구 폐기가 분리됐다. |
| 세션 전환 | 홈의 명시 인계, 상세 폴링, 요청 유실 재조회. 새 epoch의 저장 근거를 버전과 함께 기록하고 무효 로컬 문서를 정리한다. 정상 진행 동일 권한의 재연결과 IndexedDB 보호는 유지한다. | A-08 장기 시간 모델에서 서버 확정까지만 새 epoch에 전달. A-18의 기존 구간·A-32의 시계 경계와 저장·종료 재시도의 구별 유지. A-34 과거 간헐 현상은 현재 재현 증거가 부족하다. |
| 변경 없는 주요 경로 | A-1 이후 BACKEND 실행 소스·Flyway 및 FRONT의 이력 선택 로더·record-summary·session-clock·홈·기록 목록·통계 모듈은 Git diff에서 그대로다. 공유 호출과 UI 재연결은 위에서 추적했다. | A-06·10·11·12·14·15·19·23·24·28·33·35의 구현 근거 및 두 HEAD에서 유지되는 조회 비용 후보를 재사용했다. |

A-2·A-3에서 검증한 것은 파일/매핑/호출 경로·문서·코드 비교다. 실제 Spring/DB·두 기기·실기기·성능은 신규 실행 검증 범위 밖이었다. [검증과 한계](backend-a-architecture-audit.md#검증과-한계)
