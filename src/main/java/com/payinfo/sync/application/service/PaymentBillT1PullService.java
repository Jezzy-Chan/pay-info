package com.payinfo.sync.application.service;

import com.payinfo.sync.application.command.PullPaymentBillCommand;
import com.payinfo.sync.application.dto.PaymentBillFile;
import com.payinfo.sync.application.dto.PaymentBillIngestionResult;
import com.payinfo.sync.application.port.outbound.PaymentBillFilePullPort;
import com.payinfo.sync.application.port.outbound.PaymentBillIngestionPort;
import com.payinfo.sync.application.tenant.TenantContext;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.List;
import java.util.Objects;

@Service
public class PaymentBillT1PullService {

    private final List<PaymentBillFilePullPort> pullPorts;
    private final PaymentBillIngestionPort ingestionPort;

    public PaymentBillT1PullService(
            List<PaymentBillFilePullPort> pullPorts,
            PaymentBillIngestionPort ingestionPort
    ) {
        this.pullPorts = List.copyOf(pullPorts);
        this.ingestionPort = ingestionPort;
    }

    /**
     * Pulls and ingests one tenant/channel/day bill file.
     *
     * @param command tenant-scoped T+1 bill pull command
     * @return streaming ingestion result
     */
    public PaymentBillIngestionResult pullAndIngest(PullPaymentBillCommand command) {
        Objects.requireNonNull(command, "command");
        TenantContext.requireMatching(command.tenantId());
        PaymentBillFilePullPort pullPort = pullPorts.stream()
                .filter(port -> port.supports(command.channel()))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("No payment bill adapter for channel " + command.channel()));
        try (PaymentBillFile billFile = pullPort.pull(command)) {
            PaymentBillIngestionResult result = ingestionPort.ingest(
                    command.tenantId(),
                    command.sourceAccount(),
                    command.channel(),
                    command.tradeDate(),
                    billFile.inputStream()
            );
            billFile.validateAfterRead();
            return result;
        } catch (IOException ex) {
            throw new IllegalStateException("Payment bill file close failed.", ex);
        }
    }
}
