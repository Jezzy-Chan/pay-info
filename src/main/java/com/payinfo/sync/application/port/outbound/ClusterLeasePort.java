package com.payinfo.sync.application.port.outbound;

import java.time.Duration;

public interface ClusterLeasePort {

    /**
     * Tries to acquire a short-lived cluster lease.
     *
     * @param leaseName globally unique lease name
     * @param ttl lease time to live
     * @return true when this node owns the lease
     */
    boolean tryAcquire(String leaseName, Duration ttl);
}
