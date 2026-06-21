-- PostgreSQL 15+ bootstrap script for pay-info.
-- Run with psql as a privileged DBA account:
--   psql -h 127.0.0.1 -U postgres -f src/main/resources/db/init/postgresql/001_bootstrap_pay_info.sql
--
-- Replace the sample passwords before running this script in any shared or production environment.
-- This file is intentionally standalone: it creates roles, database, schema, tables, partitions,
-- indexes, comments, and runtime grants.

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'pay_info_owner') THEN
        CREATE ROLE pay_info_owner LOGIN PASSWORD 'ChangeMe_Owner_2026!';
    END IF;

    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'pay_info_app') THEN
        CREATE ROLE pay_info_app LOGIN PASSWORD 'ChangeMe_App_2026!';
    END IF;
END
$$;

SELECT 'CREATE DATABASE pay_info OWNER pay_info_owner ENCODING ''UTF8'' TEMPLATE template0'
WHERE NOT EXISTS (SELECT 1 FROM pg_database WHERE datname = 'pay_info')\gexec

ALTER DATABASE pay_info OWNER TO pay_info_owner;

\connect pay_info

CREATE SCHEMA IF NOT EXISTS pay_recon AUTHORIZATION pay_info_owner;

GRANT CONNECT ON DATABASE pay_info TO pay_info_app;
GRANT USAGE ON SCHEMA pay_recon TO pay_info_app;

SET ROLE pay_info_owner;

CREATE TABLE IF NOT EXISTS pay_recon.payment_bill (
    id uuid NOT NULL,
    tenant_id varchar(64) NOT NULL,
    source_account varchar(64) NOT NULL,
    trade_date date NOT NULL,
    channel varchar(32) NOT NULL,
    gateway_trade_no varchar(128) NOT NULL,
    merchant_order_no varchar(128),
    payer varchar(128),
    paid_at timestamptz NOT NULL,
    paid_amount numeric(19, 4) NOT NULL,
    currency_code char(3) NOT NULL,
    bill_status varchar(32) NOT NULL,
    remark varchar(512),
    raw_payload jsonb NOT NULL,
    raw_payload_sha256 char(64) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    version bigint NOT NULL DEFAULT 0,
    CONSTRAINT pk_payment_bill PRIMARY KEY (trade_date, id),
    CONSTRAINT uk_payment_bill_trade_tenant_source_channel_gateway
        UNIQUE (trade_date, tenant_id, source_account, channel, gateway_trade_no),
    CONSTRAINT ck_payment_bill_amount_positive CHECK (paid_amount > 0),
    CONSTRAINT ck_payment_bill_currency CHECK (currency_code ~ '^[A-Z]{3}$'),
    CONSTRAINT ck_payment_bill_status CHECK (bill_status IN ('INIT', 'PROCESSED', 'IGNORED')),
    CONSTRAINT ck_payment_bill_raw_payload_object CHECK (jsonb_typeof(raw_payload) = 'object'),
    CONSTRAINT ck_payment_bill_payload_sha CHECK (raw_payload_sha256 ~ '^[0-9a-f]{64}$'),
    CONSTRAINT ck_payment_bill_version_non_negative CHECK (version >= 0)
) PARTITION BY RANGE (trade_date);

CREATE TABLE IF NOT EXISTS pay_recon.payment_bill_p2024
    PARTITION OF pay_recon.payment_bill FOR VALUES FROM ('2024-01-01') TO ('2025-01-01');

CREATE TABLE IF NOT EXISTS pay_recon.payment_bill_p2025
    PARTITION OF pay_recon.payment_bill FOR VALUES FROM ('2025-01-01') TO ('2026-01-01');

CREATE TABLE IF NOT EXISTS pay_recon.payment_bill_p2026
    PARTITION OF pay_recon.payment_bill FOR VALUES FROM ('2026-01-01') TO ('2027-01-01');

CREATE TABLE IF NOT EXISTS pay_recon.payment_bill_p2027
    PARTITION OF pay_recon.payment_bill FOR VALUES FROM ('2027-01-01') TO ('2028-01-01');

CREATE TABLE IF NOT EXISTS pay_recon.payment_bill_p2028
    PARTITION OF pay_recon.payment_bill FOR VALUES FROM ('2028-01-01') TO ('2029-01-01');

CREATE TABLE IF NOT EXISTS pay_recon.payment_bill_p2029
    PARTITION OF pay_recon.payment_bill FOR VALUES FROM ('2029-01-01') TO ('2030-01-01');

CREATE TABLE IF NOT EXISTS pay_recon.payment_bill_p2030
    PARTITION OF pay_recon.payment_bill FOR VALUES FROM ('2030-01-01') TO ('2031-01-01');

CREATE TABLE IF NOT EXISTS pay_recon.payment_bill_default
    PARTITION OF pay_recon.payment_bill DEFAULT;

CREATE INDEX IF NOT EXISTS idx_payment_bill_tenant_status_trade_date
    ON pay_recon.payment_bill (tenant_id, bill_status, trade_date);

CREATE INDEX IF NOT EXISTS idx_payment_bill_source_account_trade_date
    ON pay_recon.payment_bill (source_account, trade_date);

CREATE INDEX IF NOT EXISTS idx_payment_bill_channel_trade_date
    ON pay_recon.payment_bill (channel, trade_date);

CREATE INDEX IF NOT EXISTS idx_payment_bill_raw_payload_gin
    ON pay_recon.payment_bill USING gin (raw_payload jsonb_path_ops);

CREATE TABLE IF NOT EXISTS pay_recon.payment_cluster_lease (
    lease_name varchar(191) PRIMARY KEY,
    owner_id varchar(128) NOT NULL,
    locked_until timestamptz NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_payment_cluster_lease_locked_until
    ON pay_recon.payment_cluster_lease (locked_until);

COMMENT ON TABLE pay_recon.payment_bill IS
    'Partitioned neutral payment bill aggregate for T+1 reconciliation.';
COMMENT ON COLUMN pay_recon.payment_bill.id IS
    'Aggregate id; kept inside every partition primary key.';
COMMENT ON COLUMN pay_recon.payment_bill.tenant_id IS
    'SaaS tenant boundary; every read/write must carry it.';
COMMENT ON COLUMN pay_recon.payment_bill.source_account IS
    'Payment account alias that produced this bill, e.g. default/second/third.';
COMMENT ON COLUMN pay_recon.payment_bill.trade_date IS
    'Range partition key; equals platform local trade date.';
COMMENT ON COLUMN pay_recon.payment_bill.channel IS
    'Normalized payment channel: WECHAT_PAY, ALIPAY, HUIFU.';
COMMENT ON COLUMN pay_recon.payment_bill.gateway_trade_no IS
    'Gateway transaction number used with trade_date, tenant, source account and channel for absolute idempotency.';
COMMENT ON COLUMN pay_recon.payment_bill.merchant_order_no IS
    'Merchant order number from the platform bill row.';
COMMENT ON COLUMN pay_recon.payment_bill.payer IS
    'Payment customer identifier when the platform exposes it.';
COMMENT ON COLUMN pay_recon.payment_bill.paid_at IS
    'Payment completion time normalized by the ACL parser.';
COMMENT ON COLUMN pay_recon.payment_bill.paid_amount IS
    'Positive payment amount after channel-specific normalization.';
COMMENT ON COLUMN pay_recon.payment_bill.currency_code IS
    'ISO-4217 currency code.';
COMMENT ON COLUMN pay_recon.payment_bill.bill_status IS
    'INIT -> PROCESSED/IGNORED one-way state machine.';
COMMENT ON COLUMN pay_recon.payment_bill.remark IS
    'Bounded remark copied from platform bill files.';
COMMENT ON COLUMN pay_recon.payment_bill.raw_payload IS
    'Original normalized bill row; JSONB keeps third-party schema drift outside the domain.';
COMMENT ON COLUMN pay_recon.payment_bill.raw_payload_sha256 IS
    'Content digest used for auditing raw payload drift.';
COMMENT ON COLUMN pay_recon.payment_bill.created_at IS
    'Creation timestamp written by the service.';
COMMENT ON COLUMN pay_recon.payment_bill.updated_at IS
    'Last update timestamp.';
COMMENT ON COLUMN pay_recon.payment_bill.version IS
    'Optimistic lock version used by RocketMQ Pop CAS consumers.';
COMMENT ON TABLE pay_recon.payment_cluster_lease IS
    'Short-lived cluster lease table used to prevent duplicate scheduled pulls.';

RESET ROLE;

GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE pay_recon.payment_bill TO pay_info_app;
GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE pay_recon.payment_cluster_lease TO pay_info_app;
GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA pay_recon TO pay_info_app;

ALTER DEFAULT PRIVILEGES FOR ROLE pay_info_owner IN SCHEMA pay_recon
    GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO pay_info_app;
