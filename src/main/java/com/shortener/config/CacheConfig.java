package com.shortener.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.Executor;

/**
 * Dedicated thread pool for fire-and-forget analytics writes triggered from
 * the redirect path (see RedirectService). Redirects must never block on
 * analytics persistence, so that work is pushed off the request thread here.
 */
@Configuration
@EnableAsync
public class CacheConfig {

    @Bean(name = "analyticsExecutor")
    public Executor analyticsExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(4);
        executor.setMaxPoolSize(16);
        executor.setQueueCapacity(2000);
        executor.setThreadNamePrefix("analytics-");
        // If the queue backs up under extreme load, drop oldest analytics
        // events rather than applying backpressure to redirects - clicks are
        // "best effort" telemetry, redirects are the SLA that matters.
        executor.setRejectedExecutionHandler(new java.util.concurrent.ThreadPoolExecutor.DiscardOldestPolicy());
        executor.initialize();
        return executor;
    }
}
