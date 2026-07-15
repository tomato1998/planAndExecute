package com.smartemployee.lobster;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartemployee.common.exception.ErrorCode;
import com.smartemployee.common.exception.PipelineException;
import com.smartemployee.lobster.model.*;
import com.smartemployee.observability.TraceContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.*;

/**
 * Lobster 流水线 JSON 解析器。
 * <p>
 * 负责将 JSON 格式的流水线定义解析为 Pipeline 模型对象，主要职责：
 * <ul>
 *   <li>JSON 反序列化：通过 Jackson 将 JSON 字符串解析为 JsonNode 树</li>
 *   <li>节点解析：递归解析每个节点的 id、type、tool、params、condition、branches 等字段</li>
 *   <li>DAG 拓扑校验：检查节点 ID 唯一性、分支引用有效性</li>
 *   <li>重试策略解析：解析 retry 配置（最大重试次数、退避类型、初始延迟）</li>
 * </ul>
 * <p>
 * JSON 示例：
 * <pre>{@code
 * {
 *   "name": "crm-report",
 *   "nodes": [
 *     {"id": "step1", "type": "TOOL", "tool": "crm.sales.query", "params": {...}},
 *     {"id": "step2", "type": "CONDITION", "condition": "${input.vip}", "on_true": "step3", "on_false": "step4"}
 *   ],
 *   "output": "${nodes.step1.result.table}"
 * }
 * }</pre>
 */
@Component
public class PipelineParser {

    private static final Logger log = LoggerFactory.getLogger(PipelineParser.class);
    private final ObjectMapper objectMapper;

    public PipelineParser(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /**
     * 将 JSON 字符串解析为 Pipeline 模型对象。
     * 解析流程：JSON字符串 → JsonNode树 → Pipeline模型 → DAG校验
     *
     * @param json 流水线 JSON 定义
     * @return 解析好的 Pipeline 对象
     * @throws PipelineException JSON 格式错误或校验不通过时抛出
     */
    public Pipeline parse(String json) {
        try {
            JsonNode root = objectMapper.readTree(json);
            return parsePipeline(root);
        } catch (JsonProcessingException e) {
            throw new PipelineException(ErrorCode.PIPELINE_PARSE_ERROR,
                    "Invalid JSON: " + e.getMessage(), TraceContext.currentTraceId(), e);
        }
    }

    private Pipeline parsePipeline(JsonNode root) {
        // 解析流水线顶层字段（名称、描述、输出表达式、超时时间）
        String name = getRequiredString(root, "name");
        String description = getOptionalString(root, "description");
        String output = getOptionalString(root, "output");

        Duration timeout = root.has("timeout")
                ? parseDuration(root.get("timeout").asText())
                : Duration.ofSeconds(30);

        // 解析 nodes 数组（流水线的核心：节点列表）
        JsonNode nodesNode = root.get("nodes");
        if (nodesNode == null || !nodesNode.isArray()) {
            throw new PipelineException(ErrorCode.PIPELINE_PARSE_ERROR,
                    "Missing or invalid 'nodes' array", TraceContext.currentTraceId());
        }

        List<PipelineNode> nodes = new ArrayList<>();
        for (JsonNode nodeJson : nodesNode) {
            nodes.add(parseNode(nodeJson));
        }

        // DAG 校验：检查节点 ID 唯一性和分支引用有效性
        validateNodeReferences(nodes);

        log.debug("Parsed pipeline '{}' with {} nodes", name, nodes.size());
        return new Pipeline(name, description, nodes, output, timeout);
    }

    /**
     * 解析单个节点定义。根据 type 字段解析不同的节点属性：
     * - TOOL:     tool（插件能力名）、params（参数）、retry（重试策略）
     * - CONDITION: condition（条件表达式）、on_true/on_false（跳转目标）
     * - PARALLEL:  branches（分支节点数组）、aggregation（聚合策略）
     * - APPROVAL:  复用 timeout 字段作为审批超时时间
     * - ERROR:     message（错误信息）
     * - THINK:     prompt（决策 prompt 模板）、model_tier（模型等级）、on_true/on_false（跳转目标）
     * - AGENT:     agent_id（目标 Agent ID）、agent_task（任务描述，支持 ${} 插值）
     */
    private PipelineNode parseNode(JsonNode nodeJson) {
        String id = getRequiredString(nodeJson, "id");
        String typeStr = getRequiredString(nodeJson, "type").toUpperCase();

        NodeType type;
        try {
            type = NodeType.valueOf(typeStr);
        } catch (IllegalArgumentException e) {
            throw new PipelineException(ErrorCode.PIPELINE_PARSE_ERROR,
                    "Unknown node type: " + typeStr + " for node: " + id,
                    TraceContext.currentTraceId());
        }

        String tool = getOptionalString(nodeJson, "tool");
        Map<String, Object> params = parseParams(nodeJson.get("params"));
        String condition = getOptionalString(nodeJson, "condition");
        String onTrue = getOptionalString(nodeJson, "on_true");
        String onFalse = getOptionalString(nodeJson, "on_false");
        String aggregation = getOptionalString(nodeJson, "aggregation");
        String errorMessage = getOptionalString(nodeJson, "message");
        // THINK 节点专用字段
        String prompt = getOptionalString(nodeJson, "prompt");
        String modelTier = getOptionalString(nodeJson, "model_tier");
        // AGENT 节点专用字段
        String agentId = getOptionalString(nodeJson, "agent_id");
        String agentTask = getOptionalString(nodeJson, "agent_task");

        Duration timeout = nodeJson.has("timeout")
                ? parseDuration(nodeJson.get("timeout").asText())
                : Duration.ofSeconds(30);

        RetryPolicy retry = RetryPolicy.NO_RETRY;
        if (nodeJson.has("retry")) {
            retry = parseRetryPolicy(nodeJson.get("retry"));
        }

        List<PipelineNode> branches = new ArrayList<>();
        if (nodeJson.has("branches") && nodeJson.get("branches").isArray()) {
            for (JsonNode branchNode : nodeJson.get("branches")) {
                branches.add(parseNode(branchNode));
            }
        }

        return PipelineNode.builder()
                .id(id)
                .type(type)
                .tool(tool)
                .params(params)
                .condition(condition)
                .onTrue(onTrue)
                .onFalse(onFalse)
                .branches(branches)
                .aggregation(aggregation)
                .errorMessage(errorMessage)
                .timeout(timeout)
                .retry(retry)
                .prompt(prompt)
                .modelTier(modelTier)
                .agentId(agentId)
                .agentTask(agentTask)
                .build();
    }

    /**
     * 解析重试策略配置。
     * 示例: {"max": 3, "backoff": "exponential", "initialMs": 500}
     * backoff 支持 "fixed"（固定间隔）和 "exponential"（指数退避）两种模式。
     */
    private RetryPolicy parseRetryPolicy(JsonNode retryNode) {
        int max = retryNode.has("max") ? retryNode.get("max").asInt() : 0;
        String backoffStr = retryNode.has("backoff") ? retryNode.get("backoff").asText() : "fixed";
        long initialMs = retryNode.has("initialMs") ? retryNode.get("initialMs").asLong() : 1000;

        BackoffType backoff = BackoffType.EXPONENTIAL.name().equalsIgnoreCase(backoffStr)
                ? BackoffType.EXPONENTIAL : BackoffType.FIXED;

        return new RetryPolicy(max, backoff, initialMs);
    }

    /** 解析节点参数 Map，支持任意嵌套结构（通过 Jackson convertValue）。 */
    private Map<String, Object> parseParams(JsonNode paramsNode) {
        if (paramsNode == null) {
            return Map.of();
        }
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> result = objectMapper.convertValue(paramsNode, Map.class);
            return result;
        } catch (Exception e) {
            return Map.of();
        }
    }

    /**
     * DAG 拓扑校验：
     * 1. 检查所有节点 ID 唯一（不允许重复）
     * 2. 检查 CONDITION/THINK 节点的 on_true/on_false 引用的目标节点是否存在
     * 3. 检查 THINK 节点必须有 prompt 字段
     */
    private void validateNodeReferences(List<PipelineNode> nodes) {
        Set<String> nodeIds = new HashSet<>();
        for (PipelineNode node : nodes) {
            if (node.id() == null || node.id().isBlank()) {
                throw new PipelineException(ErrorCode.PIPELINE_PARSE_ERROR,
                        "Node missing required 'id' field", TraceContext.currentTraceId());
            }
            if (!nodeIds.add(node.id())) {
                throw new PipelineException(ErrorCode.PIPELINE_PARSE_ERROR,
                        "Duplicate node id: " + node.id(), TraceContext.currentTraceId());
            }
        }

        // 校验 on_true/on_false 引用的目标节点是否存在（CONDITION 和 THINK 节点都有分支跳转）
        for (PipelineNode node : nodes) {
            if (node.type() == NodeType.CONDITION || node.type() == NodeType.THINK) {
                if (node.onTrue() != null && !nodeIds.contains(node.onTrue())) {
                    throw new PipelineException(ErrorCode.PIPELINE_NODE_NOT_FOUND,
                            "on_true references unknown node: " + node.onTrue(),
                            TraceContext.currentTraceId());
                }
                if (node.onFalse() != null && !nodeIds.contains(node.onFalse())) {
                    throw new PipelineException(ErrorCode.PIPELINE_NODE_NOT_FOUND,
                            "on_false references unknown node: " + node.onFalse(),
                            TraceContext.currentTraceId());
                }
            }
        }

        // 校验 THINK 节点必须有 prompt 字段
        for (PipelineNode node : nodes) {
            if (node.type() == NodeType.THINK) {
                if (node.prompt() == null || node.prompt().isBlank()) {
                    throw new PipelineException(ErrorCode.PIPELINE_PARSE_ERROR,
                            "THINK node '" + node.id() + "' missing required 'prompt' field",
                            TraceContext.currentTraceId());
                }
            }
        }

        // 校验 AGENT 节点必须有 agent_id 和 agent_task 字段
        for (PipelineNode node : nodes) {
            if (node.type() == NodeType.AGENT) {
                if (node.agentId() == null || node.agentId().isBlank()) {
                    throw new PipelineException(ErrorCode.PIPELINE_PARSE_ERROR,
                            "AGENT node '" + node.id() + "' missing required 'agent_id' field",
                            TraceContext.currentTraceId());
                }
                if (node.agentTask() == null || node.agentTask().isBlank()) {
                    throw new PipelineException(ErrorCode.PIPELINE_PARSE_ERROR,
                            "AGENT node '" + node.id() + "' missing required 'agent_task' field",
                            TraceContext.currentTraceId());
                }
            }
        }
    }

    /** 解析时间字符串为 Duration，支持 "30s"、"5m"、"500ms"、"30" 四种格式。 */
    private Duration parseDuration(String durationStr) {
        if (durationStr == null || durationStr.isBlank()) {
            return Duration.ofSeconds(30);
        }
        durationStr = durationStr.trim().toLowerCase();
        if (durationStr.endsWith("s")) {
            return Duration.ofSeconds(Long.parseLong(durationStr.substring(0, durationStr.length() - 1)));
        } else if (durationStr.endsWith("m")) {
            return Duration.ofMinutes(Long.parseLong(durationStr.substring(0, durationStr.length() - 1)));
        } else if (durationStr.endsWith("ms")) {
            return Duration.ofMillis(Long.parseLong(durationStr.substring(0, durationStr.length() - 2)));
        }
        return Duration.ofSeconds(Long.parseLong(durationStr));
    }

    private String getRequiredString(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || !value.isTextual() || value.asText().isBlank()) {
            throw new PipelineException(ErrorCode.PIPELINE_PARSE_ERROR,
                    "Missing required field: " + field, TraceContext.currentTraceId());
        }
        return value.asText();
    }

    private String getOptionalString(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value != null && value.isTextual()) {
            return value.asText();
        }
        return null;
    }
}
