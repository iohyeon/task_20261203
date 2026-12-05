# 데이터 관계와 저장소 경계

두 다이어그램은 각기 다른 PostgreSQL 인스턴스의 데이터베이스를 나타냅니다. 실선은 그룹 DB 내부의 외래 키입니다. 멤버 DB와 그룹 DB의 멤버 ID는 같은 값을 사용하지만 SQL 외래 키나 조인으로 연결하지 않습니다. 초기 구조는 서비스별 `db/migration/V1__*.sql`에 있습니다.

## 멤버 DB

```mermaid
erDiagram
    MEMBERS {
        varchar id PK
        varchar name
        varchar email
        varchar address
        timestamp_tz registered_at
    }
```

- `members.id`는 멤버 서비스가 소유하는 식별자입니다.
- `idx_members_name_id (name, id)`는 이름 정렬과 이름이 같은 멤버의 순서에 대응합니다.
- `registered_at`은 멤버 자체의 가입 시각입니다.

## 그룹 DB

```mermaid
erDiagram
    MEMBER_GROUPS ||--o{ GROUP_MEMBERSHIPS : "소속을 가진다"
    MEMBER_GROUPS {
        varchar id PK
        varchar name
        varchar pricing
    }
    GROUP_MEMBERSHIPS {
        varchar member_id PK
        varchar group_id FK
        varchar permission
        timestamp_tz joined_at
    }
```

- 그룹은 소속을 0개 이상 가질 수 있습니다. 소속 하나는 반드시 그룹 하나를 참조합니다.
- `group_memberships.member_id` 기본 키가 한 멤버의 복수 소속을 막습니다. 멤버 존재까지 양쪽 DB의 제약으로 보장하지는 않습니다.
- `joined_at`은 해당 멤버가 해당 그룹에 가입한 시각입니다.
- `idx_group_memberships_group_id (group_id)`는 그룹별 전체 소속 조회와 집계에 대응합니다.

멤버 DB에 존재하는 멤버의 소속이 그룹 DB에서 조회되지 않으면 공개 멤버 API는 `502 GROUP_DATA_INCONSISTENT`를 반환합니다. 내부 그룹 상세 API 자체에서 소속이 없으면 `404 GROUP_MEMBERSHIP_NOT_FOUND`를 반환합니다. 그룹 요약의 `totalMemberCount`는 그룹 전체 인원이며, `members`는 요청한 ID에 해당하는 소속만 반환합니다.
