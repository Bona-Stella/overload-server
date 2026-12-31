<div align="center">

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
  <img src="https://img.shields.io/badge/PostgreSQL-18.7-4169E1?style=flat-square&amp;logo=postgresql&amp;logoColor=white" alt="PostgreSQL 18.7">
  <img src="https://img.shields.io/badge/Status-V1_%EC%B6%9C%EC%8B%9C_%EC%A0%84-6B7280?style=flat-square" alt="Status">
</div>

---

## 📌 프로젝트 소개

**Overload**는 웨이트 트레이닝을 하는 사용자가 자신의 운동을 기록하고, 루틴을 관리하며, 기록의 변화를 통해 **점진적 과부하(Progressive Overload)**를 확인할 수 있도록 돕는 앱입니다.

`overload-server`는 사용자 계정, 운동 종목, 운동 세션, 세트별 기록, 루틴 및 통계 데이터를 관리하고 클라이언트 앱에 REST API를 제공하는 백엔드 프로젝트입니다.

### 작업 시작하기

개발은 [AGENTS.md](AGENTS.md#3-required-engineering-documents)와 [현재 개발 현황](docs/engineering/backend.md#11-현재-개발-현황)에서 시작합니다. 화면과 함께 바꾸면 [앱 저장소](../overload-pwa/README.md)도 같이 확인합니다. 관리자 화면은 `overload-admin` 저장소에 있으며 이 서버의 [관리자 API](docs/api/admin.md)만 씁니다. 아직 V1 출시 전이라 이전 데이터와 API의 호환을 유지하지 않습니다.

---

## ✨ 주요 기능

- 이메일 OTP·Google 로그인, 세션·기기 관리, 운동 데이터 초기화·회원 탈퇴
- 표준 운동·장비 조회, 루틴 관리·JSON 공유, 주간 프리셋과 순환
- START·편집권 인계·스냅샷·FINISH, 종료 기록 검색·정정·삭제·승인
- 운동량·달성·근육 계획·성장 조회, 디로딩 분석·기간·임시 계획과 세션 API
- 공지와 계정별 읽음, 회원 문의 접수, 계정별 사용 가이드 상태
- 관리자 앱을 위한 회원·문의·공지 관리와 활동 기록 API

[Backend 개발 현황](docs/engineering/backend.md#11-현재-개발-현황)에서 코드와 검증 범위를 확인합니다.

---

## 📈 핵심 운동 지표

| 지표 | 설명 |
|:---|:---|
| 총중량 | 완료한 본세트의 중량(kg) × 반복의 합 |
| 세트 수 | 완료한 본세트 수와 근육별 기여 세트 |
| 달성 | 운동을 시작할 때 고정한 계획과 비교한 전체·부분·미달 판정 |
| 성장 | 사용자가 승인한 진행 중량의 변화 |

계산 기준은 [통계·추적 명세](docs/product/Overload_Statistics_and_Tracking_Design_Specification_v1.4.md)를 따릅니다.

---

## 🛠 기술 스택

| 분류 | 사용 기술 |
|:---|:---|
| 언어·프레임워크 | Java 25 LTS, Spring Boot 4.1.3 |
| 데이터 접근 | Spring Data JPA / Hibernate(루틴·세션·설정), JDBC(인증·계정·통계) |
| 인증 | 이메일 OTP(Resend), 선택 Google OIDC, Spring Session JDBC 쿠키 세션 |
| 데이터베이스 | PostgreSQL 18.7, Flyway 12.4.0 |
| 빌드 | Gradle 9.8.2 |
| 검사 | JUnit, Spring Boot Test, Testcontainers 2.0.5 |

라이브러리 버전은 Spring Boot BOM을 따릅니다. OpenAPI 문서는 도입하지 않았으며 [API 문서](docs/api/README.md)를 기준으로 씁니다.

---

## 🧩 도메인

사용자마다 루틴, 주간 일정 프리셋, 운동 세션과 디로딩 기간을 가집니다. 세션은 시작할 때의 계획을 그대로 보존하고 종목과 세트의 실제 수행을 따로 기록합니다. [ERD](docs/database/erd.md) · [DB 설계서](docs/database/schema.md)

---

## 📁 프로젝트 구조

Git 저장소 루트가 Gradle 프로젝트 루트입니다.

```text
overload-server/
├── AGENTS.md
├── docs/               # 개발 규칙·API·DB·제품 명세
├── data/               # 표준 운동 카탈로그와 기준 운동 이력
├── deploy/             # 로컬·운영 배포 설정
├── src/main/java/      # 기능별 패키지
├── src/main/resources/ # 설정과 Flyway migration
├── src/test/           # 빠른 검사와 PostgreSQL 통합 검사
├── compose.yaml        # 로컬 PostgreSQL
└── build.gradle
```

[기능별 패키지](docs/engineering/backend.md#32-현행-패키지-구조)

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
| POST | `/api/v1/support/inquiries` | 회원 문의 접수 |
| GET / PATCH | `/api/v1/guide-states` | 계정별 사용 가이드 상태 조회·종료 저장 |

전체 목록과 요청·응답·인증·오류 조건은 [API 문서](docs/api/README.md)를 따릅니다. 관리자 경로는 [관리자 API](docs/api/admin.md)에 따로 있습니다.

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
DB 없이는 실행되지 않습니다. Hibernate는 Flyway 스키마를 검증만 합니다. 기본 HTTP 포트는 `8080`입니다. 이메일 발송과 운동 시연 영상은 기본으로 꺼져 있습니다. [이메일 OTP 설정](docs/engineering/email-otp.md) · [영상 운영 범위](docs/engineering/standard-exercise-handoff.md#시연-영상-운영-범위)

### Health Check API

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

```powershell
.\gradlew.bat --no-daemon test
.\gradlew.bat --no-daemon integrationTest
.\gradlew.bat --no-daemon build
```

`integrationTest`와 이를 포함하는 `check`·`build`에는 Docker가 필요합니다.
초기 실행은 Gradle 배포판·의존성·컨테이너 이미지 다운로드가 필요합니다.
`--offline`은 Gradle 캐시가 준비된 경우에만 사용합니다.

`test`는 DB 없이 도는 빠른 검사이고, `integrationTest`는 일회용 PostgreSQL에서 migration 전체와 기능별 흐름을 확인합니다. 개발 중에는 `--tests`로 바꾼 기능만 고릅니다. [검증 명령](docs/engineering/backend.md#141-gradle-wrapper) · [테스트 환경](docs/engineering/test-environment.md)

Spring을 기존 DB에 연결해 시작하면 적용되지 않은 migration이 바로 실행됩니다. 연결 대상을 먼저 확인합니다.

---

## 📚 참고 문서

- 개발은 [AGENTS.md 3절](AGENTS.md#3-required-engineering-documents)에서 작업별 정책과 계약을 찾고 [Backend 개발 규칙](docs/engineering/backend.md)을 적용합니다.
- DB 구조를 조사할 때는 [현행 ERD](docs/database/erd.md)에서 관계를, [DB 설계서](docs/database/schema.md)에서 현행 테이블·컬럼·제약조건과 보존 규칙을 확인합니다.

- [Spring Boot 공식 문서](https://docs.spring.io/spring-boot/index.html)
- [Spring Framework 공식 문서](https://docs.spring.io/spring-framework/reference/)
- [Java 공식 문서](https://docs.oracle.com/en/java/)
- [Gradle 공식 문서](https://docs.gradle.org/)
- [PostgreSQL 공식 문서](https://www.postgresql.org/docs/)

---

## ©️ 저작권

© 2026 Bona Stella. All rights reserved.

저장소를 공개했지만 코드의 복제, 수정, 배포를 허락하는 것은 아닙니다. 포함된 오픈소스에는 각자의 라이선스가 적용됩니다.

---

<div align="center">
  <strong>Overload — Track your lifts. Own your progress. 💪</strong>
</div>
