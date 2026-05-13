# 企业本体论语义检索 MVP

本项目是一个基于企业本体论的语义检索 MVP，目标是把采购供应链模拟业务数据从 MySQL 抽取到 Foundry 对象层，再映射为 OWL/RDF 语义图谱，并通过 RDF4J + SPARQL 提供确定性语义查询能力。

核心链路：

```text
MySQL business_mock
-> Foundry v2 数据提取与对象治理层
-> Ontology v2 企业本体模型
-> Decision Rules / RuleFinding 规则命中层
-> RDF 实例三元组
-> Spring Boot + RDF4J SPARQL 查询服务
```

## 目录结构

```text
enterprise_ontology/
  config/
    ontology_mapping.yaml        # MySQL -> Foundry -> Ontology/RDF 映射配置
    decision_models.yaml         # 可配置规则/决策模型
    model_setting.json           # 模型提供方、baseUrl、模型名和默认模型
    sample_queries.sparql        # 示例 SPARQL 查询
  docs/
    configuration.md             # 配置说明与协作者启动指南
    operation_manual.md          # 操作日志与复跑手册
    quality_report.md            # Foundry 质量报告
    rdf_validation_report.md     # RDF/SPARQL 校验报告
    rule_findings_report.md      # 规则命中报告
    unmapped_fields_report.md    # 未映射字段报告
  logs/
    2026-05-11-execution-log.md  # 本次执行日志
  ontology/
    business-mock-ontology-v2.owl
    business-mock-ontology-v2.ttl
  output/
    business-instances.ttl       # RDF 实例三元组
    foundry_v2_summary.json      # Foundry v2 汇总
    rule_findings_summary.json   # 规则命中汇总
    sample_purchase_order_PO000001.json
  scripts/
    foundry_object_etl.py        # 生成 Foundry v2 对象层
    rule_engine.py               # 执行可配置规则并生成 RuleFinding
    generate_ontology_v2.py      # 生成本体 v2
    rdf_export.py                # 从 Foundry v2 导出 RDF
  service/
    pom.xml                      # Spring Boot + RDF4J 服务
  requirements.txt
```

## 当前结果

已完成数据链路和服务工程：

```text
Foundry 对象数：2795
Raw 原始镜像数：2795
质量发现数：208
规则命中数：208
Blocking 规则命中数：139
RDF 实例三元组数：35886
本体 v2 三元组数：373
```

对象分布：

```text
PurchaseOrder：500
Material：120
Supplier：50
Delivery：441
Approval：1243
QCReport：441
```

## Foundry v2 说明

Foundry v2 不是 RDF，也不是原始业务库，而是企业本体论项目中的数据提取与治理层。

每个对象包含：

```json
{
  "objectKey": "PurchaseOrder:PO000001",
  "objectType": "PurchaseOrder",
  "properties": {},
  "relations": {},
  "raw": {},
  "source": {},
  "quality": {},
  "ontology": {},
  "fieldLineage": {}
}
```

其中：

- `raw` 保证源数据零丢失；
- `properties` 保存标准业务属性；
- `relations` 显式保存对象关系；
- `source` 保存数据血缘；
- `quality` 保存质量校验结果；
- `ontology` 保存本体映射信息。

MongoDB 数据库：

```text
foundry_v2.objects
foundry_v2.raw_snapshots
foundry_v2.quality_findings
foundry_v2.rule_findings
foundry_v2.etl_runs
```

## 环境要求

已验证环境：

```text
Java 17
Maven 3.9+
MySQL business_mock
MongoDB
Python 3
```

说明：GitHub 仓库包含源码、配置模板、本体文件和样例 RDF 数据。Maven、Python 虚拟环境、构建产物和运行日志由协作者在本机准备或生成；可使用系统 Maven，或自行下载 Maven 到本地 `tools/` 目录。

Python 依赖位于：

```text
requirements.txt
```

## 配置说明

GitHub 上已上传的核心内容：

```text
config/ontology_mapping.yaml     # MySQL/MongoDB、本体类、字段、关系、枚举映射
config/decision_models.yaml      # 规则/决策模型
config/model_setting.json        # 模型服务地址、默认模型和本地 API Key 配置项
config/sample_queries.sparql     # 示例 SPARQL
service/src/main/resources/application.yml
.env.example                     # 本地环境变量模板
docs/configuration.md            # 完整配置说明
```

需要协作者本地配置或生成的内容：

```text
.env
.venv/
service/target/
tools/
logs/service.log
logs/service.pid
```

协作者首次运行可以复制模板：

```bash
cp .env.example .env
```

`.env` 用来填写本机模型 API Key、可选路径覆盖和本地运行参数。更完整的配置说明见 `docs/configuration.md`。

## 复跑数据链路

进入项目目录：

```bash
cd enterprise_ontology  # 或你的实际 clone 目录
python3 -m venv .venv
.venv/bin/pip install -r requirements.txt
```

完整复跑：

```bash
.venv/bin/python scripts/foundry_object_etl.py --as-of 2026-05-11
.venv/bin/python scripts/rule_engine.py --as-of 2026-05-11
.venv/bin/python scripts/generate_ontology_v2.py
.venv/bin/python scripts/rdf_export.py --as-of 2026-05-11
```

只重跑 RDF：

```bash
.venv/bin/python scripts/rdf_export.py --as-of 2026-05-11
```

查看 MongoDB 写入结果：

```bash
mongosh --quiet --eval 'const d=db.getSiblingDB("foundry_v2"); printjson({objects:d.objects.countDocuments(), raw:d.raw_snapshots.countDocuments(), quality:d.quality_findings.countDocuments(), ruleFindings:d.rule_findings.countDocuments()});'
```

## 启动查询服务

构建服务：

```bash
cd service
mvn -q -DskipTests package
```

启动服务：

```bash
cd ..
./start_service.sh
```

如果要使用自然语言问答，需要先配置百炼 API Key 和模型：

```bash
cp .env.example .env
# 编辑 .env 后再启动；也可以直接 export：
export DASHSCOPE_API_KEY="你的百炼API Key"
export BAILIAN_BASE_URL="https://coding.dashscope.aliyuncs.com/v1"
export BAILIAN_MODEL="qwen3.6-plus"

export VOLCENGINE_API_KEY="你的火山引擎API Key"
export VOLCENGINE_BASE_URL="https://ark.cn-beijing.volces.com/api/coding/v3"
export VOLCENGINE_MODEL="ark-code-latest"

./start_service.sh
```

模型配置文件：

```text
config/model_setting.json
```

该文件给出模型服务的默认访问地址、默认模型和温度参数。实际可调用的模型、API Key、必要的 baseUrl 调整，需要协作者按自己的百炼或火山引擎账号在本地 `.env` 或运行环境中配置。

当前模型配置接口：

```bash
curl -s http://localhost:8080/api/model-settings
```

说明：

```text
百炼：DASHSCOPE_API_KEY / BAILIAN_API_KEY 二选一即可。
火山：VOLCENGINE_API_KEY / ARK_API_KEY 二选一即可。
模型 ID 请以对应控制台里可调用的实际模型 ID 为准。
Coding Plan 默认 baseUrl 为 https://coding.dashscope.aliyuncs.com/v1
火山 Ark Coding 默认 baseUrl 为 https://ark.cn-beijing.volces.com/api/coding/v3
```

健康检查：

```bash
curl -s http://localhost:8080/api/health
```

预期返回：

```json
{"repository":"rdf4j-memory","status":"ok"}
```

浏览器页面：

```text
http://localhost:8080/
```

说明：`/api/health` 是后端健康检查接口，只返回 JSON；真正的页面入口是根路径 `/`。页面里包含“自然语言问答”“SPARQL 调试”和“规则/风险”入口。自然语言问答区支持切换“百炼 Qwen3.6 Plus”和“火山引擎 Ark Code Latest”。

自然语言问答接口：

```bash
curl -s -X POST http://localhost:8080/api/ask \
  -H 'Content-Type: application/json' \
  -d '{"question":"哪些订单超期交付？列出订单号、供应商、物料、承诺日期和实际日期。","provider":"volcengine","limit":20}'
```

本体 schema 接口：

```bash
curl -s http://localhost:8080/api/ontology/schema
```

模型配置接口：

```bash
curl -s http://localhost:8080/api/model-settings
```

## SPARQL 查询示例

查询前 3 个订单号：

```bash
curl -s -X POST http://localhost:8080/api/sparql \
  -H 'Content-Type: application/json' \
  -d '{
    "limit": 3,
    "query": "PREFIX bm: <http://www.semanticweb.org/business-mock/ontology#> SELECT ?orderId WHERE { ?o a bm:PurchaseOrder ; bm:hasOrderId ?orderId . } ORDER BY ?orderId"
  }'
```

示例返回：

```json
{
  "variables": ["orderId"],
  "rows": [
    {"orderId": "PO000001"},
    {"orderId": "PO000002"},
    {"orderId": "PO000003"}
  ],
  "rowCount": 3
}
```

更多示例见：

```text
config/sample_queries.sparql
```

## 关键产物

- 本体 v2：`ontology/business-mock-ontology-v2.owl`
- RDF 实例：`output/business-instances.ttl`
- Foundry 汇总：`output/foundry_v2_summary.json`
- 规则配置：`config/decision_models.yaml`
- 模型配置：`config/model_setting.json`
- 配置说明：`docs/configuration.md`
- 规则命中报告：`docs/rule_findings_report.md`
- 操作手册：`docs/operation_manual.md`
- 执行日志：`logs/2026-05-11-execution-log.md`

## 下一步

建议继续增强：

```text
1. 将 RDF4J MemoryStore 升级为可持久化仓库或独立 RDF4J Server。
2. 增加可编辑本体类、关系、属性和规则配置的管理界面。
3. 增加增量 ETL、水位记录和数据源接入任务页面。
4. 引入全文/向量检索作为 SPARQL 的召回补充，但最终结果仍落到本体约束。
5. 为规则命中增加人工处置状态、闭环记录和审计报表。
```

最终目标是让 LLM 在企业本体和 Foundry 治理数据的约束下，将自然语言问题转换成可解释、可追溯、可校验的 SPARQL 查询。
