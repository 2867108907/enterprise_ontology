import type { RelationType, WorkspaceObject } from '../types'

type TaxonomyRelationLike = Partial<Pick<RelationType, 'id' | 'name' | 'rdfProperty'>>
type TreeLikeNode<T> = {
  key: string
  children?: T[]
}

export const ontologyLayerOptions = [
  { value: 'upper', label: '本体根类' },
  { value: 'actor', label: '业务参与者' },
  { value: 'deployment-asset', label: '数据映射' },
  { value: 'software-system', label: '语义服务' },
  { value: 'capability', label: '推理规则' },
  { value: 'execution-object', label: 'MES业务对象' },
  { value: 'requirement', label: '能力问题' },
  { value: 'context', label: '映射与推理' },
]

export const cardinalityOptions = [
  { value: 'zero-or-one', label: '0..1' },
  { value: 'exactly-one', label: '1' },
  { value: 'one-or-more', label: '1..*' },
  { value: 'many', label: '0..*' },
  { value: 'many-to-one', label: 'many-to-one' },
]

const ontologyLayerAliases: Record<string, string> = {
  抽象根类: 'upper',
  本体根类: 'upper',
  upper: 'upper',
  upper_domain: 'upper',
  产业参与者: 'actor',
  业务参与者: 'actor',
  actor: 'actor',
  industry_actor: 'actor',
  数据映射: 'deployment-asset',
  'deployment-asset': 'deployment-asset',
  deployment_asset: 'deployment-asset',
  软件系统: 'software-system',
  语义服务: 'software-system',
  'software-system': 'software-system',
  software_system: 'software-system',
  能力: 'capability',
  推理规则: 'capability',
  capability: 'capability',
  制造执行对象: 'execution-object',
  MES业务对象: 'execution-object',
  'execution-object': 'execution-object',
  execution_object: 'execution-object',
  需求语境: 'requirement',
  能力问题: 'requirement',
  requirement: 'requirement',
  requirement_context: 'requirement',
  映射与推理: 'context',
  context: 'context',
  implementation_context: 'context',
}

export function layerIdForLabel(value: string) {
  const text = String(value || '').trim()
  return ontologyLayerAliases[text] || text
}

export function layerLabelForId(layerId: string) {
  return ontologyLayerOptions.find((option) => option.value === layerIdForLabel(layerId))?.label || ''
}

export function layerIdForObject(object: WorkspaceObject) {
  return layerIdForLabel(object.ontologyLayerId || object.ontologyLayer || '')
}

export function layerOrder(layerId: string) {
  const normalizedLayerId = layerIdForLabel(layerId)
  const index = ontologyLayerOptions.findIndex((option) => option.value === normalizedLayerId)
  return index >= 0 ? index : ontologyLayerOptions.length
}

export function isTaxonomyRelation(relation: TaxonomyRelationLike | null | undefined) {
  if (!relation) return false
  return relation.rdfProperty === 'rdfs:subClassOf' || relation.id === 'subTypeOf' || relation.name === 'subTypeOf'
}

export function parentIdForObject(object: WorkspaceObject) {
  return object.subClassOf || object.relationTypes?.find(isTaxonomyRelation)?.targetObjectType || ''
}

export function childObjectsForClass(classId: string, objects: WorkspaceObject[]) {
  return objects.filter((object) => object.id !== classId && parentIdForObject(object) === classId)
}

export function classScopeIds(classId: string, objects: WorkspaceObject[]) {
  const scope = new Set<string>()
  if (!classId) return scope

  const childrenByParent = new Map<string, string[]>()
  objects.forEach((object) => {
    const parentId = parentIdForObject(object)
    if (!parentId) return
    childrenByParent.set(parentId, [...(childrenByParent.get(parentId) || []), object.id])
  })

  const visit = (id: string) => {
    if (!id || scope.has(id)) return
    scope.add(id)
    ;(childrenByParent.get(id) || []).forEach(visit)
  }
  visit(classId)
  return scope
}

export function filterOntologyTreeByIds<T extends TreeLikeNode<T>>(treeData: T[], selectedIds: Set<string>): T[] {
  if (!selectedIds.size) return []
  return treeData
    .map((node) => filterOntologyTreeNode(node, selectedIds))
    .filter((node): node is T => Boolean(node))
}

export function ontologyTreeKeys<T extends TreeLikeNode<T>>(treeData: T[]): string[] {
  return treeData.flatMap((node) => [node.key, ...ontologyTreeKeys(node.children || [])])
}

function filterOntologyTreeNode<T extends TreeLikeNode<T>>(node: T, selectedIds: Set<string>): T | null {
  const children = (node.children || [])
    .map((child) => filterOntologyTreeNode(child, selectedIds))
    .filter((child): child is T => Boolean(child))
  const isSelected = selectedIds.has(node.key)
  if (!isSelected && !children.length) return null
  return {
    ...node,
    children,
  }
}
