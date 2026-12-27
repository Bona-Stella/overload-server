# 전체 운동 데이터 초기화 API · N-04A

V88의 [계정별 스팟라이트 상태](guide-states.md)와 최초 안내 권한은 운동 세대에 속하지 않는다. 초기화 전후 같은 행을 보존하며 설정 기본값을 만들 때도 생성하지 않는다.

## POST /api/v1/account/workout-reset

현재 로그인 계정의 전체 개인 운동 데이터와 설정을 신규 가입 상태로 돌린다. 계정과 연결된 인증 수단, 로그인 이메일, 현재 및 기존 로그인 세션과 기기, 공용 카탈로그, 시연 접근 권한과 사용량을 유지한다. 진행 중 운동과 미전송 데이터는 사용자의 최종 확인으로 폐기 대상이 된다. 운동 종료와 선행 동기화 없이 요청할 수 있다. [제품 정책](../../../overload-pwa/docs/product/requirements.md#104-삭제전체-초기화와-실사용-전환) · [회원 탈퇴 API](account-withdrawal.md)

현재 쿠키 세션, `X-CSRF-TOKEN`, `Content-Type: application/json`을 사용한다. 서버는 해당 세션에서 로그인 이메일의 소유 증명을 확인한다. 일반 계정은 이메일 로그인 또는 기존 로그인 이메일 검증 흐름에서 실제 소유 증명을 발급받는다. 명시적으로 허용된 전용 테스트 계정은 별도 로그인 이메일 재인증을 완료하여 테스트용 소유 증명을 발급받는다. 두 증명 모두 해당 계정·세션·로그인 이메일의 증명 시점부터 10분까지 유효하다. [지정 로컬 테스트 정책](../engineering/email-otp.md#지정-카탈로그-개발-계정의-공통-이메일-otp) 현재 세션에서 증명을 확인하고 트랜잭션 커밋 직전에 유효성을 다시 확인한다. [인증 계약](../engineering/security-session.md)

요청에는 음이 아닌 signed 64-bit 정수의 정규 문자열인 `expectedDataGeneration` 하나를 보낸다. 계정 ID나 재인증 여부를 받는 필드와 query는 없다. 예시 요청과 성공 응답은 아래와 같다.

```json
{"expectedDataGeneration":"0"}
```

```json
{"dataGeneration":"1"}
```

성공은 `200 OK`와 `Cache-Control: no-store`다. `dataGeneration`은 커밋된 새 세대다. 사용자 행을 잠근 상태에서 이전 세대의 모든 개인 운동 데이터를 물리 삭제한 후 세대를 증가시키고, 신규 가입과 같은 경로로 기본값을 생성한다. 실패하면 삭제, 세대 증가, 기본값 생성을 함께 롤백한다. 다음 조회에는 루틴·운동 기록·메모·적용 일정이 비어 있고, 자동 순환이 꺼진 빈 프리셋 한 개와 초기 운동 설정을 반환한다. 디로딩은 ON, 버전·epoch 0, 시간대 미확정 상태이며 epoch 시작은 새 세대의 DB 시각이다. [기본 휴식·알림](workout-online-write.md#patch-apiv1workout-settings) · [물리 삭제 관계](../database/schema.md#workout-reset-data)

| HTTP | code | 조건 |
| --- | --- | --- |
| 400 | `INVALID_REQUEST` | 누락 또는 잘못된 요청 본문·세대·query |
| 401 | `AUTHENTICATION_REQUIRED` | 인증 누락, 만료 또는 현재 세션 변경 |
| 403 | `CSRF_INVALID` / `ACCESS_DENIED` | 기존 보안 경계에서 거부 |
| 403 | `EMAIL_OWNERSHIP_PROOF_REQUIRED` | 현재 세션의 로그인 이메일 증명 누락, 불일치 또는 만료 |
| 409 | `REAUTH_EMAIL_REQUIRED` | 로그인 이메일 확인 불가 |
| 409 | `DATA_GENERATION_MISMATCH` | 요청의 기대 세대와 현재 세대 불일치 |
| 409 | `WRITE_CONFLICT` | 세대 증가 한계 또는 DB 트랜잭션 충돌 |
| 500 | `WORKOUT_DATA_WRITE_FAILED` | 운동 데이터 쓰기 실패 |
| 503 | `WORKOUT_DATA_UNAVAILABLE` | DB 연결 등 일시적인 처리 불가 |

오류 본문은 `{"code":"…"}`이며 응답의 `X-Request-ID`는 장애 조회에 사용할 수 있다.

### 응답 유실과 N-04B 처리

같은 기대 세대로 제출한 요청 중 최대 한 번만 초기화된다. 응답 유실이나 세대 충돌이면 `GET /api/v1/workout-settings`의 `userId`와 `dataGeneration`을 서버에서 새로 읽는다. 동일 계정에서 세대가 달라졌다는 것은 이전 세대가 교체되었다는 사실만 확인하며, 어느 요청이 전환을 일으켰는지 판별할 초기화 이력은 없다. 초기화 결과가 불확실해도 기대 세대를 새 값으로 바꿔 자동 제출하지 않는다.

같은 계정의 세대 전환을 확인한 뒤 N-04B 화면은 이전 세대의 운동·메모 로컬 데이터와 대기 중인 쓰기·재전송을 정리하고 현재 세대의 데이터를 다시 읽는다. 이전 세대 자료가 새 세대로 이동하지 않도록 한다. 서버 초기화 실패가 확인되었거나 세대 전환을 판별할 수 없으면 로컬 자료를 보존하고 성공 표시를 보류한다. [PWA 인계](../../../overload-pwa/docs/engineering/frontend.md#n04b-workout-reset-handoff)

PHASE 1-07의 [사용 제조사 선택](standard-exercise-catalog.md#phase-1-07-제조사-분류와-계정-선택)은 계정 수준에서 유지된다. 새 세대의 루틴 조회에 따라 기존 할당에 의한 잠금만 해제된다.
