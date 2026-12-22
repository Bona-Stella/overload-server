# Google 연결과 해제 · WORK 02-F

## API·오류 계약

[인증 API](../api/authentication.md)를 따른다. 미연결이면 연결 1개, 연결됐으면 해제 1개만 노출한다. Google 이메일은 로그인 주소와 달라도 된다. 표시용 Google 이메일을 따로 저장하지 않는다.

## 원본 계정·이메일 증명·OIDC

CSRF 헤더가 있는 같은 출처의 빈 POST /oauth2/link/google로 시작한다. 서버가 생성하고 세션에 보관한 state·nonce·PKCE 인가 요청의 URL을 no-store JSON으로 반환한다. 앱은 Google HTTPS 인가 엔드포인트를 확인한 뒤 최상위 탐색한다. 기존 /login/oauth2/code/google-link 및 AUTH_LINK_FRONTEND_RETURN_URI의 고정된 복귀 주소를 유지한다. 운영 CSP의 form-action 'self' 허용 범위를 넓히지 않는다. [CSP 동작](https://developer.mozilla.org/en-US/docs/Web/HTTP/Reference/Headers/Content-Security-Policy/form-action)

기존 세션, 소유자, 로그인 이메일의 최근 증명, Google 변경 버전을 확인한다. 타인 소유 신원의 이전과 두 번째 연결은 거절한다. 연결의 최종 판단은 서버 신원 목록과 콜백 검증을 사용한다. 가입 중 기존 이메일과의 충돌은 [별도 익명 시도](google-oidc.md)에서 확인한다.

## 해제와 경합

자기 Google의 identityId만 지정한다. 최근 10분 이메일 증명, 세션, 다른 로그인 수단의 가용성을 확인한다. 로그인 세대를 올리고 해당 Google 행을 제거하며 변경 버전을 올리고 미완료 요청을 무효화한다. 다른 기기의 로그인과 EMAIL·운동 데이터는 유지한다. 변경은 해제 후 새 연결로 처리한다. 외부 Google과의 실로그인은 별도 검수다.
