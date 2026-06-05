import {
  ApartmentOutlined,
  ApiOutlined,
  BranchesOutlined,
  CheckCircleOutlined,
  ClusterOutlined,
  DatabaseOutlined,
  FileTextOutlined,
  NodeIndexOutlined,
  PartitionOutlined,
  ThunderboltOutlined,
} from '@ant-design/icons'
import { Alert, App as AntApp, Button, Input, Select, Space, Spin, Table, Tag, Tree, Typography } from 'antd'
import type { CSSProperties, ReactNode } from 'react'
import { useEffect, useMemo, useState } from 'react'
import { api } from '../api/client'
import type { JsonMap, OntologyInstanceGraph, Workspace, WorkspaceObject } from '../types'
import { childObjectsForClass, layerLabelForId, parentIdForObject } from '../utils/ontology'

interface OntologyOverviewViewProps {
  workspace: Workspace | null
  onNavigate: (key: string, context?: JsonMap) => void
}

interface ActiveOntologyData {
  id: string
  label: string
  version: string
  namespace: string
  status: string
  sourceOfTruth: string
  summary: JsonMap
}

interface MetricCard {
  key: string
  label: string
  helper: string
  value: number
  tone: 'blue' | 'violet' | 'cyan' | 'amber' | 'green'
  icon: ReactNode
}

interface OverviewTreeNode {
  key: string
  title: ReactNode
  children?: OverviewTreeNode[]
}

export function OntologyOverviewView({ workspace, onNavigate }: OntologyOverviewViewProps) {
  const { message } = AntApp.useApp()
  const [activeOntology, setActiveOntology] = useState<ActiveOntologyData | null>(null)
  const [qualityData, setQualityData] = useState<JsonMap | null>(null)
  const [instanceGraph, setInstanceGraph] = useState<OntologyInstanceGraph | null>(null)
  const [overviewData, setOverviewData] = useState<JsonMap | null>(null)
  const [reasoningData, setReasoningData] = useState<JsonMap | null>(null)
  const [searchText, setSearchText] = useState('')
  const [loading, setLoading] = useState(false)
  const [error, setError] = useState('')

  async function load() {
    setLoading(true)
    setError('')
    try {
      const [activeResponse, qualityResponse, instanceResponse, overviewResponse, reasoningResponse] = await Promise.all([
        api.activeOntology(),
        api.ontologyQuality(),
        api.ontologyInstances(),
        api.workbenchOverview(),
        api.workbenchReasoning(),
      ])
      setActiveOntology(normalizeActiveOntology(activeResponse))
      setQualityData(qualityResponse)
      setInstanceGraph(instanceResponse)
      setOverviewData(overviewResponse)
      setReasoningData(reasoningResponse)
    } catch (err) {
      const nextError = err instanceof Error ? err.message : '本体总览加载失败'
      setError(nextError)
      message.error(nextError)
    } finally {
      setLoading(false)
    }
  }

  useEffect(() => {
    void load()
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [workspace?.id, workspace?.version])

  const objects = workspace?.modelObjects || []
  const qualitySummary = mapValue(qualityData?.summary || activeOntology?.summary)
  const graphSummary = mapValue(instanceGraph?.summary)
  const reasoningRules = useMemo(() => listOfMaps(reasoningData?.reasoningRules), [reasoningData])
  const propertyChains = useMemo(() => propertyChainItems(qualityData), [qualityData])
  const graphScopes = useMemo(() => listOfMaps(overviewData?.graphScopes), [overviewData])
  const modules = useMemo(() => listOfMaps(overviewData?.modules), [overviewData])
  const artifacts = useMemo(() => listOfMaps(overviewData?.artifacts), [overviewData])
  const filteredObjects = useMemo(() => {
    const keyword = searchText.trim().toLowerCase()
    if (!keyword) return objects
    return objects.filter((object) => [
      object.id,
      object.displayName,
      object.definition,
      object.ontologyLayer,
      object.conceptKind,
      ...(object.synonyms || []),
    ].map(textValue).some((value) => value.toLowerCase().includes(keyword)))
  }, [objects, searchText])
  const visibleObjectIds = useMemo(() => new Set(filteredObjects.map((object) => object.id)), [filteredObjects])
  const treeData = useMemo(() => buildOverviewTree(objects, visibleObjectIds), [objects, visibleObjectIds])
  const expandedKeys = useMemo(() => treeKeys(treeData).slice(0, 80), [treeData])
  const recentRows = useMemo(() => classRows(objects).slice(0, 6), [objects])
  const ruleStatus = useMemo(() => ruleStatusSummary(reasoningRules, propertyChains), [propertyChains, reasoningRules])
  const graphPreview = useMemo(() => graphPreviewData(instanceGraph), [instanceGraph])
  const qualityChecks = useMemo(() => listOfMaps(qualityData?.validationChecks), [qualityData])
  const competencyQuestions = useMemo(() => listOfMaps(qualityData?.competencyQuestions), [qualityData])
  const metrics = useMemo<MetricCard[]>(() => [
    {
      key: 'classes',
      label: '类 Classes',
      helper: `${objects.length || numberValue(qualitySummary.classCount)} 个当前工作区类`,
      value: numberValue(qualitySummary.classCount) || objects.length,
      tone: 'blue',
      icon: <FileTextOutlined />,
    },
    {
      key: 'properties',
      label: '属性 Properties',
      helper: `${numberValue(qualitySummary.datatypePropertyCount)} 数据属性 / ${numberValue(qualitySummary.objectPropertyCount)} 对象属性`,
      value: numberValue(qualitySummary.datatypePropertyCount) + numberValue(qualitySummary.objectPropertyCount),
      tone: 'violet',
      icon: <PartitionOutlined />,
    },
    {
      key: 'relations',
      label: '关系 Relations',
      helper: `${numberValue(graphSummary.relationCount)} 条 ABox 实例边`,
      value: numberValue(qualitySummary.objectPropertyCount),
      tone: 'cyan',
      icon: <BranchesOutlined />,
    },
    {
      key: 'instances',
      label: '实例 Instances',
      helper: `${numberValue(graphSummary.relationCount)} 条关系 / ${numberValue(graphSummary.typeCount)} 类实例类型`,
      value: numberValue(graphSummary.instanceCount),
      tone: 'amber',
      icon: <DatabaseOutlined />,
    },
    {
      key: 'rules',
      label: '规则 Rules',
      helper: `${reasoningRules.length} 工作台规则 / ${propertyChains.length} OWL chain`,
      value: reasoningRules.length + propertyChains.length,
      tone: 'green',
      icon: <ApartmentOutlined />,
    },
  ], [graphSummary, objects.length, propertyChains.length, qualitySummary, reasoningRules.length])

  const qualityScore = qualityChecks.filter((check) => !['fail', 'error'].includes(textValue(check.status))).length
  const qualityTotal = qualityChecks.length || numberValue(qualitySummary.validationCheckCount)
  const competencyPass = competencyQuestions.filter((question) => textValue(question.status) === 'pass').length || numberValue(qualitySummary.competencyQuestionPassCount)
  const competencyTotal = competencyQuestions.length || numberValue(qualitySummary.competencyQuestionCount)
  const selectedVersion = activeOntology?.version || workspace?.version || textValue(overviewData?.version) || 'current'

  return (
    <div className="ontology-dashboard">
      {error ? <Alert type="error" showIcon message="总览加载失败" description={error} /> : null}
      <section className="ontology-dashboard-head">
        <div>
          <div className="ontology-breadcrumb">本体管理 / {workspace?.displayName || activeOntology?.label || 'MES OCAP 本体'}</div>
          <Space size={[10, 8]} wrap>
            <Typography.Title level={2}>{workspace?.displayName || activeOntology?.label || 'MES OCAP 本体'}</Typography.Title>
            <Tag color={activeOntology?.status === 'pass' || textValue(qualitySummary.status) === 'pass' ? 'success' : 'processing'}>
              {textValue(qualitySummary.status) === 'pass' ? '质量通过' : textValue(activeOntology?.status || workspace?.status || '生产环境')}
            </Tag>
          </Space>
          <p>{workspace?.description || textValue(overviewData?.summary && mapValue(overviewData?.summary).businessScenario) || '面向晶圆厂 MES OCAP 的本体模型、规则推理和证据链知识图谱。'}</p>
          <div className="ontology-dashboard-meta">
            <span>源文件：{compactPath(activeOntology?.sourceOfTruth || workspace?.sourcePath || textValue(overviewData?.summary && mapValue(overviewData?.summary).workbenchSource))}</span>
            <span>命名空间：{activeOntology?.namespace || '-'}</span>
            <span>质量门：{qualityScore}/{qualityTotal || '-'} 检查 · CQ {competencyPass}/{competencyTotal || '-'}</span>
          </div>
        </div>
        <Space wrap className="ontology-dashboard-actions">
          <Select
            value={selectedVersion}
            options={[{ value: selectedVersion, label: `版本：${selectedVersion}` }]}
          />
          <Button icon={<CheckCircleOutlined />} onClick={() => onNavigate('exports')}>
            标准工件
          </Button>
          <Button type="primary" icon={<ClusterOutlined />} onClick={() => onNavigate('model')}>
            编辑本体
          </Button>
        </Space>
      </section>

      <section className="ontology-dashboard-tabs" aria-label="overview shortcuts">
        {[
          ['概览', 'overview'],
          ['结构', 'model'],
          ['类层次', 'model'],
          ['属性', 'model'],
          ['规则', 'reasoning'],
          ['实例', 'graph'],
          ['统计', 'exports'],
          ['设置', 'datasource'],
        ].map(([label, key], index) => (
          <button
            type="button"
            className={index === 0 ? 'is-active' : ''}
            key={`${label}-${key}`}
            onClick={() => index === 0 ? undefined : onNavigate(key)}
          >
            {label}
          </button>
        ))}
      </section>

      <section className="ontology-metric-grid">
        {metrics.map((metric) => (
          <button
            type="button"
            key={metric.key}
            className={`ontology-metric-card tone-${metric.tone}`}
            onClick={() => onNavigate(metricTarget(metric.key))}
          >
            <span className="ontology-metric-icon">{metric.icon}</span>
            <span>
              <small>{metric.label}</small>
              <strong>{formatNumber(metric.value)}</strong>
              <em>{metric.helper}</em>
            </span>
          </button>
        ))}
      </section>

      <section className="ontology-dashboard-main">
        <div className="ontology-dashboard-card ontology-structure-card">
          <div className="ontology-card-head">
            <strong>本体结构预览</strong>
            <Input.Search
              allowClear
              size="small"
              value={searchText}
              placeholder="搜索类名称..."
              onChange={(event) => setSearchText(event.target.value)}
            />
          </div>
          {treeData.length ? (
            <Tree
              className="ontology-overview-tree"
              blockNode
              showLine
              expandedKeys={expandedKeys}
              treeData={treeData}
              onSelect={(keys) => {
                const selectedId = textValue(keys[0])
                if (selectedId) onNavigate('model', { selectedObjectId: selectedId, requestId: `overview-tree-${Date.now()}` })
              }}
            />
          ) : (
            <div className="ontology-dashboard-empty">当前搜索没有匹配类。</div>
          )}
        </div>

        <div className="ontology-dashboard-card ontology-recent-card">
          <div className="ontology-card-head">
            <strong>本体类清单</strong>
            <Button size="small" type="link" onClick={() => onNavigate('model')}>查看全部</Button>
          </div>
          <Table
            size="small"
            rowKey="id"
            pagination={false}
            dataSource={recentRows}
            columns={[
              {
                title: '类名称',
                dataIndex: 'label',
                render: (value: string, row) => (
                  <button
                    type="button"
                    className="ontology-row-link"
                    onClick={() => onNavigate('model', { selectedObjectId: row.id, requestId: `overview-row-${Date.now()}` })}
                  >
                    <span>{row.icon}</span>
                    <strong>{value}</strong>
                  </button>
                ),
              },
              { title: '类型', dataIndex: 'kind', width: 130 },
              { title: '分层', dataIndex: 'layer', width: 150 },
              { title: '约束', dataIndex: 'restrictionCount', width: 92 },
            ]}
          />
        </div>
      </section>

      <section className="ontology-dashboard-lower">
        <div className="ontology-dashboard-card ontology-rule-card">
          <div className="ontology-card-head">
            <strong>规则执行状态</strong>
            <Button size="small" type="link" onClick={() => onNavigate('reasoning')}>查看更多</Button>
          </div>
          <div className="ontology-rule-state">
            <div
              className="ontology-rule-donut"
              style={{ '--enabled': `${ruleStatus.enabledPercent}%`, '--warning': `${ruleStatus.warningPercent}%` } as CSSProperties}
            >
              <span>总数</span>
              <strong>{ruleStatus.total}</strong>
            </div>
            <div className="ontology-rule-legend">
              <div><i className="enabled" />已启用 <strong>{ruleStatus.enabled}</strong></div>
              <div><i className="warning" />需关注 <strong>{ruleStatus.warning}</strong></div>
              <div><i className="error" />错误 <strong>{ruleStatus.error}</strong></div>
            </div>
          </div>
        </div>

        <div className="ontology-dashboard-card ontology-mini-graph-card">
          <div className="ontology-card-head">
            <strong>知识图谱预览</strong>
            <Button size="small" type="link" onClick={() => onNavigate('graph')}>打开图谱</Button>
          </div>
          <MiniGraph nodes={graphPreview.nodes} edges={graphPreview.edges} />
        </div>

        <div className="ontology-dashboard-card ontology-usage-card">
          <div className="ontology-card-head">
            <strong>使用情况统计</strong>
            <Tag>{textValue(instanceGraph?.mode || 'RDF4J')}</Tag>
          </div>
          <div className="ontology-usage-stats">
            <div>
              <span>能力问题</span>
              <strong>{numberValue(qualitySummary.competencyQuestionPassCount)}/{numberValue(qualitySummary.competencyQuestionCount)}</strong>
              <small>全部来自 domain YAML 质量报告</small>
            </div>
            <div>
              <span>推理事实</span>
              <strong>{countInferredRelations(instanceGraph)}</strong>
              <small>由 ABox factType 区分</small>
            </div>
            <div>
              <span>API 资产</span>
              <strong>{artifacts.length + modules.length + graphScopes.length}</strong>
              <small>模块 / 图谱分段 / 标准工件</small>
            </div>
          </div>
          <QualitySparkline checks={qualityChecks} questions={competencyQuestions} />
        </div>
      </section>

      {loading ? <Spin className="page-spinner" /> : null}
    </div>
  )
}

function MiniGraph({ nodes, edges }: { nodes: Array<{ id: string; label: string; type: string; x: number; y: number }>; edges: Array<{ source: string; target: string; inferred: boolean }> }) {
  const nodeById = new Map(nodes.map((node) => [node.id, node]))
  return (
    <svg className="ontology-mini-graph" viewBox="0 0 420 220" role="img" aria-label="knowledge graph preview">
      {edges.map((edge, index) => {
        const source = nodeById.get(edge.source)
        const target = nodeById.get(edge.target)
        if (!source || !target) return null
        return (
          <line
            key={`${edge.source}-${edge.target}-${index}`}
            x1={source.x}
            y1={source.y}
            x2={target.x}
            y2={target.y}
            className={edge.inferred ? 'is-inferred' : ''}
          />
        )
      })}
      {nodes.map((node, index) => (
        <g key={node.id}>
          <circle cx={node.x} cy={node.y} r={index === 0 ? 14 : 11} className={`node-tone-${index % 5}`} />
          <text x={node.x + 16} y={node.y + 4}>{node.label}</text>
        </g>
      ))}
    </svg>
  )
}

function QualitySparkline({ checks, questions }: { checks: JsonMap[]; questions: JsonMap[] }) {
  const values = [
    ...checks.map((item) => statusScore(item.status)),
    ...questions.map((item) => statusScore(item.status)),
  ].slice(0, 12)
  const points = values.length
    ? values.map((value, index) => `${20 + index * (220 / Math.max(1, values.length - 1))},${76 - value * 46}`).join(' ')
    : '20,64 60,44 100,54 140,36 180,42 220,30'
  return (
    <svg className="ontology-quality-line" viewBox="0 0 260 86" aria-label="quality checks sparkline">
      <polyline points={points} />
      {points.split(' ').map((point, index) => {
        const [x, y] = point.split(',')
        return <circle key={`${point}-${index}`} cx={Number(x)} cy={Number(y)} r="3" />
      })}
    </svg>
  )
}

function buildOverviewTree(objects: WorkspaceObject[], visibleIds: Set<string>): OverviewTreeNode[] {
  const objectById = new Map(objects.map((object) => [object.id, object]))
  const roots = objects.filter((object) => !parentIdForObject(object) || !objectById.has(parentIdForObject(object)))
  const filteredRoots = roots
    .map((root) => buildOverviewTreeNode(root, objects, visibleIds))
    .filter((node): node is OverviewTreeNode => Boolean(node))
  return filteredRoots
}

function buildOverviewTreeNode(object: WorkspaceObject, objects: WorkspaceObject[], visibleIds: Set<string>): OverviewTreeNode | null {
  const children = childObjectsForClass(object.id, objects)
    .map((child) => buildOverviewTreeNode(child, objects, visibleIds))
    .filter((node): node is OverviewTreeNode => Boolean(node))
  const visible = visibleIds.has(object.id)
  if (!visible && !children.length) return null
  const layer = layerLabelForId(object.ontologyLayerId || object.ontologyLayer || '')
  return {
    key: object.id,
    title: (
      <span className="ontology-overview-tree-title">
        <FileTextOutlined />
        <strong>{object.displayName || object.id}</strong>
        <small>{layer || object.id}</small>
      </span>
    ),
    children,
  }
}

function treeKeys(nodes: OverviewTreeNode[]): string[] {
  return nodes.flatMap((node) => [node.key, ...treeKeys(node.children || [])])
}

function classRows(objects: WorkspaceObject[]) {
  return objects
    .map((object) => ({
      id: object.id,
      label: object.displayName || object.id,
      kind: object.abstractConcept ? '抽象类' : object.conceptKind || '标准类',
      layer: layerLabelForId(object.ontologyLayerId || object.ontologyLayer || '') || object.ontologyLayer || '-',
      restrictionCount: (object.propertyTypes?.length || object.properties?.length || 0) + (object.relationTypes?.length || object.relations?.length || 0),
      icon: iconForClass(object),
    }))
    .sort((a, b) => b.restrictionCount - a.restrictionCount || a.label.localeCompare(b.label))
}

function iconForClass(object: WorkspaceObject) {
  const id = object.id.toLowerCase()
  if (id.includes('event')) return <ThunderboltOutlined />
  if (id.includes('case')) return <ApartmentOutlined />
  if (id.includes('plan') || id.includes('action')) return <CheckCircleOutlined />
  if (id.includes('measurement') || id.includes('limit')) return <NodeIndexOutlined />
  return <FileTextOutlined />
}

function graphPreviewData(graph: OntologyInstanceGraph | null) {
  const instances = graph?.instances || []
  const relations = graph?.relations || []
  const selectedRelations = relations.slice(0, 8)
  const ids = Array.from(new Set(selectedRelations.flatMap((relation) => [relation.source, relation.target]))).slice(0, 8)
  const fallbackIds = ids.length ? ids : instances.slice(0, 7).map((instance) => instance.id)
  const radius = 76
  const nodes = fallbackIds.map((id, index) => {
    const instance = instances.find((item) => item.id === id)
    const angle = (Math.PI * 2 * index) / Math.max(1, fallbackIds.length)
    return {
      id,
      label: shortLabel(instance?.label || id),
      type: instance?.typeLabel || instance?.type || 'Instance',
      x: index === 0 ? 210 : 210 + Math.cos(angle) * radius,
      y: index === 0 ? 110 : 110 + Math.sin(angle) * radius,
    }
  })
  const nodeIds = new Set(nodes.map((node) => node.id))
  return {
    nodes,
    edges: selectedRelations
      .filter((relation) => nodeIds.has(relation.source) && nodeIds.has(relation.target))
      .map((relation) => ({ source: relation.source, target: relation.target, inferred: relation.factType === 'inferred' })),
  }
}

function ruleStatusSummary(reasoningRules: JsonMap[], propertyChains: Array<{ outputPredicate: string; chain: string[] }>) {
  const ruleRows = [
    ...reasoningRules.map((rule) => textValue(rule.status || 'enabled')),
    ...propertyChains.map(() => 'enabled'),
  ]
  const total = ruleRows.length
  const enabled = ruleRows.filter((status) => status === 'enabled' || status === 'pass').length
  const error = ruleRows.filter((status) => status.includes('error') || status.includes('fail')).length
  const warning = Math.max(0, total - enabled - error)
  return {
    total,
    enabled,
    warning,
    error,
    enabledPercent: total ? Math.round((enabled / total) * 100) : 0,
    warningPercent: total ? Math.round(((enabled + warning) / total) * 100) : 0,
  }
}

function propertyChainItems(qualityData: JsonMap | null) {
  return listOfMaps(qualityData?.validationChecks)
    .filter((check) => textValue(check.id) === 'property_chain_axiom')
    .flatMap((check) => listValue(check.items).map(textValue))
    .map((item) => {
      const [outputPredicate = '', chainText = ''] = item.split(':')
      return {
        outputPredicate: outputPredicate.trim(),
        chain: chainText.split('->').map((part) => part.trim()).filter(Boolean),
      }
    })
    .filter((item) => item.outputPredicate && item.chain.length)
}

function metricTarget(key: string) {
  if (key === 'instances' || key === 'relations') return 'graph'
  if (key === 'rules') return 'reasoning'
  return 'model'
}

function countInferredRelations(graph: OntologyInstanceGraph | null) {
  return (graph?.relations || []).filter((relation) => relation.factType === 'inferred').length
}

function statusScore(value: unknown) {
  const status = textValue(value)
  if (status === 'pass' || status === 'enabled') return 1
  if (status === 'info' || status === 'warning') return 0.68
  if (status === 'fail' || status === 'error') return 0.18
  return 0.5
}

function normalizeActiveOntology(raw: JsonMap): ActiveOntologyData {
  return {
    id: textValue(raw.id || raw.ontologyId),
    label: textValue(raw.label),
    version: textValue(raw.version || raw.schemaVersion),
    namespace: textValue(raw.namespace),
    status: textValue(raw.status || mapValue(raw.summary).status),
    sourceOfTruth: textValue(raw.sourceOfTruth),
    summary: mapValue(raw.summary),
  }
}

function formatNumber(value: number) {
  return Number.isFinite(value) ? new Intl.NumberFormat('zh-CN').format(value) : '0'
}

function compactPath(value: string) {
  if (!value) return '-'
  const parts = value.split('/')
  return parts.length > 3 ? parts.slice(-3).join('/') : value
}

function shortLabel(value: string) {
  const text = textValue(value)
  return text.length > 12 ? `${text.slice(0, 10)}...` : text
}

function mapValue(value: unknown): JsonMap {
  return value && typeof value === 'object' && !Array.isArray(value) ? value as JsonMap : {}
}

function listOfMaps(value: unknown): JsonMap[] {
  return Array.isArray(value)
    ? value.filter((item): item is JsonMap => Boolean(item) && typeof item === 'object' && !Array.isArray(item))
    : []
}

function listValue(value: unknown): unknown[] {
  if (Array.isArray(value)) return value
  return value === undefined || value === null || value === '' ? [] : [value]
}

function numberValue(value: unknown): number {
  if (typeof value === 'number' && Number.isFinite(value)) return value
  const parsed = Number.parseInt(textValue(value), 10)
  return Number.isFinite(parsed) ? parsed : 0
}

function textValue(value: unknown): string {
  return value === undefined || value === null ? '' : String(value).trim()
}
