package com.payinfo.sync.infrastructure.adapter.payment.bill;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.payinfo.sync.application.dto.PaymentBillIngestionResult;
import com.payinfo.sync.application.port.outbound.PaymentBillProcessMessagePort;
import com.payinfo.sync.application.port.outbound.PaymentBillRepositoryPort;
import com.payinfo.sync.application.service.PaymentBillStreamingIngestionService;
import com.payinfo.sync.application.tenant.TenantContext;
import com.payinfo.sync.domain.model.bill.PaymentBill;
import com.payinfo.sync.domain.model.payment.PaymentChannel;
import com.payinfo.sync.domain.model.tenant.TenantId;
import com.payinfo.sync.infrastructure.config.PaymentBillProperties;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.zip.GZIPOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

class PaymentBillStreamingIngestionServiceTest {

    @Test
    void ingestParsesZipEntriesAndFlushesBoundedBatches() throws Exception {
        PaymentBillRepositoryPort repository = mock(PaymentBillRepositoryPort.class);
        PaymentBillProcessMessagePort messagePort = mock(PaymentBillProcessMessagePort.class);
        PaymentBillStreamingIngestionService service = service(repository, messagePort);

        PaymentBillIngestionResult result;
        try (TenantContext.Scope ignored = TenantContext.bind(TenantId.of("tenant-a"))) {
            result = service.ingest(
                    "tenant-a",
                    "wx-default",
                    PaymentChannel.WECHAT_PAY,
                    LocalDate.of(2026, 6, 12),
                    new ByteArrayInputStream(zipBytes())
            );
        }

        assertThat(result.parsedRows()).isEqualTo(2);
        assertThat(result.insertedRows()).isEqualTo(2);
        assertThat(result.ignoredRows()).isZero();
        assertThat(result.invalidRows()).isZero();
        verify(repository, times(2)).saveAllIdempotently(anyList());
        verify(messagePort, times(2)).publish(anyList());
    }

    @Test
    void ingestParsesGzipDelimitedBill() throws Exception {
        PaymentBillRepositoryPort repository = mock(PaymentBillRepositoryPort.class);
        PaymentBillProcessMessagePort messagePort = mock(PaymentBillProcessMessagePort.class);
        PaymentBillStreamingIngestionService service = service(repository, messagePort);

        PaymentBillIngestionResult result;
        try (TenantContext.Scope ignored = TenantContext.bind(TenantId.of("tenant-a"))) {
            result = service.ingest(
                    "tenant-a",
                    "wx-default",
                    PaymentChannel.WECHAT_PAY,
                    LocalDate.of(2026, 6, 12),
                    new ByteArrayInputStream(gzipBytes(billContent("TX-3,ORDER-3,88.88,2026-06-12 12:13:14,SUCCESS,payer-3,remark-3")))
            );
        }

        assertThat(result.parsedRows()).isEqualTo(1);
        assertThat(result.insertedRows()).isEqualTo(1);
        assertThat(result.invalidRows()).isZero();
        verify(repository).saveAllIdempotently(anyList());
        verify(messagePort).publish(anyList());
    }

    @Test
    void ingestParsesRawDelimitedBillReturnedBySdkAfterDecompression() {
        PaymentBillRepositoryPort repository = mock(PaymentBillRepositoryPort.class);
        PaymentBillProcessMessagePort messagePort = mock(PaymentBillProcessMessagePort.class);
        PaymentBillStreamingIngestionService service = service(repository, messagePort);

        PaymentBillIngestionResult result;
        try (TenantContext.Scope ignored = TenantContext.bind(TenantId.of("tenant-a"))) {
            result = service.ingest(
                    "tenant-a",
                    "wx-default",
                    PaymentChannel.WECHAT_PAY,
                    LocalDate.of(2026, 6, 12),
                    new ByteArrayInputStream(billContent("TX-4,ORDER-4,66.66,2026-06-12 13:14:15,SUCCESS,payer-4,remark-4")
                            .getBytes(StandardCharsets.UTF_8))
            );
        }

        assertThat(result.parsedRows()).isEqualTo(1);
        assertThat(result.insertedRows()).isEqualTo(1);
        assertThat(result.invalidRows()).isZero();
        verify(repository).saveAllIdempotently(anyList());
        verify(messagePort).publish(anyList());
    }

    @Test
    void ingestParsesAdapayUtf8CsvInsideZip() throws Exception {
        PaymentBillRepositoryPort repository = mock(PaymentBillRepositoryPort.class);
        PaymentBillProcessMessagePort messagePort = mock(PaymentBillProcessMessagePort.class);
        PaymentBillStreamingIngestionService service = service(repository, messagePort);

        PaymentBillIngestionResult result;
        try (TenantContext.Scope ignored = TenantContext.bind(TenantId.of("tenant-a"))) {
            result = service.ingest(
                    "tenant-a",
                    "adapay-main",
                    PaymentChannel.HUIFU,
                    LocalDate.of(2026, 6, 12),
                    new ByteArrayInputStream(zipBytes(
                            "adapay-bill.csv",
                            "payment_id,order_no,amount,succeed_time,trade_status,buyer_user_id,remark,currency\n"
                                    + "PAY-1,ORDER-1,99.01,2026-06-12 15:16:17,SUCCEEDED,payer-a,adapay-ok,CNY\n"
                    ))
            );
        }

        assertThat(result.parsedRows()).isEqualTo(1);
        assertThat(result.insertedRows()).isEqualTo(1);
        assertThat(result.invalidRows()).isZero();
        verify(repository).saveAllIdempotently(anyList());
        verify(messagePort).publish(anyList());
    }

    @Test
    void ingestKeepsSourceAccountOnPersistedBills() {
        PaymentBillRepositoryPort repository = mock(PaymentBillRepositoryPort.class);
        PaymentBillProcessMessagePort messagePort = mock(PaymentBillProcessMessagePort.class);
        PaymentBillStreamingIngestionService service = service(repository, messagePort);
        doAnswer(invocation -> {
            List<PaymentBill> bills = invocation.getArgument(0);
            assertThat(bills).singleElement().satisfies(bill -> assertThat(bill.sourceAccount()).isEqualTo("second"));
            return bills.size();
        }).when(repository).saveAllIdempotently(anyList());

        try (TenantContext.Scope ignored = TenantContext.bind(TenantId.of("tenant-a"))) {
            service.ingest(
                    "tenant-a",
                    "second",
                    PaymentChannel.ALIPAY,
                    LocalDate.of(2026, 6, 12),
                    new ByteArrayInputStream(alipayBillContent().getBytes(java.nio.charset.Charset.forName("GB18030")))
            );
        }

        verify(repository).saveAllIdempotently(anyList());
    }

    private static PaymentBillStreamingIngestionService service(
            PaymentBillRepositoryPort repository,
            PaymentBillProcessMessagePort messagePort
    ) {
        PaymentBillProperties properties = new PaymentBillProperties();
        properties.getIngestion().setBatchSize(1);
        doAnswer(invocation -> invocation.<List<?>>getArgument(0).size())
                .when(repository)
                .saveAllIdempotently(anyList());
        PaymentBillFileParsingAdapter parsingAdapter = new PaymentBillFileParsingAdapter(
                properties,
                new ObjectMapper(),
                Clock.fixed(Instant.parse("2026-06-13T00:00:00Z"), ZoneOffset.UTC)
        );
        return new PaymentBillStreamingIngestionService(
                parsingAdapter,
                repository,
                messagePort
        );
    }

    private static byte[] zipBytes() throws Exception {
        ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
        try (ZipOutputStream zipOutputStream = new ZipOutputStream(outputStream, StandardCharsets.UTF_8)) {
            writeEntry(zipOutputStream, "bill-1.csv", "TX-1,ORDER-1,12.34,2026-06-12 10:11:12,SUCCESS,payer-1,remark-1");
            writeEntry(zipOutputStream, "bill-2.csv", "TX-2,ORDER-2,56.78,2026-06-12 11:12:13,SUCCESS,payer-2,remark-2");
        }
        return outputStream.toByteArray();
    }

    private static byte[] zipBytes(String entryName, String content) throws Exception {
        ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
        try (ZipOutputStream zipOutputStream = new ZipOutputStream(outputStream, StandardCharsets.UTF_8)) {
            zipOutputStream.putNextEntry(new ZipEntry(entryName));
            zipOutputStream.write(content.getBytes(StandardCharsets.UTF_8));
            zipOutputStream.closeEntry();
        }
        return outputStream.toByteArray();
    }

    private static void writeEntry(ZipOutputStream zipOutputStream, String name, String row) throws Exception {
        zipOutputStream.putNextEntry(new ZipEntry(name));
        zipOutputStream.write(billContent(row).getBytes(StandardCharsets.UTF_8));
        zipOutputStream.closeEntry();
    }

    private static byte[] gzipBytes(String content) throws Exception {
        ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
        try (GZIPOutputStream gzipOutputStream = new GZIPOutputStream(outputStream)) {
            gzipOutputStream.write(content.getBytes(StandardCharsets.UTF_8));
        }
        return outputStream.toByteArray();
    }

    private static String billContent(String row) {
        return "\u5fae\u4fe1\u652f\u4ed8\u8ba2\u5355\u53f7,\u5546\u6237\u8ba2\u5355\u53f7,"
                + "\u8ba2\u5355\u91d1\u989d,\u652f\u4ed8\u5b8c\u6210\u65f6\u95f4,"
                + "\u4ea4\u6613\u72b6\u6001,\u4ed8\u6b3e\u7528\u6237,\u5907\u6ce8\n"
                + row + "\n";
    }

    private static String alipayBillContent() {
        return "\u652f\u4ed8\u5b9d\u4ea4\u6613\u53f7,\u5546\u6237\u8ba2\u5355\u53f7,"
                + "\u5546\u5bb6\u5b9e\u6536\uff08\u5143\uff09,\u4ea4\u6613\u4ed8\u6b3e\u65f6\u95f4,"
                + "\u4ea4\u6613\u72b6\u6001,\u4e70\u5bb6\u7528\u6237,\u5907\u6ce8\n"
                + "ALI-1,ORDER-ALI-1,10.01,2026-06-12 12:00:00,\u4ea4\u6613\u6210\u529f,payer-a,source-test\n";
    }
}
