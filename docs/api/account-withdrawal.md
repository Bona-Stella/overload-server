# 회원 탈퇴 API · N-05A

V88의 [가이드 상태와 최초 안내 권한](guide-states.md)은 `users` 삭제 시 FK로 연쇄 삭제된다. 동일한 로그인 정보를 사용해도 새 UUID는 과거 가이드 상태를 승계하지 않는다.

## DELETE /api/v1/account

V72에서 LOGIN 챌린지는 계정의 EMAIL 검색 HMAC으로 찾아 삭제한다. 계정에 귀속된 재인증·등록 OTP는
계정 UUID로 찾으며, 다른 계정과 공유할 수 있는 LOGIN·IP 제한은 기존 만료 기준을 적용한다.

현재 로그인한 Overload 계정과 계정 소유 데이터를 즉시 삭제한다. ACTIVE와 논리 삭제된 서버 기록도 포함한다. 운동 종료나 미전송 자료의 선행 동기화는 필요 없다. 일반 로그아웃과 [전체 운동 데이터 초기화](workout-reset.md)는 각자의 보호 정책을 적용한다. [제품 정책](../../../overload-pwa/docs/product/requirements.md#104-삭제전체-초기화와-실사용-전환)

현재 `SESSION` 쿠키, `X-CSRF-TOKEN`, `Content-Type: application/json`을 사용한다. 선택적 내보내기와 현재 세션에서의 로그인 이메일 확인이 끝나면 사용자가 최종 확인한 계정·세대 값을 보내야 한다. 현재 계정 UUID는 `GET /api/v1/auth/session` 또는 `GET /api/v1/workout-settings`에서 확인하고, 세대는 운동 설정에서 확인한다.

```json
{"expectedUserId":"3d0dbfb8-9e32-4829-a433-3aa018bfdd26","expectedDataGeneration":"0"}
```

- `expectedUserId`는 소문자 표준 UUID 문자열이다. 서버가 인증 주체와 대조하는 값이며 삭제 대상을 지정할 권한은 서버 세션이 가진다.
- `expectedDataGeneration`은 음이 아닌 signed 64-bit 정수의 정규 문자열이다. 두 필드가 모두 필요하며 추가 필드와 query는 거부한다.
- 서버는 잠근 현재 계정 및 JDBC 세션에서 로그인 이메일 소유 증명을 직접 검증한다. 증명은 현재 계정·세션·로그인 이메일와 일치하고 기존 10분 유효 기간을 충족해야 한다. 로그인 이메일 접근이 불가능한 경우의 별도 확인은 운영 지원 범위다.

**확정 성공은 `204 No Content`다.** 삭제 트랜잭션이 커밋된 뒤 현재 요청의 인증 상태를 해제하고 `SESSION`을 만료시킨다. 응답 본문은 비어 있으며 `Cache-Control: no-store`를 보낸다. 다른 기기의 JDBC 세션도 삭제되며 이후 기존 세션을 이용한 요청은 인증에서 거부된다. 서버 트랜잭션의 삭제 순서와 공유 OTP 제한 보존은 DB 설계서를 따른다. 브라우저 정리·재시도 및 화면 전환은 N-05B에서 연동했다. [저장소와 FK](../database/schema.md#account-withdrawal-data)

| HTTP | code | 조건 |
| --- | --- | --- |
| 400 | `INVALID_REQUEST` | 본문·UUID·세대·query 형식 오류 |
| 401 | `AUTHENTICATION_REQUIRED` | 현재 세션 누락·만료·교체, 또는 계정 삭제 후 기존 세션 사용 |
| 403 | `CSRF_INVALID` / `ACCESS_DENIED` | 공통 보안 경계에서 요청 거부 |
| 403 | `EMAIL_OWNERSHIP_PROOF_REQUIRED` | 현재 JDBC 세션의 로그인 이메일 증명 누락·불일치·만료 |
| 409 | `REAUTH_EMAIL_REQUIRED` | 로그인 이메일 확인 불가 |
| 409 | `ACCOUNT_MISMATCH` | 최종 확인의 계정 UUID와 현재 인증 주체 불일치 |
| 409 | `DATA_GENERATION_MISMATCH` | 기대 세대와 현재 세대 불일치 |
| 503 | `ACCOUNT_WITHDRAWAL_UNAVAILABLE` | DB 또는 삭제 트랜잭션 오류 |

오류 JSON은 `{"code":"…"}`이다. 문의에 `X-Request-ID`를 사용할 수 있다.

### 결과 불확실 및 N-05B 처리

1. 해당 요청의 `204`를 수신하면 탈퇴 완료로 전환한다. 폐기 작업은 최종 확인 때 캡처한 이전 계정 UUID의 전체 로컬 범위에 적용한다. 현재 기기에서 전송을 종료하고, 같은 출처의 탭과 공유하는 저장소 및 접근 상태를 정리한다. 다른 기기에 남아 있는 오프라인 사본은 그 기기의 저장소에 있다.
2. 형식·CSRF·이메일 소유 증명·계정·세대 오류는 해당 요청의 거부다. 로컬 원본을 보존한다. 사용자가 다시 요청하려면 현재 계정과 세대를 확인하고 명시적인 최종 확인을 받는다.
3. 응답 유실, `503`, `401`이면 캐시 없이 `GET /api/v1/auth/session`을 조회한다. 기존 UUID로 `200`이면 조회 시점에 그 계정이 남아 있다. `401`, 세션 만료, 다른 계정의 `200`, 조회 실패는 기존 탈퇴 성공의 증거가 아니므로 결과 미확인 상태를 유지한다. 다른 계정이나 새 세대로 기대값을 바꿔 자동 제출하지 않는다. 계정별 탈퇴 영수증이나 상태 조회는 제공하지 않는다.

### 재가입

새로 시작한 이메일 OTP 또는 Google 로그인으로 가입하면 새 UUID와 초기 운동 세대 `0`, 빈 운동 상태, 신규 기본 휴식 210·180·120·90초가 생성된다. 다른 기존 회원은 시작 세대 또는 그 이전에 연결된 신원으로 이메일 OTP와 Google 로그인을 계속할 수 있다. 탈퇴 이전의 인증 요청은 삭제된 계정을 만들거나 같은 신원으로 재가입한 계정에 접근할 수 없다. 탈퇴 시점에 진행 중인 미귀속 가입은 탈퇴한 계정의 시도와 구별할 수 없으므로 현재 신원이 없거나 시작보다 늦은 세대에 연결됐다면 새 인증이 필요하다. 이전 계정으로 발행된 운동 자료와 인증 세션은 새 계정에 연결하지 않는다. 루틴 파일의 유효한 루틴은 가져올 수 있으며 이전 UUID로 서명된 메모는 제외한다. [루틴 파일 정책](routine-management.md#n03a-routine-file)

로그인 재시작은 이메일의 기존 `401 OTP_INVALID` 또는 Google의 기존 로그인 실패 복귀로 처리한다. 이메일 재발급은 기존 재발송 대기와 `429 OTP_RATE_LIMITED`의 `Retry-After`를 적용한다. N-05B의 탈퇴 성공 판정과 서버 재조회 계약은 위와 같다. [이메일 로그인](../engineering/email-otp.md) · [Google 로그인](../engineering/google-oidc.md)
