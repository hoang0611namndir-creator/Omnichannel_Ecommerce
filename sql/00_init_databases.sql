-- =====================================================================
-- 00_init_databases.sql
-- Chạy 1 lần bằng tài khoản superuser (postgres) trên database "postgres".
-- Docker: đặt file vào docker/postgres/ và mount vào /docker-entrypoint-initdb.d/
-- Mật khẩu dưới đây CHỈ dùng cho môi trường dev (CON-09: production dùng secret).
-- =====================================================================

CREATE USER identity_user     WITH PASSWORD 'identity_pw';
CREATE USER catalog_user      WITH PASSWORD 'catalog_pw';
CREATE USER order_user        WITH PASSWORD 'order_pw';
CREATE USER payment_user      WITH PASSWORD 'payment_pw';
CREATE USER notification_user WITH PASSWORD 'notification_pw';

CREATE DATABASE identity_db     OWNER identity_user     ENCODING 'UTF8';
CREATE DATABASE catalog_db      OWNER catalog_user      ENCODING 'UTF8';
CREATE DATABASE order_db        OWNER order_user        ENCODING 'UTF8';
CREATE DATABASE payment_db      OWNER payment_user      ENCODING 'UTF8';
CREATE DATABASE notification_db OWNER notification_user ENCODING 'UTF8';

-- Database per service (CON-02): mỗi user chỉ kết nối được database của mình
REVOKE CONNECT ON DATABASE identity_db     FROM PUBLIC;
REVOKE CONNECT ON DATABASE catalog_db      FROM PUBLIC;
REVOKE CONNECT ON DATABASE order_db        FROM PUBLIC;
REVOKE CONNECT ON DATABASE payment_db      FROM PUBLIC;
REVOKE CONNECT ON DATABASE notification_db FROM PUBLIC;

GRANT CONNECT ON DATABASE identity_db     TO identity_user;
GRANT CONNECT ON DATABASE catalog_db      TO catalog_user;
GRANT CONNECT ON DATABASE order_db        TO order_user;
GRANT CONNECT ON DATABASE payment_db      TO payment_user;
GRANT CONNECT ON DATABASE notification_db TO notification_user;
