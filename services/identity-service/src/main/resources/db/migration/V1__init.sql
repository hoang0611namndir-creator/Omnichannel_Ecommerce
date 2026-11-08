-- =====================================================================
-- identity_db  |  identity-service/src/main/resources/db/migration/V1__init.sql
-- Tài khoản, vai trò, phiên đăng nhập, địa chỉ
-- =====================================================================

-- ---------- Hàm dùng chung: chặn UPDATE/DELETE trên bảng chỉ-thêm ----------
CREATE OR REPLACE FUNCTION forbid_modification() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Table % is append-only', TG_TABLE_NAME;
END;
$$;

-- ---------- users ----------
CREATE TABLE users (
    id                  UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    email               VARCHAR(255) NOT NULL,
    phone               VARCHAR(20),
    password_hash       VARCHAR(255) NOT NULL,              -- BCrypt/Argon2id (NFR-SEC-002)
    full_name           VARCHAR(150) NOT NULL,
    status              VARCHAR(30)  NOT NULL DEFAULT 'PENDING_VERIFICATION',
    email_verified_at   TIMESTAMPTZ,
    failed_login_count  INT          NOT NULL DEFAULT 0,    -- chống brute force (FR-IAM-009)
    locked_until        TIMESTAMPTZ,
    last_login_at       TIMESTAMPTZ,
    version             BIGINT       NOT NULL DEFAULT 0,    -- optimistic locking (@Version)
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    deleted_at          TIMESTAMPTZ,
    CONSTRAINT ck_users_status CHECK (status IN ('PENDING_VERIFICATION','ACTIVE','LOCKED','DISABLED')),
    CONSTRAINT ck_users_email_normalized CHECK (email = lower(btrim(email))),   -- DR-011
    CONSTRAINT ck_users_failed_login CHECK (failed_login_count >= 0)
);
CREATE UNIQUE INDEX ux_users_email ON users (email) WHERE deleted_at IS NULL;
CREATE UNIQUE INDEX ux_users_phone ON users (phone) WHERE phone IS NOT NULL AND deleted_at IS NULL;

-- ---------- roles / user_roles (RBAC - FR-IAM-017) ----------
CREATE TABLE roles (
    id    SMALLINT     PRIMARY KEY,
    code  VARCHAR(50)  NOT NULL UNIQUE,
    name  VARCHAR(100) NOT NULL
);

CREATE TABLE user_roles (
    user_id      UUID        NOT NULL REFERENCES users (id),
    role_id      SMALLINT    NOT NULL REFERENCES roles (id),
    assigned_by  UUID,
    assigned_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, role_id)
);

-- ---------- refresh_tokens (FR-IAM-011: thu hồi, xoay vòng, phát hiện reuse) ----------
CREATE TABLE refresh_tokens (
    id              UUID        PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id         UUID        NOT NULL REFERENCES users (id),
    token_hash      CHAR(64)    NOT NULL UNIQUE,            -- SHA-256, không lưu token gốc
    family_id       UUID        NOT NULL,                   -- reuse => thu hồi cả family
    expires_at      TIMESTAMPTZ NOT NULL,
    revoked_at      TIMESTAMPTZ,
    revoked_reason  VARCHAR(50),                            -- LOGOUT, ROTATED, REUSE_DETECTED, ADMIN
    replaced_by_id  UUID        REFERENCES refresh_tokens (id),
    user_agent      VARCHAR(255),
    ip_address      VARCHAR(45),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_refresh_tokens_user   ON refresh_tokens (user_id);
CREATE INDEX ix_refresh_tokens_family ON refresh_tokens (family_id);

-- ---------- one_time_tokens (xác minh email, đặt lại mật khẩu) ----------
CREATE TABLE one_time_tokens (
    id          UUID        PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id     UUID        NOT NULL REFERENCES users (id),
    type        VARCHAR(30) NOT NULL,
    token_hash  CHAR(64)    NOT NULL UNIQUE,                -- FR-IAM-005: không lưu dạng rõ
    expires_at  TIMESTAMPTZ NOT NULL,
    used_at     TIMESTAMPTZ,                                -- dùng một lần
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_ott_type CHECK (type IN ('VERIFY_EMAIL','RESET_PASSWORD'))
);
CREATE INDEX ix_ott_user ON one_time_tokens (user_id, type);

-- ---------- addresses (FR-IAM-015, 016) ----------
CREATE TABLE addresses (
    id              UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id         UUID         NOT NULL REFERENCES users (id),
    recipient_name  VARCHAR(150) NOT NULL,
    phone           VARCHAR(20)  NOT NULL,
    address_line    VARCHAR(255) NOT NULL,                  -- số nhà, tên đường
    ward            VARCHAR(100) NOT NULL,
    district        VARCHAR(100) NOT NULL,
    province        VARCHAR(100) NOT NULL,
    is_default      BOOLEAN      NOT NULL DEFAULT false,
    version         BIGINT       NOT NULL DEFAULT 0,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    deleted_at      TIMESTAMPTZ
);
CREATE INDEX ix_addresses_user ON addresses (user_id) WHERE deleted_at IS NULL;
-- mỗi người chỉ có 1 địa chỉ mặc định
CREATE UNIQUE INDEX ux_addresses_default ON addresses (user_id) WHERE is_default AND deleted_at IS NULL;

-- ---------- audit_logs (FR-ADM-002, 003) ----------
CREATE TABLE audit_logs (
    id              UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    actor_id        UUID,
    actor_type      VARCHAR(20)  NOT NULL DEFAULT 'USER',
    action          VARCHAR(100) NOT NULL,                  -- USER_REGISTERED, ROLE_ASSIGNED...
    target_type     VARCHAR(50)  NOT NULL,
    target_id       VARCHAR(64),
    before_data     JSONB,
    after_data      JSONB,
    result          VARCHAR(20)  NOT NULL DEFAULT 'SUCCESS',
    ip_address      VARCHAR(45),
    correlation_id  VARCHAR(64),
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ck_audit_actor_type CHECK (actor_type IN ('USER','SYSTEM')),
    CONSTRAINT ck_audit_result CHECK (result IN ('SUCCESS','FAILURE'))
);
CREATE INDEX ix_audit_target  ON audit_logs (target_type, target_id);
CREATE INDEX ix_audit_actor   ON audit_logs (actor_id, created_at DESC);
CREATE TRIGGER trg_audit_logs_append_only
    BEFORE UPDATE OR DELETE ON audit_logs
    FOR EACH ROW EXECUTE FUNCTION forbid_modification();

-- ---------- outbox_events (CON-06) ----------
CREATE TABLE outbox_events (
    id              UUID         PRIMARY KEY,               -- = eventId
    aggregate_type  VARCHAR(50)  NOT NULL,
    aggregate_id    VARCHAR(64)  NOT NULL,
    event_type      VARCHAR(100) NOT NULL,                  -- user.registered
    event_version   INT          NOT NULL DEFAULT 1,
    payload         JSONB        NOT NULL,
    correlation_id  VARCHAR(64),
    status          VARCHAR(20)  NOT NULL DEFAULT 'PENDING',
    attempts        INT          NOT NULL DEFAULT 0,
    last_error      TEXT,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    published_at    TIMESTAMPTZ,
    CONSTRAINT ck_outbox_status CHECK (status IN ('PENDING','PUBLISHED','FAILED'))
);
CREATE INDEX ix_outbox_pending ON outbox_events (created_at) WHERE status = 'PENDING';

-- ---------- Seed data ----------
INSERT INTO roles (id, code, name) VALUES
    (1, 'CUSTOMER',        'Khách hàng'),
    (2, 'CATALOG_STAFF',   'Nhân viên catalog'),
    (3, 'INVENTORY_STAFF', 'Nhân viên kho'),
    (4, 'ORDER_STAFF',     'Nhân viên vận hành đơn'),
    (5, 'FINANCE_STAFF',   'Nhân viên tài chính'),
    (6, 'ADMIN',           'Quản trị viên');

-- Tài khoản admin dev: admin@omni.local / Admin@123  (đổi mật khẩu sau khi đăng nhập)
INSERT INTO users (id, email, password_hash, full_name, status, email_verified_at)
VALUES ('00000000-0000-0000-0000-000000000001', 'admin@omni.local',
        '$2b$10$0oqBnQIGMwxvYJQtSVooaOiaIt2.cUNJEyAzp4LLKziFWwzR1IdN.',
        'System Administrator', 'ACTIVE', now());
INSERT INTO user_roles (user_id, role_id) VALUES ('00000000-0000-0000-0000-000000000001', 6);
