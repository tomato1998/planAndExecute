package com.smartemployee.lobster.model;

import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * 流水线节点定义。
 * 支持 TOOL、CONDITION、PARALLEL、APPROVAL、ERROR、THINK、AGENT 七种类型。
 */
public record PipelineNode(
        String id,
        NodeType type,
        String tool,
        Map<String, Object> params,
        String condition,
        String onTrue,
        String onFalse,
        List<String> dependsOn,
        List<PipelineNode> branches,
        String aggregation,
        String errorMessage,
        Duration timeout,
        RetryPolicy retry,
        /** THINK 节点的决策 prompt 模板（支持 ${} 变量插值） */
        String prompt,
        /** THINK 节点的模型等级：SMALL / MEDIUM / LARGE（默认 SMALL） */
        String modelTier,
        /** AGENT 节点: 目标 Agent ID，如 "sales-agent" */
        String agentId,
        /** AGENT 节点: 任务描述（支持 ${} 变量插值） */
        String agentTask
) {

    /**
     * Builder for PipelineNode.
     */
    public static Builder builder() {
        return new Builder();
    }

    public static class Builder {
        private String id;
        private NodeType type;
        private String tool;
        private Map<String, Object> params;
        private String condition;
        private String onTrue;
        private String onFalse;
        private List<String> dependsOn;
        private List<PipelineNode> branches;
        private String aggregation;
        private String errorMessage;
        private Duration timeout = Duration.ofSeconds(30);
        private RetryPolicy retry;
        private String prompt;
        private String modelTier;
        private String agentId;
        private String agentTask;

        public Builder id(String id) { this.id = id; return this; }
        public Builder type(NodeType type) { this.type = type; return this; }
        public Builder tool(String tool) { this.tool = tool; return this; }
        public Builder params(Map<String, Object> params) { this.params = params; return this; }
        public Builder condition(String condition) { this.condition = condition; return this; }
        public Builder onTrue(String onTrue) { this.onTrue = onTrue; return this; }
        public Builder onFalse(String onFalse) { this.onFalse = onFalse; return this; }
        public Builder dependsOn(List<String> dependsOn) { this.dependsOn = dependsOn; return this; }
        public Builder branches(List<PipelineNode> branches) { this.branches = branches; return this; }
        public Builder aggregation(String aggregation) { this.aggregation = aggregation; return this; }
        public Builder errorMessage(String errorMessage) { this.errorMessage = errorMessage; return this; }
        public Builder timeout(Duration timeout) { this.timeout = timeout; return this; }
        public Builder retry(RetryPolicy retry) { this.retry = retry; return this; }
        public Builder prompt(String prompt) { this.prompt = prompt; return this; }
        public Builder modelTier(String modelTier) { this.modelTier = modelTier; return this; }
        public Builder agentId(String agentId) { this.agentId = agentId; return this; }
        public Builder agentTask(String agentTask) { this.agentTask = agentTask; return this; }

        public PipelineNode build() {
            return new PipelineNode(id, type, tool, params, condition, onTrue, onFalse,
                    dependsOn, branches, aggregation, errorMessage, timeout, retry,
                    prompt, modelTier, agentId, agentTask);
        }
    }
}
