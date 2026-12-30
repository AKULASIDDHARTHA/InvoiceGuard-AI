package com.invoiceguard.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Provides a bounded background executor for asynchronous Gemini AI invoice extraction
 * so HTTP upload/retry requests return HTTP 202 Accepted immediately without holding
 * servlet threads or database transactions open.
 */
@Configuration
public class ExtractionAsyncConfig {

    @Bean(name = "invoiceExtractionExecutor", destroyMethod = "shutdown")
    public ExecutorService invoiceExtractionExecutor(
            @Value("${gemini.executor.core-pool-size:2}") int corePoolSize,
            @Value("${gemini.executor.max-pool-size:4}") int maxPoolSize,
            @Value("${gemini.executor.queue-capacity:50}") int queueCapacity
    ) {
        int safeCore = Math.max(1, corePoolSize);
        int safeMax = Math.max(safeCore, maxPoolSize);
        int safeQueue = Math.max(1, queueCapacity);

        AtomicInteger threadIndex = new AtomicInteger(1);
        ThreadFactory threadFactory = runnable -> {
            Thread thread = new Thread(runnable, "invoice-extract-" + threadIndex.getAndIncrement());
            thread.setDaemon(true);
            return thread;
        };

        return new ThreadPoolExecutor(
                safeCore,
                safeMax,
                60L,
                TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(safeQueue),
                threadFactory,
                new ThreadPoolExecutor.AbortPolicy()
        );
    }
}
