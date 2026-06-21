ALTER TABLE payment_bill
    ADD COLUMN source_account varchar(64) NOT NULL DEFAULT 'default'
        COMMENT 'Payment account alias that produced this bill, e.g. default/second/third.'
        AFTER tenant_id;

ALTER TABLE payment_bill
    DROP INDEX uk_payment_bill_trade_channel_gateway;

ALTER TABLE payment_bill
    ADD UNIQUE KEY uk_payment_bill_trade_tenant_source_channel_gateway
        (trade_date, tenant_id, source_account, channel, gateway_trade_no);

ALTER TABLE payment_bill
    ADD KEY idx_payment_bill_source_account_trade_date (source_account, trade_date);

ALTER TABLE payment_bill
    ADD KEY idx_payment_bill_channel_trade_date (channel, trade_date);
