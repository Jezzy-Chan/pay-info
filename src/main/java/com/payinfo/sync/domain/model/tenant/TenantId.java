package com.payinfo.sync.domain.model.tenant;

import com.payinfo.sync.domain.shared.DomainInvariantViolationException;

public record TenantId(String value) {

    private static final int MAX_LENGTH = 64;

    public TenantId {
        if (value == null || value.isBlank()) {
            throw new DomainInvariantViolationException("TenantId must not be blank.");
        }
        value = value.trim();
        if (value.length() > MAX_LENGTH) {
            throw new DomainInvariantViolationException("TenantId exceeds max length.");
        }
    }

    /**
     * Creates a tenant identifier from a caller supplied value.
     *
     * @param value tenant identifier from the authenticated request context
     * @return validated tenant identifier
     */
    public static TenantId of(String value) {
        return new TenantId(value);
    }

    /**
     * Normalizes a tenant identifier for commands, messages, and persistence identities.
     *
     * @param value tenant identifier
     * @return normalized tenant identifier value
     */
    public static String normalizeValue(String value) {
        return of(value).value();
    }
}
