# 검증 방법과 결과

이 문서는 실제로 실행한 명령과 그 결과만 적습니다. 실행하지 않은 항목은 그렇게 표시합니다. 두 서비스와 실행 설정을 대상으로 했으며, 이후 문서와 제출 이력 정리는 실행 코드를 바꾸지 않았습니다.

## 환경

| 항목 | 값 |
|---|---|
| 호스트 | macOS 15.8.3, Intel Core i7-8850H 6코어 12스레드, 16GB. Docker Desktop (Engine 28.3.2, Compose v2.38.2) VM에 12 CPU, 8GB |
| 호스트 Gradle 실행 JVM | Microsoft OpenJDK 21.0.8 (Gradle 자체 실행용). 컴파일과 테스트는 Gradle 도구 체인이 내려받은 Temurin 25.0.5.1+2 |
| 컨테이너 | 빌드 `eclipse-temurin:25-jdk-noble` (`sha256:e1a6ad3d…3892f`), 실행 `eclipse-temurin:25-jre-noble` (`sha256:22979b66…8fdd`), DB `postgres:17.12-bookworm` (`sha256:1eff563f…50d7`), 모두 linux/amd64 |
| 고정 버전 | Gradle Wrapper 9.3.0 (SHA-256 `0d585f69…e0e0`), Kotlin 2.3.21, Spring Boot 4.1.3 (Spring Framework 7.0.11, Jackson 3.1.8, Flyway 12.4.0, HikariCP 7.0.2, PostgreSQL JDBC 42.7.14, Testcontainers 2.0.5) |
| 부하 도구 | k6 v1.6.1 (darwin/amd64, 호스트에서 실행) |

`./gradlew --version`은 Gradle 9.3.0을, 빌드된 클래스 파일의 major version은 69(Java 25)를, bootJar 매니페스트는 `Build-Jdk-Spec: 25`, `Spring-Boot-Version: 4.1.3`을 보여 줍니다.

## 빌드와 테스트

| 검증 | 명령 | 결과 |
|---|---|---|
| 깨끗한 복제본 빌드 | `git clone` 뒤 `./gradlew clean build --no-daemon` | 아래 "최종 재현" 절. 1분 23초, 테스트 48개 통과, JAR 두 개 생성 |
| 두 산출물 | `member-service/build/libs/member-service.jar`, `group-service/build/libs/group-service.jar` | 각 약 31MB. 멤버 JAR에 `groupservice/` 클래스 0개, 그룹 JAR에 `memberservice/` 클래스 0개 |
| 그룹 테스트 | `./gradlew :group-service:test` | 17개. 컨트롤러 없는 상태에서 9개 실패(`docs/evidence/group-api-red.xml`), 구현 뒤 17개 통과(`group-api-green.xml`) |
| 멤버 테스트 | `./gradlew :member-service:test` | 31개. 유스케이스와 어댑터가 TODO인 상태에서 30개 실패(`member-api-red.xml`), 구현 뒤 전부 통과(`member-api-green.xml`, `group-http-client-green.xml`) |
| 전체 (구현 완료 시점) | `./gradlew test` | 48개 통과 (워밍업 추가 뒤 재실행) |
| 전체 (그룹 HTTP 관측 추가 뒤) | `./gradlew clean build --offline --no-daemon` | 49개 통과 (아래 "그룹 HTTP 관측 변경 검증") |
| **전체 (현재, 결함 수정 뒤)** | `./gradlew clean build --no-daemon` | **55개 통과** (아래 "README 검증 뒤 결함 재현과 수정"). 위 두 줄은 각 시점의 기록으로 보존합니다 |

통합 테스트는 클래스마다 `postgres:17.12-bookworm` Testcontainers를 `--encoding=UTF8 --locale=C`로 띄우고 실제 Flyway 마이그레이션을 적용합니다.

### 테스트가 실제로 잡는 제약

| 바꾸면 실패하는 테스트 | 바꾼 내용 |
|---|---|
| `MemberQueriesTest`: 그룹 호출 1회와 전달 ID, 빈 페이지 무호출 | 페이지를 그룹 호출 뒤로 옮기거나 멤버별로 호출하면 `summaryCalls`가 달라져 실패 |
| `GroupApiTest`: `g001`에 3명이 있을 때 `m001`만 요청하면 `totalMemberCount` 3 | 요청 인원만 세면 1이 되어 실패 |
| `MemberQueriesTest`, `MemberApiTest`: 소속 누락 | 미소속을 `null`이나 일부 성공으로 처리하면 502 기대가 실패 |
| `MemberPagingTest`: `m02, m04, m10`의 동명이인 순서와 `size=1` 경계 | ID 비교를 빼거나 JVM에서 다시 자르면 실패 |
| `GroupHttpClientTest`: 헤더 지연과 본문 지연 504, 끊긴 본문 503 | 분류 기준을 바꾸면 각각 실패. 본문 지연은 처음 503으로 잘못 분류돼 실제로 실패했던 케이스입니다 |
| `MemberApiTest`: 그룹 호출 중 HikariCP 활성 연결 0 | 조회를 트랜잭션으로 묶으면 실패 |
| `GroupSchemaTest`: SQLSTATE 23505, 23503, 23514 | 제약을 빼면 실패 |

## Compose 기동

깨끗한 복제본에서 `docker compose up --build --wait`를 실행했습니다 (`docs/evidence/compose-up-first.txt`).

| 항목 | 결과 |
|---|---|
| 최초 빌드와 기동 | 4분 6초 (이미지 내려받기와 컨테이너 안 Gradle 의존성 다운로드 포함). 워밍업 커밋 뒤 재빌드 4분 42초 |
| 준비 상태 | `member-db`, `group-db`, `group-service`, `member-service` 네 컨테이너 healthy |
| Flyway 기록 | 두 DB 각각 `1 schema`와 반복 가능 `demo`가 success |
| 호스트 포트 | `member-service`만 `127.0.0.1:8080->8080`. `group-service`는 `8080/tcp`만 노출(게시 없음), 두 DB는 포트 없음 |
| 네트워크 | `api`(internal=false), `member-storage`, `group-storage`(internal=true). 멤버 컨테이너에서 `group-db`는 DNS 조회가 되지 않고 `member-db`만 풀립니다 |
| 볼륨 | `member-group-query_member-data`, `member-group-query_group-data` |

### 첫 요청 지연과 워밍업

최초 기동 직후 첫 `scripts/smoke.py`에서 `/api/members?page=0&size=2&sort=asc`가 504 `GROUP_TIMEOUT`으로 실패했습니다 (`docs/evidence/compose-first-smoke-504.txt`). 두 JVM을 재시작해 재측정한 첫 요청 지연은 아래와 같습니다. 이후 요청은 8ms에서 40ms입니다.

| 조건 | 첫 그룹 요약(내부 직접 호출) | 첫 멤버 목록 | 첫 멤버 상세 |
|---|---|---|---|
| 워밍업 없음, 재시작 1회차 | 410ms | 441ms | 81ms |
| 워밍업 없음, 재시작 2회차 (그룹 선호출 없음) | 측정 안 함 | 614ms | 측정 안 함 |
| 워밍업 없음, 재시작 3, 4회차 | 측정 안 함 | 516ms, 561ms | 130ms, 93ms |
| 워밍업 있음, 빌드 직후 | 측정 안 함 | 206ms | 220ms |
| 워밍업 있음, 재시작 1~3회차 | 측정 안 함 | 97ms, 130ms, 88ms | 110ms, 88ms, 175ms |

각 서비스가 기동 직후 존재하지 않는 ID로 자기 엔드포인트를 루프백 호출하는 `StartupWarmUp`을 추가했고 응답 제한 기본값은 바꾸지 않았습니다. 이 수치는 이 호스트의 Docker Desktop VM에서 측정한 값이며 다른 장비의 보장이 아닙니다. 워밍업 뒤 `scripts/smoke.py`는 첫 실행부터 통과합니다.

## 네 API 실제 응답

`scripts/smoke.py`가 아래를 확인하고 "All four API contracts verified"로 끝났습니다.

| 요청 | 결과 |
|---|---|
| `GET /api/members?page=0&size=2&sort=asc` | 200, `m001 Alex Design Editor`, `m002 Alex Design Viewer` |
| `GET /api/members?page=0&size=2&sort=desc` | 200, `m005`, `m004` |
| `GET /api/members?page=10&size=2` | 200, `{"members":[]}`, 그룹 호출 없음 |
| `GET /api/member?id=m001` | 200, `멤버 등록 시각`, `그룹 가입 시각` |
| `GET /api/member?id=unknown` | 404 `MEMBER_NOT_FOUND` |
| `GET /api/members?sort=email`, `?page=0&size=2&page=1` | 400 `INVALID_REQUEST` |
| 내부 `GET /api/groups/summary?memberIds=m001&memberIds=m003` | 200, `g001 totalMemberCount 3 members [m001]`, `g002 totalMemberCount 1 members [m003]` |
| 내부 `GET /api/group?memberId=m001` | 200, `Design Premium Editor와 그룹 가입 시각` |
| 내부 `GET /api/group?memberId=unknown` | 404 `GROUP_MEMBERSHIP_NOT_FOUND` |
| `/openapi.json` | 멤버 200(경로 `/api/members`, `/api/member`), 그룹 200(경로 `/api/groups/summary`, `/api/group`) |

내부 API는 `docker compose exec -T member-service curl http://group-service:8080/...`로 멤버 컨테이너 안에서 호출했습니다.

## 장애 재현

### A. 그룹 서비스만 중지

`docker compose stop group-service` 뒤 `python3 scripts/smoke.py --group-down`이 통과했습니다.

| 요청 | 결과 |
|---|---|
| `GET /api/member?id=m001` | 503 `GROUP_UNAVAILABLE`, 27ms. 멤버 로그: `group service unreachable: UnresolvedAddressException` (컨테이너가 사라져 DNS 이름이 풀리지 않음) |
| `GET /api/members?page=0&size=2` | 503 `GROUP_UNAVAILABLE`, 63ms |
| `GET /api/members?page=10&size=2` | 200 빈 목록 |
| `GET /api/member?id=unknown` | 404 `MEMBER_NOT_FOUND` |
| `GET /api/members?sort=email` | 400 |
| 멤버 `/actuator/health/readiness` | 200 `UP` (그룹과 연쇄되지 않음) |

`docker compose up --wait group-service`로 20초 뒤 healthy가 되었고 `scripts/smoke.py`가 다시 통과했습니다.

### B. 그룹 DB만 중지

`docker compose stop group-db` 뒤:

| 요청 | 결과 |
|---|---|
| `GET /api/member?id=m001` | 503 `GROUP_UNAVAILABLE`, 370ms (그룹의 HikariCP 연결 대기 300ms 포함) |
| `GET /api/members?page=0&size=2` | 503 `GROUP_UNAVAILABLE`, 329ms |
| 빈 페이지, 없는 멤버 | 200, 404 유지 |
| 내부 `GET /api/group?memberId=m001`, `/api/groups/summary` | 503 `DATA_STORE_UNAVAILABLE` |
| 그룹 readiness | 503 `DOWN`. 멤버 readiness는 200 `UP`, 멤버 DB 5행 조회 정상 |

`docker compose start group-db` 뒤 4초 만에 내부 그룹 상세가 200으로 돌아왔고 `scripts/smoke.py`가 통과했습니다. 멤버 쪽은 그룹의 503 응답 본문에서 `DATA_STORE_UNAVAILABLE` 코드를 읽어 503으로 분류했습니다.

### C. 중지 후 같은 볼륨으로 재기동

그룹 DB에 표식 행(`member_groups g900`)을 넣고 `docker compose down`(볼륨 유지) 뒤 `docker compose up --wait`를 실행했습니다.

| 항목 | 전 | 후 |
|---|---|---|
| `members` 행 수 | 5 | 5 |
| `group_memberships` 행 수 | 5 | 5 |
| 표식 행 `g900` | 1 | 1 (보존, 확인 뒤 삭제) |
| `flyway_schema_history` 행 수 (그룹 DB) | 2 | 2 (반복 가능 시드가 다시 실행돼도 `ON CONFLICT DO NOTHING`으로 중복 없음) |
| 재기동 시간 | | 29초 (이미지 재빌드 없음), 네 컨테이너 healthy, `scripts/smoke.py` 통과 |

세 시나리오의 원본 출력은 `docs/evidence/compose-faults.txt`입니다.

## ERD, DDL, SQL, 실행 계획

`GroupSchemaTest`와 `MemberPagingTest`가 PostgreSQL 카탈로그에서 테이블 목록, 기본 키 열, 외래 키와 CHECK 이름, 인덱스 정의(`idx_members_name_id (name, id)`, `idx_group_memberships_group_id (group_id)`), `datcollate = C`를 확인합니다. 조회 코드는 `sql/read/*.sql`을 그대로 읽어 실행하므로 아래 계획은 서비스가 실행하는 문장과 같습니다.

`scripts/explain_plans.sh <compose project> <memberIds>`는 서비스 SQL에 대응하는 문장을 사용합니다. 조회 조건을 리터럴로 넣어 실행 중인 두 DB에서 `EXPLAIN (ANALYZE, BUFFERS)`를 실행했습니다. 데모 5명(`docs/evidence/explain-demo.txt`)과 전용 부하 프로젝트의 10,005명, 103개 그룹(`docs/evidence/load-uniform/explain-*.txt`)에서 관찰한 결과입니다. JDBC 요청을 캡처한 실행 계획이나 HTTP 응답 시간이 아닙니다.

| 쿼리와 바인딩 | 데이터 | 계획 | 실행 시간 |
|---|---|---|---|
| 목록 asc `LIMIT 20 OFFSET 0` | 10,005행 | `Index Only Scan using idx_members_name_id`, 20행 | 0.06 ~ 0.8ms (첫 실행 포함) |
| 목록 desc `LIMIT 20 OFFSET 0` | 10,005행 | `Index Only Scan Backward using idx_members_name_id`, 20행. 내림차순 전용 인덱스는 필요하지 않음 | 0.06ms |
| 목록 asc `OFFSET 5000` | 10,005행 | 같은 인덱스에서 5,020행을 읽고 20행 반환 | 1.0ms |
| 목록 asc/desc `OFFSET 9980` (마지막으로 꽉 찬 페이지) | 10,005행 | 같은 인덱스에서 10,000행을 읽고 20행 반환 | 균등 조건 오름차순 2.004ms, 내림차순 1.987ms |
| 상세 `WHERE id = 'bench-m000001'` | 10,005행 | `Index Scan using members_pkey` | 0.04ms |
| 그룹 요약 ID 1개 | 10,005 소속 | 요청 소속은 `group_memberships_pkey`, 전체 인원은 `idx_group_memberships_group_id` Index Only Scan으로 100행 집계 | 0.2ms |
| 그룹 요약 첫 페이지 ID 20개 (19개 그룹) | 10,005 소속 | PK로 20행, 집계는 `group_id` 인덱스로 1,803행 | 1.2ms |
| 그룹 요약 ID 50개 (50개 그룹) | 10,005 소속 | PK로 50행, 집계는 `group_id` 인덱스로 5,000행 | 2.3ms |
| 그룹 상세 `WHERE member_id = ...` | 10,005 소속 | `group_memberships_pkey`와 103행 `member_groups` Seq Scan의 Hash Join | 0.1ms |
| 데모 5명 전부 | 5행 | 목록은 Index Only Scan, 그룹 집계는 5행 Seq Scan (작은 표에서 합리적) | 0.04 ~ 0.2ms |

깊은 오프셋은 인덱스가 있어도 건너뛰는 행이 늘어납니다. 균등 조건의 단일 실행은 약 2ms였지만, 편중 실험에서 같은 멤버 페이지 쿼리는 힙을 10,000회 더 방문했고 오름차순 34.055ms, 내림차순 131.423ms였습니다. 이 차이의 원인은 재현하지 못했습니다. 그룹 집계는 요청에 포함된 그룹의 전체 소속을 세며, 플래너는 인덱스와 순차 스캔 중 하나를 고릅니다. 변경 여부는 성공한 공개 API 부하 실행과 한계를 함께 보고 판단했습니다.

## 로그와 응답의 진단 정보

| 상황 | 멤버 서비스 로그 | 그룹 서비스 로그 | 응답 |
|---|---|---|---|
| 그룹 서비스 중지 | `WARN group service unreachable: UnresolvedAddressException` 한 줄 | 없음 | 503 `GROUP_UNAVAILABLE`, 일반 문구만 |
| 그룹 DB 중지 | `WARN group service reported its store unavailable` | HikariCP `Failed to validate connection` WARN, `ProblemHandler: group store unavailable: CannotGetJdbcConnectionException` 한 줄, Compose 건강 검사가 부른 `DataSourceHealthIndicator: DataSource health check failed` WARN과 스택 트레이스 (`docs/evidence/group-db-stop-logs.txt`) | 503, 일반 문구만 |
| 계약 밖 응답 | `WARN group response violates the contract: <사유>` | 해당 없음 | 502, 하위 본문 미포함 (`MemberApiTest`가 확인) |
| 잘못된 입력 | 없음 | 없음 | 400, 입력값 미포함 (`GroupApiTest`, `MemberApiTest`가 65자 ID가 응답에 없음을 확인) |

스택 트레이스는 Spring Boot 상태 지표가 DB 연결 실패를 보고할 때만 나오며 SQL 바인딩 값이나 개인정보는 없습니다. 멤버 이름과 이메일은 어느 로그에도 기록하지 않습니다.

## 부하 검증 요약

전용 프로젝트에 10,005명, 103개 그룹을 균등 분포와 한 그룹 10% 편중 분포로 넣고 k6로 20rps와 50rps, 첫 페이지와 깊은 페이지, 혼합과 목록 단독을 비교했습니다. 균등 조건의 첫 혼합 실행은 12건이 504였고 80회가 발행되지 않아 목표 요청률에 미달했습니다. 같은 조건의 재실행 두 번과 나머지 표의 실행은 오류와 미발행이 없었고 p95는 약 10~26ms였습니다. 이번 규모의 성공한 실행에서는 커서나 사전 집계를 도입할 근거를 얻지 못했습니다. 측정값과 한계는 `docs/LOAD_TEST.md`에 있습니다.

## 최종 재현

구현을 마친 버전을 새 디렉터리에 복제해 처음부터 실행했습니다 (`docs/evidence/final-reproduction.txt`). 호스트의 Gradle 캐시와 Docker 레이어 캐시는 지우지 않았으므로 시간은 두 번째 실행 기준입니다.

| 단계 | 결과 |
|---|---|
| `gradlew` 실행 비트, Wrapper 체크섬 | `-rwxr-xr-x`, `distributionSha256Sum=0d585f69…e0e0`, `./gradlew --version` Gradle 9.3.0 |
| `./gradlew clean build --no-daemon` | BUILD SUCCESSFUL 1분 23초. JUnit 합계 tests=48 failures=0 errors=0. `group-service.jar` 31,379,944바이트, `member-service.jar` 31,599,310바이트 |
| `docker compose up --build --wait` | 34초, 네 컨테이너 healthy, 멤버만 `127.0.0.1:8080` 게시 |
| `python3 scripts/smoke.py` | 아홉 요청 모두 기대값, "All four API contracts verified" |
| `docker compose stop group-service` 직후 `scripts/smoke.py --group-down` | 첫 실행에서 `/api/member?id=m001`이 504 `GROUP_TIMEOUT`을 돌려줘 당시 스크립트(503만 허용)가 실패했습니다. 멤버 로그는 `group call timed out: ConnectException`으로, 컨테이너가 멈춘 직후 DNS 이름이 아직 풀리고 연결만 250ms 안에 되지 않은 경우입니다. 이후 12회 반복 측정에서는 모두 `UnresolvedAddressException`으로 503이었습니다. 계약상 연결 시간 초과는 504이므로 서비스는 계약대로 동작했고, 스크립트가 503 또는 504를 모두 장애 응답으로 받도록 고친 뒤 재실행해 통과했습니다. README에도 이 순간의 504 가능성을 적었습니다 |
| `docker compose up --wait group-service` 뒤 `scripts/smoke.py` | 통과 |

## 구현 전 SQL 검증

설계 단계에는 두 PostgreSQL 17.12 인스턴스에 스키마와 시드를 먼저 적용했습니다. 저장소 분리, 중복 시드, 정렬과 페이지 경계, 소속과 그룹 인원 집계, 제약의 SQLSTATE, 인덱스, 한쪽 DB 정지와 볼륨 보존, 10,000행에서의 실행 계획까지 [25개 항목](evidence/design-postgresql.txt)을 확인했습니다. 최초 스크립트에서는 PostgreSQL 17에 없는 로케일 설정을 조회해 실패했습니다. 조회를 `pg_database.datcollate`로 바꿔 같은 이미지에서 다시 실행했습니다. 이 단계에는 Flyway를 통한 앱 기동과 HTTP 호출이 없었으므로 아래 재현과 구분합니다.

## 독립 재현

구현 세션과 별도로 새 디렉터리에 복제했습니다. 호스트 Gradle 캐시와 Docker 이미지 캐시는 유지했고, 기존에 실험한 볼륨과 섞이지 않게 별도 Compose 프로젝트로 기동했습니다. [확인한 명령의 결과](evidence/independent-reproduction.txt)에서 다음을 확인했습니다.

| 항목 | 관찰한 결과 |
|---|---|
| `./gradlew clean build --no-daemon` | 그룹 17개, 멤버 31개 전체 통과. 각 서비스 JAR에서 자체 클래스는 Java 25였고 상대 서비스 클래스는 없었습니다. |
| `docker compose up --build --wait` 및 smoke | 네 컨테이너가 healthy였고 공개 멤버 포트만 호스트에 게시됐습니다. Flyway가 각 DB에서 마이그레이션 두 개를 적용했습니다. 멤버 컨테이너에서는 그룹 DB 주소가 해석되지 않았고, 멤버와 그룹 API 네 개가 응답했습니다. |
| 소속 데이터 불일치 | 검증용 그룹 DB에서 데모 소속 한 건을 제거하자 공개 상세와 목록 모두 502 `GROUP_DATA_INCONSISTENT`. 해당 행을 복구하자 다시 200이었습니다. |
| 그룹 앱 중단 | 상세와 목록에 504 `GROUP_TIMEOUT`을 관찰했습니다. 없는 멤버는 404, 빈 페이지와 멤버 readiness는 200을 유지했습니다. 그룹 앱을 다시 띄운 뒤 smoke가 통과했습니다. |
| 그룹 DB 중단 | 내부 상세는 503 `DATA_STORE_UNAVAILABLE`, 공개 상세는 503 `GROUP_UNAVAILABLE`. 없는 멤버의 404, 빈 페이지의 200, 멤버 readiness는 유지됐고 DB 복구 후 상세는 200으로 돌아왔습니다. |
| 볼륨 보존 | 검증용 표식 행을 넣고 볼륨을 유지한 채 재기동했습니다. 표식과 기존 소속 5건이 남았고 재기동 뒤 smoke가 통과했습니다. |

이 재현에서 부하를 다시 발생시키지는 않았습니다. 앞서 측정한 k6 결과의 최초 지연과 재시도는 [부하 검증](LOAD_TEST.md)에 남겼습니다.

## 최종 제출 정리 뒤 확인

독립 검토를 바탕으로 문서의 측정 조건과 판단 근거를 바로잡고 세션 사본을 갱신했습니다. 서비스 코드와 Compose 설정은 변경하지 않았습니다. 깨끗한 복제본에서 `./gradlew clean build --offline --no-daemon`을 실행해 그룹 17개와 멤버 31개 테스트가 통과했습니다. 포장한 이력 자체는 서비스별 파일이 이전 구현과 동일한지 별도로 대조했습니다. 이번 정리 과정에서는 k6 부하를 재실행하지 않았습니다. [빌드 출력과 테스트 집계](evidence/submission-recheck.txt)

## 그룹 HTTP 관측 변경 검증

기존 클라이언트가 그룹 상세 요청을 한 번 보내도 `http.client.requests`의 경로별 건수는 0이었습니다. 통합 테스트를 먼저 추가해 이 차이로 한 건이 실패하는 것을 확인했습니다. Boot의 Builder와 고정 URI 경로를 사용한 뒤 같은 테스트는 지표가 한 건 늘고 태그에 멤버 ID가 없는지 확인해 통과했습니다. 요청과 응답 계약, 제한 시간은 바꾸지 않았습니다.

전체 오프라인 빌드에서 그룹 17개와 멤버 32개를 합쳐 **49개 테스트**가 통과했습니다. 별도 Compose 프로젝트에서 네 API, 소속 누락, 그룹 앱과 DB 장애와 복구, 같은 볼륨 재기동을 다시 확인했습니다. 이 변경을 대상으로 k6는 다시 실행하지 않았습니다. [관련 검증 출력](evidence/http-observation-check.txt)

## README 검증 뒤 결함 재현과 수정

`verify-doc` 스킬로 README의 명령과 주장을 현재 코드, 테스트, 실행 기록에 대조한 뒤(원천은 그 셋과 패킷 계약 문서로 한정) 코드에 남은 결함을 테스트로 먼저 재현하고 고쳤습니다.

| 결함 | 변경 전 재현 (`docs/evidence/group-http-client-defects-red.xml`, `member-openapi-schema-red.xml`) | 수정 | 변경 후 |
|---|---|---|---|
| 존재하지 않는 날짜 | 그룹 상세의 `registeredDate`가 `2026-02-30 10:00`, `2026-04-31 00:00`, `2026-02-28 24:00`일 때 예외 없이 보정돼 통과 | `DateTimeFormatter`에 `ResolverStyle.STRICT`(`uuuu` 연도) 적용 | 세 값 모두 502 `GROUP_BAD_RESPONSE` |
| 맞지 않는 Content-Type | `text/html`로 온 성공 본문을 해석했고, `text/html`이나 `application/json`으로 온 문제 문서의 `code`를 계약 코드로 인정해 503으로 분류 | 200은 `application/json`일 때만 해석, 404와 503의 코드는 `application/problem+json`일 때만 인정 | 각각 502. `application/problem+json; charset=utf-8`은 계속 인정 |
| 허용 크기를 넘는 본문 | 응답 본문을 `readAllBytes`로 끝까지 버퍼링 | `MAX_BODY_BYTES`(256KiB)까지만 읽고 넘으면 더 받지 않고 502 | 256KiB + 4KiB 본문이 400ms 안에 502, 정확히 256KiB는 정상 해석 |
| 공개 OpenAPI의 고정 포트 | `servers[0].url`이 `http://127.0.0.1:8080` | 문서 위치 기준 상대 주소 `/` | `MemberApiTest`가 `:8080` 부재와 상대 주소를 확인 |
| 응답과 명세 스키마 대조 없음 | 경로 이름 집합만 비교 | 테스트용 검사기 `OpenApiSchema`가 `$ref`, `required`, `type`, `enum`, `pattern`, 범위를 대조 | 멤버 200, 400, 404, 502, 503, 504와 그룹 200, 400, 404, 500, 503 응답이 각 서비스의 `openapi.json`과 일치 |

변경 전 전체 테스트는 55개 중 5개 실패(위 결함 재현 테스트), 변경 후 55개 통과입니다. 연결 거부 503, 헤더와 본문 지연 504, 끊긴 본문 503의 기존 테스트는 그대로 통과했습니다. 수정한 파일은 `RestClientGroupClient.kt`, 멤버 `openapi.json`, 테스트 `GroupHttpClientTest.kt`, `MemberApiTest.kt`, `GroupApiTest.kt`, `GroupDataStoreFailureTest.kt`, `FakeGroupServer.kt`, 테스트 헬퍼 `OpenApiSchema.kt`(두 모듈)입니다.

### 미디어 타입 경계 확인

파싱할 수 없는 Content-Type은 예외가 그룹 오류로 변환되지 않았고, `application/*+json` 응답은 저장소 장애 형식과 호환된다고 판단해 503으로 분류했습니다. 두 경우를 테스트로 먼저 재현했습니다. MIME 타입과 하위 타입이 각각 계약값과 일치할 때만 응답을 받아들이고, 파싱 오류도 502 `GROUP_BAD_RESPONSE`로 변환하도록 고쳤습니다. 정상 응답에 붙는 `charset` 같은 매개변수는 계속 허용합니다.

HTTP 클라이언트 테스트는 수정 전 16개 중 2개 실패, 수정 후 모두 통과했습니다. 깨끗한 복제본의 `./gradlew clean build --no-daemon`에서는 그룹 18개와 멤버 39개, 총 57개가 통과했고 실패, 오류, 건너뜀은 없었습니다.

## 제출 로그 검사 범위

마스킹은 과제 안내대로 `***`입니다. 검사는 JSON `\u` 이스케이프와 URL 퍼센트 인코딩을 여러 번 풀어 낸 뒤 확정 목록(한글 회사 이름, 영문 약칭, 개인 식별 정보, 개인 작업 폴더 이름)을 찾는 방식으로 했고, 값은 기록하지 않고 건수만 남겼습니다.

| 범위 | 결과 |
|---|---|
| 검사 전 작업 트리 | 구현 세션 사본에 회사 이름 6종 268건, 설계 세션 사본에 URL 인코딩된 회사 이름 1종 42건과 영문 약칭, 개인 이메일 7건이 남아 있었습니다. 이전 사본은 당시 원격의 머지된 PR 참조에서도 접근할 수 있었습니다. |
| 작업 트리의 `ai-logs/` 사본 3개와 큰 도구 결과 4개 | 자동 저장 원본에서 사본을 다시 만들고, 이벤트의 수, 순서와 구조가 유지됨을 확인했습니다. 수록 범위는 [AI 사용 기록](../AI_USAGE.md#제출-사본)에 있습니다. |
| 제출 이력 전체 | 제출할 브랜치에서 도달하는 Git 파일과 커밋을 다시 검사했습니다. 민감정보가 남아 있던 기존 원격 PR과 정리 전 이력은 비공개 보관본에 남겼고 제출본으로 옮기지 않았습니다. |

`scripts/ai_logs.py`는 퍼센트 인코딩 변형도 치환하고, 원본이 없는 사본을 제자리에서 다시 가리는 `remask`를 제공합니다.

## 실행하지 않은 것

- 100,000명 규모의 부하와 실행 계획 비교
- 외부 리뷰어 검토와 CI 실행 (이 저장소에는 CI 설정이 없습니다)
- 호스트 OS가 다른 환경에서의 Compose 기동 (macOS Intel, linux/amd64 이미지만 확인)
- 편중 조건의 실행 계획 반복 측정
