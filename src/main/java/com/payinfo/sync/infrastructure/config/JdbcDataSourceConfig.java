package com.payinfo.sync.infrastructure.config;

import com.zaxxer.hikari.HikariDataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;

import javax.sql.DataSource;

@Configuration
public class JdbcDataSourceConfig {

    /**
     * Binds the primary MySQL datasource properties used by reads, CAS, and main writes.
     *
     * @return MySQL datasource properties
     */
    @Bean
    @Primary
    @ConfigurationProperties("spring.datasource")
    public DataSourceProperties mysqlDataSourceProperties() {
        return new DataSourceProperties();
    }

    /**
     * Creates the primary MySQL Hikari datasource.
     *
     * @param properties MySQL datasource properties
     * @return primary MySQL datasource
     */
    @Bean
    @Primary
    @ConfigurationProperties("spring.datasource.hikari")
    public HikariDataSource mysqlDataSource(
            @Qualifier("mysqlDataSourceProperties") DataSourceProperties properties
    ) {
        return properties.initializeDataSourceBuilder()
                .type(HikariDataSource.class)
                .build();
    }

    /**
     * Makes the MySQL primary store the explicit transaction boundary for application use cases.
     *
     * @param dataSource primary MySQL datasource
     * @return primary transaction manager used by unqualified @Transactional methods
     */
    @Bean
    @Primary
    public PlatformTransactionManager transactionManager(@Qualifier("mysqlDataSource") DataSource dataSource) {
        return new DataSourceTransactionManager(dataSource);
    }

    /**
     * Creates the primary MySQL JdbcTemplate.
     *
     * @param dataSource primary MySQL datasource
     * @return MySQL JdbcTemplate
     */
    @Bean
    @Primary
    public JdbcTemplate mysqlJdbcTemplate(@Qualifier("mysqlDataSource") DataSource dataSource) {
        return new JdbcTemplate(dataSource);
    }

    /**
     * Creates the primary MySQL named-parameter JdbcTemplate.
     *
     * @param jdbcTemplate primary MySQL JdbcTemplate
     * @return MySQL named-parameter JdbcTemplate
     */
    @Bean
    @Primary
    public NamedParameterJdbcTemplate mysqlNamedParameterJdbcTemplate(
            @Qualifier("mysqlJdbcTemplate") JdbcTemplate jdbcTemplate
    ) {
        return new NamedParameterJdbcTemplate(jdbcTemplate);
    }

    /**
     * Binds PostgreSQL mirror datasource properties when dual-write is enabled.
     *
     * @return PostgreSQL datasource properties
     */
    @Bean
    @ConditionalOnProperty(prefix = "sync.datasource.postgresql", name = "enabled", havingValue = "true")
    @ConfigurationProperties("sync.datasource.postgresql")
    public DataSourceProperties postgresqlDataSourceProperties() {
        return new DataSourceProperties();
    }

    /**
     * Creates the PostgreSQL mirror Hikari datasource.
     *
     * @param properties PostgreSQL datasource properties
     * @return PostgreSQL mirror datasource
     */
    @Bean
    @ConditionalOnProperty(prefix = "sync.datasource.postgresql", name = "enabled", havingValue = "true")
    @ConfigurationProperties("sync.datasource.postgresql.hikari")
    public HikariDataSource postgresqlDataSource(
            @Qualifier("postgresqlDataSourceProperties") DataSourceProperties properties
    ) {
        return properties.initializeDataSourceBuilder()
                .type(HikariDataSource.class)
                .build();
    }

    /**
     * Creates the PostgreSQL mirror JdbcTemplate.
     *
     * @param dataSource PostgreSQL mirror datasource
     * @return PostgreSQL JdbcTemplate
     */
    @Bean
    @ConditionalOnProperty(prefix = "sync.datasource.postgresql", name = "enabled", havingValue = "true")
    public JdbcTemplate postgresqlJdbcTemplate(@Qualifier("postgresqlDataSource") DataSource dataSource) {
        return new JdbcTemplate(dataSource);
    }

    /**
     * Creates the PostgreSQL mirror named-parameter JdbcTemplate.
     *
     * @param jdbcTemplate PostgreSQL mirror JdbcTemplate
     * @return PostgreSQL named-parameter JdbcTemplate
     */
    @Bean
    @ConditionalOnProperty(prefix = "sync.datasource.postgresql", name = "enabled", havingValue = "true")
    public NamedParameterJdbcTemplate postgresqlNamedParameterJdbcTemplate(
            @Qualifier("postgresqlJdbcTemplate") JdbcTemplate jdbcTemplate
    ) {
        return new NamedParameterJdbcTemplate(jdbcTemplate);
    }

    /**
     * Groups PostgreSQL JDBC helpers so repositories can depend on one optional mirror handle.
     *
     * @param jdbcTemplate PostgreSQL JdbcTemplate
     * @param namedJdbcTemplate PostgreSQL named-parameter JdbcTemplate
     * @return PostgreSQL mirror access handle
     */
    @Bean
    @ConditionalOnProperty(prefix = "sync.datasource.postgresql", name = "enabled", havingValue = "true")
    public PostgresqlJdbcAccess postgresqlJdbcAccess(
            @Qualifier("postgresqlJdbcTemplate") JdbcTemplate jdbcTemplate,
            @Qualifier("postgresqlNamedParameterJdbcTemplate") NamedParameterJdbcTemplate namedJdbcTemplate
    ) {
        return new PostgresqlJdbcAccess(jdbcTemplate, namedJdbcTemplate);
    }

    public record PostgresqlJdbcAccess(
            JdbcTemplate jdbcTemplate,
            NamedParameterJdbcTemplate namedJdbcTemplate
    ) {
    }
}
