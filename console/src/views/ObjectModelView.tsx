import { DeleteOutlined, EditOutlined, FileTextOutlined, PlusOutlined, SaveOutlined } from '@ant-design/icons'
import { App as AntApp, Button, Checkbox, Form, Input, Modal, Popconfirm, Select, Space, Table, Tag, Tree, Typography } from 'antd'
import { type ReactNode, useEffect, useMemo, useRef, useState } from 'react'
import { api } from '../api/client'
import type {
  JsonMap,
  PropertyType,
  RelationType,
  Workspace,
  WorkspaceObject,
} from '../types'
import { parseProperty, parseRelation, pascalName, relationTypeToSpec } from '../utils/model'
import {
  cardinalityOptions,
  childObjectsForClass,
  isTaxonomyRelation,
  layerIdForLabel,
  layerIdForObject,
  layerLabelForId,
  ontologyTreeKeys,
  ontologyLayerOptions,
  parentIdForObject,
} from '../utils/ontology'

interface ObjectModelViewProps {
  workspace: Workspace | null
  onRefreshWorkspaces: () => Promise<unknown>
  onNavigate: (key: string, context?: JsonMap) => void
  navigationContext?: JsonMap | null
  selectedEntityId?: string
  onSelectEntity?: (entityId: string) => void
}

interface OntologyPropertyRow {
  rowId: string
  property: string
  label: string
  rdfProperty: string
  column: string
  type: string
  enumName: string
  cardinality: string
  minCardinality: string
  maxCardinality: string
  notes: string
}

interface OntologyRelationRow {
  rowId: string
  name: string
  label: string
  rdfProperty: string
  sourceColumn: string
  targetObject: string
  cardinality: string
  minCardinality: string
  maxCardinality: string
  inverseOf: string
  inverseLabel: string
  relationKind: string
  semanticMeaning: string
  transitive: boolean
  propertyChain: string
}

interface OntologyConceptSummary {
  id: string
  label: string
  layer: string
  kind: string
  definition: string
  source: string
}

interface DraftValidationItem {
  severity: 'error' | 'warning' | 'pass'
  label: string
  message: string
}

interface DraftValidationReport {
  errors: DraftValidationItem[]
  warnings: DraftValidationItem[]
  passes: DraftValidationItem[]
}

interface OntologyConceptFormValues {
  id: string
  displayName?: string
  definition?: string
  ontologyLayer?: string
  ontologyLayerId?: string
  subClassOf?: string
  conceptKind?: string
  abstractConcept?: boolean
}

interface OntologyDictionaryTreeNode {
  key: string
  title: ReactNode
  children?: OntologyDictionaryTreeNode[]
}

interface OntologyFeatureSummary {
  label: string
  sourceClassId: string
  sourceClassLabel: string
  inherited: boolean
}

interface OntologyReferenceSummary {
  kind: string
  label: string
  detail: string
}

export function ObjectModelView({ workspace, onRefreshWorkspaces, onNavigate, navigationContext, onSelectEntity }: ObjectModelViewProps) {
  const { message } = AntApp.useApp()
  const [drawerOpen, setDrawerOpen] = useState(false)
  const [editing, setEditing] = useState<WorkspaceObject | null>(null)
  const [saving, setSaving] = useState(false)
  const [validating, setValidating] = useState(false)
  const [changeProposal, setChangeProposal] = useState('')
  const [serverValidationReport, setServerValidationReport] = useState<JsonMap | null>(null)
  const [searchText, setSearchText] = useState('')
  const [selectedConceptId, setSelectedConceptId] = useState('')
  const [propertyRows, setPropertyRows] = useState<OntologyPropertyRow[]>([])
  const [relationRows, setRelationRows] = useState<OntologyRelationRow[]>([])
  const [form] = Form.useForm()
  const handledNavigationRef = useRef('')
  const objects = workspace?.modelObjects || []
  const ontologyConceptRows = useMemo(() => ontologyConceptSummaries(objects), [objects])
  const watchedId = Form.useWatch('id', form) || editing?.id || ''
  const watchedDisplayName = Form.useWatch('displayName', form) || editing?.displayName || ''
  const watchedDefinition = Form.useWatch('definition', form) || editing?.definition || ''
  const watchedLayerId = Form.useWatch('ontologyLayerId', form) || editing?.ontologyLayerId || ''
  const watchedLayerLabel = Form.useWatch('ontologyLayer', form) || editing?.ontologyLayer || ''
  const watchedSubClassOf = Form.useWatch('subClassOf', form) || editing?.subClassOf || ''
  const watchedConceptKind = Form.useWatch('conceptKind', form) || editing?.conceptKind || ''
  const watchedAbstractConcept = Form.useWatch('abstractConcept', form) ?? editing?.abstractConcept ?? false
  const targetOptions = useMemo(() => objects.map((object) => ({ value: object.id, label: object.displayName ? `${object.id} · ${object.displayName}` : object.id })), [objects])
  const valueSetOptions = useMemo(
    () => (workspace?.valueSets || []).map((valueSet) => ({
      value: valueSet.id,
      label: valueSet.name ? `${valueSet.id} · ${valueSet.name}` : valueSet.id,
    })),
    [workspace?.valueSets],
  )
  const parentOptions = useMemo(
    () => objects
      .filter((object) => object.id !== watchedId)
      .map((object) => ({ value: object.id, label: object.displayName ? `${object.id} · ${object.displayName}` : object.id })),
    [objects, watchedId],
  )
  const canPersist = Boolean(workspace?.editable)
  const ontologyPreview = useMemo(
    () =>
      buildOntologyPreview({
        id: String(watchedId || ''),
        displayName: String(watchedDisplayName || ''),
        properties: serializePropertyRows(propertyRows).join('\n'),
        relations: serializeRelationRows(relationRows).join('\n'),
      }),
    [propertyRows, relationRows, watchedDisplayName, watchedId],
  )
  const draftValidation = useMemo(
    () => buildDraftValidation(
      {
        id: String(watchedId || ''),
        displayName: String(watchedDisplayName || ''),
        definition: String(watchedDefinition || ''),
        ontologyLayer: String(watchedLayerLabel || ''),
        ontologyLayerId: String(watchedLayerId || ''),
        subClassOf: String(watchedSubClassOf || ''),
        conceptKind: String(watchedConceptKind || ''),
        abstractConcept: Boolean(watchedAbstractConcept),
      },
      {
        objects,
        editingId: editing?.id || '',
        propertyRows,
        relationRows,
      },
    ),
    [
      editing?.id,
      objects,
      propertyRows,
      relationRows,
      watchedAbstractConcept,
      watchedConceptKind,
      watchedDefinition,
      watchedDisplayName,
      watchedId,
      watchedLayerId,
      watchedLayerLabel,
      watchedSubClassOf,
    ],
  )

  const rows = useMemo(
    () =>
      objects.map((object) => ({
        ...object,
        key: object.id,
        relationSpecs: object.relationTypes?.length
          ? object.relationTypes.filter((relation) => !isTaxonomyRelation(relation)).map((relation) => relationTypeToSpec(relation, object.id))
          : (object.relations || []).map((relation) => parseRelation(relation, object.id)),
      })),
    [objects],
  )
  const filteredRows = useMemo(() => {
    const keyword = searchText.trim().toLowerCase()
    return rows.filter((row) => {
      if (!keyword) return true
      return [
        row.id,
        row.displayName,
        row.definition,
        row.ontologyLayer,
        row.conceptKind,
        row.source,
        ...(row.synonyms || []),
      ]
        .map((value) => textValue(value).toLowerCase())
        .some((value) => value.includes(keyword))
    })
  }, [rows, searchText])
  const dictionaryTreeData = useMemo(
    () => buildDictionaryTree(rows, new Set(filteredRows.map((row) => row.id))),
    [filteredRows, rows],
  )
  const dictionaryExpandedKeys = useMemo(
    () => ontologyTreeKeys(dictionaryTreeData),
    [dictionaryTreeData],
  )
  const visibleDictionaryIds = useMemo(
    () => new Set(dictionaryExpandedKeys),
    [dictionaryExpandedKeys],
  )
  const selectedObject = useMemo(
    () => rows.find((row) => row.id === selectedConceptId && visibleDictionaryIds.has(row.id)) || filteredRows[0] || rows[0] || null,
    [filteredRows, rows, selectedConceptId, visibleDictionaryIds],
  )
  const selectedProperties = useMemo(() => (selectedObject ? propertySummariesForObject(selectedObject, objects) : []), [objects, selectedObject])
  const selectedRelations = useMemo(() => (selectedObject ? relationSummariesForObject(selectedObject, objects) : []), [objects, selectedObject])
  const selectedChildCount = useMemo(() => (selectedObject ? childObjectsForClass(selectedObject.id, objects).length : 0), [objects, selectedObject])
  const selectedClassPath = useMemo(() => (selectedObject ? classPathForObject(selectedObject, objects) : []), [objects, selectedObject])
  const selectedParentLabel = useMemo(() => (selectedObject ? classReferenceLabel(parentIdForObject(selectedObject), objects) : ''), [objects, selectedObject])
  const selectedReferences = useMemo(() => (selectedObject ? referenceSummariesForObject(selectedObject, objects) : []), [objects, selectedObject])
  const drawerPropertyCount = useMemo(
    () => propertyRows.filter((row) => row.property.trim() || row.rdfProperty.trim()).length,
    [propertyRows],
  )
  const drawerRelationCount = useMemo(
    () => relationRows.filter((row) => row.name.trim() || row.rdfProperty.trim() || row.targetObject.trim()).length,
    [relationRows],
  )

  useEffect(() => {
    const requestedId = textValue(navigationContext?.selectedObjectId || navigationContext?.objectId).trim()
    if (!requestedId || !objects.length) return
    const requestId = textValue(navigationContext?.requestId).trim() || requestedId
    const handledKey = `${requestId}:${requestedId}`
    if (handledNavigationRef.current === handledKey) return
    const target = objects.find((object) => object.id === requestedId)
    if (!target) {
      setSearchText(requestedId)
      handledNavigationRef.current = handledKey
      return
    }
    setSearchText(target.id)
    setSelectedConceptId(target.id)
    onSelectEntity?.(target.id)
    if (navigationContext?.openEditor === true) {
      openDrawer(target)
    }
    handledNavigationRef.current = handledKey
  }, [navigationContext, objects, onSelectEntity])

  function openDrawer(object?: WorkspaceObject) {
    const target = object || { id: '', displayName: '', properties: [], relations: [] }
    setEditing(target)
    form.setFieldsValue({
      id: target.id,
      displayName: target.displayName || target.id,
      definition: target.definition || '',
      ontologyLayer: target.ontologyLayer || '',
      ontologyLayerId: target.ontologyLayerId || layerIdForLabel(target.ontologyLayer || ''),
      subClassOf: parentIdForObject(target),
      conceptKind: target.conceptKind || '',
      abstractConcept: Boolean(target.abstractConcept),
    })
    setPropertyRows(propertyRowsFromObject(target))
    setRelationRows(relationRowsFromObject(target))
    setChangeProposal('')
    setServerValidationReport(null)
    setDrawerOpen(true)
  }

  async function validateOntologyConcept(values: OntologyConceptFormValues) {
    if (!workspace) return
    const validation = buildDraftValidation(values, {
      objects,
      editingId: editing?.id || '',
      propertyRows,
      relationRows,
    })
    if (validation.errors.length) {
      message.error(validation.errors[0].message)
      return
    }
    setValidating(true)
    try {
      const draft = draftObjectFromValues(values, propertyRows, relationRows)
      const response = await api.validateObject(workspace.id, editing?.id || draft.id || '_draft', draft)
      setServerValidationReport(response)
      message.success(serverValidationMessage(response))
    } catch (error) {
      message.error(error instanceof Error ? error.message : '后端草稿校验失败')
    } finally {
      setValidating(false)
    }
  }

  async function generateChangeProposal(values: OntologyConceptFormValues) {
    if (!workspace) return
    const validation = buildDraftValidation(values, {
      objects,
      editingId: editing?.id || '',
      propertyRows,
      relationRows,
    })
    if (validation.errors.length) {
      message.error(validation.errors[0].message)
      return
    }
    setSaving(true)
    try {
      setChangeProposal(buildYamlChangeProposal({
        id: values.id.trim(),
        label: values.displayName?.trim() || values.id.trim(),
        definition: values.definition?.trim() || '',
        layer: values.ontologyLayerId?.trim() || values.ontologyLayer?.trim() || '',
        subClassOf: values.subClassOf?.trim() || '',
        conceptKind: values.conceptKind?.trim() || '',
        existingId: editing?.id || '',
        propertyTypes: serializePropertyTypes(propertyRows),
        relationTypes: serializeRelationTypes(relationRows),
      }))
      message.success('已生成 YAML 变更建议')
    } catch (error) {
      message.error(error instanceof Error ? error.message : '生成变更建议失败')
    } finally {
      setSaving(false)
    }
  }

  async function saveOntologyConcept(values: OntologyConceptFormValues) {
    if (!workspace) return
    const validation = buildDraftValidation(values, {
      objects,
      editingId: editing?.id || '',
      propertyRows,
      relationRows,
    })
    if (validation.errors.length) {
      message.error(validation.errors[0].message)
      return
    }
    setSaving(true)
    try {
      const draft = draftObjectFromValues(values, propertyRows, relationRows)
      const response = await api.saveObject(workspace.id, draft)
      message.success(mutationReportMessage(response, '已保存到领域 YAML，并通过后端结构校验'))
      await onRefreshWorkspaces()
      setSelectedConceptId(draft.id)
      onSelectEntity?.(draft.id)
      setDrawerOpen(false)
    } catch (error) {
      message.error(error instanceof Error ? error.message : '保存本体概念失败')
    } finally {
      setSaving(false)
    }
  }

  async function deleteOntologyConcept(object: WorkspaceObject) {
    if (!workspace) return
    setSaving(true)
    try {
      const response = await api.deleteObject(workspace.id, object.id)
      message.success(mutationReportMessage(response, `已删除 ${object.displayName || object.id}`))
      setSelectedConceptId('')
      onSelectEntity?.('')
      await onRefreshWorkspaces()
    } catch (error) {
      message.error(error instanceof Error ? error.message : '删除本体概念失败')
    } finally {
      setSaving(false)
    }
  }

  function addPropertyRow() {
    setServerValidationReport(null)
    setPropertyRows((current) => [
      ...current,
      {
        rowId: newRowId('property'),
        property: '',
        label: '',
        rdfProperty: '',
        column: '',
        type: 'string',
        enumName: '',
        cardinality: 'zero-or-one',
        minCardinality: '',
        maxCardinality: '1',
        notes: '',
      },
    ])
  }

  function updatePropertyRow(rowId: string, patch: Partial<OntologyPropertyRow>) {
    setServerValidationReport(null)
    setPropertyRows((current) => current.map((row) => (row.rowId === rowId ? { ...row, ...patch } : row)))
  }

  function deletePropertyRow(rowId: string) {
    setServerValidationReport(null)
    setPropertyRows((current) => current.filter((row) => row.rowId !== rowId))
  }

  function autoCompletePropertyRdf() {
    setServerValidationReport(null)
    setPropertyRows((current) =>
      current.map((row) => ({
        ...row,
        rdfProperty: row.rdfProperty.trim() || (row.property.trim() ? `has${pascalName(row.property)}` : ''),
      })),
    )
  }

  function addRelationRow() {
    setServerValidationReport(null)
    setRelationRows((current) => [
      ...current,
      {
        rowId: newRowId('relation'),
        name: '',
        label: '',
        rdfProperty: '',
        sourceColumn: '',
        targetObject: '',
        cardinality: 'many',
        minCardinality: '',
        maxCardinality: '',
        inverseOf: '',
        inverseLabel: '',
        relationKind: 'semantic-relation',
        semanticMeaning: '',
        transitive: false,
        propertyChain: '',
      },
    ])
  }

  function updateRelationRow(rowId: string, patch: Partial<OntologyRelationRow>) {
    setServerValidationReport(null)
    setRelationRows((current) => current.map((row) => (row.rowId === rowId ? { ...row, ...patch } : row)))
  }

  function deleteRelationRow(rowId: string) {
    setServerValidationReport(null)
    setRelationRows((current) => current.filter((row) => row.rowId !== rowId))
  }

  function autoCompleteRelationRdf() {
    setServerValidationReport(null)
    setRelationRows((current) =>
      current.map((row) => ({
        ...row,
        rdfProperty: row.rdfProperty.trim() || (row.name.trim() ? `has${pascalName(row.name)}` : ''),
      })),
    )
  }

  function selectConcept(objectId: string) {
    if (!objectId) return
    setSelectedConceptId(objectId)
    onSelectEntity?.(objectId)
  }

  return (
    <div className="ontology-term-workbench">
      <section className="ontology-product-toolbar ontology-product-toolbar-slim">
        <div className="ontology-term-current">
          <Typography.Text className="ontology-kicker">本体模型</Typography.Text>
          <Typography.Title level={3}>类层级与语义定义</Typography.Title>
          <div className="ontology-identity-line">
            <span>{rows.length} 个类</span>
            <span>类定义 / 约束 / 引用</span>
          </div>
        </div>
        <Button icon={<PlusOutlined />} onClick={() => openDrawer()} disabled={!canPersist}>
          新增类
        </Button>
      </section>

      <section className="ontology-authoring-shell">
        <aside className="ontology-entity-browser ontology-term-browser">
          <div className="ontology-pane-heading">
            <div>
              <strong>类层级</strong>
              <span>{filteredRows.length} / {rows.length}</span>
            </div>
            <Tag>类</Tag>
          </div>
          <Input.Search
            allowClear
            className="ontology-dictionary-search"
            placeholder="搜索类名 / ID / 定义"
            value={searchText}
            onChange={(event) => setSearchText(event.target.value)}
          />
          {dictionaryTreeData.length ? (
            <Tree
              className="ontology-dictionary-tree"
              blockNode
              showLine
              treeData={dictionaryTreeData}
              expandedKeys={dictionaryExpandedKeys}
              selectedKeys={selectedObject?.id ? [selectedObject.id] : []}
              onSelect={(keys) => selectConcept(textValue(keys[0]))}
            />
          ) : (
            <div className="ontology-browser-empty">无匹配词条</div>
          )}
        </aside>

        <main className="ontology-frame-main ontology-term-detail">
          {selectedObject ? (
            <ClassDefinitionPanel
              object={selectedObject}
              definition={definitionForObject(selectedObject, ontologyConceptRows)}
              classPath={selectedClassPath}
              parentLabel={selectedParentLabel}
              childCount={selectedChildCount}
              propertySummaries={selectedProperties}
              relationSummaries={selectedRelations}
              referenceSummaries={selectedReferences}
              canPersist={canPersist}
              saving={saving}
              onOpenEditor={() => openDrawer(selectedObject)}
              onAddConcept={() => openDrawer()}
              onNavigateGraph={() => onNavigate('graph')}
              onDelete={() => deleteOntologyConcept(selectedObject)}
            />
          ) : (
            <Typography.Text type="secondary">暂无词条</Typography.Text>
          )}
        </main>
      </section>

      <Modal
        width={920}
        centered
        footer={null}
        title={editing?.id ? `编辑本体概念 ${editing.id}` : '新增本体概念'}
        open={drawerOpen}
        onCancel={() => setDrawerOpen(false)}
        className="ontology-edit-modal"
      >
        <Form form={form} layout="vertical" onFinish={saveOntologyConcept} disabled={saving} onValuesChange={() => setServerValidationReport(null)}>
          <div className="ontology-edit-form">
              <section className="ontology-change-section">
                <div className="ontology-section-head">
                  <strong>概念定义</strong>
                  <span>{editing?.id ? '更新现有类' : '新增类'}</span>
                </div>
                <Form.Item name="id" label="概念 ID" rules={[{ required: true }]}>
                  <Input placeholder="BusinessObjectClass" disabled={Boolean(editing?.id)} />
                </Form.Item>
                <Form.Item name="displayName" label="概念名称">
                  <Input placeholder="OCAP Case" />
                </Form.Item>
                <Form.Item name="definition" label="语义定义">
                  <Input.TextArea rows={3} placeholder="描述这个概念在领域本体中的稳定含义" />
                </Form.Item>
                <div className="ontology-form-row">
                  <Form.Item name="ontologyLayerId" label="本体分层" rules={[{ required: true }]}>
                    <Select options={ontologyLayerOptions} placeholder="选择本体分层" />
                  </Form.Item>
                  <Form.Item name="subClassOf" label="上位类">
                    <Select allowClear showSearch options={parentOptions} placeholder="选择上位类" />
                  </Form.Item>
                </div>
                <div className="ontology-form-row">
                  <Form.Item name="conceptKind" label="概念类型">
                    <Input placeholder="class / abstract-class / role / capability" />
                  </Form.Item>
                  <Form.Item name="abstractConcept" label="抽象类">
                    <Select
                      options={[
                        { value: false, label: '否' },
                        { value: true, label: '是' },
                      ]}
                    />
                  </Form.Item>
                </div>
                <div className="ontology-identity-grid">
                  <div>
                    <span>概念编码</span>
                    <strong>bm:{ontologyPreview.className}</strong>
                  </div>
                  <div>
                    <span>图谱标识</span>
                    <strong>{ontologyPreview.classUri}</strong>
                  </div>
                </div>
              </section>

              <section className="ontology-change-section">
                <div className="ontology-section-head">
                  <strong>字面量属性约束</strong>
                  <span>{drawerPropertyCount} 项</span>
                </div>
                <Space className="ontology-inline-actions" wrap>
                  <Button icon={<PlusOutlined />} onClick={addPropertyRow}>
                    添加字面量属性
                  </Button>
                  <Button onClick={autoCompletePropertyRdf}>补全 IRI</Button>
                </Space>
                <Table
                  size="small"
                  rowKey="rowId"
                  dataSource={propertyRows}
                  pagination={false}
                  scroll={{ x: 760 }}
                  locale={{ emptyText: '暂无字面量属性约束' }}
                  columns={propertyTableColumns(valueSetOptions, updatePropertyRow, deletePropertyRow)}
                />
              </section>

              <section className="ontology-change-section">
                <div className="ontology-section-head">
                  <strong>对象属性约束</strong>
                  <span>{drawerRelationCount} 项</span>
                </div>
                <Space className="ontology-inline-actions" wrap>
                  <Button icon={<PlusOutlined />} onClick={addRelationRow}>
                    添加对象关系
                  </Button>
                  <Button onClick={autoCompleteRelationRdf}>补全 IRI</Button>
                </Space>
                <Table
                  size="small"
                  rowKey="rowId"
                  dataSource={relationRows}
                  pagination={false}
                  scroll={{ x: 1160 }}
                  locale={{ emptyText: '暂无对象属性约束' }}
                  columns={relationTableColumns(targetOptions, updateRelationRow, deleteRelationRow)}
                />
              </section>

              {draftValidation.errors.length || draftValidation.warnings.length || serverValidationReport ? (
                <section className="ontology-change-section ontology-edit-diagnostics">
                  {draftValidation.errors.length || draftValidation.warnings.length ? <DraftValidationPanel report={draftValidation} /> : null}
                  {serverValidationReport ? <ServerValidationPanel report={serverValidationReport} /> : null}
                </section>
              ) : null}

              {changeProposal ? (
                <section className="ontology-change-section ontology-change-proposal">
                  <div className="ontology-section-head">
                    <strong>YAML 变更建议</strong>
                    <span>确认后再合并到领域 YAML</span>
                  </div>
                  <pre>{changeProposal}</pre>
                </section>
              ) : null}

              <div className="ontology-edit-actions">
                <Space size={[8, 8]} wrap>
                  <Button onClick={() => setDrawerOpen(false)}>取消</Button>
                  <Button
                    type="primary"
                    htmlType="submit"
                    icon={<SaveOutlined />}
                    loading={saving}
                    disabled={!canPersist || Boolean(draftValidation.errors.length)}
                  >
                    保存并校验
                  </Button>
                  <Button
                    loading={validating}
                    disabled={Boolean(draftValidation.errors.length)}
                    onClick={() => {
                      void form.validateFields().then(validateOntologyConcept)
                    }}
                  >
                    后端 dry-run 校验
                  </Button>
                  <Button
                    icon={<FileTextOutlined />}
                    loading={saving}
                    onClick={() => {
                      void form.validateFields().then(generateChangeProposal)
                    }}
                  >
                    生成 YAML 建议
                  </Button>
                </Space>
              </div>
          </div>
        </Form>
      </Modal>
    </div>
  )
}

function splitLines(value?: string) {
  return String(value || '')
    .split(/\r?\n/)
    .map((line) => line.trim())
    .filter((row): row is NonNullable<typeof row> => Boolean(row))
}

function ontologyConceptSummaries(objects: WorkspaceObject[]): OntologyConceptSummary[] {
  return objects.map((object) => ({
    id: object.id,
    label: object.displayName || object.id,
    layer: object.ontologyLayer || '领域概念',
    kind: object.conceptKind || (object.abstractConcept ? 'abstract-class' : 'class'),
    definition: object.definition || '',
    source: object.source || 'domain-yaml',
  }))
}

function ClassDefinitionPanel({
  object,
  definition,
  classPath,
  parentLabel,
  childCount,
  propertySummaries,
  relationSummaries,
  referenceSummaries,
  canPersist,
  saving,
  onOpenEditor,
  onAddConcept,
  onNavigateGraph,
  onDelete,
}: {
  object: WorkspaceObject
  definition: string
  classPath: string[]
  parentLabel: string
  childCount: number
  propertySummaries: OntologyFeatureSummary[]
  relationSummaries: OntologyFeatureSummary[]
  referenceSummaries: OntologyReferenceSummary[]
  canPersist: boolean
  saving: boolean
  onOpenEditor: () => void
  onAddConcept: () => void
  onNavigateGraph: () => void
  onDelete: () => void
}) {
  const directPropertySummaries = propertySummaries.filter((item) => !item.inherited)
  const inheritedPropertySummaries = propertySummaries.filter((item) => item.inherited)
  const directRelationSummaries = relationSummaries.filter((item) => !item.inherited)
  const inheritedRelationSummaries = relationSummaries.filter((item) => item.inherited)
  const assertedAxioms = splitLines(object.axioms?.join('\n') || '')
  const directRestrictionCount = directPropertySummaries.length + directRelationSummaries.length
  const inheritedRestrictionCount = inheritedPropertySummaries.length + inheritedRelationSummaries.length
  return (
    <div className="ontology-class-detail">
      <header className="ontology-class-detail-head">
        <div>
          <Typography.Text className="ontology-kicker">类定义</Typography.Text>
          <Typography.Title level={4}>{object.displayName || object.id}</Typography.Title>
          <div className="ontology-class-id">{object.id}</div>
        </div>
        <Space size={[8, 8]} wrap className="ontology-class-actions">
          <Button type="primary" icon={<EditOutlined />} onClick={onOpenEditor} disabled={!canPersist}>
            编辑类
          </Button>
          <Button icon={<PlusOutlined />} onClick={onAddConcept} disabled={!canPersist}>
            新增类
          </Button>
          <Popconfirm
            title="删除本体概念"
            description="只有未被其他类或属性引用的概念可以删除。"
            okText="删除"
            cancelText="取消"
            onConfirm={onDelete}
          >
            <Button danger icon={<DeleteOutlined />} loading={saving} disabled={!canPersist}>
              删除
            </Button>
          </Popconfirm>
        </Space>
      </header>

      <section className="ontology-class-section ontology-class-definition">
        <strong>定义</strong>
        <p>{definition}</p>
      </section>

      <div className="ontology-class-path">
        {classPath.map((item, index) => (
          <span key={`${item}-${index}`}>{item}</span>
        ))}
      </div>

      <div className="ontology-class-frame-grid">
        <div className="ontology-class-frame-main">
          <AxiomSection
            title="上位类"
            count={1}
            items={[{
              kind: parentLabel ? 'asserted' : 'implicit',
              expression: parentLabel || '本体根类 owl:Thing',
              source: parentLabel ? '当前类声明' : '隐式上位类',
            }]}
          />
          <AxiomSection
            title="数据属性"
            count={directPropertySummaries.length}
            items={axiomRowsFromFeatures(directPropertySummaries, 'asserted', '当前类声明')}
            emptyText="当前类没有声明数据属性。"
          />
          <AxiomSection
            title="对象关系"
            count={directRelationSummaries.length}
            items={axiomRowsFromFeatures(directRelationSummaries, 'asserted', '当前类声明')}
            emptyText="当前类没有声明对象关系。"
          />
          {assertedAxioms.length ? (
            <AxiomSection
              title="其他约束"
              count={assertedAxioms.length}
              items={assertedAxioms.map((axiom) => ({ kind: 'asserted', expression: axiom, source: '领域 YAML' }))}
            />
          ) : null}
          {inheritedPropertySummaries.length || inheritedRelationSummaries.length ? (
            <AxiomSection
              title="继承约束"
              count={inheritedRestrictionCount}
              items={[
                ...axiomRowsFromFeatures(inheritedPropertySummaries, 'inherited'),
                ...axiomRowsFromFeatures(inheritedRelationSummaries, 'inherited'),
              ]}
            />
          ) : null}
        </div>

        <aside className="ontology-class-reference-panel">
          <section>
            <strong>使用情况</strong>
            <div className="ontology-reference-facts">
              <div>
                <span>子类数</span>
                <strong>{childCount}</strong>
                <small>由左侧类层级维护</small>
              </div>
              <div>
                <span>当前约束</span>
                <strong>{directRestrictionCount}</strong>
                <small>本类声明</small>
              </div>
              <div>
                <span>继承约束</span>
                <strong>{inheritedRestrictionCount}</strong>
                <small>来自上位类</small>
              </div>
            </div>
          </section>

          <section>
            <strong>引用</strong>
            <ReferenceList items={referenceSummaries} />
          </section>

          <section>
            <strong>实例证据</strong>
            <p className="ontology-class-note">实例证据按 Case / 事件锚点在知识图谱中查看，本页不展开个体数据。</p>
            <Button onClick={onNavigateGraph}>打开知识图谱</Button>
          </section>
        </aside>
      </div>
    </div>
  )
}

function AxiomSection({
  title,
  count,
  items,
  emptyText,
}: {
  title: string
  count: number
  items: Array<{ kind: string; expression: string; source: string }>
  emptyText?: string
}) {
  return (
    <section className="ontology-class-section">
      <div className="ontology-class-section-head">
        <strong>{title}</strong>
        <span>{count}</span>
      </div>
      {items.length ? (
        <div className="ontology-axiom-frame-list">
          {items.map((item, index) => (
            <div key={`${item.kind}-${item.expression}-${index}`}>
              <strong>{item.expression}</strong>
              <small>{item.source}</small>
            </div>
          ))}
        </div>
      ) : (
        <div className="ontology-frame-empty">{emptyText || '没有声明。'}</div>
      )}
    </section>
  )
}

function ReferenceList({ items }: { items: OntologyReferenceSummary[] }) {
  if (!items.length) {
    return <div className="ontology-frame-empty">没有被其他类或对象属性引用。</div>
  }
  return (
    <div className="ontology-reference-list">
      {items.map((item, index) => (
        <div key={`${item.kind}-${item.label}-${index}`}>
          <code>{item.kind}</code>
          <strong>{item.label}</strong>
          <small>{item.detail}</small>
        </div>
      ))}
    </div>
  )
}

function axiomRowsFromFeatures(items: OntologyFeatureSummary[], kind: string, fallbackSource = '') {
  return items.map((item) => ({
    kind,
    expression: item.label,
    source: item.inherited ? `继承自 ${item.sourceClassLabel}` : fallbackSource || item.sourceClassLabel,
  }))
}

function InlineTags({ items, color }: { items: string[]; color?: string }) {
  const values = items.map(textValue).filter(Boolean)
  if (!values.length) {
    return <Typography.Text type="secondary">-</Typography.Text>
  }
  return (
    <Space size={[4, 4]} wrap>
      {values.map((item, index) => (
        <Tag key={`${item}-${index}`} color={color}>{item}</Tag>
      ))}
    </Space>
  )
}

function propertyTableColumns(
  valueSetOptions: { value: string; label: string }[],
  updatePropertyRow: (rowId: string, patch: Partial<OntologyPropertyRow>) => void,
  deletePropertyRow: (rowId: string) => void,
) {
  return [
    {
      title: '属性名',
      dataIndex: 'property',
      width: 260,
      render: (_: unknown, row: OntologyPropertyRow) => (
        <div className="ontology-field-stack">
          <Input
            value={row.property}
            placeholder="objectIdentifier"
            onChange={(event) => {
              const property = event.target.value
              updatePropertyRow(row.rowId, {
                property,
                rdfProperty: row.rdfProperty.trim() ? row.rdfProperty : property ? `has${pascalName(property)}` : '',
              })
            }}
          />
          <Input
            size="small"
            value={row.rdfProperty}
            placeholder="hasObjectIdentifier"
            onChange={(event) => updatePropertyRow(row.rowId, { rdfProperty: event.target.value })}
          />
          {row.label ? <small>{row.label}</small> : null}
        </div>
      ),
    },
    {
      title: '类型',
      dataIndex: 'type',
      width: 140,
      render: (_: unknown, row: OntologyPropertyRow) => (
        <Select
          value={row.type || 'string'}
          onChange={(type) => updatePropertyRow(row.rowId, { type, enumName: type === 'enum' ? row.enumName : '' })}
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
      width: 180,
      render: (_: unknown, row: OntologyPropertyRow) => (
        <Select
          showSearch
          allowClear
          value={row.enumName || undefined}
          disabled={row.type !== 'enum'}
          placeholder="选择 valueSet"
          options={valueSetOptions}
          onChange={(enumName) => updatePropertyRow(row.rowId, { enumName: enumName || '' })}
        />
      ),
    },
    {
      title: '基数',
      dataIndex: 'cardinality',
      width: 120,
      render: (_: unknown, row: OntologyPropertyRow) => (
        <Select
          value={row.cardinality || 'zero-or-one'}
          onChange={(cardinality) => updatePropertyRow(row.rowId, cardinalityPatch(cardinality))}
          options={cardinalityOptions}
        />
      ),
    },
    {
      title: '操作',
      width: 80,
      render: (_: unknown, row: OntologyPropertyRow) => (
        <Button danger size="small" onClick={() => deletePropertyRow(row.rowId)}>
          移除
        </Button>
      ),
    },
  ]
}

function relationTableColumns(
  targetOptions: { value: string; label: string }[],
  updateRelationRow: (rowId: string, patch: Partial<OntologyRelationRow>) => void,
  deleteRelationRow: (rowId: string) => void,
) {
  return [
    {
      title: '关系名',
      dataIndex: 'name',
      width: 260,
      render: (_: unknown, row: OntologyRelationRow) => (
        <div className="ontology-field-stack">
          <Input
            value={row.name}
            placeholder="semanticRelation"
            onChange={(event) => {
              const name = event.target.value
              updateRelationRow(row.rowId, {
                name,
                rdfProperty: row.rdfProperty.trim() ? row.rdfProperty : name ? `has${pascalName(name)}` : '',
              })
            }}
          />
          <Input
            size="small"
            value={row.rdfProperty}
            placeholder="hasCapability"
            onChange={(event) => updateRelationRow(row.rowId, { rdfProperty: event.target.value })}
          />
          {row.label ? <small>{row.label}</small> : null}
        </div>
      ),
    },
    {
      title: '目标对象',
      dataIndex: 'targetObject',
      width: 220,
      render: (_: unknown, row: OntologyRelationRow) => (
        <Select
          showSearch
          value={row.targetObject || undefined}
            placeholder="TargetClass"
          options={targetOptions}
          onChange={(targetObject) => updateRelationRow(row.rowId, { targetObject })}
        />
      ),
    },
    {
      title: 'inverseOf',
      dataIndex: 'inverseOf',
      width: 190,
      render: (_: unknown, row: OntologyRelationRow) => (
        <div className="ontology-field-stack">
          <Input value={row.inverseOf} placeholder="inverseRelation" onChange={(event) => updateRelationRow(row.rowId, { inverseOf: event.target.value })} />
          {row.inverseLabel ? <small>{row.inverseLabel}</small> : null}
        </div>
      ),
    },
    {
      title: '基数',
      dataIndex: 'cardinality',
      width: 120,
      render: (_: unknown, row: OntologyRelationRow) => (
        <Select
          value={row.cardinality || 'many'}
          onChange={(cardinality) => updateRelationRow(row.rowId, cardinalityPatch(cardinality))}
          options={cardinalityOptions}
        />
      ),
    },
    {
      title: 'OWL',
      dataIndex: 'propertyChain',
      width: 260,
      render: (_: unknown, row: OntologyRelationRow) => (
        <div className="ontology-field-stack">
          <Checkbox
            checked={row.transitive}
            onChange={(event) => updateRelationRow(row.rowId, { transitive: event.target.checked })}
          >
            transitive
          </Checkbox>
          <Input
            size="small"
            value={row.propertyChain}
            placeholder="firstRelation -> secondRelation"
            onChange={(event) => updateRelationRow(row.rowId, { propertyChain: event.target.value })}
          />
        </div>
      ),
    },
    {
      title: '操作',
      width: 80,
      render: (_: unknown, row: OntologyRelationRow) => (
        <Button danger size="small" onClick={() => deleteRelationRow(row.rowId)}>
          移除
        </Button>
      ),
    },
  ]
}

function DraftValidationPanel({ report }: { report: DraftValidationReport }) {
  const issueItems = [...report.errors, ...report.warnings]
  const title = report.errors.length
    ? `${report.errors.length} 个阻断项`
    : report.warnings.length
      ? `${report.warnings.length} 个提示项`
      : '草稿可保存'
  return (
    <div className={`ontology-draft-validation ${report.errors.length ? 'has-error' : report.warnings.length ? 'has-warning' : 'is-pass'}`}>
      <div className="ontology-draft-validation-head">
        <div>
          <span>草稿校验</span>
          <strong>{title}</strong>
        </div>
        <Space size={[4, 4]} wrap>
          <Tag color={report.errors.length ? 'red' : 'green'}>{report.errors.length} error</Tag>
          <Tag color={report.warnings.length ? 'gold' : 'green'}>{report.warnings.length} warning</Tag>
          <Tag>{report.passes.length} pass</Tag>
        </Space>
      </div>
      <div className="ontology-draft-validation-list">
        {(issueItems.length ? issueItems : report.passes.slice(0, 3)).map((item) => (
          <div key={`${item.severity}-${item.label}-${item.message}`}>
            <Tag color={validationSeverityColor(item.severity)}>{item.severity}</Tag>
            <span>{item.label}</span>
            <small>{item.message}</small>
          </div>
        ))}
      </div>
    </div>
  )
}

function ServerValidationPanel({ report }: { report: JsonMap }) {
  const diagnostics = listOfMaps(report.diagnostics)
  const summary = mapValue(report.summary)
  const changeSet = mapValue(report.changeSet)
  const status = textValue(report.status)
  const statusColor = status === 'fail' ? 'red' : status === 'warning' ? 'gold' : 'green'
  const visibleDiagnostics = diagnostics.slice(0, 5)
  return (
    <div className={`ontology-server-validation status-${status || 'unknown'}`}>
      <div className="ontology-server-validation-head">
        <div>
          <span>后端 dry-run 校验</span>
          <strong>{status || 'unknown'}</strong>
          <small>未写入 YAML，未触发生成链路</small>
        </div>
        <Space size={[4, 4]} wrap>
          <Tag color={statusColor}>{status || 'unknown'}</Tag>
          <Tag color={numberValue(summary.errorCount) ? 'red' : 'green'}>{numberValue(summary.errorCount)} error</Tag>
          <Tag color={numberValue(summary.warningCount) ? 'gold' : 'green'}>{numberValue(summary.warningCount)} warning</Tag>
        </Space>
      </div>
      <div className="ontology-server-validation-list">
        {visibleDiagnostics.length ? visibleDiagnostics.map((row) => (
          <div key={`${textValue(row.code)}-${textValue(row.message)}`}>
            <Tag color={validationSeverityColor(textValue(row.severity) as DraftValidationItem['severity'])}>{textValue(row.severity)}</Tag>
            <span>{textValue(row.message)}</span>
            <small>{listValue(row.items).map(textValue).slice(0, 3).join(' / ') || textValue(row.suggestion) || '-'}</small>
          </div>
        )) : (
          <div>
            <Tag color="green">pass</Tag>
            <span>领域 YAML 结构可应用</span>
            <small>domain/range/subClassOf/inverse/cardinality 检查通过。</small>
          </div>
        )}
      </div>
      <ChangeSetPreview changeSet={changeSet} />
    </div>
  )
}

function ChangeSetPreview({ changeSet }: { changeSet: JsonMap }) {
  if (changeSet.available === false) {
    return (
      <div className="ontology-change-set">
        <span>变更影响</span>
        <Typography.Text type="secondary">{textValue(changeSet.reason) || '草稿无法计算影响面。'}</Typography.Text>
      </div>
    )
  }
  const datatype = mapValue(changeSet.datatypeProperties)
  const object = mapValue(changeSet.objectProperties)
  const classFields = listValue(changeSet.changedClassFields).map(textValue)
  return (
    <div className="ontology-change-set">
      <div className="ontology-change-set-head">
        <div>
          <span>变更影响</span>
          <strong>{textValue(changeSet.classAction) || 'updated'} {textValue(changeSet.classId)}</strong>
        </div>
        <Tag>{listValue(changeSet.sections).length || 3} sections</Tag>
      </div>
      <div className="ontology-change-set-grid">
        <ChangeSetMetric label="类字段" values={classFields} fallback="字段不变" />
        <ChangeSetMetric label="数据属性" values={propertyDiffLabels(datatype)} fallback="无字面量属性变化" />
        <ChangeSetMetric label="对象属性" values={propertyDiffLabels(object)} fallback="无对象关系变化" />
      </div>
    </div>
  )
}

function ChangeSetMetric({ label, values, fallback }: { label: string; values: string[]; fallback: string }) {
  return (
    <div>
      <span>{label}</span>
      <InlineTags items={values.length ? values : [fallback]} />
    </div>
  )
}

function propertyDiffLabels(diff: JsonMap) {
  return [
    ...listValue(diff.added).map((value) => `新增 ${textValue(value)}`),
    ...listValue(diff.removed).map((value) => `删除 ${textValue(value)}`),
    ...listValue(diff.changed).map((value) => `修改 ${textValue(value)}`),
  ]
}

function draftObjectFromValues(
  values: OntologyConceptFormValues,
  propertyRows: OntologyPropertyRow[],
  relationRows: OntologyRelationRow[],
): WorkspaceObject {
  const id = sanitizeClassName(values.id)
  return {
    id,
    displayName: values.displayName?.trim() || id,
    definition: values.definition?.trim() || '',
    ontologyLayer: values.ontologyLayer?.trim() || '',
    ontologyLayerId: values.ontologyLayerId?.trim() || layerIdForLabel(values.ontologyLayer || ''),
    subClassOf: values.subClassOf?.trim() || '',
    conceptKind: values.conceptKind?.trim() || '',
    abstractConcept: Boolean(values.abstractConcept),
    propertyTypes: serializePropertyTypes(propertyRows),
    relationTypes: serializeRelationTypes(relationRows),
  }
}

function propertyLabelsForObject(object: WorkspaceObject): string[] {
  if (object.propertyTypes?.length) {
    return object.propertyTypes
      .map((property) => {
        const name = firstNonBlank(property.label, property.name, property.id, property.rdfProperty)
        const type = firstNonBlank(property.type, property.enumName)
        return type ? `${name}: ${type}` : name
      })
      .filter(Boolean)
  }
  return parsePropertyRows(object.properties || [])
    .map((property) => {
      const name = firstNonBlank(property.property, property.rdfProperty)
      return property.type ? `${name}: ${property.type}` : name
    })
    .filter(Boolean)
}

function relationLabelsForObject(object: WorkspaceObject, objects: WorkspaceObject[]): string[] {
  const objectById = new Map(objects.map((object) => [object.id, object]))
  if (object.relationTypes?.length) {
    return object.relationTypes
      .filter((relation) => !isTaxonomyRelation(relation))
      .map((relation) => {
        const name = firstNonBlank(relation.label, relation.name, relation.id, relation.rdfProperty)
        const target = textValue(relation.targetObjectType)
        const targetLabel = objectById.get(target)?.displayName || target
        return targetLabel ? `${name} -> ${targetLabel}` : name
      })
      .filter(Boolean)
  }
  return parseRelationRows(object.relations || [], object.id)
    .map((relation) => {
      const name = firstNonBlank(relation.name, relation.rdfProperty)
      const targetLabel = objectById.get(relation.targetObject)?.displayName || relation.targetObject
      return targetLabel ? `${name} -> ${targetLabel}` : name
    })
    .filter(Boolean)
}

function propertySummariesForObject(object: WorkspaceObject, objects: WorkspaceObject[]): OntologyFeatureSummary[] {
  return objectLineageForFeatures(object, objects).flatMap((sourceObject) =>
    propertyLabelsForObject(sourceObject).map((label) => featureSummary(label, sourceObject, sourceObject.id !== object.id)),
  )
}

function relationSummariesForObject(object: WorkspaceObject, objects: WorkspaceObject[]): OntologyFeatureSummary[] {
  return objectLineageForFeatures(object, objects).flatMap((sourceObject) =>
    relationLabelsForObject(sourceObject, objects).map((label) => featureSummary(label, sourceObject, sourceObject.id !== object.id)),
  )
}

function objectLineageForFeatures(object: WorkspaceObject, objects: WorkspaceObject[]): WorkspaceObject[] {
  const objectById = new Map(objects.map((candidate) => [candidate.id, candidate]))
  const lineage: WorkspaceObject[] = []
  let current: WorkspaceObject | undefined = object
  let guard = 0
  while (current && guard < objects.length + 1) {
    lineage.push(current)
    const parentId = parentIdForObject(current)
    current = parentId ? objectById.get(parentId) : undefined
    guard += 1
  }
  return lineage
}

function featureSummary(label: string, sourceObject: WorkspaceObject, inherited: boolean): OntologyFeatureSummary {
  return {
    label,
    sourceClassId: sourceObject.id,
    sourceClassLabel: sourceObject.displayName || sourceObject.id,
    inherited,
  }
}

function referenceSummariesForObject(object: WorkspaceObject, objects: WorkspaceObject[]): OntologyReferenceSummary[] {
  const references: OntologyReferenceSummary[] = []
  const children = childObjectsForClass(object.id, objects)
  if (children.length) {
    references.push({
      kind: '上位引用',
      label: '作为上位类',
      detail: `${children.length} 个子类在左侧类层级中维护`,
    })
  }

  objects.forEach((sourceObject) => {
    relationReferencesToClass(sourceObject, object.id, objects).forEach((reference) => references.push(reference))
  })

  return references.sort((a, b) => `${a.kind}:${a.label}`.localeCompare(`${b.kind}:${b.label}`))
}

function relationReferencesToClass(sourceObject: WorkspaceObject, targetClassId: string, objects: WorkspaceObject[]): OntologyReferenceSummary[] {
  const sourceLabel = sourceObject.displayName || sourceObject.id
  const objectById = new Map(objects.map((candidate) => [candidate.id, candidate]))
  if (sourceObject.relationTypes?.length) {
    return sourceObject.relationTypes
      .filter((relation) => !isTaxonomyRelation(relation))
      .filter((relation) => textValue(relation.targetObjectType) === targetClassId)
      .map((relation) => {
        const relationName = firstNonBlank(relation.label, relation.name, relation.id, relation.rdfProperty)
        return {
          kind: '关系目标',
          label: `${sourceLabel} / ${relationName}`,
          detail: `${firstNonBlank(relation.rdfProperty, relation.name, relation.id)} -> ${classReferenceLabel(targetClassId, objects)}`,
        }
      })
  }
  return parseRelationRows(sourceObject.relations || [], sourceObject.id)
    .filter((relation) => relation.targetObject === targetClassId)
    .map((relation) => {
      const targetLabel = objectById.get(relation.targetObject)?.displayName || relation.targetObject
      return {
        kind: '关系目标',
        label: `${sourceLabel} / ${firstNonBlank(relation.label, relation.name, relation.rdfProperty)}`,
        detail: `${firstNonBlank(relation.rdfProperty, relation.name)} -> ${targetLabel}`,
      }
    })
}

function classPathForObject(object: WorkspaceObject, objects: WorkspaceObject[]): string[] {
  const objectById = new Map(objects.map((candidate) => [candidate.id, candidate]))
  const path: string[] = []
  let current: WorkspaceObject | undefined = object
  let guard = 0
  while (current && guard < objects.length + 1) {
    path.unshift(current.displayName ? `${current.displayName} · ${current.id}` : current.id)
    const parentId = parentIdForObject(current)
    current = parentId ? objectById.get(parentId) : undefined
    guard += 1
  }
  return path
}

function classReferenceLabel(classId: string, objects: WorkspaceObject[]) {
  if (!classId) return ''
  const object = objects.find((candidate) => candidate.id === classId)
  return object?.displayName ? `${object.displayName} · ${object.id}` : classId
}

function buildDictionaryTree(objects: WorkspaceObject[], visibleIds: Set<string>): OntologyDictionaryTreeNode[] {
  const objectById = new Map(objects.map((object) => [object.id, object]))
  const visibleWithAncestors = new Set<string>()
  visibleIds.forEach((id) => {
    let currentId = id
    let guard = 0
    while (currentId && guard < objects.length + 1) {
      visibleWithAncestors.add(currentId)
      const current = objectById.get(currentId)
      currentId = current ? parentIdForObject(current) : ''
      guard += 1
    }
  })

  const childrenByParent = new Map<string, WorkspaceObject[]>()
  objects.forEach((object) => {
    if (!visibleWithAncestors.has(object.id)) return
    const parentId = parentIdForObject(object)
    const parentVisible = parentId && visibleWithAncestors.has(parentId)
    const bucket = parentVisible ? parentId : '__root__'
    childrenByParent.set(bucket, [...(childrenByParent.get(bucket) || []), object])
  })

  const build = (parentId: string): OntologyDictionaryTreeNode[] =>
    (childrenByParent.get(parentId) || [])
      .sort(compareObjectsForTree)
      .map((object) => {
        const children = build(object.id)
        return {
          key: object.id,
          title: <DictionaryTreeTitle object={object} />,
          ...(children.length ? { children } : {}),
        }
      })

  return build('__root__')
}

function DictionaryTreeTitle({ object }: { object: WorkspaceObject }) {
  return (
    <span className="ontology-tree-title">
      <strong>{object.displayName || object.id}</strong>
      <small>{object.id}</small>
    </span>
  )
}

function compareObjectsForTree(a: WorkspaceObject, b: WorkspaceObject) {
  return (a.displayName || a.id).localeCompare(b.displayName || b.id)
}

function definitionForObject(object: WorkspaceObject, conceptRows: OntologyConceptSummary[]) {
  return object.definition || conceptRows.find((row) => row.id === object.id)?.definition || '待补充语义定义'
}

function firstNonBlank(...values: unknown[]): string {
  for (const value of values) {
    const text = textValue(value).trim()
    if (text) return text
  }
  return ''
}

function textValue(value: unknown): string {
  if (typeof value === 'string') return value
  if (value === null || value === undefined) return ''
  return String(value)
}

function numberValue(value: unknown): number {
  const parsed = Number(value)
  return Number.isFinite(parsed) ? parsed : 0
}

function listValue(value: unknown): unknown[] {
  return Array.isArray(value) ? value : []
}

function mapValue(value: unknown): JsonMap {
  if (value && typeof value === 'object' && !Array.isArray(value)) return value as JsonMap
  return {}
}

function listOfMaps(value: unknown): JsonMap[] {
  return listValue(value).filter((item): item is JsonMap => Boolean(item) && typeof item === 'object' && !Array.isArray(item))
}

function mutationReportMessage(report: JsonMap, fallback: string) {
  const generation = mapValue(report.generation)
  const generator = mapValue(generation.generator)
  const diagnostics = listOfMaps(report.diagnostics)
  const issueCount = diagnostics
    .filter((row) => ['error', 'warning'].includes(textValue(row.severity)))
    .reduce((total, row) => total + numberValue(row.count), 0)
  const status = textValue(generation.status || generator.status)
  if (status && issueCount === 0) return `${fallback}；生成链路 ${status}，无结构诊断问题`
  if (status) return `${fallback}；生成链路 ${status}，诊断项 ${issueCount} 个`
  return fallback
}

function serverValidationMessage(report: JsonMap) {
  const summary = mapValue(report.summary)
  const status = textValue(report.status)
  const errors = numberValue(summary.errorCount)
  const warnings = numberValue(summary.warningCount)
  if (status === 'pass') return '后端 dry-run 校验通过，未写入 YAML'
  if (errors) return `后端校验发现 ${errors} 个阻断项`
  if (warnings) return `后端校验通过，但有 ${warnings} 个提示项`
  return '后端 dry-run 校验完成'
}

const RDF_PREFIX = 'http://www.semanticweb.org/ocap/ontology#'

function cardinalityPatch(cardinality: string) {
  switch (cardinality) {
    case 'zero-or-one':
      return { cardinality, minCardinality: '', maxCardinality: '1' }
    case 'exactly-one':
      return { cardinality, minCardinality: '1', maxCardinality: '1' }
    case 'one-or-more':
      return { cardinality, minCardinality: '1', maxCardinality: '' }
    default:
      return { cardinality, minCardinality: '', maxCardinality: '' }
  }
}

function newRowId(prefix: string) {
  return `${prefix}-${Date.now()}-${Math.random().toString(36).slice(2, 8)}`
}

function propertyRowsFromObject(object: WorkspaceObject): OntologyPropertyRow[] {
  if (object.propertyTypes?.length) {
    return object.propertyTypes
      .map((property, index) => {
        const id = textValue(property.id || property.name)
        if (!id) return null
        return {
          rowId: `property-${index}-${id}`,
          property: id,
          label: textValue(property.label),
          rdfProperty: textValue(property.rdfProperty) || `has${pascalName(id)}`,
          column: textValue(property.sourceField),
          type: textValue(property.type) || 'string',
          enumName: textValue(property.enumName),
          cardinality: textValue(property.cardinality) || 'zero-or-one',
          minCardinality: textValue(property.minCardinality),
          maxCardinality: textValue(property.maxCardinality),
          notes: textValue(property.raw),
        }
      })
      .filter((row): row is OntologyPropertyRow => Boolean(row))
  }
  return parsePropertyRows(object.properties || [])
}

function relationRowsFromObject(object: WorkspaceObject): OntologyRelationRow[] {
  if (object.relationTypes?.length) {
    return object.relationTypes
      .filter((relation) => !isTaxonomyRelation(relation))
      .map((relation, index) => {
        const id = textValue(relation.id || relation.name)
        if (!id && !relation.sourceField && !relation.targetObjectType) return null
        return {
          rowId: `relation-${index}-${id || 'draft'}`,
          name: id,
          label: textValue(relation.label),
          rdfProperty: textValue(relation.rdfProperty) || (id ? `has${pascalName(id)}` : ''),
          sourceColumn: textValue(relation.sourceField),
          targetObject: textValue(relation.targetObjectType),
          cardinality: textValue(relation.cardinality) || 'many',
          minCardinality: textValue(relation.minCardinality),
          maxCardinality: textValue(relation.maxCardinality),
          inverseOf: textValue(relation.inverseOf),
          inverseLabel: textValue(relation.inverseLabel),
          relationKind: textValue(relation.relationKind) || 'semantic-relation',
          semanticMeaning: textValue(relation.semanticMeaning),
          transitive: Boolean(relation.transitive),
          propertyChain: listValue(relation.propertyChain).map(textValue).join(' -> '),
        }
      })
      .filter((row): row is OntologyRelationRow => Boolean(row))
  }
  return parseRelationRows(object.relations || [], object.id)
}

function parsePropertyRows(lines: string[]): OntologyPropertyRow[] {
  return lines
    .map((line, index) => {
      const parsed = parseProperty(line)
      if (!parsed?.property) return null
      return {
        rowId: `property-${index}-${parsed.property}`,
        property: parsed.property,
        label: '',
        rdfProperty: parsed.rdfProperty || `has${pascalName(parsed.property)}`,
        column: parsed.column,
        type: parsed.type || 'string',
        enumName: parsed.enumName || '',
        cardinality: 'zero-or-one',
        minCardinality: '',
        maxCardinality: '1',
        notes: '',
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
        label: '',
        rdfProperty: parsed.rdfProperty || (parsed.name ? `has${pascalName(parsed.name)}` : ''),
        sourceColumn: parsed.sourceColumn,
        targetObject: parsed.targetObject,
        cardinality: parsed.cardinality || 'many-to-one',
        minCardinality: '',
        maxCardinality: '',
        inverseOf: '',
        inverseLabel: '',
        relationKind: 'semantic-relation',
        semanticMeaning: '',
        transitive: false,
        propertyChain: '',
      }
    })
    .filter((row): row is OntologyRelationRow => (row ? !isTaxonomyRelation(row) : false))
}

function serializePropertyRows(rows: OntologyPropertyRow[]) {
  return rows
    .map((row) => ({
      property: row.property.trim(),
      rdfProperty: row.rdfProperty.trim(),
      column: row.column.trim() || row.property.trim(),
      type: row.type.trim() || 'string',
      enumName: row.enumName.trim(),
      cardinality: row.cardinality.trim(),
      minCardinality: row.minCardinality.trim(),
      maxCardinality: row.maxCardinality.trim(),
      notes: row.notes.trim(),
    }))
    .filter((row) => row.property || row.rdfProperty)
    .map((row) => {
      const rdfProperty = row.rdfProperty || (row.property ? `has${pascalName(row.property)}` : '')
      const enumSuffix = row.type === 'enum' && row.enumName ? `:${row.enumName}` : ''
      return `${row.property}=${rdfProperty}:${row.column}:${row.type}${enumSuffix}`
    })
}

function serializePropertyTypes(rows: OntologyPropertyRow[]): PropertyType[] {
  return rows
    .map((row) => ({
      id: row.property.trim(),
      name: row.property.trim(),
      label: firstNonBlank(row.label, row.property, row.rdfProperty),
      rdfProperty: row.rdfProperty.trim() || (row.property.trim() ? `has${pascalName(row.property)}` : ''),
      sourceField: row.column.trim() || row.property.trim(),
      type: row.type.trim() || 'string',
      enumName: row.enumName.trim(),
      cardinality: row.cardinality.trim() || 'zero-or-one',
      minCardinality: row.minCardinality.trim(),
      maxCardinality: row.maxCardinality.trim(),
      raw: row.notes.trim(),
      required: false,
      unique: false,
      businessKey: false,
    }))
    .filter((row) => row.id || row.rdfProperty)
}

function serializeRelationRows(rows: OntologyRelationRow[]) {
  return rows
    .map((row) => ({
      name: row.name.trim(),
      rdfProperty: row.rdfProperty.trim(),
      sourceColumn: row.sourceColumn.trim() || row.name.trim(),
      targetObject: row.targetObject.trim(),
      cardinality: row.cardinality.trim(),
      inverseOf: row.inverseOf.trim(),
      inverseLabel: row.inverseLabel.trim(),
      relationKind: row.relationKind.trim(),
      semanticMeaning: row.semanticMeaning.trim(),
      transitive: row.transitive,
      propertyChain: parsePropertyChain(row.propertyChain),
    }))
    .filter((row) => row.name || row.rdfProperty || row.targetObject)
    .map((row) => {
      const rdfProperty = row.rdfProperty || (row.name ? `has${pascalName(row.name)}` : '')
      return `${row.name}=${rdfProperty}:${row.sourceColumn}->${row.targetObject}`
    })
}

function serializeRelationTypes(rows: OntologyRelationRow[]): RelationType[] {
  return rows
    .map((row) => ({
      id: row.name.trim(),
      name: row.name.trim(),
      label: firstNonBlank(row.label, row.name, row.rdfProperty),
      rdfProperty: row.rdfProperty.trim() || (row.name.trim() ? `has${pascalName(row.name)}` : ''),
      sourceField: row.sourceColumn.trim() || row.name.trim(),
      targetObjectType: row.targetObject.trim(),
      cardinality: row.cardinality.trim() || 'many',
      minCardinality: row.minCardinality.trim(),
      maxCardinality: row.maxCardinality.trim(),
      inverseOf: row.inverseOf.trim(),
      inverseLabel: row.inverseLabel.trim(),
      direction: 'subject-to-object',
      relationKind: row.relationKind.trim() || 'semantic-relation',
      semanticMeaning: row.semanticMeaning.trim(),
      transitive: row.transitive,
      propertyChain: parsePropertyChain(row.propertyChain),
    }))
    .filter((row) => row.id || row.rdfProperty || row.targetObjectType)
}

function buildYamlChangeProposal(values: {
  id: string
  label: string
  definition: string
  layer: string
  subClassOf: string
  conceptKind: string
  existingId: string
  propertyTypes: PropertyType[]
  relationTypes: RelationType[]
}) {
  const classId = sanitizeClassName(values.id) || 'NewClass'
  const layer = layerIdForLabel(values.layer)
  const lines = [
    `# ${values.existingId ? `Update ${values.existingId}` : `Add ${classId}`}`,
    '# Merge manually into ontology/domain/ocap-mvp-v1.yaml',
    'classes:',
    `  ${classId}:`,
    `    label: ${yamlScalar(values.label || classId)}`,
    `    layer: ${yamlScalar(layer || values.layer || 'context')}`,
    `    notes: ${yamlScalar(values.definition || 'FIXME: 补充这个概念在 OCAP 场景中的稳定含义。')}`,
  ]
  if (values.subClassOf) {
    lines.push(`    subClassOf: ${yamlScalar(values.subClassOf)}`)
  }
  if (values.conceptKind.includes('abstract')) {
    lines.push('    abstract: true')
  }
  if (values.propertyTypes.length) {
    lines.push('', 'datatypeProperties:')
    values.propertyTypes.forEach((property) => {
      const rdfProperty = textValue(property.rdfProperty || property.id)
      if (!rdfProperty) return
      const range = property.type === 'enum' ? 'string' : property.type || 'string'
      lines.push(`  ${rdfProperty}:`)
      lines.push(`    label: ${yamlScalar(property.label || property.name || property.id || rdfProperty)}`)
      lines.push(`    domain: ${classId}`)
      lines.push(`    range: ${yamlScalar(range)}`)
      if (property.type === 'enum' && property.enumName) lines.push(`    valueSet: ${yamlScalar(property.enumName)}`)
      if (property.minCardinality) lines.push(`    minCardinality: ${yamlScalar(property.minCardinality)}`)
      if (property.maxCardinality) lines.push(`    maxCardinality: ${yamlScalar(property.maxCardinality)}`)
      lines.push(`    cardinality: ${yamlScalar(property.cardinality || 'zero-or-one')}`)
      if (property.raw) lines.push(`    notes: ${yamlScalar(property.raw)}`)
    })
  }
  if (values.relationTypes.length) {
    lines.push('', 'objectProperties:')
    values.relationTypes.forEach((relation) => {
      const rdfProperty = textValue(relation.rdfProperty || relation.id)
      if (!rdfProperty) return
      lines.push(`  ${rdfProperty}:`)
      lines.push(`    label: ${yamlScalar(relation.label || relation.name || relation.id || rdfProperty)}`)
      lines.push(`    domain: ${classId}`)
      lines.push(`    range: ${yamlScalar(relation.targetObjectType || 'FIXME_TARGET_CLASS')}`)
      lines.push(`    inverseOf: ${yamlScalar(relation.inverseOf || 'FIXME_INVERSE_PROPERTY')}`)
      lines.push(`    inverseLabel: ${yamlScalar(relation.inverseLabel || 'FIXME_INVERSE_LABEL')}`)
      lines.push('    direction: subject-to-object')
      if (relation.minCardinality) lines.push(`    minCardinality: ${yamlScalar(relation.minCardinality)}`)
      if (relation.maxCardinality) lines.push(`    maxCardinality: ${yamlScalar(relation.maxCardinality)}`)
      lines.push(`    cardinality: ${yamlScalar(relation.cardinality || 'many')}`)
      lines.push(`    relationKind: ${yamlScalar(relation.relationKind || 'FIXME_RELATION_KIND')}`)
      if (relation.transitive) lines.push('    transitive: true')
      if (relation.propertyChain?.length) {
        lines.push('    propertyChain:')
        relation.propertyChain.forEach((property) => lines.push(`      - ${yamlScalar(property)}`))
      }
      lines.push(`    notes: ${yamlScalar(relation.semanticMeaning || 'FIXME: 补充稳定语义说明。')}`)
    })
  }
  return lines.join('\n')
}

function yamlScalar(value: unknown) {
  const text = textValue(value)
  if (!text) return '""'
  return JSON.stringify(text)
}

function parsePropertyChain(value: string) {
  return String(value || '')
    .split(/\s*(?:->|>|,|\n)\s*/)
    .map((item) => item.trim())
    .filter(Boolean)
}

function validatePropertyRows(rows: OntologyPropertyRow[]) {
  for (const row of rows) {
    const hasAny = row.property.trim() || row.rdfProperty.trim()
    if (!hasAny) continue
    if (!row.property.trim()) return '字面量属性缺少属性名。'
    if (!row.rdfProperty.trim()) return `${row.property} 缺少图谱属性。`
    if (!row.type.trim()) return `${row.property} 缺少类型。`
    if (row.type === 'enum' && !row.enumName.trim()) return `${row.property} 是 enum 类型，但未选择字典。`
  }
  return ''
}

function validateRelationRows(rows: OntologyRelationRow[]) {
  for (const row of rows) {
    const hasAny = row.name.trim() || row.rdfProperty.trim() || row.targetObject.trim()
    if (!hasAny) continue
    if (!row.name.trim()) return '对象关系缺少关系名。'
    if (!row.rdfProperty.trim()) return `${row.name} 缺少图谱属性。`
    if (!row.targetObject.trim()) return `${row.name} 缺少目标对象。`
    if (!row.inverseOf.trim()) return `${row.name} 缺少 inverseOf。`
    if (!row.relationKind.trim()) return `${row.name} 缺少语义类型。`
  }
  return ''
}

function buildDraftValidation(
  values: {
    id?: string
    displayName?: string
    definition?: string
    ontologyLayer?: string
    ontologyLayerId?: string
    subClassOf?: string
    conceptKind?: string
    abstractConcept?: boolean
  },
  context: {
    objects: WorkspaceObject[]
    editingId: string
    propertyRows: OntologyPropertyRow[]
    relationRows: OntologyRelationRow[]
  },
): DraftValidationReport {
  const errors: DraftValidationItem[] = []
  const warnings: DraftValidationItem[] = []
  const passes: DraftValidationItem[] = []
  const add = (severity: DraftValidationItem['severity'], label: string, message: string) => {
    const item = { severity, label, message }
    if (severity === 'error') errors.push(item)
    if (severity === 'warning') warnings.push(item)
    if (severity === 'pass') passes.push(item)
  }

  const rawId = textValue(values.id).trim()
  const classId = sanitizeClassName(rawId)
  const layer = layerIdForLabel(textValue(values.ontologyLayerId || values.ontologyLayer).trim())
  const parent = textValue(values.subClassOf).trim()
  const objectIds = new Set(context.objects.map((object) => object.id))
  const isExisting = Boolean(context.editingId)
  const duplicateClass = classId && classId !== context.editingId && objectIds.has(classId)

  if (!rawId) {
    add('error', '概念 ID', '必须填写类 ID。')
  } else if (!classId || rawId !== classId) {
    add('error', '概念 ID', '只能使用以字母开头的英文、数字或下划线，保存后不会自动改名。')
  } else if (duplicateClass) {
    add('error', '概念 ID', `${classId} 已存在。`)
  } else {
    add('pass', '概念 ID', isExisting ? `${classId} 将更新已有类。` : `${classId} 可作为新类保存。`)
  }

  if (!layer) {
    add('error', '本体分层', '必须选择 TBox layer。')
  } else {
    add('pass', '本体分层', `已归入 ${layer}。`)
  }

  if (!textValue(values.definition).trim()) {
    add('warning', '语义定义', '建议补充稳定定义，避免类名替代语义。')
  } else {
    add('pass', '语义定义', '已填写定义。')
  }

  if (parent) {
    if (parent === classId) {
      add('error', '上位类', '类不能继承自己。')
    } else if (!objectIds.has(parent)) {
      add('error', '上位类', `${parent} 不存在。`)
    } else {
      add('pass', '上位类', `subClassOf ${parent}。`)
    }
  } else if (!['upper', 'upper_domain'].includes(layer)) {
    add('warning', '上位类', '非抽象根类建议指定 subClassOf，保持 Protégé 层级可读。')
  }

  const activePropertyRows = context.propertyRows.filter((row) => row.property.trim() || row.rdfProperty.trim())
  const dataPropertyIds = new Set<string>()
  activePropertyRows.forEach((row) => {
    const name = row.property.trim()
    const rdfProperty = row.rdfProperty.trim()
    if (!name) add('error', '数据属性', '有一行缺少属性名。')
    if (!rdfProperty) add('error', '数据属性', `${name || '未命名属性'} 缺少图谱属性。`)
    if (rdfProperty && dataPropertyIds.has(rdfProperty)) add('error', '数据属性', `${rdfProperty} 重复。`)
    if (rdfProperty) dataPropertyIds.add(rdfProperty)
    if (!row.type.trim()) add('error', '数据属性', `${name || rdfProperty} 缺少 range 类型。`)
    if (row.type === 'enum' && !row.enumName.trim()) add('error', '数据属性', `${name || rdfProperty} 是 enum，但缺少字典。`)
  })
  if (activePropertyRows.length) {
    add('pass', '数据属性', `${activePropertyRows.length} 个 datatype property 已检查。`)
  }

  const activeRelationRows = context.relationRows.filter((row) => row.name.trim() || row.rdfProperty.trim() || row.targetObject.trim())
  const objectPropertyIds = new Set<string>()
  activeRelationRows.forEach((row) => {
    const name = row.name.trim()
    const rdfProperty = row.rdfProperty.trim()
    const target = row.targetObject.trim()
    if (!name) add('error', '对象属性', '有一行缺少关系名。')
    if (!rdfProperty) add('error', '对象属性', `${name || '未命名关系'} 缺少图谱属性。`)
    if (rdfProperty && objectPropertyIds.has(rdfProperty)) add('error', '对象属性', `${rdfProperty} 重复。`)
    if (rdfProperty) objectPropertyIds.add(rdfProperty)
    if (!target) {
      add('error', '对象属性', `${name || rdfProperty} 缺少 range。`)
    } else if (!objectIds.has(target)) {
      add('error', '对象属性', `${name || rdfProperty} 的 range ${target} 不存在。`)
    }
    if (!row.inverseOf.trim()) add('error', '对象属性', `${name || rdfProperty} 缺少 inverseOf。`)
    if (!row.relationKind.trim()) add('error', '对象属性', `${name || rdfProperty} 缺少 relationKind。`)
    const propertyChain = parsePropertyChain(row.propertyChain)
    if (row.propertyChain.trim() && propertyChain.length < 2) {
      add('error', 'Property chain', `${name || rdfProperty} 的 propertyChain 至少需要两个对象属性。`)
    }
  })
  if (activeRelationRows.length) {
    add('pass', '对象属性', `${activeRelationRows.length} 个 object property 已检查。`)
  }

  if (!Boolean(values.abstractConcept) && !activePropertyRows.length && !activeRelationRows.length) {
    add('warning', '能力收束', '当前具体类没有属性或关系，确认它不是只作为分类节点存在。')
  }

  return { errors, warnings, passes }
}

function validationSeverityColor(severity: DraftValidationItem['severity']) {
  if (severity === 'error') return 'red'
  if (severity === 'warning') return 'gold'
  return 'green'
}

function buildOntologyPreview(values: { id: string; displayName: string; properties: string; relations: string }) {
  const className = sanitizeClassName(values.id) || 'NewClass'
  const label = values.displayName.trim() || className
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
    properties,
    relations,
  }
}

function sanitizeClassName(value: string) {
  const raw = String(value || '').replace(/[^A-Za-z0-9_]+/g, '')
  if (!raw) return ''
  return raw.charAt(0).toUpperCase() + raw.slice(1)
}
