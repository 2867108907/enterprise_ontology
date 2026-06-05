import {
  NodeIndexOutlined,
} from '@ant-design/icons'
import { Alert, App as AntApp, Button, Select, Space, Spin, Typography } from 'antd'
import { useEffect, useMemo, useState } from 'react'
import { api } from '../api/client'
import type {
  JsonMap,
  OntologyInstance,
  OntologyInstanceGraph,
  OntologyInstanceRelation,
  Workspace,
} from '../types'

interface BusinessGraphViewProps {
  workspace: Workspace | null
  onRefreshWorkspaces: () => Promise<unknown>
  onNavigate: (key: string, context?: JsonMap) => void
  navigationContext?: JsonMap | null
  selectedEntityId?: string
  onSelectEntity?: (entityId: string) => void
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

type GraphScope = string

interface GraphScopeConfig {
  key: GraphScope
  title: string
  detail: string
  purpose: string
  anchorTypes: string[]
  includePredicates: string[]
  inferredPredicates: string[]
  defaultDepth: number
  maxNodes: number
  displayRule: string
}

interface GraphSliceNode {
  id: string
  label: string
  type: string
  typeLabel: string
  depth: number
}

interface GraphSlice {
  config: GraphScopeConfig
  anchor: GraphSliceNode | null
  nodes: GraphSliceNode[]
  relations: OntologyInstanceRelation[]
  predicatePath: string
  inferredRelation: OntologyInstanceRelation | null
  explicitCount: number
  inferredCount: number
}

export function BusinessGraphView({ workspace, onNavigate, navigationContext, selectedEntityId, onSelectEntity }: BusinessGraphViewProps) {
  const { message } = AntApp.useApp()
  const [activeOntology, setActiveOntology] = useState<ActiveOntologyData | null>(null)
  const [instanceGraph, setInstanceGraph] = useState<OntologyInstanceGraph | null>(null)
  const [graphScopeConfigs, setGraphScopeConfigs] = useState<GraphScopeConfig[]>(defaultGraphScopeConfigs())
  const [loading, setLoading] = useState(false)
  const [error, setError] = useState('')
  const [graphScope, setGraphScope] = useState<GraphScope>('')
  const [pathFactFilter, setPathFactFilter] = useState('all')
  const [relationFilter, setRelationFilter] = useState('all')
  const [ruleFilter, setRuleFilter] = useState('all')
  const [selectedAnchorId, setSelectedAnchorId] = useState('')

  async function loadBusinessGraph() {
    setLoading(true)
    setError('')
    try {
      const [activeResponse, instanceResponse, overviewResponse] = await Promise.all([
        api.activeOntology(),
        api.ontologyInstances(),
        api.workbenchOverview(),
      ])
      setActiveOntology(normalizeActiveOntology(activeResponse))
      setInstanceGraph(instanceResponse)
      setGraphScopeConfigs(normalizeGraphScopeConfigs(overviewResponse))
    } catch (err) {
      const nextError = err instanceof Error ? err.message : '加载 OCAP 本体数据失败'
      setError(nextError)
      message.error(nextError)
    } finally {
      setLoading(false)
    }
  }

  useEffect(() => {
    void loadBusinessGraph()
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [workspace?.id, workspace?.version])

  const instanceRows = useMemo(() => instanceGraph?.instances || [], [instanceGraph])
  const graphScopeConfigMap = useMemo(
    () => new Map(graphScopeConfigs.map((config) => [config.key, config])),
    [graphScopeConfigs],
  )
  const segmentScopeConfigs = useMemo(
    () => graphScopeConfigs.filter((config) => config.key !== 'ontology' && config.key !== 'instance'),
    [graphScopeConfigs],
  )
  const selectedGraphScopeConfig = graphScopeConfigMap.get(graphScope) || defaultGraphScopeConfig(graphScope)
  const graphAnchorTypes = useMemo(
    () => new Set(segmentScopeConfigs.flatMap((config) => config.anchorTypes).filter(isInstanceAnchorType)),
    [segmentScopeConfigs],
  )
  const anchorOptions = useMemo(
    () => instanceRows
      .filter((instance) => isGraphAnchorCandidate(instance, graphAnchorTypes))
      .map((instance) => ({
        value: instance.id,
        label: `${instance.label || instance.id} · ${anchorKindLabel(instance.type, instance.typeLabel)}`,
      })),
    [graphAnchorTypes, instanceRows],
  )
  const selectedAnchor = useMemo(
    () => instanceRows.find((instance) => instance.id === selectedAnchorId) || null,
    [instanceRows, selectedAnchorId],
  )
  const currentAnchorCandidates = useMemo(
    () => instanceRows.filter((instance) => matchesAnchorTypes(instance, selectedGraphScopeConfig.anchorTypes)),
    [instanceRows, selectedGraphScopeConfig.anchorTypes],
  )

  useEffect(() => {
    const requestedRuleId = textValue(navigationContext?.ruleId).trim()
    if (requestedRuleId) setRuleFilter(requestedRuleId)
  }, [navigationContext?.ruleId])

  useEffect(() => {
    if (!instanceRows.length) return
    const requestedAnchorId = textValue(navigationContext?.selectedAnchorId || navigationContext?.instanceId || selectedEntityId).trim()
    const requestedAnchor = requestedAnchorId ? instanceRows.find((instance) => instance.id === requestedAnchorId) : null
    if (requestedAnchor) {
      setSelectedAnchorId(requestedAnchor.id)
      return
    }
    const selectedStillValid = selectedAnchorId && currentAnchorCandidates.some((instance) => instance.id === selectedAnchorId)
    if (selectedStillValid) return
    setSelectedAnchorId(currentAnchorCandidates[0]?.id || instanceRows[0]?.id || '')
  }, [currentAnchorCandidates, instanceRows, navigationContext, selectedAnchorId, selectedEntityId])

  useEffect(() => {
    if (!segmentScopeConfigs.length) return
    if (segmentScopeConfigs.some((config) => config.key === graphScope)) return
    setGraphScope(segmentScopeConfigs[0].key)
  }, [graphScope, segmentScopeConfigs])
  const relationRows = useMemo(() => instanceGraph?.relations || [], [instanceGraph])
  const graphSliceMap = useMemo(
    () => new Map(segmentScopeConfigs.map((config) => [
      config.key,
      buildGraphSlice(instanceRows, relationRows, selectedAnchorId, config),
    ])),
    [instanceRows, relationRows, segmentScopeConfigs, selectedAnchorId],
  )
  const selectedGraphSlice = graphSliceMap.get(graphScope) || buildGraphSlice(instanceRows, relationRows, selectedAnchorId, selectedGraphScopeConfig)
  const relationFilterOptions = useMemo(() => {
    const relationNames = new Map<string, string>()
    selectedGraphSlice.relations.forEach((row) => relationNames.set(row.predicate, row.predicateLabel || row.predicate))
    return [
      { label: '全部关系', value: 'all' },
      ...Array.from(relationNames.entries()).sort((a, b) => a[1].localeCompare(b[1])).map(([value, label]) => ({ value, label })),
    ]
  }, [selectedGraphSlice.relations])
  const ruleFilterOptions = useMemo(() => [
    { label: '全部规则', value: 'all' },
    ...ruleOptionsFromRelations(selectedGraphSlice.relations),
  ], [selectedGraphSlice.relations])
  useEffect(() => {
    if (relationFilter === 'all') return
    if (relationFilterOptions.some((option) => option.value === relationFilter)) return
    setRelationFilter('all')
  }, [relationFilter, relationFilterOptions])
  useEffect(() => {
    if (ruleFilter === 'all') return
    if (ruleFilterOptions.some((option) => option.value === ruleFilter)) return
    setRuleFilter('all')
  }, [ruleFilter, ruleFilterOptions])
  const scopedGraphRelations = selectedGraphSlice.relations
  const filteredGraphRelations = useMemo(
    () => scopedGraphRelations.filter((relation) => {
      if (pathFactFilter !== 'all' && relation.factType !== pathFactFilter) return false
      if (relationFilter !== 'all' && relation.predicate !== relationFilter) return false
      if (ruleFilter !== 'all' && relation.ruleId !== ruleFilter && relation.source !== ruleFilter && relation.target !== ruleFilter) return false
      return true
    }),
    [pathFactFilter, relationFilter, ruleFilter, scopedGraphRelations],
  )
  const factFilterOptions = [
    { label: '全部事实', value: 'all' },
    { label: '显式事实', value: 'explicit' },
    { label: '推理事实', value: 'inferred' },
  ]
  const graphScopeCards: Array<{ key: GraphScope; title: string; detail: string; count: number }> = segmentScopeConfigs
    .map((config) => ({
      key: config.key,
      title: config.title,
      detail: config.detail,
      count: graphSliceMap.get(config.key)?.relations.length || 0,
    }))
  const selectedGraphScopeCard = graphScopeCards.find((card) => card.key === graphScope) || {
    key: graphScope,
    title: selectedGraphScopeConfig.title || '未配置分段',
    detail: selectedGraphScopeConfig.detail || '需要在工作台配置图谱分段',
    count: scopedGraphRelations.length,
  }
  const scopeRelationLimit = selectedGraphScopeConfig.maxNodes || 12
  const visibleGraphRelations = filteredGraphRelations.slice(0, scopeRelationLimit)
  const selectedSliceExplicitCount = selectedGraphSlice.explicitCount
  const selectedSliceInferredCount = selectedGraphSlice.inferredCount
  const selectedSlicePredicatePath = selectedGraphSlice.predicatePath
  const relationFilterLabel = relationFilterOptions.find((option) => option.value === relationFilter)?.label || relationFilter
  const ruleFilterLabel = ruleFilterOptions.find((option) => option.value === ruleFilter)?.label || ruleFilter

  return (
    <div className="path-workbench">
      {error && <Alert type="error" showIcon title="OCAP 本体数据加载失败" description={error} />}

      <section className="path-workbench-header">
        <div>
          <Typography.Text className="ontology-kicker">知识图谱</Typography.Text>
          <Typography.Title level={3}>OCAP分段证据链</Typography.Title>
          <div className="ontology-identity-line">
            <span>{activeOntology?.label || workspace?.displayName || 'OCAP 领域本体'}</span>
            <span>{selectedGraphScopeCard.title}</span>
            <span>{selectedAnchor?.label || selectedAnchorId || '选择 Case / 事件锚点'}</span>
          </div>
        </div>
        <Space wrap>
          <Select
            className="graph-anchor-select"
            showSearch
            value={selectedAnchorId || undefined}
            placeholder="选择 Case / 事件锚点"
            options={anchorOptions}
            optionFilterProp="label"
            onChange={(value) => {
              setSelectedAnchorId(value)
              onSelectEntity?.(value)
            }}
          />
          <Button
            icon={<NodeIndexOutlined />}
            onClick={() => onNavigate('reasoning', {
              ruleId: ruleFilter !== 'all' ? ruleFilter : undefined,
              selectedAnchorId,
              requestId: `graph-rule-${Date.now()}`,
            })}
          >
            查看规则推理
          </Button>
        </Space>
      </section>

      <section className="graph-scope-strip" aria-label="图谱分段切换">
        {graphScopeCards.map((card) => (
          <button
            type="button"
            key={card.key}
            className={`graph-scope-card ${graphScope === card.key ? 'is-selected' : ''}`}
            onClick={() => setGraphScope(card.key)}
          >
            <span>{card.title}</span>
            <strong>{card.count}</strong>
            <small>{card.detail}</small>
          </button>
        ))}
        {!graphScopeCards.length ? <span className="ontology-empty-note">未配置图谱分段。</span> : null}
      </section>

      <section className="path-inspector-grid graph-inspector-grid">
        <aside className="path-query-panel">
          <div>
            <Typography.Text className="ontology-kicker">图谱过滤器</Typography.Text>
            <Typography.Title level={4}>{selectedGraphScopeCard.title}</Typography.Title>
          </div>
          <div className="path-field">
            <span>锚点</span>
            <strong>{selectedGraphSlice.anchor?.label || selectedAnchor?.label || '-'}</strong>
            <code>{selectedGraphSlice.anchor?.id || selectedAnchorId || '-'}</code>
          </div>
          <div className="path-field">
            <span>当前子图</span>
            <strong>{selectedGraphSlice.nodes.length} 个节点 / {selectedGraphSlice.relations.length} 条边</strong>
            <code>{selectedGraphSlice.predicatePath}</code>
          </div>
          <div className="graph-filter-stack">
            <label className="graph-filter-control">
              <span>按关系过滤</span>
              <Select
                showSearch
                value={relationFilter}
                options={relationFilterOptions}
                onChange={setRelationFilter}
                optionFilterProp="label"
              />
            </label>
            <label className="graph-filter-control">
              <span>按规则过滤</span>
              <Select
                value={ruleFilter}
                options={ruleFilterOptions}
                onChange={setRuleFilter}
              />
            </label>
            <label className="graph-filter-control">
              <span>事实类型</span>
              <Select
                value={pathFactFilter}
                options={factFilterOptions}
                onChange={setPathFactFilter}
              />
            </label>
          </div>
          <div className="path-filter-list">
            {visibleGraphRelations.map((relation) => (
              <div className="path-filter-row" key={relation.id}>
                <span className={`fact-pill ${relation.factType === 'inferred' ? 'inferred' : 'explicit'}`}>
                  {relation.factType === 'inferred' ? '推理' : '显式'}
                </span>
                <strong>{relation.predicateLabel || relation.predicate}</strong>
                <small>{relation.sourceLabel || relation.source} {'->'} {relation.targetLabel || relation.target}</small>
              </div>
            ))}
            {!visibleGraphRelations.length && <span className="ontology-empty-note">当前分段没有匹配关系。</span>}
          </div>
        </aside>

        <main className="trace-canvas-panel">
          <div className="graph-canvas-heading">
            <Typography.Text className="ontology-kicker">{selectedGraphScopeCard.title}</Typography.Text>
            <Typography.Title level={4}>
              {`${selectedGraphScopeCard.title}${selectedAnchor?.label ? ` · ${selectedAnchor.label}` : ''}`}
            </Typography.Title>
            <p>{selectedGraphScopeConfig.purpose}</p>
          </div>
          <ScopedGraphCanvas
            slice={selectedGraphSlice}
            relations={visibleGraphRelations}
          />
        </main>

        <aside className="path-evidence-panel">
          <div>
            <Typography.Text className="ontology-kicker">图谱证据</Typography.Text>
            <Typography.Title level={4}>{selectedGraphScopeCard.title}</Typography.Title>
          </div>
          <div className="evidence-card inferred">
            <span>结论</span>
            <strong>{selectedGraphSlice.inferredRelation?.predicateLabel || selectedGraphSlice.inferredRelation?.predicate || selectedGraphSlice.predicatePath || '-'}</strong>
            <small>
              {selectedGraphSlice.inferredRelation
                ? `${firstNonBlank(selectedGraphSlice.inferredRelation.sourceLabel, selectedGraphSlice.inferredRelation.source)} -> ${firstNonBlank(selectedGraphSlice.inferredRelation.targetLabel, selectedGraphSlice.inferredRelation.target)}`
                : `${selectedGraphSlice.nodes.length} 个节点 / ${selectedGraphSlice.relations.length} 条边`}
            </small>
          </div>
          <div className="evidence-card">
            <span>证据路径</span>
            <strong>{selectedSlicePredicatePath}</strong>
          </div>
          <div className="lineage-list">
            <div>
              <span>显式事实</span>
              <strong>{selectedSliceExplicitCount}</strong>
            </div>
            <div>
              <span>推理事实</span>
              <strong>{selectedSliceInferredCount}</strong>
            </div>
            <div>
              <span>分段类型</span>
              <strong>{selectedGraphScopeCard.title}</strong>
            </div>
          </div>
          <div className="evidence-card">
            <span>裁剪规则</span>
            <strong>{`${selectedGraphScopeConfig.defaultDepth || 1}跳 / 最多${scopeRelationLimit}条边`}</strong>
            <small>{selectedGraphScopeConfig.displayRule || selectedGraphScopeConfig.includePredicates.slice(0, 5).join(' / ')}</small>
          </div>
          <div className="graph-filter-summary">
            <div>
              <span>当前图</span>
              <strong>{selectedGraphScopeCard.title}</strong>
            </div>
            <div>
              <span>锚点</span>
              <strong>{selectedAnchor?.label || selectedAnchorId || '-'}</strong>
            </div>
            <div>
              <span>按关系过滤</span>
              <strong>{relationFilterLabel}</strong>
            </div>
            <div>
              <span>按规则过滤</span>
              <strong>{ruleFilterLabel}</strong>
            </div>
            <div>
              <span>过滤后关系</span>
              <strong>{filteredGraphRelations.length}</strong>
            </div>
          </div>
        </aside>
      </section>

      {loading && <Spin className="page-spinner" />}
    </div>
  )
}

function GraphRelationCard({ relation, compact = false }: { relation: OntologyInstanceRelation; compact?: boolean }) {
  return (
    <div className={`graph-relation-card ${relation.factType === 'inferred' ? 'is-inferred' : ''} ${compact ? 'is-compact' : ''}`}>
      <div>
        <span className={`fact-pill ${relation.factType === 'inferred' ? 'inferred' : 'explicit'}`}>
          {relation.factType === 'inferred' ? '推理' : '显式'}
        </span>
        <strong>{firstNonBlank(relation.predicateLabel, relation.predicate)}</strong>
      </div>
      <div className="graph-relation-path">
        <span>{firstNonBlank(relation.sourceLabel, relation.source)}</span>
        <em>{'->'}</em>
        <span>{firstNonBlank(relation.targetLabel, relation.target)}</span>
      </div>
      {(relation.ruleLabel || relation.ruleId || relation.evidenceLabel || relation.evidenceId) && (
        <small>{firstNonBlank(relation.ruleLabel, relation.ruleId, relation.evidenceLabel, relation.evidenceId)}</small>
      )}
    </div>
  )
}

function ScopedGraphCanvas({ slice, relations }: { slice: GraphSlice; relations: OntologyInstanceRelation[] }) {
  const anchorId = slice.anchor?.id || ''
  const visibleNodes = slice.nodes.slice(0, slice.config.maxNodes || 12)
  const inferred = slice.inferredRelation
  return (
    <div className="scoped-graph-canvas">
      <div className="scoped-node-strip">
        {visibleNodes.map((node) => (
          <div className={`scoped-node ${node.id === anchorId ? 'is-anchor' : ''}`} key={node.id}>
            <span>{node.typeLabel || node.type || 'Instance'}</span>
            <strong>{node.label}</strong>
            <small>{node.id}</small>
          </div>
        ))}
        {!visibleNodes.length ? <span className="ontology-empty-note">当前分段没有匹配节点。</span> : null}
      </div>
      {inferred ? (
        <div className="scoped-inferred-row">
          <span>{firstNonBlank(inferred.predicateLabel, inferred.predicate)}</span>
          <strong>{firstNonBlank(inferred.sourceLabel, inferred.source)} {'->'} {firstNonBlank(inferred.targetLabel, inferred.target)}</strong>
          <em>推理事实</em>
        </div>
      ) : null}
      <div className="graph-relation-list compact">
        {relations.map((relation) => <GraphRelationCard key={relation.id} relation={relation} compact />)}
        {!relations.length ? <span className="ontology-empty-note">当前过滤条件下没有关系。</span> : null}
      </div>
    </div>
  )
}

function buildGraphSlice(
  instances: OntologyInstance[],
  relations: OntologyInstanceRelation[],
  anchorId: string,
  config: GraphScopeConfig,
): GraphSlice {
  const instanceById = new Map(instances.map((instance) => [instance.id, instance]))
  const scopedRelations = filterRelationsByPredicates(relations, config.includePredicates)
  const anchor = chooseGraphAnchor(instances, scopedRelations, anchorId, config.anchorTypes)
  const depthLimit = Math.max(1, config.defaultDepth || 1)
  const nodeLimit = Math.max(2, config.maxNodes || 12)
  const nodeDepth = new Map<string, number>()
  const queue: Array<{ id: string; depth: number }> = []
  if (anchor) {
    nodeDepth.set(anchor.id, 0)
    queue.push({ id: anchor.id, depth: 0 })
  }

  while (queue.length && nodeDepth.size < nodeLimit) {
    const current = queue.shift()
    if (!current || current.depth >= depthLimit) continue
    scopedRelations
      .filter((relation) => relation.source === current.id || relation.target === current.id)
      .forEach((relation) => {
        const nextId = relation.source === current.id ? relation.target : relation.source
        if (!nextId || nodeDepth.has(nextId) || nodeDepth.size >= nodeLimit) return
        nodeDepth.set(nextId, current.depth + 1)
        queue.push({ id: nextId, depth: current.depth + 1 })
      })
  }

  if (!nodeDepth.size) {
    scopedRelations.slice(0, nodeLimit).forEach((relation, index) => {
      if (!nodeDepth.has(relation.source)) nodeDepth.set(relation.source, index)
      if (nodeDepth.size < nodeLimit && !nodeDepth.has(relation.target)) nodeDepth.set(relation.target, index + 1)
    })
  }

  const nodeIds = new Set(nodeDepth.keys())
  const sliceRelations = scopedRelations
    .filter((relation) => nodeIds.has(relation.source) && nodeIds.has(relation.target))
    .slice(0, Math.max(nodeLimit, config.includePredicates.length || 0))
  const nodes = Array.from(nodeDepth.entries())
    .sort((a, b) => a[1] - b[1] || labelForInstance(a[0], instanceById).localeCompare(labelForInstance(b[0], instanceById)))
    .map(([id, depth]) => {
      const instance = instanceById.get(id)
      return {
        id,
        label: firstNonBlank(instance?.label, id),
        type: firstNonBlank(instance?.type),
        typeLabel: firstNonBlank(instance?.typeLabel, instance?.type),
        depth,
      }
    })
  const inferredRelation = sliceRelations.find((relation) => relation.factType === 'inferred') || null
  return {
    config,
    anchor: anchor ? {
      id: anchor.id,
      label: firstNonBlank(anchor.label, anchor.id),
      type: firstNonBlank(anchor.type),
      typeLabel: firstNonBlank(anchor.typeLabel, anchor.type),
      depth: 0,
    } : null,
    nodes,
    relations: sliceRelations,
    predicatePath: predicatePath(sliceRelations),
    inferredRelation,
    explicitCount: sliceRelations.filter((relation) => relation.factType !== 'inferred').length,
    inferredCount: sliceRelations.filter((relation) => relation.factType === 'inferred').length,
  }
}

function chooseGraphAnchor(
  instances: OntologyInstance[],
  relations: OntologyInstanceRelation[],
  requestedAnchorId: string,
  anchorTypes: string[],
): OntologyInstance | null {
  const requested = instances.find((instance) => instance.id === requestedAnchorId)
  if (requested && matchesAnchorTypes(requested, anchorTypes)) return requested
  const relationNodeIds = new Set(relations.flatMap((relation) => [relation.source, relation.target]))
  return instances.find((instance) => relationNodeIds.has(instance.id) && matchesAnchorTypes(instance, anchorTypes)) ||
    instances.find((instance) => relationNodeIds.has(instance.id)) ||
    requested ||
    instances[0] ||
    null
}

function predicatePath(relations: OntologyInstanceRelation[]) {
  const predicates = Array.from(new Set(relations.map((relation) => relation.predicate).filter(Boolean)))
  return predicates.length ? predicates.join(' -> ') : '-'
}

function labelForInstance(id: string, instances: Map<string, OntologyInstance>) {
  const instance = instances.get(id)
  return firstNonBlank(instance?.label, id)
}

function isInstanceAnchorType(type: string) {
  return !['Class', 'ObjectProperty', 'DatatypeProperty'].includes(type)
}

function isGraphAnchorCandidate(instance: OntologyInstance, anchorTypes: Set<string>) {
  if (!anchorTypes.size) return true
  return anchorTypes.has(instance.type) || anchorTypes.has(instance.typeLabel)
}

function matchesAnchorTypes(instance: OntologyInstance, anchorTypes: string[]) {
  const allowed = new Set(anchorTypes.filter(isInstanceAnchorType))
  if (!allowed.size) return true
  return allowed.has(instance.type) || allowed.has(instance.typeLabel)
}

function anchorKindLabel(type: string, typeLabel: string) {
  return firstNonBlank(typeLabel, type, '实例')
}

function normalizeActiveOntology(raw: JsonMap): ActiveOntologyData {
  return {
    id: textValue(raw.id),
    label: textValue(raw.label),
    version: textValue(raw.version),
    namespace: textValue(raw.namespace),
    status: textValue(raw.status),
    sourceOfTruth: textValue(raw.sourceOfTruth),
    summary: mapValue(raw.summary),
  }
}

function normalizeGraphScopeConfigs(raw: JsonMap): GraphScopeConfig[] {
  const fallback = defaultGraphScopeConfigs()
  const parsed = listOfMaps(raw.graphScopes)
    .map((row) => {
      const key = textValue(row.id)
      if (!key) return null
      const fallbackRow = fallback.find((item) => item.key === key) || defaultGraphScopeConfig(key)
      return {
        key,
        title: firstNonBlank(row.label, fallbackRow.title),
        detail: firstNonBlank(row.detail, row.displayRule, fallbackRow.detail),
        purpose: firstNonBlank(row.purpose, fallbackRow.purpose),
        anchorTypes: listValue(row.anchorTypes).map(textValue).filter(Boolean),
        includePredicates: listValue(row.includePredicates).map(textValue).filter(Boolean),
        inferredPredicates: listValue(row.inferredPredicates).map(textValue).filter(Boolean),
        defaultDepth: numberValue(row.defaultDepth) || fallbackRow.defaultDepth,
        maxNodes: numberValue(row.maxNodes) || fallbackRow.maxNodes,
        displayRule: firstNonBlank(row.displayRule, fallbackRow.displayRule),
      }
    })
    .filter((row): row is GraphScopeConfig => Boolean(row))
  if (!parsed.length) return fallback
  return parsed
}

function defaultGraphScopeConfigs(): GraphScopeConfig[] {
  return []
}

function defaultGraphScopeConfig(key: GraphScope): GraphScopeConfig {
  return {
    key,
    title: key || '未配置分段',
    detail: '配置化图谱分段',
    purpose: '按工作台配置裁剪实例关系子图。',
    anchorTypes: [],
    includePredicates: [],
    inferredPredicates: [],
    defaultDepth: 1,
    maxNodes: 12,
    displayRule: 'configured graph slice',
  }
}

function filterRelationsByPredicates(rows: OntologyInstanceRelation[], predicates: string[]): OntologyInstanceRelation[] {
  const allowed = new Set(predicates.map(textValue).filter(Boolean))
  if (!allowed.size) return []
  return rows.filter((row) => allowed.has(row.predicate))
}

function ruleOptionsFromRelations(relations: OntologyInstanceRelation[]) {
  const rules = new Map<string, string>()
  relations.forEach((relation) => {
    const ruleId = textValue(relation.ruleId)
    if (!ruleId) return
    rules.set(ruleId, firstNonBlank(relation.ruleLabel, ruleId))
  })
  return Array.from(rules.entries())
    .sort((a, b) => a[1].localeCompare(b[1]))
    .map(([value, label]) => ({ value, label }))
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

function firstNonBlank(...values: unknown[]): string {
  for (const value of values) {
    const text = textValue(value)
    if (text) return text
  }
  return ''
}

function textValue(value: unknown): string {
  return value === undefined || value === null ? '' : String(value).trim()
}
