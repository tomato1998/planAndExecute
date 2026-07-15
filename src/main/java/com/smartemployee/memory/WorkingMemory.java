package com.smartemployee.memory;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Working memory backed by Redis.
 * Stores session-scoped context and conversation history.
 */
@Component
public class WorkingMemory {

    private static final Logger log = LoggerFactory.getLogger(WorkingMemory.class);
    private static final String KEY_PREFIX = "working-memory:";
    private static final Duration DEFAULT_TTL = Duration.ofHours(1);

    private final RedisTemplate<String, Object> redis;

    public WorkingMemory(RedisTemplate<String, Object> redis) {
        this.redis = redis;
    }

    /**
     * Store a value in working memory.
     */
    public void put(String sessionId, String key, Object value) {
        String redisKey = KEY_PREFIX + sessionId + ":" + key;
        redis.opsForValue().set(redisKey, value, DEFAULT_TTL);
    }

    /**
     * Retrieve a value from working memory.
     */
    public Object get(String sessionId, String key) {
        String redisKey = KEY_PREFIX + sessionId + ":" + key;
        return redis.opsForValue().get(redisKey);
    }

    /**
     * Delete a value from working memory.
     */
    public void remove(String sessionId, String key) {
        String redisKey = KEY_PREFIX + sessionId + ":" + key;
        redis.delete(redisKey);
    }

    /**
     * Clear all working memory for a session.
     */
    public void clearSession(String sessionId) {
        var keys = redis.keys(KEY_PREFIX + sessionId + ":*");
        if (keys != null && !keys.isEmpty()) {
            redis.delete(keys);
        }
    }
}
