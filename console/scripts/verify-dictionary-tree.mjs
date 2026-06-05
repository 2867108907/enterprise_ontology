const apiBase = process.env.ONTOLOGY_API_BASE || 'http://localhost:8080'

const requiredClasses = [
  'OCAPEntity',
  'OCAPContextEntity',
  'Lot',
  'Wafer',
  'Equipment',
  'ProcessStep',
  'MeasurementResult',
  'ControlLimit',
  'AbnormalEvent',
  'OutOfControlEvent',
  'EquipmentAlarmEvent',
  'OCAPTriggerRule',
  'OCAPPlan',
  'OCAPCase',
  'OCAPAction',
  'ActionExecution',
  'DispositionDecision',
  'EvidenceArtifact',
  'OCAPRole',
  'OCAPActor',
]

function layerIdForObject(object) {
  return object.ontologyLayerId || object.ontologyLayer || ''
}

function parentIdForObject(object) {
  if (object.subClassOf) return object.subClassOf
  const taxonomyRelation = (object.relationTypes || []).find((relation) =>
    relation.rdfProperty === 'rdfs:subClassOf' || relation.id === 'subTypeOf' || relation.name === 'subTypeOf')
  return taxonomyRelation?.targetObjectType || ''
}

function classScopeIds(objects, classId) {
  const scope = new Set()
  const childrenByParent = new Map()
  for (const object of objects) {
    const parentId = parentIdForObject(object)
    if (!parentId) continue
    childrenByParent.set(parentId, [...(childrenByParent.get(parentId) || []), object.id])
  }
  const visit = (id) => {
    if (!id || scope.has(id)) return
    scope.add(id)
    for (const childId of childrenByParent.get(id) || []) visit(childId)
  }
  visit(classId)
  return scope
}

function assert(condition, message) {
  if (!condition) {
    throw new Error(message)
  }
}

function assertContains(ids, label, expected) {
  for (const id of expected) {
    assert(ids.has(id), `${label} should include ${id}`)
  }
}

const catalog = await getJson('/api/workspaces')
const workspace = catalog.workspaces?.find((item) => item.id === catalog.activeWorkspaceId) || catalog.workspaces?.[0]
assert(workspace?.id === 'ocap_mvp_ontology', `active workspace should be ocap_mvp_ontology, got ${workspace?.id || '-'}`)
assert(workspace?.modelObjects?.length, 'Active workspace has no modelObjects')

const objects = workspace.modelObjects
const objectIds = new Set(objects.map((object) => object.id))
assertContains(objectIds, 'OCAP ontology', requiredClasses)

const ocapScope = classScopeIds(objects, 'OCAPEntity')
assertContains(ocapScope, 'OCAPEntity scope', ['AbnormalEvent', 'OCAPTriggerRule', 'OCAPPlan', 'OCAPCase', 'DispositionDecision', 'EvidenceArtifact'])

const contextScope = classScopeIds(objects, 'OCAPContextEntity')
assertContains(contextScope, 'OCAPContextEntity scope', ['Lot', 'Wafer', 'Equipment', 'Chamber', 'ProcessStep', 'MeasurementResult', 'ControlLimit'])

assert(objects.filter((object) => layerIdForObject(object) === 'execution-object').length >= 8, 'execution-object layer should contain OCAP context classes')
assert(objects.filter((object) => layerIdForObject(object) === 'capability').length >= 20, 'capability layer should contain OCAP business classes')

const abnormalEvent = objects.find((object) => object.id === 'AbnormalEvent')
const eventTriggersPlan = relationById(abnormalEvent, 'eventTriggersPlan')
assert(eventTriggersPlan, 'AbnormalEvent should expose eventTriggersPlan object property')
assert(eventTriggersPlan.relationKind === 'inferred-fact', 'eventTriggersPlan should be marked as inferred-fact')
assert((eventTriggersPlan.propertyChain || []).join(' -> ') === 'eventViolatesRule -> ruleHandledByPlan', 'eventTriggersPlan should expose its OCAP property chain')

const ocapCase = objects.find((object) => object.id === 'OCAPCase')
const caseRequiresAction = relationById(ocapCase, 'caseRequiresAction')
assert(caseRequiresAction, 'OCAPCase should expose caseRequiresAction object property')
assert(caseRequiresAction.relationKind === 'inferred-fact', 'caseRequiresAction should be marked as inferred-fact')
assert((caseRequiresAction.propertyChain || []).join(' -> ') === 'caseExecutesPlan -> planRequiresAction', 'caseRequiresAction should expose its OCAP property chain')

await postJson('/api/workbench/jobs/inference/run')
const instanceGraph = await getJson('/api/ontology/instances')
const instances = instanceGraph.instances || []
const relations = instanceGraph.relations || []
assert(instances.some((instance) => instance.id === 'AbnormalEventEVTFOC20260300154' && instance.type === 'AbnormalEvent'), 'AbnormalEventEVTFOC20260300154 should exist')
assert(instances.some((instance) => instance.id === 'OCAPPlanPLANMEASRECIPEWHOLELOTGOF' && instance.type === 'OCAPPlan'), 'OCAPPlanPLANMEASRECIPEWHOLELOTGOF should exist')
assert(instances.some((instance) => instance.id === 'OCAPCaseFOC20260300154' && instance.type === 'OCAPCase'), 'OCAPCaseFOC20260300154 should exist')
assert(instances.some((instance) => instance.id === 'DispositionDecisionDISP2' && instance.type === 'DispositionDecision'), 'DispositionDecisionDISP2 should exist')

const inferredTrigger = relations.find((relation) =>
  relation.source === 'AbnormalEventEVTFOC20260300154' &&
  relation.predicate === 'eventTriggersPlan' &&
  relation.target === 'OCAPPlanPLANMEASRECIPEWHOLELOTGOF')
assert(inferredTrigger, 'AbnormalEventEVTFOC20260300154 eventTriggersPlan OCAPPlanPLANMEASRECIPEWHOLELOTGOF should exist')
assert(inferredTrigger.factType === 'inferred', 'eventTriggersPlan relation should be marked as inferred')

const dispositionEvidence = relations.find((relation) =>
  relation.source === 'DispositionDecisionDISP2' &&
  relation.predicate === 'decisionSupportedByEvidence' &&
  relation.target === 'EvidenceArtifactEVIDDISP2')
assert(dispositionEvidence, 'DispositionDecisionDISP2 should be supported by MySQL evidence')
assert(dispositionEvidence.factType === 'explicit', 'decisionSupportedByEvidence should be explicit')

const quality = await getJson('/api/ontology/quality')
assert(quality.summary?.status === 'pass', 'ontology quality should pass')
const questionIds = new Set((quality.competencyQuestions || []).map((question) => question.id))
assertContains(questionIds, 'competency questions', ['CQ-OCAP-TRIGGER', 'CQ-OCAP-REQUIRED-ACTIONS', 'CQ-OCAP-DISPOSITION-EVIDENCE', 'CQ-OCAP-ESCALATION'])
assert((quality.competencyQuestions || []).every((question) => question.status === 'pass'), 'all OCAP competency questions should pass')
const propertyChainCheck = (quality.validationChecks || []).find((check) => check.id === 'property_chain_axiom')
assert(propertyChainCheck?.status === 'pass', 'ontology quality should validate property chain axioms')
assert((propertyChainCheck.items || []).some((item) => item.includes('eventTriggersPlan: eventViolatesRule -> ruleHandledByPlan')), 'property chain quality check should mention eventTriggersPlan chain')

console.log(`dictionary model objects: ${objects.length}`)
console.log(`dictionary ABox instances: ${instances.length}`)
console.log(`dictionary OCAP inferred trigger: ${inferredTrigger.id}`)
console.log('OCAP dictionary tree verification passed.')

function relationById(object, id) {
  return (object?.relationTypes || []).find((relation) => relation.rdfProperty === id || relation.id === id || relation.name === id)
}

async function getJson(path) {
  const response = await fetch(`${apiBase}${path}`)
  assert(response.ok, `Failed to fetch ${path}: ${response.status} ${response.statusText}`)
  return response.json()
}

async function postJson(path) {
  const response = await fetch(`${apiBase}${path}`, { method: 'POST' })
  assert(response.ok, `Failed to post ${path}: ${response.status} ${response.statusText}`)
  return response.json()
}
