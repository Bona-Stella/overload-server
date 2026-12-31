# 계정 생성과 초기값

회원은 검증된 이메일 OTP의 `AccountProvisioningService.provisionForLogin` 또는 검증된 Google·이메일의 `joinGoogle`에서만 만들어진다. `provision(VerifiedIdentity, nickname)`은 서버 내부 경로다. 공개 계정 생성 API, 테스트용 우회 경로, 앱 시작 때의 임의 계정 생성은 없다.

새 회원에게는 UUID와 세대 0, 선택 닉네임(null 가능), 가입 문서 확인 기록, 기본 휴식·알림, 디로딩 분석 ON과 0주, 빈 활성 주간 프리셋 1개(자동 순환 OFF)를 만든다. 루틴과 운동 기록은 비어 있고, 제조사 선택 행이 없으면 전체 사용이다. [가이드 상태](../api/guide-states.md)는 가입 때 만들지 않고 첫 종료 때 만든다. [인증 API](../api/authentication.md) · [스키마](../database/schema.md)

인증 단계는 [이메일 OTP](email-otp.md), [Google 로그인](google-oidc.md), [보안과 세션](security-session.md), 화면 쪽은 [PWA 인증](../../../overload-pwa/docs/engineering/authentication.md)을 따른다.

## 신원 입력 계약

`VerifiedIdentity`는 요청 DTO나 인증 증명이 아니다. 신뢰할 수 있는 검증 코드가
검증을 마친 결과만 생성·전달해야 한다. 생성자의 형식 검사만으로 로그인 성공을 판단하지 않는다.

| 제공자 | issuer / subject |
|---|---|
| google | 검증된 `iss`의 `accounts.google.com` / `https://accounts.google.com`을 `https://accounts.google.com`으로 통일. 검증된 `sub`는 대소문자 포함 그대로 유지 |
| email | 고정 issuer `overload:email`. 검증 주소의 도메인만 Locale.ROOT 소문자화, 로컬 부분의 대소문자·점·플러스 태그는 보존 |

신원은 `(provider, issuer, subject)` 전체로 식별한다. Google 식별자 대신 이메일을 쓰거나
주소 일치를 이유로 계정을 연결/병합하지 않는다. 이메일의 앞뒤 공백을 조용히 제거하거나
Gmail 점·플러스 별칭을 합치지 않는다. 입력은 비어 있거나 공백·제어문자를 포함할 수 없다.
EMAIL `subject`는 정규화 주소의 검색 HMAC이다. 별도 암호문은 운영 키 교체 시 검색값을
재생성하는 데 사용한다. 기존 유일 제약으로 동시 가입과 연결 충돌을 막는다. [스키마](../database/schema.md#auth_identities)
이메일 형식 검사는 내부 계약의 최소 모양 검사이며, 완전한 주소 검증/OTP 구현이 아니다.
같은 주소 처리 규칙을 OTP 발급·검증·신원 조회에 똑같이 적용한다. IDN·국제화 주소는 지원하지 않는다.
신원 객체의 `toString()`은 실제 subject를 노출하지 않는다.

## 원자성·동시성

EMAIL이 없는 사용자 커밋은 불가능하다. [Google 신규 가입](google-oidc.md)은 joinGoogle에서 검증된 이메일과 Google, 문서 동의·고지와 기본 운동 설정을 같은 트랜잭션에 생성한다. 기존 회원이면 확인한 소유자에게만 Google을 추가한다. 아래 단일 신원 생성 절차는 EMAIL 가입 기준이다.

1. 새로운 READ COMMITTED 트랜잭션에서 신원으로 계정을 찾는다. 재진입 시 사용자 행을
   `FOR UPDATE`로 잠그고 현재 UUID·세대·닉네임을 반환한다. 기존 종목/설정/닉네임을 덮어쓰지 않는다.
2. 신원이 없으면 서버 UUID로 users와 auth_identity를 삽입한다.
3. `auth_identities_credential_unique`를 지정한 `ON CONFLICT DO NOTHING`으로 동일 신원의
   동시 생성 경쟁을 처리한다. 다른 PK/FK/CHECK 오류를 성공으로 바꾸지 않는다.
4. 신원 삽입 성공 시 휴식·알림 기본 설정, 디로딩 분석 초기값, [빈 활성 프리셋과 순환 OFF 상태](../api/weekly-schedule.md#프리셋-저장과-신규-계정)를 같은 트랜잭션에서 삽입하고 커밋한다. 빈 프리셋은 적용 일정의 근거가 되지 않는다.
   어느 단계에서든 SQL 오류가 나면 전체를 롤백한다.
5. 경쟁에서 신원 삽입이 0행이면 그 요청의 users도 롤백한 후, 새 트랜잭션에서 승자의 계정을 읽는다.
   승자 계정이 그 사이 제거됐다면 오류를 전달하며 무한 재시도/자동 계정 복구는 하지 않는다.

서비스는 `REQUIRES_NEW`로 자기 트랜잭션을 소유한다. 호출자의 다른 쓰기와 함께 커밋되는 계약이 아니다.
인증 검증 후 **외부 쓰기 트랜잭션을 잡지 않은 경로**로 호출한다.
외부 트랜잭션이 사용자 잠금을 보유한 상태로 호출하거나 연결 풀을 고갈시키는 중첩 호출을 만들지 않는다.
명시적 [이메일 변경](email-identities.md)은 별도 서비스가 사용자 락과 이메일 소유 증명을 검증하며,
계정 생성 경로를 호출하지 않는다. 기존 신원 조회는 사용자 락 이후 credential 소유권도 새로 확인한다.
계정 생성 정책과 충돌 시 전체 롤백은 유지한다. [Google LINK/UNLINK](google-identities.md)도
별도 기존 계정 변경이며 계정 생성 경로를 호출하지 않는다.

## 소유권과 세대

- 운동 데이터는 `(user_id, data_generation)` 복합 FK로 소유자와 세대를 함께 묶는다. 로그인 신원(`auth_identities`)은 계정과 함께 유지되므로 세대를 갖지 않는다. 테이블과 제약은 [DB 설계서](../database/schema.md)를 따른다.
- UUID는 서버에서 만들고 시각은 `TIMESTAMPTZ`다. 삭제·갱신 cascade는 두지 않는다.

FK는 잘못된 소유자·세대의 **관계 연결**을 거부한다. SQL에 임의의 유효한 user_id를 넣는 호출자의
권한까지 증명하지는 않는다. AccountRepository는 패키지 내부에 제한되어 있고 신원 조회·새 계정 기본값을 처리한다.
운동 읽기/편집은 인증 principal의 user_id와 서버 세대를 조건으로 사용하며 클라이언트 user_id를 신뢰하지 않는다.

전체 초기화는 사용자 행을 `SELECT ... FOR UPDATE`로 잠그고 현재 세대의 운동 행을 삭제한 뒤 세대를 증가시킨다. 사용자 UUID, 가입일, 신원, 닉네임을 유지한다. 운동 기본값은 초기화와 신규 가입에서 생성하며 기존 신원의 재로그인에서는 저장된 행을 사용한다. [물리 삭제와 FK 순서](../database/schema.md#workout-reset-data)

## 승인된 운영 초기값

신규 가입과 전체 초기화는 같은 `AccountRepository.insertInitialWorkoutData`로 DB 기본값을 사용한다. 가변 구간은 목표 반복 상한 1~5회 210초, 6~10회 180초, 11~15회 120초, 16회 이상 90초다. 기존 계정 재진입에서는 저장 배열을 유지한다. 계정별 알림 기본값은 [통합 운동 설정](../api/workout-online-write.md#patch-apiv1workout-settings)을 따른다. [전체 초기화 API](../api/workout-reset.md) 적용 일정과 수행 기록은 신규 가입에서 만들지 않는다. [주간 프리셋](../api/weekly-schedule.md#프리셋-저장과-신규-계정) · [설정 컬럼](../database/schema.md#user_workout_settings)

## 디로딩 분석 초기값

신규 계정은 같은 트랜잭션에서 [분석 설정](../api/deload-analysis.md)을 함께 만든다. 기본 ON, version·epoch 0, 기준 시각은 `users.created_at`이며 시간대는 미확정이다. 신원 경쟁에서 지거나 초기값 저장이 실패하면 분석 행도 함께 되돌린다. 다시 로그인할 때는 초기값을 만들지 않는다.

## 기술 근거

- [Google issuer 및 sub 규약](https://developers.google.com/identity/openid-connect/openid-connect#validatinganidtoken)
- [PostgreSQL INSERT / ON CONFLICT](https://www.postgresql.org/docs/18/sql-insert.html)
- [Spring 트랜잭션 전파](https://docs.spring.io/spring-framework/reference/data-access/transaction/declarative/tx-propagation.html)

## 신규 계정 등급

일반 이메일 또는 Google 가입 시 기본 등급은 FREE다. 기존 가입 트랜잭션에는 등급 저장이 필요 없다. 예약 UUID는 인증 방식과 관계없이 TEST로 판정하고, PLUS는 최고 관리자가 기존 영상 허용 행으로 관리한다. [세션과 계정 등급](security-session.md#계정-등급과-기능-권한)

관리자 초대는 발송 접수와 실제 가입을 구별한다. 계정·인증 신원·동의 기록 생성은 기존 사용자 인증 절차에서만 이뤄진다. 최초 운영 권한은 명시적 비웹 명령에서 기존 검증 계정 UUID에 부여한다. [관리자 API](../api/admin.md)
