package com.smartemployee.memory;

import org.springframework.stereotype.Component;

import java.util.List;

/**
 * High-level memory service that coordinates between WorkingMemory and DomainMemory.
 */
@Component
public class MemoryService {

    private final WorkingMemory workingMemory;
    private final DomainMemory domainMemory;

    public MemoryService(WorkingMemory workingMemory, DomainMemory domainMemory) {
        this.workingMemory = workingMemory;
        this.domainMemory = domainMemory;
    }

    /**
     * Store a working memory entry for a session.
     */
    public void storeWorkingMemory(String sessionId, String key, Object value) {
        workingMemory.put(sessionId, key, value);
    }

    /**
     * Retrieve a working memory entry for a session.
     */
    public Object getWorkingMemory(String sessionId, String key) {
        return workingMemory.get(sessionId, key);
    }

    /**
     * Recall domain experiences relevant to the given query.
     */
    public List<Experience> recallDomainExperiences(String domain, String query, int topK) {
        return domainMemory.recall(domain, query, topK);
    }

    /**
     * Store a new domain experience.
     */
    public Experience storeExperience(Experience experience) {
        return domainMemory.store(experience);
    }

    /**
     * Record that an experience was used (hit).
     */
    public void recordExperienceHit(long experienceId) {
        domainMemory.recordHit(experienceId);
    }

    /**
     * Clear session working memory.
     */
    public void clearSession(String sessionId) {
        workingMemory.clearSession(sessionId);
    }
}
