import {
  ApartmentOutlined,
  BankOutlined,
  BranchesOutlined,
  CalendarOutlined,
  CheckCircleOutlined,
  ContactsOutlined,
  DatabaseOutlined,
  DeleteOutlined,
  EditOutlined,
  FileTextOutlined,
  FolderOpenOutlined,
  LinkOutlined,
  MessageOutlined,
  PlusOutlined,
  ProjectOutlined,
  UserOutlined,
  WarningOutlined,
} from '@ant-design/icons'
import { Button, Form, Input, Modal, Popconfirm, Select, Space, Table, Tag, Typography, message } from 'antd'
import type { ReactNode } from 'react'
import { useEffect, useMemo, useState } from 'react'
import { api } from '../api/client'
import type { BusinessContext, ContractExtraction, DataSource, JsonMap, PublishRun, Workspace } from '../types'
import { workspaceChipLabel } from '../utils/model'

interface WorkbenchViewProps {
  workspace: Workspace | null
  activeWorkspaceId?: string
  dataSource: DataSource | null
  publishRuns: PublishRun[]
  onNavigate: (key: string, context?: JsonMap) => void
}

type SelectionKind = 'customer' | 'project' | 'bundle'

interface Selection {
  kind: SelectionKind
  id: string
}

interface ContractDocNode {
  id: string
  fileName: string
  status: string
  documentType: string
  documentName: string
  contractNo: string
  originalContractNo: string
  supplierName: string
  signingDate: string
  updatedAt: string
  row: ContractExtraction
}

interface BundleNode {
  id: string
  name: string
  code?: string
  owner?: string
  description?: string
  primaryContractNo: string
  customerId: string
  customerName: string
  projectId: string
  projectName: string
  supplierName: string
  status: string
  amount: string
  deliveryDate: string
  documents: ContractDocNode[]
  relations: JsonMap[]
  pendingRelations: number
  confirmedRelations: number
  draftDocuments: number
  confirmedDocuments: number
  updatedAt: string
}

interface ProjectNode {
  id: string
  name: string
  code?: string
  owner?: string
  description?: string
  customerId: string
  customerName: string
  status: string
  bundles: BundleNode[]
  documentCount: number
  pendingRelations: number
  draftDocuments: number
  confirmedDocuments: number
}

interface CustomerNode {
  id: string
  name: string
  code?: string
  owner?: string
  description?: string
  projects: ProjectNode[]
  bundleCount: number
  documentCount: number
  pendingRelations: number
  draftDocuments: number
  confirmedDocuments: number
}

interface BusinessHierarchy {
  customers: CustomerNode[]
  projects: ProjectNode[]
  bundles: BundleNode[]
  documentCount: number
  pendingRelations: number
  draftDocuments: number
  confirmedDocuments: number
}

interface SelectedEntity {
  kind: SelectionKind
  customer?: CustomerNode
  project?: ProjectNode
  bundle?: BundleNode
}

const documentTypeLabels: Record<string, string> = {
  MainContract: '主合同',
  TechnicalAgreement: '技术协议',
  SupplementalAgreement: '补充协议',
  ChangeAgreement: '变更协议',
  AcceptanceDocument: '验收单',
  ServiceAgreement: '售后/维保',
  Other: '其他',
}

const relationTypeLabels: Record<string, string> = {
  amends: '修改/补充',
  accepts: '验收',
  extendsServiceOf: '延续服务',
  definesTechnicalScopeOf: '定义技术范围',
}

const supplementaryDocumentTypes = new Set([
  'SupplementalAgreement',
  'ChangeAgreement',
  'AcceptanceDocument',
  'ServiceAgreement',
  'TechnicalAgreement',
])

const emptyBusinessContext: BusinessContext = {
  customers: [],
  projects: [],
  bundles: [],
}

export function WorkbenchView({
  workspace,
  activeWorkspaceId,
  dataSource: _dataSource,
  publishRuns: _publishRuns,
  onNavigate,
}: WorkbenchViewProps) {
  const [contractItems, setContractItems] = useState<ContractExtraction[]>([])
  const [businessContext, setBusinessContext] = useState<BusinessContext>(emptyBusinessContext)
  const [contractsLoading, setContractsLoading] = useState(false)
  const [selection, setSelection] = useState<Selection | null>(null)
  const [searchText, setSearchText] = useState('')
  const [createKind, setCreateKind] = useState<SelectionKind | null>(null)
  const [editingSelection, setEditingSelection] = useState<Selection | null>(null)
  const [savingContext, setSavingContext] = useState(false)
  const [contextForm] = Form.useForm()

  useEffect(() => {
    void refreshBusinessData()
  }, [])

  const hierarchy = useMemo(() => buildBusinessHierarchy(contractItems, businessContext), [businessContext, contractItems])
  const visibleHierarchy = useMemo(() => filterHierarchy(hierarchy, searchText), [hierarchy, searchText])
  const selectedEntity = useMemo(() => resolveSelection(hierarchy, selection), [hierarchy, selection])
  const editingEntity = useMemo(() => resolveSelection(hierarchy, editingSelection), [editingSelection, hierarchy])
  const activeContextKind = createKind || editingSelection?.kind || null
  const customerOptions = useMemo(
    () => hierarchy.customers.map((customer) => ({ value: customer.id, label: customer.name })),
    [hierarchy.customers],
  )
  const projectOptions = useMemo(
    () =>
      hierarchy.projects.map((project) => ({
        value: project.id,
        label: `${project.name} / ${project.customerName}`,
      })),
    [hierarchy.projects],
  )

  useEffect(() => {
    if (selection && selectionExists(hierarchy, selection)) return
    const firstCustomer = hierarchy.customers[0]
    if (firstCustomer) {
      setSelection({ kind: 'customer', id: firstCustomer.id })
    } else if (selection) {
      setSelection(null)
    }
  }, [hierarchy, selection])

  async function refreshBusinessData() {
    setContractsLoading(true)
    try {
      const [rows, context] = await Promise.all([api.contractExtractions(), api.businessContext()])
      setContractItems(rows)
      setBusinessContext(normalizeBusinessContext(context))
    } catch (error) {
      message.error(error instanceof Error ? error.message : '合同管理数据加载失败')
    } finally {
      setContractsLoading(false)
    }
  }

  function openCreate(kind: SelectionKind) {
    if (kind === 'project' && hierarchy.customers.length === 0) {
      message.warning('请先创建客户，再创建项目。')
      return
    }
    if (kind === 'bundle' && hierarchy.projects.length === 0) {
      message.warning('请先创建项目，再创建合同。')
      return
    }
    contextForm.resetFields()
    contextForm.setFieldsValue(defaultCreateValues(kind, selectedEntity, hierarchy))
    setEditingSelection(null)
    setCreateKind(kind)
  }

  function openEdit(selection: Selection) {
    const entity = resolveSelection(hierarchy, selection)
    if (!entity) return
    setCreateKind(null)
    setEditingSelection(selection)
    contextForm.resetFields()
    contextForm.setFieldsValue(editValues(entity))
  }

  async function submitContext() {
    if (!activeContextKind) return
    const values = (await contextForm.validateFields()) as JsonMap
    setSavingContext(true)
    try {
      if (editingSelection) {
        if (editingSelection.kind === 'customer') {
          const customer = await api.updateBusinessCustomer(editingSelection.id, values)
          message.success('客户已更新，关联合同上下文已同步')
          await refreshBusinessData()
          setSelection({ kind: 'customer', id: customer.id })
        } else if (editingSelection.kind === 'project') {
          const customer = hierarchy.customers.find((row) => row.id === textValue(values.customerId))
          const project = await api.updateBusinessProject(editingSelection.id, {
            ...values,
            customerName: customer?.name || '',
          })
          message.success('项目已更新，关联合同上下文已同步')
          await refreshBusinessData()
          setSelection({ kind: 'project', id: project.id })
        } else {
          const projectNode = hierarchy.projects.find((row) => row.id === textValue(values.projectId))
          const bundle = await api.updateBusinessBundle(editingSelection.id, {
            ...values,
            projectName: projectNode?.name || '',
            customerId: projectNode?.customerId || '',
            customerName: projectNode?.customerName || '',
          })
          message.success('合同档案已更新，关联合同文件已同步')
          await refreshBusinessData()
          setSelection({ kind: 'bundle', id: bundle.id })
        }
      } else {
        if (activeContextKind === 'customer') {
          const customer = await api.createBusinessCustomer(values)
          message.success('客户已创建')
          await refreshBusinessData()
          setSelection({ kind: 'customer', id: customer.id })
        } else if (activeContextKind === 'project') {
          const customer = hierarchy.customers.find((row) => row.id === textValue(values.customerId))
          const project = await api.createBusinessProject({
            ...values,
            customerName: customer?.name || '',
          })
          message.success('项目已创建')
          await refreshBusinessData()
          setSelection({ kind: 'project', id: project.id })
        } else {
          const projectNode = hierarchy.projects.find((row) => row.id === textValue(values.projectId))
          const bundle = await api.createBusinessBundle({
            ...values,
            projectName: projectNode?.name || '',
            customerId: projectNode?.customerId || '',
            customerName: projectNode?.customerName || '',
          })
          message.success('合同已创建')
          await refreshBusinessData()
          setSelection({ kind: 'bundle', id: bundle.id })
        }
      }
      setCreateKind(null)
      setEditingSelection(null)
    } catch (error) {
      message.error(error instanceof Error ? error.message : '业务对象保存失败')
    } finally {
      setSavingContext(false)
    }
  }

  async function deleteContext(selection: Selection) {
    setSavingContext(true)
    try {
      if (selection.kind === 'customer') {
        await api.deleteBusinessCustomer(selection.id)
        message.success('客户已删除')
      } else if (selection.kind === 'project') {
        await api.deleteBusinessProject(selection.id)
        message.success('项目已删除')
      } else {
        await api.deleteBusinessBundle(selection.id)
        message.success('合同档案已删除')
      }
      setSelection(null)
      await refreshBusinessData()
    } catch (error) {
      message.error(error instanceof Error ? error.message : '删除失败')
    } finally {
      setSavingContext(false)
    }
  }

  return (
    <div className="object-admin-workbench">
      <section className="object-admin-toolbar">
        <div className="object-admin-title">
          <Typography.Title level={3}>业务对象管理</Typography.Title>
          <Typography.Text>
            {workspace?.displayName || '当前业务域'} · {workspaceChipLabel(workspace, activeWorkspaceId)} ·{' '}
            客户、项目和合同档案的统一管理入口
          </Typography.Text>
        </div>

        <div className="object-admin-tools">
          <Input.Search
            allowClear
            className="object-admin-search"
            placeholder="搜索客户、项目或合同"
            value={searchText}
            onChange={(event) => setSearchText(event.target.value)}
          />
          <Button icon={<PlusOutlined />} onClick={() => openCreate('customer')}>
            新建客户
          </Button>
          <Button icon={<PlusOutlined />} onClick={() => openCreate('project')}>
            新建项目
          </Button>
          <Button type="primary" icon={<PlusOutlined />} onClick={() => openCreate('bundle')}>
            新建合同
          </Button>
        </div>
      </section>

      <section className="object-admin-shell">
        <aside className="object-admin-nav">
          <div className="object-admin-nav-head">
            <strong>对象层级</strong>
            <Tag color={contractsLoading ? 'processing' : 'default'}>{contractsLoading ? '同步中' : `${visibleHierarchy.documentCount} 份文件`}</Tag>
          </div>
          <div className="object-admin-nav-summary">
            <span>客户 {visibleHierarchy.customers.length}</span>
            <span>项目 {visibleHierarchy.projects.length}</span>
            <span>合同 {visibleHierarchy.bundles.length}</span>
          </div>
          {visibleHierarchy.customers.length ? (
            <BusinessTree customers={visibleHierarchy.customers} selection={selection} onSelect={setSelection} />
          ) : (
            <div className="empty-panel">没有匹配的客户、项目或合同。</div>
          )}
        </aside>

        <main className="object-admin-main">
          {selectedEntity ? (
            <BusinessDetail
              entity={selectedEntity}
              workspace={workspace}
              onSelect={setSelection}
              onNavigate={onNavigate}
              onCreate={openCreate}
              onEdit={openEdit}
              onDelete={deleteContext}
            />
          ) : (
            <div className="empty-panel">选择左侧客户、项目或合同。</div>
          )}
        </main>
      </section>

      <Modal
        open={Boolean(activeContextKind)}
        title={activeContextKind ? contextModalTitle(activeContextKind, Boolean(editingSelection)) : ''}
        okText="保存"
        cancelText="取消"
        confirmLoading={savingContext}
        onOk={submitContext}
        onCancel={() => {
          setCreateKind(null)
          setEditingSelection(null)
        }}
        destroyOnHidden
      >
        <Form className="business-context-form" form={contextForm} layout="vertical">
          {activeContextKind === 'project' && (
            <Form.Item name="customerId" label="所属客户" rules={[{ required: true, message: '请选择所属客户' }]}>
              <Select showSearch optionFilterProp="label" options={customerOptions} placeholder="选择客户" />
            </Form.Item>
          )}
          {activeContextKind === 'bundle' && (
            <Form.Item name="projectId" label="所属项目" rules={[{ required: true, message: '请选择所属项目' }]}>
              <Select showSearch optionFilterProp="label" options={projectOptions} placeholder="选择项目" />
            </Form.Item>
          )}
          <Form.Item name="name" label={activeContextKind === 'bundle' ? '合同名称' : activeContextKind === 'project' ? '项目名称' : '客户名称'} rules={[{ required: true, message: '请输入名称' }]}>
            <Input placeholder={activeContextKind === 'bundle' ? '例如：CIM项目软件采购合同' : '请输入名称'} />
          </Form.Item>
          {activeContextKind === 'bundle' && (
            <>
              <Form.Item name="primaryContractNo" label="主合同号">
                <Input placeholder="用于后续补充协议、验收单自动归入此合同，例如 CGHT20230135" />
              </Form.Item>
              <Form.Item name="supplierName" label="乙方/服务商">
                <Input placeholder="例如：北京珂阳科技有限公司" />
              </Form.Item>
            </>
          )}
          {activeContextKind !== 'bundle' && (
            <Form.Item name="code" label="业务编码">
              <Input placeholder="可选，用于对接外部系统" />
            </Form.Item>
          )}
          <Form.Item name="owner" label="负责人">
            <Input placeholder="可选" />
          </Form.Item>
          <Form.Item name="description" label="备注">
            <Input.TextArea autoSize={{ minRows: 3, maxRows: 5 }} placeholder="可选" />
          </Form.Item>
          {editingEntity && (
            <Typography.Text type="secondary">
              ID：{editingEntity.customer?.id || editingEntity.project?.id || editingEntity.bundle?.id}
            </Typography.Text>
          )}
        </Form>
      </Modal>
    </div>
  )
}

function BusinessTree({
  customers,
  selection,
  onSelect,
}: {
  customers: CustomerNode[]
  selection: Selection | null
  onSelect: (selection: Selection) => void
}) {
  return (
    <div className="business-tree">
      {customers.map((customer) => (
        <div className="business-tree-group" key={customer.id}>
          <TreeButton
            kind="customer"
            id={customer.id}
            title={customer.name}
            meta={`${customer.projects.length} 项目 · ${customer.bundleCount} 合同`}
            icon={<BankOutlined />}
            selection={selection}
            onSelect={onSelect}
          />
          <div className="business-tree-children">
            {customer.projects.map((project) => (
              <div className="business-tree-group" key={project.id}>
                <TreeButton
                  kind="project"
                  id={project.id}
                  title={project.name}
                  meta={`${project.bundles.length} 合同 · ${project.documentCount} 文件`}
                  icon={<ProjectOutlined />}
                  selection={selection}
                  onSelect={onSelect}
                />
                <div className="business-tree-children compact">
                  {project.bundles.map((bundle) => (
                    <TreeButton
                      key={bundle.id}
                      kind="bundle"
                      id={bundle.id}
                      title={contractTitle(bundle)}
                      meta={`${supplementaryDocuments(bundle).length} 补充内容 · ${bundle.primaryContractNo || '-'}`}
                      icon={<FolderOpenOutlined />}
                      selection={selection}
                      onSelect={onSelect}
                    />
                  ))}
                </div>
              </div>
            ))}
          </div>
        </div>
      ))}
    </div>
  )
}

function TreeButton({
  kind,
  id,
  title,
  meta,
  icon,
  selection,
  onSelect,
}: {
  kind: SelectionKind
  id: string
  title: string
  meta: string
  icon: ReactNode
  selection: Selection | null
  onSelect: (selection: Selection) => void
}) {
  const active = selection?.kind === kind && selection.id === id
  return (
    <button
      type="button"
      className={active ? 'business-tree-item active' : 'business-tree-item'}
      onClick={() => onSelect({ kind, id })}
    >
      <span className="business-tree-icon">{icon}</span>
      <span>
        <strong title={title}>{title}</strong>
        <small title={meta}>{meta}</small>
      </span>
    </button>
  )
}

function BusinessDetail({
  entity,
  workspace,
  onSelect,
  onNavigate,
  onCreate,
  onEdit,
  onDelete,
}: {
  entity: SelectedEntity
  workspace: Workspace | null
  onSelect: (selection: Selection) => void
  onNavigate: (key: string, context?: JsonMap) => void
  onCreate: (kind: SelectionKind) => void
  onEdit: (selection: Selection) => void
  onDelete: (selection: Selection) => void
}) {
  if (entity.kind === 'customer' && entity.customer) {
    return (
      <CustomerDetail
        customer={entity.customer}
        onSelect={onSelect}
        onCreate={onCreate}
        onEdit={onEdit}
        onDelete={onDelete}
        onNavigate={onNavigate}
      />
    )
  }
  if (entity.kind === 'project' && entity.project) {
    return (
      <ProjectDetail
        project={entity.project}
        workspace={workspace}
        onSelect={onSelect}
        onCreate={onCreate}
        onEdit={onEdit}
        onDelete={onDelete}
        onNavigate={onNavigate}
      />
    )
  }
  if (entity.kind === 'bundle' && entity.bundle) {
    return <BundleDetail bundle={entity.bundle} onNavigate={onNavigate} onEdit={onEdit} onDelete={onDelete} />
  }
  return <div className="empty-panel">当前选择暂无数据。</div>
}

function CustomerDetail({
  customer,
  onSelect,
  onCreate,
  onEdit,
  onDelete,
  onNavigate,
}: {
  customer: CustomerNode
  onSelect: (selection: Selection) => void
  onCreate: (kind: SelectionKind) => void
  onEdit: (selection: Selection) => void
  onDelete: (selection: Selection) => void
  onNavigate: (key: string, context?: JsonMap) => void
}) {
  const context = customerNavigationContext(customer)
  return (
    <div className="business-detail">
      <EntityHeader
        icon={<BankOutlined />}
        eyebrow="客户管理"
        title={customer.name}
        description={`${customer.projects.length} 个项目，${customer.bundleCount} 个合同，${customer.documentCount} 份文件`}
        actions={
          <Space wrap>
            <Button icon={<BranchesOutlined />} onClick={() => onNavigate('graph', context)}>
              关系网络
            </Button>
            <Button icon={<EditOutlined />} onClick={() => onEdit({ kind: 'customer', id: customer.id })}>
              编辑
            </Button>
            <DeleteButton
              title="删除客户"
              description="仅允许删除没有项目、合同档案和合同文件的客户。"
              onConfirm={() => onDelete({ kind: 'customer', id: customer.id })}
            />
            <Button icon={<PlusOutlined />} onClick={() => onCreate('project')}>
              新建项目
            </Button>
          </Space>
        }
      />
      <BusinessStatGrid
        items={[
          ['项目', `${customer.projects.length}`],
          ['合同', `${customer.bundleCount}`],
          ['合同文件', `${customer.documentCount}`],
          ['待处理关系', `${customer.pendingRelations}`],
        ]}
      />
      <Table
        size="small"
        rowKey="id"
        dataSource={customer.projects}
        pagination={false}
        columns={[
          { title: '项目', dataIndex: 'name', ellipsis: true },
          { title: '合同', dataIndex: 'bundles', width: 110, render: (bundles: BundleNode[]) => `${bundles.length} 个` },
          { title: '文件', dataIndex: 'documentCount', width: 90, render: (value: number) => `${value} 份` },
          { title: '待处理', dataIndex: 'pendingRelations', width: 110, render: (value: number) => <PendingTag value={value} /> },
          {
            title: '',
            width: 96,
            render: (_, row: ProjectNode) => (
              <Button size="small" onClick={() => onSelect({ kind: 'project', id: row.id })}>
                查看
              </Button>
            ),
          },
        ]}
      />
    </div>
  )
}

function ProjectDetail({
  project,
  workspace,
  onSelect,
  onCreate,
  onEdit,
  onDelete,
  onNavigate,
}: {
  project: ProjectNode
  workspace: Workspace | null
  onSelect: (selection: Selection) => void
  onCreate: (kind: SelectionKind) => void
  onEdit: (selection: Selection) => void
  onDelete: (selection: Selection) => void
  onNavigate: (key: string, context?: JsonMap) => void
}) {
  const profile = projectProfile(project)
  const context = projectNavigationContext(project)
  return (
    <div className="business-detail project-detail">
      <EntityHeader
        icon={<ProjectOutlined />}
        eyebrow="项目管理"
        title={project.name}
        description={`${project.customerName} · ${project.bundles.length} 个合同 · ${profile.supplementCount} 份补充内容`}
        actions={
          <Space wrap>
            <Button icon={<FileTextOutlined />} onClick={() => onNavigate('contracts', context)}>
              合同接入
            </Button>
            <Button icon={<BranchesOutlined />} onClick={() => onNavigate('graph', context)}>
              关系网络
            </Button>
            <Button icon={<EditOutlined />} onClick={() => onEdit({ kind: 'project', id: project.id })}>
              编辑
            </Button>
            <DeleteButton
              title="删除项目"
              description="仅允许删除没有合同档案和合同文件的项目。"
              onConfirm={() => onDelete({ kind: 'project', id: project.id })}
            />
            <Button icon={<PlusOutlined />} onClick={() => onCreate('bundle')}>
              新建合同
            </Button>
          </Space>
        }
      />
      <ProjectSemanticPanel project={project} profile={profile} workspace={workspace} onNavigate={onNavigate} />
      <div className="project-command-panel">
        <div className="project-date-board">
          <ProjectSignal icon={<CalendarOutlined />} label="交付日期" value={profile.deliveryDate} meta={profile.deliveryMeta} />
          <ProjectSignal icon={<CheckCircleOutlined />} label="验收日期" value={profile.acceptanceDate} meta={profile.acceptanceMeta} />
          <ProjectSignal icon={<UserOutlined />} label="项目经理" value={profile.manager} meta={profile.managerMeta} />
          <ProjectSignal icon={<ContactsOutlined />} label="联系人" value={profile.contact} meta={profile.contactMeta} />
        </div>
        <div className="project-terms-panel">
          <div className="section-title-row">
            <strong>重要条款</strong>
            <Tag color={profile.importantTerms.length > 0 ? 'processing' : 'default'}>
              {profile.importantTerms.length > 0 ? `${profile.importantTerms.length} 条重点` : '待补充'}
            </Tag>
          </div>
          <div className="important-term-list">
            {profile.importantTerms.length ? (
              profile.importantTerms.map((term) => (
                <div className="important-term" key={term.key}>
                  <span>{term.type}</span>
                  <strong>{term.title}</strong>
                  <small>{term.value}</small>
                </div>
              ))
            ) : (
              <div className="empty-panel">暂无已抽取的重要条款。</div>
            )}
          </div>
        </div>
      </div>

      <div className="contract-ledger">
        <div className="section-title-row">
          <div>
            <strong>合同台账</strong>
            <p className="compact-copy">项目下的主合同、补充协议、验收与售后内容按合同档案聚合。</p>
          </div>
          <Space wrap>
            <Tag>{project.bundles.length} 个合同</Tag>
            <Tag>{profile.supplementCount} 份补充内容</Tag>
          </Space>
        </div>
        <Table
          size="small"
          rowKey="id"
          dataSource={project.bundles}
          pagination={{ pageSize: 6 }}
          columns={[
            {
              title: '合同',
              dataIndex: 'name',
              ellipsis: true,
              render: (_, row: BundleNode) => (
                <div className="contract-ledger-name">
                  <strong>{contractTitle(row)}</strong>
                  <span>{row.primaryContractNo || '未登记主合同号'}</span>
                </div>
              ),
            },
            { title: '当前金额', dataIndex: 'amount', width: 130, render: (value: string) => formatMoney(value) },
            { title: '交付日期', dataIndex: 'deliveryDate', width: 120, render: (value: string) => value || '-' },
            { title: '验收日期', width: 120, render: (_, row: BundleNode) => acceptanceDateOfBundle(row).date },
            { title: '补充内容', width: 110, render: (_, row: BundleNode) => `${supplementaryDocuments(row).length} 份` },
            { title: '待处理', dataIndex: 'pendingRelations', width: 110, render: (value: number) => <PendingTag value={value} /> },
            {
              title: '',
              width: 96,
              render: (_, row: BundleNode) => (
                <Button size="small" onClick={() => onSelect({ kind: 'bundle', id: row.id })}>
                  查看
                </Button>
              ),
            },
          ]}
        />
      </div>
    </div>
  )
}

function ProjectSemanticPanel({
  project,
  profile,
  workspace,
  onNavigate,
}: {
  project: ProjectNode
  profile: ReturnType<typeof projectProfile>
  workspace: Workspace | null
  onNavigate: (key: string, context?: JsonMap) => void
}) {
  const context = projectNavigationContext(project)
  const objectCount = workspace?.objectTypeCount || workspace?.objectTypes?.length || workspace?.modelObjects?.length || 0
  const latestBundle = latestDeliveryBundle(project.bundles) || project.bundles[0]
  const primaryContractNo = latestBundle?.primaryContractNo || ''
  const semanticContext = { ...context, bundleId: latestBundle?.id, bundleName: latestBundle?.name, primaryContractNo }
  return (
    <section className="semantic-project-panel">
      <div className="semantic-project-rail">
        <span>客户</span>
        <strong>{project.customerName}</strong>
        <i />
        <span>项目</span>
        <strong>{project.name}</strong>
        <i />
        <span>业务域</span>
        <strong>{workspace?.displayName || '-'}</strong>
      </div>
      <div className="semantic-project-grid">
        <SemanticTile label="提取数据层" value={`${objectCount} 类`} meta={`${project.bundles.length} 合同 · ${project.documentCount} 文件`} icon={<DatabaseOutlined />} />
        <SemanticTile label="合同约束" value={primaryContractNo || '-'} meta={`${profile.supplementCount} 份补充内容 · ${profile.importantTerms.length} 条重点`} icon={<FileTextOutlined />} />
        <SemanticTile label="履约信号" value={profile.acceptanceDate} meta={`${profile.openRiskCount} 条关注 · ${profile.deliveryDate}`} icon={<CheckCircleOutlined />} />
      </div>
      <Space wrap className="semantic-project-actions">
        <Button type="primary" icon={<MessageOutlined />} onClick={() => onNavigate('ask', semanticContext)}>
          综合业务查询
        </Button>
        <Button icon={<BranchesOutlined />} onClick={() => onNavigate('graph', semanticContext)}>
          实例关系图
        </Button>
        <Button icon={<FileTextOutlined />} onClick={() => onNavigate('contracts', semanticContext)}>
          合同文件链
        </Button>
        <Button icon={<ApartmentOutlined />} onClick={() => onNavigate('model', semanticContext)}>
          对象模型
        </Button>
      </Space>
    </section>
  )
}

function SemanticTile({
  label,
  value,
  meta,
  icon,
}: {
  label: string
  value: string
  meta: string
  icon: ReactNode
}) {
  return (
    <div className="semantic-tile">
      <span className="semantic-tile-icon">{icon}</span>
      <div>
        <span>{label}</span>
        <strong title={value}>{value}</strong>
        <small title={meta}>{meta}</small>
      </div>
    </div>
  )
}

function BundleDetail({
  bundle,
  onNavigate,
  onEdit,
  onDelete,
}: {
  bundle: BundleNode
  onNavigate: (key: string, context?: JsonMap) => void
  onEdit: (selection: Selection) => void
  onDelete: (selection: Selection) => void
}) {
  const supplementDocs = supplementaryDocuments(bundle)
  const acceptance = acceptanceDateOfBundle(bundle)
  const context = bundleNavigationContext(bundle)
  return (
    <div className="business-detail contract-detail">
      <EntityHeader
        icon={<FolderOpenOutlined />}
        eyebrow="合同档案"
        title={contractTitle(bundle)}
        description={`${bundle.customerName} / ${bundle.projectName} · 主合同 ${bundle.primaryContractNo || '-'}`}
        actions={
          <Space wrap>
            <Button
              type="primary"
              icon={<FileTextOutlined />}
              onClick={() => onNavigate('contracts', context)}
            >
              进入合同接入
            </Button>
            <Button icon={<BranchesOutlined />} onClick={() => onNavigate('graph', context)}>
              查看关系网络
            </Button>
            <Button icon={<ApartmentOutlined />} onClick={() => onNavigate('model', context)}>
              对象模型
            </Button>
            <Button icon={<EditOutlined />} onClick={() => onEdit({ kind: 'bundle', id: bundle.id })}>
              编辑
            </Button>
            <DeleteButton
              title="删除合同档案"
              description="仅允许删除没有合同文件的合同档案。"
              onConfirm={() => onDelete({ kind: 'bundle', id: bundle.id })}
            />
          </Space>
        }
      />
      <BusinessStatGrid
        items={[
          ['有效金额', formatMoney(bundle.amount)],
          ['交付日期', bundle.deliveryDate || '-'],
          ['验收日期', acceptance.date],
          ['补充内容', `${supplementDocs.length} 份`],
        ]}
      />

      <div className="bundle-section">
        <div className="section-title-row">
          <strong>合同摘要</strong>
          <Tag color={bundle.status === 'Active' ? 'success' : 'default'}>{bundle.status || '-'}</Tag>
        </div>
        <div className="key-value-list bundle-summary-list">
          <span>客户</span>
          <strong>{bundle.customerName}</strong>
          <span>项目</span>
          <strong>{bundle.projectName}</strong>
          <span>乙方/服务商</span>
          <strong>{bundle.supplierName || '-'}</strong>
          <span>验收证据</span>
          <strong>{acceptance.meta}</strong>
          <span>已确认关系</span>
          <strong>{bundle.confirmedRelations} 条</strong>
        </div>
      </div>

      <div className="supplement-chain">
        <div className="section-title-row">
          <strong>补充内容链</strong>
          <Tag>{supplementDocs.length} 份</Tag>
        </div>
        {supplementDocs.length ? (
          <div className="supplement-list">
            {supplementDocs.map((document) => (
              <div className="supplement-item" key={document.id}>
                <DocumentTypeTag type={document.documentType} />
                <strong>{document.documentName || document.fileName}</strong>
                <span>{document.contractNo || document.originalContractNo || '-'}</span>
                <small>{formatDateTime(document.signingDate || document.updatedAt)}</small>
              </div>
            ))}
          </div>
        ) : (
          <div className="empty-panel">暂无补充协议、验收单或售后文件。</div>
        )}
      </div>

      <Table
        size="small"
        title={() => '合同文件'}
        rowKey="id"
        dataSource={sortDocuments(bundle.documents)}
        pagination={{ pageSize: 6 }}
        columns={[
          { title: '类型', dataIndex: 'documentType', width: 120, render: (value: string) => <DocumentTypeTag type={value} /> },
          { title: '文件', dataIndex: 'fileName', ellipsis: true },
          { title: '编号', dataIndex: 'contractNo', width: 170, ellipsis: true, render: (value: string) => value || '-' },
          { title: '状态', dataIndex: 'status', width: 100, render: (value: string) => <StatusTag status={value} /> },
          { title: '签署/更新', dataIndex: 'signingDate', width: 130, render: (value: string, row: ContractDocNode) => formatDateTime(value || row.updatedAt) },
        ]}
      />

      <Table
        size="small"
        title={() => '合同关系'}
        rowKey={(row) => textValue(row.relationId)}
        dataSource={bundle.relations}
        pagination={{ pageSize: 4 }}
        columns={[
          {
            title: '关系',
            dataIndex: 'relationType',
            width: 130,
            render: (value: string) => <Tag icon={<LinkOutlined />}>{relationTypeLabels[value] || value || '-'}</Tag>,
          },
          { title: '源文件', dataIndex: 'sourceDocumentName', ellipsis: true },
          { title: '目标文件', dataIndex: 'targetDocumentName', ellipsis: true },
          { title: '状态', dataIndex: 'status', width: 100, render: (value: string) => <RelationStatusTag status={value} /> },
        ]}
      />
    </div>
  )
}

function EntityHeader({
  icon,
  eyebrow,
  title,
  description,
  actions,
}: {
  icon: ReactNode
  eyebrow: string
  title: string
  description: string
  actions?: ReactNode
}) {
  return (
    <div className="entity-header">
      <div className="entity-title-block">
        <span className="entity-icon">{icon}</span>
        <div>
          <span className="eyebrow">{eyebrow}</span>
          <Typography.Title level={3}>{title}</Typography.Title>
          <Typography.Text>{description}</Typography.Text>
        </div>
      </div>
      {actions}
    </div>
  )
}

function DeleteButton({
  title,
  description,
  onConfirm,
}: {
  title: string
  description: string
  onConfirm: () => void
}) {
  return (
    <Popconfirm title={title} description={description} okText="删除" cancelText="取消" okButtonProps={{ danger: true }} onConfirm={onConfirm}>
      <Button danger icon={<DeleteOutlined />}>
        删除
      </Button>
    </Popconfirm>
  )
}

function BusinessStatGrid({ items }: { items: Array<[string, string]> }) {
  return (
    <div className="business-stat-grid">
      {items.map(([label, value]) => (
        <div className="business-stat" key={label}>
          <span>{label}</span>
          <strong title={value}>{value}</strong>
        </div>
      ))}
    </div>
  )
}

function ProjectSignal({
  icon,
  label,
  value,
  meta,
}: {
  icon: ReactNode
  label: string
  value: string
  meta: string
}) {
  return (
    <div className="project-signal">
      <span className="project-signal-icon">{icon}</span>
      <div>
        <span>{label}</span>
        <strong title={value}>{value}</strong>
        <small title={meta}>{meta}</small>
      </div>
    </div>
  )
}

function ManagementLevel({
  icon,
  title,
  value,
  active,
  onClick,
}: {
  icon: ReactNode
  title: string
  value: string
  active: boolean
  onClick: () => void
}) {
  return (
    <button type="button" className={active ? 'management-level active' : 'management-level'} onClick={onClick}>
      <span className="management-level-icon">{icon}</span>
      <span>
        <strong>{title}</strong>
        <small>{value}</small>
      </span>
    </button>
  )
}

function DocumentTypeTag({ type }: { type?: string }) {
  const color = type === 'MainContract' ? 'blue' : type === 'AcceptanceDocument' ? 'green' : type === 'ServiceAgreement' ? 'purple' : 'gold'
  return (
    <Tag color={color} icon={<ApartmentOutlined />}>
      {documentTypeLabels[type || ''] || type || '未识别'}
    </Tag>
  )
}

function StatusTag({ status }: { status?: string }) {
  const color = status === 'Confirmed' ? 'success' : status === 'Draft' ? 'processing' : 'default'
  const label = status === 'Confirmed' ? '已确认' : status === 'Draft' ? '草稿' : status || '-'
  return <Tag color={color}>{label}</Tag>
}

function RelationStatusTag({ status }: { status?: string }) {
  const color = status === 'Confirmed' ? 'success' : status === 'Rejected' ? 'error' : 'warning'
  const label = status === 'Confirmed' ? '已确认' : status === 'Rejected' ? '已驳回' : '待确认'
  return <Tag color={color}>{label}</Tag>
}

function PendingTag({ value }: { value: number }) {
  return (
    <Tag color={value > 0 ? 'warning' : 'success'} icon={value > 0 ? <WarningOutlined /> : <CheckCircleOutlined />}>
      {value > 0 ? `${value} 条` : '无'}
    </Tag>
  )
}

function contextModalTitle(kind: SelectionKind, editing: boolean): string {
  const action = editing ? '编辑' : '新建'
  if (kind === 'customer') return `${action}客户`
  if (kind === 'project') return `${action}项目`
  return `${action}合同档案`
}

function defaultCreateValues(kind: SelectionKind, entity: SelectedEntity | null, hierarchy: BusinessHierarchy): JsonMap {
  if (kind === 'customer') return { status: 'Active' }
  if (kind === 'project') {
    return {
      status: 'Active',
      customerId: entity?.customer?.id || entity?.project?.customerId || entity?.bundle?.customerId || hierarchy.customers[0]?.id,
    }
  }
  return {
    status: 'Active',
    projectId: entity?.project?.id || entity?.bundle?.projectId || hierarchy.projects[0]?.id,
  }
}

function editValues(entity: SelectedEntity): JsonMap {
  if (entity.kind === 'customer' && entity.customer) {
    return {
      name: entity.customer.name,
      code: entity.customer.code,
      owner: entity.customer.owner,
      description: entity.customer.description,
    }
  }
  if (entity.kind === 'project' && entity.project) {
    return {
      customerId: entity.project.customerId,
      name: entity.project.name,
      code: entity.project.code,
      owner: entity.project.owner,
      description: entity.project.description,
    }
  }
  const bundle = entity.bundle
  return {
    projectId: bundle?.projectId,
    name: bundle?.name,
    primaryContractNo: bundle?.primaryContractNo,
    supplierName: bundle?.supplierName,
    owner: bundle?.owner,
    description: bundle?.description,
  }
}

function customerNavigationContext(customer: CustomerNode): JsonMap {
  return {
    customerId: customer.id,
    customerName: customer.name,
    scope: 'customer',
  }
}

function projectNavigationContext(project: ProjectNode): JsonMap {
  return {
    customerId: project.customerId,
    customerName: project.customerName,
    projectId: project.id,
    projectName: project.name,
    scope: 'project',
  }
}

function bundleNavigationContext(bundle: BundleNode): JsonMap {
  return {
    customerId: bundle.customerId,
    customerName: bundle.customerName,
    projectId: bundle.projectId,
    projectName: bundle.projectName,
    bundleId: bundle.id,
    bundleName: bundle.name,
    primaryContractNo: bundle.primaryContractNo,
    scope: 'bundle',
  }
}

function normalizeBusinessContext(context?: BusinessContext | null): BusinessContext {
  return {
    version: context?.version,
    updatedAt: context?.updatedAt,
    customers: Array.isArray(context?.customers) ? context.customers : [],
    projects: Array.isArray(context?.projects) ? context.projects : [],
    bundles: Array.isArray(context?.bundles) ? context.bundles : [],
  }
}

function projectProfile(project: ProjectNode) {
  const deliveryBundle = latestDeliveryBundle(project.bundles)
  const acceptance = latestAcceptance(project.bundles)
  const contact = projectContact(project)
  const manager = projectManager(project)
  const importantTerms = importantTermsForProject(project)
  return {
    deliveryDate: deliveryBundle?.deliveryDate || '未设置',
    deliveryMeta: deliveryBundle ? `${contractTitle(deliveryBundle)} 当前有效` : '暂无合同交付日期',
    acceptanceDate: acceptance.date,
    acceptanceMeta: acceptance.meta,
    manager: manager.name,
    managerMeta: manager.meta,
    contact: contact.name,
    contactMeta: contact.meta,
    importantTerms,
    openRiskCount: openRiskCount(project),
    supplementCount: project.bundles.reduce((sum, bundle) => sum + supplementaryDocuments(bundle).length, 0),
  }
}

function latestDeliveryBundle(bundles: BundleNode[]): BundleNode | undefined {
  return [...bundles]
    .filter((bundle) => bundle.deliveryDate)
    .sort((left, right) => right.deliveryDate.localeCompare(left.deliveryDate))[0]
}

function latestAcceptance(bundles: BundleNode[]) {
  const rows = bundles.map(acceptanceDateOfBundle).filter((row) => row.date !== '未归档')
  return rows.sort((left, right) => right.date.localeCompare(left.date))[0] || { date: '未归档', meta: '暂无验收单或验收条款证据' }
}

function projectContact(project: ProjectNode) {
  for (const bundle of project.bundles) {
    for (const document of bundle.documents) {
      const contract = mapValue(document.row.extracted?.contract)
      const name = firstNonBlank(contract.buyerContact, contract.contactName, contract.contact)
      if (name) {
        const phone = firstNonBlank(contract.buyerPhone, contract.contactPhone)
        const email = firstNonBlank(contract.buyerEmail, contract.contactEmail)
        return { name, meta: firstNonBlank([phone, email].filter(Boolean).join(' / '), '客户联系人') }
      }
    }
  }
  return { name: '未设置', meta: '可在合同或项目中维护联系人' }
}

function projectManager(project: ProjectNode) {
  if (project.owner) {
    return { name: project.owner, meta: '项目负责人' }
  }
  for (const bundle of project.bundles) {
    for (const document of bundle.documents) {
      const contract = mapValue(document.row.extracted?.contract)
      const name = firstNonBlank(contract.supplierContact)
      if (name) {
        const phone = firstNonBlank(contract.supplierPhone)
        const email = firstNonBlank(contract.supplierEmail)
        return { name, meta: firstNonBlank([phone, email].filter(Boolean).join(' / '), '乙方项目联系人') }
      }
    }
  }
  return { name: '未设置', meta: '可在项目信息中维护' }
}

function importantTermsForProject(project: ProjectNode) {
  const terms: Array<{ key: string; type: string; title: string; value: string }> = []
  for (const bundle of project.bundles) {
    for (const document of bundle.documents) {
      const extracted = document.row.extracted || {}
      for (const row of rowsValue(extracted.changeEvents)) {
        terms.push({
          key: `change:${document.id}:${textValue(row.title)}`,
          type: '变更',
          title: firstNonBlank(row.title, '合同变更'),
          value: compactTermText(firstNonBlank(changeSummary(row), row.impact, row.evidence)),
        })
      }
      for (const row of rowsValue(extracted.clauseFacts)) {
        const factType = textValue(row.factType)
        if (!/delivery|payment|warranty|service|acceptance|scope/i.test(factType)) continue
        terms.push({
          key: `clause:${document.id}:${textValue(row.title)}`,
          type: clauseTypeLabel(factType),
          title: firstNonBlank(row.title, '重要条款'),
          value: compactTermText(firstNonBlank(row.value, row.impact, row.evidence)),
        })
      }
      for (const row of [...rowsValue(extracted.risks), ...rowsValue(extracted.reviewWarnings)]) {
        if (textValue(row.reviewStatus) === 'Resolved') continue
        terms.push({
          key: `risk:${document.id}:${firstNonBlank(row.reviewKey, row.title, row.message)}`,
          type: '关注',
          title: firstNonBlank(row.title, row.message, '待关注事项'),
          value: compactTermText(firstNonBlank(row.reason, row.recommendation, row.evidence)),
        })
      }
    }
  }

  const seen = new Set<string>()
  return terms
    .filter((term) => {
      const key = `${term.type}:${term.title}:${term.value}`
      if (seen.has(key)) return false
      seen.add(key)
      return Boolean(term.title || term.value)
    })
    .slice(0, 5)
}

function clauseTypeLabel(type: string): string {
  if (/payment/i.test(type)) return '付款'
  if (/warranty/i.test(type)) return '质保'
  if (/service/i.test(type)) return '服务'
  if (/acceptance/i.test(type)) return '验收'
  if (/delivery/i.test(type)) return '交付'
  if (/scope/i.test(type)) return '范围'
  return '条款'
}

function changeSummary(row: JsonMap): string {
  const before = textValue(row.beforeValue)
  const after = textValue(row.afterValue)
  if (before && after) return `${before} -> ${after}`
  return firstNonBlank(row.impact, row.value)
}

function compactTermText(value: string): string {
  const compact = value.replace(/\s+/g, ' ').trim()
  return compact.length > 86 ? `${compact.slice(0, 86)}...` : compact
}

function openRiskCount(project: ProjectNode): number {
  return project.bundles.reduce((sum, bundle) => {
    return (
      sum +
      bundle.documents.reduce((docSum, document) => {
        const extracted = document.row.extracted || {}
        const risks = [...rowsValue(extracted.risks), ...rowsValue(extracted.reviewWarnings)]
        return docSum + risks.filter((row) => textValue(row.reviewStatus) !== 'Resolved').length
      }, 0)
    )
  }, 0)
}

function contractTitle(bundle: BundleNode): string {
  const main = mainContractDocument(bundle)
  const mainContract = mapValue(main?.row.extracted?.contract)
  return firstNonBlank(mainContract.contractName, main?.documentName, bundle.name.replace(/合同组$/, '合同档案'), bundle.name)
}

function mainContractDocument(bundle: BundleNode): ContractDocNode | undefined {
  return bundle.documents.find((document) => document.documentType === 'MainContract') || bundle.documents[0]
}

function supplementaryDocuments(bundle: BundleNode): ContractDocNode[] {
  return sortDocuments(bundle.documents).filter((document) => supplementaryDocumentTypes.has(document.documentType))
}

function acceptanceDateOfBundle(bundle: BundleNode) {
  const acceptanceDocument = bundle.documents.find((document) => document.documentType === 'AcceptanceDocument')
  if (acceptanceDocument?.signingDate) {
    return { date: formatDateTime(acceptanceDocument.signingDate), meta: acceptanceDocument.documentName || '验收单' }
  }
  for (const document of bundle.documents) {
    const facts = rowsValue(document.row.extracted?.clauseFacts).filter((row) => {
      const text = `${textValue(row.factType)} ${textValue(row.title)} ${textValue(row.value)}`
      return text.includes('验收') || /acceptance/i.test(text)
    })
    for (const fact of facts) {
      const date = extractDate(firstNonBlank(fact.deadline, fact.value, fact.evidence))
      if (date) {
        return { date, meta: firstNonBlank(fact.title, document.documentName, '验收条款证据') }
      }
    }
  }
  return { date: '未归档', meta: '暂无验收单或验收条款证据' }
}

function extractDate(value: string): string {
  const iso = value.match(/(20\d{2})[-/.](\d{1,2})[-/.](\d{1,2})/)
  if (iso) return `${iso[1]}-${iso[2].padStart(2, '0')}-${iso[3].padStart(2, '0')}`
  const chinese = value.match(/(20\d{2})年(\d{1,2})月(\d{1,2})日/)
  if (chinese) return `${chinese[1]}-${chinese[2].padStart(2, '0')}-${chinese[3].padStart(2, '0')}`
  return ''
}

function buildBusinessHierarchy(rows: ContractExtraction[], context: BusinessContext = emptyBusinessContext): BusinessHierarchy {
  const customerMap = new Map<string, CustomerNode>()
  const projectMap = new Map<string, ProjectNode>()
  const bundleMap = new Map<string, BundleNode>()

  const ensureCustomer = (id: string, name: string, meta: Partial<CustomerNode> = {}) => {
    const customerId = firstNonBlank(id, `customer:${safeKey(name)}`)
    const customerName = firstNonBlank(name, '未识别客户')
    const existing = customerMap.get(customerId)
    if (existing) {
      existing.name = firstNonBlank(existing.name, customerName)
      existing.code = firstNonBlank(existing.code, meta.code)
      existing.owner = firstNonBlank(existing.owner, meta.owner)
      existing.description = firstNonBlank(existing.description, meta.description)
      return existing
    }
    const customer: CustomerNode = {
      id: customerId,
      name: customerName,
      code: meta.code,
      owner: meta.owner,
      description: meta.description,
      projects: [],
      bundleCount: 0,
      documentCount: 0,
      pendingRelations: 0,
      draftDocuments: 0,
      confirmedDocuments: 0,
    }
    customerMap.set(customerId, customer)
    return customer
  }

  const ensureProject = (id: string, name: string, customerId: string, customerName: string, meta: Partial<ProjectNode> = {}) => {
    const customer = ensureCustomer(customerId, customerName)
    const projectId = firstNonBlank(id, `project:${safeKey(`${customer.name}_${name}`)}`)
    const projectName = firstNonBlank(name, '未识别项目')
    const existing = projectMap.get(projectId)
    if (existing) {
      existing.name = firstNonBlank(existing.name, projectName)
      existing.code = firstNonBlank(existing.code, meta.code)
      existing.owner = firstNonBlank(existing.owner, meta.owner)
      existing.description = firstNonBlank(existing.description, meta.description)
      return existing
    }
    const project: ProjectNode = {
      id: projectId,
      name: projectName,
      code: meta.code,
      owner: meta.owner,
      description: meta.description,
      customerId: customer.id,
      customerName: customer.name,
      status: firstNonBlank(meta.status, 'Active'),
      bundles: [],
      documentCount: 0,
      pendingRelations: 0,
      draftDocuments: 0,
      confirmedDocuments: 0,
    }
    projectMap.set(projectId, project)
    customer.projects.push(project)
    return project
  }

  const ensureBundle = (
    id: string,
    name: string,
    projectId: string,
    projectName: string,
    customerId: string,
    customerName: string,
    meta: Partial<BundleNode> = {},
  ) => {
    const project = ensureProject(projectId, projectName, customerId, customerName)
    const bundleId = firstNonBlank(id, meta.primaryContractNo ? `CB_${safeKey(meta.primaryContractNo)}` : `bundle:${safeKey(`${project.id}_${name}`)}`)
    const bundleName = firstNonBlank(name, `${project.name}合同档案`)
    const existing = bundleMap.get(bundleId)
    if (existing) {
      existing.name = firstNonBlank(existing.name, bundleName)
      existing.code = firstNonBlank(existing.code, meta.code)
      existing.owner = firstNonBlank(existing.owner, meta.owner)
      existing.description = firstNonBlank(existing.description, meta.description)
      existing.primaryContractNo = firstNonBlank(existing.primaryContractNo, meta.primaryContractNo)
      existing.supplierName = firstNonBlank(existing.supplierName, meta.supplierName)
      existing.status = firstNonBlank(existing.status, meta.status)
      return existing
    }
    const bundle: BundleNode = {
      id: bundleId,
      name: bundleName,
      code: meta.code,
      owner: meta.owner,
      description: meta.description,
      primaryContractNo: textValue(meta.primaryContractNo),
      customerId: project.customerId,
      customerName: project.customerName,
      projectId: project.id,
      projectName: project.name,
      supplierName: textValue(meta.supplierName),
      status: firstNonBlank(meta.status, 'Active'),
      amount: textValue(meta.amount),
      deliveryDate: textValue(meta.deliveryDate),
      documents: [],
      relations: [],
      pendingRelations: 0,
      confirmedRelations: 0,
      draftDocuments: 0,
      confirmedDocuments: 0,
      updatedAt: textValue(meta.updatedAt),
    }
    bundleMap.set(bundleId, bundle)
    project.bundles.push(bundle)
    return bundle
  }

  normalizeBusinessContext(context).customers.forEach((customer) => {
    const name = firstNonBlank(customer.name, '未命名客户')
    ensureCustomer(firstNonBlank(customer.id, `customer:${safeKey(name)}`), name, customer)
  })

  normalizeBusinessContext(context).projects.forEach((project) => {
    const customer = customerMap.get(textValue(project.customerId))
    if (!customer) return
    const name = firstNonBlank(project.name, '未命名项目')
    ensureProject(firstNonBlank(project.id, `project:${safeKey(`${customer.name}_${name}`)}`), name, customer.id, customer.name, project)
  })

  normalizeBusinessContext(context).bundles.forEach((bundle) => {
    const project = projectMap.get(textValue(bundle.projectId))
    if (!project) return
    const name = firstNonBlank(bundle.name, `${project.name}合同档案`)
    ensureBundle(
      firstNonBlank(bundle.id, textValue(bundle.primaryContractNo) ? `CB_${safeKey(textValue(bundle.primaryContractNo))}` : ''),
      name,
      project.id,
      project.name,
      project.customerId,
      project.customerName,
      {
        ...bundle,
        primaryContractNo: textValue(bundle.primaryContractNo),
        supplierName: textValue(bundle.supplierName),
      },
    )
  })

  for (const row of rows) {
    const extracted = row.extracted || {}
    const bundle = mapValue(extracted.bundle)
    const document = mapValue(extracted.document)
    const contract = mapValue(extracted.contract)
    const customerName = firstNonBlank(bundle.customerName, document.customerName, contract.buyerName, '未识别客户')
    const projectName = firstNonBlank(bundle.projectName, document.projectName, contract.projectName, '未识别项目')
    const bundleId = firstNonBlank(bundle.bundleId, document.bundleId, `CB_${safeKey(`${customerName}_${projectName}`)}`)
    const customerId = `customer:${safeKey(customerName)}`
    const projectId = `project:${safeKey(`${customerName}_${projectName}`)}`

    const bundleNode =
      bundleMap.get(bundleId) ||
      ensureBundle(bundleId, firstNonBlank(bundle.bundleName, `${projectName}合同档案`), projectId, projectName, customerId, customerName, {
        primaryContractNo: firstNonBlank(bundle.primaryContractNo, document.primaryContractNo, contract.originalContractNo, contract.contractId),
        supplierName: firstNonBlank(document.supplierName, contract.supplierName),
        status: firstNonBlank(bundle.currentStatus, 'Active'),
        amount: firstNonBlank(bundle.totalEffectiveAmount, contract.totalTaxIncludedAmount),
        deliveryDate: firstNonBlank(bundle.effectiveDeliveryDate, contract.promisedDeliveryDate),
        updatedAt: textValue(row.updatedAt || row.uploadedAt),
      })
    if (!bundleNode) continue
    bundleNode.primaryContractNo = firstNonBlank(bundleNode.primaryContractNo, bundle.primaryContractNo, document.primaryContractNo, contract.originalContractNo, contract.contractId)
    bundleNode.supplierName = firstNonBlank(bundleNode.supplierName, document.supplierName, contract.supplierName)
    bundleNode.amount = firstNonBlank(bundleNode.amount, bundle.totalEffectiveAmount, contract.totalTaxIncludedAmount)
    bundleNode.deliveryDate = firstNonBlank(bundleNode.deliveryDate, bundle.effectiveDeliveryDate, contract.promisedDeliveryDate)
    const doc: ContractDocNode = {
      id: row.id,
      fileName: row.fileName || row.id,
      status: row.status || textValue(document.status) || '-',
      documentType: textValue(document.documentType),
      documentName: firstNonBlank(document.documentName, contract.contractName, row.fileName),
      contractNo: firstNonBlank(document.contractNo, contract.contractId),
      originalContractNo: textValue(document.originalContractNo || contract.originalContractNo),
      supplierName: firstNonBlank(document.supplierName, contract.supplierName),
      signingDate: textValue(document.signingDate || contract.signingDate),
      updatedAt: textValue(row.updatedAt || row.uploadedAt),
      row,
    }
    bundleNode.documents.push(doc)
    bundleNode.updatedAt = latestDate(bundleNode.updatedAt, doc.updatedAt)
    bundleNode.supplierName = firstNonBlank(bundleNode.supplierName, doc.supplierName)
    bundleNode.draftDocuments += row.status === 'Draft' ? 1 : 0
    bundleNode.confirmedDocuments += row.status === 'Confirmed' ? 1 : 0

    for (const relation of uniqueRelations(row)) {
      if (!bundleNode.relations.some((item) => textValue(item.relationId) === textValue(relation.relationId))) {
        bundleNode.relations.push(relation)
      }
    }
  }

  for (const bundle of bundleMap.values()) {
    applyEffectiveBundleValues(bundle)
    bundle.pendingRelations = bundle.relations.filter((relation) => textValue(relation.status) === 'Candidate').length
    bundle.confirmedRelations = bundle.relations.filter((relation) => textValue(relation.status) === 'Confirmed').length
  }

  for (const project of projectMap.values()) {
    project.bundles.sort((a, b) => a.name.localeCompare(b.name, 'zh-Hans-CN'))
    project.documentCount = project.bundles.reduce((sum, bundle) => sum + bundle.documents.length, 0)
    project.pendingRelations = project.bundles.reduce((sum, bundle) => sum + bundle.pendingRelations, 0)
    project.draftDocuments = project.bundles.reduce((sum, bundle) => sum + bundle.draftDocuments, 0)
    project.confirmedDocuments = project.bundles.reduce((sum, bundle) => sum + bundle.confirmedDocuments, 0)
  }

  for (const customer of customerMap.values()) {
    customer.projects.sort((a, b) => a.name.localeCompare(b.name, 'zh-Hans-CN'))
    customer.bundleCount = customer.projects.reduce((sum, project) => sum + project.bundles.length, 0)
    customer.documentCount = customer.projects.reduce((sum, project) => sum + project.documentCount, 0)
    customer.pendingRelations = customer.projects.reduce((sum, project) => sum + project.pendingRelations, 0)
    customer.draftDocuments = customer.projects.reduce((sum, project) => sum + project.draftDocuments, 0)
    customer.confirmedDocuments = customer.projects.reduce((sum, project) => sum + project.confirmedDocuments, 0)
  }

  const customers = Array.from(customerMap.values()).sort((a, b) => a.name.localeCompare(b.name, 'zh-Hans-CN'))
  const projects = Array.from(projectMap.values()).sort((a, b) => a.name.localeCompare(b.name, 'zh-Hans-CN'))
  const bundles = Array.from(bundleMap.values()).sort((a, b) => a.name.localeCompare(b.name, 'zh-Hans-CN'))

  return {
    customers,
    projects,
    bundles,
    documentCount: rows.length,
    pendingRelations: bundles.reduce((sum, bundle) => sum + bundle.pendingRelations, 0),
    draftDocuments: bundles.reduce((sum, bundle) => sum + bundle.draftDocuments, 0),
    confirmedDocuments: bundles.reduce((sum, bundle) => sum + bundle.confirmedDocuments, 0),
  }
}

function filterHierarchy(hierarchy: BusinessHierarchy, searchText: string): BusinessHierarchy {
  const query = searchText.trim().toLowerCase()
  if (!query) return hierarchy

  const customers = hierarchy.customers
    .map((customer) => {
      const customerMatch = includesQuery(customer.name, query)
      const projects = customer.projects
        .map((project) => {
          const projectMatch = includesQuery(project.name, query)
          const bundles = project.bundles.filter((bundle) => customerMatch || projectMatch || bundleMatches(bundle, query))
          if (!customerMatch && !projectMatch && bundles.length === 0) return null
          return summarizeProject({ ...project, bundles })
        })
        .filter((project): project is ProjectNode => Boolean(project))
      if (!customerMatch && projects.length === 0) return null
      return summarizeCustomer({ ...customer, projects })
    })
    .filter((customer): customer is CustomerNode => Boolean(customer))

  const projects = customers.flatMap((customer) => customer.projects)
  const bundles = projects.flatMap((project) => project.bundles)
  return {
    customers,
    projects,
    bundles,
    documentCount: bundles.reduce((sum, bundle) => sum + bundle.documents.length, 0),
    pendingRelations: bundles.reduce((sum, bundle) => sum + bundle.pendingRelations, 0),
    draftDocuments: bundles.reduce((sum, bundle) => sum + bundle.draftDocuments, 0),
    confirmedDocuments: bundles.reduce((sum, bundle) => sum + bundle.confirmedDocuments, 0),
  }
}

function summarizeProject(project: ProjectNode): ProjectNode {
  return {
    ...project,
    documentCount: project.bundles.reduce((sum, bundle) => sum + bundle.documents.length, 0),
    pendingRelations: project.bundles.reduce((sum, bundle) => sum + bundle.pendingRelations, 0),
    draftDocuments: project.bundles.reduce((sum, bundle) => sum + bundle.draftDocuments, 0),
    confirmedDocuments: project.bundles.reduce((sum, bundle) => sum + bundle.confirmedDocuments, 0),
  }
}

function summarizeCustomer(customer: CustomerNode): CustomerNode {
  return {
    ...customer,
    bundleCount: customer.projects.reduce((sum, project) => sum + project.bundles.length, 0),
    documentCount: customer.projects.reduce((sum, project) => sum + project.documentCount, 0),
    pendingRelations: customer.projects.reduce((sum, project) => sum + project.pendingRelations, 0),
    draftDocuments: customer.projects.reduce((sum, project) => sum + project.draftDocuments, 0),
    confirmedDocuments: customer.projects.reduce((sum, project) => sum + project.confirmedDocuments, 0),
  }
}

function bundleMatches(bundle: BundleNode, query: string): boolean {
  return [
    bundle.name,
    bundle.primaryContractNo,
    bundle.customerName,
    bundle.projectName,
    bundle.supplierName,
    ...bundle.documents.flatMap((document) => [document.fileName, document.documentName, document.contractNo]),
  ].some((value) => includesQuery(value, query))
}

function includesQuery(value: string, query: string): boolean {
  return value.toLowerCase().includes(query)
}

function resolveSelection(hierarchy: BusinessHierarchy, selection: Selection | null): SelectedEntity | null {
  if (!selection) return null
  if (selection.kind === 'customer') {
    const customer = hierarchy.customers.find((item) => item.id === selection.id)
    return customer ? { kind: 'customer', customer } : null
  }
  if (selection.kind === 'project') {
    const project = hierarchy.projects.find((item) => item.id === selection.id)
    const customer = project ? hierarchy.customers.find((item) => item.id === project.customerId) : undefined
    return project ? { kind: 'project', customer, project } : null
  }
  const bundle = hierarchy.bundles.find((item) => item.id === selection.id)
  const project = bundle ? hierarchy.projects.find((item) => item.id === bundle.projectId) : undefined
  const customer = bundle ? hierarchy.customers.find((item) => item.id === bundle.customerId) : undefined
  return bundle ? { kind: 'bundle', customer, project, bundle } : null
}

function selectionExists(hierarchy: BusinessHierarchy, selection: Selection): boolean {
  if (selection.kind === 'customer') return hierarchy.customers.some((item) => item.id === selection.id)
  if (selection.kind === 'project') return hierarchy.projects.some((item) => item.id === selection.id)
  return hierarchy.bundles.some((item) => item.id === selection.id)
}

function uniqueRelations(row: ContractExtraction): JsonMap[] {
  const rows = [...rowsValue(row.relations), ...rowsValue(row.relationCandidates)]
  const unique = new Map<string, JsonMap>()
  for (const relation of rows) {
    const id = textValue(relation.relationId)
    if (!id) continue
    const existing = unique.get(id)
    if (!existing || textValue(relation.status) === 'Confirmed') {
      unique.set(id, relation)
    }
  }
  return Array.from(unique.values())
}

function sortDocuments(rows: ContractDocNode[]): ContractDocNode[] {
  const order: Record<string, number> = {
    MainContract: 10,
    SupplementalAgreement: 20,
    ChangeAgreement: 20,
    AcceptanceDocument: 30,
    ServiceAgreement: 40,
    TechnicalAgreement: 50,
    Other: 90,
  }
  return [...rows].sort((a, b) => {
    const byType = (order[a.documentType] || 99) - (order[b.documentType] || 99)
    if (byType !== 0) return byType
    return a.fileName.localeCompare(b.fileName, 'zh-Hans-CN')
  })
}

function applyEffectiveBundleValues(bundle: BundleNode) {
  let amount = { value: bundle.amount, score: 0 }
  let deliveryDate = { value: bundle.deliveryDate, score: 0 }
  for (const document of bundle.documents) {
    const extracted = document.row.extracted || {}
    const bundleData = mapValue(extracted.bundle)
    const contract = mapValue(extracted.contract)
    const score = effectiveValueScore(document)
    const nextAmount = firstNonBlank(bundleData.totalEffectiveAmount, contract.totalTaxIncludedAmount)
    const nextDelivery = firstNonBlank(bundleData.effectiveDeliveryDate, contract.promisedDeliveryDate)
    if (nextAmount && score >= amount.score) {
      amount = { value: nextAmount, score }
    }
    if (nextDelivery && score >= deliveryDate.score) {
      deliveryDate = { value: nextDelivery, score }
    }
  }
  bundle.amount = amount.value
  bundle.deliveryDate = deliveryDate.value
}

function effectiveValueScore(document: ContractDocNode): number {
  const confirmedBoost = document.status === 'Confirmed' ? 1000 : 0
  const typeScore: Record<string, number> = {
    ChangeAgreement: 320,
    SupplementalAgreement: 300,
    MainContract: 120,
    TechnicalAgreement: 80,
    ServiceAgreement: 50,
    AcceptanceDocument: 40,
  }
  return confirmedBoost + (typeScore[document.documentType] || 10)
}

function mapValue(value: unknown): JsonMap {
  return value && typeof value === 'object' && !Array.isArray(value) ? (value as JsonMap) : {}
}

function rowsValue(value: unknown): JsonMap[] {
  return Array.isArray(value) ? value.filter((item): item is JsonMap => item && typeof item === 'object' && !Array.isArray(item)) : []
}

function textValue(value: unknown): string {
  if (typeof value === 'string') return value
  if (value === null || value === undefined) return ''
  return String(value)
}

function firstNonBlank(...values: unknown[]): string {
  for (const value of values) {
    const text = textValue(value).trim()
    if (text) return text
  }
  return ''
}

function safeKey(value: string): string {
  return value
    .trim()
    .replace(/\s+/g, '_')
    .replace(/[^\p{L}\p{N}_-]+/gu, '_')
    .replace(/_+/g, '_')
    .replace(/^_+|_+$/g, '')
    || 'unknown'
}

function latestDate(current: string, next: string): string {
  if (!current) return next
  if (!next) return current
  return next > current ? next : current
}

function formatMoney(value: string): string {
  const numeric = Number(String(value || '').replace(/,/g, ''))
  if (!Number.isFinite(numeric) || numeric === 0) return value || '-'
  if (Math.abs(numeric) >= 10000) return `${(numeric / 10000).toFixed(2)} 万`
  return numeric.toLocaleString('zh-CN')
}

function formatDateTime(value: string): string {
  if (!value) return '-'
  const normalized = value.replace('T', ' ').replace(/\.\d+/, '')
  if (/^\d{4}-\d{2}-\d{2}$/.test(normalized)) return normalized
  return normalized.slice(0, 16)
}
