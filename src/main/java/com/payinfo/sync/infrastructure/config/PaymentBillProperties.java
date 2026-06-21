package com.payinfo.sync.infrastructure.config;

import com.payinfo.sync.application.command.PaymentBillPullTarget;
import com.payinfo.sync.domain.model.payment.PaymentChannel;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

@ConfigurationProperties(prefix = "sync.bill")
public class PaymentBillProperties {

    private final RocketMq rocketmq = new RocketMq();
    private final Ingestion ingestion = new Ingestion();
    private final T1Pull t1Pull = new T1Pull();
    private final Persistence persistence = new Persistence();
    private final Cluster cluster = new Cluster();

    public RocketMq getRocketmq() {
        return rocketmq;
    }

    public Ingestion getIngestion() {
        return ingestion;
    }

    public T1Pull getT1Pull() {
        return t1Pull;
    }

    public Persistence getPersistence() {
        return persistence;
    }

    public Cluster getCluster() {
        return cluster;
    }

    public static class Persistence {

        private String tableName = "payment_bill";
        private String postgresqlTableName = "pay_recon.payment_bill";

        public String getTableName() {
            return tableName;
        }

        public void setTableName(String tableName) {
            this.tableName = tableName;
        }

        public String getPostgresqlTableName() {
            return postgresqlTableName;
        }

        public void setPostgresqlTableName(String postgresqlTableName) {
            this.postgresqlTableName = postgresqlTableName;
        }
    }

    public static class Cluster {

        private String instanceId = "";
        private String leaseTableName = "payment_cluster_lease";
        private Duration t1PullLeaseTtl = Duration.ofHours(2);

        public String getInstanceId() {
            return instanceId;
        }

        public void setInstanceId(String instanceId) {
            this.instanceId = instanceId;
        }

        public String getLeaseTableName() {
            return leaseTableName;
        }

        public void setLeaseTableName(String leaseTableName) {
            this.leaseTableName = leaseTableName;
        }

        public Duration getT1PullLeaseTtl() {
            return t1PullLeaseTtl;
        }

        public void setT1PullLeaseTtl(Duration t1PullLeaseTtl) {
            this.t1PullLeaseTtl = t1PullLeaseTtl;
        }
    }

    public static class T1Pull {

        private boolean enabled = false;
        private String zone = "Asia/Shanghai";
        private List<String> tenantIds = new ArrayList<>();
        private List<String> targets = new ArrayList<>();
        private List<PaymentChannel> channels = new ArrayList<>(List.of(
                PaymentChannel.WECHAT_PAY,
                PaymentChannel.ALIPAY,
                PaymentChannel.HUIFU
        ));

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getZone() {
            return zone;
        }

        public void setZone(String zone) {
            this.zone = zone;
        }

        public List<String> getTenantIds() {
            return tenantIds;
        }

        public void setTenantIds(List<String> tenantIds) {
            this.tenantIds = tenantIds == null ? new ArrayList<>() : new ArrayList<>(tenantIds);
        }

        public List<String> getTargets() {
            return targets;
        }

        public void setTargets(List<String> targets) {
            this.targets = targets == null ? new ArrayList<>() : new ArrayList<>(targets);
        }

        public List<PaymentChannel> getChannels() {
            return channels;
        }

        public void setChannels(List<PaymentChannel> channels) {
            this.channels = channels == null ? new ArrayList<>() : new ArrayList<>(channels);
        }

        /**
         * Resolves the configured account/channel pull targets.
         *
         * @return immutable pull target list
         */
        public List<PaymentBillPullTarget> pullTargets() {
            List<PaymentBillPullTarget> configuredTargets = PaymentBillPullTarget.parsePlan(targets);
            if (!configuredTargets.isEmpty()) {
                return configuredTargets;
            }
            // Keep channel-only configuration compatible while making the account dimension explicit.
            return PaymentBillPullTarget.defaultAccountTargets(channels);
        }
    }

    public static class RocketMq {

        private boolean enabled = false;
        private String endpoints = "localhost:8081";
        private String topic = "payment-bill-process";
        private String consumerGroup = "pay-info-payment-bill-pop";
        private String tag = "*";
        private Duration invisibleDuration = Duration.ofSeconds(30);
        private Duration awaitDuration = Duration.ofSeconds(5);
        private int receiveBatchSize = 1;
        private int workerThreads = 4;
        private Duration maxRetryDelay = Duration.ofMinutes(5);
        private Duration requestTimeout = Duration.ofSeconds(3);

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getEndpoints() {
            return endpoints;
        }

        public void setEndpoints(String endpoints) {
            this.endpoints = endpoints;
        }

        public String getTopic() {
            return topic;
        }

        public void setTopic(String topic) {
            this.topic = topic;
        }

        public String getConsumerGroup() {
            return consumerGroup;
        }

        public void setConsumerGroup(String consumerGroup) {
            this.consumerGroup = consumerGroup;
        }

        public String getTag() {
            return tag;
        }

        public void setTag(String tag) {
            this.tag = tag;
        }

        public Duration getInvisibleDuration() {
            return invisibleDuration;
        }

        public void setInvisibleDuration(Duration invisibleDuration) {
            this.invisibleDuration = invisibleDuration;
        }

        public Duration getAwaitDuration() {
            return awaitDuration;
        }

        public void setAwaitDuration(Duration awaitDuration) {
            this.awaitDuration = awaitDuration;
        }

        public int getReceiveBatchSize() {
            return receiveBatchSize;
        }

        public void setReceiveBatchSize(int receiveBatchSize) {
            this.receiveBatchSize = receiveBatchSize;
        }

        public int getWorkerThreads() {
            return workerThreads;
        }

        public void setWorkerThreads(int workerThreads) {
            this.workerThreads = workerThreads;
        }

        public Duration getMaxRetryDelay() {
            return maxRetryDelay;
        }

        public void setMaxRetryDelay(Duration maxRetryDelay) {
            this.maxRetryDelay = maxRetryDelay;
        }

        public Duration getRequestTimeout() {
            return requestTimeout;
        }

        public void setRequestTimeout(Duration requestTimeout) {
            this.requestTimeout = requestTimeout;
        }
    }

    public static class Ingestion {

        private int batchSize = 1000;
        private int maxLineChars = 16_384;

        public int getBatchSize() {
            return batchSize;
        }

        public void setBatchSize(int batchSize) {
            this.batchSize = batchSize;
        }

        public int getMaxLineChars() {
            return maxLineChars;
        }

        public void setMaxLineChars(int maxLineChars) {
            this.maxLineChars = maxLineChars;
        }
    }
}
