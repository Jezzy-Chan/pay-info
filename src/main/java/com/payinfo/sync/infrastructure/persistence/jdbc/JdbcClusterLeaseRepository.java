package com.payinfo.sync.infrastructure.persistence.jdbc;

import com.payinfo.sync.application.port.outbound.ClusterLeasePort;
import com.payinfo.sync.infrastructure.config.PaymentBillProperties;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.lang.management.ManagementFactory;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

@Repository
public class JdbcClusterLeaseRepository implements ClusterLeasePort {

    private final JdbcTemplate jdbcTemplate;
    private final Clock clock;
    private final String ownerId;
    private final String tableName;

    public JdbcClusterLeaseRepository(
            @Qualifier("mysqlJdbcTemplate") JdbcTemplate jdbcTemplate,
            Clock clock,
            PaymentBillProperties properties
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.clock = clock;
        this.ownerId = resolveOwnerId(properties.getCluster().getInstanceId());
        this.tableName = resolveSafeIdentifier(properties.getCluster().getLeaseTableName());
    }

    /**
     * Acquires a lease using MySQL's row lock semantics without holding a JVM lock.
     *
     * @param leaseName globally unique lease name
     * @param ttl lease time to live
     * @return true when this node owns the lease
     */
    @Override
    public boolean tryAcquire(String leaseName, Duration ttl) {
        String normalizedLeaseName = normalizeLeaseName(leaseName);
        Duration effectiveTtl = ttl == null || ttl.compareTo(Duration.ofSeconds(1)) < 0
                ? Duration.ofMinutes(30)
                : ttl;
        Instant now = Instant.now(clock);
        Instant lockedUntil = now.plus(effectiveTtl);
        Timestamp nowTimestamp = Timestamp.from(now);
        Timestamp lockedUntilTimestamp = Timestamp.from(lockedUntil);

        int updated = jdbcTemplate.update(
                "update " + tableName + " set owner_id = ?, locked_until = ?, updated_at = ? "
                        + "where lease_name = ? and locked_until < ?",
                ownerId,
                lockedUntilTimestamp,
                nowTimestamp,
                normalizedLeaseName,
                nowTimestamp
        );
        if (updated == 1) {
            return true;
        }
        try {
            jdbcTemplate.update(
                    "insert into " + tableName + " (lease_name, owner_id, locked_until, created_at, updated_at) "
                            + "values (?, ?, ?, ?, ?)",
                    normalizedLeaseName,
                    ownerId,
                    lockedUntilTimestamp,
                    nowTimestamp,
                    nowTimestamp
            );
            return true;
        } catch (DuplicateKeyException ex) {
            return false;
        }
    }

    private static String normalizeLeaseName(String leaseName) {
        if (leaseName == null || leaseName.isBlank()) {
            throw new IllegalArgumentException("leaseName must not be blank.");
        }
        String normalized = leaseName.trim();
        if (normalized.length() > 191) {
            throw new IllegalArgumentException("leaseName exceeds max length.");
        }
        return normalized;
    }

    private static String resolveSafeIdentifier(String configuredTableName) {
        String tableName = configuredTableName == null || configuredTableName.isBlank()
                ? "payment_cluster_lease"
                : configuredTableName.trim();
        for (int index = 0; index < tableName.length(); index++) {
            char ch = tableName.charAt(index);
            boolean safe = (ch >= 'a' && ch <= 'z')
                    || (ch >= 'A' && ch <= 'Z')
                    || (ch >= '0' && ch <= '9')
                    || ch == '_';
            if (!safe) {
                throw new IllegalStateException("cluster lease table name contains unsafe characters.");
            }
        }
        return tableName;
    }

    private static String resolveOwnerId(String configuredInstanceId) {
        if (configuredInstanceId != null && !configuredInstanceId.isBlank()) {
            return truncate(configuredInstanceId.trim(), 128);
        }
        return truncate(hostName() + ":" + ManagementFactory.getRuntimeMXBean().getName()
                + ":" + UUID.randomUUID(), 128);
    }

    private static String hostName() {
        try {
            return InetAddress.getLocalHost().getHostName();
        } catch (UnknownHostException ex) {
            return "unknown-host";
        }
    }

    private static String truncate(String value, int maxLength) {
        return value.length() <= maxLength ? value : value.substring(0, maxLength);
    }
}
