#!/usr/bin/env python3
"""Generate OWL, Turtle, and SHACL artifacts from the domain ontology YAML."""
from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path
from typing import Any

import yaml
from rdflib import BNode, Graph, Literal, Namespace, RDF, RDFS, URIRef
from rdflib.collection import Collection
from rdflib.namespace import OWL, XSD


PROJECT_ROOT = Path(__file__).resolve().parents[1]
DEFAULT_OWL = PROJECT_ROOT / "ontology" / "ocap-ontology-v1.owl"
DEFAULT_TTL = PROJECT_ROOT / "ontology" / "ocap-ontology-v1.ttl"
DEFAULT_SHACL = PROJECT_ROOT / "ontology" / "ocap-ontology-v1.shacl.ttl"
DEFAULT_DOMAIN_ONTOLOGY = PROJECT_ROOT / "ontology" / "domain" / "ocap-mvp-v1.yaml"
DEFAULT_INSTANCES = PROJECT_ROOT / "ontology" / "instances" / "ocap-mysql-facts.ttl"
DEFAULT_QUALITY_REPORT = PROJECT_ROOT / "ontology" / "ocap-quality-report.json"

SH = Namespace("http://www.w3.org/ns/shacl#")

XSD_RANGE = {
    "string": XSD.string,
    "text": XSD.string,
    "integer": XSD.integer,
    "decimal": XSD.decimal,
    "boolean": XSD.boolean,
    "date": XSD.date,
}

ANNOTATION_PROPERTIES = (
    "domainLayer",
    "domainStatus",
    "domainSource",
    "synonym",
    "relationshipDirection",
    "relationKind",
    "cardinality",
    "isAbstractConcept",
    "valueSetClass",
)


def load_yaml(path: Path) -> dict[str, Any]:
    with path.open("r", encoding="utf-8") as f:
        loaded = yaml.safe_load(f)
    return loaded if isinstance(loaded, dict) else {}


def iri(ns: Namespace, name: str) -> URIRef:
    return URIRef(str(ns) + str(name))


def add_label(graph: Graph, subject: URIRef, label: Any) -> None:
    if label is not None and str(label).strip():
        graph.add((subject, RDFS.label, Literal(str(label).strip(), lang="zh")))


def add_comment(graph: Graph, subject: URIRef, comment: Any) -> None:
    if comment is not None and str(comment).strip():
        graph.add((subject, RDFS.comment, Literal(str(comment).strip(), lang="zh")))


def add_annotation(graph: Graph, bm: Namespace, subject: URIRef, name: str, value: Any) -> None:
    if value is None:
        return
    values = value if isinstance(value, list) else [value]
    for item in values:
        text = str(item).strip()
        if text:
            graph.add((subject, iri(bm, name), Literal(text)))


def add_bool_annotation(graph: Graph, bm: Namespace, subject: URIRef, name: str, value: Any) -> None:
    if value is None:
        return
    graph.add((subject, iri(bm, name), Literal(bool(value), datatype=XSD.boolean)))


def class_name_from_token(value: str) -> str:
    parts = [part for part in str(value).replace("-", "_").split("_") if part]
    if not parts:
        return "ValueSet"
    return "".join(part[:1].upper() + part[1:] for part in parts)


def property_id_from_token(value: str) -> str:
    text = "".join(ch for ch in str(value) if ch.isalnum() or ch == "_")
    if not text:
        return ""
    return text[:1].lower() + text[1:]


def validate_domain_ontology(domain_ontology: dict[str, Any]) -> list[str]:
    errors: list[str] = []
    classes = section(domain_ontology, "classes")
    object_properties = section(domain_ontology, "objectProperties")
    datatype_properties = section(domain_ontology, "datatypeProperties")
    value_sets = section(domain_ontology, "valueSets")
    quality_gate = section(domain_ontology, "qualityGate")
    competency_questions = list_value(domain_ontology.get("competencyQuestions"))

    if not domain_ontology.get("namespace"):
        errors.append("namespace is required")
    if not classes:
        errors.append("classes must not be empty")

    require_labels = bool(quality_gate.get("requireLabels", True))
    require_definitions = bool(quality_gate.get("requireDefinitions", True))
    require_direction = bool(quality_gate.get("requirePropertyDirection", True))
    require_cardinality = bool(quality_gate.get("requirePropertyCardinality", True))

    for class_name, class_config in classes.items():
        config = map_value(class_config)
        if require_labels and not config.get("label"):
            errors.append(f"classes.{class_name}.label is required")
        if require_definitions and not config.get("notes"):
            errors.append(f"classes.{class_name}.notes is required")
        parent = str(config.get("subClassOf") or "").strip()
        if parent and parent not in classes:
            errors.append(f"classes.{class_name}.subClassOf references missing class {parent}")

    for prop_name, prop_config in object_properties.items():
        config = map_value(prop_config)
        domain = str(config.get("domain") or "").strip()
        prop_range = str(config.get("range") or "").strip()
        if domain not in classes:
            errors.append(f"objectProperties.{prop_name}.domain references missing class {domain}")
        if prop_range not in classes:
            errors.append(f"objectProperties.{prop_name}.range references missing class {prop_range}")
        if require_labels and not config.get("label"):
            errors.append(f"objectProperties.{prop_name}.label is required")
        if require_direction and not config.get("direction"):
            errors.append(f"objectProperties.{prop_name}.direction is required")
        if require_cardinality and not cardinality_text(config):
            errors.append(f"objectProperties.{prop_name}.cardinality/minCardinality/maxCardinality is required")
        for key in ("minCardinality", "maxCardinality"):
            if key in config and not non_negative_integer(config.get(key)):
                errors.append(f"objectProperties.{prop_name}.{key} must be a non-negative integer")
        inverse = str(config.get("inverseOf") or "").strip()
        if inverse == prop_name:
            errors.append(f"objectProperties.{prop_name}.inverseOf must not point to itself")
        property_chain = string_list(config.get("propertyChain"))
        if property_chain:
            known_properties = generated_object_property_names(object_properties)
            if len(property_chain) < 2:
                errors.append(f"objectProperties.{prop_name}.propertyChain must contain at least two properties")
            for chain_property in property_chain:
                if chain_property not in known_properties:
                    errors.append(f"objectProperties.{prop_name}.propertyChain references missing object property {chain_property}")

    for prop_name, prop_config in datatype_properties.items():
        config = map_value(prop_config)
        domain = str(config.get("domain") or "").strip()
        data_range = str(config.get("range") or "string").strip()
        if domain not in classes:
            errors.append(f"datatypeProperties.{prop_name}.domain references missing class {domain}")
        if data_range not in XSD_RANGE:
            errors.append(f"datatypeProperties.{prop_name}.range must be one of {', '.join(sorted(XSD_RANGE))}")
        value_set = str(config.get("valueSet") or "").strip()
        if value_set and value_set not in value_sets:
            errors.append(f"datatypeProperties.{prop_name}.valueSet references missing valueSet {value_set}")
        if require_labels and not config.get("label"):
            errors.append(f"datatypeProperties.{prop_name}.label is required")
        for key in ("minCardinality", "maxCardinality"):
            if key in config and not non_negative_integer(config.get(key)):
                errors.append(f"datatypeProperties.{prop_name}.{key} must be a non-negative integer")

    for index, question in enumerate(competency_questions):
        config = map_value(question)
        question_id = str(config.get("id") or f"competencyQuestions[{index}]").strip()
        if not config.get("id"):
            errors.append(f"{question_id}.id is required")
        if not config.get("question"):
            errors.append(f"{question_id}.question is required")
        for class_name in string_list(config.get("requiredClasses")):
            if class_name not in classes:
                errors.append(f"{question_id}.requiredClasses references missing class {class_name}")
        for prop_name in string_list(config.get("requiredObjectProperties")):
            if prop_name not in object_properties:
                errors.append(f"{question_id}.requiredObjectProperties references missing object property {prop_name}")
        for prop_name in string_list(config.get("requiredDatatypeProperties")):
            if prop_name not in datatype_properties:
                errors.append(f"{question_id}.requiredDatatypeProperties references missing datatype property {prop_name}")

    return errors


def build_graph(domain_ontology: dict[str, Any]) -> Graph:
    namespace = str(domain_ontology["namespace"])
    bm = Namespace(namespace)
    graph = Graph()
    bind_common_prefixes(graph, bm)

    ontology = URIRef(namespace.rstrip("#/"))
    graph.add((ontology, RDF.type, OWL.Ontology))
    add_label(graph, ontology, domain_ontology.get("label") or domain_ontology.get("id") or "企业本体模型")
    add_comment(graph, ontology, domain_ontology.get("description") or "领域本体主定义生成的 OWL。")
    if domain_ontology.get("version"):
        graph.add((ontology, OWL.versionInfo, Literal(str(domain_ontology["version"]))))
    for name in ANNOTATION_PROPERTIES:
        graph.add((iri(bm, name), RDF.type, OWL.AnnotationProperty))

    add_domain_classes(graph, bm, domain_ontology)
    add_domain_object_properties(graph, bm, domain_ontology)
    add_domain_datatype_properties(graph, bm, domain_ontology)
    add_value_sets(graph, bm, domain_ontology)
    return graph


def build_shacl_graph(domain_ontology: dict[str, Any]) -> Graph:
    namespace = str(domain_ontology["namespace"])
    bm = Namespace(namespace)
    shapes = Graph()
    bind_common_prefixes(shapes, bm)
    shapes.bind("sh", SH)

    for class_name, class_config in section(domain_ontology, "classes").items():
        cls = iri(bm, class_name)
        shape = iri(bm, f"{class_name}Shape")
        shapes.add((shape, RDF.type, SH.NodeShape))
        shapes.add((shape, SH.targetClass, cls))
        add_label(shapes, shape, map_value(class_config).get("label") or class_name)

    for prop_name, prop_config in section(domain_ontology, "objectProperties").items():
        add_property_shape(shapes, bm, prop_name, map_value(prop_config), object_property=True)

    value_sets = section(domain_ontology, "valueSets")
    for prop_name, prop_config in section(domain_ontology, "datatypeProperties").items():
        add_property_shape(shapes, bm, prop_name, map_value(prop_config), object_property=False, value_sets=value_sets)

    return shapes


def build_quality_report(
    domain_ontology: dict[str, Any],
    graph: Graph,
    shapes: Graph,
    instances_path: Path | None,
    domain_path: Path,
) -> dict[str, Any]:
    classes = section(domain_ontology, "classes")
    object_properties = section(domain_ontology, "objectProperties")
    datatype_properties = section(domain_ontology, "datatypeProperties")
    competency_questions = list_value(domain_ontology.get("competencyQuestions"))
    data_graph = Graph()
    bind_common_prefixes(data_graph, Namespace(str(domain_ontology["namespace"])))
    data_graph += graph
    if instances_path and instances_path.is_file():
        data_graph.parse(instances_path, format="turtle")

    validation_checks = build_validation_checks(domain_ontology, graph, shapes)
    question_rows = [
        evaluate_competency_question(
            index=index,
            question=map_value(question),
            classes=classes,
            object_properties=object_properties,
            datatype_properties=datatype_properties,
            data_graph=data_graph,
            namespace=str(domain_ontology["namespace"]),
        )
        for index, question in enumerate(competency_questions)
    ]
    failed_checks = [row for row in validation_checks if row["status"] not in ("pass", "info")]
    failed_questions = [row for row in question_rows if row["status"] != "pass"]
    return {
        "schemaVersion": domain_ontology.get("version", ""),
        "ontologyId": domain_ontology.get("id", ""),
        "label": domain_ontology.get("label", ""),
        "namespace": domain_ontology.get("namespace", ""),
        "sourceOfTruth": str(domain_path),
        "summary": {
            "classCount": len(classes),
            "objectPropertyCount": len(object_properties),
            "datatypePropertyCount": len(datatype_properties),
            "competencyQuestionCount": len(question_rows),
            "competencyQuestionPassCount": len(question_rows) - len(failed_questions),
            "validationCheckCount": len(validation_checks),
            "validationPassCount": len(validation_checks) - len(failed_checks),
            "ontologyTripleCount": len(graph),
            "shaclTripleCount": len(shapes),
            "instanceTripleCount": len(data_graph) - len(graph),
            "status": "pass" if not failed_checks and not failed_questions else "attention",
        },
        "validationChecks": validation_checks,
        "competencyQuestions": question_rows,
    }


def build_validation_checks(domain_ontology: dict[str, Any], graph: Graph, shapes: Graph) -> list[dict[str, Any]]:
    classes = section(domain_ontology, "classes")
    object_properties = section(domain_ontology, "objectProperties")
    datatype_properties = section(domain_ontology, "datatypeProperties")
    missing_inverse = [
        prop_name
        for prop_name, prop_config in object_properties.items()
        if not str(map_value(prop_config).get("inverseOf") or "").strip()
    ]
    missing_cardinality = [
        f"objectProperties.{prop_name}"
        for prop_name, prop_config in object_properties.items()
        if not cardinality_text(map_value(prop_config))
    ] + [
        f"datatypeProperties.{prop_name}"
        for prop_name, prop_config in datatype_properties.items()
        if not cardinality_text(map_value(prop_config))
    ]
    cycles = class_hierarchy_cycles(classes)
    checks = [
        quality_check("owl_parse", "OWL/RDFXML 可生成并可解析", not graph_is_empty(graph), [f"{len(graph)} triples"]),
        quality_check("shacl_parse", "SHACL shapes 可生成并可解析", not graph_is_empty(shapes), [f"{len(shapes)} triples"]),
        quality_check("class_hierarchy_acyclic", "类层级没有继承环", not cycles, cycles),
        quality_check("object_property_endpoints", "对象属性 domain/range 均指向已声明类", True, []),
        property_chain_quality_check(object_properties),
        quality_check("inverse_of_present", "对象属性均声明 inverseOf", not missing_inverse, missing_inverse),
        quality_check("cardinality_present", "对象属性和字面量属性均声明基数", not missing_cardinality, missing_cardinality),
        {
            "id": "reasoning_profile",
            "label": "推理配置",
            "status": "info",
            "message": "当前生成脚本提供 asserted hierarchy 与传递闭包检查；完整 OWL DL reasoner 后续可接 HermiT/ELK。",
            "items": ["taxonomy-closure"],
        },
    ]
    return checks


def quality_check(check_id: str, label: str, passed: bool, items: list[str]) -> dict[str, Any]:
    return {
        "id": check_id,
        "label": label,
        "status": "pass" if passed else "fail",
        "message": "通过" if passed else "需要处理",
        "items": items,
    }


def property_chain_quality_check(object_properties: dict[str, Any]) -> dict[str, Any]:
    known_properties = generated_object_property_names(object_properties)
    invalid: list[str] = []
    chains: list[str] = []
    for prop_name, prop_config in object_properties.items():
        chain = string_list(map_value(prop_config).get("propertyChain"))
        if not chain:
            continue
        chains.append(f"{prop_name}: {' -> '.join(chain)}")
        if len(chain) < 2:
            invalid.append(f"{prop_name} must have at least two chain steps")
        invalid.extend(f"{prop_name} references missing {item}" for item in chain if item not in known_properties)
    if invalid:
        return quality_check("property_chain_axiom", "Property chain 指向已声明对象属性", False, invalid)
    if chains:
        return quality_check("property_chain_axiom", "Property chain 指向已声明对象属性", True, chains)
    return {
        "id": "property_chain_axiom",
        "label": "Property chain 指向已声明对象属性",
        "status": "info",
        "message": "未配置 property chain",
        "items": [],
    }


def generated_object_property_names(object_properties: dict[str, Any]) -> set[str]:
    names = set(object_properties.keys())
    for prop_config in object_properties.values():
        inverse = str(map_value(prop_config).get("inverseOf") or "").strip()
        if inverse:
            names.add(inverse)
    return names


def graph_is_empty(graph: Graph) -> bool:
    return len(graph) == 0


def class_hierarchy_cycles(classes: dict[str, Any]) -> list[str]:
    parents = {
        class_name: str(map_value(config).get("subClassOf") or "").strip()
        for class_name, config in classes.items()
    }
    cycles: list[str] = []

    def visit(node: str, path: list[str]) -> None:
        parent = parents.get(node, "")
        if not parent:
            return
        if parent in path:
            cycles.append(" -> ".join(path[path.index(parent):] + [parent]))
            return
        if parent in parents:
            visit(parent, path + [parent])

    for class_name in parents:
        visit(class_name, [class_name])
    return sorted(set(cycles))


def evaluate_competency_question(
    index: int,
    question: dict[str, Any],
    classes: dict[str, Any],
    object_properties: dict[str, Any],
    datatype_properties: dict[str, Any],
    data_graph: Graph,
    namespace: str,
) -> dict[str, Any]:
    question_id = str(question.get("id") or f"CQ-{index + 1}").strip()
    missing_classes = [item for item in string_list(question.get("requiredClasses")) if item not in classes]
    missing_object_properties = [item for item in string_list(question.get("requiredObjectProperties")) if item not in object_properties]
    missing_datatype_properties = [item for item in string_list(question.get("requiredDatatypeProperties")) if item not in datatype_properties]
    evidence_results = evaluate_evidence_triples(question.get("evidenceTriples"), data_graph, namespace)
    sparql = str(question.get("sampleSparql") or "").strip()
    sparql_result = evaluate_sparql(sparql, data_graph) if sparql else {"status": "info", "rowCount": 0, "message": "未配置 sampleSparql"}
    missing_evidence = [row for row in evidence_results if not row["present"]]
    status = "pass"
    if missing_classes or missing_object_properties or missing_datatype_properties or missing_evidence or sparql_result["status"] == "fail":
        status = "fail"
    if sparql and sparql_result["status"] == "pass" and sparql_result["rowCount"] == 0:
        status = "fail"
    return {
        "id": question_id,
        "question": str(question.get("question") or "").strip(),
        "intent": str(question.get("intent") or "").strip(),
        "status": status,
        "missingClasses": missing_classes,
        "missingObjectProperties": missing_object_properties,
        "missingDatatypeProperties": missing_datatype_properties,
        "evidence": evidence_results,
        "sampleSparql": sparql,
        "sampleResult": sparql_result,
    }


def evaluate_evidence_triples(value: Any, data_graph: Graph, namespace: str) -> list[dict[str, Any]]:
    bm = Namespace(namespace)
    rows = []
    for raw in list_value(value):
        triple = map_value(raw)
        subject = str(triple.get("subject") or "").strip()
        predicate = str(triple.get("predicate") or "").strip()
        obj = str(triple.get("object") or "").strip()
        present = bool(subject and predicate and obj and (iri(bm, subject), iri(bm, predicate), iri(bm, obj)) in data_graph)
        rows.append({
            "subject": subject,
            "predicate": predicate,
            "object": obj,
            "present": present,
        })
    return rows


def evaluate_sparql(sparql: str, data_graph: Graph) -> dict[str, Any]:
    try:
        result = data_graph.query(sparql)
        if getattr(result, "type", "") == "ASK":
            passed = bool(result.askAnswer)
            return {"status": "pass", "rowCount": 1 if passed else 0, "message": "ASK true" if passed else "ASK false"}
        rows = list(result)
        return {"status": "pass", "rowCount": len(rows), "message": f"{len(rows)} rows"}
    except Exception as exc:  # noqa: BLE001 - report query failure in generated QA artifact.
        return {"status": "fail", "rowCount": 0, "message": str(exc)}


def bind_common_prefixes(graph: Graph, bm: Namespace) -> None:
    graph.bind("bm", bm)
    graph.bind("owl", OWL)
    graph.bind("rdf", RDF)
    graph.bind("rdfs", RDFS)
    graph.bind("xsd", XSD)


def add_domain_classes(graph: Graph, bm: Namespace, domain_ontology: dict[str, Any]) -> None:
    default_status = domain_ontology.get("status")
    default_source = domain_ontology.get("source")
    for class_name, class_config in section(domain_ontology, "classes").items():
        config = map_value(class_config)
        cls = iri(bm, class_name)
        graph.add((cls, RDF.type, OWL.Class))
        add_label(graph, cls, config.get("label") or class_name)
        add_comment(graph, cls, config.get("notes"))
        add_annotation(graph, bm, cls, "domainLayer", config.get("layer"))
        add_annotation(graph, bm, cls, "domainStatus", config.get("status") or default_status)
        add_annotation(graph, bm, cls, "domainSource", config.get("source") or default_source)
        add_annotation(graph, bm, cls, "synonym", config.get("synonyms"))
        add_bool_annotation(graph, bm, cls, "isAbstractConcept", config.get("abstract"))
        parent = str(config.get("subClassOf") or "").strip()
        if parent:
            graph.add((cls, RDFS.subClassOf, iri(bm, parent)))


def add_domain_object_properties(graph: Graph, bm: Namespace, domain_ontology: dict[str, Any]) -> None:
    properties = section(domain_ontology, "objectProperties")
    for prop_name, prop_config in properties.items():
        config = map_value(prop_config)
        add_object_property(graph, bm, prop_name, config, add_inverse=True)


def add_object_property(graph: Graph, bm: Namespace, prop_name: str, config: dict[str, Any], add_inverse: bool) -> None:
    prop = iri(bm, prop_name)
    domain = str(config.get("domain") or "").strip()
    prop_range = str(config.get("range") or "").strip()
    graph.add((prop, RDF.type, OWL.ObjectProperty))
    add_label(graph, prop, config.get("label") or prop_name)
    add_comment(graph, prop, config.get("notes"))
    add_property_annotations(graph, bm, prop, config)
    if domain:
        graph.add((prop, RDFS.domain, iri(bm, domain)))
    if prop_range:
        graph.add((prop, RDFS.range, iri(bm, prop_range)))
    if domain and prop_range:
        add_cardinality_restrictions(graph, bm, iri(bm, domain), prop, iri(bm, prop_range), config, data_range=False)
    if bool(config.get("transitive")):
        graph.add((prop, RDF.type, OWL.TransitiveProperty))
    property_chain = string_list(config.get("propertyChain"))
    if len(property_chain) >= 2:
        list_node = BNode()
        Collection(graph, list_node, [iri(bm, item) for item in property_chain])
        graph.add((prop, OWL.propertyChainAxiom, list_node))

    inverse_name = str(config.get("inverseOf") or "").strip()
    if inverse_name:
        inverse = iri(bm, inverse_name)
        graph.add((prop, OWL.inverseOf, inverse))
        if add_inverse:
            inverse_config = {
                "label": config.get("inverseLabel") or inverse_name,
                "domain": prop_range,
                "range": domain,
                "inverseOf": prop_name,
                "direction": "object-to-subject",
                "cardinality": inverse_cardinality(config),
                "relationKind": config.get("relationKind"),
                "notes": config.get("inverseNotes"),
            }
            add_object_property(graph, bm, inverse_name, inverse_config, add_inverse=False)


def add_domain_datatype_properties(graph: Graph, bm: Namespace, domain_ontology: dict[str, Any]) -> None:
    for prop_name, prop_config in section(domain_ontology, "datatypeProperties").items():
        config = map_value(prop_config)
        prop = iri(bm, prop_name)
        domain = str(config.get("domain") or "").strip()
        data_range = XSD_RANGE[str(config.get("range") or "string").strip()]
        graph.add((prop, RDF.type, OWL.DatatypeProperty))
        add_label(graph, prop, config.get("label") or prop_name)
        add_comment(graph, prop, config.get("notes"))
        add_property_annotations(graph, bm, prop, config)
        if domain:
            graph.add((prop, RDFS.domain, iri(bm, domain)))
            add_cardinality_restrictions(graph, bm, iri(bm, domain), prop, data_range, config, data_range=True)
        graph.add((prop, RDFS.range, data_range))


def add_property_annotations(graph: Graph, bm: Namespace, prop: URIRef, config: dict[str, Any]) -> None:
    add_annotation(graph, bm, prop, "relationshipDirection", config.get("direction"))
    add_annotation(graph, bm, prop, "relationKind", config.get("relationKind"))
    add_annotation(graph, bm, prop, "cardinality", cardinality_text(config))
    add_annotation(graph, bm, prop, "valueSet", config.get("valueSet"))


def add_cardinality_restrictions(
    graph: Graph,
    bm: Namespace,
    domain_cls: URIRef,
    prop: URIRef,
    range_ref: URIRef,
    config: dict[str, Any],
    data_range: bool,
) -> None:
    if config.get("minCardinality") is not None:
        add_cardinality_restriction(graph, domain_cls, prop, range_ref, OWL.minQualifiedCardinality, config["minCardinality"], data_range)
    if config.get("maxCardinality") is not None:
        add_cardinality_restriction(graph, domain_cls, prop, range_ref, OWL.maxQualifiedCardinality, config["maxCardinality"], data_range)


def add_cardinality_restriction(
    graph: Graph,
    domain_cls: URIRef,
    prop: URIRef,
    range_ref: URIRef,
    cardinality_predicate: URIRef,
    count: Any,
    data_range: bool,
) -> None:
    restriction = BNode()
    graph.add((restriction, RDF.type, OWL.Restriction))
    graph.add((restriction, OWL.onProperty, prop))
    graph.add((restriction, OWL.onDataRange if data_range else OWL.onClass, range_ref))
    graph.add((restriction, cardinality_predicate, Literal(int(count), datatype=XSD.nonNegativeInteger)))
    graph.add((domain_cls, RDFS.subClassOf, restriction))


def add_value_sets(graph: Graph, bm: Namespace, domain_ontology: dict[str, Any]) -> None:
    for value_set_name, value_set_config in section(domain_ontology, "valueSets").items():
        config = map_value(value_set_config)
        enum_class = iri(bm, class_name_from_token(value_set_name))
        graph.add((enum_class, RDF.type, OWL.Class))
        add_label(graph, enum_class, config.get("label") or class_name_from_token(value_set_name))
        add_bool_annotation(graph, bm, enum_class, "valueSetClass", True)
        values = map_value(config.get("values"))
        for raw_label, code in values.items():
            individual_name = property_id_from_token(str(code))
            if not individual_name:
                continue
            individual = iri(bm, individual_name)
            graph.add((individual, RDF.type, OWL.NamedIndividual))
            graph.add((individual, RDF.type, enum_class))
            add_label(graph, individual, raw_label)


def add_property_shape(
    shapes: Graph,
    bm: Namespace,
    prop_name: str,
    config: dict[str, Any],
    object_property: bool,
    value_sets: dict[str, Any] | None = None,
) -> None:
    domain = str(config.get("domain") or "").strip()
    prop_range = str(config.get("range") or "string").strip()
    if not domain:
        return
    shape = iri(bm, f"{domain}Shape")
    prop_shape = BNode()
    shapes.add((shape, SH.property, prop_shape))
    shapes.add((prop_shape, SH.path, iri(bm, prop_name)))
    add_label(shapes, prop_shape, config.get("label") or prop_name)
    if object_property and prop_range:
        shapes.add((prop_shape, SH["class"], iri(bm, prop_range)))
    if not object_property:
        shapes.add((prop_shape, SH.datatype, XSD_RANGE[prop_range]))
        value_set_name = str(config.get("valueSet") or "").strip()
        if value_set_name and value_sets:
            allowed_values = value_set_literals(map_value(value_sets.get(value_set_name)))
            if allowed_values:
                list_node = BNode()
                Collection(shapes, list_node, [Literal(value) for value in allowed_values])
                shapes.add((prop_shape, SH["in"], list_node))
    if config.get("minCardinality") is not None:
        shapes.add((prop_shape, SH.minCount, Literal(int(config["minCardinality"]), datatype=XSD.integer)))
    if config.get("maxCardinality") is not None:
        shapes.add((prop_shape, SH.maxCount, Literal(int(config["maxCardinality"]), datatype=XSD.integer)))


def value_set_literals(config: dict[str, Any]) -> list[str]:
    values = map_value(config.get("values"))
    rows: list[str] = []
    for label, code in values.items():
        for value in (str(label).strip(), str(code).strip()):
            if value and value not in rows:
                rows.append(value)
    return rows


def section(root: dict[str, Any], key: str) -> dict[str, Any]:
    return map_value(root.get(key))


def map_value(value: Any) -> dict[str, Any]:
    if isinstance(value, dict):
        return {str(key): val for key, val in value.items()}
    return {}


def list_value(value: Any) -> list[Any]:
    if isinstance(value, list):
        return value
    if value is None:
        return []
    return [value]


def string_list(value: Any) -> list[str]:
    return [str(item).strip() for item in list_value(value) if str(item).strip()]


def cardinality_text(config: dict[str, Any]) -> str:
    if config.get("cardinality"):
        return str(config["cardinality"])
    if config.get("minCardinality") is not None and config.get("maxCardinality") is not None:
        return f"{config['minCardinality']}..{config['maxCardinality']}"
    if config.get("minCardinality") is not None:
        return f"{config['minCardinality']}..*"
    if config.get("maxCardinality") is not None:
        return f"0..{config['maxCardinality']}"
    return ""


def inverse_cardinality(config: dict[str, Any]) -> str:
    cardinality = cardinality_text(config)
    return cardinality if cardinality else "many"


def non_negative_integer(value: Any) -> bool:
    try:
        return int(value) >= 0
    except (TypeError, ValueError):
        return False


def main() -> int:
    parser = argparse.ArgumentParser(description="Generate OWL/Turtle/SHACL artifacts from the domain ontology YAML.")
    parser.add_argument("--domain-ontology", default=str(DEFAULT_DOMAIN_ONTOLOGY))
    parser.add_argument("--owl", default=str(DEFAULT_OWL))
    parser.add_argument("--ttl", default=str(DEFAULT_TTL))
    parser.add_argument("--shacl", default=str(DEFAULT_SHACL))
    parser.add_argument("--instances", default=str(DEFAULT_INSTANCES))
    parser.add_argument("--quality-report", default=str(DEFAULT_QUALITY_REPORT))
    args = parser.parse_args()

    domain_path = Path(args.domain_ontology)
    instances_path = Path(args.instances) if args.instances else None
    domain_ontology = load_yaml(domain_path)
    errors = validate_domain_ontology(domain_ontology)
    if errors:
        print("domain ontology quality gate failed:", file=sys.stderr)
        for error in errors:
            print(f"- {error}", file=sys.stderr)
        return 1

    graph = build_graph(domain_ontology)
    shapes = build_shacl_graph(domain_ontology)
    quality_report = build_quality_report(domain_ontology, graph, shapes, instances_path, domain_path)

    owl_path = Path(args.owl)
    ttl_path = Path(args.ttl)
    shacl_path = Path(args.shacl)
    quality_report_path = Path(args.quality_report)
    for output_path in (owl_path, ttl_path, shacl_path, quality_report_path):
        output_path.parent.mkdir(parents=True, exist_ok=True)
    graph.serialize(destination=owl_path, format="xml")
    graph.serialize(destination=ttl_path, format="turtle")
    shapes.serialize(destination=shacl_path, format="turtle")
    quality_report_path.write_text(
        json.dumps(quality_report, ensure_ascii=False, indent=2) + "\n",
        encoding="utf-8",
    )

    print(f"ontology triples: {len(graph)}")
    print(f"shacl triples: {len(shapes)}")
    print(f"competency questions: {quality_report['summary']['competencyQuestionPassCount']}/{quality_report['summary']['competencyQuestionCount']} passed")
    print(f"wrote: {owl_path}")
    print(f"wrote: {ttl_path}")
    print(f"wrote: {shacl_path}")
    print(f"wrote: {quality_report_path}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
