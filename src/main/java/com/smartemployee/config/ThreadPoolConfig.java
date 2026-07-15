package com.smartemployee.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.*;

/**
 * Thread pool configuration with isolated pools for pipeline, plugin, and LLM execution.
 * Prevents resource contention between different execution types.
 */
@Configuration
public class ThreadPoolConfig {

    @Value("${thread-pool.pipeline.core:8}")
    private int pipelineCore;

    @Value("${thread-pool.pipeline.max:32}")
    private int pipelineMax;

    @Value("${thread-pool.pipeline.queue:200}")
    private int pipelineQueue;

    @Value("${thread-pool.plugin.core:16}")
    private int pluginCore;

    @Value("${thread-pool.plugin.max:64}")
    private int pluginMax;

    @Value("${thread-pool.plugin.queue:500}")
    private int pluginQueue;

    @Value("${thread-pool.llm.core:4}")
    private int llmCore;

    @Value("${thread-pool.llm.max:16}")
    private int llmMax;

    @Value("${thread-pool.llm.queue:100}")
    private int llmQueue;

    @Bean("pipelineExecutorPool")
    public ExecutorService pipelineExecutorPool() {
        return new ThreadPoolExecutor(
                pipelineCore,
                pipelineMax,
                60, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(pipelineQueue),
                new NamedThreadFactory("pipeline"),
                new ThreadPoolExecutor.CallerRunsPolicy()
        );
    }

    @Bean("pluginExecutorPool")
    public ExecutorService pluginExecutorPool() {
        return new ThreadPoolExecutor(
                pluginCore,
                pluginMax,
                60, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(pluginQueue),
                new NamedThreadFactory("plugin"),
                new ThreadPoolExecutor.CallerRunsPolicy()
        );
    }

    @Bean("llmExecutorPool")
    public ExecutorService llmExecutorPool() {
        return new ThreadPoolExecutor(
                llmCore,
                llmMax,
                120, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(llmQueue),
                new NamedThreadFactory("llm"),
                new ThreadPoolExecutor.CallerRunsPolicy()
        );
    }

    /**
     * Simple named thread factory for identifying thread pools.
     */
    private static class NamedThreadFactory implements ThreadFactory {
        private final String prefix;
        private int count = 0;

        NamedThreadFactory(String prefix) {
            this.prefix = prefix;
        }

        @Override
        public Thread newThread(Runnable r) {
            Thread t = new Thread(r, prefix + "-" + count++);
            t.setDaemon(true);
            return t;
        }
    }
}
