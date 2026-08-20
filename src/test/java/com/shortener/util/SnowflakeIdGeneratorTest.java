package com.shortener.util;

import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SnowflakeIdGeneratorTest {

    @Test
    void nextId_generatesIncreasingIds_singleThread() {
        SnowflakeIdGenerator generator = new SnowflakeIdGenerator(1);
        long first = generator.nextId();
        long second = generator.nextId();
        assertThat(second).isGreaterThan(first);
    }

    @Test
    void nextId_isUnique_underConcurrentAccess() throws InterruptedException {
        SnowflakeIdGenerator generator = new SnowflakeIdGenerator(5);
        int threads = 16;
        int idsPerThread = 2000;
        Set<Long> ids = ConcurrentHashMap.newKeySet();
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch latch = new CountDownLatch(threads);

        for (int t = 0; t < threads; t++) {
            pool.submit(() -> {
                try {
                    for (int i = 0; i < idsPerThread; i++) {
                        ids.add(generator.nextId());
                    }
                } finally {
                    latch.countDown();
                }
            });
        }

        latch.await();
        pool.shutdown();

        assertThat(ids).hasSize(threads * idsPerThread);
    }

    @Test
    void differentNodeIds_neverCollide_forSameMillisecond() {
        SnowflakeIdGenerator node1 = new SnowflakeIdGenerator(1);
        SnowflakeIdGenerator node2 = new SnowflakeIdGenerator(2);

        long id1 = node1.nextId();
        long id2 = node2.nextId();

        assertThat(id1).isNotEqualTo(id2);
    }

    @Test
    void constructor_rejectsOutOfRangeNodeId() {
        assertThatThrownBy(() -> new SnowflakeIdGenerator(-1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SnowflakeIdGenerator(1024))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
