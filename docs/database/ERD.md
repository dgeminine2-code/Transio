# ERD đề xuất

Các sơ đồ sau thể hiện quan hệ FK của cùng một database; thực thể lặp lại để giữ sơ đồ dễ đọc. Nhãn như `USR_ACCOUNTS` tương ứng với `usr.accounts`. Nét liền biểu thị FK thuộc PK của hàng con. Nét đứt biểu thị FK không thuộc PK. Các FK ghép kiểm tra owner và ràng buộc điều kiện nằm trong [từ điển dữ liệu](DATA_DICTIONARY.md). [Cú pháp Mermaid ERD](https://mermaid.js.org/syntax/entityRelationshipDiagram.html)

## Account, xác thực, quota và vận hành

```mermaid
erDiagram
    USR_ACCOUNTS ||--o| USR_SETTINGS : configures
    USR_ACCOUNTS ||--o| AUTH_CREDENTIALS : authenticates_with
    USR_ACCOUNTS ||..o{ AUTH_SESSIONS : signs_in
    AUTH_SESSIONS ||..o{ AUTH_REFRESH_TOKENS : issues
    AUTH_REFRESH_TOKENS o|..o| AUTH_REFRESH_TOKENS : succeeds
    USR_ACCOUNTS o|..o{ QUOTA_POLICIES : receives
    QUOTA_POLICIES ||..o{ QUOTA_WINDOWS : opens
    QUOTA_WINDOWS ||..o{ QUOTA_RESERVATIONS : reserves
    QUOTA_RESERVATIONS ||..o{ QUOTA_USAGE_LOGS : accounts_for
    USR_ACCOUNTS ||..o{ QUOTA_USAGE_LOGS : uses
    AI_PROVIDERS o|..o{ QUOTA_USAGE_LOGS : supplies

    USR_ACCOUNTS {
        uuid id PK
        text email_key UK
        text role
        text status
    }
    USR_SETTINGS {
        uuid user_id PK,FK
        jsonb preferences
    }
    AUTH_CREDENTIALS {
        uuid user_id PK,FK
        text password_hash
    }
    AUTH_SESSIONS {
        uuid id PK
        uuid user_id FK
        timestamptz revoked_at
    }
    AUTH_REFRESH_TOKENS {
        uuid id PK
        uuid session_id FK
        uuid previous_token_id FK,UK
        bytea token_hash UK
    }
    QUOTA_POLICIES {
        uuid id PK
        uuid user_id FK
        text scope
        text metric
    }
    QUOTA_WINDOWS {
        uuid id PK
        uuid policy_id FK
        bigint limit_amount
        bigint held_amount
        bigint used_amount
    }
    QUOTA_RESERVATIONS {
        uuid id PK
        uuid window_id FK
        text operation_key UK
        text status
    }
    QUOTA_USAGE_LOGS {
        uuid id PK
        uuid reservation_id FK
        uuid user_id FK
        uuid provider_id FK
        text effect_key UK
        bigint amount
    }
    AI_PROVIDERS {
        uuid id PK
        text provider_code
        text model_code
        text capability
    }
    AUDIT_EVENTS {
        uuid id PK
        uuid actor_id
        text action
        uuid resource_id
    }
```

Quota policy global có `user_id=NULL`. `audit.events.actor_id`, `resource_id` và `quota.reservations.subject_id` là tham chiếu logic. Route vận hành Admin gọi API module; không có bảng Admin riêng.

## Glossary, TM và CAT

```mermaid
erDiagram
    USR_ACCOUNTS ||..o{ GLOSSARY_GLOSSARIES : owns
    GLOSSARY_GLOSSARIES ||--o{ GLOSSARY_REVISIONS : versions
    GLOSSARY_REVISIONS ||--o{ GLOSSARY_TERMS : includes
    USR_ACCOUNTS ||..o{ MEMORY_ENTRIES : owns
    GLOSSARY_REVISIONS o|..o{ MEMORY_ENTRIES : scopes
    USR_ACCOUNTS ||..o{ STORAGE_OBJECTS : owns
    USR_ACCOUNTS ||..o{ DOCUMENT_JOBS : owns
    GLOSSARY_REVISIONS o|..o{ DOCUMENT_JOBS : pins
    STORAGE_OBJECTS o|..o| DOCUMENT_JOBS : provides_source
    DOCUMENT_JOBS ||..o{ DOCUMENT_SEGMENTS : contains
    DOCUMENT_JOBS ||..o{ DOCUMENT_ATTEMPTS : attempts
    DOCUMENT_SEGMENTS o|..o{ DOCUMENT_ATTEMPTS : retries
    DOCUMENT_JOBS ||..o{ DOCUMENT_EXPORTS : snapshots
    STORAGE_OBJECTS o|..o| DOCUMENT_EXPORTS : stores_output

    USR_ACCOUNTS {
        uuid id PK
    }
    GLOSSARY_GLOSSARIES {
        uuid id PK
        uuid user_id FK
        timestamptz deleted_at
    }
    GLOSSARY_REVISIONS {
        uuid glossary_id PK,FK
        int revision PK
        uuid user_id FK
    }
    GLOSSARY_TERMS {
        uuid glossary_id PK,FK
        int revision PK,FK
        uuid term_id PK
    }
    MEMORY_ENTRIES {
        uuid id PK
        uuid user_id FK
        uuid glossary_id FK
        int glossary_revision FK
        bytea source_hash
    }
    STORAGE_OBJECTS {
        uuid id PK
        uuid user_id FK
        text bucket
        text object_key
        text original_filename
        text purpose
        text content_type
        bigint size_bytes
        bytea sha256
        text status
        timestamptz created_at
        timestamptz updated_at
        timestamptz expires_at
        timestamptz deleted_at
    }
    DOCUMENT_JOBS {
        uuid id PK
        uuid user_id FK
        uuid source_object_id FK,UK
        uuid glossary_id FK
        int glossary_revision FK
        bigint claim_epoch
    }
    DOCUMENT_SEGMENTS {
        uuid id PK
        uuid job_id FK
        int segment_index
        bigint version
    }
    DOCUMENT_ATTEMPTS {
        uuid id PK
        uuid job_id FK
        uuid segment_id FK
        int attempt_no
    }
    DOCUMENT_EXPORTS {
        uuid id PK
        uuid job_id FK
        uuid object_id FK,UK
        bigint content_version
    }
```

Job mới có thể chưa tách segment; một job hoàn tất phải có ít nhất một segment. Glossary được tạo cùng revision đầu tiên trong một transaction. Một revision glossary có thể được nhiều job cùng owner tham chiếu. Object nguồn hoặc object xuất chỉ có một mục đích sử dụng. Một attempt mức parse có thể thuộc job mà chưa có segment.

## Live Meeting và chuyển sang CAT

```mermaid
erDiagram
    USR_ACCOUNTS ||..o{ LIVE_SESSIONS : owns
    LIVE_SESSIONS ||--o{ LIVE_STREAMS : carries
    GLOSSARY_REVISIONS o|..o{ LIVE_STREAMS : pins
    LIVE_STREAMS ||--o{ LIVE_LINES : finalizes
    LIVE_SESSIONS o|..o{ DOCUMENT_JOBS : exports_to

    USR_ACCOUNTS {
        uuid id PK
    }
    GLOSSARY_REVISIONS {
        uuid glossary_id PK
        int revision PK
    }
    LIVE_SESSIONS {
        uuid id PK
        uuid user_id FK
        text status
        text transcript_state
    }
    LIVE_STREAMS {
        uuid session_id PK,FK
        uuid id PK
        uuid glossary_id FK
        int glossary_revision FK
        text source_kind
    }
    LIVE_LINES {
        uuid session_id PK,FK
        uuid stream_id PK,FK
        uuid utterance_id PK
        bigint line_index
    }
    DOCUMENT_JOBS {
        uuid id PK
        uuid source_meeting_id FK
    }
```

Mỗi phiên có tối đa hai stream do UQ `(session_id,source_kind)` và hai giá trị source kind; service khởi tạo stream đầu cùng session. Final cùng utterance có tối đa một dòng trong mỗi stream. Tham chiếu từ job đến session được thêm ở V6 sau khi có bảng Live, và có thể rỗng với upload hoặc sau khi gỡ liên kết theo chính sách xóa đã duyệt.
