-- MySQL 8.0+ bootstrap script for the payment bill reconciliation service.
-- Run this script as a privileged DBA/root account before starting the application.
-- Replace the sample passwords before executing in any shared or production environment.

CREATE DATABASE IF NOT EXISTS `pay_info`
    DEFAULT CHARACTER SET utf8mb4
    DEFAULT COLLATE utf8mb4_0900_ai_ci;

CREATE USER IF NOT EXISTS 'pay_info_owner'@'%' IDENTIFIED BY 'ChangeMe_Owner_2026!';
CREATE USER IF NOT EXISTS 'pay_info_app'@'%' IDENTIFIED BY 'ChangeMe_App_2026!';

GRANT ALL PRIVILEGES ON `pay_info`.* TO 'pay_info_owner'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `pay_info`.* TO 'pay_info_app'@'%';

FLUSH PRIVILEGES;

USE `pay_info`;

CREATE TABLE IF NOT EXISTS payment_bill (
    id char(36) NOT NULL COMMENT 'Aggregate id; kept inside every partition primary key.',
    tenant_id varchar(64) NOT NULL COMMENT 'SaaS tenant boundary; every read/write must carry it.',
    source_account varchar(64) NOT NULL COMMENT 'Payment account alias that produced this bill, e.g. default/second/third.',
    trade_date date NOT NULL COMMENT 'Range partition key based on platform-local trade date.',
    channel varchar(32) NOT NULL COMMENT 'Normalized payment channel: WECHAT_PAY, ALIPAY, HUIFU.',
    gateway_trade_no varchar(128) NOT NULL COMMENT 'Gateway transaction number for idempotency.',
    merchant_order_no varchar(128) NULL COMMENT 'Merchant order number from the platform bill row.',
    payer varchar(128) NULL COMMENT 'Payment customer identifier when the platform exposes it.',
    paid_at timestamp(3) NOT NULL COMMENT 'Payment completion time normalized by the ACL parser.',
    paid_amount decimal(19, 4) NOT NULL COMMENT 'Positive payment amount after channel-specific normalization.',
    currency_code char(3) NOT NULL COMMENT 'ISO-4217 currency code.',
    bill_status varchar(32) NOT NULL COMMENT 'INIT -> PROCESSED/IGNORED one-way state machine.',
    remark varchar(512) NULL COMMENT 'Bounded remark copied from platform bill files.',
    raw_payload json NOT NULL COMMENT 'Original normalized bill row; JSON keeps third-party schema drift outside the domain.',
    raw_payload_sha256 char(64) NOT NULL COMMENT 'Content digest used for auditing raw payload drift.',
    created_at timestamp(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT 'Creation timestamp written by the service.',
    updated_at timestamp(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT 'Last update timestamp.',
    version bigint NOT NULL DEFAULT 0 COMMENT 'Optimistic lock version used by CAS RocketMQ consumers.',
    PRIMARY KEY (trade_date, id),
    UNIQUE KEY uk_payment_bill_trade_tenant_source_channel_gateway
        (trade_date, tenant_id, source_account, channel, gateway_trade_no),
    KEY idx_payment_bill_tenant_status_trade_date (tenant_id, bill_status, trade_date),
    KEY idx_payment_bill_source_account_trade_date (source_account, trade_date),
    KEY idx_payment_bill_channel_trade_date (channel, trade_date),
    CONSTRAINT ck_payment_bill_amount_positive CHECK (paid_amount > 0),
    CONSTRAINT ck_payment_bill_currency CHECK (currency_code REGEXP '^[A-Z]{3}$'),
    CONSTRAINT ck_payment_bill_status CHECK (bill_status IN ('INIT', 'PROCESSED', 'IGNORED')),
    CONSTRAINT ck_payment_bill_raw_payload_object CHECK (JSON_TYPE(raw_payload) = 'OBJECT'),
    CONSTRAINT ck_payment_bill_payload_sha CHECK (raw_payload_sha256 REGEXP '^[0-9a-f]{64}$'),
    CONSTRAINT ck_payment_bill_version_non_negative CHECK (version >= 0)
) ENGINE=InnoDB
  DEFAULT CHARSET=utf8mb4
  COLLATE=utf8mb4_0900_ai_ci
  COMMENT='Partitioned neutral payment bill aggregate for T+1 reconciliation.'
  PARTITION BY RANGE COLUMNS(trade_date) (
    PARTITION p2024 VALUES LESS THAN ('2025-01-01'),
    PARTITION p2025 VALUES LESS THAN ('2026-01-01'),
    PARTITION p2026 VALUES LESS THAN ('2027-01-01'),
    PARTITION p2027 VALUES LESS THAN ('2028-01-01'),
    PARTITION p2028 VALUES LESS THAN ('2029-01-01'),
    PARTITION p2029 VALUES LESS THAN ('2030-01-01'),
    PARTITION p2030 VALUES LESS THAN ('2031-01-01'),
    PARTITION pmax VALUES LESS THAN (MAXVALUE)
  );

CREATE TABLE IF NOT EXISTS payment_cluster_lease (
    lease_name varchar(191) NOT NULL COMMENT 'Globally unique cluster lease name.',
    owner_id varchar(128) NOT NULL COMMENT 'Runtime instance that currently owns this lease.',
    locked_until timestamp(3) NOT NULL COMMENT 'Lease expiry timestamp; expired leases can be stolen.',
    created_at timestamp(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT 'Lease creation timestamp.',
    updated_at timestamp(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT 'Last lease owner update timestamp.',
    PRIMARY KEY (lease_name),
    KEY idx_payment_cluster_lease_locked_until (locked_until)
) ENGINE=InnoDB
  DEFAULT CHARSET=utf8mb4
  COLLATE=utf8mb4_0900_ai_ci
  COMMENT='Short-lived cluster lease table used to prevent duplicate scheduled pulls.';

-- Keep the runtime account least-privileged after DBA-owned DDL has been created.
GRANT SELECT, INSERT, UPDATE, DELETE ON `pay_info`.payment_bill TO 'pay_info_app'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `pay_info`.payment_cluster_lease TO 'pay_info_app'@'%';
FLUSH PRIVILEGES;
