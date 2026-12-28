 <div align="center">

2026-12-22 · WORK 02-F-00~02. 정식 회원의 로그인·재인증 이메일 1개와 선택 Google 최대 1개를 적용했다. Google 최초 가입은 보증된 미점유 주소만 자동 등록하고, 불확실한 주소와 기존 계정 연결은 이메일 OTP로 확인한다. 기존 CONTACT와 EMAIL 다중 연결 경로를 제거했다. [인증 API와 가입 조건](docs/api/authentication.md)
  <h1>🏋️ overload-server</h1>

  <h3>꾸준한 운동을 데이터로, 성장의 과정을 기록으로.</h3>

  <p>
    웨이트 트레이닝 기록 및 관리를 위한<br>
    <strong>Overload</strong> 앱의 백엔드 REST API 서버
  </p>

  <p>
    무게와 반복 횟수부터 운동 루틴, 운동 이력, 성장 지표까지<br>
    체계적으로 관리하는 서비스를 목표로 합니다.
  </p>

  <img src="https://img.shields.io/badge/Java-25%20LTS-ED8B00?style=flat-square&amp;logo=openjdk&amp;logoColor=white" alt="Java">
  <img src="https://img.shields.io/badge/Spring%20Boot-4.1.3-6DB33F?style=flat-square&amp;logo=springboot&amp;logoColor=white" alt="Spring Boot">
  <img src="https://img.shields.io/badge/Gradle-9.8.2-02303A?style=flat-square&amp;logo=gradle&amp;logoColor=white" alt="Gradle">
  <img src="https://img.shields.io/badge/PostgreSQL-18.6-4169E1?style=flat-square&amp;logo=postgresql&amp;logoColor=white" alt="PostgreSQL 18.6">
  <img src="https://img.shields.io/badge/Status-V87_Common_Review-6B7280?style=flat-square" alt="Status">
</div>

> **DB 적용 범위** — 공통 4175의 마지막 WORK 03-B 기록은 PostgreSQL 18.7·Flyway V87입니다. 개인 개발 DB V17·보존 검토 DB V24는 각 환경의 마지막 확인 기록입니다. [스키마](docs/database/schema.md) · [검수 환경](docs/engineering/test-environment.md)

---

## 📌 프로젝트 소개

**Overload**는 웨이트 트레이닝을 하는 사용자가 자신의 운동을 기록하고, 루틴을 관리하며, 기록의 변화를 통해 **점진적 과부하(Progressive Overload)**를 확인할 수 있도록 돕는 앱입니다.

`overload-server`는 사용자 계정, 운동 종목, 운동 세션, 세트별 기록, 루틴 및 통계 데이터를 관리하고 클라이언트 앱에 REST API를 제공하는 백엔드 프로젝트입니다.

### 새 채팅에서 시작하기

WORK 03의 온보딩 및 사용 가이드 개발과 소유자 PWA 검수를 마쳤다. [계정별 가이드 상태](docs/api/guide-states.md)는 V88에서 구현했고 격리 환경에서 검증했다. 일반 제품 공개와 운영 배포는 별도다. [PWA 인증](../overload-pwa/docs/engineering/authentication.md) · [서버 개발 현황](docs/engineering/backend.md#11-현재-개발-현황)

서버 작업은 [Backend AGENTS.md](AGENTS.md#3-required-engineering-documents)와 [Backend 개발 현황](docs/engineering/backend.md#11-현재-개발-현황)에서 시작합니다. UI·PWA를 맡는 `overload-pwa`와 연동할 때는 양쪽 진입점과 해당 API·테스트 환경을 확인합니다. 새 ChatGPT 채팅에 제공할 최소 자료는 [Frontend README의 공통 시작 안내](../overload-pwa/README.md#새-채팅에서-시작하기)에 있습니다.

이메일 OTP 실발송은 기본 비활성입니다. [이메일 OTP 설정과 승인 조건](docs/engineering/email-otp.md)

현행 카탈로그, 개발자 관리 방식, ExerciseDB V2 MP4 시연과 이전 검증 이력는 [표준 운동 인수인계](docs/engineering/standard-exercise-handoff.md)에 정리되어 있습니다. ExerciseDB 원본 1,500건은 검수 대기 자료이며 실제 등록·공개는 별도 결정입니다.

---

## ✨ 주요 기능

- 이메일 OTP·Google 로그인, 세션·기기 관리, 운동 데이터 초기화·회원 탈퇴
- 표준 운동·장비 조회, 루틴 관리·JSON 공유, 주간 프리셋과 순환
- START·편집권 인계·스냅샷·FINISH, 종료 기록 검색·정정·삭제·승인
- 운동량·달성·근육 계획·성장 조회, 디로딩 분석·기간·임시 계획과 세션 API

[Backend 개발 현황](docs/engineering/backend.md#11-현재-개발-현황)에서 코드와 검증 범위를 확인합니다.

---

## 📈 핵심 운동 지표

| 지표 | 설명 |
|:---|:---|
| Weight | 세트별 운동 중량 (kg) |
| Reps | 세트별 반복 횟수 |
| Sets | 종목별 수행 세트 수 |
| Volume | 중량 × 반복 횟수의 합계 |
| Frequency | 일정 기간 동안의 운동 빈도 |
| Personal Record | 종목별 개인 최고 기록 |
| Progressive Overload | 이전 운동 대비 수행 능력 변화 |

**운동 볼륨 계산 예시**

```text
Exercise: Bench Press

Set 1: 60kg × 10 reps = 600kg
Set 2: 70kg × 8 reps  = 560kg
Set 3: 80kg × 5 reps  = 400kg

Total Volume = 1,560kg
```

> 운동 볼륨과 PR의 세부 계산 기준은 도메인 설계 과정에서 확정할 예정입니다.

---

## 🛠 기술 스택

Java 및 Spring Boot 기반의 REST API 서버를 개발합니다.

### Backend

| Category | Technology | Version |
|:---|:---|:---|
| Language | Java | 25 LTS |
| Framework | Spring Boot | 4.1.3 |
| Framework Core | Spring Framework | 7.x |
| Build Tool | Gradle | 9.8.2 |
| ORM | Spring Data JPA / Hibernate | 설정·루틴·세션·수행 저장, 인증·계정 JDBC 및 통계 조회 유지 |
| Security | Spring Security | Boot BOM 관리, CSRF·OTP·선택적 OIDC 로그인 |
| Authentication | Google OIDC + 이메일 OTP(Resend) / Spring Session JDBC 쿠키 세션 | 기존 LIVE 기록과 최신 조합6B 검증을 구분 |
| Validation | Jakarta Validation | Starter 구성 완료 |

### Database & Infrastructure

| Category | Technology | Version / Status |
|:---|:---|:---|
| RDBMS | PostgreSQL | 18.6 (로컬 개발·테스트) |
| DB Migration | Flyway | 12.4.0 (Boot BOM 관리) |
| Container | Docker | 로컬 PostgreSQL / 테스트 컨테이너 |
| Local Environment | Docker Compose | 일반 개발 DB `compose.yaml`, 공통 검수 PostgreSQL 18.6 named volume |

### Testing & Documentation

| Category | Technology |
|:---|:---|
| Unit Test | JUnit |
| Integration Test | Spring Boot Test |
| Container Test | Testcontainers 2.0.5 (Boot BOM 관리) |
| API Documentation | OpenAPI / Swagger UI (도입 예정) |

> 라이브러리 버전은 가능한 한 Spring Boot의 의존성 관리 설정(BOM)을 따릅니다. 실제 적용 버전은 호환성 검증 후 확정합니다.

---

## 🧩 도메인 설계

주요 도메인은 사용자, 운동 종목, 운동 세션, 운동 세트, 루틴 및 통계로 구성합니다.

```text
User
 │
 ├── WorkoutSession
 │      │
 │      └── WorkoutExercise
 │                │
 │                ├── Exercise
 │                │
 │                └── WorkoutSet
 │
 └── Routine
        │
        └── RoutineExercise
                  │
                  └── Exercise
```

### 주요 엔티티

| Entity | Description |
|:---|:---|
| User | 사용자 계정 및 프로필 |
| Exercise | 스쿼트, 벤치프레스 등 운동 종목 |
| WorkoutSession | 특정 날짜에 진행한 운동 세션 |
| WorkoutExercise | 운동 세션에 포함된 운동 종목 |
| WorkoutSet | 개별 세트의 중량, 횟수, 순서 |
| Routine | 사용자가 저장한 운동 루틴 |
| RoutineExercise | 루틴에 포함된 운동 종목과 수행 순서 |

> 위 구조는 초기 도메인 설계안으로, 실제 DB 테이블 및 엔티티 관계는 개발 과정에서 변경될 수 있습니다.

---

## 📁 프로젝트 구조

Git 저장소 루트가 Gradle 프로젝트 루트입니다. 현재 구조는 다음과 같습니다.

```text
overload-server/
├── AGENTS.md
├── docs/
│   ├── engineering/backend.md
│   ├── api/
│   └── database/
├── gradle/wrapper/
├── src/
│   ├── main/
│   │   ├── java/com/overload/overload_server/OverloadServerApplication.java
│   │   └── resources/ (application.yaml, application-local.yaml, db/migration/)
│   └── test/java/com/overload/overload_server/OverloadServerApplicationTests.java
├── .gitattributes
├── .gitignore
├── .env.example
├── compose.yaml
├── build.gradle
├── settings.gradle
├── gradlew
├── gradlew.bat
└── README.md
```

Gradle과 로컬 실행 명령은 저장소 루트에서 실행합니다. [기능별 실제 패키지](docs/engineering/backend.md#32-현행-패키지-구조)

---

## 🔗 API 설계

RESTful API를 기반으로 클라이언트와 통신합니다.

Base URL:

```text
/api/v1
```

### 현재 주요 API

| Method | Endpoint | Description |
|:---|:---|:---|
| GET | `/api/v1/standard-exercises/catalog`, `/api/v1/standard-exercises/{exerciseId}` | 공개 표준 운동 목록·UUID 상세 |
| GET | `/api/v1/standard-exercises/search-data`, `/api/v1/standard-exercises/cardio-choices`, `/api/v1/manufacturers` | 신규 웨이트·유산소 선택, 제조사 |
| GET / PATCH | `/api/v1/workout-settings` | 계정별 휴식·알림 설정 |
| GET / POST | `/api/v1/routines` | 루틴 목록·생성 |
| GET / PUT / DELETE | `/api/v1/routines/{id}` | 루틴 상세·수정·논리 삭제 |
| POST | `/api/v1/workout-sessions` | 운동 시작 |
| GET | `/api/v1/workout-sessions/active`, `/api/v1/workout-sessions/closed`, `/api/v1/workout-sessions/{id}` | 진행·종료 목록·상세 |
| GET | `/api/v1/statistics/overview` | 선택 기간 통계·계획 근거 |
| GET | `/api/v1/statistics/growth/exercises` | 성장 종목 검색 |
| GET | `/api/v1/statistics/growth/exercises/{standardId}` | 루틴 배치 선택 |
| GET | `/api/v1/statistics/growth/exercises/{standardId}/placements/{placementId}` | 승인 중량 이력 |
| GET | `/api/v1/weekly-schedule` | 주간 프리셋·활성 상태 전체 조회 |
| POST | `/api/v1/weekly-schedule/presets` | 빈 프리셋 생성 |
| PUT | `/api/v1/weekly-schedule/presets/{id}/assignments` | 프리셋 요일 배정 수정 |
| PUT | `/api/v1/weekly-schedule/active` | 프리셋 수동 활성화 |
| PUT | `/api/v1/weekly-schedule/rotation` | 자동 순환과 전체 프리셋 순서·포함 설정 |
| DELETE | `/api/v1/weekly-schedule/presets/{id}` | 비활성 프리셋 삭제 |

요청·응답과 query·인증·CSRF·오류 조건은 [표준 카탈로그](docs/api/standard-exercise-catalog.md), [휴식 설정](docs/api/workout-online-write.md), [루틴](docs/api/routine-management.md), [세션·기록·평가](docs/api/workout-sessions.md), [통계](docs/api/statistics.md), [주간 일정](docs/api/weekly-schedule.md)을 따릅니다. 개인 운동 GET과 구 `/api/v1/statistics`는 제거됐고 개인 운동 POST/PATCH는 보안 차단만 유지합니다. 초기 `/workouts`·통계 volume/frequency/progress/records 예시는 현재 endpoint가 아닙니다.

---

## 🚀 로컬 실행

### Requirements

- JDK 25
- Gradle Wrapper
- 실행 중인 Docker Desktop Linux 엔진 / Docker Compose

### Clone Repository

```bash
git clone https://github.com/Bona-Stella/overload-server.git
cd overload-server
```

이후 명령은 `build.gradle`과 Gradle Wrapper가 있는 저장소 루트에서 실행합니다.

### Run Application

먼저 [로컬 PostgreSQL 실행 문서](docs/engineering/local-postgresql.md)에 따라
`.env`에 비밀값을 준비하고 `docker compose up -d --wait --wait-timeout 120 postgres`를 실행합니다.
기존 5432 DB와 분리된 `127.0.0.1:5433` 및 전용 영속 볼륨을 사용합니다.

**macOS / Linux**

```bash
./gradlew --no-daemon bootRun --args='--spring.profiles.active=local'
```

**Windows**

```powershell
.\gradlew.bat --no-daemon bootRun --args='--spring.profiles.active=local'
```

Windows에서 Java가 PATH에 없다면, 설치된 JDK 25 경로를 현재 PowerShell 프로세스에만 지정한 뒤 실행합니다. 아래 경로는 실제 설치 위치로 바꿉니다. 영구 환경변수를 변경할 필요는 없습니다.

```powershell
$env:JAVA_HOME = 'C:\path\to\jdk-25'
.\gradlew.bat --version
```

`local` 프로필은 저장소 루트 `.env`로 PostgreSQL에 연결하고 Flyway를 적용합니다.
다른 프로필은 표준 `SPRING_DATASOURCE_URL`·`SPRING_DATASOURCE_USERNAME`·`SPRING_DATASOURCE_PASSWORD`로 설정합니다.
DB 없이 실행하는 앱 구성은 아닙니다. JPA는 기존 운동 종목·설정에 적용하며 Hibernate는 Flyway 스키마를 검증만 합니다.
인증·계정·Spring Session JDBC는 유지합니다. 기본 HTTP 포트는 `8080`입니다.
인증·계정 API, 공개 운동 조회, 루틴·세션 및 휴식 설정을 제공합니다. 표준 운동 등록과 검수는 개발자 내부 절차를 사용합니다.

ExerciseDB V2 시연은 기본 비활성입니다. 시연 승인·계정 허용·한도·설정은 [영상 운영 범위](docs/engineering/standard-exercise-handoff.md#시연-영상-운영-범위)를 따릅니다.

### Health Check API (구현 완료)

`GET /api/v1/health`는 `200 OK`와 `Content-Type: application/json`으로 다음 응답을 반환합니다.

```json
{"status":"UP"}
```

애플리케이션의 HTTP 요청 처리 가능 여부만 확인하며, 데이터베이스 및 외부 서비스의 정상 동작을 보장하지 않습니다. `POST /api/v1/health`는 `405 Method Not Allowed`를 반환합니다.

로컬 서버를 실행한 상태에서 다른 터미널로 확인합니다.

```powershell
curl.exe -i http://localhost:8080/api/v1/health
curl.exe -i -X POST http://localhost:8080/api/v1/health
```

검증 후 서버 실행 터미널에서 `Ctrl+C`로 종료하고 `docker compose stop postgres`로 DB를 중지합니다.
볼륨은 보존됩니다. 재시작·접속·포트 충돌·비밀값 관리 방법은 [로컬 PostgreSQL 문서](docs/engineering/local-postgresql.md)를 참고합니다.

### 테스트 및 빌드

PWA 브라우저에서 실제 API를 검증할 때는 [테스트 환경 안내](docs/engineering/test-environment.md#v62-자동-테스트와-일회용-브라우저-fixture)에서 보존 검토 환경과 해당 시점의 일회용 fixture 및 현행 테스트 조건을 확인합니다.

```powershell
.\gradlew.bat --no-daemon test
.\gradlew.bat --no-daemon integrationTest
.\gradlew.bat --no-daemon build
```

`integrationTest`와 이를 포함하는 `check`·`build`에는 Docker가 필요합니다.
초기 실행은 Gradle 배포판·의존성·컨테이너 이미지 다운로드가 필요합니다.
`--offline`은 Gradle 캐시가 준비된 경우에만 사용합니다.

`test`는 DB 없이 컨텍스트 배선·Health MVC 계약, 신원 입력 계약과 운영 초기값·휴식 경계를 검증합니다.
`integrationTest`는 일회용 PostgreSQL에서 V1~V87 적용과 전환, 계정·세션·기기, 루틴과 루틴 파일, 유산소, 기록·통계·디로딩, 운동 데이터 초기화·회원 탈퇴, 영상 권한·호출 한도를 검증합니다.
V3 세션 테이블·실제 HTTP/HTTPS 쿠키·CSRF·90일 절대 만료·10분 재인증 경계도 검증합니다.
보안 응답과 프론트의 토큰 조회·갱신 계약은 [보안·세션 문서](docs/engineering/security-session.md)를 참고합니다.
이메일 OTP 상태·제한·실패 복구·Resend 설정과 실발송 승인 조건은 [이메일 OTP 문서](docs/engineering/email-otp.md)를 따릅니다.
Google 클라이언트 준비·정확한 localhost 콜백·활성화·세션 상태 조회는 [Google OIDC 문서](docs/engineering/google-oidc.md)를 따릅니다.
휴식 기본값과 신원/트랜잭션 계약, 개인 운동 seed 중단 상태는
[계정 프로비저닝 문서](docs/engineering/account-provisioning.md)를 참고합니다.

진행 운동과 종료 기록 쓰기의 현행 기준은 [세션 API](docs/api/workout-sessions.md)와 [로컬 보호 연동](docs/engineering/backend.md#12-진행-세션-api와-로컬-보호-연동)입니다. 웨이트·유산소 루틴 및 파일, 계정 운동 설정은 각 [API 계약](docs/api/)을 따릅니다. Spring 기동 시 대기 중인 마이그레이션이 실행될 수 있으므로 기존 DB의 마지막 적용과 작업별 승인 범위는 [로컬 PostgreSQL 안내](docs/engineering/local-postgresql.md)에서 확인합니다.

---

## 📚 참고 문서

- 개발은 [AGENTS.md 3절](AGENTS.md#3-required-engineering-documents)에서 작업별 정책과 계약을 찾고 [Backend 개발 규칙](docs/engineering/backend.md)을 적용합니다.
- DB 구조를 조사할 때는 [현행 ERD](docs/database/erd.md)에서 관계를, [DB 설계서](docs/database/schema.md)에서 현행 테이블·컬럼·제약조건과 보존 규칙을 확인합니다.
- 현재 구현·후속 단계·마지막 격리 회귀와 실제 DB 확인 범위는 [Backend 개발 현황](docs/engineering/backend.md#11-현재-개발-현황)을 확인합니다.
- 이전 계획과 상세 검증은 각 기능의 구현 커밋과 Git 이력에서 확인합니다.

- [Spring Boot 공식 문서](https://docs.spring.io/spring-boot/index.html)
- [Spring Framework 공식 문서](https://docs.spring.io/spring-framework/reference/)
- [Java 공식 문서](https://docs.oracle.com/en/java/)
- [Gradle 공식 문서](https://docs.gradle.org/)
- [PostgreSQL 공식 문서](https://www.postgresql.org/docs/)

---

<div align="center">
  <strong>Overload — Track your lifts. Own your progress. 💪</strong>
</div>
