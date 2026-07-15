package com.smartemployee.agent;

/**
 * Represents an agent capability (domain it can handle).
 */
public record Capability(
        String name,
        String description
) {}
