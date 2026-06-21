package com.payinfo.sync.application.tenant;

import com.payinfo.sync.domain.model.tenant.TenantId;

import java.util.Objects;
import java.util.Optional;

public final class TenantContext {

    private static final ThreadLocal<TenantId> CURRENT_TENANT = new ThreadLocal<>();

    private TenantContext() {
    }

    /**
     * Returns the tenant bound to the current execution thread.
     *
     * @return optional current tenant identifier
     */
    public static Optional<TenantId> current() {
        return Optional.ofNullable(CURRENT_TENANT.get());
    }

    /**
     * Returns the current tenant and fails fast when a tenant-scoped path forgot to bind it.
     *
     * @return current tenant identifier
     */
    public static TenantId requireCurrent() {
        TenantId tenantId = CURRENT_TENANT.get();
        if (tenantId == null) {
            throw new IllegalStateException("TenantContext is required for tenant-scoped operations.");
        }
        return tenantId;
    }

    /**
     * Verifies that a tenant-scoped operation cannot silently cross the current tenant boundary.
     *
     * @param tenantId tenant identifier carried by the command, message, or aggregate
     * @return normalized tenant identifier
     */
    public static TenantId requireMatching(String tenantId) {
        TenantId expectedTenant = requireCurrent();
        TenantId actualTenant = TenantId.of(tenantId);
        if (!expectedTenant.equals(actualTenant)) {
            throw new IllegalStateException("TenantContext does not match tenant-scoped operation.");
        }
        return actualTenant;
    }

    /**
     * Binds a tenant for the current execution scope.
     *
     * @param tenantId tenant identifier that owns all downstream reads and writes
     * @return closeable scope that restores the previous tenant when closed
     */
    public static Scope bind(TenantId tenantId) {
        TenantId previousTenant = CURRENT_TENANT.get();
        CURRENT_TENANT.set(Objects.requireNonNull(tenantId, "tenantId"));
        return new Scope(previousTenant);
    }

    public static final class Scope implements AutoCloseable {

        private final TenantId previousTenant;
        private boolean closed;

        private Scope(TenantId previousTenant) {
            this.previousTenant = previousTenant;
        }

        @Override
        public void close() {
            if (closed) {
                return;
            }
            if (previousTenant == null) {
                CURRENT_TENANT.remove();
            } else {
                CURRENT_TENANT.set(previousTenant);
            }
            closed = true;
        }
    }
}
