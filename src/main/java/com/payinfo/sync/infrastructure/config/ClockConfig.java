package com.payinfo.sync.infrastructure.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

@Configuration
public class ClockConfig {

    /**
     * Provides a single clock for deterministic time handling and test replacement.
     *
     * @return UTC application clock
     */
    @Bean
    public Clock applicationClock() {
        return Clock.systemUTC();
    }
}
