package com.payinfo.sync.domain.shared;

public final class DomainInvariantViolationException extends RuntimeException {

    /**
     * Creates an exception for a violated aggregate invariant.
     *
     * @param message stable diagnostic message that does not leak raw third-party payloads
     */
    public DomainInvariantViolationException(String message) {
        super(message);
    }
}
