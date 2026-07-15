package com.smartemployee.memory;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Domain memory for storing task experiences with quality metrics.
 * Uses in-memory storage (TODO: replace with MySQL/Milvus).
 *
 * Features:
 * - Confidence scoring with decay
 * - Hit count tracking
 * - Time-based expiration (default 90 days)
 * - Quality-based cleanup
 */
@Component
public class DomainMemory {

    private static final Logger log = LoggerFactory.getLogger(DomainMemory.class);

    // In-memory storage (TODO: replace with MySQL queries)
    private final Map<Long, Experience> store = new ConcurrentHashMap<>();
    private long nextId = 1;

    /**
     * Recall relevant experiences for a given domain and query.
     * Filters by: not expired, not FAILED level.
     * Sorted by: weighted score of confidence + hit count + time decay.
     */
    public List<Experience> recall(String domain, String query, int topK) {
        return store.values().stream()
                .filter(e -> e.domain().equals(domain))
                .filter(e -> e.expireAt() == null || e.expireAt().isAfter(Instant.now()))
                .filter(e -> e.level() != ExperienceLevel.FAILED)
                .sorted(Comparator.comparingDouble(
                        (Experience e) -> computeScore(e)).reversed())
                .limit(topK)
                .toList();
    }

    /**
     * Store a new experience.
     */
    public Experience store(Experience experience) {
        long id = nextId++;
        Experience stored = new Experience(
                id, experience.domain(), experience.taskDescription(),
                experience.approach(), experience.result(), experience.level(),
                experience.confidence(), experience.hitCount(),
                experience.createdAt(), experience.expireAt(), experience.lastHitAt()
        );
        store.put(id, stored);
        log.debug("Stored experience: domain={}, task={}", stored.domain(), stored.taskDescription());
        return stored;
    }

    /**
     * Record a hit on an experience (boosts confidence and hit count).
     */
    public void recordHit(long experienceId) {
        Experience existing = store.get(experienceId);
        if (existing != null) {
            double newConfidence = Math.min(1.0, existing.confidence() + 0.05);
            Experience updated = new Experience(
                    existing.id(), existing.domain(), existing.taskDescription(),
                    existing.approach(), existing.result(), existing.level(),
                    newConfidence, existing.hitCount() + 1,
                    existing.createdAt(), existing.expireAt(), Instant.now()
            );
            store.put(experienceId, updated);
        }
    }

    /**
     * Periodic cleanup of low-quality, stale memories.
     * Runs daily at 3 AM.
     */
    @Scheduled(cron = "0 0 3 * * ?")
    public void cleanupExpiredMemories() {
        Instant cutoff = Instant.now().minus(Duration.ofDays(30));
        int removed = 0;

        Iterator<Map.Entry<Long, Experience>> it = store.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Long, Experience> entry = it.next();
            Experience exp = entry.getValue();

            boolean expired = exp.expireAt() != null && exp.expireAt().isBefore(Instant.now());
            boolean lowQuality = exp.confidence() < 0.1
                    && (exp.lastHitAt() == null || exp.lastHitAt().isBefore(cutoff));

            if (expired || lowQuality) {
                it.remove();
                removed++;
            }
        }

        if (removed > 0) {
            log.info("Memory cleanup: removed {} expired/low-quality experiences", removed);
        }
    }

    /**
     * Compute a weighted score for ranking experiences.
     * Score = 0.5 * confidence + 0.3 * log(hitCount + 1) + 0.2 * timeDecay
     */
    private double computeScore(Experience e) {
        double confidenceScore = e.confidence() * 0.5;
        double hitScore = Math.log(e.hitCount() + 1) * 0.3;
        double timeDecayScore = timeDecay(e.lastHitAt()) * 0.2;
        return confidenceScore + hitScore + timeDecayScore;
    }

    /**
     * Time decay: more recently hit experiences get higher scores.
     * 30-day half-life exponential decay.
     */
    private double timeDecay(Instant lastHit) {
        if (lastHit == null) return 0.0;
        long daysSince = Duration.between(lastHit, Instant.now()).toDays();
        return Math.exp(-daysSince / 30.0);
    }
}
