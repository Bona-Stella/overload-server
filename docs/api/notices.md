# 공지사항과 계정별 읽음

| 요청 | 응답과 권한 |
| --- | --- |
| `GET /api/v1/notices` | 인증 계정의 `{userId, items}`를 게시 시각 내림차순으로 반환한다. 읽음은 현재 revision과 일치할 때만 참이다. |
| `GET /api/v1/notices/{id}` | 보이는 공지의 `{userId, notice, body}`를 반환한다. 부재·초안·게시 전은 404다. 조회 자체는 읽음 기록을 쓰지 않는다. |
| `PUT /api/v1/notices/{id}/read` | 상세 렌더링 뒤에만 `{expectedUserId, revision}`을 CSRF와 함께 보낸다. 첫 기록과 동일 revision 재요청은 204다. 계정 또는 revision 불일치는 409, 볼 수 없는 공지는 404, DEMO 쓰기는 403이다. |

항목에는 ID, 제목, 유형, 중요도, 게시·수정 시각, 시행일, 관련 문서 버전, revision과 읽음 상태가 들어간다. 응답은 `no-store`다. 계정별 읽음 쓰기에 공지 행 잠금과 계정·공지 복합 키를 사용한다. 같은 revision 재시도는 기존 열람 시각을 유지한다. 더 높은 revision을 처음 확인할 때 읽은 revision과 시각이 함께 갱신된다. 운동 데이터 세대와 약관 동의 기록은 독립적이며 탈퇴 시 계정의 읽음 행은 FK로 삭제된다.

`type`은 공지 분류이고 `importance`는 `NORMAL` 또는 `IMPORTANT`다. DB의 기본값은 `NORMAL`이고 응답에는 항상 중요도가 들어간다. PWA는 중요도가 없는 응답을 계약 오류로 처리한다. 빨간 알림은 `importance=IMPORTANT`이고 `read=false`인 항목이 남아 있을 때 표시한다. 목록의 중요도 태그는 읽음 상태와 독립적이다.

일반 노출은 PostgreSQL 시각이 게시 예정 시각에 도달한 게시 공지에 적용한다. `OVERLOAD_NOTICES_PREVIEW=true`는 루프백의 `local` 또는 `common-review` 환경에만 적용하며 production/prod 활성 시 무시한다. 검수에서도 초안은 노출되지 않는다. 공지 작성·수정·게시·중단은 [관리자 API](admin.md)에서 승인된 관리자 세션으로 수행한다.

공지 운영 도구의 스키마 확인 기준은 V91다. 공지 읽음과 [가이드 상태](guide-states.md)는 독립적인 계정 데이터로, 공지 revision을 변경해도 가이드 종료 상태를 초기화하지 않는다.

## 운영 명령

다음 명령은 운영자가 명시한 Docker PostgreSQL 컨테이너 및 데이터베이스에 접속한다. 노출 대상과 DB 이름을 확인하고 현재 관리 명령은 V91에서 사용한다. 입력 파일은 UTF-8 JSON이다. 게시·수정은 앱 변경이나 재배포 없이 적용된다.

```text
node scripts/notices.mjs list CONTAINER DATABASE
node scripts/notices.mjs create CONTAINER DATABASE DRAFT.json
node scripts/notices.mjs edit CONTAINER DATABASE EDIT.json
node scripts/notices.mjs publish CONTAINER DATABASE PUBLISH.json
node scripts/notices.mjs seed CONTAINER DATABASE scripts/notice-data/APPROVED-INITIAL-NOTICES.json
```

- `create`는 `key, title, body, type`이 필요하다. 선택값은 `importance`(NORMAL 또는 IMPORTANT), `effectiveOn`(YYYY-MM-DD), `termsVersion, privacyVersion`이다. 유형은 GENERAL, UPDATE, POLICY, GUIDE를 사용한다.
- `edit`에는 `key, expectedUpdatedAt, revisionChange`와 수정할 필드를 지정한다. `expectedUpdatedAt`은 목록의 `updatedAt` 값을 그대로 사용한다. 오탈자는 KEEP, 의미가 바뀌는 수정은 INCREASE를 사용한다.
- `publish`는 초안의 `key, expectedUpdatedAt, publishedAt`을 받는다. 게시 시각은 시간대가 포함된 ISO 8601 형식으로 명시한다.
- [승인 초기 등록 파일](../../scripts/notice-data/APPROVED-INITIAL-NOTICES.json)은 공지 4종의 전체 본문과 게시 시각을 담고 있다. 키는 `public-testbed`, `public-v1`, `legal-v1`, `about-and-guide`다. 초기 게시 시각은 2027-01-02 00:00 KST이며 그 전에는 회원에게 보이지 않는다. 정책 공지에 두 문서 버전 `1.0`을 명시했다. 기존 키는 그대로 두므로 재실행이 중복 등록이나 본문 덮어쓰기를 일으키지 않는다.
