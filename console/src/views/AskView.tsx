import { BranchesOutlined, ClockCircleOutlined, SendOutlined } from '@ant-design/icons'
import { Alert, Button, Card, Input, Space, Spin, Switch, Table, Tag, Timeline, Typography, message } from 'antd'
import { useEffect, useMemo, useState } from 'react'
import { api } from '../api/client'
import type { AskResponse, ExampleQuestion, JsonMap, Workspace } from '../types'

interface AskViewProps {
  workspace?: Workspace | null
  navigationContext?: JsonMap | null
  question: string
  answer: AskResponse | null
  error: string
  loading: boolean
  startedAt: number | null
  thinkingEnabled: boolean
  onQuestionChange: (question: string) => void
  onThinkingChange: (enabled: boolean) => void
  onAsk: (question: string, context: JsonMap, thinking: boolean) => Promise<void>
}

export function AskView({
  workspace,
  navigationContext,
  question,
  answer,
  error,
  loading,
  startedAt,
  thinkingEnabled,
  onQuestionChange,
  onThinkingChange,
  onAsk,
}: AskViewProps) {
  const [exampleQuestions, setExampleQuestions] = useState<ExampleQuestion[]>([])
  const [elapsedMs, setElapsedMs] = useState(0)
  const [visibleAnswer, setVisibleAnswer] = useState('')
  const queryContext = buildAskContext(workspace, navigationContext)
  const contextBound = Object.keys(queryContext).length > 0

  useEffect(() => {
    let cancelled = false
    api.exampleQuestions()
      .then((result) => {
        if (!cancelled) setExampleQuestions(result.questions || [])
      })
      .catch(() => {
        if (!cancelled) setExampleQuestions([])
      })
    return () => {
      cancelled = true
    }
  }, [])

  useEffect(() => {
    if (!loading || !startedAt) {
      return
    }
    setElapsedMs(Math.max(0, Date.now() - startedAt))
    const timer = window.setInterval(() => {
      setElapsedMs(Math.max(0, Date.now() - startedAt))
    }, 1000)
    return () => window.clearInterval(timer)
  }, [loading, startedAt])

  useEffect(() => {
    if (!answer?.answer) {
      setVisibleAnswer('')
      return
    }
    setVisibleAnswer('')
    let offset = 0
    const text = answer.answer
    const timer = window.setInterval(() => {
      offset = Math.min(text.length, offset + 18)
      setVisibleAnswer(text.slice(0, offset))
      if (offset >= text.length) {
        window.clearInterval(timer)
      }
    }, 28)
    return () => window.clearInterval(timer)
  }, [answer?.answer])

  async function ask(nextQuestion = question) {
    const text = nextQuestion.trim()
    if (!text) return
    try {
      await onAsk(text, queryContext, thinkingEnabled)
    } catch (error) {
      message.error(error instanceof Error ? error.message : '综合查询失败')
    }
  }

  async function runExampleQuestion(item: ExampleQuestion) {
    onQuestionChange(item.question)
    await ask(item.question)
  }

  const columns = (answer?.result?.variables || []).map((variable) => ({
    title: variable,
    dataIndex: variable,
    ellipsis: true,
  }))
  const processItems = useMemo(
    () => buildProcessItems(answer, loading, elapsedMs),
    [answer, loading, elapsedMs],
  )
  const timingRows = answer?.timingsMs ? Object.entries(answer.timingsMs) : []
  const foundryEvidence = answer?.foundryEvidence || null
  const foundryRows = foundryEvidenceRows(foundryEvidence)

  return (
    <div className="view-stack">
      <div className="semantic-query-layout">
        <Card title="综合查询" className="surface-card semantic-query-card" extra={<Tag color={contextBound ? 'success' : 'processing'}>{contextBound ? '上下文查询' : '全域查询'}</Tag>}>
          <div className="ask-context-strip">
            <div>
              <span className="eyebrow">当前查询上下文</span>
              <strong>{contextLabel(queryContext)}</strong>
            </div>
            <Space wrap>
              <Tag icon={<BranchesOutlined />} color={contextBound ? 'success' : 'default'}>
                {contextBound ? '已绑定业务上下文' : '全图查询'}
              </Tag>
              {textValue(queryContext.primaryContractNo) && <Tag>{textValue(queryContext.primaryContractNo)}</Tag>}
              {textValue(queryContext.workspaceName) && <Tag color="blue">{textValue(queryContext.workspaceName)}</Tag>}
            </Space>
          </div>
          <Input.TextArea
            className="semantic-query-input"
            rows={5}
            value={question}
            placeholder="输入综合查询问题，例如：这个项目当前有哪些合同履约、付款回款、验收交付或售后 SLA 风险？"
            onChange={(event) => onQuestionChange(event.target.value)}
          />
          <div className="semantic-query-actions">
            <Space className="thinking-toggle" wrap>
              <span>Thinking</span>
              <Switch checked={thinkingEnabled} onChange={onThinkingChange} disabled={loading} checkedChildren="开" unCheckedChildren="关" />
              <Tag color={thinkingEnabled ? 'purple' : 'default'}>{thinkingEnabled ? '深度推理' : '快速生成'}</Tag>
            </Space>
            <Button type="primary" icon={<SendOutlined />} onClick={() => ask()} loading={loading} disabled={!question.trim()}>
              查询
            </Button>
          </div>
        </Card>

        <Card title="示例问题" className="surface-card example-query-card" extra={<Tag>{exampleQuestions.length}</Tag>}>
          <div className="example-query-list">
            {exampleQuestions.map((item) => (
              <button
                key={item.code}
                type="button"
                className={answer?.matchedQuestionCode === item.code ? 'example-query-item selected-list-item' : 'example-query-item'}
                onClick={() => runExampleQuestion(item)}
                disabled={loading}
              >
                <span>{item.domain || '综合查询'}</span>
                <strong>{item.title}</strong>
                <small>{item.question}</small>
              </button>
            ))}
          </div>
        </Card>
      </div>

      <Card
        title="综合回答"
        className="surface-card"
        extra={
          loading ? <Tag color="processing">后台查询中</Tag>
            : error ? <Tag color="error">查询失败</Tag>
              : answer ? <Tag color="blue">{queryModeLabel(answer)}</Tag>
                : undefined
        }
      >
        {loading ? (
          <div className="empty-panel">
            <Spin size="small" /> 综合查询正在后台运行，切换页面不会终止本次查询。已运行 {formatLiveDuration(elapsedMs)}。
          </div>
        ) : error ? (
          <Alert type="error" showIcon message="查询失败" description={error} />
        ) : answer?.answerTimedOut ? (
          <Alert
            type="warning"
            showIcon
            message="综合回答生成超时"
            description="查询结果、SPARQL 和证据已返回；本次未使用结构化摘要兜底。"
          />
        ) : answer?.answer ? (
          <div className="answer-summary">
            <span>结论摘要</span>
            <Typography.Paragraph className="answer-paragraph">{visibleAnswer}</Typography.Paragraph>
          </div>
        ) : answer ? (
          <div className="empty-panel">本次没有生成综合回答，请查看下方查询结果明细。</div>
        ) : (
          <div className="empty-panel">查询完成后展示综合回答。</div>
        )}
      </Card>

      <Card title="查询过程" className="surface-card">
        {loading || answer ? (
          <div className="view-stack tight">
            <Timeline items={processItems} />
            {timingRows.length > 0 && (
              <div className="query-timing-grid">
                {timingRows.map(([key, value]) => (
                  <div key={key} className={key === 'total' ? 'query-timing-card total' : 'query-timing-card'}>
                    <span>{timingLabel(key)}</span>
                    <strong>{formatDuration(value)}</strong>
                  </div>
                ))}
              </div>
            )}
          </div>
        ) : (
          <div className="empty-panel">查询完成后展示业务化查询过程。</div>
        )}
      </Card>

      <Card
        title="提取数据层证据"
        className="surface-card"
        extra={
          foundryEvidence ? (
            <Space wrap>
              <Tag color={textValue(foundryEvidence.status) === 'ok' ? 'success' : 'default'}>{textValue(foundryEvidence.status) || 'skipped'}</Tag>
              {textValue(foundryEvidence.publishRun) && <Tag>{textValue(foundryEvidence.publishRun)}</Tag>}
            </Space>
          ) : undefined
        }
      >
        {foundryEvidence ? (
          <div className="view-stack tight">
            <Space wrap>
              <Tag color="blue">对象 {textValue(foundryEvidence.objectCount) || 0}</Tag>
              <Tag color="geekblue">原始快照 {textValue(foundryEvidence.rawSnapshotCount) || 0}</Tag>
              <Tag color="gold">规则证据 {textValue(foundryEvidence.ruleFindingCount) || 0}</Tag>
            </Space>
            <Table
              size="small"
              rowKey={(row) => textValue(row.objectKey || row.findingKey || row.index)}
              dataSource={foundryRows}
              pagination={{ pageSize: 6 }}
              columns={[
                { title: '对象', dataIndex: 'objectKey', ellipsis: true },
                { title: '类型', dataIndex: 'objectType', width: 150 },
                { title: '来源表', dataIndex: 'sourceTable', width: 180 },
                { title: '源主键', dataIndex: 'sourcePk', width: 140, ellipsis: true },
                { title: '说明', dataIndex: 'summary', ellipsis: true },
              ]}
            />
          </div>
        ) : (
          <div className="empty-panel">查询完成后展示关系图谱命中对象对应的提取数据层事实和来源快照。</div>
        )}
      </Card>

      <Card title={`查询结果明细 ${answer?.result ? `· ${answer.result.rowCount} 行` : ''}`} className="surface-card">
        <Table
          size="small"
          rowKey={(_, index) => String(index)}
          dataSource={answer?.result?.rows || []}
          columns={columns}
          pagination={{ pageSize: 12 }}
          scroll={{ x: true }}
        />
      </Card>
    </div>
  )
}

function foundryEvidenceRows(evidence?: JsonMap | null): JsonMap[] {
  if (!evidence) return []
  const objects = Array.isArray(evidence.objects) ? evidence.objects : []
  const findings = Array.isArray(evidence.ruleFindings) ? evidence.ruleFindings : []
  const objectRows = objects.map((item, index) => {
    const row = asMap(item)
    const source = asMap(row.source)
    const properties = asMap(row.properties)
    const quality = asMap(row.quality)
    return {
      index: `object-${index}`,
      objectKey: textValue(row.objectKey),
      objectType: textValue(row.objectType),
      sourceTable: textValue(source.table),
      sourcePk: textValue(source.pk),
      summary: objectSummary(properties, quality),
    }
  })
  const findingRows = findings.map((item, index) => {
    const row = asMap(item)
    return {
      index: `finding-${index}`,
      objectKey: textValue(row.targetObject || row.findingKey),
      objectType: 'RuleFinding',
      sourceTable: textValue(row.ruleCode),
      sourcePk: textValue(row.status),
      summary: [row.ruleName, row.severity, row.recommendation].map(textValue).filter(Boolean).join(' / '),
    }
  })
  return [...objectRows, ...findingRows]
}

function asMap(value: unknown): JsonMap {
  return value && typeof value === 'object' && !Array.isArray(value) ? value as JsonMap : {}
}

function objectSummary(properties: JsonMap, quality: JsonMap): string {
  const preferred = [
    'contractNo',
    'paymentId',
    'moduleCode',
    'moduleName',
    'acceptanceName',
    'title',
    'paymentStatus',
    'ticketStatus',
    'remainingIssueCount',
  ]
  const parts = preferred
    .map((key) => textValue(properties[key]))
    .filter(Boolean)
    .slice(0, 4)
  const valid = quality.businessRuleValid === false ? '业务规则未通过' : ''
  return [...parts, valid].filter(Boolean).join(' / ') || '-'
}

function buildAskContext(workspace?: Workspace | null, context?: JsonMap | null): JsonMap {
  const result: JsonMap = {}
  if (workspace?.id) result.workspaceId = workspace.id
  if (workspace?.displayName) result.workspaceName = workspace.displayName
  if (!context) return result
  for (const key of ['scope', 'customerId', 'customerName', 'projectId', 'projectName', 'bundleId', 'bundleName', 'primaryContractNo']) {
    const value = textValue(context[key])
    if (value) result[key] = value
  }
  return result
}

function contextLabel(context: JsonMap): string {
  return [context.customerName, context.projectName, context.bundleName].map(textValue).filter(Boolean).join(' / ')
    || textValue(context.workspaceName)
    || '未限定业务上下文'
}

function textValue(value: unknown): string {
  if (typeof value === 'string') return value.trim()
  if (value === null || value === undefined) return ''
  return String(value).trim()
}

function queryModeLabel(answer: AskResponse) {
  if (answer.thinkingFallback) {
    return answer.queryMode?.includes('repaired') ? '深度超时 · 快速修复' : '深度超时 · 快速生成'
  }
  const mode = answer.thinkingEnabled ? 'Thinking' : '快速'
  if (answer.queryMode === 'llm_repaired') {
    return `${mode}生成查询 · 已自动修复`
  }
  return `${mode}生成查询`
}

function buildProcessItems(answer: AskResponse | null, loading: boolean, elapsedMs: number) {
  if (answer) {
    const timings = answer.timingsMs || {}
    const steps = answer.reasoningSteps || []
    return steps.map((step, index) => {
      const timingKey = processTimingKey(step, index, steps.length)
      return ({
      dot: <ClockCircleOutlined />,
      color: 'green',
      children: (
        <div className="query-process-row">
          <span>{step}</span>
          {timingKey && timings[timingKey] !== undefined && (
            <Tag>{formatDuration(timings[timingKey])}</Tag>
          )}
        </div>
      ),
    })})
  }
  const activeIndex = runningStageIndex(elapsedMs)
  return runningStages.map((stage, index) => ({
    dot: index === activeIndex ? <Spin size="small" /> : <ClockCircleOutlined />,
    color: index < activeIndex ? 'green' : index === activeIndex ? 'blue' : 'gray',
    children: (
      <div className="query-process-row">
        <span>{stage}</span>
        {index === activeIndex ? <Tag color="processing">进行中</Tag> : index < activeIndex ? <Tag color="success">已完成</Tag> : <Tag>等待</Tag>}
      </div>
    ),
  }))
}

const runningStages = [
  '识别问题和当前业务上下文。',
  '生成业务查询口径。',
  '在关系图谱中检索对象和关系。',
  '回查提取数据层对象和来源证据。',
  '统计全量命中范围。',
  '生成综合回答。',
]

function runningStageIndex(elapsedMs: number) {
  if (elapsedMs < 2500) return 0
  if (elapsedMs < 20000) return 1
  if (elapsedMs < 24000) return 2
  if (elapsedMs < 28000) return 3
  if (elapsedMs < 32000) return 4
  return 5
}

function processTimingKey(step: string, index: number, totalSteps: number) {
  if (step.includes('查询口径') || step.includes('SPARQL')) return 'generateSparql'
  if (step.includes('已发布') || step.includes('检索相关对象') || step.includes('关系图谱')) return 'rdfQuery'
  if (step.includes('提取数据层')) return 'foundryLookup'
  if (step.includes('统计')) return 'countQuery'
  if (step.includes('综合回答')) return 'summarize'
  if (index === totalSteps - 1) return 'summarize'
  return ''
}

function timingLabel(key: string) {
  const labels: Record<string, string> = {
    cacheLookup: '缓存命中',
    generateSparql: '生成查询',
    rdfQuery: '检索数据',
    countQuery: '统计总数',
    foundryLookup: '提取数据层回查',
    summarize: '生成回答',
    total: '总耗时',
  }
  return labels[key] || key
}

function formatDuration(ms?: number) {
  const value = Math.max(0, Number(ms || 0))
  if (value < 1000) return `${value} ms`
  return `${(value / 1000).toFixed(value < 10000 ? 1 : 0)} s`
}

function formatLiveDuration(ms?: number) {
  const seconds = Math.max(0, Math.floor(Number(ms || 0) / 1000))
  if (seconds < 60) return `${seconds} 秒`
  const minutes = Math.floor(seconds / 60)
  const rest = seconds % 60
  return `${minutes} 分 ${rest} 秒`
}
