# 관리자 API

기존 서버의 사용자 계정과 운동 데이터 모델 위에 관리자 전용 출처를 추가한다. 일반 사용자 API와 운영 역할은 독립적이다.

## 인증과 권한

- `OVERLOAD_ADMIN_ORIGIN`의 정확한 Host 및 Origin을 검증한다. 설정하지 않은 환경에서는 관리자 요청을 거부한다.
- `GET /api/v1/admin/auth/csrf` → `POST /api/v1/admin/auth/email-otp/request` → `POST /api/v1/admin/auth/email-otp/verify` → CSRF 재취득. 각각 기존 이메일 OTP 검증을 사용한다. 관리자용 가입 서류 입력은 거부한다. 사용 가능한 Google 등록은 `GET /api/v1/admin/auth/options`에서 확인하고 `/api/v1/admin/auth/google/admin-google?deviceId=UUID`에서 시작한다. Google 운영자는 기존 신원으로만 로그인하며 별도 콜백을 공급자에 등록해야 한다.
- 이메일 인증번호 요청은 관리자 여부와 관계없이 같은 202 응답과 같은 발송 제한을 적용한다. 활성 운영자의 주소에만 메일을 보낸다. 그 밖의 주소는 코드를 맞혀도 `401 OTP_INVALID`이며 세션이나 계정을 만들지 않는다. 메일 공급자 호출에 걸리는 시간 차이는 남아 있으므로 IP별 시간당 20회 제한을 함께 적용한다.
- 관리자 세션은 로그인 후 12시간 또는 마지막 요청 후 30분에 끝난다. 재인증으로 연장되지 않는다. 일반 사용자 세션의 기한은 바뀌지 않는다.
- 사용자 세션의 역할과 별개로 관리자 범위에서 직접 로그인한 JDBC 세션만 관리 API를 사용할 수 있다.
- `GET /me`의 id, role을 사용한다. 역할 변경 이후 기존 관리자 세션을 종료한다. 정지는 일반 로그인 및 기존 세션을 막고 복원 잠금과 독립적이다.
- 관리자 본인 최근 대표 이메일 소유 증명을 요구하는 작업은 기존 `/auth/reauth/email/request`, `/auth/reauth/email/verify`를 관리자 경로에서도 사용한다. 세션 회전 후 CSRF를 재취득한다.
- 관리자 로그아웃은 `POST /auth/logout`이다. 이하 경로 모두 `/api/v1/admin` 접두사를 사용한다.

| 메서드 | 경로 | 역할 |
|---|---|---|
| GET | /me, /dashboard, /operations | ADMIN 이상 |
| POST | /users/search, /users/invitations | ADMIN 이상 |
| GET | /users/{id} | ADMIN 이상 |
| PATCH | /users/{id} | ADMIN 이상 |
| PUT | /users/{id}/tier, /users/{id}/status | ADMIN 이상 |
| POST | /users/{id}/revoke-sessions | ADMIN 이상 |
| PUT | /users/{id}/role | SUPER_ADMIN |
| DELETE | /users/{id} | SUPER_ADMIN |
| GET/POST | /notices | ADMIN 이상 |
| GET/PATCH/DELETE | /notices/{id} | ADMIN 이상 |
| POST | /notices/{id}/publish, /notices/{id}/unpublish | ADMIN 이상 |
| GET | /inquiries, /inquiries/{id}, /inquiries/{id}/contact | ADMIN 이상 |
| PUT | /inquiries/{id}/status, /inquiries/status | ADMIN 이상 |
| DELETE | /inquiries | ADMIN 이상 |
| POST | /operations/demo/reset | SUPER_ADMIN |
| GET | /audit-logs | ADMIN 본인, SUPER_ADMIN 전체 |

회원 목록은 POST 본문 `query, tier, role, status, operatorsOnly, sort, page, size`로 조회하며 검색 원문은 감사에 저장하지 않는다. 일반 회원과 운영자 검색의 역할 필터를 공유한다. 운영자 전용 목록은 최고 관리자만 사용한다. 회원 상세의 값에 기반한 변경 본문은 `value, expected, expectedVersion, reason`을 요구한다. 이유는 ACCOUNT_SUPPORT, ACCESS_APPROVAL, OPERATIONS, POLICY_VIOLATION, USER_REQUEST, CORRECTION 중 하나다. 삭제는 별도 `requestId, confirmId, expectedGeneration, expectedVersion, reason` 계약을 사용하며 같은 요청 ID 재시도로 확정 결과를 확인한다.

가입 초대는 `requestId,email`을 받는다. 발송 접수는 실제 가입 완료가 아니다. 사용자 본인의 현행 가입·인증·동의가 계정을 생성한다. 실제 발송 여부가 미확인된 건은 다시 새 발송을 시작하지 않고 PENDING으로 보관한다.

공지 초안은 서버 고유 UUID를 키로 사용하며 API 입력의 requestId를 멱등 식별자로 사용한다. 수정과 게시에는 PostgreSQL microsecond 정밀도의 expectedUpdatedAt이 필요하다. 수정의 revisionChange는 KEEP/INCREASE다. 날짜와 게시 시각은 LocalDate 또는 ISO 8601 offset 시각을 사용한다. 게시 중단 시 실제 공개 이력은 보존된다. 사용자 앱의 공지 조회와 읽음 계약은 기존과 같다.

### 대시보드와 이용 정지

`GET /dashboard`는 전체 회원, 오늘 가입, PLUS 회원(`plusUsers`), 이용 정지, 미완료 문의(`openInquiries`), 게시 중인 공지 수를 반환한다. 회원 수에는 예약 계정 두 개를 넣지 않는다.

이용 정지에 고른 사유는 회원이 다음에 로그인할 때 [이용 정지 안내](authentication.md#이용-정지-안내)로 전달한다. POLICY_VIOLATION과 USER_REQUEST는 그대로, 나머지는 OPERATIONS로 전달한다.

### 문의 관리

[회원 문의](support-inquiries.md)를 유형별로 읽고 처리한다.

- 목록은 선택 필터 `kind`(BUG, FEATURE, GENERAL)와 `status`(OPEN, RECEIVED, IN_PROGRESS, DONE), `page`, `size`를 받는다. 필터를 생략하거나 비우면 전체를 조회한다. OPEN은 완료하지 않은 문의다. 최근 접수 순으로 본문 앞 120자까지 반환한다.
- 상세는 전체 본문, 앱 버전, 첨부된 오류를 반환한다. 회원 이메일은 넣지 않는다.
- `GET /inquiries/{id}/contact`는 답변에 쓸 회원의 전체 이메일을 `{email}`로 반환한다. 관리자 API에서 전체 주소를 제공하는 유일한 경로이며, 조회할 때마다 활동 기록에 남긴다. 사용할 수 있는 주소가 없으면 `409 CONTACT_UNAVAILABLE`이다.
- 상태 변경은 `{expected, value}`를 받는다. 현재 상태가 `expected`와 다르면 `409 STATE_CHANGED`다. 완료한 문의는 다시 처리 중으로 바꿀 수 있고, 이때 삭제 예정도 취소된다.
- `PUT /inquiries/status`는 `{items: [{id, expected}], value}`로 고른 문의의 상태를 한꺼번에 바꾸고, `DELETE /inquiries`는 `{items: [{id, expected}]}`로 고른 문의를 영구 삭제한다. 한 번에 1~100건이며 처리한 수를 `{count}`로 반환한다. 이미 원하는 상태인 문의는 그대로 두고 세지 않는다. 하나라도 상태가 `expected`와 다르거나 없으면 `409 STATE_CHANGED`이고 아무것도 바꾸지 않는다. 완료하지 않은 문의도 삭제할 수 있다.
- 활동 기록의 행위는 `INQUIRY_LIST`, `INQUIRY_LIST_ACCESS`, `INQUIRY_READ`, `INQUIRY_CONTACT_READ`, `INQUIRY_STATUS`, `INQUIRY_DELETE`다. 한꺼번에 처리해도 문의마다 남긴다. 대상은 회원 UUID이며 본문과 주소는 저장하지 않는다.

DEMO 수동 요청은 `requestId, expectedGeneration, reason`과 최근 소유 증명이 필요하다. 별도 워커가 대기 요청을 처리하며 최근 정상 상태를 확인할 수 없는 경우 접수를 차단한다. PENDING, SUCCESS, STALE 및 워커 확인 시각·결과를 운영 요약에서 조회한다.

## 최초 관리자와 이관

검증 완료된 기존 일반 회원의 UUID와 대상 DB를 비웹 명령에 명시한다. 이미 최고 관리자가 있거나 대상에 검증된 대표 연락처가 없으면 부여를 거부한다. DB 운영자는 `ADMIN_BOOTSTRAP_JDBC_URL`, `ADMIN_BOOTSTRAP_DB_USER`, `ADMIN_BOOTSTRAP_DB_PASSWORD`를 별도로 설정한다.

소스에서는 Gradle로 실행한다.

```text
gradlew bootstrapAdmin --args="DATABASE ACCOUNT_UUID"
```

운영 이미지에는 Gradle이 없다. 이미지는 기본으로 서버를 시작하므로 실행 명령(entrypoint)을 `java`로 바꾸고, 위 환경 변수 세 개를 넘겨 다음을 실행한다.

```text
java -Dloader.main=com.overload.overload_server.admin.BootstrapAdmin -cp /srv/overload-server.jar org.springframework.boot.loader.launch.PropertiesLauncher DATABASE ACCOUNT_UUID
```

`DATABASE`는 접속한 DB의 실제 이름과 같아야 한다. 성공하면 `SUPER_ADMIN bootstrap committed`를 출력하고, 거부하거나 실패하면 이유를 출력하며 아무것도 바꾸지 않는다.

이관은 새 최고 관리자를 먼저 지정하여 정상 접근을 확인한 후 기존 최고 관리자 역할을 회수한다. 기존 본인 탈퇴 권리는 유지되므로 마지막 최고 관리자가 PWA에서 탈퇴한 경우 독립 증명과 DB 계보를 확인한 후 비웹 부여 명령으로 복구한다. 권한 및 이용 상태 변경은 복원 인증 버전을 갱신하여 오래된 백업에서 접근권이 되살아나는 것을 차단한다. 복원 이후 잠금 해제를 위해서는 최신 접근권·정지 여부와 자격을 독립적으로 대조해야 한다.

활동 기록은 허용된 식별자·시각·접속지·행위·결과·요청 ID·유형 사유 및 제한된 전후 값으로 저장한다. 로그인 성공은 `ADMIN_LOGIN`과 방법(`EMAIL_OTP`, `GOOGLE`)으로 세션과 같은 트랜잭션에 저장하며, 기록하지 못하면 로그인도 실패한다. 활성 운영자의 인증번호 오류는 `ADMIN_LOGIN` 실패로, 로그아웃은 `ADMIN_LOGOUT`으로 저장한다. 운영자가 아닌 주소의 시도와 기한 만료에 따른 종료는 이 표에 남기지 않는다. 원문 검색어·주소·OTP·운동 기록·공지 본문은 저장하지 않는다. 기록 테이블의 운영 보존, 법정 최소 기간, 외부 보관과 운영자에 의한 위변조 방지 권한을 배포 단계에서 확인한다.

관리 기록의 자체 보존 작업은 OVERLOAD_ADMIN_RETENTION_ENABLED가 명시적으로 활성화된 환경에서 UTC 기준 매일 실행한다. 일반 접속기록 2년, 운영자 역할 변경 기록 3년, 초대 기록 30일, 삭제 요청 확인 기록 1년을 적용한다. 실제 법정 보존·별도 보관 및 분쟁 예외, 독립 감사 저장 위치의 권한과 보존 작업을 운영자가 대조한 이후 활성화한다.
