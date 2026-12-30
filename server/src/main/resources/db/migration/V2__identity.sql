CREATE TABLE users (
    id uuid PRIMARY KEY,
    email varchar(254) NOT NULL UNIQUE CHECK (email = lower(email)),
    nickname varchar(24) NOT NULL CHECK (length(trim(nickname)) > 0),
    password_hash text NOT NULL,
    session_version bigint NOT NULL DEFAULT 1,
    created_at timestamptz NOT NULL DEFAULT now(),
    password_changed_at timestamptz NOT NULL DEFAULT now()
);

-- Pending registration holds no password. Only the mailbox owner completes it.
CREATE TABLE account_tokens (
    token_hash char(64) PRIMARY KEY,
    email varchar(254) NOT NULL,
    purpose varchar(8) NOT NULL CHECK (purpose IN ('verify','reset')),
    expires_at timestamptz NOT NULL,
    issued_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE(email,purpose)
);
CREATE INDEX account_tokens_expiry ON account_tokens(expires_at);

CREATE TABLE auth_limits (
    scope_hash char(64) PRIMARY KEY,
    attempts int NOT NULL,
    expires_at timestamptz NOT NULL
);
CREATE INDEX auth_limits_expiry ON auth_limits(expires_at);
