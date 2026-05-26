#!/usr/bin/env python3
"""Generate business-mock ontology v2 from ontology_mapping.yaml."""
from __future__ import annotations

import argparse
from pathlib import Path
from typing import Any

import yaml
from rdflib import Graph, Literal, Namespace, RDF, RDFS, URIRef
from rdflib.namespace import OWL, XSD


PROJECT_ROOT = Path(__file__).resolve().parents[1]
DEFAULT_CONFIG = PROJECT_ROOT / "config" / "ontology_mapping.yaml"
DEFAULT_OWL = PROJECT_ROOT / "ontology" / "business-mock-ontology-v2.owl"
DEFAULT_TTL = PROJECT_ROOT / "ontology" / "business-mock-ontology-v2.ttl"


ENUM_CLASS_NAMES = {
    "order_status": "OrderStatus",
    "approval_level": "ApprovalLevel",
    "approval_result": "ApprovalResult",
    "qc_decision": "QCDecision",
    "material_category": "MaterialCategory",
    "supplier_rating": "SupplierRating",
    "certification": "Certification",
}


ENUM_PROPERTY_RANGES = {
    "hasStatus": "OrderStatus",
    "hasApprovalLevel": "ApprovalLevel",
    "hasResult": "ApprovalResult",
    "hasQCDecision": "QCDecision",
    "hasCategory": "MaterialCategory",
    "hasRating": "SupplierRating",
    "hasCertification": "Certification",
}


XSD_RANGE = {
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


def iri(ns: Namespace, name: str) -> URIRef:
    return URIRef(str(ns) + name)


def add_label(graph: Graph, subject: URIRef, label: str) -> None:
    graph.add((subject, RDFS.label, Literal(label, lang="zh")))


def class_name_from_token(value: str) -> str:
    parts = [part for part in str(value).replace("-", "_").split("_") if part]
    if not parts:
        return "ValueSet"
    return "".join(part[:1].upper() + part[1:] for part in parts)


def enum_class_name(enum_name: str) -> str:
    return ENUM_CLASS_NAMES.get(enum_name, class_name_from_token(enum_name))


def build_graph(config: dict[str, Any]) -> Graph:
    namespace = config["namespace"]
    bm = Namespace(namespace)
    graph = Graph()
    graph.bind("bm", bm)
    graph.bind("owl", OWL)
    graph.bind("rdf", RDF)
    graph.bind("rdfs", RDFS)
    graph.bind("xsd", XSD)

    ontology = URIRef(namespace.rstrip("#"))
    graph.add((ontology, RDF.type, OWL.Ontology))
    graph.add((ontology, RDFS.label, Literal("采购供应链本体 v2", lang="zh")))
    graph.add((ontology, RDFS.comment, Literal("基于 Foundry 对象层的企业本体论语义检索模型", lang="zh")))

    object_configs = all_object_configs(config)

    for object_type, object_config in object_configs.items():
        cls = iri(bm, object_config["rdf_class"])
        graph.add((cls, RDF.type, OWL.Class))
        add_label(graph, cls, object_config["label"])

    extra_classes = {
        "Rule": "规则",
        "RuleFinding": "规则命中",
    }
    for class_name, label in extra_classes.items():
        cls = iri(bm, class_name)
        graph.add((cls, RDF.type, OWL.Class))
        add_label(graph, cls, label)

    for enum_name, enum_values in config["enums"].items():
        enum_class = iri(bm, enum_class_name(enum_name))
        graph.add((enum_class, RDF.type, OWL.Class))
        add_label(graph, enum_class, enum_class_name(enum_name))
        for raw_label, code in enum_values.items():
            individual = iri(bm, code)
            graph.add((individual, RDF.type, OWL.NamedIndividual))
            graph.add((individual, RDF.type, enum_class))
            add_label(graph, individual, raw_label)

    datatype_props: dict[str, tuple[set[str], URIRef]] = {}
    object_props: dict[str, tuple[set[str], set[str]]] = {}

    for object_type, object_config in object_configs.items():
        domain = object_config["rdf_class"]
        for prop_config in object_config.get("properties", {}).values():
            rdf_property = prop_config["rdf_property"]
            prop_type = prop_config["type"]
            if prop_type == "enum":
                enum_range = ENUM_PROPERTY_RANGES.get(rdf_property, enum_class_name(prop_config.get("enum", rdf_property)))
                object_props.setdefault(rdf_property, (set(), set()))
                object_props[rdf_property][0].add(domain)
                object_props[rdf_property][1].add(enum_range)
            else:
                datatype_props.setdefault(rdf_property, (set(), XSD_RANGE[prop_type]))
                datatype_props[rdf_property][0].add(domain)

        for relation_config in object_config.get("relations", {}).values():
            rdf_property = relation_config["rdf_property"]
            target_type = relation_config["target_type"]
            target_class = object_configs[target_type]["rdf_class"]
            object_props.setdefault(rdf_property, (set(), set()))
            object_props[rdf_property][0].add(domain)
            object_props[rdf_property][1].add(target_class)

    for prop_name, (domains, data_range) in sorted(datatype_props.items()):
        prop = iri(bm, prop_name)
        graph.add((prop, RDF.type, OWL.DatatypeProperty))
        for domain in sorted(domains):
            graph.add((prop, RDFS.domain, iri(bm, domain)))
        graph.add((prop, RDFS.range, data_range))
        add_label(graph, prop, prop_name)

    for prop_name, (domains, ranges) in sorted(object_props.items()):
        prop = iri(bm, prop_name)
        graph.add((prop, RDF.type, OWL.ObjectProperty))
        for domain in sorted(domains):
            graph.add((prop, RDFS.domain, iri(bm, domain)))
        for range_name in sorted(ranges):
            graph.add((prop, RDFS.range, iri(bm, range_name)))
        add_label(graph, prop, prop_name)

    extra_datatype_properties = {
        "hasRuleCode": ("Rule", XSD.string, "规则编号"),
        "hasRuleName": ("Rule", XSD.string, "规则名称"),
        "hasRuleDomain": ("Rule", XSD.string, "规则领域"),
        "hasRuleVersion": ("Rule", XSD.string, "规则版本"),
        "hasSeverity": ("RuleFinding", XSD.string, "严重等级"),
        "hasCondition": ("RuleFinding", XSD.string, "触发条件"),
        "hasEvidence": ("RuleFinding", XSD.string, "规则证据 JSON"),
        "hasEvidenceField": ("RuleFinding", XSD.string, "证据字段"),
        "hasRecommendation": ("RuleFinding", XSD.string, "建议动作"),
        "hasFindingStatus": ("RuleFinding", XSD.string, "命中状态"),
        "hasDetectedAt": ("RuleFinding", XSD.dateTime, "发现时间"),
    }
    for prop_name, (domain, data_range, label) in extra_datatype_properties.items():
        prop = iri(bm, prop_name)
        graph.add((prop, RDF.type, OWL.DatatypeProperty))
        graph.add((prop, RDFS.domain, iri(bm, domain)))
        graph.add((prop, RDFS.range, data_range))
        add_label(graph, prop, label)

    extra_object_properties = {
        "triggeredRule": ("RuleFinding", "Rule", "命中的规则"),
        "affectsObject": ("RuleFinding", "Thing", "影响对象"),
        "relatedObject": ("RuleFinding", "Thing", "相关对象"),
    }
    for prop_name, (domain, range_name, label) in extra_object_properties.items():
        prop = iri(bm, prop_name)
        graph.add((prop, RDF.type, OWL.ObjectProperty))
        graph.add((prop, RDFS.domain, iri(bm, domain)))
        if range_name != "Thing":
            graph.add((prop, RDFS.range, iri(bm, range_name)))
        add_label(graph, prop, label)

    return graph


def all_object_configs(config: dict[str, Any]) -> dict[str, Any]:
    result: dict[str, Any] = {}
    result.update(config.get("objects", {}))
    result.update(config.get("document_objects", {}))
    return result


def main() -> int:
    parser = argparse.ArgumentParser(description="Generate OWL/Turtle ontology v2.")
    parser.add_argument("--config", default=str(DEFAULT_CONFIG))
    parser.add_argument("--owl", default=str(DEFAULT_OWL))
    parser.add_argument("--ttl", default=str(DEFAULT_TTL))
    args = parser.parse_args()

    config = load_config(Path(args.config))
    graph = build_graph(config)

    owl_path = Path(args.owl)
    ttl_path = Path(args.ttl)
    owl_path.parent.mkdir(parents=True, exist_ok=True)
    ttl_path.parent.mkdir(parents=True, exist_ok=True)
    graph.serialize(destination=owl_path, format="xml")
    graph.serialize(destination=ttl_path, format="turtle")

    print(f"ontology triples: {len(graph)}")
    print(f"wrote: {owl_path}")
    print(f"wrote: {ttl_path}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
