package com.shortener.util;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Twitter Snowflake-inspired 64-bit distributed ID generator.
 *
 * Layout (MSB -> LSB):
 *   1 bit  - unused (keeps the value positive, safe for BIGINT/signed types)
 *  41 bits - timestamp, ms since a custom epoch (~69 years of range)
 *  10 bits - node id (0-1023) - injected per-instance via NODE_ID env var,
 *            so every stateless pod/container gets a distinct id and no
 *            two nodes can ever collide, with zero coordination.
 *  12 bits - sequence, reset every millisecond (4096 ids/ms/node = ~4M/sec/node)
 *
 * This is why it's "distributed": ID generation requires no round trip to a
 * database or coordination service. Every API node can mint globally unique,
 * roughly time-sortable IDs entirely locally, which is essential once you're
 * running many stateless instances behind a load balancer.
 */
@Component
public class SnowflakeIdGenerator {

    private static final long EPOCH = 1704067200000L; // 2024-01-01T00:00:00Z

    private static final long NODE_ID_BITS = 10L;
    private static final long SEQUENCE_BITS = 12L;

    private static final long MAX_NODE_ID = (1L << NODE_ID_BITS) - 1;
    private static final long MAX_SEQUENCE = (1L << SEQUENCE_BITS) - 1;

    private static final long NODE_ID_SHIFT = SEQUENCE_BITS;
    private static final long TIMESTAMP_SHIFT = SEQUENCE_BITS + NODE_ID_BITS;

    private final long nodeId;
    private long lastTimestamp = -1L;
    private long sequence = 0L;

    public SnowflakeIdGenerator(@Value("${app.snowflake.node-id}") long nodeId) {
        if (nodeId < 0 || nodeId > MAX_NODE_ID) {
            throw new IllegalArgumentException(
                    "node-id must be between 0 and " + MAX_NODE_ID + ", got " + nodeId);
        }
        this.nodeId = nodeId;
    }

    public synchronized long nextId() {
        long timestamp = System.currentTimeMillis();

        if (timestamp < lastTimestamp) {
            // Clock moved backwards (NTP adjustment, VM pause). Refuse to mint an
            // ID that could collide with/precede one already issued.
            throw new IllegalStateException(
                    "Clock moved backwards. Refusing to generate id for " +
                            (lastTimestamp - timestamp) + "ms");
        }

        if (timestamp == lastTimestamp) {
            sequence = (sequence + 1) & MAX_SEQUENCE;
            if (sequence == 0) {
                // Exhausted this millisecond's sequence space - spin until the clock ticks.
                while (timestamp <= lastTimestamp) {
                    timestamp = System.currentTimeMillis();
                }
            }
        } else {
            sequence = 0L;
        }

        lastTimestamp = timestamp;

        return ((timestamp - EPOCH) << TIMESTAMP_SHIFT)
                | (nodeId << NODE_ID_SHIFT)
                | sequence;
    }
}
