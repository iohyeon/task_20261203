# 멤버 및 그룹 조회 서비스

Kotlin과 Spring Boot로 만든 멤버·그룹 조회 서비스입니다. 멤버 서비스가 자기 PostgreSQL에서 기본 정보를 읽고, 내부 그룹 서비스에서 받은 그룹명과 권한을 붙여 응답합니다. 두 서비스는 각자의 컨테이너와 DB를 사용하며 HTTP로만 통신합니다. 호스트에는 멤버 서비스의 포트만 엽니다.

## 실행

### 준비 사항

- Docker Engine과 Docker Compose v2가 실행 중이어야 합니다. 최초 실행에는 이미지와 빌드 의존성을 내려받을 네트워크 접속이 필요합니다.
- 컨테이너 안에서 Gradle Wrapper로 빌드하므로 호스트에 JDK나 DB를 설치할 필요가 없습니다.
- 호스트에서 테스트까지 실행하려면 Docker가 필요하고, JDK는 Gradle 도구 체인이 Temurin 25를 내려받습니다. 검증한 환경은 [검증 기록](docs/VERIFICATION.md)에 있습니다.

버전은 JDK 25, Kotlin 2.3.21, Spring Boot 4.1.3, Gradle Wrapper 9.3.0, PostgreSQL 17.12로 고정했습니다.

### 서비스 시작

```bash
docker compose up --build --wait
```

Compose가 DB 두 개와 앱 두 개를 띄웁니다. 각 앱은 자기 DB에 Flyway 마이그레이션과 데모 데이터를 적용합니다. 기본 포트 8080을 쓰는 다른 프로그램이 있다면 멤버 포트만 바꿉니다.

```bash
MEMBER_PORT=18080 docker compose up --build --wait
```

### 종료

`docker compose down`을 실행하면 컨테이너를 내리고 DB 볼륨은 유지합니다. 데모 데이터를 포함해 볼륨도 지우려면 `docker compose down -v`를 실행합니다.

## 결과 확인

### 정상 요청

로그인 없이 데모 멤버 ID로 조회합니다. `m001`은 Design 그룹의 Editor, `m003`은 Review 그룹의 Admin입니다.

```bash
curl --fail 'http://127.0.0.1:8080/api/members?page=0&size=2&sort=asc'
curl --fail 'http://127.0.0.1:8080/api/member?id=m001'
docker compose exec -T member-service curl --fail 'http://group-service:8080/api/groups/summary?memberIds=m001&memberIds=m003'
docker compose exec -T member-service curl --fail 'http://group-service:8080/api/group?memberId=m001'
python3 scripts/smoke.py
```

`scripts/smoke.py`는 네 API의 정상 응답과 400, 404 계약을 한 번에 확인합니다. 포트를 바꿨다면 `python3 scripts/smoke.py --member http://127.0.0.1:18080`처럼 전달합니다. 요청 예시 모음은 [requests.http](requests.http)에 있습니다.

| API | 동작 |
|---|---|
| `GET /api/members?page=0&size=20&sort=asc` | 이름 정렬과 0부터 시작하는 페이지. `size`는 1에서 50, `sort`는 `asc` 또는 `desc`만 받습니다. 같은 이름은 ID로 순서를 정합니다. DB에서 한 페이지를 정한 뒤 그 ID들만 그룹 서비스에 한 번 보냅니다. |
| `GET /api/member?id=m001` | 멤버 기본 정보와 그룹 상세를 조합합니다. `registeredDate`는 멤버 등록 시각, `group.registeredDate`는 그룹 가입 시각이며 서로 다른 사건입니다. |
| `GET /api/groups/summary?memberIds=m001&memberIds=m003` | 내부 API. `totalMemberCount`는 그룹 전체 인원이고 `members`에는 요청한 ID의 소속만 담습니다. |
| `GET /api/group?memberId=m001` | 내부 API. 그룹과 해당 멤버의 권한, 그룹 가입 시각을 반환합니다. |

성공 응답의 시각은 UTC `yyyy-MM-dd HH:mm`입니다. 공개 명세는 `http://127.0.0.1:8080/openapi.json`, 그룹 명세는 Compose 안의 `http://group-service:8080/openapi.json`에서 확인할 수 있습니다. 오류 코드는 [응답 규칙](docs/DESIGN.md#오류-모델)에 정리했습니다.

### 장애와 복구

```bash
docker compose stop group-service
python3 scripts/smoke.py --group-down
docker compose up --wait group-service
python3 scripts/smoke.py
```

그룹이 필요한 요청은 503 또는 504로 실패합니다. 없는 멤버는 404, 빈 페이지는 200을 유지하고 멤버 readiness는 그룹 상태에 묶이지 않습니다. 그룹 DB만 멈춘 경우와 재기동 뒤 데이터 보존 결과도 [검증 기록](docs/VERIFICATION.md)에서 확인할 수 있습니다.

### 빌드와 테스트

```bash
./gradlew clean build --no-daemon
```

통합 테스트는 Docker와 실행 환경과 같은 PostgreSQL 이미지를 사용합니다. H2에서 통과하는지 대신 실제 Flyway 제약, 페이징, 그룹 HTTP 호출 횟수와 장애 분류를 확인합니다.

| 설정 | 기본값 | 의미 |
|---|---|---|
| `MEMBER_PORT` | `8080` | 호스트 루프백에 게시하는 멤버 포트 |
| `GROUP_BASE_URL` | `http://group-service:8080` | 멤버가 호출하는 그룹 서비스 주소 |
| `SPRING_DATASOURCE_URL` 등 | compose.yaml 참조 | 각 서비스의 자기 DB 접속. 값은 로컬 데모용 가상 값입니다. |
| `SPRING_FLYWAY_LOCATIONS` | `classpath:db/migration,classpath:db/demo` (Compose) | 데모 시드는 Compose에서만 추가합니다. |

## 핵심 설계 결정

### 조회 모델과 서비스 계약

멤버 DB에서 한 페이지를 정한 뒤 그 ID만 그룹에 한 번 보냅니다. 그룹 응답을 기다리는 동안 멤버 DB 커넥션을 잡지 않습니다. 쓰기 API는 과제 범위 밖이라 조회 모델만 구현했고, 서비스 사이에는 공유 모듈 대신 OpenAPI와 HTTP를 사용합니다. 향후 읽기 사본으로 바꿀 때의 최신성 문제와 현재 계약 테스트의 범위는 [설계 문서](docs/DESIGN.md)에 적었습니다.

### 측정한 것과 보류한 것

커서와 사전 집계는 깊은 페이지나 그룹 집계가 병목으로 재현될 때 검토합니다. 가상 스레드와 재시도·동시 호출 제한도 DB 풀과 그룹 HTTP 대기를 나눠 확인한 뒤 결정합니다. [성능 개선 계획](docs/PERFORMANCE_ROADMAP.md)과 [관측과 확장 판단](docs/DESIGN.md#api-계약과-관측)을 참고하세요.

[ERD](docs/ERD.md)에서 저장소별 제약과 인덱스를, [부하 검증](docs/LOAD_TEST.md)에서 측정 결과와 첫 실패 기록을 확인할 수 있습니다.

## AI 사용과 기록

- Codex는 [설계와 구현본 재현](ai-logs/design-and-verification.jsonl), [별도 코드·증거 검토](ai-logs/independent-review.jsonl)에 사용했습니다. 내장 기록 기능이 도구 호출과 결과를 JSONL로 자동 저장합니다. 설계 재현 세션에는 GitHub에서 복제한 구현본의 빌드와 Compose 장애·복구 결과도 들어 있습니다.
- Claude Code는 구현에 사용했습니다. 도구가 세션을 JSONL로 자동 저장하고, [훅 설정](.claude/settings.json)의 `Stop`과 `SessionEnd`는 프로젝트 안에서 연 세션의 원본을 로컬에 복제합니다. 프로젝트 밖에서 진행한 이 세션은 [보관 스크립트](scripts/ai_logs.py)의 `snapshot`으로 복제했습니다. [구현 세션](ai-logs/claude-code-impl-99d694f2.jsonl)과 [별도 도구 출력](ai-logs/claude-code-impl-99d694f2-sidecar/tool-results)을 포함합니다.

자동 저장 원본은 로컬에 별도로 보관했습니다. 민감한 식별 정보와 과제와 무관하게 자동 첨부된 개인·업무 문맥은 `***`로 가렸습니다. 세션을 가져올 때 완료되지 않은 파일 끝을 빼고 전체 이벤트를 복제했고, 마스킹 외에 이벤트를 고르거나 순서를 바꾸지 않았습니다. [AI 사용 기록](AI_USAGE.md)에 제 판단과 에이전트가 수행한 일을 구분했습니다.
