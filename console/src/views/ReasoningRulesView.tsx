import {
  ApartmentOutlined,
  BranchesOutlined,
  CheckCircleOutlined,
  NodeIndexOutlined,
  PlayCircleOutlined,
  SyncOutlined,
} from '@ant-design/icons'
import { Alert, App as AntApp, Button, Empty, Segmented, Select, Space, Spin, Tag, Typography } from 'antd'
import type { ReactNode } from 'react'
import { useEffect, useMemo, useState } from 'react'
import { api } from '../api/client'
import type { JsonMap, OntologyInstanceGraph, OntologyInstanceRelation } from '../types'

interface ReasoningRulesViewProps {
  onNavigate: (key: string, context?: JsonMap) => void
  navigationContext?: JsonMap | null
}

interface RuleDesignRow {
  id: string
  label: string
  group: string
  groupLabel: string
  type: string
  status: string
  source: string
  inputFacts: string[]
  conditions: string[]
  outputFacts: string[]
  samples: string[]
  explanation: string
  auditPath: string
  outputPredicate: string
}

export function ReasoningRulesView({ onNavigate, navigationContext }: ReasoningRulesViewProps) {
  const { message } = AntApp.useApp()
  const [reasoningData, setReasoningData] = useState<JsonMap | null>(null)
  const [qualityData, setQualityData] = useState<JsonMap | null>(null)
  const [overviewData, setOverviewData] = useState<JsonMap | null>(null)
  const [instanceGraph, setInstanceGraph] = useState<OntologyInstanceGraph | null>(null)
  const [loading, setLoading] = useState(false)
  const [jobLoading, setJobLoading] = useState(false)
  const [error, setError] = useState('')
  const [selectedRuleId, setSelectedRuleId] = useState('')
  const [groupFilter, setGroupFilter] = useState<string>('all')
  const [factFilter, setFactFilter] = useState<'all' | 'explicit' | 'inferred'>('all')

  async function load() {
    setLoading(true)
    setError('')
    try {
      const [reasoningResponse, qualityResponse, instanceResponse, overviewResponse] = await Promise.all([
        api.workbenchReasoning(),
        api.ontologyQuality(),
        api.ontologyInstances(),
        api.workbenchOverview(),
      ])
      setReasoningData(reasoningResponse)
      setQualityData(qualityResponse)
      setInstanceGraph(instanceResponse)
      setOverviewData(overviewResponse)
    } catch (err) {
      const nextError = err instanceof Error ? err.message : '规则推理数据加载失败'
      setError(nextError)
      message.error(nextError)
    } finally {
      setLoading(false)
    }
  }

  async function runInferencePreview() {
    setJobLoading(true)
    setError('')
    try {
      await api.workbenchInferencePreview()
      await load()
      message.success('已完成推理预览')
    } catch (err) {
      const nextError = err instanceof Error ? err.message : '推理预览失败'
      setError(nextError)
      message.error(nextError)
    } finally {
      setJobLoading(false)
    }
  }

  useEffect(() => {
    void load()
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [])

  const rules = useMemo(() => buildRuleRows(reasoningData, qualityData, overviewData), [overviewData, reasoningData, qualityData])
  const selectedRule = useMemo(
    () => rules.find((rule) => rule.id === selectedRuleId) || rules[0] || null,
    [rules, selectedRuleId],
  )
  const filteredRules = useMemo(
    () => groupFilter === 'all' ? rules : rules.filter((rule) => rule.group === groupFilter),
    [groupFilter, rules],
  )
  const groupOptions = useMemo(() => ruleGroupOptions(rules), [rules])
  const relatedRelations = useMemo(
    () => relatedFactsForRule(selectedRule, instanceGraph?.relations || [], factFilter),
    [factFilter, instanceGraph?.relations, selectedRule],
  )
  const previewFacts = useMemo(
    () => listOfMaps(reasoningData?.previewFacts),
    [reasoningData],
  )

  useEffect(() => {
    const requestedRuleId = textValue(navigationContext?.ruleId)
    if (!requestedRuleId || !rules.some((rule) => rule.id === requestedRuleId)) return
    setSelectedRuleId(requestedRuleId)
  }, [navigationContext?.ruleId, rules])

  return (
    <div className="reasoning-design-workbench">
      {error ? <Alert type="error" showIcon message="规则推理加载失败" description={error} /> : null}

      <section className="reasoning-design-header">
        <div>
          <Typography.Text className="ontology-kicker">OCAP 规则推理</Typography.Text>
          <Typography.Title level={3}>从事实到结论的可解释规则层</Typography.Title>
          <p>只表达规则本身：输入事实、判断条件、输出结论和命中事实。</p>
        </div>
        <Space wrap>
          <Button
            icon={<NodeIndexOutlined />}
            onClick={() => onNavigate('graph', {
              ruleId: selectedRule?.id,
              selectedAnchorId: navigationContext?.selectedAnchorId,
              requestId: `rule-graph-${Date.now()}`,
            })}
          >
            定位图谱证据
          </Button>
          <Button type="primary" icon={jobLoading ? <SyncOutlined spin /> : <PlayCircleOutlined />} loading={jobLoading} onClick={runInferencePreview}>
            预览推理
          </Button>
        </Space>
      </section>

      <section className="reasoning-design-grid">
        <aside className="reasoning-rule-rail">
          <div className="reasoning-filter-head">
            <Typography.Text className="ontology-kicker">规则目录</Typography.Text>
            <Segmented value={groupFilter} options={groupOptions} onChange={(value) => setGroupFilter(String(value))} />
          </div>
          <div className="reasoning-rule-list">
            {filteredRules.map((rule) => (
              <button
                type="button"
                key={rule.id}
                className={`reasoning-rule-item ${selectedRule?.id === rule.id ? 'is-selected' : ''}`}
                onClick={() => setSelectedRuleId(rule.id)}
              >
                <span>{rule.groupLabel}</span>
                <strong>{rule.label}</strong>
                <small>{rule.type} / {rule.status || 'enabled'}</small>
              </button>
            ))}
            {!filteredRules.length ? <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="没有匹配规则" /> : null}
          </div>
        </aside>

        <main className="reasoning-rule-detail">
          {selectedRule ? (
            <>
              <div className="rule-detail-title">
                <div>
                  <Typography.Text className="ontology-kicker">{selectedRule.source}</Typography.Text>
                  <Typography.Title level={4}>{selectedRule.label}</Typography.Title>
                </div>
                <Space wrap>
                  <Tag color={selectedRule.status === 'enabled' || selectedRule.status === 'pass' ? 'success' : 'processing'}>
                    {selectedRule.status || 'enabled'}
                  </Tag>
                  <Tag>{selectedRule.type}</Tag>
                  <Tag>{selectedRule.groupLabel}</Tag>
                </Space>
              </div>

              <div className="if-then-board">
                <RuleColumn title="输入事实" icon={<BranchesOutlined />} items={selectedRule.inputFacts} emptyText="无输入事实" />
                <RuleColumn title="判断条件" icon={<CheckCircleOutlined />} items={selectedRule.conditions} emptyText="只要求输入事实同时存在" />
                <RuleColumn title="输出结论" icon={<ApartmentOutlined />} items={selectedRule.outputFacts} emptyText="无输出事实" accent />
              </div>

              <section className="reasoning-explanation-panel">
                <div>
                  <span>解释模板</span>
                  <strong>{selectedRule.explanation}</strong>
                </div>
                <div>
                  <span>审计路径</span>
                  <code>{selectedRule.auditPath || selectedRule.inputFacts.join(' -> ')}</code>
                </div>
              </section>

              <section className="reasoning-sample-panel">
                <div className="reasoning-section-title">
                  <div>
                    <Typography.Text className="ontology-kicker">验证用例</Typography.Text>
                    <strong>{selectedRule.samples.length ? `${selectedRule.samples.length} 个规则验证用例` : '未配置验证用例'}</strong>
                  </div>
                  <Button size="small" onClick={() => onNavigate('graph', { ruleId: selectedRule.id, requestId: `rule-${selectedRule.id}-${Date.now()}` })}>
                    在图谱中查看
                  </Button>
                </div>
                <div className="sample-case-list">
                  {selectedRule.samples.map((sample) => (
                    <div key={sample}>
                      <Tag color="blue">case</Tag>
                      <span>{sample}</span>
                    </div>
                  ))}
                  {!selectedRule.samples.length ? <span className="ontology-empty-note">当前规则没有配置验证用例。</span> : null}
                </div>
              </section>
            </>
          ) : (
            <Empty description="暂无规则" />
          )}
        </main>

        <aside className="reasoning-proof-rail">
          <div className="reasoning-section-title">
            <div>
              <Typography.Text className="ontology-kicker">事实验证</Typography.Text>
              <strong>显式事实和推理事实分开看</strong>
            </div>
            <Select
              size="small"
              value={factFilter}
              onChange={setFactFilter}
              options={[
                { label: '全部', value: 'all' },
                { label: '显式', value: 'explicit' },
                { label: '推理', value: 'inferred' },
              ]}
            />
          </div>
          <div className="reasoning-fact-list">
            {relatedRelations.slice(0, 8).map((relation) => (
              <FactRow relation={relation} key={relation.id} />
            ))}
            {!relatedRelations.length ? (
              <div className="reasoning-empty-facts">
                <strong>暂无命中事实</strong>
                <span>该规则当前没有命中实例关系，可先运行推理预览。</span>
              </div>
            ) : null}
          </div>

          <div className="reasoning-preview-card">
            <span>推理预览</span>
            <strong>{previewFacts.length} 条</strong>
            <small>{previewFacts[0] ? previewLabel(previewFacts[0]) : '点击预览推理可刷新当前结果'}</small>
          </div>
          <div className="reasoning-preview-card">
            <span>查询审计</span>
            <strong>{textValue(mapValue(reasoningData?.queryTimeAudit).method) || 'SPARQL property path'}</strong>
            <small>{textValue(mapValue(reasoningData?.queryTimeAudit).path) || selectedRule?.auditPath || '-'}</small>
          </div>
        </aside>
      </section>

      {loading ? <Spin className="page-spinner" /> : null}
    </div>
  )
}

function RuleColumn({
  title,
  icon,
  items,
  emptyText,
  accent = false,
}: {
  title: string
  icon: ReactNode
  items: string[]
  emptyText: string
  accent?: boolean
}) {
  return (
    <section className={accent ? 'is-accent' : ''}>
      <div>
        {icon}
        <strong>{title}</strong>
      </div>
      {items.length ? (
        items.map((item) => <code key={item}>{item}</code>)
      ) : (
        <span className="ontology-empty-note">{emptyText}</span>
      )}
    </section>
  )
}

function FactRow({ relation }: { relation: OntologyInstanceRelation }) {
  const inferred = relation.factType === 'inferred'
  return (
    <div className={`reasoning-fact-row ${inferred ? 'is-inferred' : ''}`}>
      <Tag color={inferred ? 'purple' : 'blue'}>{inferred ? '推理' : '显式'}</Tag>
      <strong>{relation.predicateLabel || relation.predicate}</strong>
      <small>{relation.sourceLabel || relation.source} {'->'} {relation.targetLabel || relation.target}</small>
    </div>
  )
}

function buildRuleRows(reasoningData: JsonMap | null, qualityData: JsonMap | null, overviewData: JsonMap | null): RuleDesignRow[] {
  const graphScopeLabels = new Map(
    listOfMaps(overviewData?.graphScopes).map((row) => [textValue(row.id), textValue(row.label || row.id)]),
  )
  const workbenchRows = listOfMaps(reasoningData?.reasoningRules).map((row) => {
    const outputPredicate = predicateFromConclusion(textValue(row.conclusion))
    const group = firstNonBlank(row.group, row.graphScopeId, row.scope, 'business-rule')
    return {
      id: textValue(row.id),
      label: textValue(row.label || row.id),
      group,
      groupLabel: firstNonBlank(row.groupLabel, graphScopeLabels.get(group), group, '业务规则'),
      type: textValue(row.type || 'business-rule'),
      status: textValue(row.status || 'enabled'),
      source: 'Workbench rule',
      inputFacts: listValue(row.premise).map(textValue),
      conditions: listValue(row.conditions).map(textValue),
      outputFacts: [textValue(row.conclusion)].filter(Boolean),
      samples: listValue(row.testCases).map(textValue),
      explanation: firstNonBlank(row.explanationTemplate, row.explanation, '当输入事实和判断条件同时满足时，系统推出规则定义的输出事实。'),
      auditPath: textValue(row.sparqlPath),
      outputPredicate,
    }
  })
  const propertyChainRows = propertyChainItems(qualityData).map((item) => ({
    id: `OWL-${item.outputPredicate}`,
    label: `${item.outputPredicate} property chain`,
    group: 'ontology',
    groupLabel: '本体公理',
    type: 'owl-property-chain',
    status: 'pass',
    source: 'Ontology quality report',
    inputFacts: item.chain.map((predicate, index) => `step ${index + 1}: ${predicate}`),
    conditions: ['链条中的对象属性均已声明', 'domain/range 可连接', 'propertyChain 至少包含两个属性'],
    outputFacts: [`${item.outputPredicate} <= ${item.chain.join(' -> ')}`],
    samples: [],
    explanation: '该规则来自本体公理层，表示对象属性链满足时可以推出目标对象属性。',
    auditPath: item.chain.join(' -> '),
    outputPredicate: item.outputPredicate,
  }))
  const seen = new Set<string>()
  return [...workbenchRows, ...propertyChainRows].filter((row) => {
    const key = `${row.id}:${row.type}`
    if (seen.has(key)) return false
    seen.add(key)
    return Boolean(row.id)
  })
}

function ruleGroupOptions(rules: RuleDesignRow[]) {
  const groups = new Map<string, string>()
  rules.forEach((rule) => groups.set(rule.group, rule.groupLabel || rule.group))
  return [
    { label: '全部规则', value: 'all' },
    ...Array.from(groups.entries()).map(([value, label]) => ({ value, label })),
  ]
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

function relatedFactsForRule(rule: RuleDesignRow | null, relations: OntologyInstanceRelation[], factFilter: string) {
  if (!rule) return []
  const predicates = new Set([
    rule.outputPredicate,
    ...rule.inputFacts.flatMap((fact) => fact.split(/\s+/)).filter((token) => /^[a-z][A-Za-z0-9]+$/.test(token)),
    ...rule.auditPath.split('->').map((part) => part.trim()),
  ].filter(Boolean))
  return relations.filter((relation) => {
    if (factFilter !== 'all' && relation.factType !== factFilter) return false
    return relation.ruleId === rule.id || predicates.has(relation.predicate)
  })
}

function predicateFromConclusion(value: string) {
  const parts = value.trim().split(/\s+/)
  return parts.length >= 3 ? parts[1] : value.trim()
}

function previewLabel(row: JsonMap) {
  return [
    textValue(row.sourceLabel || row.materialLabel || row.source || row.material),
    textValue(row.bridgeLabel || row.workOrderLabel || row.bridge || row.workOrder),
    textValue(row.targetLabel || row.productLabel || row.target || row.product),
  ].filter(Boolean).join(' / ')
}

function mapValue(value: unknown): JsonMap {
  return value && typeof value === 'object' && !Array.isArray(value) ? value as JsonMap : {}
}

function listOfMaps(value: unknown): JsonMap[] {
  return Array.isArray(value) ? value.filter((item): item is JsonMap => Boolean(item) && typeof item === 'object' && !Array.isArray(item)) : []
}

function listValue(value: unknown): unknown[] {
  return Array.isArray(value) ? value : value === null || value === undefined || value === '' ? [] : [value]
}

function textValue(value: unknown) {
  if (value === null || value === undefined) return ''
  return String(value).trim()
}

function firstNonBlank(...values: unknown[]) {
  for (const value of values) {
    const text = textValue(value)
    if (text) return text
  }
  return ''
}
