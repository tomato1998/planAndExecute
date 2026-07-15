package com.smartemployee.memory;

import java.time.Instant;

/**
 * Represents a domain experience (memory) with quality metrics.
 * Used for recalling past solutions to similar tasks.
 */
public record Experience(
        Long id,
        String domain,
        String taskDescription,
        String approach,
        String result,
        ExperienceLevel level,
        double confidence,
        int hitCount,
        Instant createdAt,
        Instant expireAt,
        Instant lastHitAt
) {
    /**
     * Create a new experience with defaults.
     */
    public static Experience create(String domain, String taskDescription,
                                    String approach, String result, ExperienceLevel level) {
        Instant now = Instant.now();
        return new Experience(
                null, domain, taskDescription, approach, result, level,
                0.3, 0, now,
                now.plusSeconds(90L * 24 * 60 * 60), // 90 days
                now
        );
    }
}
