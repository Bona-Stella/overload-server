# 계정별 스팟라이트 가이드 상태

홈·루틴·운동·기록 가이드를 회원이 끝냈는지 계정별로 저장한다. 일반 앱에서는 가이드를 꺼 두어 아직 호출하지 않는다. [노출·종료 정책](../../../overload-pwa/docs/product/spotlight-guides.md) · [앱의 동기화](../../../overload-pwa/docs/product/spotlight-guides.md#guide-recovery) · [저장 구조](../database/schema.md#user_guide_states)

두 요청 모두 [현재 SESSION 쿠키](authentication.md)를 사용한다. FREE·PLUS·예약 내부 developer가 대상이다. 공개 DEMO는 조회와 쓰기를 모두 거부한다. TEST 등급 자체로 판정하지 않는다. 내부 계정 로그인에 대한 기존 환경 제한도 유지된다. 다른 소유자를 선택하는 경로나 쿼리가 없다. 성공과 오류 모두 `Cache-Control: no-store`를 적용한다.

## GET /api/v1/guide-states

본문과 쿼리가 없다. 다음은 200 응답 예시다.

```json
{
  "userId": "00000000-0000-4000-8000-000000000008",
  "states": {
    "home": "UNSEEN",
    "routine": "UNSEEN",
    "workout": "COMPLETED",
    "records": "UNSEEN"
  }
}
```

유효한 사용자 행을 기준으로 전용 상태 행을 선택적으로 조인한다. 상태 행이 없을 때만 네 값을 모두 `UNSEEN`으로 반환한다. 조회로 행을 만들거나 안내 권한을 지급하지 않는다. 저장된 안내 플래그는 전송하지 않는다.

## PATCH /api/v1/guide-states

쿼리 없이 같은 세션의 `X-CSRF-TOKEN`과 `Content-Type: application/json`을 사용한다. 요청은 네 문자열 필드를 각각 한 번 포함하는 객체 하나다.

```json
{
  "expectedUserId": "00000000-0000-4000-8000-000000000008",
  "guide": "home",
  "state": "SKIPPED",
  "source": "AUTO"
}
```

| 필드 | 허용값 |
|---|---|
| `expectedUserId` | 인증 사용자와 일치하는 하이픈 포함 소문자 표준 UUID. 비교에만 사용하며 저장 소유자는 principal에서 얻는다 |
| `guide` | `home`, `routine`, `workout`, `records` |
| `state` | `SKIPPED`, `COMPLETED` |
| `source` | `AUTO`, `MANUAL` |

다음은 최초 자동 종료를 커밋한 200 응답 예시다.

```json
{
  "userId": "00000000-0000-4000-8000-000000000008",
  "states": {
    "home": "SKIPPED",
    "routine": "UNSEEN",
    "workout": "COMPLETED",
    "records": "UNSEEN"
  },
  "showReplayHint": true
}
```

| 잠근 상태 | SKIPPED 요청 | COMPLETED 요청 |
|---|---|---|
| UNSEEN | SKIPPED | COMPLETED |
| SKIPPED | SKIPPED | COMPLETED |
| COMPLETED | COMPLETED | COMPLETED |

- 첫 유효한 종료에만 행을 만든다. 동일·하위 요청도 이 트랜잭션이 확정한 전체 상태를 200으로 반환한다. 동시에 처리된 다른 응답의 도착 순서를 최신 상태의 기준으로 사용하지 않는다.
- MANUAL은 상태만 반영하고 항상 false를 반환한다. 계정 최초 AUTO는 수동 완료 뒤 상태 승격이 없어도 권한을 배정한다. 다른 가이드 또는 다른 기기와 경합해도 한 트랜잭션에서만 true다. 롤백 시 상태와 권한 모두 복원된다. 응답 유실 뒤 재전송하면 false다.
- 비정상 종료·지연·유예·장애를 저장하지 않는다. 초기화·재지급·표시 확인 API는 없다. 실제 안내 표시와 미전송 복구는 [PWA에서 처리한다](../../../overload-pwa/docs/product/spotlight-guides.md#guide-recovery).

## 저장 방식

`user_guide_states`는 회원마다 최대 한 행이다. 네 가이드의 상태와 안내 배정 여부를 한 행에 두어 한 번에 읽고 함께 잠근다. 가입할 때 만들지 않으며, 운동 데이터 초기화에도 유지하고 회원 탈퇴 때 함께 삭제한다. 운동 설정이나 `users`에 두지 않은 이유는 초기화 때 지워지거나 운동·인증과 같은 행을 다투게 되기 때문이다.

PATCH 한 건은 다음 순서로 처리한다. [구현](../../src/main/java/com/overload/overload_server/guide/GuideStateService.java)

1. 회원 행을 `FOR KEY SHARE`로 잡고 기기 세션을 다시 확인한다. 탈퇴·초기화가 먼저 잠갔으면 기다리고, 없어진 회원에게 행을 만들지 않는다.
2. 상태 행이 없으면 기본값으로 만들고 `FOR UPDATE`로 읽는다. 동시에 처음 저장해도 잠근 뒤의 값으로 계산한다.
3. 요청한 가이드의 열만 더 높은 상태로 올리고 나머지 세 열은 그대로 둔다. 바뀐 것이 없으면 쓰지 않는다.

<a id="replay-hint"></a>

`replay_hint_claimed`는 다시 보기 안내를 이미 배정했는지 나타낸다. 네 상태만으로는 설정에서 직접 본 회원과 자동으로 한 번 본 회원을 구분할 수 없어 따로 둔다. 배정은 계정당 한 번이고 응답이 사라져도 다시 주지 않는다. 실제로 화면에 표시했다는 뜻은 아니다.

가이드를 추가하면 열과 제약, 허용값, DTO, 전이 검사를 같은 변경에서 함께 늘린다.

## 거부와 실패

[공통 HTTP 규칙](README.md#공통-http-계약)에 따라 인증 상태와 세션 기한·가입 기기·범위를 확인하고 CSRF를 검증한다. 인증된 DEMO의 PATCH에서 CSRF가 잘못되면 DEMO 제한보다 CSRF 거부가 먼저다. 인증이 없는 요청은 CSRF 오류 경로에서도 401이다. 응답 본문 형식은 `{"code":"INVALID_REQUEST"}`이다.

| HTTP | code | 조건 |
|---|---|---|
| 400 | INVALID_REQUEST | 쿼리, GET 본문, 필드 누락·추가·중복, null, 타입·대소문자·UUID·값 오류, UNSEEN 요청, 배열·복수 JSON·잘못된 JSON |
| 401 | AUTHENTICATION_REQUIRED | 비로그인, 만료·철회·교체, 유효한 사용자 없음 |
| 403 | CSRF_INVALID | 인증 후 쓰기 CSRF 누락·불일치 |
| 403 | ACCESS_DENIED | 공개 DEMO |
| 409 | GUIDE_OWNER_MISMATCH | 형식이 올바른 예상 UUID와 현재 사용자 불일치 |
| 415 | UNSUPPORTED_MEDIA_TYPE | PATCH의 JSON 콘텐츠 유형 누락 또는 미지원 |
| 500 | INTERNAL_ERROR | 가이드 저장소 접근·트랜잭션 실패. 프록시·필터 단계의 5xx는 별도 경계다 |

요청 본문과 식별자, 인증 비밀값을 가이드 로그에 기록하지 않는다. 인증·세션 활동 갱신은 공통 보안 계층의 기존 동작이다. 가이드 상태와 표시 권한은 거부 시 변경하지 않는다.
