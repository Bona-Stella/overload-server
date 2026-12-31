# 공개 앱 버전 정책

`GET /api/v1/app-version`은 로그인과 무관하게 조회할 수 있다. 캐시에는 저장하지 않는다. 응답은 `latestVersion`, `minimumSupportedVersion`, `updateRequired`를 제공한다. `X-App-Version`에 유효한 실행 버전이 있으면 최소 지원 버전보다 낮을 때 `updateRequired`가 참이다. 헤더가 없거나 유효하지 않으면 기준 버전만 제공하며 강제 상태를 추정하지 않는다.

Spring 실행 환경의 `OVERLOAD_APP_LATEST_VERSION`과 `OVERLOAD_APP_MINIMUM_SUPPORTED_VERSION`으로 관리한다. 둘의 기본값은 `0.1.0`이다. 시작 시 `MAJOR.MINOR.PATCH` 형식과 최소 지원 버전 범위를 검사한다. 변경한 설정은 재시작할 때 적용한다. 클라이언트의 버전 헤더는 기능 호환성을 알리는 정보이며 인증이나 쓰기 권한을 부여하지 않는다.

최신 버전을 올리기 전에 같은 버전의 문서와 정적 파일, 서비스 워커, `release.json`를 준비한다. 공통 검수 실행기는 준비된 산출물의 버전을 Spring 최신 버전으로 전달한다. 최소 지원 기준은 독립적으로 관리한다. 운영 배포에서는 [버전 대조 검사](../../deploy/production/CI-HANDOFF.md#version-check)가 통과한 뒤 컨테이너를 교체한다. [PWA 업데이트 배포 절차](../../../overload-pwa/docs/engineering/pwa-updates.md)

구버전이 현재 서버 또는 데이터 형식을 안전하게 처리할 수 없는 배포에 한해 최소 지원 변경을 검토한다. 실제 구버전의 전환을 검증한 후 기준을 공개한다. 로컬 초기화는 대상별로 별도 승인하며 버전 응답에 데이터 삭제 의미를 부여하지 않는다.
