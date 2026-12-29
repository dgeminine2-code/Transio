CREATE SCHEMA usr;
CREATE SCHEMA auth;
CREATE SCHEMA audit;

CREATE TABLE usr.accounts (
    id uuid PRIMARY KEY,
    email text NOT NULL CHECK (char_length(email) BETWEEN 1 AND 254),
    email_key text NOT NULL UNIQUE CHECK (char_length(email_key) BETWEEN 1 AND 254),
    full_name text NOT NULL CHECK (char_length(btrim(full_name)) BETWEEN 1 AND 120),
    role text NOT NULL CHECK (role IN ('USER', 'OWNER')),
    status text NOT NULL CHECK (status IN ('ACTIVE', 'LOCKED')),
    version bigint NOT NULL DEFAULT 0 CHECK (version >= 0),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL CHECK (updated_at >= created_at)
);
CREATE UNIQUE INDEX accounts_single_owner ON usr.accounts (role) WHERE role = 'OWNER';
CREATE INDEX accounts_status_created ON usr.accounts (status, created_at DESC, id);

CREATE TABLE usr.settings (
    user_id uuid PRIMARY KEY REFERENCES usr.accounts(id) ON DELETE CASCADE,
    preferences jsonb NOT NULL CHECK (jsonb_typeof(preferences) = 'object'),
    version bigint NOT NULL DEFAULT 0 CHECK (version >= 0),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL CHECK (updated_at >= created_at)
);

CREATE TABLE auth.credentials (
    user_id uuid PRIMARY KEY REFERENCES usr.accounts(id),
    password_hash text NOT NULL,
    password_changed_at timestamptz NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL CHECK (updated_at >= created_at),
    CHECK (password_changed_at BETWEEN created_at AND updated_at)
);

CREATE TABLE auth.sessions (
    id uuid PRIMARY KEY,
    user_id uuid NOT NULL REFERENCES usr.accounts(id),
    expires_at timestamptz NOT NULL CHECK (expires_at > created_at),
    revoked_at timestamptz CHECK (revoked_at >= created_at),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL CHECK (updated_at >= created_at)
);
CREATE INDEX sessions_active_user ON auth.sessions (user_id, expires_at) WHERE revoked_at IS NULL;
CREATE INDEX sessions_expiry ON auth.sessions (expires_at);
CREATE INDEX sessions_user ON auth.sessions (user_id);

CREATE TABLE auth.refresh_tokens (
    id uuid PRIMARY KEY,
    session_id uuid NOT NULL REFERENCES auth.sessions(id) ON DELETE CASCADE,
    token_hash bytea NOT NULL UNIQUE CHECK (octet_length(token_hash) = 32),
    previous_token_id uuid UNIQUE,
    expires_at timestamptz NOT NULL,
    used_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (session_id, id),
    FOREIGN KEY (session_id, previous_token_id) REFERENCES auth.refresh_tokens(session_id, id),
    CHECK (previous_token_id IS NULL OR previous_token_id <> id),
    CHECK (expires_at > created_at),
    CHECK (used_at IS NULL OR (used_at >= created_at AND used_at < expires_at))
);
CREATE UNIQUE INDEX refresh_tokens_session_root ON auth.refresh_tokens (session_id) WHERE previous_token_id IS NULL;
CREATE UNIQUE INDEX refresh_tokens_session_unused ON auth.refresh_tokens (session_id) WHERE used_at IS NULL;

CREATE TABLE audit.events (
    id uuid PRIMARY KEY,
    actor_id uuid,
    action text NOT NULL,
    resource_type text NOT NULL,
    resource_id uuid,
    request_id uuid,
    metadata jsonb NOT NULL CHECK (jsonb_typeof(metadata) = 'object'),
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX audit_events_created ON audit.events (created_at DESC, id);
CREATE INDEX audit_events_actor_created ON audit.events (actor_id, created_at DESC);
