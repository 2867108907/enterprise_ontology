import {
  ApartmentOutlined,
  BulbOutlined,
  CheckCircleOutlined,
  CloudSyncOutlined,
  DeleteOutlined,
  FileSearchOutlined,
  InboxOutlined,
  LinkOutlined,
  ReloadOutlined,
  SaveOutlined,
  SettingOutlined,
  StopOutlined,
  UndoOutlined,
  WarningOutlined,
} from '@ant-design/icons'
import { Alert, Button, Card, Descriptions, Drawer, Form, Input, Popconfirm, Space, Spin, Table, Tabs, Tag, Typography, Upload, message } from 'antd'
import { useEffect, useMemo, useState } from 'react'
import { api } from '../api/client'
import type { BusinessContext, ContractExtraction, JsonMap } from '../types'

type FieldSpec = readonly [name: string, label: string]

const mainContractFields: FieldSpec[] = [
  ['contractId', '合同编号'],
  ['contractName', '合同名称'],
  ['projectName', '项目名称'],
  ['signingDate', '签署日期'],
  ['buyerName', '甲方'],
  ['supplierName', '乙方'],
  ['totalTaxIncludedAmount', '含税总额'],
  ['totalUntaxedAmount', '未税总额'],
  ['taxRate', '税率'],
  ['promisedDeliveryDate', '约定交付'],
  ['warrantyMonths', '质保月数'],
  ['supplierBankAccount', '收款账号'],
  ['supplierBankName', '开户行'],
]

const amendmentContractFields: FieldSpec[] = [
  ['contractId', '协议编号'],
  ['originalContractNo', '关联主合同号'],
  ['contractName', '协议名称'],
  ['signingDate', '签署日期'],
  ['projectName', '项目名称'],
  ['buyerName', '甲方'],
  ['supplierName', '乙方'],
  ['totalTaxIncludedAmount', '变更后含税总额'],
  ['totalUntaxedAmount', '变更后未税总额'],
  ['taxRate', '适用税率'],
  ['promisedDeliveryDate', '变更后交付'],
  ['warrantyMonths', '变更后质保月数'],
]

const technicalAgreementFields: FieldSpec[] = [
  ['contractId', '文件编号'],
  ['originalContractNo', '关联主合同号'],
  ['contractName', '文件名称'],
  ['projectName', '项目名称'],
  ['signingDate', '签署日期'],
  ['buyerName', '甲方'],
  ['supplierName', '乙方'],
]

const acceptanceDocumentFields: FieldSpec[] = [
  ['contractId', '验收单号'],
  ['originalContractNo', '关联合同号'],
  ['contractName', '验收名称'],
  ['projectName', '项目名称'],
  ['signingDate', '验收日期'],
  ['buyerName', '甲方'],
  ['supplierName', '乙方'],
  ['promisedDeliveryDate', '交付日期'],
]

const documentTypeLabels: Record<string, string> = {
  MainContract: '主合同',
  TechnicalAgreement: '技术协议',
  SupplementalAgreement: '补充协议',
  ChangeAgreement: '变更协议',
  AcceptanceDocument: '验收单',
  ServiceAgreement: '售后/维保',
}

const relationTypeLabels: Record<string, string> = {
  amends: '修改/补充',
  accepts: '验收',
  extendsServiceOf: '延续服务',
  definesTechnicalScopeOf: '定义技术范围',
}

const documentChainOrder: Record<string, number> = {
  MainContract: 10,
  SupplementalAgreement: 20,
  ChangeAgreement: 20,
  AcceptanceDocument: 30,
  ServiceAgreement: 40,
  TechnicalAgreement: 50,
  Other: 90,
}

const businessObjectTypeLabels: Record<string, string> = {
  ProductModule: '产品模块',
  Project: '项目',
  Customer: '客户',
  Contract: '合同',
}

const CONTRACT_UPLOAD_MAX_BYTES = 50 * 1024 * 1024
const CONTRACT_UPLOAD_MAX_LABEL = '50MB'

interface ContractIntakeViewProps {
  navigationContext?: JsonMap | null
}

const emptyBusinessContext: BusinessContext = {
  customers: [],
  projects: [],
  bundles: [],
}

export function ContractIntakeView({ navigationContext }: ContractIntakeViewProps) {
  const [items, setItems] = useState<ContractExtraction[]>([])
  const [selected, setSelected] = useState<ContractExtraction | null>(null)
  const incomingBundleId = textValue(navigationContext?.bundleId)
  const [selectedBundleId, setSelectedBundleId] = useState(incomingBundleId)
  const [businessContext, setBusinessContext] = useState<BusinessContext>(emptyBusinessContext)
  const [schema, setSchema] = useState<JsonMap | null>(null)
  const [schemaText, setSchemaText] = useState('')
  const [schemaOpen, setSchemaOpen] = useState(false)
  const [loading, setLoading] = useState(false)
  const [refreshing, setRefreshing] = useState(false)
  const [uploading, setUploading] = useState(false)
  const [uploadingFileName, setUploadingFileName] = useState('')
  const [runningIntelligenceId, setRunningIntelligenceId] = useState<string | null>(null)
  const [reviewResolvingKey, setReviewResolvingKey] = useState<string | null>(null)
  const [bundleSearch, setBundleSearch] = useState('')
  const [form] = Form.useForm()

  useEffect(() => {
    void refresh()
  }, [navigationContext])

  useEffect(() => {
    if (incomingBundleId) {
      setSelectedBundleId(incomingBundleId)
    }
  }, [incomingBundleId])

  useEffect(() => {
    const smartValues = smartCoreValues(rowsValue(selected?.extracted?.smartCoreFields || selected?.llmExtraction?.smartCoreFields))
    form.setFieldsValue({ ...smartValues, ...(selected?.extracted?.contract || {}) })
  }, [form, selected])

  async function refresh(nextId?: string) {
    const hasVisibleData = items.length > 0 || Boolean(selected)
    setLoading(!hasVisibleData)
    setRefreshing(hasVisibleData)
    try {
      const [rows, nextSchema, context] = await Promise.all([api.contractExtractions(), api.contractSchema(), api.businessContext()])
      setItems(rows)
      setSchema(nextSchema)
      setSchemaText(JSON.stringify(nextSchema, null, 2))
      const nextContext = normalizeBusinessContext(context)
      setBusinessContext(nextContext)
      const targetBundleId = preferredBundleId(rows, nextContext, navigationContext, selectedBundleId)
      const next =
        rows.find((row) => row.id === nextId) ||
        (targetBundleId ? sortDocumentChain(rows.filter((row) => bundleIdOf(row) === targetBundleId))[0] : undefined) ||
        rows[0] ||
        null
      setSelected(next)
      setSelectedBundleId(targetBundleId || bundleIdOf(next))
    } catch (error) {
      message.error(error instanceof Error ? error.message : '合同数据加载失败')
    } finally {
      setLoading(false)
      setRefreshing(false)
    }
  }

  async function upload(file: File) {
    setUploading(true)
    setUploadingFileName(file.name)
    try {
      const result = await api.uploadContract(file)
      const patched = await assignUploadedContractToContextBundle(result, selectedBundleId, businessContext)
      message.success('合同已生成规则抽取草稿，可按需智能重析')
      await refresh(patched.id)
    } catch (error) {
      message.error(error instanceof Error ? error.message : '合同上传失败')
    } finally {
      setUploading(false)
      setUploadingFileName('')
    }
  }

  async function saveDraft() {
    if (!selected) return
    const values = await form.validateFields()
    const extracted = { ...(selected.extracted || {}), contract: { ...(selected.extracted?.contract || {}), ...values } }
    const result = await api.updateContractExtraction(selected.id, { extracted })
    message.success('合同修改已保存')
    await refresh(result.id)
  }

  async function confirmAndSync() {
    if (!selected) return
    const values = await form.validateFields()
    const extracted = { ...(selected.extracted || {}), contract: { ...(selected.extracted?.contract || {}), ...values } }
    const wasConfirmed = selected.status === 'Confirmed'
    const result = await api.confirmContractExtraction(selected.id, { extracted })
    message.success(wasConfirmed ? '合同事实已更新，等待发布中心发布' : '合同草稿已确认，等待发布中心发布')
    await refresh(result.id)
  }

  async function confirmRelation(relationId: string) {
    await api.confirmContractRelation(relationId)
    message.success('合同文件关系已确认，等待发布中心发布')
    await refresh(selected?.id)
  }

  async function rejectRelation(relationId: string) {
    await api.rejectContractRelation(relationId)
    message.success('候选关系已驳回')
    await refresh(selected?.id)
  }

  async function resolveReviewItem(row: JsonMap) {
    if (!selected) return
    const reviewKey = reviewKeyOf(row)
    setReviewResolvingKey(reviewKey)
    try {
      const result = await api.resolveContractReviewItem(selected.id, {
        reviewKey,
        code: textValue(row.code || row.riskType || row.type),
        message: textValue(row.message || row.title || row.reason || row.recommendation),
        evidence: textValue(row.evidence),
      })
      message.success('复核项已处理')
      await refresh(result.id)
    } catch (error) {
      message.error(error instanceof Error ? error.message : '复核项处理失败')
    } finally {
      setReviewResolvingKey((current) => (current === reviewKey ? null : current))
    }
  }

  async function reopenReviewItem(row: JsonMap) {
    if (!selected) return
    const reviewKey = reviewKeyOf(row)
    setReviewResolvingKey(reviewKey)
    try {
      const result = await api.reopenContractReviewItem(selected.id, {
        reviewKey,
        code: textValue(row.code || row.riskType || row.type),
        message: textValue(row.message || row.title || row.reason || row.recommendation),
        evidence: textValue(row.evidence),
      })
      message.success('复核处理已撤回')
      await refresh(result.id)
    } catch (error) {
      message.error(error instanceof Error ? error.message : '撤回复核处理失败')
    } finally {
      setReviewResolvingKey((current) => (current === reviewKey ? null : current))
    }
  }

  async function refreshIntelligence() {
    if (!selected) return
    const id = selected.id
    setRunningIntelligenceId(id)
    try {
      const result = await api.refreshContractIntelligence(id)
      message.success('智能解析已刷新')
      await refresh(result.id)
    } catch (error) {
      message.error(error instanceof Error ? error.message : '智能解析失败')
    } finally {
      setRunningIntelligenceId((current) => (current === id ? null : current))
    }
  }

  async function cancelIntelligence() {
    if (!selected) return
    const id = selected.id
    try {
      await api.cancelContractIntelligence(id)
      message.success('已终止智能解析')
      setRunningIntelligenceId((current) => (current === id ? null : current))
      await refresh(id)
    } catch (error) {
      message.error(error instanceof Error ? error.message : '终止智能解析失败')
    }
  }

  async function deleteExtraction(id: string) {
    const deletingSelected = selected?.id === id
    try {
      await api.deleteContractExtraction(id)
      message.success('合同草稿已删除')
      await refresh(deletingSelected ? undefined : selected?.id)
    } catch (error) {
      message.error(error instanceof Error ? error.message : '删除合同草稿失败')
    }
  }

  async function saveSchema() {
    try {
      const parsed = JSON.parse(schemaText) as JsonMap
      const next = await api.updateContractSchema(parsed)
      setSchema(next)
      setSchemaText(JSON.stringify(next, null, 2))
      setSchemaOpen(false)
      message.success('抽取 Schema 已保存')
    } catch (error) {
      message.error(error instanceof Error ? error.message : 'Schema 保存失败')
    }
  }

  const contract = selected?.extracted?.contract || {}
  const document = selected?.extracted?.document || {}
  const bundle = selected?.extracted?.bundle || {}
  const intelligence = selected?.llmExtraction || {}
  const intelligenceStatus = textValue(intelligence.status)
  const isIntelligenceRunning = Boolean(selected && runningIntelligenceId === selected.id) || intelligenceStatus === 'Running'
  const intelligentDocument = mapValue(intelligence.document)
  const changeRows = rowsValue(selected?.extracted?.changeEvents || intelligence.changeEvents)
  const clauseRows = rowsValue(selected?.extracted?.clauseFacts || intelligence.clauseFacts)
  const riskRows = rowsValue(selected?.extracted?.risks || intelligence.risks)
  const warningRows = rowsValue(selected?.extracted?.reviewWarnings || intelligence.reviewWarnings)
  const reviewResolutionRows = rowsValue(selected?.extracted?.reviewResolutions)
  const smartCoreRows = rowsValue(selected?.extracted?.smartCoreFields || intelligence.smartCoreFields)
  const smartCoreMeta = smartCoreFieldMap(smartCoreRows)
  const businessLinkRows = selected?.links || []
  const verification = mapValue(selected?.extracted?.verification)
  const verificationChecks = rowsValue(verification.checks)
  const bundleRows = useMemo(() => bundleGroups(items, businessContext), [businessContext, items])
  const filteredBundleRows = useMemo(() => filterBundleRows(bundleRows, bundleSearch), [bundleRows, bundleSearch])
  const selectedBundleRow = useMemo(
    () => bundleRows.find((row) => textValue(row.bundleId) === selectedBundleId) || null,
    [bundleRows, selectedBundleId],
  )
  const activeBundleRows = useMemo(
    () => items.filter((item) => bundleIdOf(item) === selectedBundleId),
    [items, selectedBundleId],
  )
  const relationRows = useMemo(() => uniqueRelations(selected), [selected])
  const activeDocuments = useMemo(
    () => sortDocumentChain(selectedBundleId ? activeBundleRows : items),
    [activeBundleRows, items, selectedBundleId],
  )
  const runningBackendItem = useMemo(() => items.find((item) => textValue(item.llmExtraction?.status) === 'Running') || null, [items])
  const runningIntelligenceItem = useMemo(
    () => items.find((item) => item.id === runningIntelligenceId) || runningBackendItem,
    [items, runningBackendItem, runningIntelligenceId],
  )
  const uploadStatusVisible = uploading || Boolean(runningIntelligenceItem)
  const uploadStatusFileName = uploading ? uploadingFileName : runningIntelligenceItem?.fileName || ''
  const totalPendingReviewCount = useMemo(() => items.reduce((sum, item) => sum + pendingReviewCountForItem(item), 0), [items])

  useEffect(() => {
    if (!runningIntelligenceItem) return undefined
    const timer = window.setInterval(() => {
      void refresh(selected?.id)
    }, 4000)
    return () => window.clearInterval(timer)
  }, [runningIntelligenceItem, selected?.id])

  useEffect(() => {
    if (!bundleSearch.trim() || filteredBundleRows.length === 0) return
    if (filteredBundleRows.some((row) => textValue(row.bundleId) === selectedBundleId)) return
    const next = filteredBundleRows[0]
    selectBundle(textValue(next.bundleId), next)
  }, [bundleSearch, filteredBundleRows, selectedBundleId, items])

  function selectBundle(bundleId: string, row?: JsonMap & { first?: ContractExtraction }) {
    const documents = sortDocumentChain(items.filter((item) => bundleIdOf(item) === bundleId))
    setSelectedBundleId(bundleId)
    setSelected(documents[0] || row?.first || null)
  }

  const failedChecks = verificationChecks.filter((row) => textValue(row.status) === 'Failed' && !isReviewResolved(row)).length
  const warningChecks = verificationChecks.filter((row) => textValue(row.status) === 'Warning' && !isReviewResolved(row)).length
  const passedChecks = verificationChecks.filter((row) => textValue(row.status) === 'Passed').length
  const effectiveAmount = textValue(bundle.totalEffectiveAmount || contract.totalTaxIncludedAmount)
  const effectiveDelivery = textValue(bundle.effectiveDeliveryDate || contract.promisedDeliveryDate)
  const effectiveWarranty = textValue(contract.warrantyMonths)
  const openRiskRows = riskRows.filter((row) => !isReviewResolved(row))
  const openWarningRows = warningRows.filter((row) => !isReviewResolved(row))
  const pendingReviewCount = openRiskRows.length + openWarningRows.length + failedChecks + warningChecks
  const resolvedReviewCount = Number(verification.resolvedReviewCount || reviewResolutionRows.length || 0)
  const evidenceRows = evidenceIndex(changeRows, clauseRows, verificationChecks, riskRows, warningRows)
  const coreFieldConfig = coreFieldConfigForDocument(textValue(document.documentType), smartCoreRows)
  const coreImpactRows = coreImpactRowsForDocument(textValue(document.documentType), document, intelligentDocument, changeRows, riskRows, warningRows)
  const summaryItems = useMemo(
    () => [
      { key: 'id', label: '草稿', children: selected?.id || '-' },
      { key: 'status', label: '状态', children: selected ? <StatusTag status={selected.status} /> : '-' },
      { key: 'file', label: '文件', children: selected?.fileName || '-' },
      { key: 'documentType', label: '文件类型', children: <DocumentTypeTag type={textValue(document.documentType)} /> },
      { key: 'bundle', label: '合同档案', children: textValue(bundle.bundleName).replace(/合同组$/, '合同档案') || '-' },
      { key: 'schema', label: 'Schema', children: selected?.schemaVersion || String(schema?.version || '-') },
    ],
    [bundle.bundleName, document.documentType, schema?.version, selected],
  )

  return (
    <div className="contract-intake">
      <Card className="surface-card contract-command">
        <div className="contract-command-grid">
          <div className="contract-bundle-summary">
            <span className="command-eyebrow">Contract Intake</span>
            <Typography.Title level={3}>合同接入</Typography.Title>
            <Space className="command-status-strip" wrap>
              <Tag>{bundleRows.length} 个合同档案</Tag>
              <Tag>{items.length} 份文件</Tag>
              <Tag color={totalPendingReviewCount > 0 ? 'warning' : 'success'}>{totalPendingReviewCount} 个待复核</Tag>
            </Space>
            <div className="contract-command-snapshot">
              <span>当前档案</span>
              <strong title={contractBundleDisplayName(selectedBundleRow)}>
                {contractBundleDisplayName(selectedBundleRow) || '请选择合同档案'}
              </strong>
              <small>
                {selectedBundleRow
                  ? `${textValue(selectedBundleRow.projectName || selectedBundleRow.customerName) || '未绑定业务对象'} · ${Number(selectedBundleRow.documentCount || 0)} 份文件`
                  : '上传或选择左侧合同档案后开始复核'}
              </small>
            </div>
          </div>
          <div className="contract-upload-cell">
            <Upload.Dragger
              className="contract-uploader compact"
              accept=".pdf,.txt,.text"
              maxCount={1}
              showUploadList={false}
              beforeUpload={(file) => {
                if (file.size > CONTRACT_UPLOAD_MAX_BYTES) {
                  message.error(`合同文件超过上传限制：单个文件最大 ${CONTRACT_UPLOAD_MAX_LABEL}`)
                  return Upload.LIST_IGNORE
                }
                void upload(file as File)
                return false
              }}
              disabled={uploading}
            >
              <p className="ant-upload-drag-icon">
                <InboxOutlined />
              </p>
              <p className="ant-upload-text">上传合同文件</p>
              <p className="ant-upload-hint">PDF / TXT · {CONTRACT_UPLOAD_MAX_LABEL}</p>
            </Upload.Dragger>
            <div className={`contract-upload-status ${uploadStatusVisible ? 'active' : ''}`} aria-live="polite" aria-hidden={!uploadStatusVisible}>
              {uploadStatusVisible && (
                <>
                  <Spin size="small" />
                  <span>解析中</span>
                  {uploadStatusFileName && <small>{uploadStatusFileName}</small>}
                </>
              )}
            </div>
          </div>
          <div className="contract-command-actions">
            <span className="command-action-label">接入配置</span>
            <Button icon={<SettingOutlined />} onClick={() => setSchemaOpen(true)}>
              抽取 Schema
            </Button>
            <Button icon={<CloudSyncOutlined />} onClick={() => api.syncContracts().then(() => message.success('合同事实已准备，发布后进入正式图谱'))}>
              准备发布
            </Button>
          </div>
        </div>
      </Card>

      <div className="contract-review-layout">
        <div className="contract-rail">
          <Card
            title={
              <Space size={8}>
                <span>合同档案</span>
                {refreshing && !loading && (
                  <span className="contract-inline-refresh">
                    <Spin size="small" />
                    <span>刷新中</span>
                  </span>
                )}
              </Space>
            }
            className="surface-card"
          >
            <div className="contract-rail-stack">
              <Input.Search
                allowClear
                className="contract-bundle-search"
                size="middle"
                placeholder="搜索合同、项目、客户、合同号"
                value={bundleSearch}
                onChange={(event) => setBundleSearch(event.target.value)}
              />
              <div className="contract-bundle-ledger">
                {loading ? (
                  <div className="contract-rail-empty">
                    <Spin size="small" />
                    <span>加载合同档案</span>
                  </div>
                ) : filteredBundleRows.length ? (
                  filteredBundleRows.map((row) => {
                    const bundleId = textValue(row.bundleId)
                    const documentCount = Number(row.documentCount || 0)
                    const pendingCount = Number(row.pendingReviewCount || 0)
                    return (
                      <button
                        key={bundleId}
                        type="button"
                        className={bundleId === selectedBundleId ? 'contract-bundle-card active' : 'contract-bundle-card'}
                        onClick={() => {
                          selectBundle(bundleId, row)
                        }}
                      >
                        <span className="contract-bundle-card-main">
                          <strong title={contractBundleDisplayName(row)}>{contractBundleDisplayName(row) || '未归组合约'}</strong>
                          <small title={textValue(row.projectName || row.customerName)}>
                            {textValue(row.projectName || row.customerName) || '未绑定业务对象'}
                          </small>
                          <span className="contract-bundle-card-sub">
                            <span>{textValue(row.primaryContractNo) || '无主合同号'}</span>
                            <span>{documentTypeSummary(row)}</span>
                          </span>
                        </span>
                        <small className="contract-bundle-card-side">
                          <em>{documentCount}</em>
                          <b className={pendingCount > 0 ? 'warn' : ''}>{pendingCount > 0 ? `${pendingCount} 待复核` : '完成'}</b>
                        </small>
                      </button>
                    )
                  })
                ) : (
                  <div className="contract-rail-empty">没有匹配的合同档案</div>
                )}
              </div>
            </div>
          </Card>

          <Card title="文件链" className="surface-card contract-chain-card">
            <div className="contract-document-chain">
              {activeDocuments.length ? (
                activeDocuments.map((row, index) => {
                  const rowDocument = row.extracted?.document || {}
                  const rowContract = row.extracted?.contract || {}
                  return (
                    <div
                      key={row.id}
                      role="button"
                      tabIndex={0}
                      className={row.id === selected?.id ? 'contract-document-node active' : 'contract-document-node'}
                      onClick={() => {
                        setSelectedBundleId(bundleIdOf(row))
                        setSelected(row)
                      }}
                      onKeyDown={(event) => {
                        if (event.key === 'Enter' || event.key === ' ') {
                          event.preventDefault()
                          setSelectedBundleId(bundleIdOf(row))
                          setSelected(row)
                        }
                      }}
                    >
                      <span className="contract-document-index">{index + 1}</span>
                      <span className="contract-document-main">
                        <span>
                          <DocumentTypeTag type={textValue(rowDocument.documentType)} />
                          <StatusTag status={row.status} />
                          <PublishStatusTag status={textValue(row.publishStatus)} />
                        </span>
                        <strong title={textValue(rowDocument.documentName || rowContract.contractName || row.fileName)}>
                          {textValue(rowDocument.documentName || rowContract.contractName || row.fileName) || '-'}
                        </strong>
                        <small>{textValue(rowDocument.contractNo || rowDocument.originalContractNo || rowContract.contractId) || '-'}</small>
                      </span>
                      <Popconfirm
                        title={row.status === 'Confirmed' ? '删除已确认合同' : '删除合同草稿'}
                        description={row.status === 'Confirmed' ? '会删除抽取记录及上传文件，并在下一次发布后影响正式图谱。' : '只删除该草稿及上传文件，不会影响正式图谱。'}
                        onConfirm={(event) => {
                          event?.stopPropagation()
                          void deleteExtraction(row.id)
                        }}
                        onCancel={(event) => event?.stopPropagation()}
                      >
                        <Button
                          size="small"
                          danger
                          title="删除合同草稿"
                          aria-label={`删除合同草稿：${row.fileName || row.id}`}
                          icon={<DeleteOutlined />}
                          onClick={(event) => event.stopPropagation()}
                        />
                      </Popconfirm>
                    </div>
                  )
                })
              ) : (
                <div className="contract-rail-empty">当前合同档案暂无文件</div>
              )}
            </div>
          </Card>
        </div>

        <Card className="surface-card contract-review-card">
          {selected ? (
            <div className="contract-review-panel">
              <div className="contract-selected-header">
                <div className="contract-selected-title">
                  <Space wrap>
                    <DocumentTypeTag type={textValue(document.documentType)} />
                    <StatusTag status={selected.status} />
                    <PublishStatusTag status={textValue(selected.publishStatus)} />
                    <SmartStatusTag status={intelligenceStatus} provider={textValue(intelligence.provider)} />
                  </Space>
                  <Typography.Title level={3}>{textValue(document.documentName || contract.contractName || selected.fileName)}</Typography.Title>
                  <Typography.Text type="secondary">
                    {textValue(document.contractNo) || '-'} · 主合同 {textValue(document.originalContractNo || document.primaryContractNo) || '-'}
                  </Typography.Text>
                </div>
                <Space wrap>
                  <Button icon={<ReloadOutlined />} onClick={refreshIntelligence} loading={isIntelligenceRunning}>
                    智能重析
                  </Button>
                  {isIntelligenceRunning && (
                    <Button icon={<StopOutlined />} onClick={cancelIntelligence}>
                      终止解析
                    </Button>
                  )}
                  <Button icon={<SaveOutlined />} onClick={saveDraft}>
                    保存修改
                  </Button>
                  <Button type="primary" icon={<CloudSyncOutlined />} onClick={confirmAndSync}>
                    {selected.status === 'Confirmed' ? '更新为待发布' : '确认并待发布'}
                  </Button>
                </Space>
              </div>

              <div className="effective-strip">
                <MetricTile label="有效总额" value={formatMoney(effectiveAmount)} meta={textValue(bundle.bundleName).replace(/合同组$/, '合同档案') || '合同档案'} />
                <MetricTile label="有效交付" value={effectiveDelivery || '-'} meta={textValue(document.sourceFileName) || selected.fileName} />
                <MetricTile label="质保" value={effectiveWarranty ? `${effectiveWarranty} 个月` : '-'} meta={documentTypeLabels[textValue(document.documentType)] || textValue(document.documentType) || '-'} />
                <MetricTile
                  label="复核"
                  value={textValue(verification.status) === 'ReviewRequired' ? '需复核' : textValue(verification.status) || '未复核'}
                  meta={`通过 ${passedChecks} / 提醒 ${warningChecks} / 失败 ${failedChecks} / 已处理 ${resolvedReviewCount}`}
                  tone={pendingReviewCount > 0 ? 'warn' : 'ok'}
                />
              </div>

              {relationRows.length > 0 && (
                <div className="contract-panel relation-review-panel">
                  <div className="contract-panel-title-row">
                    <div>
                      <div className="contract-panel-title">文件关系确认</div>
                      <div className="contract-panel-subtitle">先确认当前文件与主合同的关系，再查看总览和条款影响。</div>
                    </div>
                    <RelationStatusTag status={textValue(relationRows[0]?.status)} />
                  </div>
                  <Table
                    size="small"
                    rowKey={(row) => String(row.relationId)}
                    dataSource={relationRows}
                    pagination={false}
                    columns={[
                      {
                        title: '关系',
                        dataIndex: 'relationType',
                        width: 130,
                        render: (value) => <Tag icon={<LinkOutlined />}>{relationTypeLabels[String(value)] || String(value || '-')}</Tag>,
                      },
                      { title: '目标文件', dataIndex: 'targetDocumentName', ellipsis: true },
                      { title: '置信度', dataIndex: 'confidence', width: 96, render: (value) => `${Math.round(Number(value || 0) * 100)}%` },
                      { title: '状态', dataIndex: 'status', width: 100, render: (status) => <RelationStatusTag status={String(status)} /> },
                      {
                        title: '操作',
                        width: 150,
                        render: (_, row) => (
                          <Space>
                            <Button size="small" type="primary" icon={<CheckCircleOutlined />} disabled={row.status === 'Confirmed'} onClick={() => confirmRelation(String(row.relationId))}>
                              确认
                            </Button>
                            <Button size="small" icon={<StopOutlined />} disabled={row.status === 'Rejected'} onClick={() => rejectRelation(String(row.relationId))}>
                              驳回
                            </Button>
                          </Space>
                        ),
                      },
                    ]}
                  />
                </div>
              )}

              <Tabs
                className="contract-review-tabs"
                items={[
                  {
                    key: 'overview',
                    label: '总览',
                    children: (
                      <div className="contract-tab-panel">
                        <Descriptions size="small" column={3} items={summaryItems} />
                        <Descriptions
                          size="small"
                          column={3}
                          items={[
                            { key: 'customer', label: '客户', children: textValue(document.customerName) || '-' },
                            { key: 'supplier', label: '乙方/服务商', children: textValue(document.supplierName) || '-' },
                            { key: 'project', label: '项目', children: textValue(document.projectName) || '-' },
                            { key: 'relation', label: '业务关系', children: relationTypeLabels[textValue(intelligentDocument.relationType)] || textValue(intelligentDocument.relationType) || '-' },
                            { key: 'confidence', label: '理解置信度', children: <ConfidenceTag value={intelligentDocument.confidence} /> },
                            { key: 'verification', label: '后端复核', children: <VerificationStatusTag status={textValue(verification.status)} schemaValid={verification.schemaValid} /> },
                          ]}
                        />
                        <div className="contract-overview-grid">
                          <div className="contract-panel">
                            <div className="contract-panel-title-row">
                              <div>
                                <div className="contract-panel-title">{coreFieldConfig.title}</div>
                                <div className="contract-panel-subtitle">{coreFieldConfig.subtitle}</div>
                              </div>
                              <DocumentTypeTag type={textValue(document.documentType)} />
                            </div>
                            {coreImpactRows.length > 0 && (
                              <div className="core-impact-strip">
                                {coreImpactRows.map((row) => (
                                  <div className="core-impact-item" key={row.key}>
                                    <span>{row.label}</span>
                                    <strong title={row.value}>{row.value}</strong>
                                  </div>
                                ))}
                              </div>
                            )}
                            <Form form={form} layout="vertical" className="contract-form compact">
                              {coreFieldConfig.fields.map(([name, label]) => {
                                const meta = smartCoreMeta.get(name)
                                return (
                                  <Form.Item key={name} name={name} label={<CoreFieldLabel label={label} meta={meta} />}>
                                    <Input />
                                  </Form.Item>
                                )
                              })}
                            </Form>
                          </div>
                        </div>
                      </div>
                    ),
                  },
                  {
                    key: 'changes',
                    label: '变更条款',
                    children: (
                      <div className="contract-tab-panel">
                        {textValue(intelligentDocument.summary) && (
                          <Typography.Paragraph className="smart-summary">{textValue(intelligentDocument.summary)}</Typography.Paragraph>
                        )}
                        <Table
                          size="small"
                          title={() => '核心变更'}
                          rowKey={(row, index) => `${textValue(row.changeType)}-${index}`}
                          dataSource={changeRows}
                          pagination={{ pageSize: 5 }}
                          columns={[
                            { title: '类型', dataIndex: 'changeType', width: 110, render: (value) => <Tag>{textValue(value) || '-'}</Tag> },
                            { title: '变更项', dataIndex: 'title', ellipsis: true },
                            { title: '变更前', dataIndex: 'beforeValue', ellipsis: true },
                            { title: '变更后', dataIndex: 'afterValue', ellipsis: true },
                            { title: '影响', dataIndex: 'impact', ellipsis: true },
                            { title: '置信度', dataIndex: 'confidence', width: 90, render: (value) => <ConfidenceTag value={value} /> },
                            { title: '证据', dataIndex: 'evidence', ellipsis: true },
                          ]}
                        />
                        <Table
                          size="small"
                          title={() => '动态条款事实'}
                          rowKey={(row, index) => `${textValue(row.factType)}-${index}`}
                          dataSource={clauseRows}
                          pagination={{ pageSize: 5 }}
                          columns={[
                            { title: '类型', dataIndex: 'factType', width: 110, render: (value) => <Tag>{textValue(value) || '-'}</Tag> },
                            { title: '条款', dataIndex: 'title', ellipsis: true },
                            { title: '内容', dataIndex: 'value', ellipsis: true },
                            { title: '责任方', dataIndex: 'party', width: 120, ellipsis: true },
                            { title: '期限/金额', width: 150, render: (_, row) => textValue(row.deadline || row.amount) || '-' },
                            { title: '置信度', dataIndex: 'confidence', width: 90, render: (value) => <ConfidenceTag value={value} /> },
                            { title: '证据', dataIndex: 'evidence', ellipsis: true },
                          ]}
                        />
                      </div>
                    ),
                  },
                  {
                    key: 'business',
                    label: '业务对象链接',
                    children: (
                      <div className="contract-tab-panel">
                        <BusinessDataLinksPanel rows={businessLinkRows} />
                      </div>
                    ),
                  },
                  {
                    key: 'review',
                    label: '复核风险',
                    children: (
                      <div className="contract-tab-panel">
                        {textValue(intelligence.status) && textValue(intelligence.status) !== 'Succeeded' && (
                          <Alert
                            type="warning"
                            showIcon
                            message={warningRows[0]?.message ? textValue(warningRows[0].message) : 'LLM 智能解析未成功，当前主要展示规则抽取结果。'}
                          />
                        )}
                        <Table
                          size="small"
                          title={() => '后端复核'}
                          rowKey={(row, index) => reviewKeyOf(row) || `${textValue(row.code)}-${index}`}
                          dataSource={verificationChecks}
                          pagination={{ pageSize: 8 }}
                          columns={[
                            { title: '检查项', dataIndex: 'code', width: 210, ellipsis: true },
                            {
                              title: '结果',
                              dataIndex: 'status',
                              width: 120,
                              render: (value, row) => (isReviewResolved(row) ? <Tag color="success">已处理</Tag> : <CheckStatusTag status={textValue(value)} />),
                            },
                            { title: '说明', dataIndex: 'message', ellipsis: true },
                            { title: '证据/依据', dataIndex: 'evidence', ellipsis: true },
                            {
                              title: '操作',
                              width: 116,
                              render: (_, row) =>
                                isReviewResolved(row) ? (
                                  <Button
                                    size="small"
                                    icon={<UndoOutlined />}
                                    loading={reviewResolvingKey === reviewKeyOf(row)}
                                    onClick={() => reopenReviewItem(row)}
                                  >
                                    撤回
                                  </Button>
                                ) : isActionableReview(row) ? (
                                  <Button
                                    size="small"
                                    icon={<CheckCircleOutlined />}
                                    loading={reviewResolvingKey === reviewKeyOf(row)}
                                    onClick={() => resolveReviewItem(row)}
                                  >
                                    处理
                                  </Button>
                                ) : (
                                  <Typography.Text type="secondary">-</Typography.Text>
                                ),
                            },
                          ]}
                        />
                        {(riskRows.length > 0 || warningRows.length > 0) && (
                          <Table
                            size="small"
                            title={() => `复核风险（待处理 ${openRiskRows.length + openWarningRows.length} / 已处理 ${resolvedReviewCount}）`}
                            rowKey={(row, index) => reviewKeyOf(row) || `${textValue(row.riskType || row.code)}-${index}`}
                            dataSource={[...riskRows, ...warningRows]}
                            pagination={{ pageSize: 6 }}
                            columns={[
                              {
                                title: '事项',
                                dataIndex: 'title',
                                width: 220,
                                render: (value, row) => (
                                  <Space>
                                    <WarningOutlined />
                                    <Typography.Text>{textValue(value || row.message || row.code) || '-'}</Typography.Text>
                                  </Space>
                                ),
                              },
                              {
                                title: '级别',
                                dataIndex: 'severity',
                                width: 100,
                                render: (value, row) => (isReviewResolved(row) ? <Tag color="success">已处理</Tag> : <RiskTag severity={textValue(value)} />),
                              },
                              { title: '原因/建议', ellipsis: true, render: (_, row) => textValue(row.reason || row.recommendation || row.message) || '-' },
                              { title: '证据', dataIndex: 'evidence', ellipsis: true },
                              {
                                title: '操作',
                                width: 116,
                                render: (_, row) =>
                                  isReviewResolved(row) ? (
                                    <Button
                                      size="small"
                                      icon={<UndoOutlined />}
                                      loading={reviewResolvingKey === reviewKeyOf(row)}
                                      onClick={() => reopenReviewItem(row)}
                                    >
                                      撤回
                                    </Button>
                                  ) : (
                                    <Button
                                      size="small"
                                      icon={<CheckCircleOutlined />}
                                      loading={reviewResolvingKey === reviewKeyOf(row)}
                                      onClick={() => resolveReviewItem(row)}
                                    >
                                      处理
                                    </Button>
                                  ),
                              },
                            ]}
                          />
                        )}
                      </div>
                    ),
                  },
                  {
                    key: 'details',
                    label: '明细付款',
                    children: (
                      <div className="contract-subtables">
                        <Table
                          size="small"
                          title={() => '合同明细'}
                          rowKey={(row) => String(row.lineId)}
                          dataSource={selected.extracted?.lines || []}
                          pagination={{ pageSize: 8 }}
                          columns={[
                            { title: '阶段', dataIndex: 'phase', width: 100 },
                            { title: '模块/服务', dataIndex: 'moduleName', ellipsis: true },
                            { title: '数量', dataIndex: 'quantity', width: 80 },
                            { title: '含税金额', dataIndex: 'amountTaxIncluded', width: 130 },
                          ]}
                        />
                        <Table
                          size="small"
                          title={() => '付款节点'}
                          rowKey={(row) => String(row.milestoneId)}
                          dataSource={selected.extracted?.paymentMilestones || []}
                          pagination={{ pageSize: 8 }}
                          columns={[
                            { title: '序号', dataIndex: 'sequence', width: 70 },
                            { title: '阶段', dataIndex: 'phase', width: 100 },
                            { title: '触发条件', dataIndex: 'triggerCondition', ellipsis: true },
                            { title: '比例', dataIndex: 'percentage', width: 90 },
                            { title: '应付金额', dataIndex: 'amountTaxIncluded', width: 120 },
                          ]}
                        />
                      </div>
                    ),
                  },
                  {
                    key: 'evidence',
                    label: '原文证据',
                    children: (
                      <div className="contract-tab-panel">
                        <div className="evidence-layout">
                          <div className="contract-panel evidence-index-panel">
                            <div className="contract-panel-title">证据索引</div>
                            <Table
                              size="small"
                              rowKey={(row) => String(row.key)}
                              dataSource={evidenceRows}
                              pagination={{ pageSize: 8 }}
                              columns={[
                                { title: '来源', dataIndex: 'source', width: 96, render: (value) => <Tag>{textValue(value)}</Tag> },
                                { title: '事项', dataIndex: 'title', width: 190, ellipsis: true },
                                { title: '证据片段', dataIndex: 'evidence', ellipsis: true },
                              ]}
                            />
                          </div>
                          <div className="contract-panel evidence-raw-panel">
                            <div className="contract-panel-title">
                              <Space>
                                <FileSearchOutlined />
                                <span>原文预览</span>
                                <Tag>{selected.textLength || 0} 字符</Tag>
                              </Space>
                            </div>
                            <Typography.Paragraph className="contract-preview formatted">{selected.textPreview || '暂无文本预览。'}</Typography.Paragraph>
                          </div>
                        </div>
                      </div>
                    ),
                  },
                ]}
              />
            </div>
          ) : (
            <div className="empty-panel">
              {selectedBundleRow
                ? `${textValue(selectedBundleRow.bundleName).replace(/合同组$/, '合同档案')} 暂无合同文件，上传后会归入当前合同。`
                : '暂无合同草稿。'}
            </div>
          )}
        </Card>
      </div>

      <Drawer title="合同抽取 Schema" size="large" open={schemaOpen} onClose={() => setSchemaOpen(false)}>
        <div className="view-stack">
          <Alert type="info" showIcon message="Schema 保存后影响后续上传识别；已有草稿不会自动重抽。" />
          <Input.TextArea className="schema-editor" value={schemaText} onChange={(event) => setSchemaText(event.target.value)} />
          <Space>
            <Button type="primary" onClick={saveSchema}>
              保存 Schema
            </Button>
            <Button onClick={() => setSchemaText(JSON.stringify(schema, null, 2))}>还原</Button>
          </Space>
        </div>
      </Drawer>
    </div>
  )
}

function isReviewResolved(row: JsonMap) {
  return textValue(row.reviewStatus) === 'Resolved'
}

function isActionableReview(row: JsonMap) {
  const status = textValue(row.status)
  return !isReviewResolved(row) && (status === 'Failed' || status === 'Warning')
}

function reviewKeyOf(row: JsonMap) {
  return textValue(row.reviewKey)
}

function StatusTag({ status }: { status?: string }) {
  const color = status === 'Confirmed' ? 'success' : status === 'Draft' ? 'processing' : 'default'
  const label = status === 'Confirmed' ? '已确认' : status === 'Draft' ? '草稿' : status || '-'
  return <Tag color={color}>{label}</Tag>
}

function PublishStatusTag({ status }: { status?: string }) {
  if (!status) return null
  const color = status === 'PendingPublish' ? 'gold' : status === 'Published' ? 'green' : 'default'
  const label = status === 'PendingPublish' ? '待发布' : status === 'Published' ? '已发布' : status
  return <Tag color={color}>{label}</Tag>
}

function RelationStatusTag({ status }: { status?: string }) {
  const color = status === 'Confirmed' ? 'success' : status === 'Rejected' ? 'error' : 'warning'
  const label = status === 'Confirmed' ? '已确认' : status === 'Rejected' ? '已驳回' : '待确认'
  return <Tag color={color}>{label}</Tag>
}

function DocumentTypeTag({ type }: { type?: string }) {
  const label = documentTypeLabels[type || ''] || type || '未识别'
  const color = type === 'MainContract' ? 'blue' : type === 'AcceptanceDocument' ? 'green' : type === 'ServiceAgreement' ? 'purple' : 'gold'
  return (
    <Tag color={color} icon={<ApartmentOutlined />}>
      {label}
    </Tag>
  )
}

function CoreFieldLabel({ label, meta }: { label: string; meta?: JsonMap }) {
  const evidence = textValue(meta?.evidence)
  const confidence = Number(meta?.confidence || 0)
  const requiresReview = meta?.requiresReview === true || textValue(meta?.requiresReview) === 'true'
  const showConfidence = Boolean(meta) && (requiresReview || (confidence > 0 && confidence < 0.9))
  return (
    <span className="core-field-label" title={evidence || undefined}>
      {label}
      {showConfidence && <ConfidenceTag value={confidence} />}
    </span>
  )
}

function LinkTag({ status }: { status: string }) {
  const color = status === 'matched' ? 'success' : status === 'create_candidate' ? 'warning' : 'default'
  const label = status === 'matched' ? '已匹配' : status === 'create_candidate' ? '待创建' : status
  return <Tag color={color}>{label}</Tag>
}

function BusinessDataLinksPanel({ rows, compact }: { rows: JsonMap[]; compact?: boolean }) {
  const matched = rows.filter((row) => textValue(row.status) === 'matched').length
  const pending = rows.filter((row) => textValue(row.status) === 'create_candidate').length
  const typeSummary = businessLinkTypeSummary(rows)
  return (
    <div className={`contract-panel business-links-panel ${compact ? 'business-links-panel-compact' : ''}`}>
      <div className="contract-panel-title-row">
        <div>
          <div className="contract-panel-title">业务数据链接</div>
          <div className="contract-panel-subtitle">合同内容识别后对接到的业务对象与主数据</div>
        </div>
        <Tag color={pending > 0 ? 'warning' : rows.length ? 'success' : 'default'}>{rows.length ? `${matched}/${rows.length} 已匹配` : '暂无链接'}</Tag>
      </div>
      <div className="business-link-summary">
        <div className="business-link-pill">
          <span>链接数量</span>
          <strong>{rows.length} 个</strong>
        </div>
        <div className="business-link-pill">
          <span>对象范围</span>
          <strong title={typeSummary}>{typeSummary || '-'}</strong>
        </div>
        <div className="business-link-pill">
          <span>匹配结果</span>
          <strong>{pending > 0 ? `${pending} 个待创建` : rows.length ? '全部已匹配' : '-'}</strong>
        </div>
      </div>
      <Table
        size="small"
        rowKey={(row, index) => `${textValue(row.targetType)}-${textValue(row.targetKey)}-${index}`}
        dataSource={rows}
        pagination={{ pageSize: compact ? 4 : 6 }}
        columns={[
          { title: '识别来源', dataIndex: 'source', width: 210, ellipsis: true },
          { title: '识别值', dataIndex: 'sourceValue', ellipsis: true },
          {
            title: '业务对象',
            dataIndex: 'targetType',
            width: 110,
            render: (value) => <Tag>{businessObjectTypeLabels[textValue(value)] || textValue(value) || '-'}</Tag>,
          },
          { title: '对象 Key', dataIndex: 'targetKey', width: 190, ellipsis: true },
          { title: '目标数据', dataIndex: 'targetLabel', ellipsis: true },
          { title: '状态', dataIndex: 'status', width: 100, render: (status) => <LinkTag status={String(status)} /> },
          { title: '置信度', dataIndex: 'confidence', width: 90, render: (value) => <ConfidenceTag value={value} /> },
          { title: '原因', dataIndex: 'reason', width: 150, ellipsis: true },
        ]}
      />
    </div>
  )
}

function SmartStatusTag({ status, provider }: { status?: string; provider?: string }) {
  const color = status === 'Succeeded' ? 'success' : status === 'Failed' ? 'error' : status === 'Skipped' ? 'default' : status ? 'warning' : 'default'
  const label =
    status === 'Succeeded'
      ? 'LLM 已解析'
      : status === 'Failed'
        ? 'LLM 失败'
        : status === 'Running'
          ? 'LLM 解析中'
          : status === 'Cancelled'
            ? 'LLM 已终止'
            : status === 'Skipped'
              ? '规则草稿'
              : status || '未解析'
  return <Tag color={color}>{provider ? `${label} · ${provider}` : label}</Tag>
}

function VerificationStatusTag({ status, schemaValid }: { status?: string; schemaValid?: unknown }) {
  const valid = schemaValid === true || schemaValid === 'true'
  const color = status === 'Passed' ? 'success' : status === 'ReviewRequired' ? 'warning' : status ? 'processing' : 'default'
  const label = status === 'Passed' ? '通过' : status === 'ReviewRequired' ? '需复核' : status || '未复核'
  return <Tag color={color}>{valid ? `${label} · 结构有效` : label}</Tag>
}

function CheckStatusTag({ status }: { status?: string }) {
  const color = status === 'Passed' ? 'success' : status === 'Failed' ? 'error' : status === 'Warning' ? 'warning' : 'default'
  const label = status === 'Passed' ? '通过' : status === 'Failed' ? '失败' : status === 'Warning' ? '提醒' : status || '-'
  return <Tag color={color}>{label}</Tag>
}

function ConfidenceTag({ value }: { value: unknown }) {
  const number = Number(value || 0)
  if (!number) return <Tag>--</Tag>
  const color = number >= 0.85 ? 'success' : number >= 0.65 ? 'warning' : 'error'
  return <Tag color={color}>{Math.round(number * 100)}%</Tag>
}

function RiskTag({ severity }: { severity?: string }) {
  const color = severity === 'high' ? 'error' : severity === 'medium' ? 'warning' : severity === 'low' ? 'default' : 'processing'
  const label = severity === 'high' ? '高' : severity === 'medium' ? '中' : severity === 'low' ? '低' : severity || '复核'
  return <Tag color={color}>{label}</Tag>
}

function MetricTile({ label, value, meta, tone }: { label: string; value: string; meta?: string; tone?: 'ok' | 'warn' }) {
  return (
    <div className={`metric-tile ${tone ? `metric-tile-${tone}` : ''}`}>
      <span>{label}</span>
      <strong>{value}</strong>
      {meta && <small>{meta}</small>}
    </div>
  )
}

function coreFieldConfigForDocument(documentType: string, smartRows: JsonMap[] = []) {
  const smartFields = fieldsFromSmartCore(smartRows)
  const subtitle = smartFields.length ? '当前文件识别出的核心信息' : undefined
  if (documentType === 'SupplementalAgreement' || documentType === 'ChangeAgreement') {
    return {
      title: '补充协议核心',
      subtitle: subtitle || '关联主合同与变更后生效结果',
      fields: smartFields.length ? smartFields : amendmentContractFields,
    }
  }
  if (documentType === 'TechnicalAgreement') {
    return {
      title: '技术协议核心',
      subtitle: subtitle || '技术范围文件的身份与归属',
      fields: smartFields.length ? smartFields : technicalAgreementFields,
    }
  }
  if (documentType === 'AcceptanceDocument') {
    return {
      title: '验收文件核心',
      subtitle: subtitle || '验收文件的身份与交付归属',
      fields: smartFields.length ? smartFields : acceptanceDocumentFields,
    }
  }
  return {
    title: '主合同核心',
    subtitle: subtitle || '合同对象与初始履约基线',
    fields: smartFields.length ? smartFields : mainContractFields,
  }
}

function fieldsFromSmartCore(rows: JsonMap[]): FieldSpec[] {
  const seen = new Set<string>()
  return rows
    .map((row) => [textValue(row.field), textValue(row.label || row.field)] as FieldSpec)
    .filter(([field]) => {
      if (!field || seen.has(field)) return false
      seen.add(field)
      return true
    })
}

function coreImpactRowsForDocument(
  documentType: string,
  document: JsonMap,
  intelligentDocument: JsonMap,
  changeRows: JsonMap[],
  riskRows: JsonMap[],
  warningRows: JsonMap[],
) {
  if (documentType !== 'SupplementalAgreement' && documentType !== 'ChangeAgreement') {
    return []
  }
  const relation = textValue(intelligentDocument.relationType || document.relationType)
  const sourceContract = textValue(
    document.originalContractNo ||
      document.primaryContractNo ||
      intelligentDocument.relatedContractNo ||
      intelligentDocument.originalContractNo ||
      intelligentDocument.primaryContractNo,
  )
  const amountChange = firstChangeByType(changeRows, ['amount', 'price', 'fee', 'money'])
  const deliveryChange = firstChangeByType(changeRows, ['delivery', 'schedule', 'time'])
  return [
    { key: 'source', label: '关联主合同', value: sourceContract || '-' },
    { key: 'relation', label: '业务关系', value: relationTypeLabels[relation] || relation || '-' },
    { key: 'changes', label: '变更项', value: changeRows.length ? `${changeRows.length} 项` : '-' },
    { key: 'review', label: '复核事项', value: riskRows.length + warningRows.length ? `${riskRows.length + warningRows.length} 项` : '0 项' },
    { key: 'amount', label: '金额影响', value: amountChangeSummary(amountChange) },
    { key: 'delivery', label: '交付影响', value: changeValueSummary(deliveryChange) },
  ]
}

function firstChangeByType(rows: JsonMap[], keywords: string[]) {
  return rows.find((row) => {
    const type = textValue(row.changeType).toLowerCase()
    const title = textValue(row.title).toLowerCase()
    return keywords.some((keyword) => type.includes(keyword) || title.includes(keyword))
  })
}

function amountChangeSummary(row?: JsonMap) {
  if (!row) return '-'
  const before = textValue(row.beforeValue)
  const after = textValue(row.afterValue)
  const beforeNumber = parseLooseNumber(before)
  const afterNumber = parseLooseNumber(after)
  if (Number.isFinite(beforeNumber) && Number.isFinite(afterNumber)) {
    const delta = afterNumber - beforeNumber
    const sign = delta > 0 ? '+' : ''
    return `${formatMoney(after)} (${sign}${formatMoney(String(delta))})`
  }
  return changeValueSummary(row)
}

function changeValueSummary(row?: JsonMap) {
  if (!row) return '-'
  const before = textValue(row.beforeValue)
  const after = textValue(row.afterValue)
  if (before && after) return `${before} -> ${after}`
  return textValue(row.impact || row.title) || '-'
}

function parseLooseNumber(value: string) {
  const normalized = value.replace(/,/g, '').replace(/[^\d.-]/g, '')
  return normalized ? Number(normalized) : Number.NaN
}

function bundleIdOf(item?: ContractExtraction | null) {
  return textValue(item?.extracted?.bundle?.bundleId)
}

function sortDocumentChain(rows: ContractExtraction[]) {
  return [...rows].sort((left, right) => {
    const leftDocument = left.extracted?.document || {}
    const rightDocument = right.extracted?.document || {}
    const leftType = textValue(leftDocument.documentType)
    const rightType = textValue(rightDocument.documentType)
    const typeDelta = documentOrder(leftType) - documentOrder(rightType)
    if (typeDelta !== 0) return typeDelta

    const leftDate = documentSortDate(left)
    const rightDate = documentSortDate(right)
    if (leftDate !== rightDate) {
      return leftDate.localeCompare(rightDate)
    }
    return left.fileName.localeCompare(right.fileName, 'zh-CN')
  })
}

function documentOrder(documentType: string) {
  return documentChainOrder[documentType] ?? 80
}

function documentSortDate(item: ContractExtraction) {
  const document = item.extracted?.document || {}
  return textValue(document.signingDate || item.uploadedAt || item.id)
}

async function assignUploadedContractToContextBundle(
  result: ContractExtraction,
  bundleId: string,
  context: BusinessContext,
): Promise<ContractExtraction> {
  const normalized = normalizeBusinessContext(context)
  const bundle = normalized.bundles.find((row) => row.id === bundleId)
  if (!bundle) return result
  const project = normalized.projects.find((row) => row.id === bundle.projectId)
  const customer = normalized.customers.find((row) => row.id === (bundle.customerId || project?.customerId))
  const extracted = result.extracted || {}
  const currentBundle = mapValue(extracted.bundle)
  const currentDocument = mapValue(extracted.document)
  const currentContract = mapValue(extracted.contract)
  const bundleName = textValue(bundle.name)
  const projectName = textValue(project?.name)
  const customerName = textValue(customer?.name)
  const primaryContractNo = firstText(bundle.primaryContractNo, currentBundle.primaryContractNo, currentDocument.primaryContractNo)

  return api.updateContractExtraction(result.id, {
    extracted: {
      ...extracted,
      bundle: {
        ...currentBundle,
        bundleId,
        bundleName,
        customerName,
        projectName,
        primaryContractNo,
        currentStatus: firstText(bundle.status, currentBundle.currentStatus, 'Active'),
      },
      document: {
        ...currentDocument,
        bundleId,
        customerName: firstText(currentDocument.customerName, customerName),
        projectName: firstText(currentDocument.projectName, projectName),
        primaryContractNo: firstText(currentDocument.primaryContractNo, primaryContractNo),
        supplierName: firstText(currentDocument.supplierName, bundle.supplierName),
      },
      contract: {
        ...currentContract,
        buyerName: firstText(currentContract.buyerName, customerName),
        projectName: firstText(currentContract.projectName, projectName),
        supplierName: firstText(currentContract.supplierName, bundle.supplierName),
      },
    },
  })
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

function bundleGroups(items: ContractExtraction[], context: BusinessContext = emptyBusinessContext) {
  const groups = new Map<string, JsonMap & { first?: ContractExtraction }>()
  const normalized = normalizeBusinessContext(context)
  normalized.bundles.forEach((bundle) => {
    const project = normalized.projects.find((row) => row.id === bundle.projectId)
    const customer = normalized.customers.find((row) => row.id === (bundle.customerId || project?.customerId))
    groups.set(bundle.id, {
      bundleId: bundle.id,
      bundleName: bundle.name,
      customerId: textValue(customer?.id),
      customerName: textValue(customer?.name),
      projectId: textValue(project?.id),
      projectName: textValue(project?.name),
      primaryContractNo: textValue(bundle.primaryContractNo),
      documentCount: 0,
      pendingReviewCount: 0,
      confirmedCount: 0,
      documentTypes: [],
    })
  })
  sortDocumentChain(items).forEach((item) => {
    const bundle = item.extracted?.bundle || {}
    const document = item.extracted?.document || {}
    const contract = item.extracted?.contract || {}
    const bundleId = textValue(bundle.bundleId) || `UNBUNDLED_${item.id}`
    const current = groups.get(bundleId)
    if (current) {
      current.documentCount = Number(current.documentCount || 0) + 1
      current.pendingReviewCount = Number(current.pendingReviewCount || 0) + pendingReviewCountForItem(item)
      current.confirmedCount = Number(current.confirmedCount || 0) + (item.status === 'Confirmed' ? 1 : 0)
      current.first = current.first || item
      current.bundleName = firstText(current.bundleName, bundle.bundleName, '未归组合约')
      current.customerName = firstText(current.customerName, bundle.customerName)
      current.projectName = firstText(current.projectName, bundle.projectName)
      current.primaryContractNo = firstText(
        current.primaryContractNo,
        bundle.primaryContractNo,
        document.primaryContractNo,
        document.originalContractNo,
        document.contractNo,
        contract.originalContractNo,
        contract.contractId,
      )
      current.documentTypes = appendUnique(current.documentTypes, textValue(document.documentType))
      return
    }
    groups.set(bundleId, {
      bundleId,
      bundleName: textValue(bundle.bundleName) || '未归组合约',
      customerName: textValue(bundle.customerName),
      projectName: textValue(bundle.projectName),
      primaryContractNo: firstText(bundle.primaryContractNo, document.primaryContractNo, document.originalContractNo, document.contractNo, contract.originalContractNo, contract.contractId),
      documentCount: 1,
      pendingReviewCount: pendingReviewCountForItem(item),
      confirmedCount: item.status === 'Confirmed' ? 1 : 0,
      documentTypes: textValue(document.documentType) ? [textValue(document.documentType)] : [],
      first: item,
    })
  })
  return Array.from(groups.values()).sort((left, right) => {
    const leftHasDocs = Number(left.documentCount || 0) > 0 ? 0 : 1
    const rightHasDocs = Number(right.documentCount || 0) > 0 ? 0 : 1
    if (leftHasDocs !== rightHasDocs) return leftHasDocs - rightHasDocs
    const leftPending = Number(left.pendingReviewCount || 0)
    const rightPending = Number(right.pendingReviewCount || 0)
    if (leftPending !== rightPending) return rightPending - leftPending
    return contractBundleDisplayName(left).localeCompare(contractBundleDisplayName(right), 'zh-CN')
  })
}

function appendUnique(value: unknown, next: string) {
  const rows = Array.isArray(value) ? value.map((item) => textValue(item)).filter(Boolean) : []
  if (next && !rows.includes(next)) {
    rows.push(next)
  }
  return rows
}

function filterBundleRows(rows: Array<JsonMap & { first?: ContractExtraction }>, keyword: string) {
  const normalizedKeyword = normalizeName(keyword)
  if (!normalizedKeyword) return rows
  return rows.filter((row) => {
    const haystack = [
      contractBundleDisplayName(row),
      row.projectName,
      row.customerName,
      row.primaryContractNo,
      documentTypeSummary(row),
    ]
      .map((value) => normalizeName(textValue(value)))
      .join('|')
    return haystack.includes(normalizedKeyword)
  })
}

function contractBundleDisplayName(row?: JsonMap | null) {
  if (!row) return ''
  return textValue(row.bundleName).replace(/合同组$/, '合同档案')
}

function documentTypeSummary(row: JsonMap) {
  const types = Array.isArray(row.documentTypes) ? row.documentTypes.map((item) => textValue(item)).filter(Boolean) : []
  if (!types.length) return '暂无文件'
  return types.map((type) => documentTypeLabels[type] || type).join(' / ')
}

function pendingReviewCountForItem(item: ContractExtraction) {
  const extracted = item.extracted || {}
  const verification = mapValue(extracted.verification)
  const checks = rowsValue(verification.checks)
  const risks = rowsValue(extracted.risks)
  const warnings = rowsValue(extracted.reviewWarnings)
  const failedChecks = checks.filter((row) => textValue(row.status) === 'Failed' && !isReviewResolved(row)).length
  const warningChecks = checks.filter((row) => textValue(row.status) === 'Warning' && !isReviewResolved(row)).length
  const openRisks = risks.filter((row) => !isReviewResolved(row)).length
  const openWarnings = warnings.filter((row) => !isReviewResolved(row)).length
  return failedChecks + warningChecks + openRisks + openWarnings
}

function preferredBundleId(
  items: ContractExtraction[],
  context: BusinessContext,
  navigationContext: JsonMap | null | undefined,
  selectedBundleId: string,
): string {
  const incomingBundleId = textValue(navigationContext?.bundleId)
  if (incomingBundleId) return incomingBundleId
  const normalized = normalizeBusinessContext(context)
  const contextProjectId = textValue(navigationContext?.projectId)
  const contextCustomerId = textValue(navigationContext?.customerId)
  const contextProjectName = textValue(navigationContext?.projectName)
  const contextCustomerName = textValue(navigationContext?.customerName)

  if (navigationContext) {
    const businessBundle = normalized.bundles.find((bundle) => {
      if (contextProjectId && textValue(bundle.projectId) === contextProjectId) return true
      if (!contextCustomerId) return false
      const project = normalized.projects.find((row) => row.id === bundle.projectId)
      return textValue(bundle.customerId || project?.customerId) === contextCustomerId
    })
    if (businessBundle?.id) return businessBundle.id

    const extraction = items.find((item) => {
      const bundle = mapValue(item.extracted?.bundle)
      const document = mapValue(item.extracted?.document)
      const contract = mapValue(item.extracted?.contract)
      const itemProjectName = firstText(bundle.projectName, document.projectName, contract.projectName)
      const itemCustomerName = firstText(bundle.customerName, document.customerName, contract.buyerName)
      if (contextProjectName && sameBusinessName(contextProjectName, itemProjectName)) return true
      return Boolean(contextCustomerName && sameBusinessName(contextCustomerName, itemCustomerName))
    })
    if (bundleIdOf(extraction)) return bundleIdOf(extraction)
  }

  return selectedBundleId
}

function firstText(...values: unknown[]) {
  for (const value of values) {
    const text = textValue(value).trim()
    if (text) return text
  }
  return ''
}

function sameBusinessName(left: string, right: string): boolean {
  const a = normalizeName(left)
  const b = normalizeName(right)
  return Boolean(a && b && (a === b || a.includes(b) || b.includes(a)))
}

function normalizeName(value: string): string {
  return textValue(value)
    .replace(/[\s_（）()\-]+/g, '')
    .toLowerCase()
}

function uniqueRelations(item?: ContractExtraction | null) {
  const rows = [...(item?.relationCandidates || []), ...(item?.relations || [])]
  const map = new Map<string, JsonMap>()
  rows.forEach((row) => {
    const id = textValue(row.relationId)
    if (id) {
      map.set(id, row)
    }
  })
  return Array.from(map.values())
}

function businessLinkTypeSummary(rows: JsonMap[]) {
  const counts = new Map<string, number>()
  rows.forEach((row) => {
    const type = textValue(row.targetType) || 'Unknown'
    counts.set(type, (counts.get(type) || 0) + 1)
  })
  return Array.from(counts.entries())
    .map(([type, count]) => `${businessObjectTypeLabels[type] || type} ${count}`)
    .join(' / ')
}

function textValue(value: unknown) {
  return value == null ? '' : String(value)
}

function mapValue(value: unknown): JsonMap {
  return value && typeof value === 'object' && !Array.isArray(value) ? (value as JsonMap) : {}
}

function rowsValue(value: unknown): JsonMap[] {
  return Array.isArray(value) ? value.map((item) => mapValue(item)) : []
}

function smartCoreValues(rows: JsonMap[]) {
  return rows.reduce<Record<string, string>>((values, row) => {
    const field = textValue(row.field)
    if (field) {
      values[field] = textValue(row.normalizedValue || row.value)
    }
    return values
  }, {})
}

function smartCoreFieldMap(rows: JsonMap[]) {
  const map = new Map<string, JsonMap>()
  rows.forEach((row) => {
    const field = textValue(row.field)
    if (field && !map.has(field)) {
      map.set(field, row)
    }
  })
  return map
}

function evidenceIndex(...groups: JsonMap[][]) {
  const rows: JsonMap[] = []
  groups.forEach((group, groupIndex) => {
    const source = ['变更', '条款', '复核', '风险', '提醒'][groupIndex] || '证据'
    group.forEach((row, index) => {
      const evidence = textValue(row.evidence)
      if (!evidence) return
      rows.push({
        key: `${source}-${index}`,
        source,
        title: textValue(row.title || row.message || row.code || row.factType || row.changeType) || '-',
        evidence,
      })
    })
  })
  return rows
}

function formatMoney(value: unknown) {
  const text = textValue(value)
  const number = Number(text.replaceAll(',', ''))
  if (!text || !Number.isFinite(number)) {
    return text || '-'
  }
  return number.toLocaleString('zh-CN', { maximumFractionDigits: 2 })
}
