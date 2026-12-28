# Overload Backend Engineering Rules

맨몸 추가 부하2E는 [DB/API 계약](../api/bodyweight-additional-load.md)을 따른다. V22의 nullable 객체만 추가하고 기존 weight를 추가 중량으로 해석/백필하지 않는다. 통계만 명시적 부하×실제 반복을 사용하며 승인 평가를 변경하지 않는다. 생략 필드·구JSON/hash를 보존하고 개인 DB V18~V22는 적용하지 않는다.

유산소 실제 측정의 현행 확장은 [2D DB/API 계약](../api/cardio-actual-measurements.md)을 따른다. V21은 nullable measurement 한 컬럼이며 과거 출처/속도 백필과 기존 JSON/hash 변경은 없다. 개인 DB V18~V21은 적용하지 않았으며 새 코드로 실제 DB 대상 앱을 실행하지 않는다.

> Backend Development Guidelines for AI Coding Agents
>
> Repository: `overload-server`
>
> Stack: Java 25 / Spring Boot 4 / PostgreSQL
>
> Status: Initial Engineering Guidelines

---

## 1. 목적 및 적용 범위

이 문서는 Overload 백엔드의 기술별 개발 규칙을 정의합니다.

AI 코딩 에이전트와 개발자는 백엔드 코드의 생성, 수정,
리팩터링, 테스트 및 데이터베이스 설계 시 본 규칙을 준수합니다.

공통 작업 원칙은 저장소 루트 [AGENTS.md](../../AGENTS.md)를 따릅니다.
V1 출시 전 설계 우선·호환성·단순화·리팩터링·테스트 기준은 해당 문서 4절과 13절을 참조합니다.
폐기된 개발 데이터·스키마·API·내부 인터페이스의 호환을 위해 별도 계층을 추가하지 않습니다. 유효한 데이터와 적용된 Flyway 이력, 권한 및 데이터 보호는 공통 승인 규칙을 적용합니다.
아래 과거 단계의 구현·보존 기록은 영구적인 구조 유지 의무가 아니며, 제품 정책과 데이터 보호 조건을 구분합니다.

인증과 계정의 유지된 확정 정책은 [Task 006 최종 설계 v0.3.1](../tasks/task-006-integrated-design-v0.3.1.md)을 따릅니다.
운동 쓰기·진행 세션·복구는 [Task 009 v1.0](../tasks/task-009-redesign-v1.0.md)이 우선합니다.
Task 006의 나머지 운동·인증 정책과 Task 008의 휴식 설정 조회 계약은 유지합니다. 개인 운동 GET과 전용 Entity·Repository는 3단계 승인 정리에서 제거했으며 DB·Flyway 이력은 보존합니다.
현재 온라인 휴식 설정 변경과 개인 운동 POST/PATCH 차단·내부 구현 제거 상태는 [온라인 쓰기 API 계약](../api/workout-online-write.md)을 따릅니다.
웨이트·유산소 루틴 관리 및 명시적 승인 중량 변경은 [루틴 온라인 계약](../api/routine-management.md)을 따릅니다.
세션 START·조회·takeover·snapshot·승인 해결·FINISH·최초 평가·AUTO_CLOSED와 종료 후 정정·논리 삭제·승인 해결은 [세션 계약](../api/workout-sessions.md)을 따릅니다. 개인 개발 DB는 2026-11-01 사용자 명시 승인으로 테스트 데이터를 폐기하고 V1~V15를 신규 적용했습니다. [로컬 PostgreSQL 안내](local-postgresql.md)를 확인하며 다른 DB·후속 파괴적 작업은 별도 승인합니다.
개인 개발 DB의 2026-11-02 승인 적용과 당시 Frontend/IndexedDB3·PWA 검증은 [로컬 PostgreSQL 안내](local-postgresql.md)에 있습니다. 최신 확인 범위는 [1.1절](#11-현재-개발-현황)을 참고합니다. 만료 요청은 자동 종료를 커밋한 뒤 오류로 변환하며, 트랜잭션 안의 예외로 정상 만료를 롤백하지 않습니다. 종료 후 편집은 expectedVersion을 사용합니다. 기존 복구로 확정된 수행과 UNVERIFIED 문맥은 보존합니다.

본 문서는 다음 항목에 집중합니다.

- Java 및 Spring Boot 코드 작성 규칙
- 애플리케이션 아키텍처
- 도메인 모델링
- REST API 설계
- JPA 및 트랜잭션 관리
- PostgreSQL 데이터베이스 설계
- 인증 및 인가
- 예외 처리 및 검증
- 테스트 및 품질 검증
- AI 에이전트의 백엔드 작업 기준

### 규칙의 범위

- 공통 개발 규칙을 중복 정의하지 않습니다.
- 기술별 구체적인 구현 원칙을 우선적으로 설명합니다.
- 기존 코드와 다르면 최신 확정 설계를 우선하며, 제품 정책·보안·데이터 무결성 충돌은 `AGENTS.md` 4.1절에 따라 보고합니다.
- 구현되지 않은 기능이나 설정을 존재한다고 가정하지 않습니다.
- 확정되지 않은 설계 결정은 임의로 확정하지 않습니다.

### 1.1 현재 개발 현황

2026-12-28 · 응답 속도와 병목 점검. 운동 11,125건(계정 121개, 측정 계정 445건)의 격리 PostgreSQL에서 주요 GET을 전후 비교했다. 조회 요청이 매번 남기던 로그인 시각·세션 쓰기 2~3회를 [1분에 한 번](security-session.md#세션-상태와-시간-경계)으로 줄였다. 제어 DB 확인은 [연결을 재사용](database-recovery.md#정합성과-계정-복구)해 요청당 27.5ms에서 9ms가 됐다. 수행 종목 조회의 DB 시간은 262ms에서 26ms, 종목별 성장은 151ms에서 32ms, 루틴 검색 후보는 35ms에서 2ms, 운동 카탈로그는 14ms에서 5ms로 줄었다. JSON 응답을 압축해 카탈로그 전송량은 129KB에서 21KB, 월간 통계는 85KB에서 8KB가 됐다. 일일 검사는 1분에 20명에서 100명까지 처리한다. 조회 227종의 응답은 전후가 같으며 API 형식과 DB migration 변경은 없다.

2026-12-27 · 막힘과 장애 확산 방지. START의 기기 시각이 서버보다 2분 넘게 빠르면 시작에서 거절한다. 공개 체험 로그인 한도는 IP별로만 적용한다. 정기 작업은 한 단계가 실패해도 나머지를 실행한다. 운영 프로필의 DB 연결에 잠금 5초, SQL 30초, 유휴 트랜잭션 60초 제한을 둔다. API 응답 형식과 DB migration 변경은 없으며 PWA와 함께 배포해야 한다. [세션 계약](../api/workout-sessions.md) · [로그인 한도](email-otp.md) · [운영 설정](../../deploy/production/CI-HANDOFF.md#최초-이미지-검증-환경)

2026-12-27 · 닫힌 공개 체험 처리. 체험이 닫힌 것이 확인되면 로그인을 종료하고 `401 PUBLIC_DEMO_UNAVAILABLE`로 응답하며, 상태를 읽지 못한 장애는 로그인을 유지하고 503으로 응답한다. 상태가 바뀐 이유를 운영 로그에 남긴다. 체험 갱신 워커는 관리자 초기화 기능을 켠 상태에서도 갱신 성공을 기록한다. [처리 기준](security-session.md#공개-체험이-닫혔을-때) · [워커 실행](../../deploy/production/PRIVACY-AND-RECOVERY.md#demo)

2026-12-26 · 2차 배포 전 조회 점검. 기준 운동 이력을 넣은 격리 PostgreSQL에서 주요 GET의 SQL 수와 시간을 측정했다. 루틴마다 따로 읽던 디로딩 선택 조회(`/deload-periods/options`)를 묶음 조회로 바꿔 루틴 6개에서 60회였던 SQL이 34회가 됐고, 루틴 수에 따라 늘지 않는다. 루틴 파일 내보내기도 같은 조회를 사용하며 장비 메모를 한 번에 읽는다. Overview는 시작 계획의 루틴 버전을 세션마다 한 번만 추출한다. API 응답과 DB migration 변경은 없다. 운동 목록이 운동마다 호출하는 `catalog_has_first_primary`는 규칙을 코드에 중복하지 않기 위해 유지하며, 다음 migration에서 함수 개선을 검토한다.

2026-12-26 · 2차 배포 전 구 호환 코드·비효율 정리. 통계의 구 예약 일정 해석, 내부 디로딩 이행 메서드, 사용하지 않는 메서드를 제거했다. 진행 운동·상세 조회는 만료 후보가 있을 때만 쓰기 잠금을 잡고, 증량 확인 조회는 운동마다 두 번 읽던 배치와 최근 승인을 한 번에 읽는다. API 응답과 DB migration 변경은 없다. 관련 통합 검사만 실행했다. [일정 해석](../api/weekly-schedule.md) · [세션 조회](../api/workout-sessions.md)

2026-12-26 · 2차 배포 전 피드백. 공개 DEMO 로그인이 ACTIVE 운동을 편집하는 동안 30분 비활동 만료를 적용하지 않고 2시간 절대 만료만 적용한다. FINISH 최초 확정은 로그인 활동 시각을 갱신한다. DB migration과 응답 필드 변경은 없다. [세션 계약](../api/workout-sessions.md#공개-체험-계정의-운동-세션)

2026-12-26 · 2차 배포 전 피드백. 일정을 등록하지 않은 계정과 최초 등록일 이전의 모든 날짜를 `BEFORE_REGISTRATION`으로 반환한다. 해당 기간은 계획일 0과 `FULL_SCHEDULE_HISTORY`이며, `UNKNOWN`은 등록 이후 계획 이력이 없는 날짜에만 남는다. enum·응답 필드·DB migration 변경은 없다. [통계 계약](../api/statistics.md)

2026-12-26 · 2차 배포 전 피드백. 일반 계획 달성은 해당 날짜의 일정에 배정된 모든 루틴을 인정하고, 휴식일 운동으로 같은 주의 미수행 예정일을 채운다. Overview에 `achievement.performedRoutine`과 `displayStatus: MADE_UP`을 추가했다. PWA와 함께 배포해야 하며 DB migration은 없다. 디로딩 분석은 바꾸지 않았다. [통계 계약](../api/statistics.md)

2026-12-26 · 2차 배포 전 피드백. `abandon`을 일반 운동의 취소에도 사용한다. 취소한 세션은 같은 시각의 `closed_at`·`deleted_at`을 가진 AUTO_CLOSED이며 종료 목록·통계·최초 시작 근거에서 제외한다. PWA와 함께 배포해야 하며 DB migration은 없다. [세션 계약](../api/workout-sessions.md#진행-중-운동-취소)

2026-12-26 · 2차 배포 전 피드백. 신규 가입과 전체 초기화의 기본 휴식을 1~10회 180초, 11~12회 150초, 13~15회 120초, 16회 이상 90초로 바꿨다. `AccountRepository`가 값을 명시하며 저장된 계정의 값은 유지한다. 성장 조회는 배치별 [첫 운동 기록](../api/approved-weight-growth.md#첫-운동-기록)을 함께 반환한다. DB 스키마 변경은 없으며 PWA와 함께 배포해야 한다.

2026-12-23 · WORK 03-B. PWA v0.15.73의 시작 화면과 실제 인증 연결은 기존 인증·세션·공개 DEMO 계약을 사용한다. 공통 PostgreSQL 18.7·Flyway V87의 데이터 및 서버 API 변경은 없다. 실제 Spring과 격리 V87에서 직접 DEMO 로그인, START·snapshot·FINISH 및 OTP 흐름을 검증한 이력이다. [프런트엔드 개발 현황](../../../overload-pwa/docs/engineering/frontend.md#87-v09-적용-범위와-구현-상태). WORK 03-C-01~02는 기존 루틴과 적용 일정 응답을 사용하는 [PWA 홈 안내](../../../overload-pwa/docs/product/Overload_UI_Decision_Log_v0.9.md#work03-home-setup-decision)다. 신규 회원 생성·기본값은 [계정 프로비저닝](account-provisioning.md)을 적용한다.

2026-12-24 · WORK 03-C-01~02-R02의 홈 생성 완료는 기존 루틴 생성 응답과 후속 목록·일정 조회 계약을 사용한다. 생성 응답이 확인된 뒤 목록 조회에 실패한 경우 PWA에서 읽기 복구를 제공한다. 마지막 루틴 삭제 뒤 재등록해도 적용 일정과 서버 이력은 기존 계약으로 조회한다. [PWA 전환과 읽기 복구](../../../overload-pwa/docs/engineering/screen-transitions.md#work03-home-setup-transitions)

2026-12-22 · WORK 02-H. OTP 제한 정책은 현행 시간·횟수와 목적별 범위를 유지한다. 격리 PostgreSQL에서 실패 발급 두 건과 간격 위반 한 건을 포함해 다섯 번째 요청의 발급 제한이 반환되더라도 유효한 최신 OTP를 검증할 수 있음을 확인했다. 실제 공통 로그의 503 두 건·429 한 건·202 두 건과 36분대 안내의 관계를 [이메일 OTP 계약](email-otp.md#정책기술-제한값)에 기록했다. 같은 V87 공통 환경을 사용한다.

2026-12-22 · WORK 02-G 실발송 후속. 공통 검수에서 Resend HTTP 422와 앱 HTTP 503을 같은 요청으로 확인했다. 발신 주소 설정의 중복 표시명을 제거하고 발송 준비 검사에 주소 형태를 적용했다. 집중 로컬 발송 대역의 인증 목적 3종과 보안 알림, 잘못된 발신 설정 4종을 확인했다. DB·프런트 번들 변경은 없다. [실발송 설정](email-otp.md)

2026-12-22 · WORK 02-G-01~03. 초기화된 공통 developer 검수에서 기존 승인 Resend 설정을 사용해 실제 이메일 발급 경로를 선택적으로 열고 일별 검토 스케줄을 실행한다. 합성 검수 코드와 공개 DEMO의 기존 인증 경계를 유지한다. 일반 시작 계획의 버전별 태그 및 디로딩의 날짜별 표시 판정을 Overview에 연결했다. 공식 완료율 산식과 DB 스키마는 변경하지 않는다. 집중 단위 40건, 일회용 PostgreSQL 통합 126건에 통과했다. 기존 공통 V87에서 검토 커서가 12/6에서 12/21로 진행했고, 12/21의 예정일이 MISSED로 확인됐다. PC와 LAN TLS는 Spring UP이다. [이메일](email-otp.md) · [통계](../api/statistics.md) · [공통 환경](test-environment.md#공통-4175)

2026-12-22 · WORK 02-F-03. V87의 기존 기기 행과 Clock으로 공개 DEMO에만 실제 사용자 활동 30분·최초 로그인 2시간을 적용했다. 일반·디로딩 운동은 해당 로그인 기기의 만료 시 AUTO_CLOSED로 서버 확정 기록을 보존한다. DB migration은 추가하지 않는다. SessionPolicy·기기·권한 집중 단위 7건과 격리 PostgreSQL 통합 6건에서 30분 경계, 활동 갱신, 2시간 경계, 쿠키 수명, 일반·디로딩 운동 만료와 확정 세트 보존, 늦은 쓰기와 이전 편집 기기 거절, 생산 프로필의 계정 분리와 일일 기준 재생·실패 롤백·멱등을 확인했다. 공통 검수 V87에 동일 소스를 적용했다. [인증·보안](security-session.md#work-02-f-03-공개-demo-로그인-만료) · [운동 API](../api/workout-sessions.md#공개-체험-계정의-운동-세션)

2026-12-22 · WORK 02-F-00~02. 정식 회원의 로그인·재인증 이메일 1개와 선택 Google 최대 1개를 적용했다. Google 최초 가입은 보증된 미점유 주소만 자동 등록하고, 불확실한 주소와 기존 계정 연결은 이메일 OTP로 확인한다. 기존 CONTACT와 EMAIL 다중 연결 경로를 제거했다. [인증 API](../api/authentication.md) · [스키마](../database/schema.md#auth_identities)

공통 검수의 PostgreSQL 18.7을 V86에서 V87로 전환했다. 운동 125건·수행 세트 1,387건·루틴 17건·주간 프리셋 3건·로그인 기기 29건·세션 속성 105건과 신원 소유 정보의 전후 지문이 일치했다. [PC](http://127.0.0.1:4175/)와 [LAN HTTPS](https://192.168.0.3:4176/)에서 Spring UP, v0.15.64, Worker `ce6568c62d83c457168cc080`, 정적 파일 40개 해시를 확인했다. v0.15.62에서 최초 전환한 v0.15.63의 Google 가입 종료 상태를 정리한 후 최종 번들을 교체했다. 구 인증 계약 종료로 최소 지원은 v0.15.37에서 v0.15.64로 상향했다. 미전송 운동 및 IndexedDB 초기화는 없다. 실메일·실제 Google·iPhone·운영 전환은 수행하지 않았다.

단위 466건을 통과했다. 선택 통합 검사 350건 중 1건의 백업 복원 오류를 수정하고 복원·관리자·공개 체험 4건과 가입·이메일 변경·마이그레이션 60건을 별도로 재검증했다. 지연 FK 검사는 탈퇴 반영 후 테이블 재구성 전에 완료한다. [V87 복원 계약](database-recovery.md)

**2026-12-22 · WORK 02-C-01 기록 주간 요약.** 기존 인증 Overview에 전체 완료 이력·요청 기간 완료 회차 수·계획 부재를 추가했다. 계정과 운동 세대를 제한하고 모드 구분은 기간 회차와 실제 집계에 적용한다. 조회의 일관성과 통계 산식을 유지하며 스키마 마이그레이션은 없다. [통계 Overview](../api/statistics.md#get-apiv1statisticsoverview)

통계 계산 7건과 격리 PostgreSQL 통합 42건을 통과했다. 기간 밖 완료 이력, 삭제·진행 세션 제외, 날짜가 같은 두 완료 회차, 모드별 회차 격리와 기존 집계를 확인했다. 공통 검수는 기존 Flyway V86 클러스터에서 v0.15.58 PWA와 함께 교체했으며 확인 대상 8개 테이블의 지문이 유지됐다. [공통 검수](../../../overload-pwa/scripts/review/COMMON-REVIEW.md#work02-c-review)

**2026-12-22 · WORK 02-B-01 일괄 루틴 삭제.** 일반 루틴 삭제는 루틴 계획 이력과 변경된 전체 프리셋, 활성 일정의 실제 적용 이력을 한 트랜잭션으로 반영한다. 디로딩 임시 루틴은 기존 날짜·운동 보호와 마지막 변경의 요청 ID 재확인을 적용한다. 격리 PostgreSQL에서 대상 버전 충돌, 일정 적용 실패의 롤백, 동일 요청 재시도, 여러 프리셋 배정 해제와 운동 원본 보존을 확인했다. 데이터베이스 마이그레이션은 없다. [일반 루틴](../api/routine-management.md) · [디로딩 기간](../api/deload-periods.md)

**2026-12-19 · HOMELAB 1차 CI/CD 인증 준비.** 운영 프로필에서 예약 developer 계정의 신규 및 기존 로그인 세션을 차단한다. 고정 OTP가 허용되지 않는 예약 developer 주소에는 이메일 발송을 시도하지 않는다. 공개 DEMO, 일반 이메일 OTP 및 Google OIDC 로그인 활성화 설정은 `deploy/production/first-ci.env`로 제공하며 DEMO 일일 재생 작업은 V86을 허용한다. 서버 집중 단위 35건, 일회용 PostgreSQL의 developer 발송 차단·로컬 OTP 유지·DEMO 초기화 통합 3건, `bootJar`를 확인했다. 일반 PWA v0.15.47은 인증 검사 71건, 프로덕션 빌드와 Worker 정적 자산 해시 39개를 통과했다. 실제 HOMELAB 환경과 공급자 자격은 배포 때 확인한다. [인증 배포](auth-deployment.md#1차-cicd-테스트-인증-설정)

**2026-12-19 · WORK F 주 2일 상체·하체.** `DeloadPlanGenerator`의 기존 주 2일 편성에서 PPL 분류의 Push·Pull을 상체, Legs를 하체로 조합한다. 원본 종목, 복수 PRIMARY, 미지정 배치, 종목·세트 상한, 감량, 유산소 규칙을 공유한다. V86은 기존 초기·현재 방식·분할 CHECK의 허용 조합만 확장한다. 격리 PostgreSQL에서 옵션, 날짜 순서를 지정한 미리보기, HTTP 시작, 저장된 분할·루틴과 원본 데이터 보존을 확인했다. [디로딩 계약](../api/deload-periods.md) · [PWA 현황](../../../overload-pwa/docs/engineering/frontend.md#work-f-settings-deload-status)

공통 검수의 PostgreSQL 18.7에 V86을 적용했다. 클러스터, V1~85 이력, 사용자·인증·로그인 세션·일정·운동·디로딩·공지 지문이 적용 전후 일치했다. PC 4175 및 LAN HTTPS 4176에서 Spring Health UP을 확인했다. [검수 결과](../../../overload-pwa/docs/engineering/reports/WORK-F-SETTINGS-DELOAD.md)

**2026-12-19 · WORK E 통계 계약 확인.**

서버 HEAD `66a57d2`에서 `StatisticsService.overview` 및 `StatisticsCalculator`의 물리적 완료·계획 세트 합계와 `PlanningCalculator`의 적용 일정 이력 및 세션 시작 근거를 확인했다. PWA의 선택 주 및 주간 세트 달성 계산은 현재 Overview를 사용한다. 서버 제품 코드·DB·계약 형식 변경 없이 제품 조회 정책 문서를 갱신하고 격리 Spring/PostgreSQL에 0/66·18/66·78/66 및 부분 이력 검사를 추가했다. 전체 통계 40건 중 38건 통과, 기존 트랜잭션 관찰 검사 2건은 HTTP 500으로 실패했다. 추가 검사와 기존 주간/성장 집중 검사 6건을 통과했다. 공통 DB는 PostgreSQL 18.7/Flyway V85 동일 클러스터와 사용자·운동·계획 관련 8개 테이블 지문을 유지했다. [현행 계약](../api/statistics.md#work-e-weekly-muscle-statistics) · [PWA 구현 현황](../../../overload-pwa/docs/engineering/frontend.md#work-e-record-status).

**2026-12-19 · 공개 전 종료 권고 승인 오류 수정.** V83 도입(`69bf6a0`) 시 조회는 수행 참조에서 반복 수를 복원했으나 최종 승인 POST는 저장 JSON을 직접 역직렬화해 필수 `reps` 누락으로 HTTP 500이 발생했다. 검수 D 이전 결함이며 D의 총중량 변경과 독립적이다. 조회와 승인에서 동일한 복원 경로를 사용한다. PostgreSQL 격리 통합 검사 13건에서 수동·선택 승인, 보류, 정정·삭제 경계와 중복 재확인을 확인했다. Flyway V85를 유지하며 신규 migration은 없다. [API 계약](../api/workout-sessions.md#최종-승인) · [V83 후속 검증](../../../overload-pwa/docs/engineering/reports/WORK20-PHASE-B-R01.md#공개-전-후속-승인-검증)

**2026-12-19 · 공개 전 UI/UX 검수 D.** 운동량 추이의 맨몸 추가 중량 0을 정상 집계하도록 수정했다. Overview의 합계·원본 수행 정정·공식 승인 중량 산식 및 데이터 보호 계약은 기존 규칙을 사용한다. 관련 단위 25건·격리 통합 7건과 제품 번들 연결 검증을 통과했다. 공통 PostgreSQL 18.7은 Flyway V85의 동일 클러스터를 유지한다. [통계 계약](../api/statistics.md) · [PWA 구현·검증](../../../overload-pwa/docs/engineering/frontend.md#87-v09-적용-범위와-구현-상태)

**2026-12-18 · 공통 검수 DB.** Windows PC 4175·LAN HTTPS 4176의 전용 PostgreSQL 18.7은 Flyway V85다. `V84__admin_management.sql` 및 `V85__admin_demo_reset_and_notice_history.sql`은 직전 검수 B 교체에서 적용됐다. 홈 카드 검수 C는 기존 이력을 사용한다. [공통 검수 환경](test-environment.md#공통-4175)

**2026-12-18 · 실사용 스냅샷 저장 수정.** V83이 삭제된 세트의 종목 참조를 파기한 뒤에도 ACTIVE 운동의 과거 타이밍이 해당 ID를 포함할 수 있다. 저장 트랜잭션은 검증된 현재 스냅샷의 세트를 타이밍 수행 근거로 사용하며, 삭제 표식의 ID 예약과 기존 타이밍 검증을 적용한다. 격리 PostgreSQL 집중 검사 14건에 완료 취소·다시 수행·중복 ACK·FINISH 및 공개 DEMO와 일반 계정 만료 경계를 포함했다. [실사용 사건과 배포](../../../overload-pwa/docs/engineering/reports/WORKOUT-SAVE-INCIDENT-2026-12-17.md)

**2026-12-17 · HOMELAB 공통 인프라 연동.** Backend HEAD `fbf7643`의 작업 트리에서 저장소의 독립 운영용 Caddy 진입 파일 두 개를 정리했다. 기존 사이트와 대조할 앱 경로·헤더 조각과 별도 비공개 검수 실행 설정을 사용한다. HOMELAB은 기존 Caddy·ACME·DNS·방화벽과 CI/CD를 운영하고 Spring은 신뢰 프록시·인증·요청 제한을 담당한다. 외부 검수 호스트의 앱·API 응답에서 Cloudflare 경유가 관찰됐다. DNS-only 적용, 이전 로그 파기, 원본 ACME 발급기관은 운영 확인 대기다. [운영 책임](auth-deployment.md#운영-책임) · [외부 공급자 고지](../../deploy/production/PRIVACY-AND-RECOVERY.md#dns-only-전환과-외부-공급자-고지)

**2026-12-16 · WORK 20 Phase B (V82).** Tomcat 11.0.30과 PostgreSQL 18.7 기준, Google scope 최소화, 운영 복원 게이트 및 원본·프록시 제한, 목표 심박수 비활성화, 삭제 운동의 값 정리 및 독립 원장 체크포인트를 반영했다. 격리 환경과 실제 검수 호스트의 적용을 구분한다. v0.14.0 검수 환경 배포는 미완료다. [운영 절차](../../deploy/production/PRIVACY-AND-RECOVERY.md) · [Phase B 검수](../../../overload-pwa/docs/engineering/reports/WORK20-PHASE-B-PUBLIC-OPERATIONS.md)

**2026-12-17 · WORK 20 Phase B-R01 (V83).** 완료 평가·권고·Benchmark의 수행 참조와 삭제 연쇄를 적용했다. 운영 DB의 삭제와 독립 원장 복원에서 동일하게 파기한다. 검수 DB 3개는 PostgreSQL 18.7·V83이며 네 검수 주소의 Spring Health UP을 확인했다. [저장·검증 계약](../../../overload-pwa/docs/engineering/reports/WORK20-PHASE-B-R01.md)

**2026-12-17 · WORK 21.** PostgreSQL 18.7·V83 격리 DB에서 기준·1년·3년·다계정 데이터와 최대 50개 가상 기기의 혼합 요청을 측정했다. 50개에서 초당 223건, p95 317ms, 5xx와 타임아웃 0건을 관측했다. 쿼리·스키마·연결 풀 설정은 유지했다. 운영 처리 한계와 장시간 부하는 후속 검증 범위다. [측정 범위와 실행계획, 자원 증빙](../../../overload-pwa/docs/engineering/reports/WORK21-PERFORMANCE-AND-LOAD.md)

**2026-12-17 · Cloudflare DNS-only 검수 준비.** Backend HEAD `7313854`의 운영 프로필과 검수 작업 트리에서 Caddy 직접 연결 설정을 확인했다. Spring의 신뢰 Caddy 피어와 단일 검증 IP 계약을 사용한다. Caddy 2.10.2 격리 실행에서 IPv4·IPv6, 전달 헤더 덮어쓰기, OAuth 라우팅, 관리 경로 차단, HTTPS·캐시 정책을 확인했다. 기존 비공개 검수 Caddy의 Basic 인증과 보호 경로도 격리 검증했다. 집중 단위 67건과 세션·OTP·대역 Google PostgreSQL 통합 61건이 통과했다. 실제 배포 프로필·공개 인증서·외부 포트·활성 Edge 보호·전환 후 지연은 HOMELAB 검증 대기다. [전환 절차](auth-deployment.md#homelab-전환과-확인) · [외부 공급자 고지 범위](../../deploy/production/PRIVACY-AND-RECOVERY.md#dns-only-전환과-외부-공급자-고지)

OTP 클래스 전체에서 실패한 20건은 같은 HEAD의 격리 복사본에서 재현했다. 일부 가입 테스트가 현행 가입 문서 확인 값을 공급하지 않는다. 집중 검사는 요청 IP·이메일 제한, CSRF, 실제 OTP 검증과 세션 생성을 포함했다.

**2026-12-17 · 비공개 서버 검수 패키지.** 전용 `private-review` 프로필은 Caddy 검수 신원과 이미 초기화된 두 예약 계정을 대조해 기존 세션 경로로 로그인한다. 검수 패키지에서는 일반 이메일·Google 가입을 차단한다. 데이터베이스는 PostgreSQL 18.7·V83이다. [수동 배포 및 초기화](../../deploy/private-review/README.md)

**2026-12-16 · WORK 19-R01 (V80).** 게시 조건과 revision을 검증하는 공지 읽기 API 및 계정별 읽음 기록을 추가했다. 기존 운영 CLI로 공통·실인증·DEMO 검수 DB에 승인 공지 4종을 각각 등록했다. 승인 JSON과 게시 일정은 운영에서 재사용할 수 있도록 저장소에 보관했다. [API와 운영 명령](../api/notices.md) · [초기 등록 및 검수 기록](../../../overload-pwa/docs/engineering/reports/WORK19-R01-NOTICES.md)

**2026-12-15 · WORK 19 (V79).** Google·이메일 최초 가입에서 인증 시작에 묶은 문서 두 버전과 서버 UTC 시각을 계정 생성 거래에 함께 기록한다. 평균 BPM은 API 기본 비활성이며 V79와 복원 경로가 평균값 및 정정 이력의 평균값을 정리한다. [가입 API](../api/authentication.md) · [WORK 19 검수](../../../overload-pwa/docs/engineering/reports/WORK19-LEGAL-AND-SIGNUP.md)

**2026-12-15 · WORK 18-R01 (V78).** 전용 환경과 예약 TEST 신원을 확인한 뒤 공개 체험 로그인에 회전된 쿠키와 서버 발급 기기 UUID를 제공한다. 공개 로그인 시도는 기존 제한 저장소를 별도 범위로 사용한다. [인증 API](../api/authentication.md#이메일-로그인재인증신원)

**2026-12-15 · WORK 18 (V78).** 기존 공개 체험 기준 재생을 KST 자정 작업에 연결했다. 같은 날 재시작, 실패 롤백 및 WORK 17 복원 경계를 확인했다. [전용 DEMO 운영](local-postgresql.md#work18-public-demo)

**2026-12-15 · WORK 17 (V77).** 독립 원장에 탈퇴·초기화와 인증 변경을 기록한다. 격리 대상에 백업을 복원하고 삭제·세션·운동 세대 정합성을 확인한 뒤 해당 대상만 재개할 수 있다. 세 검수 환경에 V77을 적용했다. [운영 절차](database-recovery.md)

**2026-12-15 · WORK 16 Phase F-R01.** Google 토큰 교환과 Resend 발송의 간헐적 TLS 검증 실패를 확인했다. Windows 실연동 검수 JVM이 기존 Windows 신뢰 저장소를 사용하도록 구성했다. TLS 분류와 공급자 수락·Google 세션 생성 정보를 기존 구조화 로그에 추가하고 실연동 진단 경로를 활성화했다. 세 검수 환경은 v0.10.2, 최소 v0.4.1, V76이다. [오류 분석 및 검증](../../../overload-pwa/docs/engineering/reports/WORK16-PHASE-F-R01-AUTH-REVIEW.md)

**2026-12-15 · WORK 16 Phase E-R01.** 네 OTP 발급 경로의 응답에 실제 제한 해제 시각을 추가했다. 여러 발급 제한이 겹치면 판정 시점 기준 가장 늦은 해제를 선택한다. 격리 PostgreSQL 모의 발송 검사 2건을 통과했다. PC·iPhone 공통 검수와 Google·이메일 실연동에서 v0.10.1, 최소 v0.4.1, V76, 정상 응답을 확인했다. [발급 응답 계약](email-otp.md#http-계약)

**2026-12-15 · WORK 16 Phase E 준비.** Google 실연동 검수(3000/8080)에서 OVERLOAD 전용 발송기 준비 상태와 `OVERLOAD <auth@notify.comma.my>`를 확인했다. 검수 PWA v0.10.0과 V76을 유지했다. 공통 PC 4175·LAN HTTPS 4176은 기존 모의 인증을 사용한다. 준비 과정에서 실제 발송 및 Resend API 호출은 없었으며, 수신과 인증은 사용자 검수 항목이다. [실발송 설정](email-otp.md#resendhmac-설정과-실발송-승인)

**2026-12-15 · WORK 16 Phase C·D.** 승인된 HTML 네 OTP와 변경 보안 알림을 기존 발송기에 연결했다. HTML·일반 텍스트 및 공식 CID 워드마크를 제공하고 요청 정보는 기존 인증 경계에서 가져온다. 신규 migration은 없다. 로컬 발송·OTP 단위 31건과 격리 PostgreSQL·Spring 통합 4건을 통과했다. 공통 PC/LAN 및 Google 검수 Spring에 적용했고 V76, v0.10.0/최소 v0.4.1, 기존 PWA 릴리스와 Spring Health를 확인했다. 검수 실발송은 비활성 상태다. OVERLOAD 전용 키와 외부 사서함 수신·CID 표시는 Phase E 범위다. [이메일 계약](email-otp.md#승인된-인증-이메일과-변경-알림) · [변경 완료 통지](reauthentication-email.md#대표-재인증-이메일-변경--work-16)

**2026-12-15 · WORK 16 Phase B.** V76의 대표 이메일 변경 전용 OTP와 세션 증명 버전을 사용한다. EMAIL 로그인 신원은 별도 원자적 교체에서 공용 로그인 세대를 전진시킨다. 기존 계정·운동 세대·Google 신원·다른 기기 로그인과 편집권을 유지한다. PC/LAN 공통 검수 DB와 Google 검수 DB에 V76 적용을 확인했다. [대표 이메일 계약](reauthentication-email.md#대표-재인증-이메일-변경--work-16) · [EMAIL 로그인 주소 교체](email-identities.md) · [검증·적용 범위](../../../overload-pwa/docs/engineering/reports/WORK16-PHASE-B-EMAIL-CHANGE.md)

**2026-12-13 · WORK 11 Phase B.** Request ID와 대표 request dispatch, 안전한 예외 원인 및 쓰기 트랜잭션 결과, 작업 실행 정보, 제한된 PWA 진단 수신 및 루프백 준비 상태·지표를 제공한다. 공통 검수 v0.9.1은 기존 V74를 사용한다. [관측성 명세](../../../overload-pwa/docs/engineering/observability.md) · [진단 API](../api/client-diagnostics.md)

**WORK 11 Phase B-R02.** Spring Boot 4.1.3에서 Actuator와 BOM 관리 Micrometer를 사용한다. 직접 JVM·Hikari·HTTP 집계와 내부 JSON 관리 응답을 제거했다. 공개 Health와 진단 API, 요청·거래·업무 사건 로그는 기존 제품 계약을 사용한다. [R02 구현](../../../overload-pwa/docs/engineering/reports/WORK11-PHASE-B-R02-LIBRARY-ADOPTION.md)

**2026-12-14 · WORK 10 Phase B.** 일반 프리셋과 디로딩 일정의 기존 PUT에 교환 계약을 추가했다. 사용자 잠금과 버전을 유지하고 운동 원본은 기존 세션에 남긴다. 기존 공통 검수 DB에 V75를 적용하고 전후 14개 테이블의 지문을 대조했다. 디로딩은 V75의 배정 논리 종료와 기존 통계 원본 참조를 사용한다. [일반 프리셋 계약](../api/weekly-schedule.md#api-계약) · [디로딩 일정 계약](../api/deload-periods.md#디로딩-루틴과-일정-관리--g5-2) · [검증 보고서](../../../overload-pwa/docs/engineering/reports/WORK10-PHASE-B-WEEKLY-SCHEDULE-DRAG.md)

**2026-12-14 · WORK 11 기술 구현 COMPLETE · API Docs 감사 COMPLETE.** 제품 HTTP 경로 114/114를 문서에 연결하고 별도 루프백 관리 경로 5개를 기록했다. 인증·OAuth, 디로딩·통계·주간 일정 문서를 현행 구현과 대조했다. Backend `534ab07`에서 수행한 정적 감사다. [API 인벤토리와 갱신 기준](../api/README.md) · [감사 결과](../../../overload-pwa/docs/engineering/reports/WORK11-TECHNICAL-CLOSEOUT.md#backend-api-docs-감사) · [후속 검수](../../../overload-pwa/docs/engineering/reports/WORK11-TECHNICAL-CLOSEOUT.md#후속-검수)

**2026-12-12 · WORK 09 Phase B.** V74의 계정·운동 세대별 수치 정책을 GET 분석과 전용 PUT으로 제공한다. 계정별 권장 주수는 기존 확정 누적의 판정 기준으로만 사용한다. 생성기에서 웨이트 중량과 유산소 목표 비율을 분리하고 미리보기 증거에 연결한다. 기존 epoch, 세트·반복 및 기간 전이는 유지한다. [설정 API](../api/deload-analysis.md#put-apiv1deload-analysispolicy) · [기간 API](../api/deload-periods.md#자동-편성-경계) · [검증과 적용 현황](../../../overload-pwa/docs/engineering/reports/WORK09-PHASE-B-DELOAD-SETTINGS.md)

**WORK 07 개발 검증.** 기본 460건과 격리 PostgreSQL 1,018건이 통과했습니다. Migration과 계정 등록 검사의 인스턴스 기동을 클래스 단위로 줄였으며 각 사례의 DB와 실제 커밋 경계를 유지합니다. [실행 명령](#141-gradle-wrapper) · [검증 체계 개선 결과](../../../overload-pwa/docs/engineering/reports/WORK07-TEST-OPTIMIZATION.md)

**2026-12-12 · WORK 03 기록과 통계.** 기록 조회와 수행 후보·추이·계획을 일반/디로딩 범위로 분리한다. 디로딩의 계획 달성은 날짜별 임시 배정과 세션의 실제 배정 ID를 연결한다. 타임라인의 미측정 전체 운동 시간은 응답과 집계에서 0으로 정규화한다. V73 검수 볼륨을 재사용하고 기존 저장 타임라인으로 계산한다. 격리 PostgreSQL에서 같은 날짜의 혼합 세션 분리, 부위·근육 후보, 루틴 이력 검색과 성과 합계를 확인했다. 실제 검수 계정의 2026-09-01~12-12 범위에는 두 모드가 함께 있는 주와 월이 각 하나, 공통 종목이 10개였다. 일반 1,228세트·513,486kg과 디로딩 20세트·8,498kg이 Overview와 추이에서 일치했다. [통계 API](../api/statistics.md#work-03-기록-탭-조회) · [기록 목록 API](../api/workout-sessions.md)

WORK 03-R01의 공식 성장 후보에 `primaryMuscleName`을 추가했다. 수행 후보와 동일하게 실제 카탈로그의 활성 PRIMARY 순서를 사용하며 공식 승인 사건과 후보 자격은 유지한다. R03의 디로딩 계획에서 승인 중량이 `null`인 응답은 기존 임시 계획 계약이다. 스키마와 저장 로직은 변경 없이 재사용한다. R01~R03에서 기본 460건과 `StatisticsIntegrationTests` 40건을 통과했다. 공통 검수는 동일한 V73 볼륨을 사용하며 기존 루틴, 운동 기록, 디로딩 기간, 공식 승인 사건의 건수를 배포 전후 대조했다.

서버 단위 460건과 WORK 03 PostgreSQL 집중 2건을 통과했다. 전체 통합 1,018건 중 1,005건이 통과했다. 변경 전 HEAD에서 실패한 12건이 다시 실패했고, 별도 출력 경로에서 리소스를 찾지 못한 카탈로그 검사 1건은 표준 경로에서 통과했다.

**2026-12-12 · WORK 03 마감.** 사용자의 v0.4.6 최종 승인에 따라 A~H와 R01~R14를 완료했다. 공통 검수의 최신 지원 버전은 v0.5.0, 최소 지원은 v0.4.1이다. 기존 서버 빌드와 V73 볼륨을 사용한다. [PWA 승인 및 검증 현황](../../../overload-pwa/docs/engineering/frontend.md#87-v09-적용-범위와-구현-상태)

**2026-12-12 · WORK 06 마감.** 사용자가 v0.5.1을 최종 승인해 공통 검수 Spring의 최신 지원을 v0.6.0으로 적용했다. 최소 지원은 v0.4.1이며 v0.5.1은 선택 업데이트다. 기존 서버 클래스패스와 PostgreSQL 18.6 V73 검수 볼륨으로 재기동했다. PC 4175와 LAN HTTPS 4176의 버전·Health 응답, Flyway 성공 73건 및 계정·루틴·일정·수행·디로딩·중량 승인 등 14개 테이블의 배포 전후 지문을 대조했다. [PWA 마감과 배포 검증](../../../overload-pwa/docs/engineering/frontend.md#work06-closeout)

**2026-12-12 · WORK 08 마감.** 사용자가 Phase A·B와 R01의 v0.7.1 검수 결과를 최종 승인했다. 공통 검수 Spring의 최신 지원을 v0.8.0으로 적용했으며 최소 지원은 v0.4.1이다. PC 4175와 LAN HTTPS 4176에서 로그인 없이 Health와 선택 업데이트 정책을 확인했다. 기존 PostgreSQL 18.6 볼륨의 Flyway V73 성공 이력과 사용자 데이터·인증 세션의 배포 전후 지문이 일치했다. 공통 인증 세션 누적 방지 규칙을 계속 적용한다. [최종 마감 검증](../../../overload-pwa/docs/engineering/reports/WORK08-PHASE-A-SESSION-AUDIT.md#work08-closeout) · [격리 세션 검수 규칙](test-environment.md#work08-isolated-sessions)

**2026-12-12 · 디로딩 루틴 및 일정 관리 WORK 01.** 일반 루틴 불러오기 요청은 `sourceRoutineIds` 배열을 받는다. 기존 계정·세대·기간 잠금 아래에서 원본별 감량을 적용하고 모두 저장한 경우에만 기간 버전을 한 번 올린다. 원본이나 기존 날짜 배정에는 쓰지 않는다. 서버 단위 459건과 격리 PostgreSQL 기간 통합 47건을 통과했다. [기간 API](../api/deload-periods.md)

**WORK 01 추가 피드백.** 직접 생성·편집은 공통 태그 유효성 검사를 사용한다. 불러오기와 지정 분할로 새 정의를 만들 때 태그를 기존 JSONB의 `content.tag`로 저장한다. DB 마이그레이션이 필요하지 않다. [기간 API](../api/deload-periods.md)

**WORK 01 연장 일정.** 디로딩 날짜 배정의 저장 범위는 기간 시간대의 오늘부터 7일차까지는 권장 종료일, 8일차 이후에는 최대 종료일까지다. 연장 배정은 8일차부터 명시적으로 저장한다. 격리 PostgreSQL에서 7일차의 선배정 및 혼합 요청 롤백, 8일차 초기 휴식, 9·10일차 재조회와 과거 날짜 보호를 확인했다. 기존 V73 검수 볼륨을 재사용했다. [기간 API](../api/deload-periods.md#디로딩-루틴과-일정-관리--g5-2)

**2026-12-11 계정 등급.** 예약 UUID와 기존 영상 허용 행에서 `AccountTiers`가 TEST·FREE·PLUS를 계산한다. 서버 세션 조회와 두 영상 API가 이 판정을 사용한다. V73은 지연된 TEST 무수행 취소에서도 이미 잠겼던 날짜를 보호한다. [계정과 인증](security-session.md#계정-등급과-기능-권한) · [디로딩](../api/deload-periods.md) · [PLUS 운영](../api/standard-exercise-catalog.md#plus-수동-지정-및-해제)

격리 PostgreSQL 18.6에서 V73까지 적용해 계정·영상·디로딩·Google·Flyway 통합 검사 172건과 서버 단위 검사 458건을 통과했다. 표준 카탈로그 6판 177종(선택 가능 134종)을 새 DB에 적용하고 재적용 시 변경이 없음을 확인했다.

PHASE 1-09-C는 단일 지정 공개 계정의 고정 OTP, 서버 발급 운동 기기 ID, 10분 유휴 만료 및 수동 기준 이력 복원을 연결했다. 실제 서비스에서는 일반·내부 계정의 24시간 만료와 기존 기기 인계를 사용한다. [공개 체험 운영과 검증](local-postgresql.md#phase-1-09-c-공개-체험-계정)

PHASE 1-09-B는 91일 수행·승인 이력과 지정 날짜의 일일 순환·28일 재배치를 재현한다. B-02에서는 승인된 내부 테스트 계정의 운동 세대를 1에서 2로 전환하고 동일 트랜잭션에서 1판 루틴 12개와 수행 85건을 적용했다. 동일 요청은 중복 없이 종료됐으며 내부 계정은 이후 실제 운동을 누적한다. [실행 절차와 실제 검증](local-postgresql.md#phase-1-09-b-02-내부-계정-기준-이력-적용)

PHASE 1-04에서 공통 `catalogLoad` 작업으로 Windows 개인 개발 전용 DB에 V64와 카탈로그 3판을 적용했다. 같은 원본을 다시 적용해 변경 0건을 확인했다. 격리 통합 테스트는 검증 실패, 계획 확인, 중간 롤백, 판본과 부하 의미 충돌을 검사한다. 원본 검증, 읽기 전용 계획과 명시적 적용은 [로컬 PostgreSQL 안내](local-postgresql.md#phase-1-04-카탈로그-전용-개발-db)를 사용한다.

PHASE 1-06은 전용 Windows DB에 V65를 적용해 지정 테스트 연락처의 `LOCAL_TEST` 출처를 구분한다. 로그인과 대표 이메일 재인증에 공통 고정 OTP 정책을 적용했고, 공식 UI 초기화와 루틴 JSON 왕복으로 실제 세대 전환 및 복원을 확인했다. 일반 이메일 인증과 초기화 보호는 PostgreSQL 집중 통합 검사로 확인했다. [정책과 실제 DB 결과](local-postgresql.md#phase-1-06-전용-db-루틴-파일운동-데이터-초기화)

PHASE 1-05의 Windows 전용 DB에 일반 내부 계정과 기존 영상 접근 권한을 보존했다. 고정 OTP는 지정된 로컬 환경에서만 기존 로그인 챌린지를 사용한다. 표준 운동 UUID별 시연 조회는 기존 V54 권한·일월 한도·공급자 검증을 공유한다. [내부 계정과 검증 기록](local-postgresql.md#phase-1-05-local-account) · [시연 API](../api/standard-exercise-catalog.md#standard-exercise-demo-by-id)

**PHASE 1 최종 대조.** BACKEND `e2f5435`의 누적 스키마는 V67이며 전용 Windows 검수의 마지막 적용 카탈로그는 6판이다. V64와 카탈로그 3판은 초기 전용 DB 적용 이력이며 공통 4175의 V62는 별도 환경의 마지막 전환 기록이다. [PHASE 1 완료와 후속 단계](local-postgresql.md#phase-1-최종-상태) · [PWA 현황](../../../overload-pwa/docs/engineering/frontend.md#87-v09-적용-범위와-구현-상태)

PHASE 1-03-A는 V64에 WALKING/STAIRS 공통 활동을 추가하고 카탈로그 3판에서 계단 오르기와 스텝밀을 연결했다. 신규 선택에 기존 표준 유산소 검증을 적용하며 세션 저장·정정은 기존 STAIRS 기록 계약을 사용한다. 카탈로그 원본은 운동 136종과 제조사 41개다. 실제 DB의 V64 적용과 카탈로그 적재, PPL 대표 영상 연동은 남아 있다. [원본 및 검증](standard-exercise-handoff.md#catalog-source-phase-1-03-a)

PHASE 1-03-B-02 어시스트 운동은 기존 웨이트 계약에 연결했다. 부하 방식과 별도로 표준 UUID의 불변 부하 의미를 읽고, 권고·성장·총중량과 디로딩 계산마다 그 의미를 확인한다. 종료 권고는 서버에서 봉인한다. V63은 실제 서비스·검수 DB에 적용 전이다. PHASE 2의 디로딩 변경에서도 ASSISTANCE의 적용 중량은 승인 중량 또는 최초 중량의 원값을 유지한다. [DB 설계](../database/schema.md#v63-표준-운동의-부하-의미) · [변경과 검증](standard-exercise-handoff.md#catalog-source-phase-1-03-b-02)

**앱 버전 정책 1차 · 2026-12-10.** 공개 `GET /api/v1/app-version`은 Spring 실행 설정의 최신·최소 지원 버전을 반환한다. 디로딩 옵션 응답은 클라이언트가 알린 `deload-free` 기능을 기준으로 자율 구성을 제공한다. 버전 정책 단위 2건, 격리 DB 통합 2건과 서버 패키징을 통과했다. 전용 PC·LAN 검수 경로의 Spring 응답과 검수 계정의 구·신규 번들 호환성을 확인했다. [버전 API](../api/app-version.md) · [디로딩 계약](../api/deload-periods.md)

**WORK 04.** 공통 검수 실행기는 준비된 앱 산출물의 버전을 Spring 최신 버전으로 적용한다. API의 최소 지원 기본값은 `0.1.0`이며 변경은 별도 정책을 따른다. 버전 구성 요소를 숫자로 비교하며 자릿수 상한을 두지 않는다. [버전 API](../api/app-version.md)

**2026-12-06 V62 기준 소스 대조.** 아래 표의 대조 기준은 Backend `1f2265d`와 PWA `6d15ad2`다. 계약 링크는 최신 문서로 이어진다.

| 영역 | V62 기준과 계약 |
|---|---|
| 루틴·주간 일정·장비·파일 | 요약과 상세의 분리, 활성 장비의 신규 선택, 조합 변경 NEW 및 기존 조합 복원, 계정별 다중 프리셋·순환을 제공합니다. V60은 JSON 내보내기·가져오기, 계정 서명 메모 보호와 중복 요청 확인을 제공합니다. [루틴·파일](../api/routine-management.md) · [일정](../api/weekly-schedule.md) · [카탈로그](../api/standard-exercise-catalog.md) · [통합 검사](../../src/test/java/com/overload/overload_server/workout/RoutineIntegrationTests.java) |
| 세션·기록·오프라인 연동 | START·인계·전체 Snapshot·FINISH·자동 종료와 종료 기록 조회·일괄 정정·공식 승인을 제공합니다. 계정·세대·소유권·revision으로 쓰기를 검증하고 종료 시 기준을 봉인합니다. [세션 API](../api/workout-sessions.md) · [서버 보호 규칙](#12-진행-세션-api와-로컬-보호-연동) · [통합 검사](../../src/test/java/com/overload/overload_server/workoutsession/WorkoutSessionIntegrationTests.java) |
| 통계·성장 | 최초 계획과 인정된 대체 슬롯, 실제 유산소 측정을 사용합니다. 식별자 기반 이력 검색, 독립 분류별 계획·수행, 실제 일별 추이, 승인 사건 기반 성장을 제공합니다. [통계](../api/statistics.md) · [성장](../api/approved-weight-growth.md) · [통합 검사](../../src/test/java/com/overload/overload_server/statistics/StatisticsIntegrationTests.java) |
| 계정·운동 설정·위험 작업 | V49 조합 메모, V58 휴식 구간·알림, V59 기기 실행 환경, V61 운동 세대 초기화, V62 탈퇴·이전 로그인 보호를 제공합니다. [설정과 메모](../api/workout-online-write.md) · [세션 보안](security-session.md) · [운동 초기화](../api/workout-reset.md) · [탈퇴](../api/account-withdrawal.md) |
| 환경·디로딩 경계 | 마지막 기록의 공통 검수는 4175·Flyway V62입니다. 서버 G4/G5와 PWA G6 현황, 운영 DB의 적용 및 실기기 확인은 각각의 기록을 따릅니다. [검수 환경](test-environment.md#공통-4175) · [DB 설계서](../database/schema.md) · [G4/G5](#124-ui-v09와-디로딩-v17-연동) |

<a id="n04a-workout-reset-status"></a>

**N-05A 회원 탈퇴 · 2026-12-04.** `DELETE /api/v1/account`는 인증된 계정 UUID·기대 운동 세대와 현재 JDBC 세션의 대표 이메일 소유 증명을 검증한다. N-04A 물리 삭제를 재사용하고 계정별 OTP·연결 신원·대표 이메일·모든 JDBC 세션·기기 멤버십·시연 권한과 사용량을 함께 삭제한다. V62는 이전 익명 로그인 시도가 탈퇴 후 새 계정을 만들지 않도록 로그인 세대를 도입한다. N-05A-R부터 현재 신원의 연결 세대가 시도 세대 이하이면 다른 회원 탈퇴 후에도 로그인한다. 공용 세대 일치는 신규 계정 생성 경로에서 검사하고, 이전 시도는 더 늦은 세대에 연결된 신원에도 접근할 수 없다. N-05B에서 화면과 브라우저 폐기를 연결했고 공통 4175에 V62와 함께 적용했다. [API](../api/account-withdrawal.md) · [DB](../database/schema.md#account-withdrawal-data) · [FRONT 인계](../../../overload-pwa/docs/engineering/frontend.md#n05b-account-withdrawal-handoff)

- 검증 기준은 BACKEND `eecf566`에 N-05A 작업 트리 변경을 포함한 코드다. 집중 단위 12건, 일회용 PostgreSQL 18.6·실제 Spring 통합 196건과 별도 응답 유실 1건, BACKEND 빌드, 양쪽 `git diff --check`를 통과했다. 이메일 발송은 테스트 sender, Google은 서명된 토큰의 루프백 제공자를 사용했다. 이 N-05A 실행에는 공통 적용과 N-05B 브라우저 로컬 삭제가 포함되지 않았다. 후속 공통 전환은 [4175 환경](test-environment.md#공통-4175)에 기록했다.

- **N-05A-R 검증 · 2026-12-04.** BACKEND `eecf566`과 N-05A·N-05A-R 작업 트리 기준 단위 4건, 격리 PostgreSQL 18.6·실제 Spring HTTP 집중 통합 87건, BACKEND 빌드와 양쪽 diff 검사를 통과했다. 다른 기존 회원의 OTP 발송·Google 콜백과 탈퇴 경합, 이전 요청의 재가입·새 연결 신원 접근 차단, 미귀속 가입의 재시작과 기존 로그인 세션 보존을 확인했다. PostgreSQL에서 V61의 신원과 Flyway 체크섬을 보존하고 V62 초기 세대를 검증했다. Google 및 이메일은 테스트 제공자와 발송 대역을 사용했다. [로그인·오류 인계](../api/account-withdrawal.md#재가입)

**N-04A 전체 운동 데이터 초기화 · 2026-12-04.** `POST /api/v1/account/workout-reset`은 현재 세션의 최근 대표 이메일 증명과 계정의 기대 데이터 세대를 검증한다. PostgreSQL 사용자 행 잠금 아래 승인 요청↔사건 참조를 해소하고, 이전 세대의 운동 데이터를 물리 삭제한 뒤 세대 증가와 신규 가입 기본값 생성을 한 번에 커밋한다. 재사용 가능한 `WorkoutDataDeletion`에는 운동 데이터 삭제 책임만 있다. V61은 휴식 기본값과 디로딩 세대 초기화 트리거를 갱신한다. 공통 4175 적용은 [N-04B 통합 이후 전환](test-environment.md#공통-4175)에 기록했다. [API](../api/workout-reset.md) · [테이블 순서](../database/schema.md#workout-reset-data)

- PostgreSQL 18.6과 실제 Spring HTTP의 집중 통합 검사 247건, 단위 검사 5건과 백엔드 빌드를 통과했다. V61 격리 실행기의 기동과 정상·실패 종료를 확인했다. 활성 세션·논리 삭제 행·V60 가져오기 정보·승인 참조 순환을 포함해 이전 세대 24개 테이블의 물리 삭제를 확인했다. 가입과 동일한 기본값, 기존 휴식값 및 계정·다른 기기·다른 계정 보존을 검증했다. 기본값 생성 실패의 롤백, 연결 취소 후 재조회, 같은 기대 세대 중복 방지와 Snapshot 경합 두 방향도 확인했다. [초기화 통합 검사](../../src/test/java/com/overload/overload_server/workoutsession/WorkoutSessionIntegrationTests.java) · [마이그레이션 검사](../../src/test/java/com/overload/overload_server/database/PostgresMigrationTests.java)

<a id="n03a-routine-file-status"></a>

**N-03A 루틴 파일 · 2026-12-04.** BACKEND `1e71c4c` 기준 작업 트리에 인증 계정·현재 세대의 루틴 파일 내보내기/가져오기를 구현했다. PostgreSQL 읽기 스냅샷과 기존 루틴 생성·표준 참조 검증·계획 이력 경로를 재사용한다. 메모는 환경별 고정 `ROUTINE_SHARE_HMAC_KEY`로 같은 계정의 파일을 검증한 경우에만 V49 유일 키의 조건부 INSERT로 새 행을 만든다. V60은 기존 `routines`에 선택 열 세 개와 부분 유일 인덱스를 추가한다. 첫 신규 루틴 행에 재시도 확인 정보와 최초 응답을 저장한다. 기존 행을 백필하지 않는다. [파일과 API](../api/routine-management.md#n03a-routine-file) · [DB 구조](../database/schema.md#routines)

- 루틴 입력·메모 단위 71건과 격리 PostgreSQL 18.6·Spring 통합 78건(루틴 파일 신규 8건 포함)이 통과했다. V59→V60 전환 시 기존 루틴·계획 이력 보존, 실제 HTTP 왕복과 계정·세대·동시성·롤백·재시도 보호를 확인했다. 집중 검사 이후 BACKEND 패키징과 양쪽 `git diff --check`도 통과했고 일회용 테스트 환경은 종료했다. [루틴 파일 통합 검사](../../src/test/java/com/overload/overload_server/workout/RoutineIntegrationTests.java) · [Flyway 검사](../../src/test/java/com/overload/overload_server/database/PostgresMigrationTests.java)
- N-02·N-03B FRONT와 공통 4175의 BACKEND를 함께 갱신해 V60 전환 및 기존 데이터 보존을 확인했다. [공통 V60 검수](test-environment.md#n03-common-v60) 당시 전체 초기화·회원 탈퇴는 제품 정책 확정 상태였고 후속 N-04·N-05에서 구현·연동했다. [제품 결정](../../../overload-pwa/docs/product/Overload_UI_Decision_Log_v0.9.md#n03a-routine-sharing) · [FRONT 인계](../../../overload-pwa/docs/engineering/frontend.md#n03a-routine-file-handoff)


**M-02·M-03 / F-37·F-40·F-41·F-43 · 2026-12-04.** BACKEND `b1861fe` 기준 작업 트리에 V59 기기 실행 환경과 인증된 현재 기기 갱신을 추가했다. 현재 세션의 대표 이메일 소유 증명은 기존 연락처 조회에 표시용으로 제공한다. 계정 변경·재인증·세션 회전·원격 종료·운동 편집권 정책은 기존 조건을 사용한다. PostgreSQL 통합 검사와 393px Chromium 격리 검사로 기기 소유권, 세션별 증명, OAuth 복귀와 인계를 확인했다. 실기기·실제 인증 검수는 남아 있다. [세션 계약](security-session.md#로그인-기기와-원격-종료) · [공통 환경](test-environment.md#m02-m03-common)

- 전체 PostgreSQL 검사 941건 중 V57 개수를 고정하던 재시작 검사 1건을 수정했다. 수정 후 해당 검사를 포함한 세션·재인증·신원·마이그레이션 집중 검사 141건과 단위 검사·패키징을 확인했다.

**L-02 / F-33 · 2026-12-04.** FRONT 편집 및 실제 세트 사이 휴식 선택을 V58에 연결했다. 공통 4175는 기존 V57 전용 볼륨을 재사용했으며 백업을 격리 PostgreSQL에 복원해 기존 설정과 운동 기록을 비교했다. [공통 환경 확인](test-environment.md#l-02-공통-v58--2026-12-04) · [FRONT 구현](../../../overload-pwa/docs/engineering/frontend.md#l02-variable-rest-handoff)

**L-01 / F-33 · 2026-12-04.** BACKEND `c705879` 기준 작업 트리에서 계정 운동 설정의 휴식을 가변 목록으로 전환했다. V58은 V57의 계정별 휴식시간을 `rest_intervals` 배열로 옮기며 알림·버전·시각을 보존한다. 기존 GET·PATCH는 같은 URL에서 전체 목록을 읽고 교체한다. 계정·세대 조회, 행 잠금과 버전 검사, 변경 실패 시 롤백을 유지한다. 휴식시간 선택은 PWA 세트 완료 경로가 담당한다. 공통 4175는 상태와 Health를 읽기 전용으로 확인했으며 V57로 응답했다. L-02 편집·운동 연동 이후 V58과 함께 검수한다. [설정 계약](../api/workout-online-write.md#patch-apiv1workout-settings) · [V58 저장 구조](../database/schema.md#user_workout_settings) · [FRONT 인계](../../../overload-pwa/docs/engineering/frontend.md#l02-variable-rest-handoff)

- 집중 단위 검사 3건과 BACKEND 빌드, 일회용 PostgreSQL 18.6·Spring 통합 124건이 통과했다. V1~V58 초기화, V57 맞춤 설정 이전, 계정별 1·2·4·5개 배열의 실 HTTP 저장·재조회, 분할·삭제·경계 수정, 잘못된 요청 거부와 DB 트랜잭션 롤백, 동시 저장 충돌과 알림 보존을 확인했다. PWA의 기존 경계 선택과 타이머 복원·저장 보호 검사 7건도 통과했다. 가변 목록의 실제 PWA 타이머와 실기기 검수는 L-02 범위다. [설정 통합 검사](../../src/test/java/com/overload/overload_server/workout/WorkoutWriteIntegrationTests.java) · [마이그레이션 검사](../../src/test/java/com/overload/overload_server/database/PostgresMigrationTests.java)

**C-03 · 2026-12-03.** 종료 이력의 루틴 후보와 식별자 기반 결과를 계정·세대별로 조회한다. 운동 결과는 수행 후보의 키 계산과 실제 수행 조건을 공유한다. 검수 스크립트의 전체 순회에는 `view=ALL`을 사용한다. 쿼리 단위 3건과 격리 V57 통합 18건을 확인했다. 소규모 일회용 데이터의 `EXPLAIN ANALYZE`에서 기존 종료 날짜·종료순 인덱스를 사용했다. [종료 이력 API](../api/workout-sessions.md#종료-운동-목록)

**C-02 · 2026-12-03.** 성장 후보는 선택 기간의 공식 승인 사건으로 한정한다. 종목 단위 조회는 현재 계정·세대의 모든 배치를 대상으로 하고, 발생 시각과 사건 ID 커서로 읽는다. 배치 선택 API를 제거했다. 일회용 V57에서 HTTP 통합 검증과 실행계획 확인 후 기존 인덱스를 사용했다. [공식 승인 성장 API](../api/approved-weight-growth.md)

**B-02-R · 2026-12-03.** Snapshot·FINISH·기록 정정과 V57은 정수 초 유산소 시간 계약을 적용한다. V56의 적용 이력과 체크섬을 보존한다. 단위 428건과 일회용 Spring·PostgreSQL 통합 920건이 통과했다. V56의 위반 행은 V57 적용을 중단시키며, 유효한 데이터에서는 수행·감사 이력·종료 평가가 보존됨을 검증했다. 공통 4175의 기록된 버전은 V55다. [검증과 마이그레이션 조건](../api/cardio-actual-measurements.md#b-02-r-유산소-시간-계약)

**B-05 · 2026-12-03.** 현행 코드의 일회용 V57에서 트레드밀 Snapshot·FINISH, 종료 기록 조회, 정정·원복과 화면·DB 값 일치를 확인했다. 이 PC의 공통 4175는 중지 상태이고 기존 포인터의 DB는 V40이다. 실제 공통 검수 기동과 iPhone 검수는 대기 중이다. [격리 검증 결과](../../../overload-pwa/docs/engineering/frontend.md#b05-cardio-integration-status) · [공통 환경과 전환 조건](test-environment.md#b05-common-review)

**CD 통합 안정화 3D · 2026-12-02.** BACKEND `81e3237`과 공통 PostgreSQL 18.6의 Flyway V55를 확인했다. 아래 표에는 당시 연결과 날짜가 명시된 후속 적용 기록이 함께 있다. 현재 기준은 1.1절 상단이다.

| 영역 | 기준 계약 |
| --- | --- |
| 인증·계정 | Google OAuth와 이메일 OTP, 프로비저닝, 재인증과 신원 연결·해제, JDBC 세션과 CSRF, V51 기기 목록·원격 종료. [세션 보안](security-session.md) |
| 루틴·일정·운동 세션 | 표준 운동, 계정의 주간 프리셋, START·스냅샷·FINISH·인계, 종료 검색·배치 정정·감사·승인. [루틴](../api/routine-management.md) · [주간 일정](../api/weekly-schedule.md) · [세션](../api/workout-sessions.md) |
| 평가·통계 | 최초 계획 대조와 봉인 Benchmark, 종료 기록의 Overview·기간별 운동 추이·성장, 선택 프리셋 근육 계획. [통계](../api/statistics.md) · [성장](../api/approved-weight-growth.md) |
| 계정 운동 설정 | V49 기구 조합 메모. 현행 V58 가변 휴식 구간과 계정 알림은 같은 버전으로 관리한다. 공통 4175는 L-02 FRONT와 함께 V58에 연결했다. [설정과 메모 API](../api/workout-online-write.md) |
| 카탈로그·시연 | 표준 정보와 신규 선택 경로, ExerciseDB V2 MP4 PoC, V54 계정 허용과 일 20회·월 200회 기본 한도. [카탈로그 API](../api/standard-exercise-catalog.md) |
| DB·검증 | V55에서 폐기 함수 제거. 공통 4175는 Node·Java 호스트, PostgreSQL은 기존 Docker 볼륨. 별도 격리 단위 426건·통합 915건과 V55 집중 32건의 이전 통과 기록이 있다. [스키마](../database/schema.md) · [검수·검증](test-environment.md) |

**이전 코드 조사** 2026-11-16 (KST). Backend `732e0c3`, PWA `56993a0`의 기능·호출·저장 경로와 테스트 소스를 조사했다. 이번 문서 작업에서는 테스트·빌드·실제 DB 적용을 실행하지 않았다. V36 종료 검토 봉인·명시 전체/선택 승인과 V37 웨이트 구간 보존이 구현된 당시 스키마는 V37이었다. [세션 계약](../api/workout-sessions.md#종료-후-중량-검토와-명시-승인--v36) · [DB 구조](../database/schema.md#1차-개발의-저장-모델--v36v37)

**2026-11-16 당시 정책 점검:** 사용자 정책 3-1~3-8은 [Decision Log 10.25절](../../../overload-pwa/docs/product/Overload_UI_Decision_Log_v0.9.md#1025--2026-11-16-최신-정책-확정과-구현-경계)에 기록했다. Benchmark 최신 종료 동점 처리와 웨이트 시간 A안은 현행 유지다. InitialPlanCompletion의 거리null unknown, 종료 요약의 다른 판정, 서버 NEW 강제·공식 전체 제외/원슬롯, FINISHED 최근 실제/blur LWW 메모·전체 과거 서버 검색·독립 분류/선택 일별 조회는 미완성이다. [양쪽 구현 상태·우선순위](../../../overload-pwa/docs/engineering/frontend.md#2026-11-16-확정-정책별-구현-점검)를 따르며 기존 단계의 ‘완료’는 당시 범위다. 이번 작업은 Markdown만 수정하며 테스트·서버·DB 실행을 하지 않았다.

**이전 검증 기록(2026-11-13):** 일반 운동 코드 `a56103e39e9821657da3ef98b047f3ce136116c8`, PWA `15a0f6bee4421f799cd691fa435bc8103c1e28e2`. 표준 운동 DB 확장 1~4-C의 2026-11-11 통합 검증 이후 V35 격리 DB에서 실제 계정의 카탈로그·설정 UI와 하이 로우 보호 GIF 검토를 완료했다. 당시 스키마는 V35다. [표준 운동 인수인계](standard-exercise-handoff.md)

| 이전 단계 | 당시 상태와 근거 |
| --- | --- |
| 1차 기능 개발 코드 확인 (2026-11-16) | 실제 종료 승인 API는 최신 세션/루틴 version·현재값·출처를 검증하고 수행 정정과 분리한다. 성장 후보 groupCode 필터와 시간 구간·정정 후 현재 평가를 확인했다. 공식 평가 전체 조합 제외·대체 슬롯·독립 분류 집계·메모 API 등은 미완성이다. 상세 범위는 [세션](../api/workout-sessions.md)·[통계](../api/statistics.md)·[성장](../api/approved-weight-growth.md) 계약으로 구분한다. |
| 일반 운동 UI 검수 지원 (2026-11-13 당시) | **구현·피드백·로컬 코드 커밋·문서 동기화 완료.** ACTIVE 잠정 평가와 종료 weightReview를 읽기 전용으로 제공한다. 공식 자격·최초 평가·기록 보호는 유지하며 스키마는 V35다. 검토 전용 서비스는 정지했고 보존 데이터는 유지한다. 메모 서버 저장·G6·HTTPS 운영 및 API 연동 후 실제 iPhone 검증은 별도다. [계약](../api/workout-sessions.md) · [Frontend 현행 구현](../../../overload-pwa/docs/engineering/frontend.md#87-v09-적용-범위와-구현-상태) |
| 다중 주간 프리셋과 자동 순환 | **완료.** V30 저장·신규 계정 기본값·관리·수동 활성화·순환·누락 주차 복구와 V31 이름 저장을 구현했다. [API](../api/weekly-schedule.md) · [격리 회귀](#125-다중-주간-일정-프리셋) |
| G3 일별 검사·일반 통계·G4 분석 (기존 범위) | **기존 범위 구현. 최신 거리 미입력·대체 슬롯·독립 집계 정책은 전환 필요.** 적용 일정과 최초 근거, 통계·성장 조회, 분석 설정·epoch·주별 확정·재계산을 구현했다. [통계 API](../api/statistics.md) · [성장 API](../api/approved-weight-growth.md) · [G3·G4 구현](#124-ui-v09와-디로딩-v17-연동) |
| G5 기간·세션·프리셋 연동 | **완료.** 기간 시작·임시 계획·세션·종료, 분석 재개와 일반 프리셋 순환 정지·복귀를 구현했다. [디로딩 기간 API](../api/deload-periods.md) · [G5 연동](#124-ui-v09와-디로딩-v17-연동) |
| 표준 운동 DB 확장 4-C | V35 회원별 열람 권한과 로컬 Nginx 보호 GIF 경로를 구현했다. [인수인계](standard-exercise-handoff.md) |
| CATALOG-01·02 / SETTING-01 | **실제 API 연결과 내부 검토 승인·마감.** PWA `9c276d5`가 공개 목록·UUID 상세를 사용하고, 기존 V35 권한 검사로 하이 로우 원본을 제공했다. Backend `ed70174`는 검토 실행 스크립트의 LAN 옵션 변경이다. API·스키마는 기존 계약을 유지한다. [검토 종료](test-environment.md#catalog-검토-종료-기록) |
| 표준 운동 DB 확장 4-B | ExerciseDB V1 원본·후보·초안을 V34에 보관하고 명시적 결정으로만 표준 운동에 연결한다. [가져오기 계약](../api/standard-exercise-catalog.md#exercisedb-v1-검수-대기) · [4-B 범위](#표준-운동-db-확장-4-b) |
| 표준 운동 DB 확장 4-A | 공개 운동 UUID 상세 조회와 서버 내부 수정·검수 서비스를 제공한다. [카탈로그 계약](../api/standard-exercise-catalog.md) · [4-A 범위](#표준-운동-db-확장-4-a) |
| 표준 운동 DB 확장 3단계 | 세부 근육 기여와 그룹 실제 세트를 분리한다. 압축 편성은 전체 PRIMARY와 운동별 분할을 사용한다. [통계](../api/statistics.md) · [편성](../api/deload-periods.md#자동-편성-경계) |
| 표준 운동 DB 확장 2단계 | V33으로 일반 공개 검색과 신규 선택을 분리하고, 기존 유산소 기록 설정에 표준 운동 UUID를 연결한다. [카탈로그 계약](../api/standard-exercise-catalog.md) · [검증 범위](#표준-운동-db-확장-2단계) |
| 표준 운동 DB 확장 1단계 | **구현 완료.** V32에 표준 근육 40개, 운동 상세와 독립 검수, PRIMARY 순서, ExerciseDB 원본 연결을 추가했다. [카탈로그 계약](../api/standard-exercise-catalog.md) · [구현 범위](#표준-운동-db-확장-1단계) |
| V35 목표 스키마 (당시 검증) | **격리 검증 완료.** PostgreSQL 18.6에서 V1~V35 신규 적용, 기존 스키마 전환 및 서버 계약을 확인했다. [DB 설계서](../database/schema.md) · [ERD](../database/erd.md) |
| 실제 개발·보존·운영 DB 전환 | **별도 승인 범위.** 개인 개발의 마지막 적용 기록은 V17, 보존 검토의 마지막 직접 확인은 V24다. 대상·이력·백업과 복원 가능성을 확인한다. [실제 DB 적용 경계](standard-exercise-handoff.md#실제-db-적용-상태) |
| HOME·ROUTINE PWA | **연동·PC 검토 완료.** Frontend `e34e433`에서 V30·V31 계약을 사용한다. 최신 iPhone 실기기·설치형 PWA·HTTPS START, G6 전체 통합, 실제 DB 적용·배포는 별도다. [Frontend 현황](../../../overload-pwa/docs/engineering/frontend.md#87-v09-적용-범위와-구현-상태) |

**V31 회귀 검증.** 단위 439건, 격리 PostgreSQL 통합 844건, 패키징과 `git diff --check` 통과. 실패·건너뜀은 0건이다. [시계 안정화 기록](#운동-세션-통합-테스트-시계-안정화)

HOME·ROUTINE 연동과 검토 환경 종료를 마쳤다. G6에서는 분석·기간·세션 응답과 혼재 세션 보호를 함께 검증한다. [PWA 연동 지침](../../../overload-pwa/docs/engineering/backend-ui-v0.9.md) · [검토 종료 기록](test-environment.md#home-routine-검토-종료-기록)

아래 단계별 범위와 수치는 당시 기록이다. 현행 운영 정책과 후속 범위는 인수인계 문서를 우선한다.

#### 표준 운동 DB 확장 1단계

2026-11-10, Backend HEAD `061ede4`의 작업 트리에서 [V32](../../src/main/resources/db/migration/V32__expand_standard_exercise_catalog.sql)를 구현했다. PWA HEAD `5543e7f`의 검색 소비 경로를 확인했다. 카탈로그 조회 응답 형식과 PWA 코드는 기존 계약을 유지한다.

- 고정 UUID의 표준 근육 40개를 추가하고 기존 근육과 역할을 보존한다. PPL·전면/후면 기본값은 기존 v1.7의 대표 영역을 참고했다. PPL 28개, 전면/후면 26개에 값을 저장했고 11개는 둘 다 NULL이다. 이 기본값은 운동별 검수나 자동 편성에 연결하지 않는다.
- 신규 선택은 활성 상태, 두 검수 완료, 세트·반복 기록 방식으로 제한한다. 기존 루틴 배치, 세션 종목, 디로딩 임시 계획의 저장된 참조는 계속 수행할 수 있다. V32 적용 시 기존 운동도 검수 전에는 신규 선택에서 제외된다.
- V32 검증은 일회용 PostgreSQL 18.6을 사용했다. 전체 통합 회귀 첫 실행은 851건 중 850건 통과이며, 기존 주간 일정 저장 테스트 1건에서 `409 WRITE_CONFLICT`가 발생했다. V31 기준 코드의 별도 실행에서도 기존 세션 START 테스트에서 같은 응답이 발생했다. 최종 단위 440건, 1단계 변경 및 앞선 실패 사례를 포함한 통합 30건, 패키징과 Git 변경 검사를 통과했다.
- 실제 개발·보존 검토·운영 DB의 V32 적용 여부는 미확인이다. 1,500개 운동 등록과 개별 검수, 유산소 연동, 근육 기여 세트, 디로딩 편성, 상세 UI와 보호 GIF는 후속 범위다.

#### 표준 운동 DB 확장 2단계

2026-11-10, Backend HEAD `061ede4` 위의 1단계 작업 트리와 PWA HEAD `5543e7f`를 기준으로 구현했다. [V33](../../src/main/resources/db/migration/V33__link_standard_cardio_exercises.sql)은 기존 운동·배치·세션과 고정 요청을 그대로 보존한다. 기존 V23 활동 설정에 연결할 표준 운동과 두 검수 상태는 카탈로그 관리 데이터로 준비해야 한다.

V31 복사본의 재현 실행에서 PostgreSQL의 `clock_timestamp()`가 신규 계정 초기 분석 이력의 기록 시각보다 약 397ms 앞선 값으로 돌아가는 것을 관찰했다. 운영의 역행·잠금·버전 검사는 유지한다. 고정 시각을 쓰는 세션 테스트의 일회용 DB에서만 계정 시각에 간격을 둔다.

단위 440건, 일회용 PostgreSQL 전체 통합 855건, 최종 변경 사례 재검증 5건, 패키징과 Git 변경 검사를 통과했다. PWA의 실제 오프라인 Snapshot·FINISH 재전송 검증은 Frontend 현황에 기록한다.

#### 표준 운동 DB 확장 3단계

Backend HEAD `061ede4`의 V32·V33 작업 트리에서 구현했다. 기존 Flyway 컬럼을 사용한다. 조회용 기여 세트와 그룹 실제 세트를 추가했고, 새 디로딩 미리보기에는 분할과 전체 PRIMARY를 담는다. 이미 시작한 기간은 기존 출처·계획을 보존한다.

2026-11-10 기준 단위 테스트 443건, 일회용 PostgreSQL 전체 통합 테스트 857건, 패키징을 통과했다. 격리 환경에서 과거 근육 통계 재계산, 실제 기록 정정·삭제·복구, 시작한 계획의 보존을 확인했다. 실제 DB 적용은 별도 범위다.

#### 표준 운동 DB 확장 4-A

2026-11-11 Backend HEAD `061ede4`의 1~3단계 작업 트리에서 기존 V32·V33을 사용했다. 인증 사용자는 공개 운동의 UUID 상세를 읽을 수 있다. 내부 검수 서비스는 운동 정보·별칭·근육·분할·검수 상태와 연결 출처로 확인한 대표 GIF 참조를 한 트랜잭션에서 저장한다. 개발자가 내부 절차로 관리하며 관리자 계정·HTTP·UI는 현행 범위에서 제외한다.

단위 443건, 일회용 PostgreSQL 통합 865건, 패키징 및 PWA 회귀 548건을 통과했다. 검수 취소 후 신규 선택 차단과 기존 세션의 수행·정정·복구, 과거 통계 재계산 및 시작한 디로딩 계획의 보존을 확인했다.

당시에는 가져오기와 보호 GIF 제공을 분리했다. 이후 범위는 아래 4-B·4-C에 있다. [상세·검수 계약](../api/standard-exercise-catalog.md#get-apiv1standard-exercisesexerciseid)

#### 표준 운동 DB 확장 4-B

2026-11-11, Backend HEAD `061ede4`의 4-A 작업 트리 위에서 V34를 구현했다. 원본 파일 SHA-256과 원본 위치, 분석 후보, 한국어·분류 초안을 별개로 관리한다. 내부 서비스는 명시적 연결을 V32 출처에 기록하며, 새 운동의 두 검수 상태는 미완료로 시작한다.

실제 원본 1,500건은 일회용 PostgreSQL에서만 저장했다. 최초 1,500건, 같은 파일 재실행 0건, 누락 0건, 신규 표준 운동과 출처 연결 0건을 확인했다. 동명 6그룹·12건과 동일 안내 17그룹·43건은 감사 자료와 일치했다. GIF 접근 제어는 4-C에서 구현했다. 실제 DB 적용·공개와 GIF 이용 권리는 별도 범위다.

최종 단위 446건과 패키징을 통과했다. 전체 PostgreSQL 통합 실행 870건 중 869건을 통과했다. 계정 생성 테스트의 예상 테이블 목록에 V34를 반영한 뒤 해당 계정 테스트 모음 15건을 재실행해 모두 통과했다. PWA 회귀 548건을 통과했으며 V34 전환에 따른 PWA 변경은 검증용 fixture와 테스트에 한정했다.

#### 표준 운동 DB 확장 4-C

당시 V35는 회원 UUID별 GIF 허용 목록을 추가했다. 지금은 [V2 시연](../api/standard-exercise-catalog.md#get-apiv1standard-exercisesdemo-video)으로 대체됐다. 아래는 당시 경로다. 제공 기능은 기본 비활성이며, 활성화된 경우 기존 로그인 세션과 회원 권한, 현재 공개 운동의 대표 출처를 모두 검사한다. 로컬 Docker Compose의 Nginx는 정적 합성 GIF 전송에 기존 Backend를 사용한다. 개인 개발·보존·운영 DB 적용과 실제 미디어 제공은 별도 범위다. [구성과 후속 경계](standard-exercise-handoff.md)

최종 단위 446건, 전체 격리 통합 871건, 패키징을 실패·건너뜀 없이 통과했다. 4-B에서 별도로 재검증했던 가입 사례도 이번 전체 실행에서 통과했다. 실제 Chrome과 Nginx에서 합성 GIF 전송과 쿠키 인가를 확인했으며 PWA 자동 테스트 549건을 통과했다.

2026-11-11 최종 문서·통합 검증에서도 전체 단위·통합·패키징을 새로 실행해 같은 건수로 통과했다. V35 원본 가져오기, Chrome 합성 GIF, PWA 오프라인 재전송과 계정·세션 경계를 별도 재검증했다. [최종 검증 결과](standard-exercise-handoff.md#최종-검증-결과)

#### 임시 인증 데이터 자동 정리 · 2026-12-11

Backend `b82f3a8` 기반 작업 트리에 매일 서버 현지 시각 03:30의 Spring 정리 작업을 추가했다.
만료 OTP·종료된 등록 후보·수명이 끝난 제한 행·만료 Google 바인딩 속성을 삭제한다. 진행 중인
로그인과 유효한 제한을 보존하며 기존 Spring Session 만료를 사용한다. DB 스키마·인덱스와 HTTP 계약은
현행과 동일하다. [보존 기준](email-otp.md#임시-인증-데이터-자동-정리) · [운영 설정](security-session.md#임시-인증-데이터-정리)

**격리 검증.** 단위 454건, PostgreSQL 18.6 인증·세션 통합 331건, Flyway 통합 29건과
`bootJar`를 확인했다. 운영 프로필은 운동 스케줄을 끈 격리 서버에서 짧은 테스트 주기로 자동 삭제를
확인했다. 실제 운영 배포와 운영 DB 실행은 별도 확인 범위다.

#### 이메일 저장·표시·인증 제한 · 2026-12-11

Backend `1ef4569` 기반 작업 트리에 V72의 EMAIL 주소 암호화·HMAC 검색 및 키 검증을 추가했다.
연락처 조회는 마스크만 반환한다. OTP는 주소 원문을 저장하지 않고 IP 한도에 먼저 도달하면 주소별
한도와 챌린지 작업을 생략한다. 기존 검수·운영 DB 적용 상태는 별개다.
[OTP 계약](email-otp.md) · [키·Cloudflare·Caddy 배포](auth-deployment.md)

격리 검증에서 Flyway 35건과 Google·연락처·연결·JDBC 세션 회귀가 통과했다. 가입 테이블 목록과
탈퇴 후보 픽스처를 V72에 맞춘 뒤 단위 검사 458건, OTP·재인증·가입·탈퇴 통합 검사 101건과
`bootJar`가 통과했다. 실제 운영 프록시, 발송, Google 연결과 운영 DB는 배포 단계에서 확인한다.

#### 현황 갱신

**공통 상태 표기.** 완료는 구현과 해당 단계 검증을 마친 상태, 진행 중은 구현을 시작한 상태, 예정은 구현 전, 검증 대기는 구현 후 필수 확인이 남은 상태, 보류는 선행 작업이나 결정이 필요한 상태다.

**공통 갱신 기준.** 기능·단계를 마감하거나 API·스키마·주요 결정·테스트 환경·선행조건이 바뀌면, 작업 담당자가 자기 저장소의 개발 현황에서 해당 항목을 갱신한다. 확인 날짜, 검증 기준 커밋, 구현한 범위와 남은 범위, 실제 실행한 검사와 결과 및 미검증 범위, 다음 작업·위험·선행조건, 변경된 현행 계약 링크를 기록한다. 커밋 전 검증은 당시 HEAD와 검증한 작업 트리 범위를 함께 적고, 검증한 코드 커밋과 문서 커밋을 구분한다. 이번 작업 커밋은 생성 후 최종 보고에 적는다. 실제 DB 적용·사용자 승인·실기기 결과와 격리 검증은 각각 기록한다.

---

## 2. 기술 스택 및 버전 관리

### 2.1 기본 기술 스택

| Category | Technology |
|:---|:---|
| Language | Java 25 LTS |
| Framework | Spring Boot 4.1.3 · Actuator · BOM 관리 Micrometer 1.17.3 |
| Framework Core | Spring Framework 7.x |
| Build Tool | Gradle Wrapper 9.8.2 |
| Database | PostgreSQL 18.6 |
| Persistence | 운동 도메인: Spring Data JPA / Hibernate (008-0C V2 매핑), 인증·계정: JDBC 유지 |
| Validation | 도메인 입력 파서·검증 규칙과 DB 제약 |
| Security | Spring Security, OAuth2, JDBC Spring Session, CSRF |
| DB Migration | Flyway (007-1A 도입, Boot BOM 관리) |
| Testing | JUnit / Spring Boot Test |
| Integration Testing | Testcontainers PostgreSQL (007-1A 도입, Boot BOM 관리) |
| API Documentation | OpenAPI (도입 예정) |

### 2.2 버전 관리 원칙

- Java 25 LTS를 프로젝트의 기본 Java 버전으로 사용합니다.
- 실제 프로젝트의 Java Toolchain 설정을 기준으로 판단합니다.
- Gradle Wrapper를 사용합니다.
- 가능한 경우 Spring Boot의 의존성 관리 기능을 활용합니다.
- 라이브러리 버전을 불필요하게 개별 지정하지 않습니다.
- 신규 의존성 도입 전 기존 의존성으로 해결 가능한지 검토합니다.
- 라이브러리 업데이트 시 호환성과 빌드 결과를 확인합니다.
- 최신 버전이라는 이유만으로 무조건 업데이트하지 않습니다.

### 2.3 Spring Boot 4 호환성

Spring Boot 4 및 Spring Framework 7을 기준으로 구현합니다.

특히 다음 사항을 확인합니다.

- Spring Boot 4의 모듈화된 Starter 구조
- Jakarta 기반 라이브러리 사용
- Spring Security 호환성
- Hibernate 및 Spring Data JPA 버전
- 테스트 관련 의존성 구성
- 외부 라이브러리의 Spring Boot 4 지원 여부

Spring MVC를 사용하는 경우
`spring-boot-starter-webmvc`를 우선 검토합니다.

과거 Spring Boot 2 또는 3 기준 코드를
검증 없이 복사하여 사용하지 않습니다.

---

## 3. 프로젝트 아키텍처

### 3.1 기본 아키텍처

Overload 백엔드는 도메인 중심 패키지 구조를 사용합니다.

각 도메인 내부에서는 책임에 따라 계층을 분리합니다.

기본 요청 처리 흐름:

```text
HTTP Request
     |
     v
Controller
     |
     v
Service
     |
     v
Repository
     |
     v
Database
```

계층별 책임:

| Layer | Responsibility |
|:---|:---|
| Controller | HTTP 요청 및 응답 처리 |
| Service | 비즈니스 로직 및 트랜잭션 |
| Repository | 데이터베이스 접근 |
| Entity | 영속성 모델 및 도메인 상태 |
| DTO | 계층 외부와의 데이터 전달 |

### 3.2 현행 패키지 구조

`src/main/java/com/overload/overload_server`의 기능 패키지에 Controller·Service·DTO와 데이터 접근 코드를 둔다. `account`·`auth`·`security`는 계정·인증·세션, `catalog`는 표준 운동·시연, `routine`은 루틴·주간 일정, `workout`과 `workoutsettings`는 계정 설정·기구 메모, `workoutsession`은 진행·정정·승인, `completion`·`statistics`·`deload`는 완료 판정·조회·디로딩을 담당한다. `http`·`persistence`는 HTTP 오류와 DB 공통 배선을 제공한다. 작은 기능에 하위 패키지를 일률적으로 만들지 않는다. [패키지](../../src/main/java/com/overload/overload_server/) · [Spring HTTP 계약](../api/)

소유자는 Security principal에서 확인하고, 운동 데이터에는 현재 데이터 세대를 함께 검증한다. 저장의 트랜잭션 경계는 Service가 소유한다. 엔티티 저장과 잠금에는 Spring Data JPA, 인증·장치·집계 및 구체적인 SQL이 필요한 쓰기·읽기에는 JDBC를 사용한다. 조회 결과는 명시적 DTO로 반환하고 계정 데이터가 섞이지 않게 조회 조건에 소유 범위를 사용한다.

### 3.3 의존성 방향

다음 규칙을 따릅니다.

- Controller는 Service를 호출합니다.
- Service는 Repository를 통해 데이터를 조회 및 변경합니다.
- Repository는 영속성 관련 책임만 수행합니다.
- Controller에서 Repository를 직접 호출하지 않습니다.
- Repository에 비즈니스 정책을 구현하지 않습니다.
- Entity가 Controller나 HTTP 계층에 의존하지 않도록 합니다.
- 도메인 간 직접 의존은 필요한 경우에만 허용합니다.
- 순환 의존성을 만들지 않습니다.

### 3.4 구조 단순화

공통 판단 기준은 `AGENTS.md` 4.3~4.4절을 따릅니다.
계층별 책임은 유지하되 형식적인 Service 인터페이스·추상 Repository·중간 위임 계층은 필요할 때만 둡니다.

---

## 4. Java 코드 작성 규칙

### 4.1 Java 기본 원칙

- Java 25의 안정적인 표준 기능을 활용합니다.
- Preview 기능은 명시적인 승인 없이 사용하지 않습니다.
- 명확한 타입과 이름을 사용합니다.
- 불필요한 형변환을 피합니다.
- null 가능성을 명확하게 처리합니다.
- 변경 가능한 상태를 최소화합니다.
- 부작용이 없는 로직은 순수 함수로 구현하는 것을 우선합니다.

### 4.2 네이밍 컨벤션

| Element | Convention | Example |
|:---|:---|:---|
| Class | PascalCase | `WorkoutService` |
| Interface | PascalCase | `WorkoutRepository` |
| Method | camelCase | `createWorkout()` |
| Variable | camelCase | `workoutDate` |
| Constant | UPPER_SNAKE_CASE | `MAX_PAGE_SIZE` |
| Package | lowercase | `workout.service` |
| DTO | 역할 기반 | `CreateWorkoutRequest` |

### 4.3 의존성 주입

- 생성자 주입을 기본으로 사용합니다.
- 필드 주입을 사용하지 않습니다.
- 순환 참조를 허용하지 않습니다.
- 의존성이 과도하게 많아지면 클래스의 책임을 재검토합니다.
- 테스트를 위해 불필요한 Setter를 생성하지 않습니다.

### 4.4 DTO 설계

요청 및 응답 DTO는 명확하게 구분합니다.

권장 네이밍:

```text
CreateWorkoutRequest
UpdateWorkoutRequest
WorkoutResponse
WorkoutDetailResponse
WorkoutSetResponse
```

- 요청 DTO와 응답 DTO를 분리합니다.
- JPA Entity를 API 요청 및 응답으로 직접 노출하지 않습니다.
- 단순한 데이터 전달 객체는 Java record 사용을 우선 검토합니다.
- 외부 API에서 필요한 필드만 노출합니다.
- DTO에 비즈니스 로직을 과도하게 포함하지 않습니다.
- API DTO와 영속성 모델의 변경 영향을 분리합니다.

### 4.5 Null 및 Optional

- 반환값의 부재를 표현할 때 `Optional`을 적절히 사용합니다.
- Entity 필드나 DTO 필드에 Optional을 무분별하게 사용하지 않습니다.
- null이 허용되는 필드와 필수 필드를 명확하게 구분합니다.
- `Optional.get()`의 무조건적인 사용을 피합니다.
- 불필요한 null 반환 및 중복 null 검사를 줄입니다.

### 4.6 Lombok

Lombok은 필수 의존성으로 간주하지 않습니다.

도입하는 경우 다음 규칙을 적용합니다.

- JPA Entity에 `@Data`를 무분별하게 사용하지 않습니다.
- Entity의 equals/hashCode 및 toString에 관계 필드가 포함되지 않도록 주의합니다.
- 생성자와 필드 변경 가능성이 명확하게 드러나도록 합니다.
- Lombok 사용 여부는 프로젝트 내에서 일관되게 유지합니다.

---

## 5. Spring Boot 계층별 규칙

### 5.1 Controller

Controller는 HTTP 계층을 담당합니다.

주요 책임:

- HTTP 요청 수신
- 요청 DTO 바인딩
- 입력 형식 검증
- 인증된 사용자 정보 전달
- Service 호출
- HTTP 상태 및 응답 DTO 반환

Controller에서 하지 말아야 할 작업:

- 복잡한 비즈니스 로직 처리
- Repository 직접 호출
- JPA Entity 직접 수정
- 트랜잭션 관리 로직 구현
- 통계 및 운동 볼륨 계산
- 데이터베이스 관련 세부 처리

### 5.2 Service

Service는 애플리케이션의 작업 단위와
비즈니스 규칙을 처리합니다.

주요 책임:

- 비즈니스 요구사항 구현
- 도메인 규칙 적용
- 트랜잭션 경계 정의
- 사용자별 데이터 접근 검증
- 데이터 생성 및 수정 흐름 제어
- 필요에 따른 도메인 간 작업 조정

비즈니스 규칙이 특정 Entity의 상태와
직접 연관되는 경우 Entity 내부 구현도 검토합니다.

Service가 단순한 Repository 호출만 반복한다면
불필요한 계층이나 메서드가 없는지 검토합니다.

### 5.3 Repository

Repository는 데이터 접근 책임을 담당합니다.

규칙:

- Spring Data JPA의 기본 Repository 기능을 우선 검토하되, 기존 JDBC가 더 명확하고 효율적이면 유지할 수 있습니다.
  JDBC를 JPA로 바꾸는 것 자체를 목표로 삼지 않습니다.
- 인증·계정 및 007-1B 내부 프로비저닝은 기존 JDBC를 유지합니다.
  신원·운영 seed·트랜잭션 계약은 [계정 프로비저닝 문서](account-provisioning.md)를 따릅니다.
- 008-0C는 기존 개인 종목·운동 설정 V2 매핑과 운동 전용 JPA 관리자를 추가합니다.
  기본 JDBC 관리자와 Spring Session은 유지하며 [트랜잭션 규칙](#73-트랜잭션)을 따릅니다.
- 단순 CRUD는 제공되는 Repository 기능을 우선 사용합니다.
- 복잡한 조회가 필요할 때 명시적인 Query를 검토합니다.
- N+1 문제가 발생하지 않도록 조회 패턴을 확인합니다.
- 조회 목적에 맞게 Entity, DTO Projection 등을 선택합니다.
- 사용자 소유 데이터는 소유자 조건을 고려해 조회합니다.
- 필요한 경우 페이지네이션을 적용합니다.
- DB 조회가 필요한 비즈니스 정책의 최종 판단은 Service에서 수행합니다.

### 5.4 설정 관리

- 설정은 `application.yml` 및 환경별 설정으로 관리합니다.
- 민감 정보는 환경변수 또는 별도 비밀 관리 수단을 사용합니다.
- 환경별 차이는 Spring Profile로 명확하게 분리합니다.
- 설정값을 코드에 하드코딩하지 않습니다.
- 복잡한 설정 그룹은 `@ConfigurationProperties` 사용을 검토합니다.
- 설정 파일에 사용하지 않는 옵션을 미리 추가하지 않습니다.

### 5.5 프레임워크 활용과 검증

- Spring Boot·Spring Data JPA의 기본 기능으로 수동 CRUD·반복 SQL·데이터 매핑을 줄일 수 있는지 검토합니다.
- Spring 표준 기능으로 충분하면 자체 구현을 추가하지 않습니다.
- 단순화 전후 주요 SQL 쿼리 수, N+1, 불필요한 데이터 로딩, 트랜잭션 일관성을 확인합니다.
- 실행 성능·메모리 사용과 코드 가독성을 함께 비교하고, 실제 개선 근거로 접근 방식을 선택합니다.
- 인증·계정의 JDBC 및 운동 JPA 혼용을 변경할 때는 기존 트랜잭션·보안 계약을 먼저 확인합니다.

---

## 6. 도메인 모델링 규칙

### 6.1 주요 도메인

Overload의 주요 도메인은 다음과 같습니다.

| Domain | Responsibility |
|:---|:---|
| User | 사용자 및 계정 관리 |
| Exercise | 운동 종목 관리 |
| WorkoutSession | 운동 세션 관리 |
| WorkoutExercise | 세션 내 운동 종목 관리 |
| WorkoutSet | 세트별 운동 기록 |
| Routine | 운동 루틴 관리 |
| RoutineExercise | 루틴에 포함된 운동 종목 관리 |
| Statistics | 운동 통계 및 분석 |

### 6.2 도메인 관계

```text
User
 |
 ├── WorkoutSession
 |       |
 |       └── WorkoutExercise
 |                 |
 |                 ├── Exercise
 |                 |
 |                 └── WorkoutSet
 |
 └── Routine
         |
         └── RoutineExercise
                   |
                   └── Exercise
```

위 관계는 초기 개념 모델입니다.

실제 JPA 연관관계 및 테이블 구조는
도메인 요구사항에 맞춰 확정합니다.

### 6.3 운동 세션

`WorkoutSession`은 한 번의 운동 활동을 나타냅니다.

설계 시 고려할 속성:

- 운동 세션 ID
- 사용자 ID
- 운동 날짜
- 시작 시각
- 종료 시각
- 운동 상태
- 생성 및 수정 시각

운동 날짜와 실제 시작 시각은
서로 다른 개념으로 취급합니다.

운동 세션이 완료되지 않은 상태도 고려합니다.

### 6.4 운동 종목과 세트

`WorkoutExercise`는 운동 세션에서 수행한
개별 운동 종목을 나타냅니다.

`WorkoutSet`은 실제 수행한 세트 기록을 나타냅니다.

세트 기록의 주요 데이터:

- 세트 ID
- 운동 종목 수행 ID
- 세트 순서
- 중량
- 반복 횟수
- 세트 유형
- 완료 여부
- 메모

세트 유형 및 상태는 최종 설계의 MVP 범위를 따릅니다.
후속 확장의 구체적인 값은 별도 명세 없이 추가하지 않습니다.

### 6.5 운동 중량

운동 중량은 정확한 소수 계산이 필요합니다.

- Java `BigDecimal` / PostgreSQL `NUMERIC` 계열은 최종 설계 2절의 후보 방향을 따릅니다.
- 기본 저장 단위는 kg입니다.
- 부동소수점 오차가 발생할 수 있는 계산을 지양합니다.
- 음수 중량 등 유효하지 않은 값에 대한 검증을 적용합니다.
- 실제 허용 범위와 소수 자릿수는 도메인 명세로 확정합니다.

체중 운동이나 보조 중량을 사용하는 운동은
일반적인 중량 운동과 기록 방식이 다를 수 있으므로
중량이 0이라는 이유만으로 잘못된 기록으로 처리하지 않습니다.

### 6.6 운동 볼륨

기본적인 운동 볼륨 계산식은 다음과 같습니다.

```text
Set Volume = Weight × Reps

Total Volume = Sum(Set Volume)
```

계산 시 최종 설계의 확정 정책과 대조할 사항:

- 워밍업 세트 포함 여부
- 미완료 세트 처리
- 체중 운동 처리
- 보조 중량 처리
- 실패 세트 처리
- 결과의 정밀도 및 반올림

확정된 운동 계산 정책은 최종 설계를 따르며, 상세 정책을 이 문서에 중복 정의하지 않습니다.
명세에 없는 계산 정책을 임의로 추가하지 않습니다.

### 6.7 개인 최고 기록(PR)

PR은 단순히 하나의 최대 중량만 의미하지 않을 수 있습니다.

예시:

- 최대 수행 중량
- 특정 중량에서의 최대 반복 횟수
- 추정 1RM
- 최대 운동 볼륨

각 PR은 계산 기준과 데이터 출처가 명확해야 합니다.

추정 1RM 등의 계산식은
별도 도메인 명세를 통해 정의합니다.

### 6.8 도메인 불변식

Entity와 Service는 데이터의 일관성을 유지해야 합니다.

예시:

- 세트는 유효한 운동 종목 수행 기록에 속해야 합니다.
- 운동 세션은 유효한 사용자에게 속해야 합니다.
- 다른 사용자의 운동 기록을 임의로 수정할 수 없어야 합니다.
- 운동 완료 상태 전환은 정의된 조건을 따라야 합니다.
- 세트 순서는 동일한 운동 종목 수행 내에서 일관되어야 합니다.

규칙은 애플리케이션 검증과
필요한 DB 제약조건을 함께 고려합니다.

---

## 7. JPA 및 트랜잭션 규칙

### 7.1 Entity 설계

- Entity는 데이터베이스 영속성 모델로 사용합니다.
- Entity를 API 응답에 직접 사용하지 않습니다.
- Entity 간 연관관계는 필요한 경우에만 설정합니다.
- 기본 생성자와 식별자 관리 방식은 JPA 규칙을 따릅니다.
- 무분별한 Setter 공개를 지양합니다.
- 상태 변경은 의미 있는 도메인 메서드를 우선 검토합니다.
- 컬렉션 관계를 불필요하게 전부 로딩하지 않습니다.

### 7.2 연관관계

- 단방향 관계로 충분하다면 단방향을 우선합니다.
- 양방향 연관관계는 실제 필요성이 있을 때 적용합니다.
- 모든 연관관계를 EAGER로 설정하지 않습니다.
- 필요한 조회에 따라 Fetch Join, Entity Graph, Projection 등을 검토합니다.
- Cascade 및 Orphan Removal은 생명주기 관계가 명확한 경우에만 적용합니다.

### 7.3 트랜잭션

트랜잭션 경계는 기본적으로 Service 계층에서 관리합니다.

- 변경 작업에는 `@Transactional`을 적용합니다.
- 조회 전용 작업에는 `@Transactional(readOnly = true)` 사용을 검토합니다.
- 트랜잭션 범위는 가능한 한 짧게 유지합니다.
- 하나의 작업에서 데이터 일관성이 필요한 변경을 함께 처리합니다.
- 외부 네트워크 호출을 긴 DB 트랜잭션 내부에서 수행하지 않습니다.
- 트랜잭션의 전파 및 롤백 정책을 이해하고 적용합니다.
- Spring Proxy 기반 트랜잭션의 Self-invocation 문제를 고려합니다.

### 7.4 영속성 컨텍스트

- 영속 상태와 준영속 상태의 차이를 이해합니다.
- Dirty Checking을 올바르게 활용합니다.
- 불필요한 `save()` 호출을 반복하지 않습니다.
- Lazy Loading을 무분별하게 발생시키지 않습니다.
- API 응답 직렬화 과정에서 Lazy Loading이 발생하지 않도록 합니다.
- OSIV 비활성화를 기본 방향으로 검토합니다.
- 조회 및 DTO 변환에 필요한 데이터는 명시적인 트랜잭션 안에서 확보합니다.

### 7.5 동시성 처리

동시에 같은 운동 기록을 수정하는 상황을 고려합니다.

- 동시 수정으로 데이터가 유실될 가능성을 검토합니다.
- 필요한 경우 Optimistic Locking을 검토합니다.
- `@Version` 적용 여부를 도메인별로 판단합니다.
- 버전 충돌 시 사용자에게 명확한 오류를 전달합니다.
- 필요한 경우 중복 요청 방지 또는 멱등성 처리를 적용합니다.
- 불필요한 비관적 락 사용을 지양합니다.

일반 온라인 수정의 낙관적 잠금과 진행 세션의 writerEpoch/revision 검사를 구분합니다.
진행 스냅샷의 원자 저장·중복 판정은 Task 009 v1.0 7절을 따릅니다.
하위 변경에 JPA `@Version`이 자동 반응한다고 가정하거나 모든 엔티티에 기계적으로 적용하지 않습니다.

---

## 8. PostgreSQL 및 DB Migration

### 8.1 데이터베이스 설계

현행 목표 스키마의 관계는 [ERD](../database/erd.md), 전체 컬럼·제약조건과 보존 규칙은 [DB 설계서](../database/schema.md)를 참고합니다. 실제 개발 DB에 적용된 버전은 별도로 확인합니다.

- PostgreSQL을 기본 RDBMS로 사용합니다.
- 테이블과 컬럼 이름은 `snake_case`를 사용합니다.
- Primary Key와 Foreign Key를 명확하게 정의합니다.
- 필요한 경우 UNIQUE, NOT NULL, CHECK 제약조건을 적용합니다.
- 자주 사용하는 조회 조건을 기준으로 인덱스를 검토합니다.
- 무분별한 인덱스 추가를 피합니다.
- 삭제 정책과 데이터 보존 요구사항을 명확하게 정의합니다.

### 8.2 데이터 타입

| Data | Java | PostgreSQL |
|:---|:---|:---|
| Domain Identifier | UUID | UUID |
| Weight | BigDecimal | NUMERIC |
| Repetitions | Integer | INTEGER |
| Workout Date | LocalDate | DATE |
| Timestamp | Instant | TIMESTAMPTZ |
| Status | Enum | VARCHAR 또는 별도 매핑 |

도메인 UUID와 소유권·세대 제약의 적용 범위는 최종 설계 6절을 따릅니다.
Spring Session 관리 테이블 등 프레임워크 내부 식별자는 해당 스키마와 구분합니다.
이미 구현한 컬럼의 자료형·정밀도는 [DB 설계서](../database/schema.md)를 확인합니다.

Enum 저장 방식은 확장성을 고려하여 결정하며,
변경 가능성이 있는 Enum에서 ORDINAL 저장을 피합니다.

### 8.3 날짜 및 시간

- 서버에서 관리하는 시점 데이터는 UTC를 기준으로 처리합니다.
- 실제 이벤트 시각은 `Instant` 사용을 우선합니다.
- PostgreSQL에서는 `TIMESTAMPTZ` 사용을 검토합니다.
- 운동 날짜는 사용자의 시간대를 기준으로 별도 관리합니다.
- 사용자 시간대는 필요한 경우 IANA Zone ID로 관리합니다.
- 타임존이 없는 날짜와 타임존이 있는 시점을 혼동하지 않습니다.
- 테스트에서는 서버의 기본 시간대에 의존하지 않습니다.
- 시간 의존 로직은 `Clock` 주입을 검토합니다.

### 8.4 DB Migration

스키마 변경의 실행 기준은 [Flyway migration](../../src/main/resources/db/migration/)입니다. 현재 로컬 PostgreSQL·Flyway 구성과 검증 명령은 [로컬 실행 문서](local-postgresql.md)를 따릅니다.

규칙:

- DB 스키마 변경은 Migration 파일로 관리합니다.
- 이미 적용된 Migration 파일을 임의로 수정하지 않습니다.
- 새로운 변경은 새로운 Migration으로 추가합니다.
- 운영 데이터에 영향을 주는 변경은 별도로 검토합니다.
- 테이블 또는 컬럼 삭제 시 기존 데이터 손실을 확인합니다.
- 마이그레이션과 Entity 정의의 일치 여부를 검증합니다.
- 운영 환경에서 `ddl-auto=update`에 의존하지 않습니다.
- Flyway 도입 이후에는 Hibernate의 `validate` 사용을 우선 검토합니다.

### 8.5 조회 성능

- N+1 Query 발생 여부를 확인합니다.
- 대량 데이터를 한 번에 메모리로 불러오지 않습니다.
- 이력 조회에는 페이지네이션을 고려합니다.
- 대규모 통계는 DB 집계와 애플리케이션 계산 중 적합한 방식을 선택합니다.
- 필요 없는 연관 데이터를 조회하지 않습니다.
- 실제 측정 없이 성능 최적화를 과도하게 진행하지 않습니다.

---

## 9. REST API 설계 규칙

### 9.1 API 기본 원칙

- REST API를 기본으로 사용합니다.
- JSON을 기본 요청 및 응답 데이터 형식으로 사용합니다.
- 리소스 중심의 URI를 설계합니다.
- HTTP Method의 의미를 준수합니다.
- 적절한 HTTP Status Code를 반환합니다.
- API 변경 시 Backend와 Frontend가 같은 최신 계약으로 전환되도록 영향과 적용 순서를 검토합니다.

기본 API Prefix:

```text
/api/v1
```

### 9.2 URI 네이밍

- URI는 소문자를 사용합니다.
- 리소스 이름은 복수형 명사를 우선합니다.
- URI에서 동사 표현을 지양합니다.
- 경로 깊이를 불필요하게 늘리지 않습니다.
- 식별자 이름은 API 전체에서 일관되게 사용합니다.

예시:

```http
GET    /api/v1/standard-exercises/search-data
GET    /api/v1/workout-settings
PATCH  /api/v1/workout-settings
POST   /api/v1/workout-sessions
GET    /api/v1/workout-sessions/{sessionId}
GET    /api/v1/routines
```

위 경로의 요청·응답 조건은 [온라인 설정](../api/workout-online-write.md), [세션](../api/workout-sessions.md), [루틴](../api/routine-management.md)의 현행 계약을 따릅니다. 개인 운동 GET은 제거됐고 POST/PATCH는 차단 경계만 유지합니다.

### 9.3 HTTP Method

| Method | Purpose |
|:---|:---|
| GET | 리소스 조회 |
| POST | 리소스 생성 또는 정의된 작업 실행 |
| PUT | 리소스 전체 교체 |
| PATCH | 리소스 일부 변경 |
| DELETE | 리소스 삭제 |

HTTP Method의 멱등성 특성을 고려합니다.

### 9.4 HTTP Status Code

| Status | Usage |
|:---|:---|
| 200 | 정상 조회 또는 처리 |
| 201 | 리소스 생성 |
| 204 | 반환 본문이 없는 정상 처리 |
| 400 | 잘못된 요청 |
| 401 | 인증되지 않은 요청 |
| 403 | 접근 권한 부족 |
| 404 | 존재하지 않는 리소스 |
| 409 | 데이터 상태 또는 버전 충돌 |
| 422 | 의미적으로 처리할 수 없는 요청(필요 시) |
| 500 | 서버 내부 오류 |

상태 코드 사용 기준을 API 전체에서 일관되게 유지합니다.

### 9.5 요청 및 응답

성공 응답은 API별 DTO를 직접 반환합니다. 공통 성공 래퍼는 두지 않습니다. HTTP 204는 본문 없이 반환하며, 헤더는 해당 API와 추적 계약을 따릅니다.

- 요청 DTO와 응답 DTO를 명확히 구분합니다.
- Entity를 직접 직렬화하지 않습니다.
- 사용자가 변경할 수 없는 필드는 요청에서 제외합니다.
- 서버가 관리하는 값은 서버에서 생성합니다.
- API 필드의 이름과 데이터 타입을 일관되게 유지합니다.
- 변경 가능한 필드와 불변 필드를 구분합니다.

### 9.6 페이지네이션

운동 이력과 같이 데이터가 누적되는 조회에는
페이지네이션을 적용합니다.

- 페이지 크기에 상한을 둡니다.
- 정렬 기준을 명확하게 정의합니다.
- 동일한 데이터 집합에 대해 안정적인 정렬을 사용합니다.
- 대규모 데이터 조회 시 필요한 경우 Cursor 기반 페이지네이션을 검토합니다.

### 9.7 API 계약 관리

- API 변경 시 요청 및 응답 구조를 확인합니다.
- Breaking Change는 `AGENTS.md` 15절의 사전 승인과 양쪽 저장소의 전환 조율을 따릅니다.
- 필드 변경은 최신 설계·입력 의미·현재 데이터 보호를 검토하며, 구버전 호환성 전용 계층은 기본으로 추가하지 않습니다.
- OpenAPI 도입 이후 문서와 구현을 일치시킵니다.
- 실제로 존재하지 않는 Endpoint를 구현 완료로 표시하지 않습니다.

<a id="screen-read-contract"></a>

### 9.8 화면 준비에 필요한 조회 계약

화면 첫 표시에 쓰이는 API를 변경할 때는 [PWA 전환 규칙과 Git 사례](../../../overload-pwa/docs/engineering/screen-transitions.md)를 함께 확인합니다.

- 첫 표시의 요약과 선택 후 필요한 상세를 기존 계약에 맞게 제공한다. 홈은 [루틴 목록의 요약](../api/routine-management.md#응답)과 선택 루틴의 상세, 기록은 [주간 Overview](../api/statistics.md#get-apiv1statisticsoverview)와 범위별 [종료 목록](../api/workout-sessions.md#종료-운동-목록)을 사용한다. 동일한 기간 사실이나 개별 목록 항목을 반복해서 읽는 쿼리가 생기는지 확인한다.
- 후보 목록과 선택 결과에는 안정된 식별자·정렬·페이지 경계를 유지한다. 조회 성공 0건, 권한 거부·삭제·세대 불일치와 일시적인 오류에는 각 계약의 응답을 반환한다. 읽기 중 일정 활성화나 세션 저장이 필요해지는 흐름을 만들지 않는다.
- 서버의 소유권·데이터 세대와 버전 원본, no-store 및 쓰기 전 재검증을 보존한다. PWA 메모리의 유효 데이터 재사용과 HTTP·Service Worker 캐시 정책은 각각의 계약을 적용한다.
- API·DB 회귀에서는 빈 결과, 다른 계정·세대, 수정·삭제 사이의 목록과 상세, 연속 페이지의 정렬과 중복을 확인한다. PWA가 관련 첫 화면을 표시하는 시점과 네트워크 요청 수는 해당 화면 검사로 검증한다.

---

## 10. 입력 검증 및 예외 처리

### 10.1 입력 검증

Jakarta Validation을 기본 검증 도구로 사용합니다.

예시 어노테이션:

- `@NotNull`
- `@NotBlank`
- `@Size`
- `@Min`
- `@Max`
- `@DecimalMin`
- `@Valid`

규칙:

- 입력 데이터의 형식과 필수 여부를 검증합니다.
- 검증 기준은 실제 도메인 규칙을 따릅니다.
- DTO 형식 검증과 비즈니스 규칙 검증을 구분합니다.
- 클라이언트 검증이 존재하더라도 서버에서 다시 검증합니다.
- 범위가 확정되지 않은 필드에 임의의 제한을 설정하지 않습니다.

### 10.2 예외 처리

공통 예외 처리는 `@RestControllerAdvice`를 우선 사용합니다.

- 도메인 오류와 시스템 오류를 구분합니다.
- 예외를 의미 없이 포괄적으로 처리하지 않습니다.
- 예외를 무시하고 정상 응답으로 변환하지 않습니다.
- 로그에 문제 분석에 필요한 정보를 남깁니다.
- 내부 Stack Trace를 API 응답에 노출하지 않습니다.
- 사용자에게 이해할 수 있는 오류 메시지를 제공합니다.

### 10.3 오류 응답 형식

- 명시적으로 처리하는 도메인·애플리케이션 오류는 의미에 맞는 HTTP 오류 상태와 `{"code":"…"}` 중심 JSON을 사용합니다. `code`는 안정적인 UPPER_SNAKE_CASE 문자열이며, 추가 필드는 기능별 계약에 명시된 경우에만 사용합니다. 내부 예외나 SQL 상세를 노출하지 않습니다.
- 기존 인증 오류의 상태·본문·헤더를 유지합니다. OAuth 리다이렉트, 본문 없는 응답, MVC 기본 오류, 컨테이너·프록시 오류는 각 경계를 따릅니다. 기능별 계약을 넘어 공통 오류 래퍼나 `ProblemDetail`을 일괄 적용하는 규약은 없습니다.
- [RequestIdFilter](../../src/main/java/com/overload/overload_server/http/RequestIdFilter.java)는 REQUEST·ERROR 디스패치에 서버 생성 UUID를 `X-Request-ID` 응답 헤더와 로그 MDC에 제공합니다. ERROR 재디스패치는 같은 요청 ID를 재사용하고 외부 요청 헤더는 신뢰하지 않습니다. 추적 ID를 본문 필수 필드로 추가하지 않습니다. 필터 진입 전에 거절된 요청에는 헤더가 없을 수 있습니다.

공통 요청·오류 형식은 [9절](#9-rest-api-설계-규칙), 개별 요청·응답 및 오류 코드는 각 기능의 API 계약을 적용합니다.

---

## 11. 인증 및 인가

### 11.1 기본 원칙

사용자별 운동 기록은
반드시 인증된 사용자 기준으로 관리합니다.

- 인증과 인가를 구분합니다.
- 모든 보호 대상 API에 접근 제어를 적용합니다.
- 서버는 클라이언트가 전달한 사용자 ID를 신뢰하지 않습니다.
- 사용자 정보는 검증된 인증 컨텍스트를 기준으로 조회합니다.
- 다른 사용자의 데이터에 대한 접근을 차단합니다.
- 관리자 권한이 필요한 기능은 명시적으로 구분합니다.

### 11.2 Spring Security

Spring Security를 인증 및 인가의 기본 도구로 사용합니다.

- MVP 인증은 최종 설계 3절의 Google OIDC + 이메일 OTP(Resend), Spring Session JDBC/PostgreSQL 기반 쿠키 세션을 따릅니다.
- Spring Security·Session JDBC 기반은 007-1C-1, 이메일 OTP 서버는 007-1C-2에서 도입했고 Resend 실수신·로그인도 검증했습니다.
- 007-1C-3A에서 공식 OAuth2 Client 기반 Google OIDC를 추가했습니다. 로컬 서명/JWKS·PostgreSQL 테스트와
  실제 Google 브라우저 검증은 구분하며, 설정·활성화·API는 [Google OIDC 문서](google-oidc.md)를 따릅니다.
- 이메일 OTP의 상태·트랜잭션·제한·환경 설정은 [이메일 OTP 문서](email-otp.md)를 따릅니다.
- 현재 세션·쿠키·CSRF·보안 응답 및 후속 연동 계약은 [보안·세션 문서](security-session.md)를 따릅니다.
- 보호 대상 Endpoint와 공개 Endpoint를 명확히 구분합니다.
- 인증되지 않은 접근에 적절한 오류를 반환합니다.
- CORS는 허용할 Origin을 명시적으로 설정합니다.
- 운영 환경에서 무분별한 전체 Origin 허용을 피합니다.
- HTTPS 사용을 전제로 운영 환경을 설계합니다.

### 11.3 MVP 쿠키 세션 인증

세션 수명·재인증·계정 운영은 최종 설계 3절을 따릅니다.
애플리케이션 JWT 및 Access/Refresh Token 발급 흐름을 별도로 도입하지 않습니다.

- Google OIDC 응답의 서명·만료·Issuer·Audience 및 state/nonce를 검증합니다.
- 서버 비밀키를 코드나 저장소에 포함하지 않습니다.
- 세션 고정 방지 및 로그아웃·계정 작업에 따른 세션 폐기를 적용합니다.
- 인증 실패와 인가 실패를 구분합니다.
- CSRF 방어와 HttpOnly/Secure/SameSite Cookie 속성을 최종 설계에 맞게 적용합니다.
- 구체적인 Cookie·CORS·배포 환경의 기술 계약은 구현 전 검증합니다.

### 11.4 사용자별 데이터 접근

사용자 소유 데이터는 조회 시점부터
접근 권한을 검증할 수 있도록 설계합니다.

예시 개념:

```text
Authenticated User
        |
        v
Workout Service
        |
        v
Find Workout by ID + Owner
        |
        v
Authorized Data Access
```

운동 ID만 알고 있다는 이유로
다른 사용자의 기록을 조회하거나 변경할 수 없어야 합니다.

---

## 12. 진행 세션 API와 로컬 보호 연동

### 루틴 중심 중량·메모·대체 후속 설계 — 2026-11-13

**확정 정책 / 후속 구현·검증 전.** [제품 10.21절](../../../overload-pwa/docs/product/Overload_UI_Decision_Log_v0.9.md#1021--루틴-중심-중량메모대체-정책--2026-11-13-후속-확정), [루틴](../api/routine-management.md#2026-11-13-후속-확정-정책과-현재-http의-경계), [세션](../api/workout-sessions.md#2026-11-13-후속-확정-정책과-구현-경계)이 아래 구현 기록의 상충 설명을 대체한다.

- 현재 승인 원본은 `RoutineWeightPlacement.approvedWeight`와 배치별 `ProgressChangeEvent`다. 개인 조합별 공식 중량 원본·다른 루틴 동기화는 만들지 않는다. 조합이 유지된 START는 `RoutineRepository.planForWorkoutStart`→`InitialPlan.copy`로 승인값을 보존한다.
- `RoutineService.apply`와 `RoutineRequests`는 표준 운동·제조사·중량 방식 변경 저장을 기존 배치 제외+같은 위치 NEW로 처리하도록 전환한다. 사용자 확인값으로 최초/승인값을 초기화하고 옛 benchmark를 연결하지 않는다. 같은 조합 복귀도 새 배치이며 정상 첫 운동부터 기존 권고 산식으로 평가한다. 조합이 같거나 저장 전 취소일 때 불필요한 배치를 만들지 않는다.
- 최근 중량은 `performed_sets`·`session_exercises`·세션의 유효 실제 기록에서 읽는다. 원본 루틴 배치나 공식 자격/TODAY_ONLY 여부로 정규·임시 출처를 배제하지 않는다. 조합은 사용자·세대와 함께 정확히 비교하고 nullable 제조사·부하를 wildcard로 해석하지 않는다. 없음/실패 구분, 최근 세션·마지막 세트의 정렬/동률·ACTIVE 포함 범위와 인덱스는 구현 확인이며 현재 첫 페이지 참고 로직을 계약으로 확정하지 않는다.
- 최신 메모는 사용자·세대·조합별로 조회/수정/삭제하는 독립 저장 책임이다. null 조합의 유일성·소유권을 보장하고 메모 버전/잠금을 루틴 승인과 분리한다. 메모 이력·수행별 스냅샷·개인 장비 엔터티를 추가하지 않는다. HTTP·DTO·오류·자동 저장/오프라인 재시도/동시 수정은 아직 확정 구현이 아니다.
- `WorkoutAssessment`의 현재 Context와 `WorkoutSnapshotService.context/approvals`·`WorkoutRecordService.recoverContext`는 장비 조합을 공식 문맥으로 격리하지 않는다. 후속 구현은 오늘만 원계획 조합 변경의 **세션 공식 평가 전체 제외**, 새 배치 계보와 승인 대상/실제 수행 조합 검증을 적용한다. 일반 미수행의 전체 완료 제한·추가/초과의 첫 N개·기존 권고 산식·최초/현재 평가 분리를 유지한다.
- 원계획 슬롯↔실제 대체 운동 연결과 적용 사실의 표현을 마련하고 네 분류·첫 PRIMARY 순서·원계획 세트를 검사한다. 현재 `primary_order` 저장·정렬은 있지만 분류/순서가 없거나 불명확한 자료를 임의로 인정하지 않는다. `InitialPlanCompletion`·`PlanningCalculator`·G4 `DeloadCandidateCalculator`는 같은 인정 결과를 사용하되 완료 종목 비율·날짜별 최고 단일 세션·E/N 산식은 유지한다. 실제 운동량은 실제 운동으로 한 번 집계한다.
- G5는 원본 정규 배치의 승인 중량으로 편성하고 확정한 디로딩 임시 계획과 일반 원본의 독립성을 유지한다. 개인 최근값을 G5 원본 승인값 대신 쓰거나 디로딩 수행으로 일반 승인·평가를 갱신하지 않는다.
- 기존 개발 데이터·더미·구형 API의 이관/호환 비용은 최소 설계의 전제가 아니다. 신규 기능의 수행·승인·정정/복구·확정 요청 무중복·소유권 정합성은 유지한다. 실제 Flyway 적용 상태·초기화 절차는 구현 단계에서 별도 확인한다. 이번 문서 단계는 DB·코드 변경을 허용하지 않는다.

**변경 기록:** 후속 설계와 기존 1.1·12.1~12.5절 구현 현황을 분리했다. 변경은 Markdown에 한정하며 새 HTTP/DDL·평가 ruleVersion·검증 성공을 선언하지 않는다.

현행 기준은 [Task 009 v1.0](../tasks/task-009-redesign-v1.0.md)입니다. 다음은 서버 구현과 현재 Frontend/IndexedDB 연동의 원칙입니다. V17 실제 개발 환경 검증 범위는 [로컬 PostgreSQL 안내](local-postgresql.md)를 따릅니다.

### 12.1 전송과 중복 판정

- 일반 종목·루틴·설정 관리는 온라인 API로 처리합니다. 범용 명령·영수증/feed를 만들지 않습니다.
- 진행 운동은 완료·종료·재연결 시 전체 확정 스냅샷을 받습니다. 미완료 초안은 공식 수행으로 저장하지 않습니다.
- 사용자 소유·세대 확인, 세션 행 잠금, 상태·writerEpoch·revision·도메인 검증과 저장을 하나의 운동 트랜잭션으로 처리합니다.
- 동등 epoch/revision/내용은 중복 성공이며 최근 활동 시각을 연장하지 않습니다. 다른 내용, 낮은 revision, 이전 epoch는 덮어쓰지 않습니다.
- finish는 최종 스냅샷 저장과 명시 종료를 원자 처리하고 동일 종료 재시도에 기존 결과를 반환합니다.

### 12.2 편집 권한과 24시간 보존

[오프라인 운동 데이터 보호 정책](../../../overload-pwa/docs/product/Overload_UI_Decision_Log_v0.9.md#offline-workout-protection)을 적용합니다. 기기 인계 뒤 새 권한은 서버 확정 상태에서 시작하고, 구 epoch의 쓰기는 기존 검증으로 차단합니다.

- 세대와 무관하게 사용자별 ACTIVE 하나를 DB 제약으로 보장합니다. deviceId는 인증 수단이 아니며 별도 editorProof·기기 비밀 토큰은 도입하지 않습니다.
- 명시적 편집 권한 인수 시 epoch를 증가시키고 revision을 0으로 초기화하며 서버 확정 상태를 반환합니다. 이전 기기의 승인은 필요 없습니다.
- START와 실제 확정 운동 상태 저장 후 24시간이면 AUTO_CLOSED로 마지막 서버 완료 기록을 보존합니다. takeover·조회·중복·무변경 snapshot·승인 해결은 기한을 연장하지 않습니다. 만료 시각을 실제 운동 종료 시각으로 사용하지 않습니다. V14와 요청/예약 작업의 만료 처리로 구현합니다.
- START/GET/TAKEOVER/SNAPSHOT/FINISH에서도 만료를 확인합니다. 늦은 스냅샷으로 자동 종료 기록을 다시 열거나 덮어쓰지 않습니다.

### 12.3 데이터 무결성과 구현 경계

[종료 후 누락 수행 복구 경로](../api/workout-sessions.md#누락-완료-수행-복구)는 CD-02에서 제거했다. 종료 확인은 고정 FINISH 및 상세를 사용하며 과거 복구가 확정한 수행·감사 이력은 보존한다.

<a id="workout-record-server-follow-up"></a>

### 운동 기록 정정 최종 승인 이후 서버 후속 범위 — 2026-11-29

CD 후 현재 정정은 웨이트·유산소 복수 수정과 삭제를 단일 PATCH·단일 트랜잭션에서 처리한다. 실제 경사도는 허용되는 유산소 유형에서 수행 실측 및 정정에 반영한다. 종료 당시 평가 및 권고와 승인 사건은 보존하며, 수행·달성·통계를 갱신한다. 기존 GET assessment는 폐기했다. [종료 기록 계약](../api/workout-sessions.md#선택-수행-정정삭제) · [유산소 실측](../api/cardio-actual-measurements.md)

- PostgreSQL을 단일 서버 원본으로 사용하고 불변 계획·승인 사건·최초 종료 평가는 보존합니다.
- IndexedDB는 이미 시작한 운동의 로컬 복원용입니다. 새 운동의 오프라인 시작·자동 병합·Redis·주기적 heartbeat는 도입하지 않습니다.
- V1~V9 이력은 수정하지 않습니다. 정식 V10은 폐기 컬럼·테이블만 제거합니다. 2026-10-31 사용자 승인으로 개인 로컬 `127.0.0.1:5433/overload_dev`의 V8→V9→V10 적용·기존 데이터 보존 검증을 완료했습니다. [로컬 PostgreSQL 안내](local-postgresql.md)를 확인하고, 다른 DB·후속 파괴적 migration에는 별도 승인을 받습니다.

### 12.4 UI v0.9와 디로딩 v1.7 연동

정책은 [디로딩 v1.8](../../../overload-pwa/docs/product/Overload_Deloading_Design_Specification_v1.8.md), 화면과 연동은 [PWA G6 지침](../../../overload-pwa/docs/engineering/backend-ui-v0.9.md)을 적용합니다. 상세 제품 규칙은 제품 명세에서, 요청·응답·오류·잠금은 각 API 계약에서 관리합니다.

**2026-12-08 · PHASE 2-02.** 서버 `68161fd2`와 PWA `44d6643` 소스를 기준으로 정책·계획 문서를 갱신했다. G4의 V46 대체 슬롯과 G5의 기간·세션 기반은 기존 구현이다. D1~D5의 생성·최근값·공개 권한 보완은 2-03 예정이며 G6는 2-04에서 진행한다. 이번 검증은 문서 diff·링크·정책 일관성에 한정한다. 격리 실행, 실제 DB 적용 및 실기기 검수는 2-05에 기록한다. [PHASE 2 개발 계획](../plans/phase-2-deloading.md)

**2026-12-08 · PHASE 2-03.** 서버 `8da1b42` 기준 작업 트리에서 v1.8 편성·감량, 일반 최근 실적 범위, 공개 계정의 임시 계획 삭제와 무수행 정리를 반영했다. 기존 G4, 기간 종료·복귀, 승인 사건과 세대 보호를 공유한다. 마이그레이션과 요청·응답 필드 변경은 없다. 이전 규칙의 미리보기 토큰은 새 시작에서 거절한다. [집중 검증과 G6 인수인계](../plans/phase-2-deloading.md#2-03-서버-인수인계)

**2026-12-11 · 디로딩 루틴과 일정.** V71은 계정·운동 세대의 디로딩 루틴 정의를 분리하고 날짜별 배정 스냅샷과 세션의 기존 FK를 유지한다. 직접 생성·일반 루틴 감량 불러오기·보관·배정 변경은 기간 버전과 동일 요청 보호를 공유한다. 미배정은 휴식이며, 재선택은 변경 가능한 날짜에만 적용한다. 디로딩 단위 94건과 일회용 PostgreSQL의 기간·세션·마이그레이션 검사 107건을 통과했다. [기간과 루틴 API](../api/deload-periods.md) · [Flyway V71](../../src/main/resources/db/migration/V71__separate_deload_routines_and_assignments.sql)

Windows 전용 검수 DB `overload_catalog_dev`의 V70 백업과 명시 휴식 0건, 진행 기간·세션 0건을 확인한 뒤 V71을 적용했다. 루틴, 세션, 수행 세트, 유산소 결과, 디로딩 기간·날짜별 계획의 적용 전후 지문은 일치했다. PC 4175·15184와 LAN HTTPS 4176에서 새 PWA와 Spring Health `UP`을 확인했다.

**2026-12-10 · 디로딩 자율 구성.** V70의 `FREE/FREE`와 명시 휴식 날짜를 도입했다. 기간·계정·운동 세대·버전 잠금을 공유하며 빈 날짜의 루틴 복사, 임시 루틴 생성과 휴식 지정을 저장한다. 직접 만든 계획에는 원본 루틴 출처가 없고 운동 START에서 기존 임시 계획 스냅샷을 사용한다. 서버 단위 검사 20건과 일회용 PostgreSQL 통합 검사 3건을 통과했다. 기존 전용 검수 DB의 V69 백업을 확인한 뒤 V70을 적용하고 Spring Health `UP`을 확인했다. [기간 API](../api/deload-periods.md)

- [G4 분석](../api/deload-analysis.md)은 신규 기본 ON, 설정·epoch·독립 후보·주별 확정·과거 정정 재계산과 조회를 구현했습니다. [G3 일별 검사와 일정 이력](../api/weekly-schedule.md)은 G4 ON/OFF와 독립입니다.
- [G5 기간과 임시 계획](../api/deload-periods.md) 및 [디로딩 세션](../api/workout-sessions.md#g5-2-디로딩-세션)은 시작·기간 내 실행·완료·취소·자동 완료와 일반 쓰기 보호를 구현했습니다. 원본 프리셋·순환과 복귀는 12.5절을 확인합니다. [일반 통계](../api/statistics.md)는 전체 실제 수행량과 일반 예정 루틴 달성을 구분합니다.
- 2026-11-08 Backend `e9824ba80311`의 격리 V24→V29 검증에서 계획·수행·봉인 평가·고정 요청·승인 사건·정정·일별 판정과 이전 Flyway 체크섬을 대조했습니다. 당시 Backend 단위 432건·통합 816건 및 assemble이 통과했고 실제 보존 DB 이행은 수행하지 않았습니다. 프리셋까지 포함한 후속 회귀는 12.5절에서 확인합니다.

**기존 DB 적용 경계.** 공통 검수는 [4175의 최신 전환 기록](test-environment.md#공통-4175)을 따릅니다. 개인 개발·보존·운영 DB 적용과 G6 통합은 별도입니다. V25는 기존 계정을 자동 등록하지 않으며, 미설정 계정의 신규 일반 START와 일정 저장에는 설정 부재 오류를 적용합니다. 기존 검토·개인 DB에 V25나 `T_adopt` 이행을 실행하지 않았습니다. 적용 전 대상과 비소급 경계, 승인된 실행 방법, 쓰기 중단과 영구 백업의 격리 복원, 재개 전 검증을 확인합니다. V30의 [기존 계정 전환](../api/weekly-schedule.md#v1-출시-전-전환)도 별도입니다. G6 이전 PWA는 디로딩 세션의 null `InitialPlan.routineId`를 받아들이지 않으므로 혼재 기록을 노출하는 배포는 별도로 검증합니다. [분석 설정 이행 계약](../api/deload-analysis.md#v25v26와-명시적-기존-계정-이행)

**남은 제품·연동 검토.** 운영 카탈로그 분류 검증, 제조사별 추가 시계열 및 디로딩 전용 종목 노출, 0회 초안과 양의 정수 완료 검증의 경계를 구분합니다. G6는 계정·세션 시간대 차이, 타 기기 미전송, 10일차 활성 세션 경합, 8일차 안내 범위와 혼재 세션의 동기화 보호를 검증합니다.

---

### 12.5 다중 주간 일정 프리셋

**1단계 구현.** V30과 가입 트랜잭션은 [프리셋·상태 테이블과 초기화](../api/weekly-schedule.md#v30-프리셋-저장-기반과-신규-계정-초기화)를 제공한다. 가입 시 실제 일정 적용은 시작하지 않는다.

**2단계 구현.** [프리셋 API](../api/weekly-schedule.md#2단계-api-계약)는 읽기 전용 전체 조회, 빈 프리셋 생성, 요일 편집, 수동 적용, 프리셋 삭제를 제공한다. START와 같은 사용자 행 잠금 아래 실제 적용 이력의 공통 쓰기 경로를 사용한다. 루틴 논리 삭제와 전체 프리셋의 배정 해제는 같은 트랜잭션에서 실행한다. G3/G4와 일반 운동 통계는 기존 불변 적용 근거를 사용한다. 당시 PWA에는 단일 일정 계약이 남아 있었다.

**3단계 구현.** [자동 순환 설정과 복구](../api/weekly-schedule.md#자동-순환-설정) 및 [G5 원본 선택·정지·복귀](../api/deload-periods.md#주간-일정-프리셋과-순환-복귀)를 제공한다. 기존 tick은 G5 자동 완료 → 순환 → G3 → G4 순이다. 순환은 계정별 트랜잭션에서 사용자 행 잠금과 다음 전환 시각을 재검증한다. V30의 활성 ID와 다음 전환 시각을 사용한다. 당시 실제 DB 적용과 PWA API 연결은 후속 범위였다.

**4단계 최종 감사.** 기존 V30의 사용자·세대 복합 참조, 표시 순번 제약, 배정 배열 크기를 확인했다. 요일 중복과 루틴 소유권·삭제 상태는 사용자 잠금 아래 API에서 검증한다. 프리셋은 현재 편집 상태를, `weekly_schedule_versions`는 당시 적용 근거를 맡는다. 운영 코드에서 일반 일정의 실제 적용은 `AppliedWeeklySchedule.apply` 한 곳에서 기록한다. 기존 V24 전환 함수와 G5의 역사적 원본 필드는 당시 근거를 보존한다.

V30 마감 당시 격리 회귀에서 단위 438개와 PostgreSQL 통합 840개가 통과했다. 실패와 건너뜀은 0개였다. 빈 DB의 V1~V30 적용과 V24→V30 전환을 검증했다. 재기동 첫 tick의 G5 복귀와 별도 계정의 누락 주차 복구, START 사용자 잠금 중 순환 건너뛰기, 반복 실패 계정과 정상 계정의 격리, 지연 전환 이후 최초 MISS·정정·복구를 검증했다. 당시 PWA 연동과 실제 DB 적용은 후속 범위였다.

**V31 이름 저장 및 PWA 연동.** 이름 변경은 사용자·세대·프리셋 소유권과 상태·프리셋 버전, 일반 쓰기 보호를 확인한다. 적용 이력과 순환 상태는 유지한다. HOME·ROUTINE의 실제 OTP·저장·재조회와 이름 변경 후 순환·배정 보존을 PC Chrome과 전용 V31 서버에서 검증했다. [이름 변경 계약](../api/weekly-schedule.md#v31-프리셋-이름-변경) · [Frontend 현황](../../../overload-pwa/docs/engineering/frontend.md#87-v09-적용-범위와-구현-상태)

#### 운동 세션 통합 테스트 시계 안정화

V31 검토 후 전체 회귀에서 843개 중 821개가 통과했고 운동 세션 테스트 22개가 실패했다. 로그인 뒤 테스트 시계를 과거로 이동하면서 세션 발급 시각이 미래가 되어 운동 로직 진입 전에 HTTP 401을 반환했다. 동일한 실패는 V31 이전 `a5b47d6`에서도 재현했다.

`5b5b136`은 OTP 로그인 전에 시나리오 기준 시각을 적용하고 테스트가 끝나면 공유 시계를 복구한다. 정상 세션 조회와 발급 시각 이전 요청 거부를 확인하는 회귀를 추가했다. 운영 코드와 인증 정책은 유지했다. 이전 실패 22개와 신규 회귀 1개를 먼저 통과한 뒤 2026-11-10 Gradle Wrapper의 `test integrationTest assemble`로 단위 439개·격리 PostgreSQL 통합 844개·패키징을 검증했다. 실패와 건너뜀은 0개였다. [테스트 소스](../../src/test/java/com/overload/overload_server/workoutsession/WorkoutSessionIntegrationTests.java)

### 12.6 근육별 독립 집계와 주간 프리셋 계획 — 2026-11-13

**정책 확정 / 일부 구현·후속 구현 필요.** [통계·추적 v1.4 ST-24~31·4.3절](../product/Overload_Statistics_and_Tracking_Design_Specification_v1.4.md#4-근육별-세트-집계), [현재 HTTP와 후속 경계](../api/statistics.md#분류별-독립-집계와-선택-프리셋-계획--2026-11-13)를 따른다. 앞선 루틴 중심 중량·메모·대체 정책, 공식 증감 평가, 정정/삭제/복구, ST-17~23·DL-08/G4·G5 산식은 유지한다.

| 실제 경로·현재 책임 | 필요한 후속 연결 |
|---|---|
| [StatisticsCalculator.java](../../src/main/java/com/overload/overload_server/statistics/StatisticsCalculator.java)는 원본 실제 세트와 날짜별 계획을 집계한다. `contribute`는 근육·부위/역할 중복을 제거하고 실제 `contributionSets`에 1.0/0.5를 적용한다. | 계획 기여를 추가하고 네 수준을 원본에서 각각 직접 계산한다. 근육 매핑 부위별 `groupActuals`를 운동의 직접 부위 분류로 단정하지 않는다. 원본/참여 정수·기여 소수·반복/볼륨을 분리한다. |
| [StatisticsRepository.java](../../src/main/java/com/overload/overload_server/statistics/StatisticsRepository.java)는 사용자·현재 세대·기간의 유효 종료 수행과 현재 활성 근육 매핑을 읽는다. `Mapping`에는 근육 부위/역할만 있다. | 운동 분할·검수된 직접 부위 분류의 입력 근거를 확인하고 연결한다. 누락·미확정을 역산하지 않으며 원본 전체 세트는 보존한다. 조회 성능·소유권·일관성을 검증한다. |
| [PlanningCalculator.java](../../src/main/java/com/overload/overload_server/statistics/PlanningCalculator.java)는 날짜별 적용 이력·InitialPlan에서 계획과 루틴 달성을 계산한다. | 과거 계획 경로를 현재 선택 프리셋으로 치환하지 않는다. [WeeklyScheduleStore.java](../../src/main/java/com/overload/overload_server/routine/WeeklyScheduleStore.java)의 배정과 기존 루틴 조회를 재사용해 선택 프리셋 월~일 출현별 현재 계획을 읽는다. 동일 루틴의 반복 요일은 각각 센다. 프리셋에 운동/중량 사본을 저장하지 않는다. |
| [StatisticsResponse.java](../../src/main/java/com/overload/overload_server/statistics/StatisticsResponse.java)는 참여 정수 `Weight`와 실제 기여 `contributionSets`를 구분한다. | 계획 기여·전면/후면·PPL·운동 직접 부위·분류 확인 필요·선택 프리셋 계획의 응답은 미구현이다. HTTP·DTO·오류 표현은 후속 계약이며 임의 필드나 경로를 확정하지 않는다. |

PRIMARY 1.0 / SECONDARY 0.5는 계획/실제의 세부 근육 기여에만 적용하는 근사 계수다. 상위 세 수준은 검수된 운동 분류와 원본 세트를 사용한다. 여러 PRIMARY·SECONDARY의 기여 합을 상위·전체 물리적 세트로 쓰지 않으며 현재 참여 값을 0.5로 덮어쓰지 않는다. 분류 입력은 [카탈로그 경계](../api/standard-exercise-catalog.md#세트-분석용-분류와-근육-매핑--2026-11-13), 프리셋 읽기는 [주간 일정 계약](../api/weekly-schedule.md#선택-프리셋의-현재-주간-계획-분석--2026-11-13)을 확인한다.

**변경 기록:** 2026-11-13 제품 후속 개정의 구현 경계를 문서화했다. 기존 1.1절 표준 운동 DB 확장 3단계의 실제 기여 구현/검증 기록과 구분한다. 새 코드·DB·migration·테스트·API·UI 구현은 수행하지 않았다.

## 13. 테스트 규칙

### 13.1 테스트 기본 원칙

- 공통 테스트 기준은 `AGENTS.md` 13절을 따르며, 현재 확정된 제품 동작을 검증합니다.
- 유효한 통합 검사와 테스트 데이터 생성 경로를 우선 재사용합니다. 다기간 일정·수행·승인·집계가 필요한 통합 검증은 [기준 운동 이력](local-postgresql.md#phase-1-09-b-기준-운동-이력-생성-및-격리-적용)을 격리 환경으로 재생할 수 있습니다.
- 기존 표본으로 검증할 수 없는 신규·특수 동작, 오류·경계값, 권한·정합성·회귀 보호에 필요한 확인만 추가합니다. 작은 단위·경계값 검사에는 해당 조건의 최소 표본을 사용합니다.
- 정상 입력과 예외 입력을 함께 검증합니다.
- 테스트는 독립적으로 실행할 수 있도록 작성합니다.
- 테스트 순서에 의존하지 않습니다.
- 현재 시간이나 실행 환경에 불필요하게 의존하지 않습니다.

### 13.2 Unit Test

Unit Test의 주요 대상:

- 운동 볼륨 계산
- PR 산정
- 운동 세션 상태 변경
- 세트 순서 관리
- 도메인 유효성 검증
- 조건별 비즈니스 로직

가능한 경우 Spring Context 없이 테스트합니다.

비즈니스 로직의 실제 결과를 검증하며
단순히 Mock 호출 여부만 확인하는 테스트를 지양합니다.

### 13.3 Controller Test

Controller Test에서는 다음 항목을 검증합니다.

- HTTP Status Code
- 요청 DTO 검증
- 응답 JSON 구조
- 잘못된 요청 처리
- 인증되지 않은 접근
- 권한 없는 요청

Spring MVC 테스트 도구와
현재 Spring Boot 버전에 맞는 Test Starter를 사용합니다.

### 13.4 Repository Test

Repository Test에서는 다음 항목을 검증합니다.

- 데이터 저장 및 조회
- 관계 매핑
- 사용자별 조회 조건
- DB 제약조건
- 복잡한 Query 결과
- 페이지네이션 및 정렬

PostgreSQL 전용 기능이나 실제 SQL 동작이 중요하다면
Testcontainers 기반 PostgreSQL 테스트를 우선 검토합니다.

### 13.5 Integration Test

Integration Test에서는 계층 간 연결을 검증합니다.

예시:

```text
Controller
    |
    v
Service
    |
    v
Repository
    |
    v
Test Database
```

검증 대상:

- 운동 세션 생성 및 조회
- 세트 기록 추가 및 수정
- 사용자별 데이터 접근 권한
- 트랜잭션 롤백
- 데이터 무결성
- API 오류 처리

### 13.6 테스트 우선순위

MVP에서는 다음 순서로 검증을 강화합니다.

1. 핵심 도메인 계산 로직
2. 운동 기록 CRUD
3. 사용자 소유권 검증
4. 트랜잭션 및 데이터 무결성
5. API 요청 및 응답 계약
6. 동시성 및 중복 요청 처리

모든 코드에 형식적인 테스트를 만드는 것보다
실제 오류를 방지하는 테스트를 우선합니다.

---

## 14. 빌드 및 로컬 검증

### 14.1 Gradle Wrapper

macOS/Linux는 `sh gradlew`, Windows는 `.\gradlew.bat`를 사용합니다. JDK 25와 저장소 Wrapper를 사용합니다. [공통 검증 정책](../../AGENTS.md#13-testing-and-verification)

| 명령 | 실행 범위 |
|---|---|
| `sh gradlew test` | FAST 전부. `postgres` 태그 제외. 간단한 MVC slice 포함 |
| `sh gradlew test --tests '*DeloadWeeklyPolicyTests'` | 관련 도메인 FAST |
| `sh gradlew integrationTest --tests '*StatisticsIntegrationTests'` | 해당 PostgreSQL·Spring/HTTP 도메인. 이름 필터의 실제 클래스·메서드 발견 범위를 확인 |
| `sh gradlew integrationTest --tests '*Migration*'` | Migration 클래스 및 이름에 해당하는 검사. 영향을 받는 기능·계약의 별도 테스트를 추가 |
| `sh gradlew integrationTest` | `postgres` 전체. `test`와 사례 중복 없음 |
| `sh gradlew test integrationTest` | V1 출시 전 또는 영향으로 승격한 경우의 서버 전체 회귀 |
| `sh gradlew build` | 패키징과 `check`, 두 테스트 태스크 포함. 같은 입력의 `test`·`integrationTest`를 다시 실행할 필요가 있는지 검토 |
| `sh gradlew --profile --console=plain test integrationTest` | 출력 리포트로 초기화·컴파일·태스크 시간을 구분. 외부 경과와 JUnit 누적은 별도 기록 |

개발과 PATCH는 변경 도메인 및 관련 의존성의 통합 검사를 선택합니다. LEVEL 3의 주요 변경과 WORK 마감은 도메인 간 API·DB 영향까지 넓혀 검증합니다. 전체 회귀는 LEVEL 4의 V1 출시 후보·최종 출시 및 별도 승격에서 수행합니다. Migration, 인증·권한, 계정 격리, 데이터 무결성·운동 저장·동시성의 계약 변경은 관련 PostgreSQL과 양쪽 연동을 즉시 검증합니다. DEFERRED는 출시 전 전체 검증 대상으로 추적합니다.

### 14.2 검증 규칙

현행 개발용 Spring 기본 포트는 8080이고 Vite 개발 프록시는 loopback의 해당 포트를 사용한다. 공통 검수는 4175 게이트웨이와 별도 Spring loopback을 사용한다. 실제 기동·종료와 Gradle 및 격리 브라우저 검증은 [테스트 환경](test-environment.md)을 따른다.

코드 변경 후 다음 항목을 확인합니다.

- 컴파일 오류
- 테스트 결과
- 애플리케이션 실행 오류
- 의존성 충돌
- 설정 파일 문제
- 데이터베이스 연결 문제

실행 가능한 검증 명령은
프로젝트의 실제 Gradle 설정을 확인한 뒤 사용합니다.

설정되지 않은 Linter나 Formatter를
설치된 것으로 가정하지 않습니다.

### 14.3 검증 실패 시

- 실패 로그를 확인합니다.
- 변경 코드와 실패의 관련성을 분석합니다.
- 테스트를 임의로 비활성화하지 않습니다.
- 테스트 실패를 숨기지 않습니다.
- 환경 문제로 실행하지 못한 경우 이를 명시합니다.
- 기존에 존재하던 실패와 새로 발생한 실패를 구분합니다.

---

## 15. 로깅 및 운영 안정성

### 15.1 로깅

- SLF4J 기반 로깅을 사용합니다.
- `System.out.println()`을 애플리케이션 로그 용도로 사용하지 않습니다.
- 로그 레벨을 목적에 맞게 구분합니다.
- 불필요한 반복 로그를 지양합니다.
- 인증 정보 및 개인정보를 출력하지 않습니다.
- 예외 원인을 추적할 수 있도록 필요한 정보를 기록합니다.

### 15.2 예외 상황

다음 상황을 고려합니다.

- 잘못된 운동 기록 입력
- 존재하지 않는 운동 종목
- 권한 없는 운동 세션 조회
- 중복 데이터 생성
- 데이터베이스 연결 실패
- 트랜잭션 충돌
- 외부 의존성 오류

### 15.3 성능 및 안정성

- 측정 없이 과도한 성능 최적화를 하지 않습니다.
- 대량 조회 시 페이지네이션을 우선 검토합니다.
- 대규모 데이터 집계는 실제 Query 비용을 확인합니다.
- 적절한 타임아웃을 설정합니다.
- 외부 서비스 호출 시 실패 가능성을 고려합니다.
- 중요한 변경 후 기존 기능의 회귀 여부를 확인합니다.

---

## 16. AI 에이전트 백엔드 작업 절차

AI 에이전트는 백엔드 작업을 수행할 때
다음 절차를 따릅니다.

### Step 1. Inspect

- 루트 `AGENTS.md` 확인
- 현재 `backend.md` 확인
- 기존 프로젝트 및 패키지 구조 확인
- Gradle 설정 및 Java 버전 확인
- 관련 코드와 테스트 확인
- API 및 DB 스키마 영향 범위 확인

### Step 2. Plan

다음 내용을 정리합니다.

- 구현 대상
- 변경 파일
- 변경이 필요한 계층
- DB Migration 필요 여부
- API 계약 변경 여부
- 테스트 계획
- 보안 및 데이터 무결성 영향

### Step 3. Implement

구현 순서는 상황에 맞게 조정하되
도메인 규칙과 데이터 일관성을 우선합니다.

대표적인 작업 흐름:

```text
Domain Rules
     |
     v
Entity / Repository
     |
     v
Service
     |
     v
DTO / Controller
     |
     v
Tests
```

이 순서는 절대적인 구현 순서를 의미하지 않습니다.

기존 코드 및 요구사항에 따라
가장 안전하고 단순한 순서를 선택합니다.

### Step 4. Verify

- 코드 컴파일
- 관련 단위 테스트
- 관련 통합 테스트
- 빌드 결과
- 데이터 무결성
- 보안 및 접근 권한

### Step 5. Review

작업 완료 전 확인합니다.

- Controller에 비즈니스 로직이 포함되지 않았는가?
- Entity가 API에 직접 노출되지 않는가?
- 트랜잭션 경계가 적절한가?
- N+1 문제가 발생할 가능성이 있는가?
- 다른 사용자 데이터에 접근할 수 있는가?
- DTO 검증이 누락되지 않았는가?
- 예외 및 오류 처리가 일관적인가?
- API가 최신 확정 설계 및 Frontend 계약과 일치하고 현재 데이터를 보호하는가?
- Migration 및 테스트가 필요한가?

### Step 6. Report

작업 완료 시 다음 내용을 보고합니다.

#### Summary
- 구현한 주요 기능

#### Files
- 생성 및 수정한 파일

#### API Changes
- 변경된 Endpoint 및 DTO

#### Database Changes
- Entity 및 Migration 변경 사항

#### Validation
- 실행한 검증 명령
- 테스트 및 빌드 결과
- 실행하지 못한 검증과 이유

#### Notes
- 설계 결정
- 남은 문제
- 추가 작업

---

## 17. Definition of Done — Backend

백엔드 작업 완료 전 다음 항목을 확인합니다.

### Architecture

- [ ] 최신 설계와 공통 단순화 기준을 충족하며 구조 변경의 근거가 명확한가?
- [ ] 계층별 책임을 올바르게 분리했는가?
- [ ] 불필요한 추상화를 추가하지 않았는가?

### Domain & Persistence

- [ ] 도메인 규칙을 올바르게 구현했는가?
- [ ] Entity 관계가 적절한가?
- [ ] 트랜잭션 범위가 적절한가?
- [ ] 데이터 정확성과 무결성을 유지하는가?
- [ ] 필요한 DB Migration을 추가했는가?

### API & Security

- [ ] 요청 및 응답 DTO를 분리했는가?
- [ ] 입력 검증을 적용했는가?
- [ ] 적절한 HTTP Status를 사용하는가?
- [ ] 예외 처리가 일관적인가?
- [ ] 인증 및 인가 요구사항을 충족하는가?
- [ ] 사용자별 데이터 접근을 검증하는가?

### Quality

- [ ] 핵심 로직에 적절한 테스트가 있는가?
- [ ] 실행 가능한 테스트를 수행했는가?
- [ ] 빌드 결과를 확인했는가?
- [ ] 불필요한 코드 변경이 없는가?
- [ ] 관련 문서를 갱신했는가?
- [ ] 미해결 문제와 검증되지 않은 항목을 보고했는가?

---

## 18. 추가 설계 결정이 필요한 항목

인증·식별자·운동·동기화·삭제의 확정 정책은 최종 설계를 따릅니다.
다음은 정책을 다시 결정하는 항목이 아닌, 남은 기술 상세와 후속 검토 대상입니다.

- 중량 데이터의 정밀도 및 기술적 허용 범위
- MVP 범위 밖 세트 유형과 PR의 후속 확장 기준
- Cookie·CSRF·OIDC/OTP·배포 환경의 세부 구현 계약
- 디로딩 기간·임시 일정·세션 소속의 연동 계약과 동기화 경계(12.4절)
- 소유권·세대 FK, 인덱스 및 집계 버전 증가의 구체적인 DDL·JPA 매핑
- 새 API에 필요한 선택 오류 필드와 해당 실패 경계
- 운영 환경별 백업·삭제 이력·멱등 정보의 구체적인 보존·파기 계약

AI 에이전트는 위 항목을
명시적인 근거 없이 임의로 확정하지 않습니다.

확정된 설계 결정은 관련 문서와 테스트에 반영합니다.

---

## 19. 참고 문서

- [Spring Boot Documentation](https://docs.spring.io/spring-boot/)
- [Spring Framework Reference](https://docs.spring.io/spring-framework/reference/)
- [Spring Data JPA](https://docs.spring.io/spring-data/jpa/reference/)
- [Spring Security](https://docs.spring.io/spring-security/reference/)
- [Hibernate ORM](https://hibernate.org/orm/documentation/)
- [PostgreSQL Documentation](https://www.postgresql.org/docs/)
- [Flyway Documentation](https://documentation.red-gate.com/fd)
- [Testcontainers](https://java.testcontainers.org/)
- [RFC 9457 — Problem Details](https://www.rfc-editor.org/rfc/rfc9457.html)

---

## Final Principle

Overload 백엔드는 단순히 요청을 처리하는 서버가 아니라,
사용자의 운동 데이터를 안전하고 정확하게 관리하는 시스템입니다.

모든 구현은 다음을 우선합니다.

**Data Integrity → Security → Correctness → Maintainability → Performance**

AI 에이전트는 변경 범위를 이해하고,
도메인 규칙을 준수하며,
검증 가능한 결과를 제공해야 합니다.

## 일반 운동 PWA 연결 마감 — 2026-11-13

WorkoutSessionController/WorkoutRecordService/WorkoutAssessment의 현행 계약으로 START, ACTIVE/상세/종료 목록, 전체 snapshot, FINISH, 종료 정정·논리 삭제·변경 이력을 제공한다. 종료 후 선택 복구는 실제 서버에 남아 있는 폐기 대상이다. 세션 쿠키의 principal, 현재 dataGeneration 및 쓰기의 CSRF/버전/기기 epoch를 그대로 검증한다. FINISH 요청 고정·동일 재확인으로 중복 종료를 방지하며 최초 completionAssessment와 이미 확정된 변경 이력은 보존한다. [세션 HTTP·DTO·오류](../api/workout-sessions.md)

진행 종목의 잠정 평가는 progress-assessment GET, 종료 화면 권고는 기존 assessment GET의 필수 nullable weightReview다. 둘 다 읽기 전용 repeatable-read다. weightReview의 미완료 감량은 화면 권고이며 공식 기준 자격·벤치마크·승인 중량을 바꾸지 않는다. weightReview는 별도 테이블/저장 스냅샷이 아니다. 메모 DTO/컬럼/API와 장비 모델 선택 계약은 없다.

표준 운동·이름/별칭·신규 선택 가능 여부는 카탈로그 API, 제조사는 독립 manufacturer, 장비는 루틴 배치/AppliedPlan/완료 세트 문맥을 사용한다. 검토 시드의 머신 숄더 프레스는 하나의 표준 UUID로 통합하고 제조사·부하는 배치별로 유지했다. [카탈로그 표준화](standard-exercise-handoff.md#일반-운동-검수-후-표준화--2026-11-13)

구현 당시 보고는 단위453/453·DB 통합180/180 및 PWA 실제 API14개 그룹 통과다. 코드 마감과 이번 문서 단계에서 새로 실행한 결과가 아니다. Flyway/DB 스키마는 변경하지 않았고 실제 데이터 정리·개인/보존 DB 전환을 이번 문서 작업에서 수행하지 않았다. 검토 종료와 보존 범위는 [환경 기록](test-environment.md#일반-운동-검토-종료--2026-11-13)을 따른다.

**PHASE 1-07.** V66과 카탈로그 4판에서 제조사 분류와 계정별 제조사 선택을 지원한다. 루틴 할당·가져오기와 설정 저장은 동일한 사용자 행 잠금을 사용한다. 계정 선택은 운동 세대 초기화 후에도 유지된다. [제조사 API](../api/standard-exercise-catalog.md#phase-1-07-제조사-분류와-계정-선택) · [카탈로그 및 출처](standard-exercise-handoff.md#phase-1-07-제조사-구분--카탈로그-4판)

**PHASE 1-07 추가 UI 검수.** 제조사 설정 응답에 현재 계정·세대의 제조사별 루틴 수를 제공한다. 단일 그룹 쿼리의 서로 다른 루틴 수와 기존 잠금 목록을 함께 반환한다. 카탈로그 6판은 V67의 기존 영문명 컬럼을 사용한다. [제조사 설정 API](../api/standard-exercise-catalog.md#phase-1-07-제조사-분류와-계정-선택) · [카탈로그 근거](standard-exercise-handoff.md#phase-1-07-추가-검수--카탈로그-6판)

## 관리자 MVP · V84/V85 개발 현황

기존 REST 서버 및 PostgreSQL에 별도 관리자 웹앱의 인증·권한, 회원 관리, 공지, 운영 상태, 활동 기록 및 비웹 최초 관리자 명령을 추가했다. 사용자 PWA 코드는 해당 작업에 포함하지 않는다. 적용 계약은 [관리자 API](../api/admin.md)와 [보안 규칙](security-session.md#관리자-인증과-권한--v84v85)에서 관리한다. 검수 환경은 관리자 저장소의 README 및 검증 기록을 기준으로 확인한다.

[관리자 전용 검수 및 T01~T14 결과](../../../overload-admin/docs/verification.md)
