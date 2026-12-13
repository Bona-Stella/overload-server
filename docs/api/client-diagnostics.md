# Frontend 진단 수집 API

`POST /api/v1/diagnostics/client`는 제품 오류 진단 이벤트의 제한된 배치를 수신한다. 검수에서 활성화하며 제품 서버 기본값은 비활성화다. 데이터베이스를 이용하지 않는다.

## 접근 및 응답

- 인증 전후 동일하게 쿠키·인증 헤더 없이 호출한다. 이 URL의 필터는 기존 Request ID 이후, Spring Session·Security 이전에 등록한다. 기존 인증·CSRF·CORS 처리에는 변경이 없다. 진단 URL 자체는 CSRF 토큰을 사용하지 않고 허용 목록의 완전 일치 `Origin`, 제공된 경우 `Sec-Fetch-Site: same-origin`, 무자격증명 요청을 요구한다. 브라우저 외 호출자가 제공한 Origin은 인증 근거가 될 수 없다.
- 요청은 압축되지 않은 `application/json` 또는 `application/json; charset=utf-8`, 최대 8,192 bytes, query 없이 사용한다. 본문은 `{"events":[...]}` 한 객체이며 1~8건을 받을 수 있다. 중복 JSON 키, trailing JSON, 불필요한 속성, 임의 문자열 필드를 거절한다.
- 204는 유효한 배치를 수신했으며 신규 ID를 받아들였거나 이미 처리된 ID였음을 뜻한다. 로그 파일 기록이나 외부 수집까지 보장하지 않는다. 응답은 no-store이며 진단 데이터를 반환하지 않는다.
- 400은 잘못된 JSON/스키마, 403은 Origin·credential 위반, 404는 비활성화, 405는 메서드, 413은 크기, 415는 MIME/압축, 429는 예산 초과다. 429는 `Retry-After: 3`을 준다. 전송 실패·429·5xx는 제한된 동일 ID 재시도 대상이다. 다른 4xx는 버린다.
- 서버 인스턴스당 토큰 버킷 24개, 분당 24회 충전, 수신 동시 처리 4개다. 배치 제한과 함께 지속 최대 192건/분을 제한한다. IP나 계정을 버킷 키로 수집하지 않는다. 같은 ID는 최대 24시간·4,096건의 인메모리 기록에서 중복 처리한다. 재시작·상한 이후 중복이 가능하다.
- 수신 필터는 제품 포트 전용이다. 결과 Counter는 별도 관리 포트에서 조회하며 PWA의 요청·응답 규격은 동일하다. [운영 메트릭](../../../overload-pwa/docs/engineering/observability.md#일반-health와-내부-지표)

## 사건 스키마

| 필드 | 요구 조건 |
| --- | --- |
| `schemaVersion` | 정수 1 |
| `diagnosticId` | 소문자 UUID |
| `occurredAt` | UTC ISO-8601 ms 문자열, 서버 수신 시점의 24시간 전부터 최대 5분 이후 |
| `buildVersion` | 1~10자리 숫자 세 묶음의 앱 버전 |
| `releaseId` | 선택, 24자리 소문자 hex |
| `execution` | `browser` 또는 `standalone` |
| `component` | `app`, `auth`, `workout`, `routines`, `catalog`, `statistics`, `deload`, `settings`, `pwa` |
| `event`, `errorCode` | 아래의 허용 조합 |
| `status` | 선택, HTTP 상태 정수 100~599 |
| `requestId`, `proxyRequestId` | 선택, 소문자 UUID. 브라우저 관찰값이라 서버 로그에 `clientRequestId`·`clientProxyRequestId`로 기록 |
| `durationMs` | 선택, 정수 0~120,000. 브라우저 관찰값 |
| `exceptionType` | 선택, 고정 브라우저 예외 이름 또는 `Other`. 허용 목록은 수신 코드에서 검증 |

| 이벤트 | 허용 코드 |
| --- | --- |
| `client.boot.failed` | STARTUP, ASSET |
| `client.render.failed` | RENDER |
| `client.javascript.failed` | UNCAUGHT, REJECTION |
| `client.http.failed` | HTTP, NETWORK, TIMEOUT, BODY, MIME |
| `client.response.invalid` | DTO |
| `client.storage.failed` | OPEN, UPGRADE, BLOCKED, READ, WRITE, TRANSACTION, QUOTA, RESTORE |
| `workout.sync.failed` | LOCAL, SEND, ACK_UNKNOWN, READBACK, EDITOR_CHANGED, GENERATION_CHANGED, AUTO_CLOSED |
| `workout.sync.recovered` | READBACK, REPLAY, ACK, AUTO_CLOSED |
| `pwa.update.failed` | POLICY, RELEASE, REGISTRATION, INSTALL, DOWNLOAD, ASSET, HASH, CACHE, ACTIVATION, MESSAGE, VERIFICATION |
| `pwa.update.deferred` | OTHER_WINDOWS, UNSAVED, WORKOUT, UNKNOWN |
| `pwa.update.recovered` | VERIFICATION |

서버는 허용된 이벤트의 받는 시각과 INFO 레벨을 스스로 생성한다. 원격 payload에 level, service, message, 계정·세션 식별자, 경로, 원본 오류 및 제품 데이터를 받지 않는다. 운영 활성화는 개인정보 정책·고지, 동일 출처, 제한 예산, 접근·삭제 정책을 배포 시 확인한 뒤 결정한다. [운영 관측성](../../../overload-pwa/docs/engineering/observability.md)
