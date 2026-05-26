#!/usr/bin/env python3
"""Export Foundry v2 objects to RDF/Turtle instances."""
from __future__ import annotations

import argparse
import json
from datetime import date
from decimal import Decimal, InvalidOperation
from pathlib import Path
from typing import Any
from urllib.parse import quote

import pymongo
import yaml
from rdflib import Graph, Literal, Namespace, RDF, RDFS, URIRef
from rdflib.namespace import OWL, XSD


PROJECT_ROOT = Path(__file__).resolve().parents[1]
DEFAULT_CONFIG = PROJECT_ROOT / "config" / "ontology_mapping.yaml"
DEFAULT_TTL = PROJECT_ROOT / "output" / "business-instances.ttl"
DEFAULT_REPORT = PROJECT_ROOT / "docs" / "rdf_validation_report.md"
DEFAULT_ONTOLOGY_TTL = PROJECT_ROOT / "ontology" / "business-mock-ontology-v2.ttl"


XSD_TYPE = {
    "string": XSD.string,
    "text": XSD.string,
    "integer": XSD.integer,
    "decimal": XSD.decimal,
    "boolean": XSD.boolean,
    "date": XSD.date,
}


def load_config(path: Path) -> dict[str, Any]:
    with path.open("r", encoding="utf-8") as f:
        return yaml.safe_load(f)


def connect_mongo(config: dict[str, Any]):
    client = pymongo.MongoClient(config["uri"])
    return client[config["database"]]


def safe_local_name(value: str) -> str:
    return quote(value.replace(":", "_"), safe="ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789_-")


def entity_uri(namespace: Namespace, object_key: str) -> URIRef:
    return URIRef(str(namespace) + safe_local_name(object_key))


def enum_uri(namespace: Namespace, enum_code: str) -> URIRef:
    return URIRef(str(namespace) + enum_code)


def literal(value: Any, prop_type: str) -> Literal:
    if prop_type == "integer":
        return Literal(int(value), datatype=XSD.integer)
    if prop_type == "decimal":
        return Literal(decimal_to_string(value), datatype=XSD.decimal)
    if prop_type == "boolean":
        return Literal(bool(value), datatype=XSD.boolean)
    if prop_type == "date":
        return Literal(str(value), datatype=XSD.date)
    return Literal(str(value), datatype=XSD_TYPE.get(prop_type, XSD.string))


def decimal_to_string(value: Any) -> str:
    try:
        decimal = value if isinstance(value, Decimal) else Decimal(str(value))
        return format(decimal, "f")
    except (InvalidOperation, TypeError, ValueError):
        return str(value)


def build_property_specs(config: dict[str, Any]) -> dict[str, dict[str, dict[str, Any]]]:
    specs: dict[str, dict[str, dict[str, Any]]] = {}
    for object_type, object_config in all_object_configs(config).items():
        specs[object_type] = object_config.get("properties", {})
    return specs


def build_relation_specs(config: dict[str, Any]) -> dict[str, dict[str, dict[str, Any]]]:
    specs: dict[str, dict[str, dict[str, Any]]] = {}
    for object_type, object_config in all_object_configs(config).items():
        specs[object_type] = object_config.get("relations", {})
    return specs


def all_object_configs(config: dict[str, Any]) -> dict[str, Any]:
    result: dict[str, Any] = {}
    result.update(config.get("objects", {}))
    result.update(config.get("document_objects", {}))
    return result


def fetch_objects(db, collection_name: str) -> list[dict[str, Any]]:
    return list(db[collection_name].find({}, {"_id": 0}).sort([("objectType", 1), ("objectId", 1)]))


def fetch_rule_findings(db, collection_name: str) -> list[dict[str, Any]]:
    return list(db[collection_name].find({}, {"_id": 0}).sort([("ruleCode", 1), ("targetObject", 1)]))


def build_graph(config: dict[str, Any], objects: list[dict[str, Any]], rule_findings: list[dict[str, Any]]) -> Graph:
    bm = Namespace(config["namespace"])
    graph = Graph()
    graph.bind("bm", bm)
    graph.bind("owl", OWL)
    graph.bind("rdf", RDF)
    graph.bind("rdfs", RDFS)
    graph.bind("xsd", XSD)

    property_specs = build_property_specs(config)
    relation_specs = build_relation_specs(config)

    for obj in objects:
        subject = entity_uri(bm, obj["objectKey"])
        rdf_class = obj["ontology"]["class"]
        graph.add((subject, RDF.type, URIRef(str(bm) + rdf_class)))
        graph.add((subject, RDFS.label, Literal(obj["label"], lang="zh")))

        for prop_name, value in obj.get("properties", {}).items():
            if value is None:
                continue
            spec = property_specs[obj["objectType"]][prop_name]
            predicate = URIRef(str(bm) + spec["rdf_property"])
            if spec["type"] == "enum":
                graph.add((subject, predicate, enum_uri(bm, value)))
            else:
                graph.add((subject, predicate, literal(value, spec["type"])))

        for relation_name, value in obj.get("relations", {}).items():
            if value is None:
                continue
            spec = relation_specs[obj["objectType"]][relation_name]
            predicate = URIRef(str(bm) + spec["rdf_property"])
            if isinstance(value, list):
                for target in value:
                    graph.add((subject, predicate, entity_uri(bm, target)))
            else:
                graph.add((subject, predicate, entity_uri(bm, value)))

    add_rule_finding_triples(graph, bm, rule_findings)
    return graph


def rule_uri(namespace: Namespace, rule_code: str) -> URIRef:
    return URIRef(str(namespace) + "Rule_" + safe_local_name(rule_code))


def finding_uri(namespace: Namespace, finding_key: str) -> URIRef:
    return URIRef(str(namespace) + "Finding_" + safe_local_name(finding_key))


def add_rule_finding_triples(graph: Graph, bm: Namespace, findings: list[dict[str, Any]]) -> None:
    emitted_rules: set[str] = set()
    for finding in findings:
        rule_code = finding["ruleCode"]
        rule_subject = rule_uri(bm, rule_code)
        if rule_code not in emitted_rules:
            graph.add((rule_subject, RDF.type, URIRef(str(bm) + "Rule")))
            graph.add((rule_subject, RDFS.label, Literal(finding["ruleName"], lang="zh")))
            graph.add((rule_subject, URIRef(str(bm) + "hasRuleCode"), Literal(rule_code, datatype=XSD.string)))
            graph.add((rule_subject, URIRef(str(bm) + "hasRuleName"), Literal(finding["ruleName"], datatype=XSD.string)))
            if finding.get("ruleDomain"):
                graph.add((rule_subject, URIRef(str(bm) + "hasRuleDomain"), Literal(finding["ruleDomain"], datatype=XSD.string)))
            if finding.get("ruleVersion"):
                graph.add((rule_subject, URIRef(str(bm) + "hasRuleVersion"), Literal(finding["ruleVersion"], datatype=XSD.string)))
            emitted_rules.add(rule_code)

        finding_subject = finding_uri(bm, finding["findingKey"])
        graph.add((finding_subject, RDF.type, URIRef(str(bm) + "RuleFinding")))
        graph.add((finding_subject, RDFS.label, Literal(f"{rule_code} {finding['targetObject']}", lang="zh")))
        graph.add((finding_subject, URIRef(str(bm) + "triggeredRule"), rule_subject))
        graph.add((finding_subject, URIRef(str(bm) + "affectsObject"), entity_uri(bm, finding["targetObject"])))
        graph.add((finding_subject, URIRef(str(bm) + "hasSeverity"), Literal(finding["severity"], datatype=XSD.string)))
        graph.add((finding_subject, URIRef(str(bm) + "hasCondition"), Literal(finding.get("condition", ""), datatype=XSD.string)))
        graph.add((finding_subject, URIRef(str(bm) + "hasEvidence"), Literal(json.dumps(finding.get("evidence", {}), ensure_ascii=False), datatype=XSD.string)))
        graph.add((finding_subject, URIRef(str(bm) + "hasRecommendation"), Literal(finding.get("recommendation", ""), datatype=XSD.string)))
        graph.add((finding_subject, URIRef(str(bm) + "hasFindingStatus"), Literal(finding.get("status", "open"), datatype=XSD.string)))
        if finding.get("detectedAt"):
            graph.add((finding_subject, URIRef(str(bm) + "hasDetectedAt"), Literal(finding["detectedAt"], datatype=XSD.dateTime)))
        for field in finding.get("evidenceFields", []):
            graph.add((finding_subject, URIRef(str(bm) + "hasEvidenceField"), Literal(field, datatype=XSD.string)))
        for related in finding.get("relatedObjects", []):
            if related:
                graph.add((finding_subject, URIRef(str(bm) + "relatedObject"), entity_uri(bm, related)))


def query_count(graph: Graph, query: str) -> int:
    rows = list(graph.query(query))
    if not rows:
        return 0
    return int(rows[0][0].toPython())


def write_validation_report(path: Path, config: dict[str, Any], instance_graph: Graph, ontology_ttl: Path, as_of: str) -> None:
    combined = Graph()
    combined.parse(ontology_ttl, format="turtle")
    for triple in instance_graph:
        combined.add(triple)

    prefix = f"PREFIX bm: <{config['namespace']}>\nPREFIX xsd: <http://www.w3.org/2001/XMLSchema#>\n"
    queries = {
        "PurchaseOrder 实例数": "SELECT (COUNT(?s) AS ?cnt) WHERE { ?s a bm:PurchaseOrder . }",
        "Material 实例数": "SELECT (COUNT(?s) AS ?cnt) WHERE { ?s a bm:Material . }",
        "Supplier 实例数": "SELECT (COUNT(?s) AS ?cnt) WHERE { ?s a bm:Supplier . }",
        "Delivery 实例数": "SELECT (COUNT(?s) AS ?cnt) WHERE { ?s a bm:Delivery . }",
        "Approval 实例数": "SELECT (COUNT(?s) AS ?cnt) WHERE { ?s a bm:Approval . }",
        "QCReport 实例数": "SELECT (COUNT(?s) AS ?cnt) WHERE { ?s a bm:QCReport . }",
        "超期交付数": "SELECT (COUNT(?d) AS ?cnt) WHERE { ?d a bm:Delivery ; bm:hasIsOverdue true . }",
        "A类物料缺备用供应商数": "SELECT (COUNT(?m) AS ?cnt) WHERE { ?m a bm:Material ; bm:hasCategory bm:cat_a . FILTER NOT EXISTS { ?m bm:hasBackupSupplier ?s . } }",
        "认证过期供应商数": f"SELECT (COUNT(?s) AS ?cnt) WHERE {{ ?s a bm:Supplier ; bm:hasCertification ?cert ; bm:hasCertExpireDate ?expire . FILTER (?cert != bm:cert_none && ?expire < \"{as_of}\"^^xsd:date) }}",
        "已结算但无质检通过订单数": "SELECT (COUNT(?o) AS ?cnt) WHERE { ?o a bm:PurchaseOrder ; bm:hasStatus bm:status_settled . FILTER NOT EXISTS { ?o bm:hasDelivery ?d . ?d bm:hasQCReport ?qc . ?qc bm:hasQCDecision bm:qc_pass . } }",
        "RuleFinding 实例数": "SELECT (COUNT(?f) AS ?cnt) WHERE { ?f a bm:RuleFinding . }",
        "Blocking 规则命中数": "SELECT (COUNT(?f) AS ?cnt) WHERE { ?f a bm:RuleFinding ; bm:hasSeverity ?severity . FILTER(STR(?severity) = \"blocking\") }",
    }

    lines = [
        "# RDF 导出校验报告",
        "",
        f"- 实例三元组数：{len(instance_graph)}",
        f"- 合并本体后三元组数：{len(combined)}",
        "",
        "## SPARQL 校验结果",
        "",
    ]
    for name, sparql in queries.items():
        count = query_count(combined, prefix + sparql)
        lines.append(f"- {name}：{count}")
    path.write_text("\n".join(lines), encoding="utf-8")


def main() -> int:
    parser = argparse.ArgumentParser(description="Export Foundry v2 objects to RDF/Turtle.")
    parser.add_argument("--config", default=str(DEFAULT_CONFIG))
    parser.add_argument("--ttl", default=str(DEFAULT_TTL))
    parser.add_argument("--report", default=str(DEFAULT_REPORT))
    parser.add_argument("--ontology-ttl", default=str(DEFAULT_ONTOLOGY_TTL))
    parser.add_argument("--as-of", default=date.today().isoformat())
    args = parser.parse_args()

    config = load_config(Path(args.config))
    db = connect_mongo(config["mongodb"])
    objects = fetch_objects(db, config["mongodb"]["collections"]["objects"])
    rule_findings = fetch_rule_findings(db, config["mongodb"].get("collections", {}).get("rule_findings", "rule_findings"))
    graph = build_graph(config, objects, rule_findings)

    ttl_path = Path(args.ttl)
    report_path = Path(args.report)
    ttl_path.parent.mkdir(parents=True, exist_ok=True)
    report_path.parent.mkdir(parents=True, exist_ok=True)
    graph.serialize(destination=ttl_path, format="turtle")
    write_validation_report(report_path, config, graph, Path(args.ontology_ttl), args.as_of)

    summary = {
        "objects": len(objects),
        "ruleFindings": len(rule_findings),
        "instanceTriples": len(graph),
        "ttl": str(ttl_path),
        "report": str(report_path),
    }
    print(json.dumps(summary, ensure_ascii=False, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
