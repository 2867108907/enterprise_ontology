import { DeleteOutlined, EditOutlined, PlusOutlined, SaveOutlined } from '@ant-design/icons'
import { Button, Card, Drawer, Form, Input, Popconfirm, Select, Space, Table, Tag, Typography, message } from 'antd'
import { useMemo, useState } from 'react'
import { api } from '../api/client'
import type { JsonMap, Workspace, WorkspaceObject } from '../types'
import { cloneObjectForSave, parseProperty, parseRelation, pascalName, workspaceIsEditable } from '../utils/model'

interface ObjectModelViewProps {
  workspace: Workspace | null
  onRefreshWorkspaces: () => Promise<unknown>
  onNavigate: (key: string, context?: JsonMap) => void
  navigationContext?: JsonMap | null
}

interface OntologyPropertyRow {
  rowId: string
  property: string
  rdfProperty: string
  column: string
  type: string
  enumName: string
}

interface OntologyRelationRow {
  rowId: string
  name: string
  rdfProperty: string
  sourceColumn: string
  targetObject: string
}

export function ObjectModelView({ workspace, onRefreshWorkspaces, onNavigate, navigationContext }: ObjectModelViewProps) {
  const [drawerOpen, setDrawerOpen] = useState(false)
  const [editing, setEditing] = useState<WorkspaceObject | null>(null)
  const [saving, setSaving] = useState(false)
  const [propertyRows, setPropertyRows] = useState<OntologyPropertyRow[]>([])
  const [relationRows, setRelationRows] = useState<OntologyRelationRow[]>([])
  const [form] = Form.useForm()
  const editable = workspaceIsEditable(workspace)
  const objects = workspace?.modelObjects || []
  const objectById = useMemo(() => new Map(objects.map((object) => [object.id, object])), [objects])
  const contextObjects = useMemo(() => canonicalBusinessObjectBlueprints(), [])
  const missingContextObjects = useMemo(
    () => contextObjects.filter((object) => !objectById.has(object.id)),
    [contextObjects, objectById],
  )
  const contextLabel = navigationContextLabel(navigationContext)
  const watchedId = Form.useWatch('id', form) || editing?.id || ''
  const watchedDisplayName = Form.useWatch('displayName', form) || editing?.displayName || ''
  const watchedPrimaryKey = Form.useWatch('primaryKey', form) || editing?.primaryKey || ''
  const targetOptions = useMemo(() => objects.map((object) => ({ value: object.id, label: object.displayName ? `${object.id} · ${object.displayName}` : object.id })), [objects])
  const ontologyPreview = useMemo(
    () =>
      buildOntologyPreview({
        id: String(watchedId || ''),
        displayName: String(watchedDisplayName || ''),
        primaryKey: String(watchedPrimaryKey || ''),
        properties: serializePropertyRows(propertyRows).join('\n'),
        relations: serializeRelationRows(relationRows).join('\n'),
      }),
    [propertyRows, relationRows, watchedDisplayName, watchedId, watchedPrimaryKey],
  )

  const rows = useMemo(
    () =>
      objects.map((object) => ({
        ...object,
        key: object.id,
        relationSpecs: (object.relations || []).map((relation) => parseRelation(relation, object.id)),
      })),
    [objects],
  )

  function openDrawer(object?: WorkspaceObject) {
    const target = object || { id: '', displayName: '', source: '', primaryKey: '', properties: [], relations: [] }
    setEditing(target)
    form.setFieldsValue({
      id: target.id,
      displayName: target.displayName || target.id,
      source: target.source || '',
      primaryKey: target.primaryKey || '',
    })
    setPropertyRows(parsePropertyRows(target.properties || []))
    setRelationRows(parseRelationRows(target.relations || [], target.id))
    setDrawerOpen(true)
  }

  async function saveObject(values: {
    id: string
    displayName?: string
    source?: string
    primaryKey?: string
  }) {
    if (!workspace) return
    const propertyError = validatePropertyRows(propertyRows)
    if (propertyError) {
      message.error(propertyError)
      return
    }
    const relationError = validateRelationRows(relationRows)
    if (relationError) {
      message.error(relationError)
      return
    }
    setSaving(true)
    try {
      const object: WorkspaceObject = cloneObjectForSave(editing || { id: values.id }, {
        id: values.id.trim(),
        displayName: values.displayName?.trim() || values.id.trim(),
        source: values.source?.trim() || '',
        primaryKey: values.primaryKey?.trim() || '',
        properties: serializePropertyRows(propertyRows),
        relations: serializeRelationRows(relationRows),
      })
      await api.saveObject(workspace.id, object)
      message.success(`已保存对象 ${object.id}`)
      setDrawerOpen(false)
      await onRefreshWorkspaces()
    } catch (error) {
      message.error(error instanceof Error ? error.message : '保存对象失败')
    } finally {
      setSaving(false)
    }
  }

  function addPropertyRow() {
    setPropertyRows((current) => [
      ...current,
      {
        rowId: newRowId('property'),
        property: '',
        rdfProperty: '',
        column: '',
        type: 'string',
        enumName: '',
      },
    ])
  }

  function updatePropertyRow(rowId: string, patch: Partial<OntologyPropertyRow>) {
    setPropertyRows((current) => current.map((row) => (row.rowId === rowId ? { ...row, ...patch } : row)))
  }

  function deletePropertyRow(rowId: string) {
    setPropertyRows((current) => current.filter((row) => row.rowId !== rowId))
  }

  function autoCompletePropertyRdf() {
    setPropertyRows((current) =>
      current.map((row) => ({
        ...row,
        rdfProperty: row.rdfProperty.trim() || (row.property.trim() ? `has${pascalName(row.property)}` : ''),
      })),
    )
  }

  function addRelationRow() {
    setRelationRows((current) => [
      ...current,
      {
        rowId: newRowId('relation'),
        name: '',
        rdfProperty: '',
        sourceColumn: '',
        targetObject: '',
      },
    ])
  }

  function updateRelationRow(rowId: string, patch: Partial<OntologyRelationRow>) {
    setRelationRows((current) => current.map((row) => (row.rowId === rowId ? { ...row, ...patch } : row)))
  }

  function deleteRelationRow(rowId: string) {
    setRelationRows((current) => current.filter((row) => row.rowId !== rowId))
  }

  function autoCompleteRelationRdf() {
    setRelationRows((current) =>
      current.map((row) => ({
        ...row,
        rdfProperty: row.rdfProperty.trim() || (row.name.trim() ? `has${pascalName(row.name)}` : ''),
      })),
    )
  }

  async function deleteObject(objectId: string) {
    if (!workspace) return
    try {
      await api.deleteObject(workspace.id, objectId)
      message.success(`已删除对象 ${objectId}`)
      await onRefreshWorkspaces()
    } catch (error) {
      message.error(error instanceof Error ? error.message : '删除对象失败')
    }
  }

  async function ensureContractContextObjects() {
    if (!workspace) return
    setSaving(true)
    try {
      for (const object of missingContextObjects) {
        await api.saveObject(workspace.id, object)
      }
      message.success(missingContextObjects.length ? `已补齐 ${missingContextObjects.length} 个业务对象模型` : '业务对象模型已齐全')
      await onRefreshWorkspaces()
    } catch (error) {
      message.error(error instanceof Error ? error.message : '补齐业务对象模型失败')
    } finally {
      setSaving(false)
    }
  }

  return (
    <div className="view-stack">
      {navigationContext && (
        <Card className="surface-card">
          <div className="context-link-panel">
            <div>
              <strong>当前业务上下文</strong>
              <Typography.Paragraph className="compact-copy">{contextLabel}</Typography.Paragraph>
            </div>
            <Space wrap>
              <Tag color={missingContextObjects.length ? 'warning' : 'success'}>
                {missingContextObjects.length ? `缺少 ${missingContextObjects.length} 个业务对象` : '业务对象已就绪'}
              </Tag>
              <Button disabled={!editable || saving} onClick={ensureContractContextObjects}>
                补齐业务对象模型
              </Button>
              <Button onClick={() => onNavigate('graph', navigationContext)}>查看关系网络</Button>
              <Button onClick={() => onNavigate('contracts', navigationContext)}>进入合同接入</Button>
            </Space>
          </div>
        </Card>
      )}
      <Card
        title="对象模型"
        className="surface-card"
        extra={
          <Space>
            <Button onClick={() => onNavigate('graph', navigationContext || undefined)}>业务关系网络</Button>
            <Button type="primary" icon={<PlusOutlined />} disabled={!editable} onClick={() => openDrawer()}>
              新增对象
            </Button>
          </Space>
        }
      >
        <Table
          rowKey="id"
          dataSource={rows}
          pagination={{ pageSize: 8 }}
          columns={[
            {
              title: '对象',
              dataIndex: 'id',
              render: (id, row) => (
                <Space orientation="vertical" size={0}>
                  <strong>{id}</strong>
                  <span className="muted">{row.displayName || id}</span>
                </Space>
              ),
            },
            { title: '源表', dataIndex: 'source' },
            { title: '主键', dataIndex: 'primaryKey' },
            {
              title: '字段',
              render: (_, row) => <Tag color="blue">{(row.properties || []).length}</Tag>,
            },
            {
              title: '关系',
              render: (_, row) => <Tag color={row.relationSpecs.length ? 'cyan' : 'default'}>{row.relationSpecs.length}</Tag>,
            },
            {
              title: '状态',
              dataIndex: 'status',
              render: (status) => <Tag color={status === 'published' ? 'green' : 'gold'}>{status || 'draft'}</Tag>,
            },
            {
              title: '操作',
              render: (_, row) => (
                <Space>
                  <Button icon={<EditOutlined />} onClick={() => openDrawer(row)}>
                    编辑
                  </Button>
                  <Popconfirm title="删除对象" description="相关关系也会从其他对象中移除。" onConfirm={() => deleteObject(row.id)}>
                    <Button danger icon={<DeleteOutlined />} disabled={!editable}>
                      删除
                    </Button>
                  </Popconfirm>
                </Space>
              ),
            },
          ]}
        />
      </Card>

      <Card title="字段与关系格式" className="surface-card">
        <Typography.Paragraph className="compact-copy">
          字段暂时兼容现有草稿格式：<code>contractId:contract_id:string</code>。关系暂时兼容：<code>project=project_id-&gt;Project</code>。
          后续可把这些字符串升级为结构化 JSON，React Flow 画布已经按结构化关系在前端运行。
        </Typography.Paragraph>
      </Card>

      <Drawer
        size="large"
        title={editing?.id ? `编辑对象 ${editing.id}` : '新增对象'}
        open={drawerOpen}
        onClose={() => setDrawerOpen(false)}
      >
        <Form form={form} layout="vertical" onFinish={saveObject} disabled={!editable || saving}>
          <Card title="对象定义" className="ontology-model-section">
            <Form.Item name="id" label="对象 ID" rules={[{ required: true }]}>
              <Input placeholder="Contract" disabled={Boolean(editing?.id)} />
            </Form.Item>
            <Form.Item name="displayName" label="业务名称">
              <Input placeholder="合同" />
            </Form.Item>
            <div className="ontology-identity-grid">
              <div>
                <span>对象编码</span>
                <strong>bm:{ontologyPreview.className}</strong>
              </div>
              <div>
                <span>图谱标识</span>
                <strong>{ontologyPreview.classUri}</strong>
              </div>
              <div>
                <span>实例 URI 规则</span>
                <strong>{ontologyPreview.instanceRule}</strong>
              </div>
            </div>
          </Card>

          <Card title="数据源映射" className="ontology-model-section">
            <Form.Item name="source" label="来源表 / source table" rules={[{ required: true }]}>
              <Input placeholder="contracts" />
            </Form.Item>
            <Form.Item name="primaryKey" label="实例主键 / IRI key">
              <Input placeholder="contract_id" />
            </Form.Item>
          </Card>

          <Card title="数据属性" className="ontology-model-section">
            <Typography.Paragraph className="compact-copy">
              在这里直接维护对象数据属性。保存后会写入当前业务域对象模型，发布时生成关系图谱字段。
            </Typography.Paragraph>
            <Space className="ontology-inline-actions" wrap>
              <Button icon={<PlusOutlined />} onClick={addPropertyRow}>
                添加数据属性
              </Button>
              <Button onClick={autoCompletePropertyRdf}>自动补全图谱属性</Button>
            </Space>
            <Table
              size="small"
              rowKey="rowId"
              dataSource={propertyRows}
              pagination={false}
              columns={[
                {
                  title: '业务属性',
                  dataIndex: 'property',
                  render: (_, row) => <Input value={row.property} placeholder="customerName" onChange={(event) => updatePropertyRow(row.rowId, { property: event.target.value })} />,
                },
                {
                  title: '图谱属性',
                  dataIndex: 'rdfProperty',
                  render: (_, row) => <Input value={row.rdfProperty} placeholder="hasCustomerName" onChange={(event) => updatePropertyRow(row.rowId, { rdfProperty: event.target.value })} />,
                },
                {
                  title: '源字段',
                  dataIndex: 'column',
                  render: (_, row) => <Input value={row.column} placeholder="customer_name" onChange={(event) => updatePropertyRow(row.rowId, { column: event.target.value })} />,
                },
                {
                  title: '类型',
                  dataIndex: 'type',
                  width: 150,
                  render: (_, row) => (
                    <Select
                      value={row.type || 'string'}
                      onChange={(type) => updatePropertyRow(row.rowId, { type })}
                      options={[
                        { value: 'string', label: 'string' },
                        { value: 'text', label: 'text' },
                        { value: 'integer', label: 'integer' },
                        { value: 'decimal', label: 'decimal' },
                        { value: 'boolean', label: 'boolean' },
                        { value: 'date', label: 'date' },
                        { value: 'enum', label: 'enum' },
                      ]}
                    />
                  ),
                },
                {
                  title: '字典',
                  dataIndex: 'enumName',
                  width: 140,
                  render: (_, row) => <Input value={row.enumName} disabled={row.type !== 'enum'} placeholder="StatusEnum" onChange={(event) => updatePropertyRow(row.rowId, { enumName: event.target.value })} />,
                },
                {
                  title: '操作',
                  width: 80,
                  render: (_, row) => (
                    <Button danger size="small" icon={<DeleteOutlined />} onClick={() => deletePropertyRow(row.rowId)} />
                  ),
                },
              ]}
            />
          </Card>

          <Card title="对象关系" className="ontology-model-section">
            <Typography.Paragraph className="compact-copy">
              在这里维护对象之间的业务关系。保存后会写入对象模型，业务关系图谱会自动基于这些关系画图。
            </Typography.Paragraph>
            <Space className="ontology-inline-actions" wrap>
              <Button icon={<PlusOutlined />} onClick={addRelationRow}>
                添加对象关系
              </Button>
              <Button onClick={autoCompleteRelationRdf}>自动补全图谱属性</Button>
            </Space>
            <Table
              size="small"
              rowKey="rowId"
              dataSource={relationRows}
              pagination={false}
              columns={[
                {
                  title: '关系名',
                  dataIndex: 'name',
                  render: (_, row) => <Input value={row.name} placeholder="project" onChange={(event) => updateRelationRow(row.rowId, { name: event.target.value })} />,
                },
                {
                  title: '图谱属性',
                  dataIndex: 'rdfProperty',
                  render: (_, row) => <Input value={row.rdfProperty} placeholder="hasProject" onChange={(event) => updateRelationRow(row.rowId, { rdfProperty: event.target.value })} />,
                },
                {
                  title: '外键字段',
                  dataIndex: 'sourceColumn',
                  render: (_, row) => <Input value={row.sourceColumn} placeholder="project_id" onChange={(event) => updateRelationRow(row.rowId, { sourceColumn: event.target.value })} />,
                },
                {
                  title: '目标对象',
                  dataIndex: 'targetObject',
                  render: (_, row) => (
                    <Select
                      showSearch
                      value={row.targetObject || undefined}
                      placeholder="Project"
                      options={targetOptions}
                      onChange={(targetObject) => updateRelationRow(row.rowId, { targetObject })}
                    />
                  ),
                },
                {
                  title: '操作',
                  width: 80,
                  render: (_, row) => (
                    <Button danger size="small" icon={<DeleteOutlined />} onClick={() => deleteRelationRow(row.rowId)} />
                  ),
                },
              ]}
            />
          </Card>

          <Button type="primary" htmlType="submit" icon={<SaveOutlined />} loading={saving}>
            保存对象草稿
          </Button>
        </Form>
      </Drawer>
    </div>
  )
}

function splitLines(value?: string) {
  return String(value || '')
    .split(/\r?\n/)
    .map((line) => line.trim())
    .filter((row): row is NonNullable<typeof row> => Boolean(row))
}

function canonicalBusinessObjectBlueprints(): WorkspaceObject[] {
  return [
    {
      id: 'Customer',
      displayName: '客户',
      source: 'customers',
      primaryKey: 'customer_id',
      properties: [
        'customerId=hasCustomerId:customer_id:string',
        'customerName=hasCustomerName:customer_name:string',
        'industry=hasIndustry:industry:string',
        'region=hasRegion:region:string',
        'contactName=hasContactName:contact_name:string',
        'status=hasStatus:status:string',
      ],
      relations: [],
      status: 'draft',
    },
    {
      id: 'ProductModule',
      displayName: '产品模块',
      source: 'product_modules',
      primaryKey: 'module_id',
      properties: [
        'moduleId=hasModuleId:module_id:string',
        'moduleCode=hasModuleCode:module_code:string',
        'moduleName=hasModuleName:module_name:string',
        'moduleCategory=hasModuleCategory:module_category:string',
        'coreFlag=hasCoreFlag:core_flag:boolean',
        'moduleStatus=hasModuleStatus:module_status:string',
      ],
      relations: [],
      status: 'draft',
    },
    {
      id: 'Project',
      displayName: '项目',
      source: 'projects',
      primaryKey: 'project_id',
      properties: [
        'projectId=hasProjectId:project_id:string',
        'customerId=hasCustomerId:customer_id:string',
        'projectName=hasProjectName:project_name:string',
        'primaryContractNo=hasPrimaryContractNo:primary_contract_no:string',
        'targetCapacity=hasTargetCapacity:target_capacity:string',
        'plannedGoLive=hasPlannedGoLive:planned_go_live:date',
        'revisedGoLive=hasRevisedGoLive:revised_go_live:date',
        'actualGoLive=hasActualGoLive:actual_go_live:date',
        'projectStatus=hasProjectStatus:project_status:string',
      ],
      relations: ['customer=hasCustomer:customer_id->Customer'],
      status: 'draft',
    },
    {
      id: 'Contract',
      displayName: '业务合同',
      source: 'contracts',
      primaryKey: 'contract_id',
      properties: [
        'contractId=hasContractId:contract_id:string',
        'projectId=hasProjectId:project_id:string',
        'contractNo=hasContractNo:contract_no:string',
        'documentType=hasDocumentType:document_type:string',
        'documentName=hasDocumentName:document_name:string',
        'originalContractNo=hasOriginalContractNo:original_contract_no:string',
        'signedDate=hasSignedDate:signed_date:date',
        'amountTaxIncluded=hasAmountTaxIncluded:amount_tax_included:decimal',
        'effectiveDeliveryDate=hasEffectiveDeliveryDate:effective_delivery_date:date',
        'warrantyMonths=hasWarrantyMonths:warranty_months:integer',
        'contractStatus=hasContractStatus:contract_status:string',
      ],
      relations: ['project=hasProject:project_id->Project'],
      status: 'draft',
    },
    {
      id: 'ContractLine',
      displayName: '合同明细',
      source: 'contract_lines',
      primaryKey: 'line_id',
      properties: [
        'lineId=hasLineId:line_id:string',
        'contractId=hasContractId:contract_id:string',
        'moduleId=hasModuleId:module_id:string',
        'phase=hasPhase:phase:string',
        'lineCategory=hasLineCategory:line_category:string',
        'quantity=hasQuantity:quantity:decimal',
        'unitBasis=hasUnitBasis:unit_basis:string',
        'amountTaxIncluded=hasAmountTaxIncluded:amount_tax_included:decimal',
        'lineNote=hasLineNote:line_note:string',
      ],
      relations: ['contract=hasContract:contract_id->Contract', 'module=hasModule:module_id->ProductModule'],
      status: 'draft',
    },
    {
      id: 'DeliveryMilestone',
      displayName: '交付节点',
      source: 'delivery_milestones',
      primaryKey: 'milestone_id',
      properties: [
        'milestoneId=hasMilestoneId:milestone_id:string',
        'projectId=hasProjectId:project_id:string',
        'sourceContractNo=hasSourceContractNo:source_contract_no:string',
        'phase=hasPhase:phase:string',
        'milestoneName=hasMilestoneName:milestone_name:string',
        'plannedDate=hasPlannedDate:planned_date:date',
        'actualDate=hasActualDate:actual_date:date',
        'milestoneStatus=hasMilestoneStatus:milestone_status:string',
        'slippageReason=hasSlippageReason:slippage_reason:string',
      ],
      relations: ['project=hasProject:project_id->Project'],
      status: 'draft',
    },
    {
      id: 'AcceptanceRecord',
      displayName: '验收记录',
      source: 'acceptance_records',
      primaryKey: 'acceptance_id',
      properties: [
        'acceptanceId=hasAcceptanceId:acceptance_id:string',
        'milestoneId=hasMilestoneId:milestone_id:string',
        'moduleId=hasModuleId:module_id:string',
        'acceptanceName=hasAcceptanceName:acceptance_name:string',
        'signedDate=hasSignedDate:signed_date:date',
        'result=hasResult:result:string',
        'remainingIssueCount=hasRemainingIssueCount:remaining_issue_count:integer',
        'remark=hasRemark:remark:string',
      ],
      relations: ['milestone=hasMilestone:milestone_id->DeliveryMilestone', 'module=hasModule:module_id->ProductModule'],
      status: 'draft',
    },
    {
      id: 'PaymentMilestone',
      displayName: '付款节点',
      source: 'payment_milestones',
      primaryKey: 'payment_id',
      properties: [
        'paymentId=hasPaymentId:payment_id:string',
        'contractId=hasContractId:contract_id:string',
        'acceptanceId=hasAcceptanceId:acceptance_id:string',
        'sequenceNo=hasSequenceNo:sequence_no:integer',
        'triggerCondition=hasTriggerCondition:trigger_condition:string',
        'plannedAmount=hasPlannedAmount:planned_amount:decimal',
        'dueDate=hasDueDate:due_date:date',
        'paymentStatus=hasPaymentStatus:payment_status:string',
        'mismatchNote=hasMismatchNote:mismatch_note:string',
      ],
      relations: ['contract=hasContract:contract_id->Contract', 'acceptance=hasAcceptance:acceptance_id->AcceptanceRecord'],
      status: 'draft',
    },
    {
      id: 'Invoice',
      displayName: '发票/回款',
      source: 'invoices',
      primaryKey: 'invoice_id',
      properties: [
        'invoiceId=hasInvoiceId:invoice_id:string',
        'paymentId=hasPaymentId:payment_id:string',
        'invoiceNo=hasInvoiceNo:invoice_no:string',
        'invoiceDate=hasInvoiceDate:invoice_date:date',
        'invoiceAmount=hasInvoiceAmount:invoice_amount:decimal',
        'collectedAmount=hasCollectedAmount:collected_amount:decimal',
        'invoiceStatus=hasInvoiceStatus:invoice_status:string',
      ],
      relations: ['payment=hasPayment:payment_id->PaymentMilestone'],
      status: 'draft',
    },
    {
      id: 'ModuleRunSnapshot',
      displayName: '模块运行快照',
      source: 'module_run_snapshots',
      primaryKey: 'snapshot_id',
      properties: [
        'snapshotId=hasSnapshotId:snapshot_id:string',
        'projectId=hasProjectId:project_id:string',
        'moduleId=hasModuleId:module_id:string',
        'snapshotDate=hasSnapshotDate:snapshot_date:date',
        'businessMetric=hasBusinessMetric:business_metric:string',
        'metricValue=hasMetricValue:metric_value:decimal',
        'metricUnit=hasMetricUnit:metric_unit:string',
        'healthStatus=hasHealthStatus:health_status:string',
        'summaryNote=hasSummaryNote:summary_note:string',
      ],
      relations: ['project=hasProject:project_id->Project', 'module=hasModule:module_id->ProductModule'],
      status: 'draft',
    },
    {
      id: 'ServiceTicket',
      displayName: '售后工单',
      source: 'service_tickets',
      primaryKey: 'ticket_id',
      properties: [
        'ticketId=hasTicketId:ticket_id:string',
        'projectId=hasProjectId:project_id:string',
        'moduleId=hasModuleId:module_id:string',
        'severity=hasSeverity:severity:string',
        'title=hasTitle:title:string',
        'openedAt=hasOpenedAt:opened_at:date',
        'responseMinutes=hasResponseMinutes:response_minutes:integer',
        'resolveHours=hasResolveHours:resolve_hours:decimal',
        'ticketStatus=hasTicketStatus:ticket_status:string',
        'slaMet=hasSlaMet:sla_met:boolean',
      ],
      relations: ['project=hasProject:project_id->Project', 'module=hasModule:module_id->ProductModule'],
      status: 'draft',
    },
  ]
}

function navigationContextLabel(context?: JsonMap | null): string {
  if (!context) return '未选择客户、项目或合同档案。'
  return [
    textValue(context.customerName),
    textValue(context.projectName),
    textValue(context.bundleName),
  ]
    .filter((row): row is NonNullable<typeof row> => Boolean(row))
    .join(' / ') || '当前上下文未命名'
}

function textValue(value: unknown): string {
  if (typeof value === 'string') return value
  if (value === null || value === undefined) return ''
  return String(value)
}

const RDF_PREFIX = 'http://www.semanticweb.org/business-mock/ontology#'

function newRowId(prefix: string) {
  return `${prefix}-${Date.now()}-${Math.random().toString(36).slice(2, 8)}`
}

function parsePropertyRows(lines: string[]): OntologyPropertyRow[] {
  return lines
    .map((line, index) => {
      const parsed = parseProperty(line)
      if (!parsed?.property) return null
      return {
        rowId: `property-${index}-${parsed.property}`,
        property: parsed.property,
        rdfProperty: parsed.rdfProperty || `has${pascalName(parsed.property)}`,
        column: parsed.column,
        type: parsed.type || 'string',
        enumName: parsed.enumName || '',
      }
    })
    .filter((row): row is OntologyPropertyRow => Boolean(row))
}

function parseRelationRows(lines: string[], sourceObject: string): OntologyRelationRow[] {
  return lines
    .map((line, index) => {
      const parsed = parseRelation(line, sourceObject)
      if (!parsed.name && !parsed.sourceColumn && !parsed.targetObject) return null
      return {
        rowId: `relation-${index}-${parsed.name || 'draft'}`,
        name: parsed.name,
        rdfProperty: parsed.rdfProperty || (parsed.name ? `has${pascalName(parsed.name)}` : ''),
        sourceColumn: parsed.sourceColumn,
        targetObject: parsed.targetObject,
      }
    })
    .filter((row): row is OntologyRelationRow => Boolean(row))
}

function serializePropertyRows(rows: OntologyPropertyRow[]) {
  return rows
    .map((row) => ({
      property: row.property.trim(),
      rdfProperty: row.rdfProperty.trim(),
      column: row.column.trim(),
      type: row.type.trim() || 'string',
      enumName: row.enumName.trim(),
    }))
    .filter((row) => row.property || row.rdfProperty || row.column)
    .map((row) => {
      const rdfProperty = row.rdfProperty || (row.property ? `has${pascalName(row.property)}` : '')
      const enumSuffix = row.type === 'enum' && row.enumName ? `:${row.enumName}` : ''
      return `${row.property}=${rdfProperty}:${row.column}:${row.type}${enumSuffix}`
    })
}

function serializeRelationRows(rows: OntologyRelationRow[]) {
  return rows
    .map((row) => ({
      name: row.name.trim(),
      rdfProperty: row.rdfProperty.trim(),
      sourceColumn: row.sourceColumn.trim(),
      targetObject: row.targetObject.trim(),
    }))
    .filter((row) => row.name || row.rdfProperty || row.sourceColumn || row.targetObject)
    .map((row) => {
      const rdfProperty = row.rdfProperty || (row.name ? `has${pascalName(row.name)}` : '')
      return `${row.name}=${rdfProperty}:${row.sourceColumn}->${row.targetObject}`
    })
}

function validatePropertyRows(rows: OntologyPropertyRow[]) {
  for (const row of rows) {
    const hasAny = row.property.trim() || row.rdfProperty.trim() || row.column.trim()
    if (!hasAny) continue
    if (!row.property.trim()) return '数据属性缺少业务属性名。'
    if (!row.rdfProperty.trim()) return `${row.property} 缺少图谱属性。`
    if (!row.column.trim()) return `${row.property} 缺少源字段。`
    if (!row.type.trim()) return `${row.property} 缺少类型。`
    if (row.type === 'enum' && !row.enumName.trim()) return `${row.property} 是 enum 类型，但未选择字典。`
  }
  return ''
}

function validateRelationRows(rows: OntologyRelationRow[]) {
  for (const row of rows) {
    const hasAny = row.name.trim() || row.rdfProperty.trim() || row.sourceColumn.trim() || row.targetObject.trim()
    if (!hasAny) continue
    if (!row.name.trim()) return '对象关系缺少关系名。'
    if (!row.rdfProperty.trim()) return `${row.name} 缺少图谱属性。`
    if (!row.sourceColumn.trim()) return `${row.name} 缺少外键字段。`
    if (!row.targetObject.trim()) return `${row.name} 缺少目标对象。`
  }
  return ''
}

function buildOntologyPreview(values: { id: string; displayName: string; primaryKey: string; properties: string; relations: string }) {
  const className = sanitizeClassName(values.id) || 'NewClass'
  const label = values.displayName.trim() || className
  const primaryKey = values.primaryKey.trim() || 'primary_key'
  const properties = splitLines(values.properties)
    .map((raw) => {
      const parsed = parseProperty(raw)
      if (!parsed?.property) return null
      return {
        ...parsed,
        rdfProperty: parsed.rdfProperty || `has${pascalName(parsed.property)}`,
      }
    })
    .filter((row): row is NonNullable<typeof row> => Boolean(row))
  const relations = splitLines(values.relations).map((raw) => ({
    ...parseRelation(raw, className),
    rdfProperty: parseRelation(raw, className).name ? `has${pascalName(parseRelation(raw, className).name)}` : '',
  }))

  return {
    className,
    label,
    classUri: `${RDF_PREFIX}${className}`,
    instanceRule: `bm:${className}_{${primaryKey}}`,
    properties,
    relations,
  }
}

function sanitizeClassName(value: string) {
  const raw = String(value || '').replace(/[^A-Za-z0-9_]+/g, '')
  if (!raw) return ''
  return raw.charAt(0).toUpperCase() + raw.slice(1)
}
