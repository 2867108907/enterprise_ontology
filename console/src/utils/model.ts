import type { RelationSpec, RelationType, Workspace, WorkspaceObject } from '../types'

export function workspaceIsEditable(workspace?: Workspace | null) {
  return Boolean(workspace?.editable && workspace.templateRole === 'custom_workspace')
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

export function relationTypeToSpec(relation: RelationType, sourceObject: string): RelationSpec {
  const name = String(relation.id || relation.name || '').trim()
  const column = String(relation.sourceField || '').trim()
  const target = String(relation.targetObjectType || '').trim()
  const rdfProperty = String(relation.rdfProperty || (name ? `has${pascalName(name)}` : '')).trim()
  return {
    id: `${sourceObject}:${name}:${column}:${target}`,
    sourceObject,
    name,
    sourceColumn: column,
    targetObject: target,
    cardinality: relation.cardinality || 'many-to-one',
    rdfProperty,
    raw: String(relation.raw || ''),
    valid: Boolean(name && column && target),
  }
}

export function relationToRaw(relation: Pick<RelationSpec, 'name' | 'sourceColumn' | 'targetObject'>) {
  return `${relation.name.trim()}=${relation.sourceColumn.trim()}->${relation.targetObject.trim()}`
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

export function pascalName(value: string) {
  return String(value || '')
    .replace(/(^|[_\-\s]+)([a-zA-Z0-9])/g, (_, _sep: string, char: string) => char.toUpperCase())
    .replace(/[^a-zA-Z0-9]/g, '')
}

export function cloneObjectForSave(object: WorkspaceObject, patch: Partial<WorkspaceObject> = {}) {
  return {
    id: object.id,
    displayName: object.displayName || object.id,
    properties: object.properties || [],
    relations: object.relations || [],
    ...patch,
  }
}
