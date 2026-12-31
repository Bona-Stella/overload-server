# 통합 테스트용 운동 표본

서버 통합 테스트가 읽는 운동 30종 표본입니다. 실제 카탈로그 원본은 [표준 운동 카탈로그](../../engineering/standard-exercise-handoff.md)의 6판을 사용합니다.

- `catalog.json`: 표준 운동, 별칭, 근육, 제조사 참조. `CatalogIntegrationTests`와 `ApprovedCatalogNormalizationIntegrationTests`가 읽습니다.
- `catalog-plan.sql`: 표본을 넣는 SQL. `CatalogIntegrationTests`가 실행합니다.
- `*.local.json`: 개인 기록이 담긴 로컬 파일입니다. Git에서 제외하며 저장소에 올리지 않습니다.
