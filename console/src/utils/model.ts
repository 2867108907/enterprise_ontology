import type { RelationSpec, SourceColumn, Workspace, WorkspaceObject } from '../types'

export function workspaceIsRuntime(workspace?: Workspace | null, activeWorkspaceId?: string) {
  return Boolean(workspace?.canOpen && workspace.id === activeWorkspaceId)
}

export function workspaceIsEditable(workspace?: Workspace | null) {
  return Boolean(workspace?.editable && workspace.templateRole === 'custom_workspace')
}

export function workspaceChipLabel(workspace?: Workspace | null, activeWorkspaceId?: string) {
  if (workspaceIsRuntime(workspace, activeWorkspaceId)) return '运行中'
  if (workspace?.runtimeStatus === 'published_current' || workspace?.status === '已发布运行域') return '已发布'
  if (workspace?.templateRole === 'custom_workspace') return '草稿'
  return '模板'
}

export function parseRelation(raw: string, sourceObject: string): RelationSpec {
  const text = String(raw || '').trim()
  const [namePart = '', rest = ''] = text.split('=', 2)
  const [left = '', targetObject = ''] = rest.split('->', 2)
  const [maybeRdfProperty = '', maybeColumn = ''] = left.split(':', 2)
  const name = namePart.trim()
  const target = targetObject.trim()
  const hasExplicitRdfProperty = Boolean(maybeColumn.trim())
  const column = hasExplicitRdfProperty ? maybeColumn.trim() : maybeRdfProperty.trim()
  const rdfProperty = hasExplicitRdfProperty ? maybeRdfProperty.trim() : name ? `has${pascalName(name)}` : ''
  return {
    id: `${sourceObject}:${name || text}:${column}:${target}`,
    sourceObject,
    name,
    sourceColumn: column,
    targetObject: target,
    cardinality: 'many-to-one',
    rdfProperty,
    raw: text,
    valid: Boolean(name && column && target),
  }
}

export function relationToRaw(relation: Pick<RelationSpec, 'name' | 'sourceColumn' | 'targetObject'>) {
  return `${relation.name.trim()}=${relation.sourceColumn.trim()}->${relation.targetObject.trim()}`
}

export function relationsForWorkspace(workspace?: Workspace | null) {
  const objects = workspace?.modelObjects || []
  return objects.flatMap((object) => (object.relations || []).map((raw) => parseRelation(raw, object.id)))
}

export function parseProperty(raw: string) {
  const text = String(raw || '').trim()
  if (!text) return null
  if (text.includes('=')) {
    const [property, right = ''] = text.split('=', 2)
    const parts = right.split(':').map((item) => item.trim())
    const explicitRdf = parts.length >= 3
    return {
      property: property.trim(),
      rdfProperty: explicitRdf ? parts[0] || `has${pascalName(property)}` : `has${pascalName(property)}`,
      column: explicitRdf ? parts[1] || property.trim() : parts[0] || property.trim(),
      type: explicitRdf ? parts[2] || 'auto' : parts[1] || 'auto',
      enumName: explicitRdf ? parts[3] || '' : parts[2] || '',
      raw: text,
    }
  }
  const parts = text.split(':').map((item) => item.trim())
  const type = parts[2] || 'auto'
  const enumName = type === 'enum' ? parts[3] || '' : ''
  const rdfProperty = type === 'enum' ? parts[4] || '' : parts[3] || ''
  return {
    property: parts[0] || '',
    column: parts[1] || parts[0] || '',
    type,
    enumName,
    rdfProperty: rdfProperty || `has${pascalName(parts[0] || '')}`,
    raw: text,
  }
}

export function objectColumns(object?: WorkspaceObject | null) {
  return (object?.properties || [])
    .map(parseProperty)
    .filter(Boolean)
    .map((field) => field!.column)
    .filter(Boolean)
}

export function propertyTypeFromColumn(column: SourceColumn) {
  const dataType = String(column.dataType || '').toLowerCase()
  if (dataType.includes('date') || dataType.includes('time')) return 'date'
  if (dataType.includes('int')) return 'integer'
  if (dataType.includes('decimal') || dataType.includes('double') || dataType.includes('float')) return 'decimal'
  if (dataType.includes('bool')) return 'boolean'
  return 'string'
}

export function camelName(value: string) {
  return String(value || '').toLowerCase().replace(/_([a-z0-9])/g, (_, char: string) => char.toUpperCase())
}

export function pascalName(value: string) {
  return String(value || '')
    .replace(/(^|[_\-\s]+)([a-zA-Z0-9])/g, (_, _sep: string, char: string) => char.toUpperCase())
    .replace(/[^a-zA-Z0-9]/g, '')
}

export function relationLabel(relation: RelationSpec) {
  if (!relation.valid) return relation.raw || '未配置关系'
  return [relation.name, relation.sourceColumn].filter(Boolean).join(' · ')
}

export function cloneObjectForSave(object: WorkspaceObject, patch: Partial<WorkspaceObject> = {}) {
  return {
    id: object.id,
    displayName: object.displayName || object.id,
    source: object.source || '',
    primaryKey: object.primaryKey || '',
    properties: object.properties || [],
    relations: object.relations || [],
    ...patch,
  }
}
