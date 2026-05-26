import { DeleteOutlined, EditOutlined, PlusOutlined, ReloadOutlined, SaveOutlined } from '@ant-design/icons'
import { Button, Card, Drawer, Form, Input, Popconfirm, Select, Space, Table, Tag, Typography, message } from 'antd'
import { useEffect, useMemo, useState } from 'react'
import { api } from '../api/client'
import type { JsonMap, RuleBlueprint, RuleFinding, Workspace } from '../types'
import { workspaceIsEditable } from '../utils/model'

interface RuleRiskViewProps {
  workspace: Workspace | null
  onRefreshWorkspaces: () => Promise<unknown>
}

interface RuleFormValues {
  code?: string
  name?: string
  targetType?: string
  severity?: string
  status?: string
  condition?: string
  conditionModel?: string
  evidenceFields?: string
  recommendation?: string
}

export function RuleRiskView({ workspace, onRefreshWorkspaces }: RuleRiskViewProps) {
  const [ruleDrawerOpen, setRuleDrawerOpen] = useState(false)
  const [editingRule, setEditingRule] = useState<RuleBlueprint | null>(null)
  const [findings, setFindings] = useState<RuleFinding[]>([])
  const [findingsLoading, setFindingsLoading] = useState(false)
  const [saving, setSaving] = useState(false)
  const [ruleForm] = Form.useForm<RuleFormValues>()
  const rules = workspace?.ruleBlueprints || []
  const editable = workspaceIsEditable(workspace)
  const objectOptions = useMemo(
    () => (workspace?.modelObjects || []).map((object) => ({ value: object.id, label: object.displayName ? `${object.id} · ${object.displayName}` : object.id })),
    [workspace],
  )

  useEffect(() => {
    void loadFindings()
  }, [workspace?.id])

  async function loadFindings() {
    setFindingsLoading(true)
    try {
      setFindings(await api.ruleFindings({ limit: 100 }))
    } catch (error) {
      message.error(error instanceof Error ? error.message : '加载风险点失败')
    } finally {
      setFindingsLoading(false)
    }
  }

  function openRuleDrawer(rule?: RuleBlueprint) {
    setEditingRule(rule || null)
    ruleForm.setFieldsValue({
      code: rule?.code || '',
      name: rule?.name || '',
      targetType: rule?.targetType || '',
      severity: rule?.severity || 'warning',
      status: rule?.status || 'Draft',
      condition: rule?.condition || '',
      conditionModel: stringifyJson(rule?.conditionModel || { all: [] }),
      evidenceFields: (rule?.evidenceFields || []).join('\n'),
      recommendation: rule?.recommendation || '',
    })
    setRuleDrawerOpen(true)
  }

  async function saveRule(values: RuleFormValues) {
    if (!workspace) return
    let conditionModel: JsonMap
    try {
      conditionModel = parseJsonObject(values.conditionModel || '{}')
    } catch (error) {
      message.error(error instanceof Error ? error.message : 'conditionModel 不是合法 JSON')
      return
    }
    setSaving(true)
    try {
      await api.saveRule(workspace.id, {
        code: editingRule?.code || values.code,
        name: values.name,
        targetType: values.targetType,
        severity: values.severity,
        status: values.status,
        condition: values.condition,
        conditionModel,
        evidenceFields: splitFieldList(values.evidenceFields),
        recommendation: values.recommendation,
      })
      message.success('规则已保存。发布业务域后会执行规则并生成风险点。')
      setRuleDrawerOpen(false)
      await onRefreshWorkspaces()
    } catch (error) {
      message.error(error instanceof Error ? error.message : '保存规则失败')
    } finally {
      setSaving(false)
    }
  }

  async function deleteRule(ruleCode: string) {
    if (!workspace) return
    setSaving(true)
    try {
      await api.deleteRule(workspace.id, ruleCode)
      message.success('规则已删除')
      await onRefreshWorkspaces()
    } catch (error) {
      message.error(error instanceof Error ? error.message : '删除规则失败')
    } finally {
      setSaving(false)
    }
  }

  async function updateFindingStatus(finding: RuleFinding, status: 'open' | 'in_progress' | 'closed') {
    setFindingsLoading(true)
    try {
      await api.updateRuleFinding(finding.findingId, {
        status,
        owner: status === 'open' ? '' : 'local-admin',
        closeReason: status === 'closed' ? '人工审核关闭' : '',
      })
      message.success('风险处置状态已更新')
      await loadFindings()
    } catch (error) {
      message.error(error instanceof Error ? error.message : '更新风险状态失败')
    } finally {
      setFindingsLoading(false)
    }
  }

  return (
    <div className="view-stack">
      <Card title="规则执行闭环" className="surface-card">
        <div className="context-link-panel">
          <div>
            <strong>当前整合方式</strong>
            <Typography.Paragraph className="compact-copy">
              先按当前平台设置走轻量闭环：配置业务规则，发布业务域时执行规则，命中结果写成 <code>RuleFinding</code>，
              风险治理表读取这些风险点并支持人工审核状态流转。
            </Typography.Paragraph>
          </div>
          <Space wrap>
            <Tag color={workspace?.lastPublishRunId ? 'success' : 'default'}>{workspace?.lastPublishRunId || '未发布'}</Tag>
            <Tag color={rules.length ? 'processing' : 'default'}>{rules.length} 条规则</Tag>
            <Tag color={findings.length ? 'warning' : 'success'}>{findings.length} 条风险点</Tag>
          </Space>
        </div>
      </Card>

      <Card
        title="业务规则"
        className="surface-card"
        extra={
          <Space>
            <Button icon={<ReloadOutlined />} onClick={() => void onRefreshWorkspaces()}>
              刷新规则
            </Button>
            <Button type="primary" icon={<PlusOutlined />} disabled={!editable} onClick={() => openRuleDrawer()}>
              新增规则
            </Button>
          </Space>
        }
      >
        <Table
          rowKey="code"
          dataSource={rules}
          pagination={{ pageSize: 10 }}
          columns={[
            { title: '规则码', dataIndex: 'code', width: 130 },
            { title: '名称', dataIndex: 'name', ellipsis: true },
            { title: '目标对象', dataIndex: 'targetType', width: 150 },
            {
              title: '严重等级',
              dataIndex: 'severity',
              width: 120,
              render: (severity) => <Tag color={severityColor(String(severity || ''))}>{String(severity || '-')}</Tag>,
            },
            {
              title: '状态',
              dataIndex: 'status',
              width: 110,
              render: (status) => <Tag color={String(status || '').toLowerCase() === 'published' ? 'success' : 'gold'}>{String(status || 'Draft')}</Tag>,
            },
            { title: '条件', dataIndex: 'condition', ellipsis: true },
            { title: '建议', dataIndex: 'recommendation', ellipsis: true },
            {
              title: '操作',
              width: 160,
              render: (_, row) => (
                <Space>
                  <Button size="small" icon={<EditOutlined />} onClick={() => openRuleDrawer(row)}>
                    编辑
                  </Button>
                  <Popconfirm title="删除规则" onConfirm={() => deleteRule(row.code)}>
                    <Button size="small" danger icon={<DeleteOutlined />} disabled={!editable || saving} />
                  </Popconfirm>
                </Space>
              ),
            },
          ]}
        />
      </Card>

      <Card
        title="风险治理"
        className="surface-card"
        extra={
          <Button icon={<ReloadOutlined />} onClick={loadFindings} loading={findingsLoading}>
            刷新风险点
          </Button>
        }
      >
        <Table
          rowKey="findingId"
          dataSource={findings}
          loading={findingsLoading}
          pagination={{ pageSize: 10 }}
          expandable={{
            expandedRowRender: (row) => (
              <div className="view-stack compact">
                <Typography.Text strong>证据</Typography.Text>
                <pre className="code-block">{formatEvidence(row.evidence)}</pre>
                {row.closeReason && (
                  <Typography.Paragraph className="compact-copy">关闭原因：{row.closeReason}</Typography.Paragraph>
                )}
              </div>
            ),
          }}
          columns={[
            { title: '风险点', dataIndex: 'findingId', ellipsis: true },
            { title: '规则', width: 190, render: (_, row) => [row.ruleCode, row.ruleName].filter(Boolean).join(' · ') || '-' },
            {
              title: '等级',
              dataIndex: 'severity',
              width: 110,
              render: (severity) => <Tag color={severityColor(String(severity || ''))}>{String(severity || '-')}</Tag>,
            },
            { title: '影响对象', dataIndex: 'targetKey', width: 190, ellipsis: true },
            {
              title: '审核状态',
              dataIndex: 'status',
              width: 120,
              render: (status) => <Tag color={statusColor(String(status || 'open'))}>{statusLabel(String(status || 'open'))}</Tag>,
            },
            { title: '建议', dataIndex: 'recommendation', ellipsis: true },
            {
              title: '人工审核',
              width: 230,
              render: (_, row) => (
                <Space>
                  <Button size="small" onClick={() => updateFindingStatus(row, 'in_progress')} disabled={row.status === 'in_progress'}>
                    处理中
                  </Button>
                  <Button size="small" type="primary" onClick={() => updateFindingStatus(row, 'closed')} disabled={row.status === 'closed'}>
                    关闭
                  </Button>
                  <Button size="small" onClick={() => updateFindingStatus(row, 'open')} disabled={row.status === 'open'}>
                    重开
                  </Button>
                </Space>
              ),
            },
          ]}
        />
      </Card>

      <Drawer
        size="large"
        title={editingRule ? `编辑规则 ${editingRule.code}` : '新增规则'}
        open={ruleDrawerOpen}
        onClose={() => setRuleDrawerOpen(false)}
      >
        <Form form={ruleForm} layout="vertical" onFinish={saveRule} disabled={!editable || saving}>
          <Form.Item name="code" label="规则码">
            <Input placeholder="R_PAY_BLOCKED" disabled={Boolean(editingRule?.code)} />
          </Form.Item>
          <Form.Item name="name" label="规则名称" rules={[{ required: true }]}>
            <Input placeholder="未回款付款节点识别" />
          </Form.Item>
          <Form.Item name="targetType" label="目标对象" rules={[{ required: true }]}>
            <Select showSearch options={objectOptions} placeholder="PaymentMilestone" />
          </Form.Item>
          <Form.Item name="severity" label="严重等级">
            <Select
              options={[
                { value: 'blocking', label: 'blocking' },
                { value: 'high', label: 'high' },
                { value: 'warning', label: 'warning' },
                { value: 'medium', label: 'medium' },
                { value: 'low', label: 'low' },
              ]}
            />
          </Form.Item>
          <Form.Item name="status" label="规则状态">
            <Select
              options={[
                { value: 'Draft', label: 'Draft' },
                { value: 'Published', label: 'Published' },
                { value: 'Disabled', label: 'Disabled' },
              ]}
            />
          </Form.Item>
          <Form.Item name="condition" label="条件说明">
            <Input.TextArea rows={3} placeholder="例如：付款状态不是 collected，且存在差异说明。" />
          </Form.Item>
          <Form.Item
            name="conditionModel"
            label="结构化条件 conditionModel"
            extra='示例：{"all":[{"field":"paymentStatus","op":"not_equals","value":"collected"}]}'
            rules={[
              {
                validator: async (_, value: string) => {
                  parseJsonObject(value || '{}')
                },
              },
            ]}
          >
            <Input.TextArea rows={9} />
          </Form.Item>
          <Form.Item name="evidenceFields" label="证据字段" extra="每行一个字段，例如 paymentStatus、plannedAmount、mismatchNote">
            <Input.TextArea rows={4} />
          </Form.Item>
          <Form.Item name="recommendation" label="处理建议">
            <Input.TextArea rows={3} placeholder="请业务负责人核对付款触发条件、发票状态和回款凭证。" />
          </Form.Item>
          <Button type="primary" htmlType="submit" icon={<SaveOutlined />} loading={saving}>
            保存规则
          </Button>
        </Form>
      </Drawer>
    </div>
  )
}

function parseJsonObject(text: string): JsonMap {
  const parsed = JSON.parse(text || '{}') as unknown
  if (!parsed || Array.isArray(parsed) || typeof parsed !== 'object') {
    throw new Error('conditionModel 必须是 JSON 对象')
  }
  return parsed as JsonMap
}

function stringifyJson(value: unknown) {
  return JSON.stringify(value || {}, null, 2)
}

function splitFieldList(value?: string) {
  return String(value || '')
    .split(/[\n,]/)
    .map((item) => item.trim())
    .filter(Boolean)
}

function severityColor(severity: string) {
  if (['blocking', 'critical', 'high'].includes(severity.toLowerCase())) return 'red'
  if (['warning', 'medium'].includes(severity.toLowerCase())) return 'gold'
  return 'blue'
}

function statusColor(status: string) {
  if (status === 'closed') return 'success'
  if (status === 'in_progress') return 'processing'
  return 'warning'
}

function statusLabel(status: string) {
  if (status === 'closed') return '已关闭'
  if (status === 'in_progress') return '处理中'
  return '待审核'
}

function formatEvidence(value?: string) {
  if (!value) return '-'
  try {
    return JSON.stringify(JSON.parse(value), null, 2)
  } catch {
    return value
  }
}
