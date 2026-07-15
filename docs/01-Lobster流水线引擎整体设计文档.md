# Lobster 流水线引擎整体设计文档

## 1. 项目概述

### 1.1 定位

Lobster 是 LLM 与底层工具之间的**声明式任务编排引擎**，核心理念为 **"LLM-as-Planner + Engine-as-Executor"**：

- **LLM 只负责一次性任务规划**：将用户自然语言任务翻译为 JSON 流水线定义
- **引擎负责确定性、可靠地执行**：解析 JSON 后按节点类型高速执行，无需每步回调 LLM

这种设计解决了纯 ReAct 模式（LLM-in-the-loop）的核心痛点：每步调用 LLM 导致的延迟、成本和不可预测性。

### 1.2 核心价值

| 价值 | 说明 |
|------|------|
| 确定性执行 | JSON 解析后执行路径确定，不依赖 LLM 反复决策 |
| 丰富控制流 | 条件分支、并行执行、审批闸点、错误终止 — LLM 自身无法实现 |
| 可观测性 | 每个节点有完整的执行记录（状态、结果、耗时） |
| 可靠性 | 重试策略（固定/指数退避）、幂等键去重、超时保护 |
| 低成本 | LLM 仅调用 1 次生成流水线，后续由引擎执行（仅在 THINK 节点按需回调） |
| 可扩展 | 新增 Plugin 只需注册到 PluginRegistry，新增 Agent 只需注册到 AgentRegistry |

---

## 2. 核心架构

### 2.1 三层架构图

```
                    用户自然语言请求
                          |
                          v
            +----------------------------+
            |   DomainAgent (Agent 层)    |
            |  - 回忆历史经验              |
            |  - 构建 Prompt              |
            |  - 调用 LLM 生成 JSON       |
            |  - 错误纠正重试 (最多3次)    |
            +----------------------------+
                          | JSON 流水线定义
                          v
            +----------------------------+
            |   Lobster Engine (引擎层)   |
            |  PipelineParser  -- 解析    |
            |  PipelineExecutor -- 执行   |
            |  ExpressionEvaluator -- 求值|
            |  NodeExecutor -- 工具调用   |
            |  ParallelAggregator -- 并行 |
            |  ApprovalGate -- 审批       |
            +----------------------------+
                |                    |
                v                    v
    +-------------------+   +-------------------+
    | PluginRegistry    |   | AgentRegistry     |
    | (Plugin 工具层)   |   | (Agent 智能体层)  |
    | - CRM 查询        |   | - SalesAgent      |
    | - HTTP 调用       |   | - FinanceAgent    |
    | - 数据格式化      |   | - ...             |
    +-------------------+   +-------------------+
```

### 2.2 核心组件清单

| 组件类 | 职责 | 所在包 |
|--------|------|--------|
| `DomainAgent` | Agent 抽象基类，LLM 驱动流水线生成 + 错误纠正重试 | `com.smartemployee.agent` |
| `SupervisorAgent` | 顶层路由 Agent，LLM 任务拆解 + 串行/并行调度 + 结果合并 | `com.smartemployee.agent` |
| `AgentRegistry` | Agent 注册表，Spring 自动发现 + agentId 索引 | `com.smartemployee.agent` |
| `PipelineParser` | JSON 解析器，Jackson 反序列化 + DAG 拓扑校验 | `com.smartemployee.lobster` |
| `PipelineExecutor` | 核心编排器，驱动节点链式执行（七种节点类型分派） | `com.smartemployee.lobster` |
| `NodeExecutor` | 单节点执行器，TOOL 节点的插件调用 + 重试 + 超时 | `com.smartemployee.lobster` |
| `ExpressionEvaluator` | 表达式求值器，SpEL + `${}` 变量插值 | `com.smartemployee.lobster` |
| `VariableResolver` | 变量解析器，批量解析节点参数中的占位符 | `com.smartemployee.lobster` |
| `ParallelAggregator` | 并行聚合器，多分支并发执行 + 结果聚合 | `com.smartemployee.lobster` |
| `ApprovalGate` | 审批闸点，等待人工审批 / 超时自动拒绝 | `com.smartemployee.lobster` |
| `IdempotencyKeyGenerator` | 幂等键生成器，`executionId:nodeId:attempt` 格式 | `com.smartemployee.lobster` |
| `TraceCollector` | 链路追踪收集器 | `com.smartemployee.observability` |

### 2.3 数据模型

| 模型类 | 说明 |
|--------|------|
| `Pipeline` | 流水线定义：name, description, nodes(节点列表), output(输出表达式), timeout |
| `PipelineNode` | 节点定义：17 字段 record（id, type, tool, params, condition, onTrue, onFalse, dependsOn, branches, aggregation, errorMessage, timeout, retry, prompt, modelTier, agentId, agentTask） |
| `PipelineResult` | 执行结果：status, output, errorMessage, durationMs, nodeExecutions |
| `NodeExecution` | 单节点执行记录：nodeId, status, result, errorMessage, startTime, endTime, retryCount |
| `NodeType` | 节点类型枚举：TOOL, CONDITION, PARALLEL, APPROVAL, ERROR, THINK, AGENT |
| `RetryPolicy` | 重试策略：max(最大重试次数), backoff(退避类型), initialMs(初始延迟) |
| `TaskPlan` | Supervisor 任务计划：summary, subTasks, mergeStrategy |
| `SubTask` | 子任务定义：agentId, task, input, parallel |

---

## 3. 七种节点类型详解

### 3.1 TOOL -- 工具/插件调用节点

调用具体 Plugin 的 capability 并获取结果。

```json
{
  "id": "query-sales",
  "type": "TOOL",
  "tool": "crm.sales.query",
  "params": {
    "month": "${input.month}",
    "region": "华东"
  },
  "retry": { "max": 3, "backoff": "exponential", "initialMs": 500 },
  "timeout": "10s"
}
```

**执行语义**：
1. `VariableResolver.resolveAll()` 解析 params 中的 `${}` 占位符
2. `PluginRegistry.getPlugin(tool)` 查找插件
3. 在 `pluginExecutorPool` 线程池中异步执行
4. 结果存入 `contextData["nodes"][nodeId]["result"]`

### 3.2 CONDITION -- 条件分支节点

根据 SpEL 表达式求值结果跳转到不同目标节点。

```json
{
  "id": "check-vip",
  "type": "CONDITION",
  "condition": "${input.vip} == true",
  "on_true": "vip-handler",
  "on_false": "normal-handler"
}
```

**执行语义**：
1. `ExpressionEvaluator.isTrue()` 对条件表达式求值
2. 根据结果选择 `on_true` 或 `on_false` 指向的目标节点
3. 递归执行目标节点

### 3.3 PARALLEL -- 并行执行节点

同时执行多个分支，所有分支完成后聚合结果。

```json
{
  "id": "parallel-analysis",
  "type": "PARALLEL",
  "aggregation": "all_success",
  "branches": [
    { "id": "branch-sales", "type": "TOOL", "tool": "crm.sales.query", "params": {...} },
    { "id": "branch-finance", "type": "TOOL", "tool": "finance.report", "params": {...} }
  ]
}
```

**执行语义**：
1. `ParallelAggregator.executeParallel()` 并发启动所有分支
2. `CompletableFuture.allOf()` 等待所有分支完成
3. 聚合策略：`all_success`（默认，任一失败则整体失败）或 `partial_allowed`（允许部分失败）
4. 结果格式：`Map{branchId -> branchResult}`

### 3.4 APPROVAL -- 人工审批闸点

流水线执行到此暂停，等待人工确认。

```json
{
  "id": "approve-discount",
  "type": "APPROVAL",
  "timeout": "30m"
}
```

**执行语义**：
1. `ApprovalGate.waitForApproval()` 等待审批
2. 审批通过则继续执行后续节点
3. 审批拒绝或超时则抛出 `PipelineException(PIPELINE_APPROVAL_REJECTED)`

### 3.5 ERROR -- 错误终止节点

立即终止流水线并抛出指定错误。

```json
{
  "id": "terminate",
  "type": "ERROR",
  "message": "不满足执行条件，流水线终止"
}
```

**执行语义**：立即抛出 `PipelineException`，终止整条流水线。

### 3.6 THINK -- LLM 动态决策节点

在执行过程中回调 LLM 做一次轻量决策（ReAct 模式的折中）。

```json
{
  "id": "decide-action",
  "type": "THINK",
  "prompt": "根据以下数据判断是否需要升级处理：\n查询结果：${nodes.query-sales.result}",
  "model_tier": "SMALL",
  "on_true": "escalate",
  "on_false": "normal-end",
  "timeout": "15s"
}
```

**执行语义**：
1. `ExpressionEvaluator` 对 prompt 做变量插值
2. 构建 system + user 消息，约束输出 `{"decision": true/false, "reason": "..."}`
3. 调用 LLM（默认 SMALL 模型，低延迟低成本）
4. **防御性三级回退解析**：直接解析 → 剥离 markdown 后重试 → 默认 decision=false
5. 根据 decision 跳转到 `on_true` 或 `on_false` 目标节点

### 3.7 AGENT -- Agent 调用节点

将子任务委派给另一个领域 Agent 执行。

```json
{
  "id": "delegate-finance",
  "type": "AGENT",
  "agent_id": "finance-agent",
  "agent_task": "根据以下销售数据生成财务报告：${nodes.query-sales.result}"
}
```

**执行语义**：
1. `ExpressionEvaluator` 对 `agentTask` 做变量插值
2. `AgentRegistry.getAgent(agentId)` 查找目标 Agent
3. 构建子 `AgentContext`（继承 traceId，新 sessionId）
4. 调用 `agent.handle(agentTask, input, subCtx)`
5. 提取 `AgentResult.data` 作为节点结果

---

## 4. 数据流机制

### 4.1 contextData 共享上下文

流水线执行期间，所有节点共享一个 `ConcurrentHashMap<String, Object>` 数据总线：

```
contextData = {
    "input": { "month": "2024-01", "vip": true, ... },   // 外部传入的原始参数
    "nodes": {
        "query-sales": { "result": { "records": [...], "total": 150 } },
        "check-vip":   { "result": true },
        "step3":       { "result": "formatted output..." }
    }
}
```

### 4.2 变量插值语法

后续节点通过 `${nodes.<nodeId>.result.<field>}` 引用前序节点的输出：

| 表达式 | 说明 |
|--------|------|
| `${input.month}` | 引用输入参数 month |
| `${nodes.query-sales.result.total}` | 引用 query-sales 节点的 result.total 字段 |
| `${nodes.parallel1.result['branch-sales']}` | 引用并行节点的某个分支结果（bracket 记法） |
| `${input.vip} == true` | 条件表达式，用于 CONDITION 节点 |

### 4.3 表达式求值策略（两级回退）

`ExpressionEvaluator.evaluate()` 的解析流程：

1. **快速路径**：纯单变量引用（如 `${input.month}`），直接通过 `resolvePath()` 按 dot 分段遍历 Map 取值
2. **混合模式**：对表达式中每个 `${}` 变量预解析，替换为 SpEL 变量 `#_v0`, `#_v1`...
3. **回退模式**：预解析失败的路径转为 SpEL 语法 `#nodes['xxx'].result`，交由 SpEL 引擎求值
4. **文本模板快速路径**：所有变量都解析成功且包含非 SpEL 字面文本（如中文），直接字符串拼接返回，避免 SpEL EL1082E 错误

---

## 5. 执行引擎

### 5.1 异步执行模型

基于 `CompletableFuture` 链式异步调用，使用独立线程池 `pipelineExecutorPool` 与其他模块隔离：

```
PipelineExecutor.execute()
    |
    ├── 初始化 contextData + executions
    ├── 收集 branchTargets（防穿透）
    ├── 查找入口节点（无 dependsOn 依赖）
    |
    └── executeFromNode() -- 递归驱动节点链
         |
         ├── TOOL     → nodeExecutor.executeToolNode()  → thenCompose(next)
         ├── CONDITION→ expressionEvaluator.isTrue()    → 跳转目标节点
         ├── PARALLEL → parallelAggregator.executeParallel() → thenCompose(next)
         ├── APPROVAL → approvalGate.waitForApproval()  → thenCompose(next)
         ├── ERROR    → throw PipelineException (终止)
         ├── THINK    → executeThinkNode()              → 跳转目标节点
         └── AGENT    → executeAgentNode()              → thenCompose(next)
```

### 5.2 分支目标保护机制

CONDITION 和 THINK 节点的 `on_true` / `on_false` 指向的目标节点在执行完后**不再继续顺序执行**，避免穿透到其他分支的节点。

实现方式：执行前收集所有被引用的目标节点 ID 到 `branchTargets` 集合，执行时检查 `isBranchTarget` 标志。

### 5.3 重试机制

`NodeExecutor.executeWithRetry()` 支持两种退避策略：

| 退避类型 | 说明 | 计算方式 |
|----------|------|----------|
| `FIXED` | 固定间隔 | `initialMs`（每次等待相同时间） |
| `EXPONENTIAL` | 指数退避 | `initialMs * 2^(attempt-1)` |

**不可重试的异常**：`PARAM_INVALID`（参数无效）、`FORBIDDEN`（权限不足）、`PLUGIN_NOT_FOUND`（插件不存在）。

### 5.4 幂等保证

每次执行生成唯一的幂等键，格式为 `executionId:nodeId:attempt`，确保重试时不会重复执行。

### 5.5 超时控制

通过 `CompletableFuture.orTimeout()` 实现节点级别的超时保护，超时后抛出 `TimeoutException`。

---

## 6. 多智能体编排

### 6.1 双层调度架构

```
用户请求
    |
    v
[SupervisorAgent]  -- LLM 分析任务 --> 拆解为子任务列表 (TaskPlan)
    |
    |-- 子任务1 --> SalesAgent.handle()      (串行)
    |-- 子任务2 --> FinanceAgent.handle()    (串行)
    |-- 子任务3 --> 并行执行 [SalesAgent, FinanceAgent]
    |
    v
[mergeResults] --> 返回用户
```

同时，单个 Agent 的流水线中可以嵌入 AGENT 节点调用其他 Agent：

```
SalesAgent 的流水线:
  TOOL(query_sales) --> AGENT(finance-agent, "财务分析") --> TOOL(format_report)
```

### 6.2 SupervisorAgent 核心流程

**dispatch()** 方法：

1. **planTasks()** -- 调用 LLM 拆解用户请求，生成 `TaskPlan`
   - Prompt 中列出所有可用 Agent 及其 capabilities
   - 要求输出 JSON: `{summary, subTasks: [{agentId, task, input, parallel}], mergeStrategy}`
   - 防御性三级回退解析（直接解析 → 剥离 markdown → 单 Agent 兜底）

2. **executePlan()** -- 按 parallel 字段分组调度
   - `parallel=false` → 串行 `thenCompose` 链式执行
   - `parallel=true` → 连续并行任务 `CompletableFuture.allOf` 批量并发
   - 每个子任务构建独立的子 `AgentContext`（继承 traceId）

3. **mergeResults()** -- 三种合并策略

| 策略 | 说明 |
|------|------|
| `concat` | 将所有子任务结果拼接为字符串（默认） |
| `map` | 按 agentId 索引为 `Map{agentId -> result}` |
| `llm_summary` | 再调用 LLM 对所有结果做智能摘要 |

### 6.3 AgentRegistry 自动发现

```java
@Component
public class AgentRegistry {
    public AgentRegistry(List<DomainAgent> agentList) {
        // Spring 自动注入所有 DomainAgent 实现，按 getId() 建立索引
        for (DomainAgent agent : agentList) {
            agents.put(agent.getId(), agent);
        }
    }
}
```

新增 Agent 只需继承 `DomainAgent` 并添加 `@Component` 注解，即可被自动注册。

---

## 7. 扩展机制

### 7.1 新增 Plugin（工具）

1. 实现 `Plugin` 接口，定义 `execute(tool, params, ctx)` 方法
2. 添加 `@Component` 注解注册为 Spring Bean
3. `PluginRegistry` 自动发现并注册

无需修改任何引擎代码，LLM 的 Prompt 中会自动包含新工具的描述。

### 7.2 新增 Agent（领域智能体）

1. 继承 `DomainAgent`，实现 `getId()`, `getName()`, `getDomain()`, `getCapabilities()`, `handle()` 方法
2. 添加 `@Component` 注解
3. `AgentRegistry` 自动发现并注册
4. 在 `DomainAgent.buildPipelinePrompt()` 中更新可用 Agent 列表

### 7.3 新增节点类型

1. 在 `NodeType` 枚举中新增类型
2. 在 `PipelineNode` record 中新增对应字段
3. 在 `PipelineParser.parseNode()` 中解析新字段
4. 在 `PipelineParser.validateNodeReferences()` 中新增校验规则
5. 在 `PipelineExecutor.executeFromNode()` 的 switch 中新增执行分支

---

## 8. 关键设计决策

| 决策点 | 方案 | 理由 |
|--------|------|------|
| 编排模式 | 声明式 JSON 流水线 | LLM 只调用一次，后续由引擎确定性执行，成本低、速度快 |
| 异步模型 | CompletableFuture 链 | Java 原生异步原语，无需额外依赖，支持 thenCompose/allOf 组合 |
| 数据传递 | ConcurrentHashMap contextData | 线程安全的全局数据总线，支持跨节点引用 |
| 表达式引擎 | SpEL + `${}` 两级回退 | SpEL 提供强大的表达式能力，`${}` 提供更直观的路径引用 |
| 线程池隔离 | pipelineExecutorPool / pluginExecutorPool | 流水线编排与插件执行使用不同线程池，避免相互阻塞 |
| LLM JSON 解析 | 防御性三级回退 | 直接解析 → 剥离 markdown → 默认值，确保不因 LLM 格式问题而崩溃 |
| Supervisor 路由 | LLM 动态拆解 | 灵活适应不同任务组合，无需硬编码路由规则 |
| 并行执行 | CompletableFuture.allOf | 复用现有异步模型，无需额外线程池 |
| 串行数据传递 | 前一个 SubTask 结果写入后一个的 input | 复用 contextData 机制 |
| AGENT 节点 vs 插件 | AGENT 调用完整 Agent（含 LLM 生成流水线） | Agent 比 Plugin 更高层，可自主决策执行方案 |
| 结果合并 | 三种策略可选 | concat 简单、map 结构化、llm_summary 智能但多一次 LLM 调用 |
| 重试策略 | fixed + exponential 两种退避 | 覆盖大多数重试场景，配置简单 |
| 幂等保证 | executionId:nodeId:attempt | 确保重试不会导致重复执行 |

---

## 9. 完整执行示例

以下是一个包含 TOOL + CONDITION + AGENT 节点的完整流水线 JSON：

```json
{
  "name": "sales-finance-report",
  "description": "查询销售数据并根据 VIP 状态决定是否生成财务报告",
  "nodes": [
    {
      "id": "query-sales",
      "type": "TOOL",
      "tool": "crm.sales.query",
      "params": { "month": "${input.month}" },
      "retry": { "max": 2, "backoff": "exponential", "initialMs": 500 },
      "timeout": "10s"
    },
    {
      "id": "check-vip",
      "type": "CONDITION",
      "condition": "${input.vip} == true",
      "on_true": "finance-analysis",
      "on_false": "format-result"
    },
    {
      "id": "finance-analysis",
      "type": "AGENT",
      "agent_id": "finance-agent",
      "agent_task": "根据销售数据 ${nodes.query-sales.result} 生成财务分析报告"
    },
    {
      "id": "format-result",
      "type": "TOOL",
      "tool": "data.formatter",
      "params": { "data": "${nodes.query-sales.result}", "format": "table" }
    }
  ],
  "output": "${nodes.format-result.result}",
  "timeout": "60s"
}
```

**执行流程**：
1. `query-sales` → 调用 CRM 插件查询销售数据 → 结果存入 `nodes.query-sales.result`
2. `check-vip` → 判断 `input.vip == true` → 跳转到 `finance-analysis` 或 `format-result`
3. 若 VIP → `finance-analysis` → 委派给 FinanceAgent 生成财务报告
4. 若非 VIP → `format-result` → 调用格式化插件输出表格

---

## 10. 文件索引

```
smart-employee-server/src/main/java/com/smartemployee/
├── agent/
│   ├── AgentContext.java          -- Agent 执行上下文
│   ├── AgentRegistry.java         -- Agent 注册表（Spring 自动发现）
│   ├── AgentResult.java           -- Agent 执行结果
│   ├── Capability.java            -- Agent 能力定义
│   ├── DomainAgent.java           -- 领域 Agent 抽象基类
│   ├── SubTask.java               -- 子任务 record
│   ├── SupervisorAgent.java       -- 顶层路由 Supervisor
│   ├── TaskPlan.java              -- 任务计划 record
│   └── impl/
│       ├── SalesAgent.java        -- 销售领域 Agent
│       └── FinanceAgent.java      -- 财务领域 Agent
├── lobster/
│   ├── ApprovalGate.java          -- 审批闸点
│   ├── ExpressionEvaluator.java   -- 表达式求值器（SpEL + ${}）
│   ├── IdempotencyKeyGenerator.java -- 幂等键生成器
│   ├── NodeExecutor.java          -- TOOL 节点执行器
│   ├── ParallelAggregator.java    -- 并行聚合器
│   ├── PipelineExecutor.java      -- 核心编排器
│   ├── PipelineParser.java        -- JSON 解析器
│   ├── VariableResolver.java      -- 变量解析器
│   └── model/
│       ├── BackoffType.java       -- 退避类型枚举
│       ├── NodeExecution.java     -- 节点执行记录
│       ├── NodeType.java          -- 节点类型枚举（7种）
│       ├── Pipeline.java          -- 流水线定义
│       ├── PipelineNode.java      -- 节点定义（17字段 record）
│       ├── PipelineResult.java    -- 执行结果
│       ├── RetryPolicy.java       -- 重试策略
│       └── Status.java            -- 状态枚举
└── test/
    └── lobster/
        ├── MultiAgentIntegrationTest.java  -- 多智能体集成测试
        ├── ThinkNodeIntegrationTest.java   -- THINK 节点测试
        ├── PipelineExecutorTest.java       -- 执行器单元测试
        └── PipelineParserTest.java         -- 解析器单元测试
```
