# 语义检索 MVP 操作手册

本文面向协作者，说明项目包含的核心产物、运行环境、配置方式、数据链路复跑顺序和服务验证方法。

## 1. 项目链路

```text
MySQL business_mock
-> Foundry v2 对象层
-> Ontology v2 本体模型
-> RuleFinding 规则命中层
-> RDF 实例三元组
-> Spring Boot + RDF4J 查询服务
```

## 2. 目录说明

```text
enterprise_ontology/
  config/       本体映射、规则模型、模型服务、治理状态和示例查询配置
  docs/         配置说明、操作手册、质量报告、RDF 校验报告和规则报告
  logs/         示例执行摘要
  ontology/     OWL/RDF 本体文件
  output/       RDF 实例、Foundry 汇总、规则汇总和样例对象
  scripts/      ETL、本体生成、规则执行和 RDF 导出脚本
  service/      Spring Boot + RDF4J 查询服务
```

## 3. 环境要求

```text
Java 17
Maven 3.9+
Python 3.10+
MySQL
MongoDB
```

Python 依赖：

```bash
python3 -m venv .venv
.venv/bin/pip install -r requirements.txt
```

如果运行环境没有系统 Maven，可以自行安装 Maven，或下载到 `tools/` 目录。

## 4. 配置文件

主要配置文件：

```text
config/ontology_mapping.yaml
config/decision_models.yaml
config/model_setting.json
config/sample_queries.sparql
config/rule_finding_status.json
config/governance_releases.json
config/governance_audit.jsonl
service/src/main/resources/application.yml
.env.example
```

协作者需要按运行环境配置：

```text
.env
MySQL 连接信息
MongoDB 连接信息
模型 API Key
可选的文件路径覆盖
```

建议从模板创建：

```bash
cp .env.example .env
```

详细说明见：

```text
docs/configuration.md
```

## 5. 数据链路复跑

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

如果数据库连接和表结构与示例不同，可以复制 `config/ontology_mapping.yaml`，修改连接信息和表字段映射后通过参数传入：

```bash
.venv/bin/python scripts/foundry_object_etl.py --config path/to/local_mapping.yaml --as-of 2026-05-11
.venv/bin/python scripts/rdf_export.py --config path/to/local_mapping.yaml --as-of 2026-05-11
.venv/bin/python scripts/rule_engine.py --mapping path/to/local_mapping.yaml --rules config/decision_models.yaml --as-of 2026-05-11
```

## 6. 服务构建与启动

构建服务：

```bash
cd service
mvn -q test
mvn -q -DskipTests package
cd ..
```

启动服务：

```bash
./start_service.sh
```

也可以手动启动：

```bash
export PROJECT_ROOT="$(pwd)"
java -jar service/target/semantic-search-service-0.1.0.jar
```

默认页面和接口：

```text
http://localhost:8080/
http://localhost:8080/api/health
http://localhost:8080/api/model-settings
```

## 7. 自然语言问答配置

自然语言问答依赖外部模型服务。协作者需要在 `.env` 或运行环境中配置可用账号的 API Key。

百炼示例：

```bash
DASHSCOPE_API_KEY=<百炼 API Key>
BAILIAN_BASE_URL=https://coding.dashscope.aliyuncs.com/v1
BAILIAN_MODEL=qwen3.6-plus
```

火山引擎示例：

```bash
VOLCENGINE_API_KEY=<火山引擎 API Key>
VOLCENGINE_BASE_URL=https://ark.cn-beijing.volces.com/api/coding/v3
VOLCENGINE_MODEL=ark-code-latest
```

模型 ID 和 baseUrl 以协作者实际账号可调用的服务为准。

## 8. 验证接口

健康检查：

```bash
curl -s http://localhost:8080/api/health
```

预期返回：

```json
{"repository":"rdf4j-memory","status":"ok"}
```

SPARQL 示例：

```bash
curl -s -X POST http://localhost:8080/api/sparql \
  -H 'Content-Type: application/json' \
  -d '{
    "limit": 3,
    "query": "PREFIX bm: <http://www.semanticweb.org/business-mock/ontology#> SELECT ?orderId WHERE { ?o a bm:PurchaseOrder ; bm:hasOrderId ?orderId . } ORDER BY ?orderId"
  }'
```

自然语言问答示例：

```bash
curl -s -X POST http://localhost:8080/api/ask \
  -H 'Content-Type: application/json' \
  -d '{"question":"哪些订单超期交付？列出订单号、供应商、物料、承诺日期和实际日期。","provider":"volcengine","limit":20}'
```

## 9. 当前样例结果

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

规则命中分布：

```text
R001 A类物料供应商资质合规：90
R008 结算前置条件校验：49
R005 交付短缺索赔触发：41
Q_CERT_EXPIRED 供应商认证过期：16
R002 质检时序合规：12
```

## 10. 关键产物

```text
ontology/business-mock-ontology-v2.owl
ontology/business-mock-ontology-v2.ttl
output/business-instances.ttl
output/foundry_v2_summary.json
output/rule_findings_summary.json
docs/rdf_validation_report.md
docs/rule_findings_report.md
docs/quality_report.md
```

## 11. 设计原则

```text
MySQL 保存原始业务事实。
Foundry v2 保存可信业务对象，并保留 raw 原始字段。
Ontology v2 定义企业语义。
RDF 实例表达可查询的语义关系。
RDF4J/SPARQL 提供确定性查询能力。
LLM 只负责受控地把自然语言问题转换为 SPARQL，并返回可复核结果。
```
