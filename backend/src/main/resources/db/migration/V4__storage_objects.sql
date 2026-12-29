CREATE SCHEMA storage;

CREATE TABLE storage.objects (
    id uuid PRIMARY KEY,
    user_id uuid NOT NULL REFERENCES usr.accounts(id),
    bucket text NOT NULL,
    object_key text NOT NULL,
    original_filename text NOT NULL CHECK (char_length(original_filename) BETWEEN 1 AND 180),
    purpose text NOT NULL CHECK (purpose IN ('SOURCE', 'EXPORT')),
    content_type text NOT NULL,
    size_bytes bigint NOT NULL CHECK (size_bytes > 0),
    sha256 bytea NOT NULL CHECK (octet_length(sha256) = 32),
    status text NOT NULL CHECK (status IN ('PENDING', 'READY', 'DELETE_PENDING', 'DELETED')),
    expires_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    deleted_at timestamptz,
    UNIQUE (id, user_id),
    UNIQUE (bucket, object_key),
    CHECK (status <> 'PENDING' OR expires_at IS NOT NULL),
    CHECK ((status = 'DELETED') = (deleted_at IS NOT NULL))
);
CREATE INDEX storage_owner_objects ON storage.objects (user_id, id);
CREATE INDEX storage_expiry ON storage.objects (expires_at, id) WHERE status IN ('PENDING', 'READY');
CREATE INDEX storage_pending_delete ON storage.objects (updated_at, id) WHERE status = 'DELETE_PENDING';
