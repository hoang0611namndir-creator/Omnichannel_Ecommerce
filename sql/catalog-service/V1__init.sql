-- =====================================================================
-- catalog_db  |  catalog-service/src/main/resources/db/migration/V1__init.sql
-- Danh mục, thương hiệu, sản phẩm, SKU, ảnh
-- =====================================================================

CREATE OR REPLACE FUNCTION forbid_modification() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Table % is append-only', TG_TABLE_NAME;
END;
$$;

-- ---------- categories (FR-CAT-001, 002) ----------
CREATE TABLE categories (
    id          UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    parent_id   UUID         REFERENCES categories (id),
    name        VARCHAR(150) NOT NULL,
    slug        VARCHAR(160) NOT NULL UNIQUE,
    status      VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE',
    sort_order  INT          NOT NULL DEFAULT 0,
    version     BIGINT       NOT NULL DEFAULT 0,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ck_categories_status CHECK (status IN ('ACTIVE','INACTIVE')),
    CONSTRAINT ck_categories_not_self_parent CHECK (parent_id IS NULL OR parent_id <> id),
    CONSTRAINT ck_categories_slug CHECK (slug ~ '^[a-z0-9]+(-[a-z0-9]+)*$')
);
CREATE INDEX ix_categories_parent ON categories (parent_id);

-- Ngăn chu trình trong cây danh mục (A -> B -> A)
CREATE OR REPLACE FUNCTION prevent_category_cycle() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.parent_id IS NULL THEN
        RETURN NEW;
    END IF;
    IF EXISTS (
        WITH RECURSIVE ancestors AS (
            SELECT id, parent_id FROM categories WHERE id = NEW.parent_id
            UNION
            SELECT c.id, c.parent_id FROM categories c JOIN ancestors a ON c.id = a.parent_id
        )
        SELECT 1 FROM ancestors WHERE id = NEW.id
    ) THEN
        RAISE EXCEPTION 'Category hierarchy cycle detected';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER trg_categories_no_cycle
    BEFORE INSERT OR UPDATE OF parent_id ON categories
    FOR EACH ROW EXECUTE FUNCTION prevent_category_cycle();

-- ---------- brands (FR-CAT-003) ----------
CREATE TABLE brands (
    id          UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    name        VARCHAR(150) NOT NULL,
    slug        VARCHAR(160) NOT NULL UNIQUE,
    logo_url    VARCHAR(500),
    status      VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE',
    version     BIGINT       NOT NULL DEFAULT 0,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ck_brands_status CHECK (status IN ('ACTIVE','INACTIVE')),
    CONSTRAINT ck_brands_slug CHECK (slug ~ '^[a-z0-9]+(-[a-z0-9]+)*$')
);

-- ---------- products (FR-CAT-005, 010, 014) ----------
CREATE TABLE products (
    id             UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    name           VARCHAR(255) NOT NULL,
    slug           VARCHAR(280) NOT NULL UNIQUE,
    description    TEXT,
    category_id    UUID         NOT NULL REFERENCES categories (id),
    brand_id       UUID         REFERENCES brands (id),
    status         VARCHAR(20)  NOT NULL DEFAULT 'DRAFT',
    -- full-text search thay Elasticsearch ('simple' = không stemming, hợp tiếng Việt)
    search_vector  TSVECTOR GENERATED ALWAYS AS (
                       setweight(to_tsvector('simple', coalesce(name, '')), 'A') ||
                       setweight(to_tsvector('simple', coalesce(description, '')), 'B')
                   ) STORED,
    version        BIGINT       NOT NULL DEFAULT 0,
    created_by     UUID,
    updated_by     UUID,
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    published_at   TIMESTAMPTZ,
    CONSTRAINT ck_products_status CHECK (status IN ('DRAFT','PUBLISHED','ARCHIVED')),
    CONSTRAINT ck_products_slug CHECK (slug ~ '^[a-z0-9]+(-[a-z0-9]+)*$')
);
CREATE INDEX ix_products_category ON products (category_id) WHERE status = 'PUBLISHED';
CREATE INDEX ix_products_brand    ON products (brand_id)    WHERE status = 'PUBLISHED';
CREATE INDEX ix_products_status   ON products (status, updated_at DESC);
CREATE INDEX ix_products_search   ON products USING GIN (search_vector);

-- ---------- skus (FR-CAT-006, 007, 008) ----------
CREATE TABLE skus (
    id             UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    product_id     UUID         NOT NULL REFERENCES products (id),
    sku_code       VARCHAR(64)  NOT NULL UNIQUE,            -- duy nhất toàn hệ thống
    attributes     JSONB        NOT NULL DEFAULT '{}'::jsonb, -- {"color":"Đỏ","size":"M"}
    price          BIGINT       NOT NULL,                   -- VND, số nguyên (không dùng float)
    currency       CHAR(3)      NOT NULL DEFAULT 'VND',
    status         VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE',
    max_order_qty  INT          NOT NULL DEFAULT 10,        -- FR-CART-004
    version        BIGINT       NOT NULL DEFAULT 0,
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ck_skus_price CHECK (price >= 0),
    CONSTRAINT ck_skus_status CHECK (status IN ('ACTIVE','INACTIVE')),
    CONSTRAINT ck_skus_max_qty CHECK (max_order_qty > 0),
    CONSTRAINT ck_skus_code_normalized CHECK (sku_code = upper(btrim(sku_code))),
    CONSTRAINT ck_skus_attributes_object CHECK (jsonb_typeof(attributes) = 'object'),
    CONSTRAINT ux_skus_id_product UNIQUE (id, product_id)    -- dùng cho FK ở product_images
);
CREATE INDEX ix_skus_product    ON skus (product_id);
CREATE INDEX ix_skus_price      ON skus (price) WHERE status = 'ACTIVE';
CREATE INDEX ix_skus_attributes ON skus USING GIN (attributes);

-- ---------- product_images (FR-CAT-009, NFR-SEC-010) ----------
CREATE TABLE product_images (
    id           UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    product_id   UUID         NOT NULL REFERENCES products (id),
    sku_id       UUID,                                      -- NULL = ảnh chung của sản phẩm
    storage_key  VARCHAR(255) NOT NULL UNIQUE,              -- products/{productId}/{uuid}.webp
    url          VARCHAR(500) NOT NULL,
    mime_type    VARCHAR(50)  NOT NULL,
    size_bytes   INT          NOT NULL,
    width        INT,
    height       INT,
    is_primary   BOOLEAN      NOT NULL DEFAULT false,
    sort_order   INT          NOT NULL DEFAULT 0,
    created_by   UUID,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    -- SKU (nếu có) phải thuộc đúng sản phẩm
    CONSTRAINT fk_images_sku FOREIGN KEY (sku_id, product_id) REFERENCES skus (id, product_id),
    CONSTRAINT ck_images_mime CHECK (mime_type IN ('image/jpeg','image/png','image/webp')),
    CONSTRAINT ck_images_size CHECK (size_bytes > 0 AND size_bytes <= 5242880)   -- tối đa 5 MB
);
CREATE INDEX ix_images_product ON product_images (product_id, sort_order);
CREATE UNIQUE INDEX ux_images_primary ON product_images (product_id) WHERE is_primary;

-- ---------- audit_logs (FR-CAT-011) ----------
CREATE TABLE audit_logs (
    id              UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    actor_id        UUID,
    actor_type      VARCHAR(20)  NOT NULL DEFAULT 'USER',
    action          VARCHAR(100) NOT NULL,                  -- PRODUCT_UPDATED, PRICE_CHANGED...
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
CREATE INDEX ix_audit_target ON audit_logs (target_type, target_id);
CREATE INDEX ix_audit_actor  ON audit_logs (actor_id, created_at DESC);
CREATE TRIGGER trg_audit_logs_append_only
    BEFORE UPDATE OR DELETE ON audit_logs
    FOR EACH ROW EXECUTE FUNCTION forbid_modification();

-- ---------- outbox_events (ProductChanged) ----------
CREATE TABLE outbox_events (
    id              UUID         PRIMARY KEY,
    aggregate_type  VARCHAR(50)  NOT NULL,
    aggregate_id    VARCHAR(64)  NOT NULL,
    event_type      VARCHAR(100) NOT NULL,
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
