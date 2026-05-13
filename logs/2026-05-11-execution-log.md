# 2026-05-11 示例执行摘要

本文记录 MVP 数据链路的一次样例执行结果，供协作者对照复跑和验证。

## 执行内容

1. 准备 Python 依赖：

```text
pymysql
pymongo
rdflib
pyyaml
```

2. 执行 Foundry v2 ETL：

```text
scripts/foundry_object_etl.py
```

结果：

```text
foundry_v2.objects = 2795
foundry_v2.raw_snapshots = 2795
foundry_v2.quality_findings = 208
```

3. 生成本体 v2：

```text
scripts/generate_ontology_v2.py
ontology/business-mock-ontology-v2.owl
ontology/business-mock-ontology-v2.ttl
```

4. 导出 RDF 实例：

```text
scripts/rdf_export.py
output/business-instances.ttl = 35886 instance triples
```

5. 构建 Spring Boot + RDF4J 服务：

```text
service/target/semantic-search-service-0.1.0.jar
```

6. 服务接口验证：

```text
GET /api/health -> ok
POST /api/sparql -> 返回 PO000001、PO000002、PO000003
GET /api/ontology/schema -> 返回本体白名单
GET /api/model-settings -> 返回模型服务配置状态
```

7. 规则/决策模型层验证：

```text
config/decision_models.yaml
scripts/rule_engine.py
foundry_v2.rule_findings = 208
R001 = 90
R008 = 49
R005 = 41
Q_CERT_EXPIRED = 16
R002 = 12
Blocking = 139
```

8. 前端能力验证：

```text
语义问答
SPARQL 实验室
规则/风险入口
本体治理视图
RuleFinding 处置队列
治理快照和审计日志
```

## 复跑入口

```bash
.venv/bin/python scripts/foundry_object_etl.py --as-of 2026-05-11
.venv/bin/python scripts/rule_engine.py --as-of 2026-05-11
.venv/bin/python scripts/generate_ontology_v2.py
.venv/bin/python scripts/rdf_export.py --as-of 2026-05-11
```

## 说明

自然语言问答需要协作者在运行环境中配置可用的模型 API Key。数据库连接、模型服务地址和模型 ID 请按实际环境调整。
