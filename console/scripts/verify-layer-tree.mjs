const baseUrl = process.env.ONTOLOGY_API_BASE || 'http://localhost:8080'
const hierarchyProperty = 'subTypeOf'

const expectedChecks = {
  upper_domain: {
    include: ['OCAPEntity', 'OCAPContextEntity'],
    exclude: ['OCAPCase', 'Lot'],
  },
  execution_object: {
    include: ['OCAPEntity', 'OCAPContextEntity', 'Lot', 'Wafer', 'Equipment', 'ProcessStep', 'MeasurementResult'],
    exclude: ['OCAPCase', 'DispositionDecision'],
  },
  capability: {
    include: ['OCAPEntity', 'AbnormalEvent', 'OCAPTriggerRule', 'OCAPPlan', 'OCAPCase', 'OCAPAction', 'DispositionDecision', 'EvidenceArtifact'],
    exclude: ['Lot', 'Wafer', 'Equipment'],
  },
  industry_actor: {
    include: ['OCAPEntity', 'OCAPRole', 'OCAPActor'],
    exclude: ['OCAPPlan', 'MeasurementResult'],
  },
}

async function main() {
  const graph = await getJson('/api/graphs/business')
  const nodes = list(graph.nodes)
  const edges = list(graph.edges)
  const nodeById = new Map(nodes.map((node) => [text(node.id), node]))
  const childrenByParent = new Map()
  const parentsByChild = new Map()

  edges
    .filter((edge) => text(edge.property) === hierarchyProperty)
    .forEach((edge) => {
      const source = text(edge.source)
      const target = text(edge.target)
      childrenByParent.set(target, [...(childrenByParent.get(target) || []), source])
      parentsByChild.set(source, [...(parentsByChild.get(source) || []), target])
    })

  const roots = nodes
    .filter((node) => text(node.group) === 'upper_domain' || !(parentsByChild.get(text(node.id)) || []).length)
    .sort(compareNodes)
    .map((node) => text(node.id))
  const fullTree = roots.map((id) => buildTreeNode(id, nodeById, childrenByParent))

  for (const [layer, check] of Object.entries(expectedChecks)) {
    const selectedIds = new Set(nodes.filter((node) => text(node.group) === layer).map((node) => text(node.id)))
    const tree = filterTreeByIds(fullTree, selectedIds)
    const keySet = new Set(treeKeys(tree))

    assert(selectedIds.size > 0, `${layer} has no selected classes`)
    for (const id of selectedIds) {
      assert(keySet.has(id), `${layer} is missing selected class ${id}`)
    }
    for (const id of check.include) {
      assert(keySet.has(id), `${layer} should include ${id}`)
    }
    for (const id of check.exclude) {
      assert(!keySet.has(id), `${layer} should not include unrelated class ${id}`)
    }

    console.log(`${layer}: ${selectedIds.size} selected classes, ${keySet.size} visible tree nodes`)
  }

  console.log('OCAP layer tree verification passed.')
}

async function getJson(path) {
  const response = await fetch(`${baseUrl}${path}`)
  if (!response.ok) {
    throw new Error(`${path} failed: ${response.status} ${response.statusText}`)
  }
  return response.json()
}

function buildTreeNode(id, nodeById, childrenByParent) {
  const children = (childrenByParent.get(id) || [])
    .sort((a, b) => compareNodes(nodeById.get(a), nodeById.get(b)))
    .map((childId) => buildTreeNode(childId, nodeById, childrenByParent))
  return { key: id, children }
}

function filterTreeByIds(tree, selectedIds) {
  return tree
    .map((node) => filterTreeNode(node, selectedIds))
    .filter(Boolean)
}

function filterTreeNode(node, selectedIds) {
  const children = (node.children || [])
    .map((child) => filterTreeNode(child, selectedIds))
    .filter(Boolean)
  if (!selectedIds.has(node.key) && !children.length) return null
  return { ...node, children }
}

function treeKeys(tree) {
  return tree.flatMap((node) => [node.key, ...treeKeys(node.children || [])])
}

function compareNodes(a, b) {
  return `${groupOrder(text(a?.group))}:${text(a?.label || a?.id)}`.localeCompare(`${groupOrder(text(b?.group))}:${text(b?.label || b?.id)}`)
}

function groupOrder(group) {
  return {
    upper_domain: 1,
    industry_actor: 2,
    capability: 3,
    execution_object: 4,
  }[group] || 9
}

function list(value) {
  return Array.isArray(value) ? value : []
}

function text(value) {
  return value == null ? '' : String(value)
}

function assert(condition, message) {
  if (!condition) {
    throw new Error(message)
  }
}

main().catch((error) => {
  console.error(`OCAP layer tree verification failed: ${error.message}`)
  process.exit(1)
})
