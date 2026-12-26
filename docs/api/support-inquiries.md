# 회원 문의 접수

회원이 앱에서 보낸 문의를 저장한다. 관리자는 [관리자 API](admin.md#문의-관리)로 읽고 처리하며, 답변이 필요하면 이메일로 보낸다. 회원이 보낸 문의를 다시 조회하는 API는 없다.

## POST /api/v1/support/inquiries

로그인 세션과 CSRF 헤더가 필요하다. 응답은 `no-store`다.

| 필드 | 필수 | 규칙 |
| --- | --- | --- |
| `requestId` | 예 | 클라이언트가 만든 UUID. 문의 ID가 되며, 응답을 받지 못했을 때 같은 값으로 다시 보낸다. |
| `expectedUserId` | 예 | 작성을 시작한 계정의 ID. 현재 세션과 다르면 접수하지 않는다. |
| `kind` | 예 | `BUG`(버그 신고), `FEATURE`(기능 건의), `GENERAL`(일반 문의) |
| `body` | 예 | 앞뒤 공백을 뺀 1~2,000자. 줄바꿈은 LF로 저장한다. |
| `appVersion` | 아니요 | `MAJOR.MINOR.PATCH` |
| `execution` | 아니요 | `browser` 또는 `standalone` |
| `error` | 아니요 | `BUG`에만 첨부한다. 아래 필드만 저장하고 나머지는 버린다. |

`error`는 앱의 오류 상세에 표시하는 값이다. `title`(200자 이하)과 `occurredAt`(ISO 8601 UTC)은 필수다. `errorCode`, `event`, `feature`(40자 이하), `status`(100~599), `releaseId`, `requestId`, `proxyRequestId`, `diagnosticId`는 값이 있을 때만 보낸다.

성공하면 `201 {id, createdAt}`를 반환한다. 같은 `requestId`와 같은 내용을 다시 보내면 새로 저장하지 않고 처음 결과를 반환하며, 제한 횟수도 늘지 않는다.

| 응답 | 코드 | 의미 |
| --- | --- | --- |
| 400 | `INVALID_REQUEST` | 입력 규칙 위반 |
| 401 | `AUTHENTICATION_REQUIRED` | 로그인 필요 |
| 403 | `ACCESS_DENIED` | 공개 체험 계정 |
| 409 | `ACCOUNT_CHANGED` | 다른 계정으로 바뀐 창에서 보냄 |
| 409 | `REQUEST_CONFLICT` | 같은 `requestId`에 다른 내용 |
| 429 | `INQUIRY_TOO_SOON` | 마지막 접수 후 1분 이내. `Retry-After` 제공 |
| 429 | `INQUIRY_DAILY_LIMIT` | 한국 날짜 기준 하루 5건. `Retry-After`는 다음 자정까지의 초 |
| 429 | `INQUIRY_OPEN_LIMIT` | 완료되지 않은 문의가 3건. 기다릴 시간을 알 수 없어 `Retry-After`가 없다. |
| 503 | `INQUIRY_UNAVAILABLE` | 저장 실패 |

회원 행을 잠근 뒤 제한을 확인하므로 동시에 보내도 제한을 넘지 않는다.

## 보관과 삭제

완료한 문의는 30일 뒤 매일 03:45(KST) 정리 작업이 삭제한다. 완료하지 않은 문의는 남는다. 관리자는 상태와 관계없이 문의를 직접 삭제할 수 있고, 삭제한 문의는 접수 제한 횟수에서 빠진다. 회원이 탈퇴하면 문의도 즉시 삭제하고, 운동 초기화에서는 유지한다.
