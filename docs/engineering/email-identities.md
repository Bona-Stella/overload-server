# 이메일 로그인 신원 · WORK 02-F

정식 회원은 인증된 이메일을 하나만 가진다. 이 신원이 로그인과 민감 작업의 증명 대상이다. 별도 연락처 등록, EMAIL 연결·해제·교체 API는 없다. Google의 주소가 바뀌어도 이 주소는 유지한다.

## 최근 이메일 소유 증명

실제 OTP를 소비한 세션의 계정·세션·증명 UUID·검색값과 서버 시각을 확인한다. Google 로그인과 기기 간 증명 공유는 허용하지 않는다. 지정 로컬 테스트와 공개 체험의 조건은 [OTP 계약](email-otp.md)을 따른다.

## HTTP 계약

[인증 API](../api/authentication.md)의 조회·재인증·변경만 지원한다. 조회는 소유자와 공급자별 신원 ID, 마스크와 유효한 형식의 증명 정보만 사용한다. [이메일 변경](reauthentication-email.md)과 [Google 연결 및 해제](google-identities.md)를 참조한다.

## 트랜잭션과 경합

[V87](../../src/main/resources/db/migration/V87__single_verified_login_email.sql)의 사용자별 공급자 UNIQUE와 전역 신원 UNIQUE, 지연 FK가 중복 소유와 이메일 없는 커밋을 막는다. 계정 변경은 현재 사용자를 잠그고 인증 세션과 대상 신원을 다시 확인한다. 주소 교체 시 로그인 세대와 증명 버전을 바꾼다. 이전 세대의 미완료 로그인이 해제된 주소로 계정을 만들거나 새 소유자 권한을 얻을 수 없다.
