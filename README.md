# 企业本体平台 MVP

本项目不是一个单纯的“语义搜索 demo”，而是一个企业对象语义平台原型。它试图把结构化业务系统数据、合同文档抽取结果、规则风险、发布版本和 RDF/OWL 语义图谱放到同一条平台生命周期里，让后续的图谱展示、SPARQL 查询、规则治理和 LLM 问答都基于同一个可追溯的运行图谱。

更准确地说，当前项目可以理解为：

```text
企业对象语义平台原型
面向 CIM 合同与业务履约知识融合场景
```

当前已经有真实实现的数据源接入、对象模型、发布流水线、合同接入、RDF4J/SPARQL、规则风险、LLM 问答和 React 控制台。但它仍是 MVP：多条局部链路已经跑通，统一对象契约、实体归并、图谱隔离和治理闭环还在继续收束。

推荐先阅读：

- `docs/enterprise_ontology_platform_report.md`：项目统一报告，重点解释平台主线、当前不连贯点和整合方向。
- `docs/功能检测报告.md`：本地实测报告，说明哪些能力已经真实可用，哪些仍是原型或存在边界。
- `console/README.md`：React 控制台工程的简要说明。

## 为什么需要这个平台

企业里的知识通常散在三类地方：

```text
业务系统：合同、项目、付款、发票、验收、工单等结构化数据。
业务文档：主合同、补充协议、售后协议、验收文件等非结构化材料。
治理规则：哪些付款有风险、哪些验收有遗留问题、哪些 SLA 没达标。
```

如果直接让应用分别查 MySQL、合同 JSON、Excel 或 PDF 抽取结果，就会出现几个问题：

```text
同一个合同号在不同来源里不是同一个对象。
合同约定和业务履约事实混在一起，无法解释差异。
图谱查询看到的数据不知道来自哪个版本。
LLM 问答能回答，但很难说明依据、来源和发布状态。
规则命中有结果，但没有形成可审计的证据链。
```

这个项目的核心目标就是在这些来源之上建立一层统一的对象语义层：

```text
数据源 / 文档
-> 对象模型草稿
-> 已确认事实
-> 发布运行版本
-> Foundry 对象快照
-> OWL/RDF 运行图谱
-> 图谱、问答、规则、治理应用
```

也就是说，平台真正管理的不是某一张表或某一个 PDF，而是“某个业务域在某次发布中生效的一组对象事实、关系事实和证据”。

## 一条主线

理解当前项目时，最重要的是不要把它看成一组页面，而要看成一条生命周期：

```text
Workspace / 业务域
-> Source Adapter / 数据源适配器
-> Canonical Object Model / 统一对象模型
-> Draft Object Facts / 草稿对象事实
-> Publish Center / 发布中心
-> Foundry Snapshot / 对象快照与证据层
-> Published Semantic Graph / 已发布语义图谱
-> Application Views / 图谱、问答、规则、治理视图
```

这条链路里，发布中心是关键边界：

```text
数据源识别阶段只产生候选和草稿。
合同解析阶段只产生候选事实和证据。
正式运行图谱只能由发布中心更新。
```

因此，合同上传、对象模型编辑、规则编辑都不应该直接污染正式 RDF4J 仓库。它们应该先进入草稿或待发布状态，经过确认后由发布中心生成本次 run 的图谱产物。

当前代码已经按这个方向做了重要收束：合同 RDF 不再只是全局 `output/contract-instances.ttl` 自动混入，而是会进入发布版本目录：

```text
output/publish/{workspaceId}/{runId}/contract-instances.ttl
```

正式语义查询看到的是当前 active run 中声明的图谱文件。

## 当前运行域

当前 active workspace 是：

```text
cim_contract_business_knowledge
```

它的业务含义是：

```text
CIM 合同与业务知识融合
```

这个运行域以北京珂阳科技有限公司作为供应商/系统集成方的 CIM 项目为场景，把客户、项目、合同、合同明细、产品模块、交付节点、验收记录、付款节点、发票回款、售后工单和模块运行快照连接到同一个对象模型里。

当前配置里只有一个业务域：

```text
activeWorkspaceId: cim_contract_business_knowledge
workspaceCount: 1
current version: RUN-20260525120224275
```

当前对象模型包含 11 类业务对象：

```text
Customer
Project
Contract
ContractLine
ProductModule
DeliveryMilestone
AcceptanceRecord
PaymentMilestone
Invoice
ServiceTicket
ModuleRunSnapshot
```

当前数据源是本地 MySQL：

```text
dataSourceId: cim_demo_mysql
database: cim_demo_mock
type: mysql
```

最近一次发布运行：

```text
runId: RUN-20260525120224275
asOf: 2026-05-25
status: Succeeded
business objects: 54
raw snapshots: 54
quality findings: 0
rule findings: 11
confirmed contract extractions: 30
contract triples: 8981
business instance triples: 887
```

发布后的运行图谱由三类文件组成：

```text
ontology.owl
business-instances.ttl
contract-instances.ttl
```

它们位于：

```text
output/publish/cim_contract_business_knowledge/RUN-20260525120224275/
```

## 核心概念

### Workspace / 业务域

代码里使用 `workspace`，产品上可以理解为“业务域”或“运行边界”。它不是简单的前端空间，而是下面这些内容的边界：

```text
数据源配置
对象模型
字段映射
关系映射
规则配置
合同事实
发布版本
当前运行图谱
```

任何应用视图如果没有带上这个边界，就可能出现“页面看的是 CIM 合同域，但指标仍像旧采购 demo”的错位。

### Source Adapter / 数据源适配器

当前主要有两类来源：

```text
MySQL 数据源：来自 cim_demo_mock 的结构化业务数据。
合同文档源：来自 data/contracts 的 PDF/TXT 抽取结果。
```

MySQL 数据源负责提供业务事实，例如合同、付款、发票、验收和工单。合同文档源负责提供文本约定和文件证据，例如主合同、补充协议、售后协议、合同关系和有效条款。

合同接入不应该被理解成第二个平台。它更应该被理解成一种文档类 Source Adapter：

```text
合同上传
-> 文本提取
-> 规则抽取 + LLM 解析
-> 人工复核
-> 合同事实草稿
-> 发布中心
-> 当前运行图谱
```

### Canonical Object Model / 统一对象模型

对象模型回答的是：

```text
平台承认哪些对象类型？
每类对象有哪些字段？
字段如何映射到 RDF 属性？
对象之间如何关联？
规则应该作用在哪些对象上？
```

当前对象模型还比较轻量，很多字段和关系以字符串表达，例如：

```text
contractNo=hasContractNo:contract_no:string
project=hasProject:project_id->Project
```

这对 MVP 很高效，但也意味着后续需要进一步结构化成稳定的模型元数据。

### Foundry v2 / 对象事实层

Foundry v2 不是 RDF，也不是原始业务库。它是发布时生成的对象事实和证据层。

一个 Foundry 对象大致长这样：

```json
{
  "objectKey": "Contract:CON_MAIN",
  "objectType": "Contract",
  "properties": {},
  "relations": {},
  "raw": {},
  "source": {},
  "quality": {},
  "ontology": {},
  "fieldLineage": {}
}
```

它的作用是把“业务系统里的行记录”变成“平台可治理的对象事实”：

```text
raw：保留源数据镜像，避免信息丢失。
properties：标准化后的对象属性。
relations：对象之间的显式关系。
source：来源系统、表、主键、同步时间。
quality：质量校验和规则风险。
ontology：本体类和 RDF 映射信息。
fieldLineage：字段血缘。
```

RDF 图谱负责表达语义关系，Foundry 层负责解释证据来源。一个好的问答结果应该既能查到图谱路径，也能回到 Foundry 层说明依据。

### RDF4J / 运行图谱

RDF4J 是当前语义查询运行时。Spring Boot 服务会把当前 active run 的 OWL/RDF 文件加载到内存 repository 中：

```text
ontology.owl：本体类、属性和关系定义。
business-instances.ttl：结构化业务系统发布出的实例。
contract-instances.ttl：合同接入发布出的实例和文件关系。
```

SPARQL、业务关系图谱和 LLM 问答都应以当前运行图谱为上下文。

需要注意：把多个 TTL 加载进同一个 RDF4J 仓库，只是运行层合并，不等于已经完成完整语义融合。真正的平台化还需要继续补齐：

```text
canonical ID
entity resolution
source provenance
named graph / workspace graph 隔离
跨来源冲突处理
合同文本事实与业务履约事实的优先级规则
```

## 合同链路怎么理解

当前合同接入已经能处理主合同、补充协议、售后协议等文件，生成合同组、合同文档、文件关系和有效条款。当前本地数据中有 31 条合同抽取记录，其中 30 条已确认并发布到 `RUN-20260525120224275`，1 条仍为 Draft。

合同链路的关键对象可以这样理解：

```text
ContractBundle：合同文件组，聚合主合同、补充协议、售后协议等文件。
ContractDocument：单份合同文件或协议文件，是证据载体。
Contract：业务合同主实体，应该用 contractNo 归一。
ProcurementContract：当前合同抽取链路里的合同对象，后续应和 Contract 收束或定义为 subtype。
EffectiveContractTerm：当前有效条款，例如金额、交付日期、质保期。
ContractDocumentRelation：文件关系，例如 amends、extendsServiceOf。
```

最重要的设计原则是：

```text
ContractBundle 管文件组。
Contract 管业务合同。
ContractDocument 管证据文件。
```

当前平台已经有一些桥接能力，例如把合同组与业务合同通过合同号关联。但这还不是完整实体归并。同一个合同号在业务系统、合同抽取和问答模板里仍可能出现多个 RDF 实体，后续需要用 canonical Contract 收束。

付款对象也需要特别注意。当前有两种语义容易混在一起：

```text
PaymentTerm：合同文本中约定的付款条件。
PaymentMilestone：业务系统中跟踪的付款节点、回款状态和差异。
```

长期看，建议明确拆分这两类对象。否则问答在回答“合同约定什么时候付款”和“实际付款有没有风险”时，会混用合同约定和业务履约事实。

## 应用视图的职责

React 控制台不是一组孤立页面。每个页面最好都围绕同一个 active workspace/run 工作：

```text
DataSource：连接数据源、探表、看字段、取样例。
Object Model：编辑对象、字段、关系、映射和规则草稿。
Contracts：上传合同、抽取文本、复核事实、确认文件关系。
Publish Center：把已确认草稿固化成 Foundry 快照和 RDF 运行图谱。
Business Graph：读取当前 active run，诊断 model / schema / runtime 是否对齐。
Rules：查看规则风险和治理发现，后续应升级为统一风险中心。
Ask：基于当前 RDF 图谱和 Foundry 证据回答自然语言问题。
SPARQL：直接查询 RDF4J 运行图谱；目前接口可用，控制台入口仍在完善。
```

业务关系图谱尤其不要理解成“第二个模型编辑器”。它应该展示和诊断当前发布版本：

```text
模型里定义了哪些类和关系？
本体 schema 里声明了哪些类和属性？
运行图谱里实际出现了哪些实例和边？
哪些关系定义了但没有实例？
哪些运行关系出现了但还没纳入模型？
```

## 目录结构

```text
semantic-search-mvp/
  config/
    platform_workspaces.json       # 业务域、对象模型、规则蓝图和 active workspace
    platform_data_sources.json     # 平台数据源配置
    platform_publish_runs.json     # 发布运行历史和当前图谱 manifest
    ontology_mapping.yaml          # 默认/基础映射配置，部分旧逻辑仍会引用
    decision_models.yaml           # 规则/决策模型配置
    contract_extraction_schema.yaml# 合同抽取 schema
    model_setting.json             # LLM provider、baseUrl、模型名和环境变量名
    sample_queries.sparql          # SPARQL 示例
  console/
    src/                           # React + Ant Design + React Flow 控制台
    package.json
  data/
    contracts/                     # 合同上传文件、抽取 JSON、合同业务上下文
  docs/
    enterprise_ontology_platform_report.md
    功能检测报告.md
  ontology/
    business-mock-ontology-v2.owl  # 默认本体产物
    business-mock-ontology-v2.ttl
  output/
    publish/{workspaceId}/{runId}/ # 每次发布的版本化产物
    business-instances.ttl         # 兼容/历史默认产物
    contract-instances.ttl         # 兼容性合同快照，正式图谱以 run 目录为准
  scripts/
    foundry_object_etl.py          # MySQL -> Foundry 对象快照
    rule_engine.py                 # 执行规则并生成 RuleFinding
    generate_ontology_v2.py        # 映射配置 -> OWL/TTL 本体
    rdf_export.py                  # Foundry 对象 -> RDF 实例
    init_cim_demo_mock.py          # 初始化 CIM 演示库
    init_cim_delivery_mock.py
    init_eap_mes_mock.py
  service/
    src/main/java/...              # Spring Boot + RDF4J 后端
    pom.xml
  tools/
    apache-maven-3.9.9/            # 项目本地 Maven
  requirements.txt
```

## 技术栈

后端：

```text
Java 17
Spring Boot 3.2.5
RDF4J 4.3.12
PDFBox 3.0.3
MySQL Connector/J
MongoDB Java Driver
```

前端：

```text
React 19
TypeScript
Vite
Ant Design
React Flow
```

数据与脚本：

```text
Python 3
PyMySQL
PyMongo
rdflib
YAML/JSON 配置
```

外部依赖：

```text
MySQL：当前使用 cim_demo_mock。
MongoDB：当前使用 foundry_v2。
百炼 / DashScope：用于 LLM 问答和合同智能抽取。
```

## 启动后端服务

进入项目根目录：

```bash
cd /Users/yuhang/Documents/北京珂阳科技有限公司/Ontology/semantic-search-mvp
```

构建服务：

```bash
cd service
../tools/apache-maven-3.9.9/bin/mvn -q -DskipTests package
```

启动服务：

```bash
java -jar target/semantic-search-service-0.1.0.jar
```

健康检查：

```bash
curl -s http://localhost:8080/api/health
```

预期返回类似：

```json
{"repository":"rdf4j-memory","status":"ok"}
```

查看当前图谱加载状态：

```bash
curl -s http://localhost:8080/api/graphs/current
```

## 启动 React 控制台

开发模式：

```bash
cd /Users/yuhang/Documents/北京珂阳科技有限公司/Ontology/semantic-search-mvp/console
npm install
npm run dev
```

开发地址：

```text
http://localhost:5173/console/
```

Vite 会把 `/api` 代理到：

```text
http://localhost:8080
```

生产构建：

```bash
cd /Users/yuhang/Documents/北京珂阳科技有限公司/Ontology/semantic-search-mvp/console
npm run build
```

构建产物输出到：

```text
service/src/main/resources/static/console
```

启动 Spring Boot 后访问：

```text
http://localhost:8080/console/
```

说明：`/api/health` 是后端 JSON 健康检查；React 控制台入口是 `/console/`。根路径 `/` 当前不是主要入口。

## 配置 LLM 问答

模型配置位于：

```text
config/model_setting.json
```

真实 API Key 不写入配置文件，而是通过环境变量注入：

```bash
export DASHSCOPE_API_KEY="你的百炼 API Key"
export BAILIAN_BASE_URL="https://coding.dashscope.aliyuncs.com/v1"
export BAILIAN_MODEL="qwen3.6-plus"
```

查看当前模型配置：

```bash
curl -s http://localhost:8080/api/model-settings
```

自然语言问答示例：

```bash
curl -s -X POST http://localhost:8080/api/ask \
  -H 'Content-Type: application/json' \
  -d '{"question":"CGHT20230135 有哪些未完成的付款风险？","provider":"bailian","limit":10}'
```

LLM 问答的正确职责是：

```text
用本体和运行图谱决定查什么。
用 SPARQL 查询语义关系和风险命中。
用 Foundry 层和合同抽取记录补充证据。
最后给出可解释答案。
```

当前问答能力可以跑通重点样例，但仍依赖外部模型服务，稳定性、超时处理和 deterministic fallback 还需要继续增强。

## 发布与复跑

推荐通过后端发布接口触发完整发布：

```bash
curl -s -X POST http://localhost:8080/api/workspaces/cim_contract_business_knowledge/publish \
  -H 'Content-Type: application/json' \
  -d '{"dataSourceId":"cim_demo_mysql","asOfDate":"2026-05-25"}'
```

发布中心会串联执行四个脚本：

```text
1. scripts/foundry_object_etl.py
2. scripts/rule_engine.py
3. scripts/generate_ontology_v2.py
4. scripts/rdf_export.py
```

每次发布都会生成版本目录：

```text
output/publish/cim_contract_business_knowledge/{runId}/
```

目录里包含：

```text
ontology_mapping.yaml
decision_models.yaml
ontology.owl
ontology.ttl
business-instances.ttl
contract-instances.ttl
foundry_v2_summary.json
rule_findings_summary.json
rdf_validation_report.md
docs/
```

查看发布历史：

```bash
curl -s http://localhost:8080/api/workspaces/cim_contract_business_knowledge/publish-runs
```

手动调试脚本时，也可以直接运行脚本；但要注意，如果使用默认 `config/ontology_mapping.yaml`，可能会落到基础/历史口径。为了复现某次业务域发布，应优先使用该 run 目录下的映射配置。

## SPARQL 示例

查询当前图谱中的业务合同：

```bash
curl -s -X POST http://localhost:8080/api/sparql \
  -H 'Content-Type: application/json' \
  -d '{
    "limit": 5,
    "query": "PREFIX bm: <http://www.semanticweb.org/business-mock/ontology#> SELECT ?contract ?contractNo ?amount WHERE { ?contract a bm:Contract ; bm:hasContractNo ?contractNo . OPTIONAL { ?contract bm:hasAmountTaxIncluded ?amount . } } ORDER BY ?contractNo"
  }'
```

查询规则风险：

```bash
curl -s -X POST http://localhost:8080/api/sparql \
  -H 'Content-Type: application/json' \
  -d '{
    "limit": 20,
    "query": "PREFIX bm: <http://www.semanticweb.org/business-mock/ontology#> SELECT ?finding ?severity ?target WHERE { ?finding a bm:RuleFinding ; bm:hasSeverity ?severity ; bm:affectsObject ?target . } ORDER BY ?severity"
  }'
```

更多示例见：

```text
config/sample_queries.sparql
```

## 主要 API

```text
GET  /api/health
GET  /api/graphs/current
GET  /api/graphs/business
POST /api/graphs/reload

GET  /api/workspaces
GET  /api/workspaces/{workspaceId}
POST /api/workspaces/{workspaceId}/draft/validate
POST /api/workspaces/{workspaceId}/draft/preview
POST /api/workspaces/{workspaceId}/publish
GET  /api/workspaces/{workspaceId}/publish-runs

GET  /api/data-sources
POST /api/data-sources/{id}/test
GET  /api/data-sources/{id}/tables
GET  /api/data-sources/{id}/tables/{table}/schema
GET  /api/data-sources/{id}/tables/{table}/sample

GET  /api/contracts/schema
POST /api/contracts/uploads
GET  /api/contracts/extractions
POST /api/contracts/extractions/{id}/confirm
POST /api/contracts/relations/{relationId}/confirm
POST /api/contracts/sync

POST /api/sparql
GET  /api/ontology/schema
GET  /api/ask/example-questions
POST /api/ask

GET  /api/governance/rule-findings
PUT  /api/governance/rule-findings/{findingId}
GET  /api/governance/audit-log
```

## 已知边界

当前项目最有价值的部分是：它已经把对象模型、发布版本、合同抽取、RDF 图谱和问答治理放到了同一个原型里。当前最需要继续收束的部分是：这些能力还没有完全共享同一套对象契约和实体主数据。

主要边界包括：

```text
合同文档链路和 MySQL 业务链路仍有两个事实来源。
Contract / ProcurementContract / ContractBundle 仍需要 canonical Contract 收束。
PaymentMilestone 在合同条款和业务履约中有同名不同义风险。
合同抽取 schema 目前偏 CIM/采购软件合同，不是通用合同理解平台。
Dashboard、Governance、部分 validation report 仍有历史采购 demo 口径残留。
数据源适配当前主要支持 MySQL。
RDF4J 当前是内存仓库，尚未做完整 named graph / workspace graph 隔离。
LLM 问答依赖外部 API，超时、缓存和稳定 fallback 还需要加强。
审计 actor 仍偏本地管理员口径，尚未接入真实用户体系。
```

这些不是“不能用”的意思，而是 MVP 到平台化之间的工程边界。阅读代码或扩展功能时，建议始终先问三个问题：

```text
这个事实从哪里来？
它归属于哪个 canonical object？
它在哪个 workspace 的哪个 publish run 中生效？
```

如果一个功能能回答这三个问题，它就更接近平台主线；如果回答不了，它可能仍是局部 demo 或草稿能力。

## 下一步建议

优先级最高的不是继续堆页面，而是收束平台语义边界：

```text
1. 固定 canonical contract model，明确 ContractBundle / Contract / ContractDocument / PaymentTerm / PaymentMilestone 的边界。
2. 建立实体归并规则，让同一合同号在业务系统、合同抽取和问答中指向同一个 canonical Contract。
3. 坚持发布中心作为正式运行图谱的唯一入口，合同、规则和业务事实都进入 workspace/run 生命周期。
4. 拆分合同约定和业务履约事实，避免 PaymentMilestone 等同名对象语义混用。
5. 把 Rules 升级为统一风险中心，合并 RuleFinding、ContractReviewWarning、ContractVerificationCheck 和业务履约偏差。
6. 让 AskService 面向当前 active workspace/run 的 canonical model，而不是依赖固定模板或混合图谱。
7. 逐步补齐 provenance、named graph、权限审计和多数据源 adapter。
```

最终目标是让平台可以稳定回答：

```text
某个业务事实是什么？
它来自哪个系统或哪份合同？
它属于哪个对象？
它在哪次发布中生效？
它触发了哪些规则？
自然语言问答为什么能给出这个结论？
```
