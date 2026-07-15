-- ============================================
-- Lobster Pipeline Engine - Database Schema
-- ============================================

USE smart_employee;

-- Session table
CREATE TABLE IF NOT EXISTS sessions (
    id VARCHAR(64) PRIMARY KEY,
    user_id VARCHAR(100) NOT NULL,
    tenant_id VARCHAR(100) NOT NULL,
    status ENUM('ACTIVE','CLOSED') DEFAULT 'ACTIVE',
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    INDEX idx_user (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Intent rules table
CREATE TABLE IF NOT EXISTS intent_rules (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    pattern VARCHAR(500) NOT NULL,
    agent_id VARCHAR(100) NOT NULL,
    risk_level VARCHAR(20) DEFAULT 'LOW',
    priority INT DEFAULT 0,
    enabled BOOLEAN DEFAULT TRUE,
    description VARCHAR(200),
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Plugin registry table
CREATE TABLE IF NOT EXISTS plugins (
    id VARCHAR(100) PRIMARY KEY,
    name VARCHAR(200) NOT NULL,
    version VARCHAR(50) NOT NULL,
    capabilities JSON,
    permissions JSON,
    metadata JSON,
    status ENUM('ACTIVE','DISABLED') DEFAULT 'ACTIVE',
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Idempotency records table (plugin call deduplication)
CREATE TABLE IF NOT EXISTS idempotency_records (
    idempotency_key VARCHAR(200) PRIMARY KEY,
    plugin_name VARCHAR(100) NOT NULL,
    result JSON,
    status VARCHAR(50) NOT NULL,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    expires_at TIMESTAMP NOT NULL,
    INDEX idx_expires (expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Approval records table
CREATE TABLE IF NOT EXISTS approvals (
    id VARCHAR(64) PRIMARY KEY,
    execution_id VARCHAR(64) NOT NULL,
    node_id VARCHAR(100) NOT NULL,
    trace_id VARCHAR(64),
    session_id VARCHAR(64),
    description TEXT NOT NULL,
    status ENUM('PENDING','APPROVED','REJECTED','TIMEOUT') DEFAULT 'PENDING',
    approver VARCHAR(100),
    approved_at TIMESTAMP NULL,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    expires_at TIMESTAMP NOT NULL,
    INDEX idx_status (status),
    INDEX idx_execution (execution_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Audit logs table
CREATE TABLE IF NOT EXISTS audit_logs (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    trace_id VARCHAR(64) NOT NULL,
    session_id VARCHAR(64),
    user_id VARCHAR(100),
    agent_id VARCHAR(100),
    action VARCHAR(200) NOT NULL,
    input_summary TEXT,
    output_summary TEXT,
    status VARCHAR(50) NOT NULL,
    error_code INT,
    duration_ms BIGINT,
    token_consumed INT DEFAULT 0,
    error_message TEXT,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_trace (trace_id),
    INDEX idx_session (session_id),
    INDEX idx_user (user_id),
    INDEX idx_created (created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Domain experiences table (Milvus alternative using MySQL)
CREATE TABLE IF NOT EXISTS experiences (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    domain VARCHAR(100) NOT NULL,
    task_description TEXT NOT NULL,
    approach TEXT,
    result TEXT,
    level VARCHAR(20) NOT NULL,
    confidence DOUBLE DEFAULT 0.3,
    hit_count INT DEFAULT 0,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    expire_at TIMESTAMP NULL,
    last_hit_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_domain (domain),
    INDEX idx_level (level),
    INDEX idx_confidence (confidence)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
