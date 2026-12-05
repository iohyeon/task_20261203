# 데이터 관계와 저장소 경계

두 다이어그램은 서로 다른 PostgreSQL 인스턴스의 데이터베이스입니다. 실선은 그룹 DB 내부의 외래 키입니다. 멤버 DB와 그룹 DB의 멤버 ID는 같은 값을 쓰지만 SQL 외래 키나 조인으로 연결하지 않습니다. 다이어그램의 열과 타입은 서비스별 `src/main/resources/db/migration/V1__*.sql`을 따릅니다. 통합 테스트(`GroupSchemaTest`, `MemberPagingTest`)는 실제 PostgreSQL에서 테이블 집합, 키와 인덱스 정의와 제약 동작을 확인합니다.

## 멤버 DB (`member_query`)

```mermaid
erDiagram
    MEMBERS {
        varchar_64 id PK
        varchar_200 name
        varchar_320 email
        varchar_500 address
        timestamptz registered_at
    }
```

- `members.id`는 멤버 서비스가 소유하는 식별자입니다.
- `idx_members_name_id (name, id)`가 이름 정렬과 같은 이름의 순서를 담당합니다. 하나의 B-tree를 오름차순은 순방향으로, 내림차순은 역방향으로 읽습니다.
- `registered_at`은 멤버가 서비스에 등록한 시각입니다.

## 그룹 DB (`group_query`)

```mermaid
erDiagram
    MEMBER_GROUPS ||--o{ GROUP_MEMBERSHIPS : "소속을 가진다"
    MEMBER_GROUPS {
        varchar_64 id PK
        varchar_200 name
        varchar_8 pricing "CHECK Free, Advanced, Premium"
    }
    GROUP_MEMBERSHIPS {
        varchar_64 member_id PK
        varchar_64 group_id FK "NOT NULL"
        varchar_6 permission "CHECK Viewer, Editor, Admin"
        timestamptz joined_at
    }
```

| 제약 또는 인덱스 | 이름 | 의미 |
|---|---|---|
| 기본 키 | `member_groups_pkey`, `group_memberships_pkey` | 멤버 한 명은 소속을 최대 하나 가집니다. 두 그룹에 같은 멤버를 넣으면 SQLSTATE 23505로 거부됩니다. |
| 외래 키 | `fk_group_memberships_group` | 소속은 같은 DB의 그룹을 참조해야 합니다. 없는 그룹은 23503입니다. |
| CHECK | `ck_member_groups_pricing`, `ck_group_memberships_permission` | 정의하지 않은 과금과 권한은 23514입니다. |
| 인덱스 | `idx_group_memberships_group_id (group_id)` | 그룹별 전체 인원 집계가 사용합니다. |

- 그룹은 소속을 0개 이상 가질 수 있습니다.
- 멤버가 멤버 DB에 존재하는지는 그룹 DB 제약으로 보장하지 않습니다. 두 DB 사이에는 외래 키, 조인, 공통 트랜잭션이 없습니다.
- `joined_at`은 그 멤버가 그룹에 가입한 시각이며 멤버의 `registered_at`과 다른 사건입니다.

## 조회 SQL과의 대응

| 조회 | SQL 파일 | 사용하는 키 |
|---|---|---|
| 멤버 목록 양방향 | `member-service/.../sql/read/member-page-asc.sql`, `member-page-desc.sql` | `idx_members_name_id` 순방향과 역방향, `LIMIT :size OFFSET :offset` |
| 멤버 상세 | `member-service/.../sql/read/member-detail.sql` | `members_pkey` |
| 그룹 요약 | `group-service/.../sql/read/group-summary.sql` | 요청 소속은 `group_memberships_pkey`, 전체 인원 집계는 `idx_group_memberships_group_id` 또는 순차 스캔 |
| 그룹 상세 | `group-service/.../sql/read/group-detail.sql` | `group_memberships_pkey`와 `member_groups_pkey` 조인 |

멤버 DB에 존재하는 멤버의 소속이 그룹 DB에 없으면 공개 멤버 API는 `502 GROUP_DATA_INCONSISTENT`를 반환합니다. 내부 그룹 상세 API에서 소속이 없으면 `404 GROUP_MEMBERSHIP_NOT_FOUND`입니다. 그룹 요약의 `totalMemberCount`는 그룹 전체 인원이고 `members`는 요청한 ID의 소속만입니다.
