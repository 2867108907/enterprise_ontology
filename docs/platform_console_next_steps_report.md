# 企业对象语义平台控制台化改造进展与下一步规划

更新日期：2026-05-18  
项目目录：`semantic-search-mvp`  
报告主题：本体模型平台从演示型工作台推进到可配置、可发布、可运行的对象语义平台

## 1. 当前结论

项目已经不再只是“采购供应链语义检索 Demo”。经过近期改造，平台已经具备了本地控制台雏形：

```text
本地 MySQL 数据源
-> 前端配置数据源和业务域
-> 业务域草稿中的对象、字典、规则配置
-> Draft 校验和发布预览
-> 发布运行 PublishRun
-> Python ETL / 规则 / 本体 / RDF 脚本
-> MongoDB Foundry 层对象产物
-> RDF4J 内存图谱刷新
-> 前端按模块查看建模、风险、发布和查询
```

当前更准确的定位是：

```text
本地对象语义平台原型 v0.4
```

它已经具备“从前端设置到后端发布刷新”的基本闭环，但还没有达到企业级平台控制台的完整状态。

关键变化是：平台现在开始围绕“业务域 -> 数据源 -> 对象模型 -> 规则/字典 -> 发布刷新 -> 查询”的建模流程组织，而不是围绕一个采购 Demo 展示页组织。

## 2. 已完成的重要改造

### 2.1 首页已做减法

首页已经从复杂混合视图调整为建模工作台首页，只保留：

```text
当前业务域
当前运行图谱
数据源状态
发布状态
建模流程
下一步按钮
少量模块入口
```

对象配置、规则配置、风险发现、运行状态已经迁移到各自模块。首页不再展示全量业务域、全量配置、运行指标和风险列表。

对应前端文件：

```text
service/src/main/resources/static/index.html
```

### 2.2 当前业务域作用域已收紧

此前存在一个严重设计问题：左侧选择业务域后，右侧仍然展示全局内容。现在已经修正：

```text
选中 mes集成系统
-> 首页显示 mes 的草稿状态
-> 数据源页只显示 mes 绑定的数据源
-> 如果 mes 未绑定数据源，则显示未配置数据源
-> 数据源表单中的 workspaceId 自动指向 mes
```

这一步很关键，因为本体模型平台必须让用户明确知道“我现在编辑的是哪个业务域”。

### 2.3 数据源控制面已建立

已新增数据源控制接口和本地 MySQL 探查能力。

对应后端文件：

```text
service/src/main/java/com/keyang/ontology/controller/DataSourceController.java
service/src/main/java/com/keyang/ontology/service/PlatformDataSourceService.java
```

当前接口：

```text
GET  /api/data-sources
POST /api/data-sources
GET  /api/data-sources/{id}
POST /api/data-sources/{id}/test
GET  /api/data-sources/{id}/tables
GET  /api/data-sources/{id}/tables/{table}/schema
GET  /api/data-sources/{id}/tables/{table}/sample
```

当前状态：

```text
数据源可保存
可测试连接
可读取 MySQL 源表
可读取字段结构
可读取样例数据
数据源按 workspaceId 归属业务域
```

### 2.4 业务域和草稿模型接口已建立

业务域已经不只是静态列表，支持创建、更新、删除草稿，并支持草稿内对象、字典、规则配置。

对应后端文件：

```text
service/src/main/java/com/keyang/ontology/controller/WorkspaceController.java
service/src/main/java/com/keyang/ontology/service/WorkspaceService.java
config/platform_workspaces.json
```

当前接口：

```text
GET    /api/workspaces
GET    /api/workspaces/{workspaceId}
POST   /api/workspaces
PUT    /api/workspaces/{workspaceId}
DELETE /api/workspaces/{workspaceId}
POST   /api/workspaces/{workspaceId}/datasets
POST   /api/workspaces/{workspaceId}/objects
PUT    /api/workspaces/{workspaceId}/objects/{objectId}
POST   /api/workspaces/{workspaceId}/value-sets
PUT    /api/workspaces/{workspaceId}/value-sets/{valueSetId}
POST   /api/workspaces/{workspaceId}/rules
PUT    /api/workspaces/{workspaceId}/rules/{ruleCode}
```

当前能力：

```text
创建业务域
删除未发布草稿业务域
保存数据集样例
保存对象类型
保存字段映射
保存关系映射
保存业务字典
保存业务规则
```

说明：不再需要内置 MES 模板。MES 或其他业务域应由用户通过业务域、数据源和对象模型配置自行搭建。

### 2.5 发布链路已初步打通

已新增发布服务，支持 Draft 校验、发布预览、发布运行记录和图谱刷新。

对应后端文件：

```text
service/src/main/java/com/keyang/ontology/controller/PublishController.java
service/src/main/java/com/keyang/ontology/service/PublishService.java
config/platform_publish_runs.json
output/publish/{workspaceId}/{runId}/
```

当前接口：

```text
GET  /api/workspaces/{workspaceId}/draft
POST /api/workspaces/{workspaceId}/draft/validate
POST /api/workspaces/{workspaceId}/draft/preview
POST /api/workspaces/{workspaceId}/publish
GET  /api/workspaces/{workspaceId}/publish-runs
GET  /api/publish-runs/{runId}
```

发布服务当前会执行：

```text
1. 构建当前业务域 Draft mapping
2. 校验数据源、源表、主键、字段映射
3. 生成发布目录
4. 写出 ontology_mapping.yaml
5. 写出 decision_models.yaml
6. 运行 foundry_object_etl.py
7. 运行 rule_engine.py
8. 运行 generate_ontology_v2.py
9. 运行 rdf_export.py
10. 调用 RDF4J 图谱刷新
11. 写入 PublishRun
12. 写入审计日志
```

### 2.6 RDF4J 热刷新已具备单活版本能力

对应文件：

```text
service/src/main/java/com/keyang/ontology/controller/GraphController.java
service/src/main/java/com/keyang/ontology/service/SemanticGraphService.java
```

当前接口：

```text
GET  /api/graphs/current
POST /api/graphs/reload
```

当前模式是单个 RDF4J memory repository 的 active graph reload：

```text
发布成功
-> clear 当前 repository
-> 加载本次 ontology.owl
-> 加载本次 business-instances.ttl
-> 清理 schema / SPARQL validator cache
-> currentGraph 指向 workspaceId + runId
```

这说明“前端设置后端刷新图谱”已经可以实现，并已经具备初步实现。

### 2.7 前端模块边界已重新整理

当前模块划分：

```text
建模工作台       首页，只看当前状态和下一步
数据源接入       业务域、数据源、源表、样例数据
对象模型         对象、关系、字典、规则、风险、发布
规则风险         规则命中和风险看板
图谱查询         SPARQL 查询
语义问答         百炼模型问答
```

已移除模型选择，仅保留百炼模型：

```text
百炼 Qwen3.6 Plus / qwen3.6-plus
```

## 3. 当前主要短板

### 3.1 前端仍是单文件静态控制台

虽然界面已经按模块拆开，但技术形态仍是：

```text
service/src/main/resources/static/index.html
```

它包含大量 HTML、CSS、JavaScript，维护成本已经明显偏高。后续如果继续加入建模细节、发布进度、版本对比、字段映射编辑器，会很快失控。

短期可以继续改，但中期建议迁移到：

```text
Vite + React
或
Vite + Vue
```

### 3.2 平台状态仍主要存在本地 JSON/YAML

当前平台状态分散在：

```text
config/platform_workspaces.json
config/platform_data_sources.json
config/platform_publish_runs.json
config/governance_audit.jsonl
config/ontology_mapping.yaml
config/decision_models.yaml
```

这适合本地 MVP，但不适合长期平台化。用户已经明确本地 Foundry 层在 MongoDB 上，因此下一阶段应把平台控制面也迁到 MongoDB，至少包括：

```text
platform.workspaces
platform.data_sources
platform.model_drafts
platform.publish_runs
platform.published_versions
platform.audit_logs
```

### 3.3 多业务域还不是完整运行隔离

当前发布成功会刷新单个 RDF4J memory repository。也就是说当前更像：

```text
全局 active graph
```

而不是：

```text
workspaceId -> 独立 graph / named graph / repository
```

这会带来一个问题：多个业务域可以配置和发布，但查询层默认只能指向当前 active graph。后续必须让 SPARQL 和语义问答携带业务域上下文。

### 3.4 对象建模编辑器还不够真实

当前对象模型已经可以保存，但编辑体验仍偏文本化：

```text
字段映射 textarea
关系映射 textarea
业务字典 textarea
规则条件表单较基础
```

真实建模台应改成结构化配置：

```text
字段行编辑
字段类型选择
主键选择
语义类型选择
枚举绑定
关系目标对象选择
关系基数选择
条件表达式构造器
```

### 3.5 缺少模型资产删除和重置能力

目前草稿业务域可以删除，但对象、字段、关系、字典、规则等模型资产还缺少完整 CRUD，尤其缺少：

```text
删除对象类型
删除关系
删除字段映射
删除业务字典
删除业务规则
清空草稿模型
从模板复制后重置为空白模型
```

这会影响用户从采购模板复制出 MES 后重新配置的体验。

### 3.6 发布中心还缺少企业级能力

当前发布是同步执行，已经有 runId 和产物，但还缺少：

```text
发布进度实时显示
步骤级失败原因展开
发布取消
版本回滚
历史版本切换
产物下载/查看
输入快照和输出快照对比
发布前影响分析
```

### 3.7 数据源探查还不够支撑自动建模

当前可以读表、读字段、读样例，但还缺少：

```text
空值率
唯一值数量
枚举候选识别
主外键候选识别
字段语义类型建议
表到对象的推荐映射
跨表关系推荐
```

没有这些能力，用户还是需要手动理解数据库表结构。

## 4. 下一阶段目标

下一阶段不再做 MES 模板，也不再把首页做复杂。重点是让用户可以自己从数据源开始建模。

目标链路：

```text
创建空白业务域
-> 绑定本地 MySQL 数据源
-> 探查源表
-> 选择一张或多张表
-> 生成对象模型草稿
-> 结构化编辑字段和关系
-> 配置字典和规则
-> 校验 Draft
-> 预览发布影响
-> 发布
-> MongoDB Foundry 层生成对象
-> RDF4J 图谱刷新
-> SPARQL/语义问答按当前业务域查询
```

最小验收标准：

```text
用户创建一个空白业务域，绑定本地 MySQL，
选择一张源表生成对象模型，
保留两个字段并设置主键，
点击发布后生成 MongoDB 对象和 RDF 图谱，
并能在图谱查询页查到该业务域对象。
```

## 5. 推荐实施路线

### 阶段 5.1 空白建模和模型资产 CRUD

目标：让用户真正从零搭业务域，而不是在采购模板上改。

范围：

```text
新增空白草稿模式
新增清空草稿模型能力
对象类型删除
字段映射删除
关系删除
业务字典删除
业务规则删除
复制模板后可一键重置为用户自定义模型
```

建议接口：

```text
DELETE /api/workspaces/{workspaceId}/objects/{objectId}
DELETE /api/workspaces/{workspaceId}/value-sets/{valueSetId}
DELETE /api/workspaces/{workspaceId}/rules/{ruleCode}
POST   /api/workspaces/{workspaceId}/draft/reset
```

验收：

```text
用户可以把 mes集成系统 清空为真正空白草稿，
然后自己新增对象、字典和规则。
```

### 阶段 5.2 数据源到对象模型向导

目标：让数据源探查直接服务建模。

范围：

```text
源表画像
字段画像
主键候选
枚举候选
字段类型建议
表到对象生成
字段映射自动填充
```

建议接口：

```text
GET  /api/data-sources/{id}/tables/{table}/profile
POST /api/workspaces/{workspaceId}/objects/from-table
POST /api/workspaces/{workspaceId}/relations/suggest
```

验收：

```text
用户在数据源页选择一张表，点击“生成对象模型”，
对象模型页出现一个可编辑对象草稿。
```

### 阶段 5.3 结构化对象编辑器

目标：把 textarea 式建模升级为真实配置台。

范围：

```text
字段行编辑器
字段类型下拉
主键字段选择
是否必填
是否枚举
绑定业务字典
关系目标对象选择
外键字段选择
关系基数选择
字段映射即时校验
```

验收：

```text
用户不需要写 mapping 文本，就能配置对象字段和对象关系。
```

### 阶段 5.4 发布中心增强

目标：发布过程可观察、可追踪、可回看。

范围：

```text
PublishRun 详情页
步骤级状态
步骤日志
产物列表
失败原因
发布取消
历史版本查看
版本回滚
```

建议接口：

```text
GET  /api/publish-runs/{runId}
GET  /api/publish-runs/{runId}/logs
GET  /api/publish-runs/{runId}/artifacts
POST /api/publish-runs/{runId}/cancel
POST /api/workspaces/{workspaceId}/versions/{versionId}/activate
```

验收：

```text
用户能看到发布卡在哪一步，失败时知道是源表、字段映射、规则还是 RDF 校验失败。
```

### 阶段 5.5 运行图谱隔离和查询上下文

目标：真正支持多业务域运行，而不是单 active graph。

可选实现：

```text
方案 A：RDF4J named graph
方案 B：workspaceId -> independent Repository
方案 C：每次查询带 active workspace context
```

建议先做方案 A 或 C，避免一开始引入过重仓库管理。

需要改造：

```text
SPARQL 查询携带 workspaceId
语义问答携带 workspaceId
Graph current 展示当前业务域和版本
发布成功后只激活对应业务域版本
```

验收：

```text
采购业务域和 MES 业务域可以各自查询各自对象，
互不覆盖。
```

### 阶段 5.6 平台控制面迁移到 MongoDB

目标：让平台状态进入真正的本地数据库，而不是散落 JSON 文件。

建议集合：

```text
platform.workspaces
platform.data_sources
platform.datasets
platform.object_model_drafts
platform.value_set_drafts
platform.rule_drafts
platform.publish_runs
platform.published_versions
platform.audit_logs
```

迁移策略：

```text
先保留 JSON 读写兼容
新增 MongoDB repository
启动时迁移或双写
稳定后切换为 MongoDB 主存储
```

验收：

```text
重启服务后，业务域、数据源、模型草稿、发布记录都从 MongoDB 恢复。
```

## 6. 建议优先级

近期最值得先做的是：

```text
P0 清空草稿模型和模型资产删除
P0 数据源表生成对象模型
P0 查询按当前业务域携带上下文
P1 发布运行详情和失败日志
P1 结构化字段映射编辑器
P1 MongoDB 平台状态持久化
P2 前端工程化拆分
```

原因：

```text
用户现在最直接的痛点不是看不到页面，
而是能否真正把自己的数据源配置成自己的本体模型。
```

## 7. 暂不建议投入的方向

### 7.1 不再做 MES 模板

MES 不应继续作为内置模板扩展。平台应该提供建模能力，让用户自己配置 MES、设备、质量、财务等业务域。

### 7.2 不继续堆首页内容

首页已经完成减法，应保持为建模流程入口。任何新增功能都应进入对应模块。

### 7.3 不先做大规模视觉重构

当前主要问题是建模闭环和平台状态，而不是再做一个更漂亮但仍不真实的页面。

### 7.4 不直接把运行配置当草稿改

对象、字段、规则必须先进入 Draft，发布成功后再切换运行态。

## 8. 当前验收状态

截至 2026-05-18，已验证：

```text
服务可启动
/api/health 正常
首页只显示核心建模工作台
选择 mes集成系统 后数据源按业务域过滤
mes 未绑定数据源时不再显示采购数据源
数据源页 workspace 字段指向 mes
对象模型模块支持新增对象表单
业务规则模块显示当前业务域规则并可编辑
审计 / 发布模块显示运行指标、校验、预览和发布操作
浏览器验证无新增 JS error
```

当前运行地址：

```text
http://localhost:8080/
```

## 9. 结论

平台已经从“展示型 Demo”推进到了“本地控制台原型”。现在已经能说明：

```text
前端设置
-> 后端保存草稿
-> 校验预览
-> 发布运行
-> 生成对象层和 RDF
-> 刷新 RDF4J
```

但距离真正的本体模型搭建平台，还差几个关键环节：

```text
空白建模能力
模型资产完整 CRUD
从数据源生成对象模型
结构化字段和关系编辑器
多业务域查询隔离
发布中心可观察性
MongoDB 平台状态持久化
```

下一步应优先做“用户从自己的 MySQL 表生成自己的对象模型”，这是本体模型平台成立的核心体验。
