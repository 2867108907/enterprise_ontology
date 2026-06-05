# OCAP Ontology Workbench Console

React + Ant Design console for the OCAP ontology and semantic proof product described in `../README.md` and `../docs/ocap-ontology-modification-plan.md`.

The console is intentionally product-first instead of dashboard-first:

- OCAP 证明：默认入口，聚焦一个可复核的异常触发结论。
- 知识图谱：按触发、动作、处置证据和升级责任展示局部实例链路。
- 本体模型：维护 OCAP 类层级、对象属性、字面量属性、约束和值域。
- 交付资产：交付标准语义工件。
- 工作台配置：数据源、Mapping 和规则入口保留为治理能力，不进入领域本体。

Development:

```bash
npm install
npm run dev
```

The Vite dev server proxies `/api` requests to `http://localhost:8080`.

Production build:

```bash
npm run build
```

The build output is written to:

```text
../service/src/main/resources/static
```
