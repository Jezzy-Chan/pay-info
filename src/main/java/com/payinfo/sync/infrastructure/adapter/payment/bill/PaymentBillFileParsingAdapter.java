package com.payinfo.sync.infrastructure.adapter.payment.bill;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.payinfo.sync.application.dto.PaymentBillIngestionResult;
import com.payinfo.sync.application.port.outbound.PaymentBillFileParsingPort;
import com.payinfo.sync.domain.model.bill.PaymentBill;
import com.payinfo.sync.domain.model.payment.PaymentChannel;
import com.payinfo.sync.domain.model.payment.RawPayload;
import com.payinfo.sync.infrastructure.config.PaymentBillProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoField;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

@Component
public class PaymentBillFileParsingAdapter implements PaymentBillFileParsingPort {

    private static final Logger LOGGER = LoggerFactory.getLogger(PaymentBillFileParsingAdapter.class);
    private static final ZoneId PLATFORM_ZONE = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter DATE_TIME_COMPACT = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    private static final DateTimeFormatter DATE_TIME_WITH_OPTIONAL_SECONDS = new DateTimeFormatterBuilder()
            .appendPattern("yyyy-MM-dd HH:mm")
            .optionalStart()
            .appendPattern(":ss")
            .optionalEnd()
            .parseDefaulting(ChronoField.SECOND_OF_MINUTE, 0)
            .toFormatter(Locale.ROOT);

    private final PaymentBillProperties properties;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public PaymentBillFileParsingAdapter(
            PaymentBillProperties properties,
            ObjectMapper objectMapper,
            Clock clock
    ) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    /**
     * Streams a T+1 bill file and emits parsed rows in bounded batches.
     *
     * @param tenantId tenant id
     * @param sourceAccount payment account alias that produced this bill file
     * @param channel payment channel
     * @param tradeDate T+1 source trade date and database partition key
     * @param billInputStream zip, gzip, or delimited bill stream
     * @param batchSink application-owned batch sink
     * @return ingestion result
     */
    @Override
    public PaymentBillIngestionResult parse(
            String tenantId,
            String sourceAccount,
            PaymentChannel channel,
            LocalDate tradeDate,
            InputStream billInputStream,
            BatchSink batchSink
    ) {
        BillParseProfile profile = profile(channel);
        try (BufferedInputStream bufferedStream = new BufferedInputStream(billInputStream)) {
            return parseByMagic(tenantId, sourceAccount, tradeDate, profile, bufferedStream, batchSink);
        } catch (IOException ex) {
            throw new IllegalStateException("Payment bill streaming ingestion failed.", ex);
        }
    }

    private PaymentBillIngestionResult parseByMagic(
            String tenantId,
            String sourceAccount,
            LocalDate tradeDate,
            BillParseProfile profile,
            BufferedInputStream inputStream,
            BatchSink batchSink
    ) throws IOException {
        // Official SDKs do not expose one uniform suffix contract; payload magic bytes are the stable boundary.
        inputStream.mark(4);
        int first = inputStream.read();
        int second = inputStream.read();
        inputStream.reset();
        if (first == 'P' && second == 'K') {
            return parseZip(tenantId, sourceAccount, tradeDate, profile, inputStream, batchSink);
        }
        if (first == 0x1f && second == 0x8b) {
            try (GZIPInputStream gzipStream = new GZIPInputStream(inputStream);
                 BufferedInputStream decompressedStream = new BufferedInputStream(gzipStream)) {
                return parseByMagic(tenantId, sourceAccount, tradeDate, profile, decompressedStream, batchSink);
            }
        }
        return parseDelimitedStream(tenantId, sourceAccount, tradeDate, profile, inputStream, batchSink);
    }

    private PaymentBillIngestionResult parseZip(
            String tenantId,
            String sourceAccount,
            LocalDate tradeDate,
            BillParseProfile profile,
            InputStream inputStream,
            BatchSink batchSink
    ) throws IOException {
        PaymentBillIngestionResult total = new PaymentBillIngestionResult(0, 0, 0, 0);
        try (ZipInputStream zipStream = new ZipInputStream(inputStream, profile.charset())) {
            ZipEntry entry;
            while ((entry = zipStream.getNextEntry()) != null) {
                try {
                    if (!entry.isDirectory() && isDataFile(entry.getName())) {
                        total = total.plus(parseDelimitedStream(tenantId, sourceAccount, tradeDate, profile, zipStream, batchSink));
                    }
                } finally {
                    zipStream.closeEntry();
                }
            }
        }
        return total;
    }

    private PaymentBillIngestionResult parseDelimitedStream(
            String tenantId,
            String sourceAccount,
            LocalDate tradeDate,
            BillParseProfile profile,
            InputStream entryStream,
            BatchSink batchSink
    ) throws IOException {
        int batchSize = Math.max(1, properties.getIngestion().getBatchSize());
        List<PaymentBill> batch = new ArrayList<>(batchSize);
        Map<String, Integer> headerIndex = Map.of();
        List<String> header = List.of();
        long parsed = 0;
        long inserted = 0;
        long ignored = 0;
        long invalid = 0;

        BufferedReader reader = new BufferedReader(new InputStreamReader(entryStream, profile.charset()));
        String line;
        while ((line = reader.readLine()) != null) {
            if (line.length() > properties.getIngestion().getMaxLineChars()) {
                invalid++;
                continue;
            }
            String normalizedLine = stripBom(line).trim();
            if (normalizedLine.isBlank() || isSummaryLine(normalizedLine)) {
                continue;
            }
            List<String> columns = splitDelimited(normalizedLine);
            if (headerIndex.isEmpty()) {
                Map<String, Integer> candidateHeader = indexHeader(columns);
                if (looksLikeHeader(candidateHeader, profile)) {
                    header = columns;
                    headerIndex = candidateHeader;
                }
                continue;
            }
            Map<String, String> row = toRow(header, columns);
            try {
                Optional<PaymentBill> bill = toBill(tenantId, sourceAccount, tradeDate, profile, row);
                if (bill.isEmpty()) {
                    ignored++;
                    continue;
                }
                parsed++;
                batch.add(bill.get());
                if (batch.size() >= batchSize) {
                    inserted += flushBatch(batch, batchSink);
                }
            } catch (RuntimeException ex) {
                invalid++;
                LOGGER.debug("Payment bill row ignored as invalid. tenant={}, channel={}, tradeDate={}",
                        tenantId, profile.channel(), tradeDate, ex);
            }
        }
        if (!batch.isEmpty()) {
            inserted += flushBatch(batch, batchSink);
        }
        LOGGER.info("Payment bill stream parsed. tenant={}, channel={}, tradeDate={}, parsed={}, inserted={}, ignored={}, invalid={}",
                tenantId, profile.channel(), tradeDate, parsed, inserted, ignored, invalid);
        return new PaymentBillIngestionResult(parsed, inserted, ignored, invalid);
    }

    private int flushBatch(List<PaymentBill> batch, BatchSink batchSink) {
        // 交给应用层处理入库和消息发布，解析适配器只负责外部账单格式防腐。
        int inserted = batchSink.flush(List.copyOf(batch));
        batch.clear();
        return inserted;
    }

    private Optional<PaymentBill> toBill(
            String tenantId,
            String sourceAccount,
            LocalDate tradeDate,
            BillParseProfile profile,
            Map<String, String> row
    ) {
        if (!isSuccess(row, profile)) {
            return Optional.empty();
        }
        String gatewayTradeNo = first(row, profile.transactionNoColumns());
        String merchantOrderNo = first(row, profile.orderNoColumns());
        if (isBlank(gatewayTradeNo)) {
            gatewayTradeNo = merchantOrderNo;
        }
        String amount = first(row, profile.amountColumns());
        String paidAtText = first(row, profile.paidAtColumns());
        if (isBlank(gatewayTradeNo) || isBlank(amount) || isBlank(paidAtText)) {
            return Optional.empty();
        }
        BigDecimal paidAmount = parseAmount(amount);
        if (paidAmount.signum() <= 0) {
            return Optional.empty();
        }
        Instant paidAt = parseInstant(paidAtText, profile.zoneId());
        String currency = first(row, profile.currencyColumns());
        if (isBlank(currency)) {
            currency = profile.defaultCurrencyCode();
        }
        return Optional.of(PaymentBill.init(
                tenantId,
                sourceAccount,
                tradeDate,
                profile.channel(),
                cleanCell(gatewayTradeNo),
                cleanOptionalCell(merchantOrderNo),
                cleanOptionalCell(first(row, profile.payerColumns())),
                paidAt,
                paidAmount,
                cleanCell(currency).toUpperCase(Locale.ROOT),
                cleanOptionalCell(first(row, profile.remarkColumns())),
                RawPayload.fromJson(rawPayload(profile, sourceAccount, row, gatewayTradeNo, merchantOrderNo, paidAt, paidAmount, currency)),
                clock
        ));
    }

    private String rawPayload(
            BillParseProfile profile,
            String sourceAccount,
            Map<String, String> row,
            String gatewayTradeNo,
            String merchantOrderNo,
            Instant paidAt,
            BigDecimal paidAmount,
            String currency
    ) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("source", profile.source());
        payload.put("sourceAccount", cleanCell(sourceAccount));
        payload.put("channel", profile.channel().name());
        payload.put("gatewayTradeNo", cleanCell(gatewayTradeNo));
        payload.put("merchantOrderNo", cleanOptionalCell(merchantOrderNo));
        payload.put("paidAt", paidAt.toString());
        payload.put("paidAmount", paidAmount.toPlainString());
        payload.put("currencyCode", cleanCell(currency).toUpperCase(Locale.ROOT));
        payload.put("row", row);
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Payment bill payload serialization failed.", ex);
        }
    }

    private static BillParseProfile profile(PaymentChannel channel) {
        return switch (channel) {
            case WECHAT_PAY -> BillParseProfile.of(
                    channel,
                    java.nio.charset.StandardCharsets.UTF_8,
                    PLATFORM_ZONE,
                    "wechatpay.t1.bill",
                    "CNY",
                    List.of("\u5fae\u4fe1\u652f\u4ed8\u8ba2\u5355\u53f7", "\u5fae\u4fe1\u8ba2\u5355\u53f7",
                            "\u5e73\u53f0\u6d41\u6c34\u53f7",
                            "\u4ea4\u6613\u6d41\u6c34\u53f7", "transaction_id"),
                    List.of("\u8ba2\u5355\u91d1\u989d", "\u5e94\u7ed3\u8ba2\u5355\u91d1\u989d",
                            "\u603b\u91d1\u989d", "total_fee", "cash_fee", "amount"),
                    List.of("\u652f\u4ed8\u5b8c\u6210\u65f6\u95f4", "\u4ea4\u6613\u65f6\u95f4",
                            "\u5b8c\u6210\u65f6\u95f4", "success_time", "transaction_time"),
                    List.of("\u5e01\u79cd", "currency", "fee_type"),
                    List.of("\u4ea4\u6613\u72b6\u6001", "\u72b6\u6001", "trade_state"),
                    List.of("SUCCESS", "\u652f\u4ed8\u6210\u529f", "\u4ea4\u6613\u6210\u529f")
            );
            case ALIPAY -> BillParseProfile.of(
                    channel,
                    java.nio.charset.Charset.forName("GB18030"),
                    PLATFORM_ZONE,
                    "alipay.t1.bill",
                    "CNY",
                    List.of("\u652f\u4ed8\u5b9d\u4ea4\u6613\u53f7", "\u4ea4\u6613\u53f7", "trade_no"),
                    List.of("\u5546\u5bb6\u5b9e\u6536\uff08\u5143\uff09", "\u5546\u5bb6\u5b9e\u6536",
                            "\u8ba2\u5355\u91d1\u989d\uff08\u5143\uff09", "\u8ba2\u5355\u91d1\u989d",
                            "\u4ea4\u6613\u91d1\u989d", "\u6536\u5165\uff08\u5143\uff09", "receipt_amount"),
                    List.of("\u4ea4\u6613\u4ed8\u6b3e\u65f6\u95f4", "\u4ed8\u6b3e\u65f6\u95f4",
                            "\u4ea4\u6613\u65f6\u95f4", "gmt_payment", "success_time"),
                    List.of("\u5e01\u79cd", "currency", "currency_code"),
                    List.of("\u4ea4\u6613\u72b6\u6001", "\u72b6\u6001", "trade_status"),
                    List.of("\u4ea4\u6613\u6210\u529f", "\u652f\u4ed8\u6210\u529f", "TRADE_SUCCESS", "SUCCESS")
            );
            case HUIFU -> BillParseProfile.of(
                    channel,
                    java.nio.charset.StandardCharsets.UTF_8,
                    PLATFORM_ZONE,
                    "adapay.t1.bill",
                    "CNY",
                    List.of("\u652f\u4ed8\u5bf9\u8c61ID", "\u652f\u4ed8\u5bf9\u8c61\u0049\u0044",
                            "\u6c47\u4ed8\u5168\u5c40\u6d41\u6c34\u53f7", "\u5168\u5c40\u6d41\u6c34\u53f7",
                            "\u4ea4\u6613\u6d41\u6c34\u53f7", "\u652f\u4ed8\u8ba2\u5355\u53f7", "payment_id",
                            "paymentid", "trade_no", "hf_seq_id"),
                    List.of("\u4ea4\u6613\u91d1\u989d", "\u652f\u4ed8\u91d1\u989d", "\u8ba2\u5355\u91d1\u989d",
                            "\u5b9e\u9645\u652f\u4ed8\u91d1\u989d", "\u91d1\u989d", "trans_amt", "ord_amt",
                            "amount", "pay_amt"),
                    List.of("\u4ea4\u6613\u65f6\u95f4", "\u652f\u4ed8\u65f6\u95f4", "\u5b8c\u6210\u65f6\u95f4",
                            "\u5165\u8d26\u65f6\u95f4", "\u521b\u5efa\u65f6\u95f4", "trans_time", "pay_time",
                            "end_time", "created_time", "succeed_time"),
                    List.of("\u5e01\u79cd", "currency", "currency_code"),
                    List.of("\u4ea4\u6613\u72b6\u6001", "\u652f\u4ed8\u72b6\u6001", "\u72b6\u6001",
                            "trans_stat", "trade_status"),
                    List.of("\u6210\u529f", "\u652f\u4ed8\u6210\u529f", "\u4ea4\u6613\u6210\u529f", "S",
                            "SUCCESS", "SUCCEEDED")
            );
        };
    }

    private static boolean isSuccess(Map<String, String> row, BillParseProfile profile) {
        String status = first(row, profile.statusColumns());
        if (isBlank(status)) {
            return true;
        }
        String normalized = normalize(status).toUpperCase(Locale.ROOT);
        return profile.successStatusValues().stream()
                .map(PaymentBillFileParsingAdapter::normalize)
                .map(value -> value.toUpperCase(Locale.ROOT))
                .anyMatch(normalized::contains);
    }

    private static String first(Map<String, String> row, List<String> candidates) {
        for (String candidate : candidates) {
            String value = row.get(normalize(candidate));
            if (!isBlank(value)) {
                return value;
            }
        }
        return null;
    }

    private static Map<String, String> toRow(List<String> header, List<String> columns) {
        Map<String, String> row = new LinkedHashMap<>();
        int size = Math.min(header.size(), columns.size());
        for (int index = 0; index < size; index++) {
            row.put(normalize(header.get(index)), cleanCell(columns.get(index)));
        }
        return row;
    }

    private static Map<String, Integer> indexHeader(List<String> columns) {
        Map<String, Integer> index = new HashMap<>();
        for (int i = 0; i < columns.size(); i++) {
            index.put(normalize(columns.get(i)), i);
        }
        return index;
    }

    private static boolean looksLikeHeader(Map<String, Integer> header, BillParseProfile profile) {
        return (containsAny(header, profile.transactionNoColumns()) || containsAny(header, profile.orderNoColumns()))
                && containsAny(header, profile.amountColumns())
                && containsAny(header, profile.paidAtColumns());
    }

    private static boolean containsAny(Map<String, Integer> header, List<String> candidates) {
        return candidates.stream().map(PaymentBillFileParsingAdapter::normalize).anyMatch(header::containsKey);
    }

    private static List<String> splitDelimited(String line) {
        List<String> values = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean quoted = false;
        char delimiter = chooseDelimiter(line);
        for (int index = 0; index < line.length(); index++) {
            char ch = line.charAt(index);
            if (ch == '"') {
                if (quoted && index + 1 < line.length() && line.charAt(index + 1) == '"') {
                    current.append('"');
                    index++;
                } else {
                    quoted = !quoted;
                }
            } else if (ch == delimiter && !quoted) {
                values.add(cleanCell(current.toString()));
                current.setLength(0);
            } else {
                current.append(ch);
            }
        }
        values.add(cleanCell(current.toString()));
        return values;
    }

    private static char chooseDelimiter(String line) {
        int commaCount = count(line, ',');
        int tabCount = count(line, '\t');
        int pipeCount = count(line, '|');
        if (tabCount > commaCount && tabCount >= pipeCount) {
            return '\t';
        }
        if (pipeCount > commaCount && pipeCount > tabCount) {
            return '|';
        }
        return ',';
    }

    private static int count(String line, char target) {
        int result = 0;
        boolean quoted = false;
        for (int index = 0; index < line.length(); index++) {
            char ch = line.charAt(index);
            if (ch == '"') {
                quoted = !quoted;
            } else if (ch == target && !quoted) {
                result++;
            }
        }
        return result;
    }

    private static Instant parseInstant(String value, ZoneId zoneId) {
        String cleaned = cleanCell(value).replace('/', '-');
        try {
            return Instant.parse(cleaned);
        } catch (DateTimeParseException ignored) {
            // Platform bill files commonly omit timezone and use platform-local time.
        }
        try {
            return OffsetDateTime.parse(cleaned).toInstant();
        } catch (DateTimeParseException ignored) {
            // Fall through to local datetime formats.
        }
        try {
            return LocalDateTime.parse(cleaned, DATE_TIME_WITH_OPTIONAL_SECONDS)
                    .atZone(zoneId)
                    .toInstant();
        } catch (DateTimeParseException ignored) {
            // Fall through to compact local datetime.
        }
        return LocalDateTime.parse(cleaned, DATE_TIME_COMPACT)
                .atZone(zoneId)
                .toInstant();
    }

    private static BigDecimal parseAmount(String value) {
        String cleaned = cleanCell(value)
                .replace("CNY", "")
                .replace("RMB", "")
                .replace("\u00a5", "")
                .replace("\uffe5", "")
                .replace("\u5143", "")
                .replace("+", "")
                .replace(",", "")
                .trim();
        if (cleaned.startsWith("(") && cleaned.endsWith(")")) {
            cleaned = "-" + cleaned.substring(1, cleaned.length() - 1);
        }
        return new BigDecimal(cleaned).setScale(4, RoundingMode.UNNECESSARY);
    }

    private static boolean isDataFile(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.endsWith(".csv") || lower.endsWith(".txt");
    }

    private static boolean isSummaryLine(String line) {
        return line.startsWith("#")
                || line.startsWith("----")
                || line.startsWith("\u5408\u8ba1")
                || line.startsWith("\u603b\u7b14\u6570")
                || line.startsWith("\u603b\u91d1\u989d");
    }

    private static String stripBom(String value) {
        if (!value.isEmpty() && value.charAt(0) == '\uFEFF') {
            return value.substring(1);
        }
        return value;
    }

    private static String cleanCell(String value) {
        String cleaned = stripBom(value == null ? "" : value).trim();
        while (cleaned.startsWith("`")) {
            cleaned = cleaned.substring(1).trim();
        }
        if (cleaned.length() >= 2 && cleaned.startsWith("\"") && cleaned.endsWith("\"")) {
            cleaned = cleaned.substring(1, cleaned.length() - 1).trim();
        }
        return cleaned;
    }

    private static String cleanOptionalCell(String value) {
        return isBlank(value) ? null : cleanCell(value);
    }

    private static String normalize(String value) {
        String cleaned = cleanCell(value).toLowerCase(Locale.ROOT);
        StringBuilder builder = new StringBuilder(cleaned.length());
        for (int index = 0; index < cleaned.length(); index++) {
            char ch = cleaned.charAt(index);
            if (Character.isLetterOrDigit(ch) || isCjk(ch)) {
                builder.append(ch);
            }
        }
        return builder.toString();
    }

    private static boolean isCjk(char ch) {
        Character.UnicodeBlock block = Character.UnicodeBlock.of(ch);
        return block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS
                || block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A
                || block == Character.UnicodeBlock.CJK_COMPATIBILITY_IDEOGRAPHS;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
