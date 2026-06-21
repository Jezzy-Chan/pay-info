package com.payinfo.sync.domain.model.payment;

import com.payinfo.sync.domain.shared.DomainInvariantViolationException;

/**
 * Payment account alias inside one tenant.
 */
public record SourceAccount(String value) {

    public static final String DEFAULT_VALUE = "default";
    private static final int MAX_LENGTH = 64;

    public SourceAccount {
        value = normalize(value);
    }

    /**
     * Creates a source account alias with domain validation.
     *
     * @param value payment account alias
     * @return source account value object
     */
    public static SourceAccount of(String value) {
        return new SourceAccount(value);
    }

    /**
     * Normalizes an account alias for persistence and messages.
     *
     * @param value payment account alias
     * @return normalized account alias
     */
    public static String normalizeValue(String value) {
        return of(value).value();
    }

    /**
     * Returns whether this alias points to the default configured payment account.
     *
     * @return true for the default account alias
     */
    public boolean isDefault() {
        return DEFAULT_VALUE.equals(value) || "primary".equals(value);
    }

    private static String normalize(String value) {
        String normalized = value == null || value.isBlank() ? DEFAULT_VALUE : value.trim();
        if (normalized.length() > MAX_LENGTH) {
            throw new DomainInvariantViolationException("SourceAccount exceeds max length.");
        }
        for (int index = 0; index < normalized.length(); index++) {
            char ch = normalized.charAt(index);
            boolean safe = (ch >= 'a' && ch <= 'z')
                    || (ch >= 'A' && ch <= 'Z')
                    || (ch >= '0' && ch <= '9')
                    || ch == '_'
                    || ch == '-';
            if (!safe) {
                throw new DomainInvariantViolationException("SourceAccount contains unsafe characters.");
            }
        }
        return normalized;
    }
}
