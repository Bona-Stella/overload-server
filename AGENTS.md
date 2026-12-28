# Overload — AGENTS.md

> Common Engineering Rules for AI Coding Agents
>
> Applies to: `overload-server`, `overload-pwa`
>
> Project: Overload — Weight Training Tracker
>
> Status: Active Engineering Guidelines

---

## 1. Purpose

이 문서는 Overload 프로젝트에서 AI 코딩 에이전트가
따라야 할 공통 개발 규칙과 작업 절차를 정의합니다.

AI 에이전트는 단순히 코드를 생성하는 것이 아니라,
기존 구조를 이해하고, 최신 확정 설계에 맞는 단순하고 명확한 구현으로 요구사항을 충족하며,
검증 가능한 결과를 제공해야 합니다.

모든 작업은 다음 원칙을 따릅니다.

**Understand → Plan → Implement → Verify → Review → Report**

### Core Principles

1. Correctness over convenience
2. Data integrity over implementation speed
3. Security by design
4. Simplicity over unnecessary abstraction
5. Consistency over personal preference
6. Maintainability over short-term optimization
7. Verified results over assumptions

---

## 2. Project Context

Overload는 웨이트 트레이닝 기록 및 관리 서비스입니다.

사용자는 운동 종목, 중량, 반복 횟수, 세트,
운동 루틴 및 운동 이력을 관리하고,
기록의 변화를 통해 운동 성과를 추적할 수 있습니다.

### Repositories

| Repository | Responsibility |
|:---|:---|
| `overload-server` | REST API 및 데이터 관리 |
| `overload-pwa` | 사용자 인터페이스 및 PWA |
| `overload-admin` | 관리자 화면. 서버의 관리자 API만 사용하며 버전과 배포가 PWA와 독립입니다. |
 
프론트엔드 저장소명은 `overload-pwa`이며,
`overload-app`은 해당 저장소의 `package.json`에 정의된 npm 프로젝트명입니다.
기술 문서에서 프론트엔드를 `overload-app`으로 지칭하는 경우에도
이 저장소를 의미하며, 별도 저장소로 간주하지 않습니다.

### Technology Direction

Backend:
- Java
- Spring Boot
- Spring Data JPA
- PostgreSQL

Frontend:
- React
- TypeScript
- Vite
- PWA

Communication:
- HTTPS
- REST API
- JSON

위 목록과 기술별 문서의 기술 스택은 개발 방향을 포함하며,
모든 기술이 현재 설치되거나 기능으로 구현되었다는 의미는 아닙니다.

- 현재 도입된 기술과 버전은 각 저장소의 빌드 설정, Lockfile,
  관련 설정 및 실제 구현을 확인하여 판단합니다.
- 아직 도입되지 않은 기술과 기능은 도입 예정 또는 검토 대상으로 구분합니다.
- 주석 처리된 의존성이나 문서의 사용 지침만으로 도입 완료로 판단하지 않습니다.
- 예정된 도구를 사용하기 위해 임의로 설치하지 않고,
  의존성 검토 및 사전 승인 기준을 적용합니다.

README에 작성된 예정 기능을
이미 구현된 기능으로 간주하지 않습니다.

---

## 3. Required Engineering Documents

새 작업은 이 문서에서 시작합니다. 작업 대상에 따라 [Frontend 개발 현황](../overload-pwa/docs/engineering/frontend.md#87-v09-적용-범위와-구현-상태)과 [Backend 개발 현황](../overload-server/docs/engineering/backend.md#11-현재-개발-현황)을 확인한 뒤 아래 표에서 해당 작업의 최신 확정 정책과 UI·API 계약을 고릅니다. 코드 변경 전에 해당 저장소의 [Frontend 개발 규칙](../overload-pwa/docs/engineering/frontend.md) 또는 [Backend 개발 규칙](../overload-server/docs/engineering/backend.md)을 적용합니다. 실제 Git HEAD와 작업 트리, 관련 구현·테스트를 확인하고 기존 작업을 보존합니다. 두 저장소가 연동되는 작업에서는 양쪽 Git 상태와 구현·계약을 함께 확인합니다.

표에서 작업에 해당하는 줄의 문서만 읽습니다. Decision Log와 Visual Theme Spec은 길어서 연결된 절만 찾아 읽습니다. 과거 장애와 측정은 [기록 문서](../overload-pwa/docs/engineering/records.md)에 요약되어 있으며 원인을 되짚을 때만 엽니다.

문서 참조는 두 저장소가 같은 상위 폴더에 있을 때 어느 쪽에서도 해석되도록 `../overload-pwa/…` 또는 `../overload-server/…` 형식으로 작성합니다. 상대 저장소나 근거 문서가 없으면 확인 범위를 보고합니다.

DB 구조를 확인해야 하는 작업에서는 [ERD](../overload-server/docs/database/erd.md)와 [DB 설계서](../overload-server/docs/database/schema.md)를 참고합니다. 스키마 변경은 [Flyway migration](../overload-server/src/main/resources/db/migration/), 클라이언트 통신은 [해당 API 계약](../overload-server/docs/api/)을 기준으로 합니다. 실제 DB 적용과 데이터 보호는 4.2절과 15절을 따릅니다.

| 작업 영역 | 현행 기준 |
|---|---|
| 최신 기능 정책·구현 경계 | [Decision Log 10.25절과 후속 결정](../overload-pwa/docs/product/Overload_UI_Decision_Log_v0.9.md#1025--2026-11-16-최신-정책-확정과-구현-경계), [현재 소스·검증 현황](../overload-pwa/docs/engineering/frontend.md#87-v09-적용-범위와-구현-상태)을 함께 확인합니다. 유산소 달성 판정은 [ST-19](../overload-server/docs/product/Overload_Statistics_and_Tracking_Design_Specification_v1.4.md#31-하루-종목-완료-기준)를 함께 확인합니다. 날짜별 승인·검수 결과는 해당 시점의 근거로 읽습니다. |
| 시작 화면·신규 회원 | [확정 제품 진입](../overload-pwa/docs/product/Overload_UI_Decision_Log_v0.9.md#work03-entry-decision), [PWA 세션 연동](../overload-pwa/docs/engineering/authentication.md#시작-화면과-인증-진입), [회원 생성](../overload-server/docs/engineering/account-provisioning.md)을 적용합니다. [홈의 첫 루틴 안내](../overload-pwa/docs/product/Overload_UI_Decision_Log_v0.9.md#work03-home-setup-decision)를 적용합니다. 공개 DEMO에는 온보딩을 제공하지 않습니다. |
| 사용 가이드 | [노출·종료·동기화 정책](../overload-pwa/docs/product/spotlight-guides.md)과 [서버 저장 계약](../overload-server/docs/api/guide-states.md)을 적용합니다. 일반 앱에서는 꺼 두었으며 공개는 별도 승인을 받습니다. 검수는 [첫 운동·사용 가이드 검수](../overload-pwa/scripts/review/ONBOARDING-PREVIEW.md)를 따릅니다. 공개 DEMO에는 제공하지 않습니다. |
| 화면 전환·조회 안정성 | 화면 전환·상태 관리·조회·캐시·복귀를 변경하기 전에 [Frontend 10.3절](../overload-pwa/docs/engineering/frontend.md#103-화면-전환)과 [전환 사례 및 회귀 검증](../overload-pwa/docs/engineering/screen-transitions.md)을 반드시 확인합니다. 목적지의 첫 표시가 준비될 때까지 기존 화면을 유지하고 대상 데이터와 선택을 함께 반영합니다. |
| 루틴 파일·운동 초기화·회원 탈퇴 | [루틴 파일](../overload-server/docs/api/routine-management.md#n03a-routine-file), [운동 데이터 초기화](../overload-server/docs/api/workout-reset.md), [회원 탈퇴](../overload-server/docs/api/account-withdrawal.md)를 적용합니다. 파일의 메모 복원, 운동 세대 변경, 계정과 세션의 영구 삭제에는 각각의 소유권·인증·데이터 보호 계약을 적용합니다. |
| 화면 구조·조작 | [UI/UX 적용 지점](../overload-pwa/docs/product/ui-ux.md)에서 화면별 구성과 동작을, 연결된 [Decision Log](../overload-pwa/docs/product/Overload_UI_Decision_Log_v0.9.md)에서 확정 결정과 변경 근거를 확인합니다. 다중 프리셋 UI는 [10.16절](../overload-pwa/docs/product/Overload_UI_Decision_Log_v0.9.md#1016--다중-주간-루틴-일정과-자동-순환)을 적용합니다. |
| 공통 UI·상태 전환 | [공통 UI·상태 전환 동작](../overload-pwa/docs/product/ui-ux.md#front18-common-ux)과 [현행 시각 규격](../overload-pwa/docs/product/Overload_UI_Visual_Theme_Spec_v0.9.md#front18-selection-dialog-visual)을 확인합니다. 공통 부품 변경 전 실제 사용처와 승인 예외를 대조하고, 기존 조작·입력·저장 보호를 검증합니다. 자동 검사, 격리 서버 검증, 실기기 결과를 각각 기록합니다. |
| 앱 새로고침·탭 재조회 | [10.49절 승인 결정](../overload-pwa/docs/product/Overload_UI_Decision_Log_v0.9.md#front18-refresh-decision), [탭 재조회와 전체 재로드](../overload-pwa/docs/engineering/frontend.md#front18-refresh-protection)을 확인합니다. 화면별 조작과 시각 규격은 승인 결정에서 연결된 해당 절을 적용합니다. |
| 숫자 입력·확정·정정 | [숫자 입력 정책](../overload-pwa/docs/product/Overload_UI_Decision_Log_v0.9.md#front18-stage7-decision), [공통 조작](../overload-pwa/docs/product/ui-ux.md#312-공통-숫자-입력), [시각 규격](../overload-pwa/docs/product/Overload_UI_Visual_Theme_Spec_v0.9.md#front18-value-state-visual)을 적용합니다. 화면 값·사용자 확정·서버 저장을 구별하고 실제 정밀도, 선택값 NULL 및 미조작 필드의 조회 갱신을 검증합니다. |
| 타이포그래피·아이콘·레이아웃 | [시각 규격](../overload-pwa/docs/product/Overload_UI_Visual_Theme_Spec_v0.9.md#front18-stage8-visual)과 [화면별 조작](../overload-pwa/docs/product/ui-ux.md#front18-stage8-ux)을 적용합니다. SVG 원본은 중앙 정의와 공통 렌더러를 사용합니다. 시각 규격을 공유해도 각 화면의 선택·조회·저장 상태는 독립적으로 보호하며 상태 전환 전후 조작 영역과 원본 정밀도를 검증합니다. |
| 시각 디자인·자산 | [Visual Theme Spec](../overload-pwa/docs/product/Overload_UI_Visual_Theme_Spec_v0.9.md)이 실제 Onyx 색상과 토큰을 소유합니다. 검색·선택은 [원본 6종](../overload-pwa/docs/product/assets/exercise-icons/README.md)을 32 CSS px로 표시합니다. |
| 주간 일정·자동 순환 | [주간 일정 계약](../overload-server/docs/api/weekly-schedule.md)이 적용·순환·복구·날짜 근거와 API의 기준입니다. 현행 계정별 프리셋 API를 적용합니다. |
| 휴식 타이머·알림 | [결정 10.17절](../overload-pwa/docs/product/Overload_UI_Decision_Log_v0.9.md#1017--휴식-타이머-시각효과음-알림), [계정 설정 API](../overload-server/docs/api/workout-online-write.md#patch-apiv1workout-settings), [타이머와 오디오 복귀](../overload-pwa/docs/engineering/frontend.md#t035-휴식-타이머-시각효과음-알림)를 적용합니다. 휴식 구간·알림 설정의 서버 저장과 PWA의 오디오 복귀는 각각 확인합니다. |
| 종료 요약·운동 기록 상세 정정 | [최종 승인](../overload-pwa/docs/product/Overload_UI_Decision_Log_v0.9.md#workout-record-detail-final), [화면 조작](../overload-pwa/docs/product/ui-ux.md#workout-record-batch-ux), [현황과 서버 경계](../overload-pwa/docs/engineering/frontend.md#87-v09-적용-범위와-구현-상태)를 적용합니다. |
| 일반 운동 통계·기록 | [통계·추적 v1.4](../overload-server/docs/product/Overload_Statistics_and_Tracking_Design_Specification_v1.4.md)와 [Overview](../overload-server/docs/api/statistics.md), [성장](../overload-server/docs/api/approved-weight-growth.md), [유산소 실제 측정](../overload-server/docs/api/cardio-actual-measurements.md), [맨몸 추가 부하](../overload-server/docs/api/bodyweight-additional-load.md) 중 관련 계약을 적용합니다. |
| 표준 운동·시연 영상 | [표준 운동 인수인계](../overload-server/docs/engineering/standard-exercise-handoff.md)와 [카탈로그 API](../overload-server/docs/api/standard-exercise-catalog.md), [시연 영상 API](../overload-server/docs/api/standard-exercise-catalog.md#get-apiv1standard-exercisesdemo-video)를 확인합니다. 운동 정보 조회와 신규 선택 가능 여부를 구분합니다. 개발자가 코드·내부 서비스·검증된 SQL로 카탈로그 데이터를 관리합니다. 승인된 시연에는 ExerciseDB V2 MP4 PoC의 대상 운동·계정 권한·일별 및 월별 한도를 적용합니다. 서버 검증은 공급자 대역과 격리 DB를 사용하며, 보호 미디어는 Service Worker 캐시에서 제외합니다. 관리자 앱에서는 카탈로그를 수정하지 않습니다. |
| 디로딩 | 정책은 [v1.8](../overload-pwa/docs/product/Overload_Deloading_Design_Specification_v1.8.md), 서버 계약은 [분석](../overload-server/docs/api/deload-analysis.md)·[기간과 임시 계획](../overload-server/docs/api/deload-periods.md)·[디로딩 세션](../overload-server/docs/api/workout-sessions.md#g5-2-디로딩-세션), 화면은 [PWA 연동 지침](../overload-pwa/docs/engineering/backend-ui-v0.9.md)을 적용합니다. 디로딩은 같은 앱과 디자인 시스템의 한 모드입니다. 일반 UI가 있는 영역은 [실제 공통 컴포넌트](../overload-pwa/docs/engineering/frontend.md#deload-shared-ui)를 사용하고 테마·데이터·기능 및 권한 차이만 반영합니다. 재사용 가능한 영역의 디자인 결정은 기존 승인을 따릅니다. 테마와 쓰기 권한을 구분하고 전환 중 입력·타이머와 편집권을 보존합니다. 분석 분수와 시작 자격은 서버 응답을 사용합니다. 서버가 예약 UUID로 판정한 TEST 두 계정에는 디로딩 서비스 자격 예외와 표시용 누적 6/8주를 적용합니다. 진행 운동·실제 수행·소유권·세대·동시 전이는 공통으로 보호합니다. 화면은 `displayWeeks`를 사용하며 실제 분석과 추천은 기존 서버 계산을 사용합니다. |
| 루틴·세션 쓰기·오프라인 보호 | [오프라인 운동 데이터 보호 정책](../overload-pwa/docs/product/Overload_UI_Decision_Log_v0.9.md#offline-workout-protection)을 먼저 적용합니다. [기기 인계 화면](../overload-pwa/docs/product/ui-ux.md#workout-session-handoff)과 [FRONT 적용 현황](../overload-pwa/docs/engineering/frontend.md#workout-handoff-front-status)을 함께 확인합니다. 그 외 [Task 009 v1.0](../overload-server/docs/tasks/task-009-redesign-v1.0.md)의 정책과 [루틴](../overload-server/docs/api/routine-management.md)·[세션](../overload-server/docs/api/workout-sessions.md)·[휴식 설정](../overload-server/docs/api/workout-online-write.md)·[표준 카탈로그](../overload-server/docs/api/standard-exercise-catalog.md) 계약을 적용합니다. 현재 카탈로그·세션·PWA 기술 계약이 과거 DTO와 스키마 설명을 대체합니다. 일반 관리는 온라인 API, 진행 운동 보호는 전체 확정 스냅샷과 IndexedDB를 기준으로 하며 범용 명령·Outbox·필드 병합·영수증/feed를 재도입하지 않습니다. 루틴 조합 교체와 저장 전 원복은 [결정 10.21절](../overload-pwa/docs/product/Overload_UI_Decision_Log_v0.9.md#10212-최근-실제-중량과-루틴-저장)을 적용합니다. |
| 계정 등급과 기능 권한 | [서버 계정 등급 계약](../overload-server/docs/engineering/security-session.md#계정-등급과-기능-권한)을 적용합니다. 예약 developer·demo는 TEST, 일반 계정은 FREE, 영상 허용 행이 있는 일반 계정은 PLUS입니다. 권한은 서버에서 결정하고 등급으로 OTP나 Google OAuth 자격을 변경하지 않습니다. |
| 문의·이용 정지·관리자 | [문의 접수](../overload-server/docs/api/support-inquiries.md)와 [고객지원 화면](../overload-pwa/docs/product/ui-ux.md#work12-support-ux), [이용 정지 안내](../overload-pwa/docs/engineering/authentication.md#account-suspension)를 적용합니다. 운영자가 쓰는 기능은 [관리자 API](../overload-server/docs/api/admin.md)와 [관리자 인증과 권한](../overload-server/docs/engineering/security-session.md#관리자-인증과-권한--v84v85)을 따릅니다. 관리자 세션은 회원 세션과 분리하며, 관리자 화면은 `overload-admin` 저장소에서 관리합니다. |
| 인증·계정 및 유지된 도메인 정책 | [Task 006 v0.3.1](../overload-server/docs/tasks/task-006-integrated-design-v0.3.1.md)의 확정 정책 중 Task 009와 후속 확정 계약에서 바꾸지 않은 범위에 적용합니다. 인증 작업은 [PWA 세션 연동](../overload-pwa/docs/engineering/authentication.md) 또는 [서버 세션·보안](../overload-server/docs/engineering/security-session.md)에서 해당 수단의 최신 계약으로 이동합니다. [로그인 기기와 로그아웃](../overload-pwa/docs/engineering/authentication.md#로그인-기기와-미전송-보호)와 [서버 로그인 기기·원격 종료](../overload-server/docs/engineering/security-session.md#로그인-기기와-원격-종료)에서 현재 기기의 미전송 운동 보호와 원격 종료 경계를 확인합니다. |
| PWA 설치·업데이트 및 공개 문서 열람 | [PWA·인증 제품 정책 10.47절](../overload-pwa/docs/product/Overload_UI_Decision_Log_v0.9.md#pwa-auth-policy)과 [PWA 개발 규칙](../overload-pwa/docs/engineering/frontend.md#11-pwa-개발-규칙)을 적용합니다. 적용 시점과 필수 업데이트는 [업데이트 문서](../overload-pwa/docs/engineering/pwa-updates.md)를 따릅니다. |
| API 통합·테스트 | [서버 API 계약](../overload-server/docs/api/)과 [PWA API 클라이언트 지침](../overload-pwa/docs/engineering/frontend.md#72-api-client)을 확인하고 [테스트 환경 안내](../overload-server/docs/engineering/test-environment.md)를 적용합니다. |

진행 세션과 복구 작업은 [IndexedDB·동기화 보호](../overload-pwa/docs/engineering/frontend.md#12-진행-운동의-로컬-보호-및-복원)를 함께 확인합니다. 정책 승인, 소스 구현, 격리 테스트, 실제 DB 적용, 실기기 승인은 별도로 확인합니다. 버전 번호와 함께 최신 확정 결정의 승인·적용 범위를 확인합니다. 이전 단계의 상세 기록은 근거가 필요한 경우 Git 이력에서 확인합니다. 4.1절로 해소되지 않는 실질적 충돌은 보고합니다. 기능·단계 마감 및 API·스키마·환경·선행조건 변경 시 작업 담당자가 해당 저장소의 [Frontend 현황 갱신 규칙](../overload-pwa/docs/engineering/frontend.md#현황-갱신)과 [Backend 현황 갱신 규칙](../overload-server/docs/engineering/backend.md#현황-갱신) 중 관련 규칙을 적용합니다.

### 공통 검수 환경

전용 카탈로그 개발 DB의 대상 확인, Windows·Mac 재현 범위 및 계정 보호는 [전용 환경 안내](../overload-server/docs/engineering/local-postgresql.md#전용-환경-재현-windows와-macos)를 따릅니다.

로컬 공통 검수는 실제 PWA 앱과 Spring, 기존 전용 계정·표본을 사용합니다. 주소는 4175 HTTP와 신뢰 CA를 사용하는 4176 HTTPS입니다. 실행 중인 앱 버전과 Flyway 이력은 검수 직전에 확인합니다. Node 게이트웨이와 Spring은 호스트에서 실행하고, PostgreSQL은 기존 Docker 컨테이너와 전용 named volume을 사용합니다. 실행 전에 대상 호스트와 기존 실행 상태를 확인합니다. 공통 실행기에는 `--port 4175`를 명시하고 시작 후 `GET /api/v1/health`의 Spring 응답과 실제 DB의 Flyway 이력을 각각 확인합니다. 운동 시작 검증에는 승인된 검수 데이터로 실제 START를 확인합니다. 실행·접속·편집 잠금·종료는 [공통 실행 안내](../overload-pwa/scripts/review/COMMON-REVIEW.md), [공통 PWA 검수](../overload-pwa/docs/engineering/frontend.md#review-4175), [공식 환경과 적용 이력](../overload-server/docs/engineering/test-environment.md#공통-4175)을 따릅니다.

일반 개발용 [Compose](../overload-server/compose.yaml), 합성 UI 미리보기, 일회용 테스트 DB·브라우저, 이전 복원·보존 환경은 [환경 선택 기준](../overload-server/docs/engineering/test-environment.md#환경-선택)에 따라 구분합니다.

### 기본 UI 개발과 검토

승인된 시안과 Visual Theme·공통 컴포넌트로 React UI를 구현합니다. 기존 전체 페이지와 하단 내비게이션 안에서 PC·iPhone으로 시연하고 같은 검토 환경에서 피드백을 반영합니다. 명시적 최종 UI 승인 이후 필요한 API 연동·검증을 마치고 안전 종료와 로컬 커밋 순서로 마감합니다. 계약 조사는 먼저 할 수 있습니다. UI 구현·승인·API 연동·통합 검증을 각각 기록합니다. [Frontend 기본 UI 개발 절차](../overload-pwa/docs/engineering/frontend.md#181-기본-ui-개발-절차)

승인 후에는 기존 격리 테스트 환경과 전용 테스트 데이터를 우선 확인합니다. 보존 홈 환경은 호환 리비전·API·스키마를 확인하고 사용자가 재개를 명시적으로 승인한 뒤 수동으로 시작합니다. 기존 UI 승인과 보존 환경 재개 승인을 구분합니다. 영구 백업·볼륨을 보존하고 재시드·초기화·구형 폐기 Stop을 피합니다. [보존된 검토 서버 확인과 재개](../overload-server/docs/engineering/test-environment.md#보존된-검토-서버-확인과-재개)

---

## 4. Rules and Decision Priority

### 4.1 적용 우선순위

1. 보안, 데이터 무결성, 명시적 제약 및 15절의 위험 작업 승인 규칙을 준수합니다.
2. 사용자의 현재 요청, 작업 범위와 완료 조건을 확인합니다.
3. 최신 확정 제품 설계를 기준으로 현재 기능과 계약을 판단합니다.
4. 이 문서의 공통 V1 개발 원칙과 저장소별 기술 규칙을 적용합니다.
5. 기존 구현과 테스트는 현재 상태를 이해하는 근거로 참고합니다.

운동 쓰기·진행 세션·복구는 Task 009 v1.0과 이후 확정된 관련 설계·계약을 따릅니다.
그 밖의 Task 006 운동·인증 정책은 이후 설계가 명시적으로 변경한 부분을 제외하고 유지합니다.
단계별 보고서는 당시 구현·검증 기록이며 최신 확정 설계보다 우선하지 않습니다.
최신 확정 정책과 현재 코드·기존 테스트 기대값이 다르면 정책 확정과 구현 차이를 구분해 기록합니다.
이미 확정된 정책을 미정으로 되돌리거나 기존 코드에 맞춰 조용히 바꾸지 않으며,
요청 범위 안에서 필요한 구현·검증 과제를 정리합니다.
확정되지 않은 API·도메인·보안 정책을 기존 코드만으로 확정하지 않습니다.
보안·데이터 무결성·제품 정책 사이의 충돌이나 최신 확정 근거가 불명확한 경우에는
충돌 내용과 영향을 보고하고, 그와 무관하게 진행 가능한 작업은 계속합니다.

### 4.2 V1 출시 전 설계와 호환성

Overload는 V1 정식 출시 전 개발 단계이며, 최신 확정 제품 설계가 기존 구현보다 우선합니다.

- 폐기된 개발 데이터·DB 구조·API 계약·내부 메서드와 인터페이스·구현 방식·미사용 도구와 테스트 자료의 호환성을 V1 개발 제약으로 삼지 않습니다. 요청 범위에서 최신 설계에 맞춰 직접 수정·통합·교체·정리를 검토합니다.
- FRONT·BACKEND·DB는 최신 확정 계약 하나를 적용합니다. 정식 배포 전에는 폐기된 API·클라이언트·데이터 형식의 호환 경로를 제거하고, 현행 유효 데이터의 저장·복구·재전송은 검증합니다.
- 과거 호환성만을 위한 API·테이블·컬럼·DTO·변환 계층·fallback·분기는 만들거나 유지하지 않습니다.
- 폐기된 기능을 남겨 둔 채 같은 목적의 새 기능을 중복 구현하지 않습니다.
- Backend와 Frontend는 일관된 최신 계약을 사용하며, 기존 코드의 존재만으로 보존을 정당화하지 않습니다.
- 실제 DB·사용자 데이터의 삭제·덮어쓰기, 이미 적용된 Flyway migration의 재작성은 이 원칙으로 허용되지 않습니다.
  실제 데이터 변경에는 대상·영향과 15절의 승인 조건을 확인합니다.

현재 계약의 데이터 보호 기능과 오래된 클라이언트 지원을 위한 호환성은 구분합니다.
인증·사용자 소유권, 입력값 보호, 현재 API의 정상적인 부분 수정, 동시성·중복 요청 처리,
데이터 무결성, 운동 기록·통계 계산의 정확성, 오프라인 저장·동기화,
최초 운동 계획·승인 중량 등 확정된 제품 정책은 단순화 과정에서도 유지합니다.
현재 요청이나 확정 설계에 명시된 보존 조건을 임의로 폐기하지 않으며,
변경이 필요하면 그 근거와 영향을 확인하고 위험 작업은 15절에 따라 사전 승인받습니다.
V1 출시 이후의 하위 호환성 정책은 출시 시점에 별도로 정합니다.

### 4.3 단순화·레거시 정리·리팩터링

동일한 제품 요구사항을 충족한다면 더 단순하고 이해하기 쉬운 구현을 선택합니다.
필요하지 않은 추상화·중간 계층·범용 프레임워크·확장 구조와 미래 가능성만을 위한 기능은 추가하지 않습니다.
기존 코드의 간단한 수정으로 해결할 수 있는지 먼저 검토하며, 재사용이 더 복잡하다면 정리하거나 교체합니다.

폐기된 기능·API, 미사용 DTO·서비스·Repository·컴포넌트, 호환성 전용 분기,
중복 저장·변환 구조, 불필요한 추상화와 현재 계약에 유효하지 않은 테스트는 제거·통합 대상으로 검토합니다.
실제 사용 여부, 최신 설계와의 관계 및 데이터 영향을 확인한 뒤 요청 범위 안에서만 정리합니다.

정상 작동하는 코드도 다음 조건을 모두 충족하면 리팩터링을 검토합니다.

1. 가독성이 개선됩니다.
2. 구현 또는 유지보수 복잡도가 감소합니다.
3. 성능과 자원 효율이 기존보다 나빠지지 않습니다.
4. 현재 확정된 제품 기능과 데이터 무결성을 유지합니다.

개선 효과가 불분명하면 변경하지 않습니다. 기술 교체·줄 수 감소 자체를 목표로 삼지 않으며,
성능·자원 영향은 변경 범위에 맞는 검증 근거로 확인합니다.
기존 프레임워크의 기본 기능을 먼저 검토하고, 복잡성을 추가할 명확한 이유가 있을 때만 구조를 확장합니다.

### 4.4 개발 판단 절차

새 기능이나 기존 코드 변경 전에 다음을 검토합니다.

1. 기존 코드를 간단히 수정하여 해결할 수 있는가?
2. 최신 설계와 맞지 않는 기존 코드를 제거해야 하는가?
3. 새 API·DB 구조·추상화가 정말 필요한가?
4. 더 단순하면서 동일하게 안전한 방법이 있는가?
5. 과거 하위 호환성 때문에 불필요한 복잡성을 유지하고 있지 않은가?
6. Spring/JPA 또는 React·TypeScript 등 이미 사용하는 기능으로 더 쉽게 해결할 수 있는가?
7. 리팩터링이 실제 가독성·유지보수성·효율성을 개선하는가?

기능 충족과 함께 구현의 단순성과 명확성을 품질 기준으로 삼습니다.

---

## 5. Standard Agent Workflow

### 검수 빌드와 앱 버전

- `overload-pwa/package.json`과 잠금 파일의 루트 앱 버전에 `MAJOR.MINOR.PATCH`를 사용합니다. 번호는 여러 자리를 허용하고 수치로 비교합니다.
- 사용자 피드백을 반영해 새 실행 번들을 검수용으로 제공할 때 배포 단위로 PATCH를 1 올립니다. 사용자가 WORK 검수 완료를 명시하고 다음 작업으로 넘어갈 때 MINOR를 1 올리고 PATCH를 0으로 초기화합니다.
- 동일 소스 재빌드, 테스트 재실행, 동일 산출물 재배포, 문서 작업, 소스 변경 없는 재시작은 버전을 유지합니다. 이미 제공한 버전에 다른 실행 번들을 배포하지 않습니다.
- 실행 번들, HTML, Service Worker, `release.json` 및 정적 해시를 확인하고 산출물 준비 후 서버 최신 버전을 공개합니다. 최소 지원 버전은 별도의 확정 정책으로 관리합니다. 검증을 위해 임시로 바꾼 최소 지원 버전은 검증 후 복구합니다.
- 완료 보고에 변경 전후 버전, 실제 적용한 번들·worker 버전과 서버 최신·최소 지원 버전을 명시합니다. [빌드·배포·검수 절차](../overload-pwa/docs/engineering/pwa-updates.md)
- DB·API·DTO·로컬 저장 구조가 바뀌면 기존 클라이언트의 정상 사용 가능 여부를 확인합니다. 호환 가능한 변경은 선택 업데이트를 적용합니다. 호환 불가능한 변경은 필수 업데이트의 적용 범위와 필요한 로컬 초기화를 각각 판단합니다.
- 호환성을 위해 폐기된 개발 구조를 유지할 필요가 없습니다. 폐기가 확인되고 승인된 개발용 로컬 상태만 대상별로 정리합니다. 운동 원본, 미전송 데이터, 처리 여부 미확정 요청, 인증·소유권 보호를 유지합니다.
- 필수 업데이트의 최소 지원 버전은 실제 배포 산출물과 검증된 전환 경로를 준비한 후 공개합니다. 완료 보고에 선택·필수 판단, 최소 지원 버전, 초기화 필요 여부와 적용 범위를 기록합니다.
- HEAD 비교와 격리 검증용 복사본·worktree는 저장소 밖의 명확한 임시 경로에 만들고 종료 후 등록 상태에 맞게 정리합니다. 기존 로그 규칙에 따라 필요한 결과만 남깁니다.
- 완료 보고 전 양쪽 저장소의 `git status`로 제품 수정과 임시 산출물을 확인합니다. 임시 파일을 커밋 대상에서 제외하고 기존 사용자 변경을 보존합니다.

### Autonomous Execution

사용자가 요청한 범위에서 일반적인 기능 구현, 테스트 작성 및 수정,
빌드, 오류 수정, 관련 문서 갱신과 자체 리뷰는 중간 승인 없이 수행합니다.
단계가 바뀌거나 계획을 공유했다는 이유만으로 사용자 응답을 기다리지 않습니다.

사전 승인 기준은 15절의 Restricted Operations를 따르며,
기술별 문서의 추가적인 명시적 승인 조건도 적용합니다.
승인이 필요한 작업만 보류하고 독립적으로 수행 가능한 작업은 계속합니다.
확정되지 않은 API·도메인·보안 정책을 임의로 결정할 권한은 포함하지 않습니다.

### 대기 상태와 세션 종료

- 승인된 범위의 오류 수정, 빌드, 테스트, 검증 등 진행 가능한 작업을 계속 수행합니다.
- 사용자 답변·승인 또는 외부 CI·게시 작업의 완료를 기다리는 일만 남으면 세션을 유지하지 않습니다. 단순 대기와 반복 상태 조회를 중단합니다.
- 현재까지의 결과, 대기 대상, 필요한 확인이나 승인, 관련 실행 링크 또는 ID, 재개 조건을 사용자에게 안내하고 확인 요청 후 세션을 종료합니다.
- 사용자가 다시 작업을 요청하면 기존 승인과 완료된 작업을 이어받아 남은 단계부터 진행합니다.

모든 변경은 다음 절차를 따릅니다.

### Step 1. Understand

작업 전 다음 사항을 확인합니다.

- 사용자의 요청사항
- 기대하는 결과와 완료 조건
- 적용되는 개발 규칙
- 현재 프로젝트 구조
- 관련 구현 및 의존성
- 관련 테스트 코드
- 기존 API 및 데이터 계약
- 변경에 따른 영향 범위

관련 파일을 확인하지 않은 상태에서
프로젝트 구조나 구현 방식을 추측하지 않습니다.

### Step 2. Plan

작업 계획에는 다음을 고려합니다.

- 해결할 문제
- 변경 대상 파일
- 필요한 구현 방법
- 다른 기능에 미치는 영향
- 데이터 변경 가능성
- 보안 및 호환성 위험
- 검증 방법

작업 계획은 내부적으로 수립하며,
단순한 작업은 짧게, 복잡한 작업은 단계별로 정리합니다.
필요한 진행 안내를 제공하되 계획 공유 자체를 승인 요청으로 취급하지 않습니다.
사전 승인 조건이 없으면 구현부터 검증 및 자체 리뷰까지 계속 수행합니다.

### Step 3. Implement

- 요청된 범위에서만 변경합니다.
- 기존 아키텍처와 코드 스타일을 존중합니다.
- 가능한 한 작고 독립적인 변경을 수행합니다.
- 불필요한 의존성을 추가하지 않습니다.
- 관련 없는 코드를 함께 리팩터링하지 않습니다.
- 데이터 손실 가능성을 고려합니다.
- 최신 확정 제품 동작과 데이터 보호를 유지하며, 구버전 호환성은 4.2절에 따라 판단합니다.

### Step 4. Verify

변경 내용에 따라 다음을 검증합니다.

- 컴파일 또는 TypeScript 타입 검사
- 코드 포맷 및 정적 분석
- 단위 테스트
- 통합 테스트
- 프로젝트 빌드
- 주요 예외 및 경계 조건
- 보안 및 데이터 무결성

검증 명령은 실제 프로젝트 설정을 기준으로 실행합니다.

존재하지 않는 스크립트, 테스트 또는
검증 도구를 설치된 것으로 가정하지 않습니다.

### Step 5. Review

작업 완료 전 자체 검토를 수행합니다.

- 요구사항을 충족하는가?
- 기존 기능이 영향을 받는가?
- 불필요한 코드가 추가되었는가?
- 예외 처리가 누락되었는가?
- 인증 및 권한 검증이 적절한가?
- 데이터가 손실될 가능성이 있는가?
- 테스트 및 문서 업데이트가 필요한가?
- 변경 범위가 과도하지 않은가?

### Step 6. Report

모든 작업 완료 후 다음을 보고합니다.

18절의 보고 형식에 따라 변경 사항, 검증 결과, 해결한 오류,
승인 요청 여부 및 미해결 문제를 보고합니다.

실행하지 않은 테스트를
성공했다고 보고하지 않습니다.

---

## 6. Coding Standards

### 6.1 Readability

- 가독성을 우선합니다.
- 의도가 드러나는 이름을 사용합니다.
- 의미 없는 약어를 지양합니다.
- 복잡한 로직은 적절한 단위로 분리합니다.
- 코드를 이해하는 데 불필요한 추상화를 피합니다.

### 6.2 Naming

- 코드 식별자는 영어로 작성합니다.
- 도메인 용어를 일관되게 사용합니다.
- 기술별 네이밍은 해당 Engineering 문서를 따릅니다.
- 같은 개념에 여러 이름을 혼용하지 않습니다.

### 6.3 Single Responsibility

- 함수와 모듈은 명확한 책임을 갖습니다.
- 비즈니스 로직과 표현 로직을 구분합니다.
- 서로 다른 관심사를 불필요하게 결합하지 않습니다.
- 책임이 과도하게 증가하면 분리를 검토합니다.

### 6.4 Duplication

- 중복된 비즈니스 로직을 방치하지 않습니다.
- 재사용성이 확인된 코드는 적절하게 공통화합니다.
- 단순한 중복 제거를 위해 과도한 추상화를 만들지 않습니다.
- 기존 공통 기능을 우선적으로 확인합니다.

### 6.5 Comments

- 코드가 의도를 드러내도록 작성합니다.
- 복잡한 정책이나 설계 의도를 주석으로 설명합니다.
- 코드 동작을 그대로 반복하는 주석은 지양합니다.
- 코드 수정 시 관련 주석도 갱신합니다.

### 6.6 Dependencies

- 기존 의존성을 우선 활용합니다.
- 제품 고유 규칙은 제품 코드가 소유합니다. 범용 기능은 검증된 표준 라이브러리와 기존 오픈소스를 먼저 검토하고 전체 유지보수·운영 비용으로 판단합니다.
- 대체가 완료되면 중복 구현을 정리합니다. 제품 계약과 보안 경계를 검증하고 실제 운영에 필요한 인프라만 도입합니다.
- 신규 의존성 추가 시 필요성을 검토합니다.
- 라이브러리 호환성과 유지보수 상태를 확인합니다.
- 안정적인 버전을 우선 사용합니다.
- 불필요한 대규모 버전 업데이트를 수행하지 않습니다.

주요 의존성 추가 여부와 영향은 도입 전에 검토하고,
15절의 사전 승인 기준을 적용합니다.

---

## 7. Architecture Principles

### 7.1 Separation of Concerns

- 각 계층과 모듈의 책임을 명확히 합니다.
- 비즈니스 로직과 데이터 접근 로직을 구분합니다.
- 컴포넌트 및 모듈 간 결합도를 낮춥니다.
- 순환 의존성을 피합니다.
- 기존 구조를 이해하되, 최신 설계와 4.3절의 개선 조건에 따라 정리·교체를 검토합니다.

### 7.2 Minimal Architecture

구조의 단순화·레거시 정리·리팩터링 판단 기준은 4.3~4.4절을 따릅니다.
책임 구분에 필요한 구조만 두고, 불필요한 인터페이스·Base 클래스·이벤트 시스템·마이크로서비스를 도입하지 않습니다.

### 7.3 Architecture Changes

아키텍처 변경이 필요한 경우:

1. 기존 구조를 분석합니다.
2. 변경 이유를 명확하게 설명합니다.
3. 대안을 검토합니다.
4. 영향 범위를 확인합니다.
5. 필요한 테스트를 수행합니다.
6. 관련 문서를 업데이트합니다.

대규모 아키텍처 변경은 15절의 사전 승인 기준을 적용합니다.

---

## 8. Shared Domain Rules

백엔드와 프론트엔드는
동일한 도메인 개념을 사용해야 합니다.

### Domain Terminology

| Domain | Meaning |
|:---|:---|
| User | 사용자 |
| Exercise | 운동 종목 |
| WorkoutSession | 운동 세션 |
| WorkoutExercise | 세션 내 운동 종목 |
| WorkoutSet | 개별 운동 세트 |
| Routine | 운동 루틴 |
| RoutineExercise | 루틴 내 운동 종목 |
| Volume | 운동 볼륨 |
| Personal Record | 개인 최고 기록 |

### Domain Consistency

- 동일한 도메인에 서로 다른 의미를 부여하지 않습니다.
- 백엔드와 프론트엔드의 데이터 단위를 일치시킵니다.
- 중량은 기본적으로 kg 단위를 사용합니다.
- 0과 값이 없는 상태를 구분합니다.
- 날짜와 시각을 구분합니다.
- 시간대 정보를 명확하게 처리합니다.
- 운동 기록의 소유권을 명확하게 관리합니다.

### Calculation Rules

운동 볼륨, PR 및 통계 기준은
공통 도메인 계약을 기준으로 구현합니다.

계산 기준이 확정되지 않았다면
임의로 정책을 결정하지 않습니다.

서버에서 공식 계산을 담당하는 경우
프론트엔드는 해당 결과를 기준으로 표시합니다.

---

## 9. API Contract Rules

Overload는 프론트엔드와 백엔드를
REST API로 연결합니다.

### API Principles

- API 요청 및 응답 계약을 명확하게 유지합니다.
- JSON 데이터 타입과 필드 이름을 일관되게 사용합니다.
- API 변경 시 다른 저장소에 미치는 영향을 고려합니다.
- Breaking API Change는 최신 설계와 양쪽 저장소의 전환 영향을 검토하고 15절에 따라 사전 승인을 받습니다.
  구버전 지원 계층을 기본 해법으로 추가하지 않습니다(4.2절).
- 존재하지 않는 API를 구현된 것으로 가정하지 않습니다.
- 임의의 응답 구조를 확정된 계약으로 취급하지 않습니다.

### Contract Changes

API 계약 변경 시 다음을 검토합니다.

1. Endpoint 및 HTTP Method
2. Request DTO
3. Response DTO
4. Validation
5. Error Response
6. Authentication / Authorization
7. 최신 계약으로의 전환과 현재 데이터 보호 (구버전 호환성은 4.2절 기준)
8. Frontend / Backend Impact

현재 저장소에서 다른 저장소를
직접 수정할 수 없는 경우
필요한 연동 변경 사항을 결과에 명시합니다.

### Source of Truth

최신 확정 제품 설계와 API 명세를 기준으로 사용하며, 과거 계약은 4.1~4.2절에 따라 구분합니다.

별도 API 명세가 없는 경우
현재 백엔드 구현과 관련 테스트를 확인하되, 이를 미확정 제품 정책의 근거로 확정하지 않습니다.

README의 API 예시는
최종 계약으로 간주하지 않습니다.

---

## 10. Data Integrity and Safety

사용자의 운동 기록은 서비스의 핵심 데이터입니다.

### Basic Rules

- 기록의 정확성을 우선합니다.
- 데이터 변경 전에 영향을 분석합니다.
- 중복 데이터 생성 가능성을 고려합니다.
- 데이터 삭제 및 덮어쓰기 작업을 신중하게 수행합니다.
- 다른 사용자 데이터에 접근하지 못하도록 합니다.
- 서버 데이터와 클라이언트 데이터의 일관성을 고려합니다.

### Offline Data

PWA에서 오프라인 데이터를 다루는 경우:

- 로컬 저장과 서버 저장을 구분합니다.
- 서버 저장 성공 전에는 저장 완료라고 표시하지 않습니다.
- 실패한 요청으로 입력 데이터를 불필요하게 삭제하지 않습니다.
- 중복 전송 및 충돌 가능성을 고려합니다.
- 브라우저 저장소를 영구 저장소로 가정하지 않습니다.

오프라인 동기화는 개발 단계에 따라 도입합니다.

초기 MVP에서 구현되지 않은 기능을
이미 지원하는 것으로 표현하지 않습니다.

---

## 11. Security Rules

### Authentication & Authorization

- 보호 대상 기능에는 적절한 인증 및 인가를 적용합니다.
- 사용자 ID를 클라이언트 입력만으로 신뢰하지 않습니다.
- 사용자별 데이터 접근 권한을 검증합니다.
- 인증 실패와 권한 부족을 구분합니다.
- 보안 기능을 임의로 우회하지 않습니다.

### Secret Management

다음 정보를 저장소에 커밋하지 않습니다.

- Password
- API Secret
- Access Token
- Refresh Token
- Private Key
- Database Credential
- Production Secret

민감한 정보는 환경변수 또는
적절한 비밀 관리 수단으로 관리합니다.

### Input and Output Safety

- 외부 입력을 신뢰하지 않습니다.
- 서버에서 입력 검증을 수행합니다.
- 민감한 정보를 로그에 출력하지 않습니다.
- 내부 시스템 정보를 외부 오류 응답에 노출하지 않습니다.
- 프론트엔드에서 XSS 위험을 고려합니다.
- 의도하지 않은 개인정보 노출을 방지합니다.

---

## 12. Error Handling and Logging

### Error Handling

- 예상 가능한 오류를 명시적으로 처리합니다.
- 오류를 조용히 무시하지 않습니다.
- 정상 처리와 실패 처리를 명확히 구분합니다.
- 문제를 해결할 수 있는 오류 메시지를 제공합니다.
- 내부 구현 상세정보를 사용자에게 노출하지 않습니다.

### Logging

- 문제를 추적할 수 있는 정보를 기록합니다.
- 과도한 로그를 생성하지 않습니다.
- 개인정보 및 인증 정보를 기록하지 않습니다.
- 기술별 로깅 방식은 전용 개발 규칙을 따릅니다.

---

## 13. Testing and Verification

### Testing Principles

- 테스트는 과거 구현이 아닌 현재 확정된 제품 동작을 검증합니다.
- 유효한 기존 테스트·fixture·데이터 생성 기능을 유지하고 우선 재사용합니다. 기존 검사를 기준 데이터셋으로 일괄 전환하거나 동일 목적의 테스트·도구를 중복 작성하지 않습니다. 이미 충분히 확인한 범위의 반복 검증은 변경 위험에 맞춰 줄입니다.
- 핵심 비즈니스 로직과 4.2절의 데이터 보호 기능에는 적절한 테스트를 유지합니다.
- 기존 자산으로 검증할 수 없는 신규 동작, 기준에 없는 특수 조건, 오류·경계값, 보안·권한·정합성 보호, 실제 결함의 재발 방지에 필요한 최소 테스트나 데이터를 추가합니다.
- 정상 및 실패 시나리오를 함께 검증합니다.
- 테스트의 독립성과 재현성을 유지합니다.
- 테스트 실패를 무시하지 않습니다.
- 테스트를 통과시키기 위해 요구사항을 임의로 변경하지 않습니다.

### 기준 데이터와 계정 보호

여러 날짜의 일정·수행·승인·통계가 필요한 검증은 [정식 기준 원본](../overload-server/data/fixtures/baseline/)과 [격리 재생 절차](../overload-server/docs/engineering/local-postgresql.md#phase-1-09-b-기준-운동-이력-생성-및-격리-적용)를 우선 활용합니다. 단위·경계값 검사에는 필요한 작은 표본을 사용합니다. 기대 결과는 공식 제품·API 계약에서 독립적으로 도출하며 기준 원본 판본의 검증 수치와 실제 계정의 현재값을 구분합니다.

자동 검증은 가능한 한 격리하고, 내부 계정의 누적 데이터를 보존합니다. 내부 계정은 실제 사용과 사용자 검수에 활용하며 공개 계정은 [확정 복원 절차](../overload-server/docs/engineering/local-postgresql.md#phase-1-09-c-공개-체험-계정)로 관리합니다. 실제 계정 변경사항은 기준 원본에 자동 반영하지 않습니다. 실제 데이터에 영향을 주는 예외는 15절을 적용합니다.

반복 자동 검수는 격리된 인증 Fixture 또는 전용 테스트 계정과 DB를 사용합니다. 합성 응답으로 확인할 수 있는 UI에는 실제 인증을 연결하지 않습니다. 실제 사용 및 사용자 검수 계정에 불필요한 자동 로그인을 반복하지 않습니다. 공통 PC·LAN 검수의 자동 Smoke Test는 공개 Health, 버전 및 정적 자산으로 확인하고 인증이 필요한 반복 경로는 격리 실행으로 옮깁니다.

자동 검수는 자신이 생성한 세션을 기존 사용자 세션과 구분하고, 성공·실패·시간 초과 후에도 가능한 범위에서 임시 브라우저 프로필을 폐기하기 전에 앱의 정상 로그아웃을 수행합니다. 세션 정리의 성공은 필요한 서버 인증·목록 조회로 확인합니다. 미전송 운동·미확정 쓰기·운동 원본 보호가 우선입니다. 정상 종료와 보호 조건을 확인할 수 없으면 프로필과 세션을 보존하고 사유를 기록합니다. 기존 사용자 세션의 임의 종료나 일괄 삭제를 금지합니다.

### Verification Requirements

작업 시작 기준과 비교해 양쪽 리비전, 작업 트리의 미커밋 변경과 신규 파일, 관련 계약을 확인합니다. 직접 변경된 코드에서 공통 컴포넌트·CSS·상태와 사용처, API/DTO·집계, DB·계정·운동 세대, IndexedDB·Service Worker, fixture와 실행 설정까지 영향 경로를 추적합니다. 기본 등급을 고르고 실제 영향에 따라 무거운 테스트를 선택합니다. 파일명이나 자동 필터만으로 영향 범위를 결정하지 않습니다.

| 등급 | 실행 범위 |
|---|---|
| LEVEL 1 · 개발 중 | 관련 빠른 테스트와 집중 검사, 필요한 타입·정적 검사. 변경 경계가 여러 곳이면 FAST 전체를 일괄 실행합니다. |
| LEVEL 2 · PATCH 검수본 | 해당 저장소의 FAST 전체, 변경과 영향을 받는 기능의 무거운 검사, 필요한 서버 통합·프로덕션 빌드·배포 파일/검수 환경 확인을 수행합니다. |
| LEVEL 3 · 주요 변경 및 WORK 마감 | LEVEL 2를 바탕으로 공통 의존성, 관련 도메인 간 회귀와 실제 검수·업데이트까지 영향 범위를 넓혀 확인합니다. 전체 회귀는 영향과 위험에 따라 선택합니다. 마감 버전이나 문서 변경은 영향받는 검증과 산출물 일관성을 확인합니다. |
| LEVEL 4 · V1 출시 전 | 전체 PWA·서버 FAST·PostgreSQL 회귀와 실제 배포 환경, 지원 실기기 및 주요 사용자 흐름을 검증합니다. 인증·계정 보호·Migration·백업/복구·선택/필수 업데이트·오프라인·다중 창을 포함합니다. |

일반 개발과 개별 WORK 마감에서는 변경된 기능과 관련 의존성 중심으로 검증합니다. 변경되지 않은 기능의 무거운 검사는 반복하지 않습니다. 여러 WORK의 검증을 통합해 V1 출시 후보 및 최종 출시 단계에 전체 회귀를 집중합니다. 출시 전 전체 회귀 1~2회를 기본 목표로 하며, 실제 결함이나 중요 변경이 발생하면 필요한 검증을 추가합니다.

코드 변경은 관련 정적 분석, 타입 검사 또는 컴파일, 단위·통합·회귀와 필요한 빌드를 적용합니다. 문서만 변경하면 diff, 필수 지침과 문서 간 일관성, Markdown 및 링크를 확인합니다. 인증·권한, 데이터 무결성, 계정 격리와 세대, 운동 기록 저장, 동시성·멱등성, DB 스키마·Migration, 미전송 보호·IndexedDB, Service Worker·필수 업데이트 등 핵심 계약 변경은 관련 검증을 즉시 수행합니다. 공통 API·상태 등 여러 기능에 영향이 있거나 보호 경계가 불명확하면 확대 검증 또는 전체 회귀로 승격하고 근거를 기록합니다.

### 검증 결과와 재사용

| 상태 | 적용 기준 |
|---|---|
| PASS | 현재 변경본에서 실제 실행해 통과했습니다. |
| REUSED | 이전 통과 증거가 있고 해당 검증 입력과 관련 환경의 동일성을 확인했습니다. |
| DEFERRED | 이번 변경 영향 밖이라 보류한 범위이며 V1 출시 전 전체 검증 대상으로 추적합니다. |
| FAIL | 실행 후 실패했습니다. |
| UNVERIFIED | 해당 결론에 사용할 검증 근거가 없습니다. |

재사용할 때는 검증한 양쪽 리비전·작업 트리, 관련 lockfile/의존성, 테스트·fixture·명령·필터·워커, DB 이미지/스키마, 실행 환경 및 필요한 산출물·해시를 비교합니다. 바뀐 경계는 다시 실행합니다. 개별 WORK는 선정한 영향 범위의 검증 결과를 확인하고, DEFERRED는 출시 전 전체 검증 대상으로 인계합니다. 해당 단계에 필요한 범위는 PASS 또는 유효한 REUSED가 있어야 완료로 기록합니다. 이전 실패와 미실행 결과는 통과 근거로 쓰지 않습니다.

일반 문구·스타일은 30초~1분, 일반 기능은 1~2분, PATCH는 1~3분을 목표로 합니다. 복잡한 API·DB 변경은 실제 영향으로 범위를 결정합니다. 시간 목표는 테스트 한도나 보호 검증의 생략 기준으로 사용하지 않습니다. 범위, 명령·필터, 실행·통과·실패 수, 실제 경과 시간, 캐시·준비가 포함된 조건, 미실행/재사용 범위와 승격 이유를 기록합니다.

### 반복 검증 방지

동일 입력의 같은 테스트·TypeScript 검사·빌드·배포 산출물 검증은 유효한 결과를 재사용합니다. 변경이 없는 서버를 기본 단계로 다시 빌드하거나 재시작하지 않습니다. 특별한 근거 없이 이전 HEAD 전체 비교를 반복하거나 이미 확인된 기존 실패를 재현하지 않습니다. 새로운 실패는 관련 원인과 영향 범위를 먼저 조사하고 집중 재실행을 적용합니다. `build` 또는 `check`가 이미 실행하는 Gradle 테스트는 같은 입력에서 별도로 중복 실행하지 않습니다.

### Backend Verification

`overload-server` 루트에서 JDK 25와 Gradle Wrapper를 사용합니다. macOS에서는 `sh gradlew`, Windows에서는 `.\gradlew.bat`를 사용합니다. FAST는 `test`이고 PostgreSQL·Spring 통합은 `integrationTest`의 `--tests`로 관련 도메인과 Migration을 선택합니다. V1 출시 전 또는 보호 경계의 영향으로 전체 검증이 필요한 경우 `test integrationTest`를 실행합니다. 패키징까지 같은 실행에서 검증하면 `build`가 두 테스트 태스크를 포함합니다. 사용자 검수와 일회용 브라우저 환경은 해당 기술 지침을 적용합니다. [서버 명령](../overload-server/docs/engineering/backend.md#141-gradle-wrapper) · [격리 검증](../overload-server/docs/engineering/test-environment.md#v62-자동-테스트와-일회용-브라우저-fixture)

### Frontend Verification

`overload-pwa`의 FAST 전체는 `npm run test:fast`입니다. Chromium·실시간 대기·릴리스 검사는 `node --test`의 파일/이름 필터를 사용하고, 무거운 범위 전체는 `npm run test:heavy`, 전체 회귀는 `npm test`를 사용합니다. 타입·정적 검사와 앱 빌드의 적용 범위는 변경과 산출물 제공 여부로 판단합니다. [PWA 명령과 변경별 검증](../overload-pwa/docs/engineering/frontend.md#172-검증-명령)

### Verification Failures

검증에 실패한 경우:

1. 실패 내용을 확인합니다.
2. 변경 코드와의 관련성을 분석합니다.
3. 기존 실패와 이번 변경으로 발생한 실패를 구분합니다.
4. 요청 범위 안에서 사전 승인 조건에 해당하지 않는 문제는
   중간 승인 없이 수정하고 관련 검증을 다시 실행합니다.
5. 테스트나 검사를 임의로 비활성화하거나 요구사항을 바꾸어 실패를 숨기지 않습니다.
6. 수정에 사전 승인이 필요하면 해당 작업만 보류하고,
   승인 요청과 해결하지 못한 문제를 보고합니다.

검증이 불가능한 경우
그 사유와 검증하지 못한 범위를 명시합니다.

### Local Process Cleanup

- 로컬 개발 서버, 미리보기 서버 또는 테스트 프로세스를 실행할 때
  자신이 시작한 프로세스의 PID나 실행 세션을 식별할 수 있도록 관리합니다.
- 검증 성공·실패 여부와 관계없이 검증 후 자신이 시작한 프로세스와
  관련 자식 프로세스를 종료하고 종료 여부를 확인합니다. Watch 모드도 포함합니다.
- 기존에 사용자가 실행한 프로세스는 임의로 종료하지 않습니다.
- 사용자가 계속 실행하도록 명시한 경우에는 유지한 프로세스를 보고합니다.
  종료하지 못한 경우에도 그 사실과 원인을 보고합니다.
- 사용자 피드백이나 최종 UI 승인이 남은 검토 서버에는 [검토 환경 유지 절차](../overload-pwa/docs/engineering/frontend.md#환경-재사용과-마감)를 적용합니다. 별도로 시작한 일회용 검증 프로세스는 위 기준으로 종료합니다.

---

## 14. Documentation Rules

### Document Responsibilities

| Document | Responsibility |
|:---|:---|
| `README.md` | 프로젝트 소개 및 실행 방법 |
| `AGENTS.md` | 양쪽 저장소의 개발 작업 기본 진입점 및 공통 V1 개발 원칙 |
| `docs/engineering/backend.md` | 백엔드 전용 규칙 |
| `docs/engineering/frontend.md` | 프론트엔드 전용 규칙 |
| `docs/architecture/` | 주요 설계 결정 |
| `docs/api/` | API 계약 및 명세 |
| `docs/plans/` | 복잡한 작업의 실행 계획 |

문서 경로는 권장 구조이며
실제로 필요한 문서부터 생성합니다.

### Documentation Principles

- 문서는 실제 구현과 일치해야 합니다.
- 구현되지 않은 기능은 예정 또는 구현 필요 상태로 구분하고, 정책 확정·문서 반영·소스 구현·실행 검증을 별도로 기록합니다.
- 중요한 설계 결정을 문서화합니다.
- API 변경 시 관련 계약 문서를 갱신합니다.
- 불필요한 문서를 대량 생성하지 않습니다.
- 양쪽 저장소의 루트 `AGENTS.md`는 바이트 단위로 동일하게 유지합니다. 변경할 때는 `overload-pwa/AGENTS.md`를 먼저 수정하고 완성본을 `overload-server/AGENTS.md`에 그대로 복사한 뒤 두 파일의 바이트 일치를 확인합니다. 기술별 문서는 공통 지침을 참조합니다.
- 제품 정책·기술 구현 지침·과거 검증 기록을 구분하며, 같은 규칙을 여러 문서에 불필요하게 복제하지 않습니다.
- 현행 규칙을 설명하는 제품 결정과 검증 근거는 공식 문서에 유지합니다. 과거 결정·검증 이력을 보존하고 최신 정책이 대체한 범위·날짜·근거를 명시합니다. 완료된 단계의 상세 보고·비교 자료는 Git 이력에서 확인합니다.

### Engineering Decision

중요한 설계 결정은 다음을 기록합니다.

- 문제 및 배경
- 선택한 해결책
- 대안 및 트레이드오프
- 변경에 따른 영향
- 검증 방법

모든 사소한 구현에
별도 설계 문서를 작성할 필요는 없습니다.

---

## 15. Git and Change Management

### Commit Convention

Conventional Commits 형식을 사용합니다.

| Type | Purpose |
|:---|:---|
| feat | 새로운 기능 |
| fix | 버그 수정 |
| refactor | 리팩터링 |
| docs | 문서 변경 |
| test | 테스트 변경 |
| chore | 유지보수 |
| perf | 성능 개선 |
| build | 빌드 및 의존성 |
| ci | CI/CD 구성 |

Examples:

```text
feat: add workout session creation
fix: prevent duplicate workout sets
refactor: simplify exercise service
test: add workout validation tests
docs: update engineering guidelines
```

### Git Rules

- 목적이 다른 변경을 불필요하게 혼합하지 않습니다.
- 불필요한 빌드 결과물을 커밋하지 않습니다.
- Lockfile을 임의로 삭제하지 않습니다.
- 기존의 사용자 변경 사항을 덮어쓰지 않습니다.
- 위험한 Git 명령을 무분별하게 실행하지 않습니다.
- 명시적인 지시 없이 원격 Push를 수행하지 않습니다.

### Restricted Operations

다음 작업은 실행 전에 사용자의 명시적인 승인을 받습니다.

- 파괴적인 DB Migration 및 기존 데이터 삭제·덮어쓰기 등 데이터 손실 위험이 있는 작업
- 대규모 아키텍처 변경
- 호환성을 깨는 API 변경 (Breaking API Change; V1의 호환성 기본 요구 제외와 별개로 사전 승인 필요)
- 인증 및 보안 정책의 중대한 변경
- 운영 환경 설정 변경
- 프로덕션 배포
- 원격 저장소 Push
- 기존 작업을 삭제하는 Git 작업
- 새로운 주요 의존성 추가
- 사용자 요청 범위를 넘어서는 기능 추가나 변경 대상 확대

주요 의존성은 핵심 프레임워크, 데이터 저장소, 인증 도구,
빌드·테스트 체계 등 구조·보안·운영·유지보수에 큰 영향을 주는 의존성을 말합니다.
추가 전 필요성, 기존 도구로 가능한 대안, 호환성 및 영향을 검토합니다.
요청 범위 안의 세부 구현 선택이나 필요한 테스트 보완만으로
작업 범위가 확대되었다고 판단하지 않습니다.
격리된 일회성 테스트 데이터의 생성·정리는 일반 검증에 포함하되,
대상과 격리를 확인하고 기존 사용자·공유·운영 데이터를 변경하지 않습니다.

승인 요청에는 필요한 작업, 이유, 영향 범위, 위험과 대안을 제시하고
해당 작업은 응답을 받을 때까지 실행하지 않습니다.
일반적인 개발 요청이나 응답이 없는 상태를 위험 작업의 승인으로 간주하지 않습니다.
현재 요청이나 같은 작업에서 이미 명시적으로 승인된 범위는 재승인 없이 진행하되,
위험이나 범위가 달라지면 다시 승인을 받습니다.

---

## 16. Scope and Change Control

### Minimal Changes

- 요청 범위를 벗어나는 변경을 최소화합니다.
- 무관한 코드를 동시에 리팩터링하지 않습니다.
- 새 의존성은 필요성을 검토합니다.
- 이미 존재하는 기능을 중복 구현하지 않습니다.
- 확정되지 않은 미래 기능을 미리 구현하지 않습니다.

작업 범위 확대가 필요하면 영향을 먼저 검토하고 15절에 따라 승인을 받습니다.
승인을 기다리는 동안 기존 범위에서 안전하게 완료할 수 있는 작업은 진행합니다.

### Existing Changes

- 기존 변경 사항을 먼저 확인합니다.
- 다른 작업의 변경 사항을 임의로 되돌리지 않습니다.
- 충돌이 발생하면 원인을 확인합니다.
- 필요한 경우 사용자에게 영향을 보고합니다.

### No Assumptions

다음 사항을 임의로 가정하지 않습니다.

- 구현되지 않은 API
- 존재하지 않는 DB 테이블
- 설치되지 않은 라이브러리
- 설정되지 않은 테스트 스크립트
- 확정되지 않은 도메인 정책
- 구성되지 않은 배포 환경
- 존재하지 않는 CI 워크플로

---

## 17. Definition of Done

작업이 완료되었다고 판단하기 전에
다음 사항을 확인합니다.

### Functional

- [ ] 요청한 요구사항을 충족했는가?
- [ ] 예상한 동작이 올바르게 구현되었는가?
- [ ] 예외 및 경계 조건을 고려했는가?
- [ ] 기존 기능에 불필요한 영향이 없는가?

### Architecture

- [ ] 최신 설계와 단순화 기준을 충족하며 구조 변경의 근거가 명확한가?
- [ ] 계층 및 모듈 책임이 명확한가?
- [ ] 불필요한 추상화가 없는가?
- [ ] 새로운 의존성이 필요한가?

### Data and Security

- [ ] 데이터 무결성을 유지하는가?
- [ ] 사용자별 데이터 접근이 안전한가?
- [ ] 민감 정보가 노출되지 않는가?
- [ ] 데이터 손실 가능성을 고려했는가?

### Quality

- [ ] 적절한 테스트를 작성하거나 수정했는가?
- [ ] 실행 가능한 검증을 수행했는가?
- [ ] 빌드 및 정적 분석 결과를 확인했는가?
- [ ] 관련 문서를 갱신했는가?
- [ ] 검증하지 못한 항목을 보고했는가?
- [ ] 자신이 실행한 검증용 프로세스의 종료 여부를 확인했는가?
- [ ] 필요한 사전 승인을 받았고 승인 요청 여부와 처리 상태를 보고했는가?

---

## 18. Agent Response Format

작업을 완료한 AI 에이전트는
다음 형식을 기본으로 결과를 보고합니다.

### Summary

- 작업의 주요 결과

### Changes

- 생성 및 수정한 파일
- 주요 구현 내용

### Validation

- 실행한 검증 명령
- 테스트 및 빌드 결과
- 검증 중 발생한 오류, 원인 및 해결 내용 (없으면 없음)
- 실행하지 못한 검증과 이유
- 실행한 로컬 서버·테스트 프로세스의 종료 여부 (해당하는 경우)

### Notes

- 주요 설계 결정
- 승인 요청 여부와 처리 상태 (불필요·승인됨·대기 중) 및 보류한 작업
- 미해결 문제 및 제약사항 (없으면 없음)
- 남은 작업
- 다른 저장소와의 연동 필요사항

작업 규모에 맞게 간결하게 작성합니다.

작업이 완료되지 않았다면
완료되지 않은 상태를 명확하게 보고합니다.

---

## 19. CI/CD Status

두 저장소의 `.github/workflows/ci.yml`이 Push와 Pull Request마다 실행됩니다.

- `overload-pwa`: 의존성 감사, Lint, 빠른 검사와 무거운 검사, 빌드, 배포 이미지 확인과 보안 검사
- `overload-server`: 단위·통합 검사, 패키징, 배포 이미지 확인과 보안 검사
- `overload-server/.github/workflows/deploy.yml`은 사람이 직접 실행하는 운영 배포입니다. 15절의 사전 승인 없이 실행하지 않습니다.

따라서:

- 변경 후 필요한 로컬 검증을 먼저 수행합니다. CI를 로컬 검증 대신 쓰지 않습니다.
- CI 결과를 직접 확인하지 않았다면 통과했다고 보고하지 않습니다.
- CI 완료만 기다리는 상태에서는 5절의 대기 규칙에 따라 작업을 마칩니다.

---

## 20. Final Principles

AI 에이전트는 프로젝트의 기존 맥락과
확정된 개발 규칙을 우선적으로 이해해야 합니다.

구현은 요청 범위에서 최신 설계에 맞게 단순하고 명확하게 진행하고,
품질은 가능한 검증을 통해 확인해야 합니다.

특히 Overload에서는
사용자의 운동 기록을 정확하게 보존하는 것을
중요한 책임으로 취급합니다.

**Understand → Plan → Implement → Verify → Review → Report**

최종 목표는 단순한 코드 생성이 아니라
안전하고 일관되며 유지보수 가능한
소프트웨어를 지속적으로 개발하는 것입니다.
