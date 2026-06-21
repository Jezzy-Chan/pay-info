package com.payinfo.sync.infrastructure.persistence.jdbc;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.payinfo.sync.application.port.outbound.PaymentBillRepositoryPort;
import com.payinfo.sync.application.tenant.TenantContext;
import com.payinfo.sync.domain.model.bill.PaymentBill;
import com.payinfo.sync.domain.model.bill.PaymentBillStatus;
import com.payinfo.sync.domain.model.payment.PaymentChannel;
import com.payinfo.sync.domain.model.payment.RawPayload;
import com.payinfo.sync.infrastructure.config.JdbcDataSourceConfig.PostgresqlJdbcAccess;
import com.payinfo.sync.infrastructure.config.PaymentBillProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.BatchUpdateException;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class PaymentBillJdbcRepository implements PaymentBillRepositoryPort {

    private static final Logger LOGGER = LoggerFactory.getLogger(PaymentBillJdbcRepository.class);
    private static final String INSERT_COLUMNS = """
            (
                id, tenant_id, source_account, trade_date, channel, gateway_trade_no, merchant_order_no,
                payer, paid_at, paid_amount, currency_code, bill_status, remark,
                raw_payload, raw_payload_sha256, created_at, updated_at, version
            )
            """;

    private final PaymentBillJdbcStore mysqlStore;
    private final PaymentBillJdbcStore postgresqlMirrorStore;

    public PaymentBillJdbcRepository(
            @Qualifier("mysqlJdbcTemplate") JdbcTemplate mysqlJdbcTemplate,
            @Qualifier("mysqlNamedParameterJdbcTemplate") NamedParameterJdbcTemplate mysqlNamedJdbcTemplate,
            ObjectMapper objectMapper,
            PaymentBillProperties properties,
            ObjectProvider<PostgresqlJdbcAccess> postgresqlJdbcAccessProvider
    ) {
        this.mysqlStore = new PaymentBillJdbcStore(
                DatabaseDialect.MYSQL,
                mysqlJdbcTemplate,
                mysqlNamedJdbcTemplate,
                objectMapper,
                resolveTableName(properties.getPersistence().getTableName(), "payment_bill")
        );
        PostgresqlJdbcAccess postgresqlJdbcAccess = postgresqlJdbcAccessProvider.getIfAvailable();
        this.postgresqlMirrorStore = postgresqlJdbcAccess == null ? null : new PaymentBillJdbcStore(
                DatabaseDialect.POSTGRESQL,
                postgresqlJdbcAccess.jdbcTemplate(),
                postgresqlJdbcAccess.namedJdbcTemplate(),
                objectMapper,
                resolveTableName(properties.getPersistence().getPostgresqlTableName(), "pay_recon.payment_bill")
        );
    }

    /**
     * Inserts one bounded batch into MySQL first and mirrors it into PostgreSQL when enabled.
     *
     * @param bills parsed payment bills
     * @return MySQL inserted row count, excluding duplicate identities
     */
    @Override
    public int saveAllIdempotently(List<PaymentBill> bills) {
        requireTenantBoundary(bills);
        int mysqlInserted = mysqlStore.insertBatchWithConflictFallback(bills);
        if (postgresqlMirrorStore != null) {
            try {
                // 主库成功后必须让镜像失败显性化，避免双写缺口被静默吞掉。
                int postgresqlInserted = postgresqlMirrorStore.insertBatchWithConflictFallback(bills);
                if (postgresqlInserted < mysqlInserted) {
                    LOGGER.info("PostgreSQL mirror inserted fewer rows than MySQL, likely due to prior retry idempotency. mysqlInserted={}, postgresqlInserted={}",
                            mysqlInserted, postgresqlInserted);
                }
            } catch (RuntimeException ex) {
                throw new IllegalStateException("PostgreSQL mirror insert failed after MySQL primary write.", ex);
            }
        }
        return mysqlInserted;
    }

    /**
     * Reads one bill by the database idempotency identity from the MySQL primary store.
     *
     * @param tenantId tenant id
     * @param sourceAccount payment account alias
     * @param tradeDate trade date partition key
     * @param channel payment channel
     * @param gatewayTradeNo gateway transaction number
     * @return matching payment bill
     */
    @Override
    public Optional<PaymentBill> findByIdentity(
            String tenantId,
            String sourceAccount,
            LocalDate tradeDate,
            PaymentChannel channel,
            String gatewayTradeNo
    ) {
        TenantContext.requireMatching(tenantId);
        return mysqlStore.findByIdentity(tenantId, sourceAccount, tradeDate, channel, gatewayTradeNo);
    }

    /**
     * Saves the aggregate terminal transition into MySQL and PostgreSQL projection when enabled.
     *
     * @param bill aggregate after domain transition
     * @param expectedVersion database version read before the domain transition
     * @return true when primary storage accepted the transition
     */
    @Override
    public boolean saveTerminalTransition(PaymentBill bill, long expectedVersion) {
        TenantContext.requireMatching(bill.tenantId());
        PaymentBillStatus targetStatus = bill.status();
        Instant updatedAt = bill.updatedAt();
        boolean updated = mysqlStore.casMoveFromInit(bill, expectedVersion, targetStatus, updatedAt);
        if (updated && postgresqlMirrorStore != null) {
            try {
                // 镜像库必须跟随终态，避免重试 ACK 后 PostgreSQL 仍停留在 INIT。
                boolean mirrored = postgresqlMirrorStore.casMoveFromInit(bill, expectedVersion, targetStatus, updatedAt);
                if (!mirrored) {
                    int synchronizedRows = postgresqlMirrorStore.synchronizeTerminalState(bill, targetStatus, updatedAt);
                    if (synchronizedRows == 0) {
                        LOGGER.warn("PostgreSQL mirror CAS did not update any row. tenant={}, sourceAccount={}, channel={}, gatewayTradeNo={}",
                                bill.tenantId(), bill.sourceAccount(), bill.channel(), bill.gatewayTradeNo());
                    }
                }
            } catch (RuntimeException ex) {
                throw new IllegalStateException("PostgreSQL mirror CAS update failed after MySQL primary state change.", ex);
            }
        }
        return updated;
    }

    /**
     * Repairs PostgreSQL terminal state when MySQL is already terminal.
     *
     * @param bill MySQL primary aggregate that is no longer INIT
     */
    @Override
    public void ensureTerminalState(PaymentBill bill) {
        TenantContext.requireMatching(bill.tenantId());
        if (postgresqlMirrorStore == null || bill.status() == PaymentBillStatus.INIT) {
            return;
        }
        try {
            int synchronizedRows = postgresqlMirrorStore.synchronizeTerminalState(bill, bill.status(), bill.updatedAt());
            if (synchronizedRows == 0) {
                LOGGER.warn("PostgreSQL mirror terminal-state repair did not update any row. tenant={}, sourceAccount={}, channel={}, gatewayTradeNo={}",
                        bill.tenantId(), bill.sourceAccount(), bill.channel(), bill.gatewayTradeNo());
            }
        } catch (RuntimeException ex) {
            throw new IllegalStateException("PostgreSQL mirror terminal-state repair failed.", ex);
        }
    }

    private static void requireTenantBoundary(List<PaymentBill> bills) {
        if (bills.isEmpty()) {
            return;
        }
        String tenantId = bills.get(0).tenantId();
        TenantContext.requireMatching(tenantId);
        for (PaymentBill bill : bills) {
            if (!tenantId.equals(bill.tenantId())) {
                throw new IllegalStateException("Payment bill batch contains multiple tenants.");
            }
        }
    }

    private static String resolveTableName(String configuredTableName, String defaultTableName) {
        String tableName = configuredTableName;
        if (tableName == null || tableName.isBlank()) {
            tableName = defaultTableName;
        }
        tableName = tableName.trim();
        if (!isSafeSqlIdentifierPath(tableName)) {
            throw new IllegalStateException("payment bill table name contains unsafe characters.");
        }
        return tableName;
    }

    private static boolean isSafeSqlIdentifierPath(String tableName) {
        String[] parts = tableName.split("\\.");
        if (parts.length == 0 || parts.length > 2) {
            return false;
        }
        for (String part : parts) {
            if (part.isBlank()) {
                return false;
            }
            for (int index = 0; index < part.length(); index++) {
                char ch = part.charAt(index);
                boolean valid = (ch >= 'a' && ch <= 'z')
                        || (ch >= 'A' && ch <= 'Z')
                        || (ch >= '0' && ch <= '9')
                        || ch == '_';
                if (!valid) {
                    return false;
                }
            }
        }
        return true;
    }

    private enum DatabaseDialect {
        MYSQL,
        POSTGRESQL
    }

    private static final class PaymentBillJdbcStore {

        private final DatabaseDialect dialect;
        private final JdbcTemplate jdbcTemplate;
        private final NamedParameterJdbcTemplate namedJdbcTemplate;
        private final ObjectMapper objectMapper;
        private final String insertSql;
        private final String singleRowConflictSafeInsertSql;
        private final String findByIdentitySql;
        private final String casStatusSql;
        private final String synchronizeTerminalStateSql;

        private PaymentBillJdbcStore(
                DatabaseDialect dialect,
                JdbcTemplate jdbcTemplate,
                NamedParameterJdbcTemplate namedJdbcTemplate,
                ObjectMapper objectMapper,
                String tableName
        ) {
            this.dialect = dialect;
            this.jdbcTemplate = jdbcTemplate;
            this.namedJdbcTemplate = namedJdbcTemplate;
            this.objectMapper = objectMapper;
            this.insertSql = buildInsertSql(tableName, dialect, false);
            this.singleRowConflictSafeInsertSql = buildInsertSql(tableName, dialect, true);
            this.findByIdentitySql = buildFindByIdentitySql(tableName, dialect);
            this.casStatusSql = buildCasStatusSql(tableName);
            this.synchronizeTerminalStateSql = buildSynchronizeTerminalStateSql(tableName);
        }

        private int insertBatchWithConflictFallback(List<PaymentBill> bills) {
            if (bills.isEmpty()) {
                return 0;
            }
            try {
                int[] affectedRows = jdbcTemplate.batchUpdate(insertSql, new BatchPreparedStatementSetter() {
                    @Override
                    public void setValues(PreparedStatement ps, int index) throws java.sql.SQLException {
                        bind(ps, bills.get(index));
                    }

                    @Override
                    public int getBatchSize() {
                        return bills.size();
                    }
                });
                return positiveCount(affectedRows);
            } catch (DataAccessException ex) {
                if (!containsBatchUpdateException(ex) && !containsDuplicateKeyException(ex)) {
                    throw ex;
                }
                LOGGER.warn("Payment bill batch insert degraded to single-row idempotent insert. dialect={}, batchSize={}",
                        dialect, bills.size());
                int inserted = 0;
                for (PaymentBill bill : bills) {
                    inserted += insertOneAfterBatchFailure(bill);
                }
                return inserted;
            }
        }

        private Optional<PaymentBill> findByIdentity(
                String tenantId,
                String sourceAccount,
                LocalDate tradeDate,
                PaymentChannel channel,
                String gatewayTradeNo
        ) {
            List<PaymentBill> bills = namedJdbcTemplate.query(
                    findByIdentitySql,
                    new MapSqlParameterSource()
                            .addValue("tenantId", tenantId)
                            .addValue("sourceAccount", sourceAccount)
                            .addValue("tradeDate", tradeDate)
                            .addValue("channel", channel.name())
                            .addValue("gatewayTradeNo", gatewayTradeNo),
                    (rs, rowNum) -> PaymentBill.rehydrate(
                            UUID.fromString(rs.getString("id")),
                            rs.getString("tenant_id"),
                            rs.getString("source_account"),
                            rs.getObject("trade_date", LocalDate.class),
                            PaymentChannel.valueOf(rs.getString("channel")),
                            rs.getString("gateway_trade_no"),
                            rs.getString("merchant_order_no"),
                            rs.getString("payer"),
                            rs.getTimestamp("paid_at").toInstant(),
                            rs.getBigDecimal("paid_amount"),
                            rs.getString("currency_code"),
                            PaymentBillStatus.valueOf(rs.getString("bill_status")),
                            rs.getString("remark"),
                            new RawPayload(rs.getString("raw_payload"), rs.getString("raw_payload_sha256")),
                            rs.getTimestamp("created_at").toInstant(),
                            rs.getTimestamp("updated_at").toInstant(),
                            rs.getLong("version")
                    )
            );
            return bills.stream().findFirst();
        }

        private boolean casMoveFromInit(
                PaymentBill bill,
                long expectedVersion,
                PaymentBillStatus targetStatus,
                Instant updatedAt
        ) {
            int affectedRows = namedJdbcTemplate.update(
                    casStatusSql,
                    identityParameters(bill)
                            .addValue("targetStatus", targetStatus.name())
                            .addValue("updatedAt", Timestamp.from(updatedAt))
                            .addValue("expectedVersion", expectedVersion)
            );
            return affectedRows == 1;
        }

        private int synchronizeTerminalState(
                PaymentBill bill,
                PaymentBillStatus targetStatus,
                Instant updatedAt
        ) {
            return namedJdbcTemplate.update(
                    synchronizeTerminalStateSql,
                    identityParameters(bill)
                            .addValue("targetStatus", targetStatus.name())
                            .addValue("updatedAt", Timestamp.from(updatedAt))
                            .addValue("version", bill.version())
            );
        }

        private MapSqlParameterSource identityParameters(PaymentBill bill) {
            return new MapSqlParameterSource()
                    .addValue("tradeDate", bill.tradeDate())
                    .addValue("id", jdbcId(bill.id()))
                    .addValue("tenantId", bill.tenantId())
                    .addValue("sourceAccount", bill.sourceAccount());
        }

        private void bind(PreparedStatement ps, PaymentBill bill) throws java.sql.SQLException {
            setId(ps, 1, bill.id());
            ps.setString(2, bill.tenantId());
            ps.setString(3, bill.sourceAccount());
            ps.setObject(4, bill.tradeDate());
            ps.setString(5, bill.channel().name());
            ps.setString(6, bill.gatewayTradeNo());
            ps.setString(7, bill.merchantOrderNo());
            ps.setString(8, bill.payer());
            ps.setTimestamp(9, Timestamp.from(bill.paidAt()));
            ps.setBigDecimal(10, bill.paidAmount());
            ps.setString(11, bill.currencyCode());
            ps.setString(12, bill.status().name());
            ps.setString(13, bill.remark());
            ps.setString(14, rawPayloadJson(bill));
            ps.setString(15, bill.rawPayload().sha256Hex());
            ps.setTimestamp(16, Timestamp.from(bill.createdAt()));
            ps.setTimestamp(17, Timestamp.from(bill.updatedAt()));
            ps.setLong(18, bill.version());
        }

        private Object jdbcId(UUID id) {
            return dialect == DatabaseDialect.POSTGRESQL ? id : id.toString();
        }

        private void setId(PreparedStatement ps, int index, UUID id) throws java.sql.SQLException {
            if (dialect == DatabaseDialect.POSTGRESQL) {
                ps.setObject(index, id);
            } else {
                ps.setString(index, id.toString());
            }
        }

        private String rawPayloadJson(PaymentBill bill) {
            try {
                return objectMapper.writeValueAsString(objectMapper.readTree(bill.rawPayload().json()));
            } catch (JsonProcessingException ex) {
                throw new IllegalStateException("Payment bill raw payload is not valid JSON.", ex);
            }
        }

        private int insertOneAfterBatchFailure(PaymentBill bill) {
            try {
                String sql = dialect == DatabaseDialect.POSTGRESQL ? singleRowConflictSafeInsertSql : insertSql;
                return jdbcTemplate.update(sql, ps -> bind(ps, bill));
            } catch (DuplicateKeyException ex) {
                return 0;
            }
        }

        private static String buildInsertSql(String tableName, DatabaseDialect dialect, boolean conflictSafe) {
            String rawPayloadPlaceholder = dialect == DatabaseDialect.POSTGRESQL ? "?::jsonb" : "?";
            String sql = "insert into " + tableName + " " + INSERT_COLUMNS
                    + " values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, "
                    + rawPayloadPlaceholder
                    + ", ?, ?, ?, ?)";
            if (conflictSafe && dialect == DatabaseDialect.POSTGRESQL) {
                return sql + " on conflict (trade_date, tenant_id, source_account, channel, gateway_trade_no) do nothing";
            }
            return sql;
        }

        private static String buildFindByIdentitySql(String tableName, DatabaseDialect dialect) {
            String rawPayloadProjection = dialect == DatabaseDialect.POSTGRESQL
                    ? "raw_payload::text as raw_payload"
                    : "cast(raw_payload as char) as raw_payload";
            return """
                    select id, tenant_id, source_account, trade_date, channel, gateway_trade_no, merchant_order_no,
                           payer, paid_at, paid_amount, currency_code, bill_status, remark,
                           %s, raw_payload_sha256, created_at, updated_at, version
                    from %s
                    where tenant_id = :tenantId
                      and source_account = :sourceAccount
                      and trade_date = :tradeDate
                      and channel = :channel
                      and gateway_trade_no = :gatewayTradeNo
                    """.formatted(rawPayloadProjection, tableName);
        }

        private static String buildCasStatusSql(String tableName) {
            return """
                    update %s
                    set bill_status = :targetStatus,
                        updated_at = :updatedAt,
                        version = version + 1
                    where trade_date = :tradeDate
                      and id = :id
                      and tenant_id = :tenantId
                      and source_account = :sourceAccount
                      and bill_status = 'INIT'
                      and version = :expectedVersion
                    """.formatted(tableName);
        }

        private static String buildSynchronizeTerminalStateSql(String tableName) {
            return """
                    update %s
                    set bill_status = :targetStatus,
                        updated_at = :updatedAt,
                        version = case when version < :version then :version else version end
                    where trade_date = :tradeDate
                      and id = :id
                      and tenant_id = :tenantId
                      and source_account = :sourceAccount
                    """.formatted(tableName);
        }

        private static boolean containsBatchUpdateException(Throwable ex) {
            Throwable current = ex;
            while (current != null) {
                if (current instanceof BatchUpdateException) {
                    return true;
                }
                current = current.getCause();
            }
            return false;
        }

        private static boolean containsDuplicateKeyException(Throwable ex) {
            Throwable current = ex;
            while (current != null) {
                if (current instanceof DuplicateKeyException) {
                    return true;
                }
                current = current.getCause();
            }
            return false;
        }

        private static int positiveCount(int[] affectedRows) {
            int count = 0;
            for (int affectedRow : affectedRows) {
                if (affectedRow > 0) {
                    count += affectedRow;
                } else if (affectedRow == Statement.SUCCESS_NO_INFO) {
                    count++;
                }
            }
            return count;
        }
    }
}
