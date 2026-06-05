const apiBase = process.env.ONTOLOGY_API_BASE || 'http://localhost:8080'

const requiredModules = ['ontology', 'datasource', 'mapping', 'rdf', 'reasoning', 'query', 'export']

const overview = await getJson('/api/workbench/overview')
const moduleIds = new Set((overview.modules || []).map((module) => module.id))
for (const moduleId of requiredModules) {
  assert(moduleIds.has(moduleId), `overview should include ${moduleId} module`)
}
assert(overview.summary?.businessScenario === 'AbnormalEvent -> OCAPTriggerRule -> OCAPPlan', 'overview should expose the OCAP trigger scenario')
assert(overview.summary?.classCount >= 38, 'overview should expose OCAP ontology classes')
assert(overview.summary?.mappingRuleCount >= 25, 'overview should expose OCAP MySQL mapping rules')

const dataSources = await getJson('/api/workbench/data-sources')
const sourceIds = new Set((dataSources.dataSources || []).map((item) => item.id))
for (const sourceId of [
  'mysql_ocap_case_bundle',
  'mysql_ocap_measurement_bundle',
  'mysql_ocap_action_bundle',
  'mysql_ocap_disposition_bundle',
  'mysql_ocap_role_bundle',
]) {
  assert(sourceIds.has(sourceId), `data source module should include ${sourceId}`)
}
const eventSource = (dataSources.dataSources || []).find((item) => item.id === 'mysql_ocap_case_bundle')
assert((eventSource?.mappingReferences || []).some((rule) => rule.id === 'MappingEventViolatesRule'), 'abnormal event source should expose eventViolatesRule mapping')
assert((eventSource?.mappingReferences || []).some((rule) => rule.id === 'MappingRuleHandledByPlan'), 'abnormal event source should expose ruleHandledByPlan mapping')
assert(eventSource?.connectionStatus === 'connected', 'case bundle should connect to local MySQL')
assert((eventSource?.columns || []).includes('event_id'), 'abnormal event source should expose event_id column')
assert(Number(eventSource?.rowCount || 0) > 0, 'case bundle should expose MySQL rows')

const mappings = await getJson('/api/workbench/mappings')
const mappingIds = new Set((mappings.mappingRules || []).map((rule) => rule.id))
for (const mappingId of ['MappingAbnormalEventClass', 'MappingMeasurementResultClass', 'MappingActionClass', 'MappingDispositionClass', 'MappingEventViolatesRule', 'MappingRuleHandledByPlan']) {
  assert(mappingIds.has(mappingId), `mapping module should include ${mappingId}`)
}
assert((mappings.validation || []).every((row) => row.status === 'pass'), 'mapping validation should pass')
const triggerMapping = (mappings.mappingRules || []).find((rule) => rule.id === 'MappingEventViolatesRule')
assert(triggerMapping?.targetPattern?.includes('eventViolatesRule'), 'trigger mapping should target eventViolatesRule')

const rdfPreview = await getJson('/api/workbench/jobs/rdf/preview')
assert(rdfPreview.summary?.explicitTripleCount >= 100, 'RDF preview should compile OCAP explicit triples')
assert((rdfPreview.explicitFacts || []).some((fact) => fact.predicate === 'eventViolatesRule'), 'RDF preview should include eventViolatesRule')
assert((rdfPreview.explicitFacts || []).some((fact) => fact.predicate === 'ruleHandledByPlan'), 'RDF preview should include ruleHandledByPlan')

const inferencePreview = await getJson('/api/workbench/jobs/inference/preview')
assert(inferencePreview.status === 'preview', 'inference preview should run in preview mode')
assert(inferencePreview.summary?.materialization === false, 'inference preview should not materialize facts')
assert(inferencePreview.summary?.inferredImpactCount >= 3, 'inference preview should expose OCAP inferred trigger facts')
assert((inferencePreview.evidenceRows || []).some((row) =>
  row.source === 'AbnormalEventEVTFOC20260300154' &&
  row.bridge === 'OCAPTriggerRuleRMEASRECIPEWHOLELOTGOF' &&
  row.inferredPredicate === 'eventTriggersPlan'), 'inference preview should expose FOC20260300154 trigger evidence')
assert(inferencePreview.traceability?.ruleId === 'RuleEventTriggersPlan', 'inference preview should expose the OCAP trigger rule')

const inferenceRun = await postJson('/api/workbench/jobs/inference/run')
assert(inferenceRun.status === 'completed', 'inference run should materialize MySQL-backed facts')
assert(inferenceRun.summary?.inferredImpactCount >= 3, 'inference run should include materialized trigger facts')

const reasoning = await getJson('/api/workbench/reasoning')
assert((reasoning.reasoningRules || []).some((rule) => rule.id === 'RuleEventTriggersPlan'), 'reasoning module should include RuleEventTriggersPlan')
assert((reasoning.materializedFacts || []).some((fact) =>
  fact.source === 'AbnormalEventEVTFOC20260300154' &&
  fact.bridge === 'OCAPTriggerRuleRMEASRECIPEWHOLELOTGOF' &&
  fact.target === 'OCAPPlanPLANMEASRECIPEWHOLELOTGOF'), 'reasoning module should expose FOC20260300154 materialized trigger fact')

const proof = await getJson('/api/workbench/reasoning/chains?material=EVT_FOC20260300154&workOrder=R_MEAS_RECIPE_WHOLE_LOT_GOF&product=PLAN_MEAS_RECIPE_WHOLE_LOT_GOF')
assert(proof.summary?.matchedProofCount === 1, 'reasoning chain should prove the FOC20260300154 trigger case')
const firstProof = (proof.proofs || [])[0]
assert(firstProof?.inferredFact?.predicate === 'eventTriggersPlan', 'reasoning proof should infer eventTriggersPlan')
assert((firstProof?.explicitFacts || []).length === 2, 'reasoning proof should expose two explicit premises')

const exportsPayload = await getJson('/api/workbench/exports')
assert((exportsPayload.standardTargets || []).includes('OWL/RDFXML'), 'exports should include OWL/RDFXML')
assert((exportsPayload.standardTargets || []).includes('SHACL'), 'exports should include SHACL')
assert((exportsPayload.standardTargets || []).includes('ABox Turtle'), 'exports should include ABox Turtle')
const artifactIds = new Set((exportsPayload.artifacts || []).map((artifact) => artifact.id))
for (const artifactId of ['domain', 'owl', 'ttl', 'shacl', 'abox', 'quality']) {
  assert(artifactIds.has(artifactId), `exports should include ${artifactId}`)
}
const mappingArtifactIds = new Set((exportsPayload.mappingArtifacts || []).map((artifact) => artifact.id))
assert(mappingArtifactIds.has('mapping-dsl'), 'exports should include Mapping DSL artifact')
assert(mappingArtifactIds.has('r2rml'), 'exports should include R2RML artifact')
assert(mappingArtifactIds.has('rml'), 'exports should include RML artifact')

const quality = await getJson('/api/ontology/quality')
assert(quality.summary?.status === 'pass', 'ontology quality should pass')
assert(quality.summary?.competencyQuestionPassCount === quality.summary?.competencyQuestionCount, 'all OCAP competency questions should pass')

console.log(`workbench modules: ${moduleIds.size}`)
console.log(`workbench data sources: ${(dataSources.dataSources || []).length}`)
console.log(`workbench mappings: ${(mappings.mappingRules || []).length}`)
console.log(`workbench RDF preview explicit triples: ${rdfPreview.summary?.explicitTripleCount}`)
console.log(`workbench inference preview facts: ${inferencePreview.summary?.inferredImpactCount}`)
console.log(`workbench proof matched: ${proof.summary?.matchedProofCount}`)
console.log('OCAP workbench verification passed.')

async function getJson(path) {
  const response = await fetch(`${apiBase}${path}`)
  assert(response.ok, `${path} failed: ${response.status} ${response.statusText}`)
  return response.json()
}

async function postJson(path) {
  const response = await fetch(`${apiBase}${path}`, { method: 'POST' })
  assert(response.ok, `${path} failed: ${response.status} ${response.statusText}`)
  return response.json()
}

function assert(condition, message) {
  if (!condition) {
    throw new Error(message)
  }
}
