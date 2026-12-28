# WORK 03-C-08 · 스팟라이트 계정 저장과 기기 동기화

2026-12-27 · **03-C-09-02 서버 구현**. [V88 전용 테이블](../database/schema.md#user_guide_states)과 [GET/PATCH 계약](../api/guide-states.md)을 적용한다. [제품 정책과 전이표](../../../overload-pwa/docs/product/spotlight-guides.md#transitions)를 유지한다. 2026-12-28에 [PWA 연동과 소유자 검수](../../../overload-pwa/docs/engineering/frontend.md#work03-guide-status)를 마쳤다.

## 1. 저장 경계 선택

| 후보 | 장점 | 한계와 판단 |
|---|---|---|
| `user_workout_settings` 확장 | 기존 조회·저장과 오프라인 캐시 활용 | [계정 생성](../engineering/account-provisioning.md) 시 현재 세대로 만들고 [운동 초기화](../api/workout-reset.md) 때 삭제·재생성한다. `expectedVersion`·세대별 캐시·START 직전 설정 조회에 가이드가 섞인다. 유지하려면 초기화 특례와 쓰기 충돌 처리가 필요하다 |
| `users`에 직접 열 추가 | 초기화 이후도 유지, 별도 조인 없음 | 가입·인증·운동 전이가 공유하는 소유자 행을 안내 처리까지 갱신한다. 작은 부가 기능 때문에 핵심 행 잠금과 모델이 커진다 |
| 가이드별 행 또는 JSON | 종류 추가가 쉽다 | 별도 전역 안내 플래그와 첫 행 경합 또는 JSON 필드 검증·부분 병합이 필요하다. 네 종류에는 이점이 작다 |
| **계정별 전용 1행** | 운동과 독립, 한 번의 조회, 한 행에서 네 상태와 최초 안내 원자 처리 | 새 테이블과 다음 가이드의 열 추가 비용을 감수하고 채택했다 |
| 기기 저장만 사용 | 빠르고 오프라인 사용 가능 | 브라우저 삭제·재설치·교체와 PC/모바일 공유를 충족하지 못한다. 미확인 종료 보조에 한정한다 |

근거는 V2의 복합 FK, V61의 초기값, V77 `delete_owner_workout`의 설정 삭제, `WorkoutDataDeletion.resetLockedGeneration`과 `AccountRepository.insertInitialWorkoutData`다. V80의 공지 읽음은 계정 FK와 탈퇴 연쇄 삭제의 선례다. 공지 revision 정책을 가져오지는 않는다. [운동 설정 계약](../api/workout-online-write.md)과 [공지 계약](../api/notices.md)을 각각 유지한다.

<a id="model"></a>

## 2. 모델과 동시성

`user_guide_states`와 `users`의 관계는 사용자당 0..1행이다. 가입 때 사전 삽입하지 않는다. 유효한 소유자의 행 부재만 기본값으로 해석하며 GET은 행을 생성하지 않는다. 자동·수동 중 처음 정상 종료한 PATCH에서 행을 만든다. 장애·지연·유예·보호 전환으로는 생성하지 않는다.

| 열 | PostgreSQL 권장 타입과 제약 | 의미 |
|---|---|---|
| `user_id` | UUID PK, FK → `users(id) ON DELETE CASCADE` | 인증 주체가 소유한다. PK 외 인덱스 불필요 |
| `home_state`, `routine_state`, `workout_state`, `records_state` | 각각 VARCHAR(16) NOT NULL DEFAULT 'UNSEEN', 각 열에 CHECK로 UNSEEN·SKIPPED·COMPLETED만 허용 | Java enum 이름 매핑. 숫자 순번이나 문자열 정렬로 비교하지 않는다 |
| `replay_hint_claimed` | BOOLEAN NOT NULL DEFAULT false | 최초 자동 종료 안내 권한을 이미 배정했는지 표시한다. 실제 열람·노출 증명은 아니다 |

`data_generation`, 기기 ID, 로그인 세션 ID, 단계, 예시 값, 시각 기반 우선순위, 요청 이력, 상태 초기화 API를 두지 않는다. 가이드 추가 시 새 열·제약과 허용 목록, DTO와 전이 테스트를 같은 변경에서 확장한다. 문구·단계 수정으로 자동 재노출하지 않는다.

**쓰기 한 건의 트랜잭션**

1. 현재 쿠키 세션과 CSRF, 대상 계정 자격, 요청 형식과 예상 계정을 검증한다. 계정 행을 `FOR KEY SHARE`로 보호한 다음 기기 세션 귀속과 유효성을 재검증한다. 다른 가이드 쓰기와 공유할 수 있지만 탈퇴·초기화가 먼저 `FOR UPDATE`를 취득하면 기다린다. 기존 인증/탈퇴의 잠금 순서를 역전하지 않는다. 계정 부재·세션 교체는 거부한다.
2. 최초 쓰기는 기본 행을 `INSERT … ON CONFLICT (user_id) DO NOTHING`으로 준비하고 같은 트랜잭션에서 해당 가이드 상태 **행**을 `SELECT … FOR UPDATE`로 읽는다. 동시 최초 쓰기도 잠금 뒤 읽은 값으로 계산한다. GET 결과를 그대로 덮어쓰지 않는다.
3. 서버의 고정 enum 분기로 대상 열에만 `max(저장값, 요청값)`을 적용한다. 명시 순위는 [전이표](../../../overload-pwa/docs/product/spotlight-guides.md#transitions)를 따른다. 다른 세 열은 보존한다. 안내 권한은 아래 규칙으로 같은 잠금 안에서 처리한다. 둘 다 변화가 없으면 UPDATE를 생략한다.
4. 결과를 커밋한 뒤 성공을 반환한다. 실패 시 둘 다 롤백한다. 탈퇴와 경합하면 FK와 계정 삭제 트랜잭션을 따르고 삭제된 사용자에게 행을 재생성하지 않는다. 트랜잭션 안에서 외부 호출·전송 대기·운동 잠금 획득을 하지 않는다.

예를 들어 A의 WORKOUT 건너뜀과 B의 완료가 어느 순서로 도착해도 완료다. A의 HOME과 B의 RECORDS는 둘 다 남는다. 같은 요청의 재전송은 저장 결과를 반복 변경하지 않는다. 버전 충돌 재입력, 별도 영수증·Outbox·운동 명령을 요구하지 않는다.

<a id="http"></a>

## 3. 구현된 HTTP 계약

[백엔드 REST 규칙](../engineering/backend.md#9-rest-api-설계-규칙), [인증](../api/authentication.md), [기존 계정 권한](../engineering/security-session.md#계정-등급과-기능-권한)을 적용한다. 같은 출처의 `SESSION` 쿠키, JSON, 성공·오류 모두 `Cache-Control: no-store`다. 사용자 선택 URL·쿼리·다른 계정 조회가 없다. 아래 UUID는 설명 전용 합성값이다.

일반 FREE·PLUS와 예약 내부 developer(`InternalTestAccount`)에 같은 정책을 적용한다. 공개 DEMO(`PublicDemoAccount`)는 두 메서드 모두 거절하고 비로그인은 인증 경계에서 거절한다. [AccountTiers](../../src/main/java/com/overload/overload_server/account/AccountTiers.java)의 예약 UUID 판정을 따르며 TEST만으로 허용·차단하지 않는다. 신규 계정 구분이나 클라이언트가 보낸 등급에 의존하지 않는다. PWA에서도 [제외 대상](../../../overload-pwa/docs/product/spotlight-guides.md#exposure)은 사전 조회·재전송을 포함한 호출을 하지 않는다.

**GET /api/v1/guide-states** · 요청 본문·query 없음. 현재 세션의 네 상태를 한 번에 반환한다. 200 예시다.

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

**PATCH /api/v1/guide-states** · 한 종류의 종료만 반영한다. `Content-Type: application/json`, 현행 CSRF 헤더 필수. 요청 예시다.

```json
{
  "expectedUserId": "00000000-0000-4000-8000-000000000008",
  "guide": "home",
  "state": "SKIPPED",
  "source": "AUTO"
}
```

네 필드 모두 필수다. `expectedUserId`는 세션 principal과의 일치 검사에만 쓰며 DB 소유자는 항상 principal에서 얻는다. 다른 탭의 로그인 교체로 A의 종료를 B에 기록하는 문제를 차단한다. `guide`는 `home | routine | workout | records`, `state`는 `SKIPPED | COMPLETED`, `source`는 `AUTO | MANUAL`이다. 수동 완료는 해당 키에 `COMPLETED`와 `MANUAL`을 보낸다. source는 본인 안내 분류에만 사용한다. 알 수 없는 값·추가 필드·누락·null·중복 키·query·대소문자 변형은 거부한다. URL이나 요청 값으로 SQL 식별자를 조립하지 않는다.

200 예시다. `states`는 처리한 시점의 권위 있는 전체 상태다. `showReplayHint`는 **이 응답**의 표시 권한이다. 같은 PATCH 재전송은 같은 저장 결과에 `false`를 반환한다. 최초 한 번의 응답 부가 정보가 달라져도 상태 효과는 멱등이다.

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

오류 본문 예시는 `{"code":"INVALID_REQUEST"}`다. `400 INVALID_REQUEST`, `401 AUTHENTICATION_REQUIRED`, `403 CSRF_INVALID` 또는 `ACCESS_DENIED`, `409 GUIDE_OWNER_MISMATCH`, 비지원 본문은 415, 일시 장애는 5xx로 구분한다. 더 낮은 상태 요청에도 우선순위를 적용한 결과를 200으로 반환한다. 프록시의 비JSON 오류도 실패로 처리한다. 계정·세션·토큰·요청 본문을 진단 로그에 남기지 않는다.

<a id="hint"></a>

## 4. 다시 보기 안내 권한

네 상태만으로는 ‘수동 완료 후 최초 자동 종료’와 ‘이미 자동 종료 후 수동 완료’를 구별할 수 없다. GET 후 클라이언트에서 모두 UNSEEN인지 계산하면 두 기기가 같은 안내를 표시할 수도 있다. 계정당 `replay_hint_claimed` 한 개를 별도로 관리한다.

- 서버가 처음 커밋하는 AUTO 종료에서만 false를 true로 바꾸고 그 응답에만 표시 권한을 준다. 완료·건너뜀과 상태 승격 유무에 관계없이 적용한다. MANUAL은 플래그를 바꾸지 않는다. 두 기기 시계가 다른 경우에도 서버 직렬화 순서를 따른다.
- 클라이언트는 **현재 종료 실행**과 응답을 묶는다. 복귀보다 응답이 빠르면 복귀가 끝난 뒤 표시한다. 응답이 늦으면 같은 복귀 화면에서 새 입력·이동·숨김·중요 안내가 없는 짧은 기회 안에서만 표시한다. 재전송·재실행에는 표시하지 않는다. 기존 정보를 교체하지 않으며 중요한 안내가 오면 양보한다. UI를 응답 대기로 잠그지 않는다.
- **정상 경로에서 계정당 1회, 예외 포함 실제 표시 최대 1회**로 확정했다. 다른 기기에 이미 권한이 배정됐으면 표시하지 않는다. 커밋 뒤 응답 유실·강제 종료·중요 오류나 복구 안내 충돌 시 0회도 허용한다. 오프라인 종료를 지연 재전송할 때 AUTO 출처는 유지하되, 이 요청이 처음 권한을 소진해도 클라이언트는 표시하지 않는다. 다른 화면에 뒤늦게 표시하지 않는다.
- 안내의 중복 방지가 우선이다. 표시 전용 ACK API·영수증 테이블·별도 큐·재배정은 도입하지 않는다. [공통 문구와 복귀 시점](../../../overload-pwa/docs/product/spotlight-guides.md#settings)을 따른다.

<a id="freshness"></a>

## 5. 조회 시점과 PC → 모바일

- 로그인·가입·동일 계정 재인증·새 문서의 세션 확인, 홈·탭 진입 준비, 전면 복귀·재접속·설정 목록 진입에서 상태를 갱신한다. 진행 운동 중에는 불필요한 조회를 미룬다. [모듈 사전 준비](../../../overload-pwa/docs/product/spotlight-guides.md#preload)와 병렬로 같은 로그인·진입의 읽기만 합친다. 이전 진입 결과로 현재 화면을 열지 않는다.
- **일반 웨이트 포함 신규 시작 후보만** 클릭 후 새 GET으로 확인한다. 일반 혼합 운동은 포함하고 유산소 전용·디로딩은 자동 실행을 유예한다. 이어가기·복구는 기존 흐름이 우선이다. 유예·제외 경로는 WORKOUT 상태를 바꾸지 않는다. 기확인 COMPLETED·SKIPPED, 같은 사용자와 WORKOUT의 미확인 종료 또는 같은 실행의 장애 억제가 있으면 직전 조회·추가 대기 없이 기존 시작으로 간다.
- 열린 모바일 홈의 오래된 UNSEEN과 클릭 전부터 진행 중인 GET을 자동 노출 근거로 쓰지 않는다. 클릭 이후의 유효한 최신 UNSEEN과 모듈이 모두 준비돼야 한다. **최대 250ms의 잠정 판단 상한**을 적용하고 결론이 나면 즉시 진행한다. 예시 표시 전 실패·시간 초과 시 여전히 유효한 클릭만 기존 시작 절차에 한 번 인계한다. 무효화·중복·늦은 응답은 [START 경계](../../../overload-pwa/docs/product/spotlight-guides.md#start)를 따른다. 표시 후 장애는 자동 시작하지 않는다. [G16](../../../overload-pwa/docs/product/spotlight-guides.md#g16)에서 실측하기 전까지 최종 성능 규격으로 간주하지 않는다.
- PC의 완료 커밋 뒤 모바일에서 조회하면 완료가 반환되며, 조회 실패 시에도 안내는 생략된다. PC가 아직 전송하지 않았거나 모바일 조회 이후에 커밋하면 동시 노출 가능성이 있다. 연결 복구 후 종료 재전송과 다음 최신 조회부터 수렴한다. 자동 실행 자체에 서버 잠금·예약을 두지 않는다.

<a id="client"></a>

## 6. 계정 경계와 가벼운 복구

**PWA 연동 설계.** `src/features/auth/api.ts`의 `noticeList`·`markNoticeRead`처럼 전용 GET/PATCH 메서드와 응답 검증기를 둔다. `credentials`·CSRF·`no-store`·취소·`withAppWrite` 업데이트 보호를 공유한다. `workoutRequest` 허용 목록, 운동 설정 버전, 세션 부트스트랩의 필수 대기 묶음에는 추가하지 않는다. [Worker](../../../overload-pwa/src/pwa/worker.js)에 API·사용자 데이터를 캐시하지 않는다.

| 자료 | 키와 수명 | 규칙 |
|---|---|---|
| 서버 확인 메모리 | `userId + 현재 로그인 실행 번호`, 내부 네 키 | 초기값 UNKNOWN은 조회 상태로만 사용한다. 현재 사용자·응답 소유자·요청 세대가 맞을 때만 수용한다. 동일 로그인에서 늦게 도착한 값은 각 상태의 최대치로 병합한다 |
| 실행 중 체험 | 동일 범위 + 화면 진입 번호·현재 운동 세대·실행 번호 | 종료·이탈 시 폐기한다. 운동 세대는 복귀 검증에만 쓴다 |
| 장애로 인한 자동 재실행 억제 | 앱 실행 + 현재 로그인 실행 + 사용자별 가이드 집합 | [R01-01](../../../overload-pwa/docs/product/spotlight-guides.md#failure)의 복구 불가능한 장애만 메모리에 기록한다. 서버·기기 영속 저장·재전송 없음. 수동 재시도 허용 |
| 미확인 종료 | 동일 origin의 `localStorage`에 `overload.guide-pending.v1:<userId>:<guide>:<source>:<state>`, 값 `1` | 최대 4×2×2개의 고정 표식. 토큰·계정 상세·단계·예시·시각·운동 요청 없음. 로그인 실행과 운동 세대는 키에 넣지 않는다 |

1. 명시적 종료에서 즉시 메모리 억제 → 해당 표식 기록 시도 → 복귀와 별개로 PATCH한다. ACK 전에 앱이 닫혀도 표식이 남으면 같은 계정 재인증 뒤 재전송한다. 표식은 자동 노출만 억제하며 서버 완료나 권한의 증거로 쓰지 않는다.
2. 하나의 JSON을 탭들이 읽고 덮어쓰면 완료가 건너뜀으로 유실될 수 있다. 독립 표식은 같은 결과만 같은 키를 사용한다. 다른 탭은 storage 이벤트와 실행 직전 재확인으로 반영한다. 탭 간 제거 이벤트로 메모리의 확정값을 내리지 않는다. 보호된 원본과 동일한 큐·DB·편집 잠금·로그아웃 검사에 참여하지 않는다.
3. 소유자와 네 상태, 표시 권한 타입과 요청 이상인 결과를 검증한 200에서 해당 요청의 표식만 지운다. 낮은 ACK로 높은 표식이나 다른 source를 지우지 않는다. AUTO는 GET으로 안내 권한 처리를 알 수 없으므로 불확실하면 같은 PATCH로 확인한다. 표시 권한이 있는 응답도 오래된 실행에서 표시하지 않는다.
4. 재인증·재접속·전면 복귀 시 같은 계정의 표식만 모아 한 번에 하나씩 보낸다. 중복 실행을 합치고 일시 실패는 지연을 늘려 짧게 제한 재시도한다(예시 2초·10초 뒤 각 1회, 이후 다음 복귀까지 중단). `Retry-After`가 있으면 존중한다. 실제 운동·복구·업데이트·로그아웃 중 새 재전송은 미룬다. 저장 완료를 기다리게 하지 않는다.
5. 로그아웃·계정 교체·만료 시 요청/예약을 취소하고 메모리·가이드·표시 권한·임시 이력·구독을 해제한다. 이미 도착한 응답도 로그인 실행이 다르면 버린다. 현행 공통 전송부가 401에서 CSRF를 비우므로, 취소된 이전 로그인 응답이 새 로그인 토큰까지 무효화하지 않는지 확인한다. 미확인 표식은 원래 UUID로만 재개한다. 운동 데이터 초기화나 세대 변경 때는 체험과 이전 화면만 무효화하고 계정 결과와 표식은 보존한다. 루틴·일정·운동 기록 삭제도 영향을 주지 않는다.
6. [탈퇴](../api/account-withdrawal.md) 확정 시 DB는 사용자 삭제와 함께 연쇄 삭제하고 PWA는 `account-workout-cleanup.ts`의 계정 정리에 해당 UUID 표식 제거를 연결한다. 탈퇴 미확정·단순 401로 삭제하지 않는다. 다른 기기 로컬 값의 원격 삭제는 보장하지 않는다. 탈퇴한 UUID는 재인증할 수 없으며 새 가입 UUID로 승계하지 않는다. 브라우저 데이터 삭제·재설치·기기 교체 뒤 **서버에 저장된 결과**는 로그인 GET으로 복원한다.

## 7. 오류·예외 처리표

| 조건 | 동작과 복구 |
|---|---|
| 첫 로그인 GET 실패·지연·시간 초과, 응답 누락/형식 오류 | UNKNOWN 유지. 자동 실행 생략, 제품 그대로 사용. 늦은 응답은 다음 기회용. 정상 인증과 체험 모듈이 있으면 설정에서 수동 실행 가능 |
| 오프라인 재진입·캐시 불일치 | 자동 실행 금지. 실제 운동 자동 복원·편집권이 먼저다. 인증 미확인 상태에서 계정별 수동 화면이나 전송을 열지 않는다 |
| 종료 저장 실패·응답 유실·5xx·429 | 즉시 재노출 억제. 지연 재전송과 GET으로 수렴. 운동 시작·수행·종료·기록 저장과 로그아웃은 대기하지 않음 |
| 앱 강제 종료·저장소 차단/용량 부족 | 종료 전은 상태 불변. 종료 후 메모리만 남으면 현재 실행의 재클릭은 보호한다. 서버·로컬 모두 실패한 뒤 종료하거나 미전송 기기 저장소를 삭제하면 다음 방문 재노출 가능 |
| 여러 기기·탭의 중복/역순·낮은 상태 | 서버 잠금·최대치, 클라이언트 단조 병합. 더 낮은 응답으로 되돌리지 않는다 |
| 401·인증 만료·409 소유자 불일치 | 실행 중단, 세션 재확인과 기존 계정 전환 정책 적용. 다른 사용자로 재전송 금지 |
| 403 CSRF_INVALID | 세션·소유자 유효성 재확인 후 기존 공지 읽음 방식으로 토큰 갱신과 같은 멱등 종료를 최대 한 번 재시도. 실패 시 중지 |
| 403 ACCESS_DENIED·400·415 | 자동 재시도 중지. 확정 거부는 해당 재전송 표식을 제거하고 현재 실행의 재노출 억제만 남긴다. 자격/계약 확인 전 반복하지 않는다. 기능·운동 오류로 표시하지 않음 |
| Worker 교체·업데이트 보호·오프라인 운동 전송과 경합 | 기존 쓰기 보호 거부를 우회하지 않는다. 가이드 표식만 남기고 실제 운동 전송을 먼저 처리 |
| 모듈 지연·일시적인 측정 지연 | [사전 준비와 재측정](../../../overload-pwa/docs/product/spotlight-guides.md#open)을 따른다. 지연만으로 영속 전이·장애 억제 없음 |
| 예시 실행 장애·실제 보호 변경 | 복구 불가능한 실행 장애는 해당 종류의 자동 재실행만 일시 억제한다. 계정·운동 보호 변경은 실행을 취소하고 실제 복구를 우선한다. 두 경우 모두 상태 PATCH·안내 없음 |

## 8. 후속 변경 경계

[서버 구현](../../src/main/java/com/overload/overload_server/guide/)은 현재 계정 상태와 최초 안내 배정만 처리한다. 격리 PostgreSQL에서 [V87→V88](../../src/test/java/com/overload/overload_server/database/PostgresMigrationTests.java)과 [실제 HTTP·동시성](../../src/test/java/com/overload/overload_server/guide/GuideStateIntegrationTests.java)을 검증한다. 실제 DB 전환과 PWA 배포는 별개다.

[통합 시나리오 G01~G17](../../../overload-pwa/docs/product/spotlight-guides.md#scenarios)의 자동 검사와 소유자 PWA 승인은 별도로 기록했다. 일부 기기·장애 조합에는 개별 확인이 남아 있다. G16의 250ms는 서버 API 합격선으로 사용하지 않는다. 기존 클라이언트의 API와 저장 형식은 유지되며 이 서버 추가만으로 필수 업데이트나 로컬 초기화가 필요하지 않다.
