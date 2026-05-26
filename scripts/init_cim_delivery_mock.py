#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Create a realistic CIM software delivery mock database in local MySQL.

The dataset is intentionally separate from the existing procurement demo
database. It models a CIM software project around contracts, delivery,
finance, production-system events, and after-sales service facts.
"""

from __future__ import annotations

import argparse
import random
import re
from datetime import date, datetime, timedelta
from decimal import Decimal
from typing import Any

import pymysql


DEFAULT_DB = "cim_delivery_mock"
SEED = 20260520


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(description="Initialize CIM delivery mock data in MySQL.")
    parser.add_argument("--host", default="localhost")
    parser.add_argument("--port", type=int, default=3306)
    parser.add_argument("--user", default="root")
    parser.add_argument("--password", default="")
    parser.add_argument("--database", default=DEFAULT_DB)
    parser.add_argument("--reset", action="store_true", help="Drop and recreate the target database.")
    return parser.parse_args()


def ident(name: str) -> str:
    if not re.fullmatch(r"[A-Za-z0-9_]+", name):
        raise ValueError(f"Unsafe MySQL identifier: {name!r}")
    return f"`{name}`"


def connect(args: argparse.Namespace, database: str | None = None):
    return pymysql.connect(
        host=args.host,
        port=args.port,
        user=args.user,
        password=args.password,
        database=database,
        charset="utf8mb4",
        autocommit=True,
        cursorclass=pymysql.cursors.DictCursor,
    )


def execute_many(cursor, sql: str, rows: list[tuple[Any, ...]]) -> None:
    if rows:
        cursor.executemany(sql, rows)


def d(value: str | int | float) -> Decimal:
    return Decimal(str(value))


def dt(day: str, hour: int = 9, minute: int = 0) -> datetime:
    return datetime.fromisoformat(day) + timedelta(hours=hour, minutes=minute)


def days_after(day: date | datetime | str, days: int) -> date:
    base = date.fromisoformat(day) if isinstance(day, str) else day
    if isinstance(base, datetime):
        base = base.date()
    return base + timedelta(days=days)


DDL = [
    """
    CREATE TABLE customers (
      customer_id VARCHAR(40) PRIMARY KEY,
      customer_name VARCHAR(120) NOT NULL,
      industry VARCHAR(80),
      region VARCHAR(80),
      site_name VARCHAR(120),
      business_contact VARCHAR(80),
      it_contact VARCHAR(80),
      status VARCHAR(30) NOT NULL,
      created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE projects (
      project_id VARCHAR(40) PRIMARY KEY,
      customer_id VARCHAR(40) NOT NULL,
      project_name VARCHAR(120) NOT NULL,
      project_type VARCHAR(60),
      primary_contract_no VARCHAR(60),
      capacity_before VARCHAR(40),
      target_capacity VARCHAR(40),
      vendor_pm VARCHAR(80),
      customer_pm VARCHAR(80),
      planned_start DATE,
      planned_go_live DATE,
      revised_go_live DATE,
      actual_go_live DATE,
      current_status VARCHAR(40),
      FOREIGN KEY (customer_id) REFERENCES customers(customer_id)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE contracts (
      contract_id VARCHAR(60) PRIMARY KEY,
      project_id VARCHAR(40) NOT NULL,
      contract_no VARCHAR(80) NOT NULL,
      document_type VARCHAR(40) NOT NULL,
      document_name VARCHAR(160) NOT NULL,
      original_contract_no VARCHAR(80),
      signed_date DATE,
      contract_amount_tax_included DECIMAL(14,2),
      cumulative_amount_tax_included DECIMAL(14,2),
      currency VARCHAR(10) DEFAULT 'CNY',
      effective_delivery_date DATE,
      warranty_months INT,
      contract_status VARCHAR(40),
      remarks VARCHAR(300),
      FOREIGN KEY (project_id) REFERENCES projects(project_id),
      UNIQUE KEY uk_contract_no (contract_no)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE product_modules (
      module_id VARCHAR(40) PRIMARY KEY,
      module_code VARCHAR(40) NOT NULL UNIQUE,
      module_name VARCHAR(120) NOT NULL,
      module_category VARCHAR(60),
      core_flag TINYINT(1) DEFAULT 0,
      owning_team VARCHAR(80),
      contract_visible_flag TINYINT(1) DEFAULT 1,
      lifecycle_status VARCHAR(40)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE contract_lines (
      line_id VARCHAR(70) PRIMARY KEY,
      contract_id VARCHAR(60) NOT NULL,
      phase VARCHAR(40),
      module_id VARCHAR(40),
      line_category VARCHAR(60),
      quantity DECIMAL(12,2),
      unit_basis VARCHAR(40),
      unit_price_untaxed DECIMAL(14,2),
      amount_untaxed DECIMAL(14,2),
      tax_rate DECIMAL(6,4),
      amount_tax_included DECIMAL(14,2),
      remark VARCHAR(300),
      source_accuracy_note VARCHAR(240),
      FOREIGN KEY (contract_id) REFERENCES contracts(contract_id),
      FOREIGN KEY (module_id) REFERENCES product_modules(module_id)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE license_entitlements (
      entitlement_id VARCHAR(70) PRIMARY KEY,
      project_id VARCHAR(40) NOT NULL,
      module_id VARCHAR(40) NOT NULL,
      metric VARCHAR(60) NOT NULL,
      contract_qty DECIMAL(12,2),
      revised_qty DECIMAL(12,2),
      activated_qty DECIMAL(12,2),
      consumed_qty DECIMAL(12,2),
      effective_from DATE,
      source_doc_no VARCHAR(80),
      data_quality_note VARCHAR(240),
      FOREIGN KEY (project_id) REFERENCES projects(project_id),
      FOREIGN KEY (module_id) REFERENCES product_modules(module_id)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE implementation_tasks (
      task_id VARCHAR(70) PRIMARY KEY,
      project_id VARCHAR(40) NOT NULL,
      module_id VARCHAR(40),
      task_name VARCHAR(180) NOT NULL,
      workstream VARCHAR(80),
      planned_start DATE,
      planned_finish DATE,
      actual_start DATE,
      actual_finish DATE,
      owner VARCHAR(80),
      task_status VARCHAR(40),
      delay_days INT,
      blocker_reason VARCHAR(240),
      contract_related_flag TINYINT(1) DEFAULT 1,
      FOREIGN KEY (project_id) REFERENCES projects(project_id),
      FOREIGN KEY (module_id) REFERENCES product_modules(module_id)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE delivery_milestones (
      milestone_id VARCHAR(70) PRIMARY KEY,
      project_id VARCHAR(40) NOT NULL,
      source_contract_no VARCHAR(80),
      phase VARCHAR(40),
      milestone_name VARCHAR(180) NOT NULL,
      planned_date DATE,
      revised_date DATE,
      actual_date DATE,
      milestone_status VARCHAR(40),
      acceptance_required TINYINT(1),
      payment_related TINYINT(1),
      slippage_reason VARCHAR(240),
      FOREIGN KEY (project_id) REFERENCES projects(project_id)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE acceptance_records (
      acceptance_id VARCHAR(70) PRIMARY KEY,
      project_id VARCHAR(40) NOT NULL,
      milestone_id VARCHAR(70),
      module_id VARCHAR(40),
      acceptance_name VARCHAR(180) NOT NULL,
      submitted_date DATE,
      signed_date DATE,
      result VARCHAR(40),
      accepted_by VARCHAR(80),
      evidence_doc_no VARCHAR(80),
      conditional_flag TINYINT(1),
      remaining_issue_count INT,
      remark VARCHAR(300),
      FOREIGN KEY (project_id) REFERENCES projects(project_id),
      FOREIGN KEY (milestone_id) REFERENCES delivery_milestones(milestone_id),
      FOREIGN KEY (module_id) REFERENCES product_modules(module_id)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE acceptance_issues (
      issue_id VARCHAR(70) PRIMARY KEY,
      acceptance_id VARCHAR(70) NOT NULL,
      module_id VARCHAR(40),
      severity VARCHAR(20),
      issue_title VARCHAR(200),
      opened_at DATE,
      closed_at DATE,
      issue_status VARCHAR(40),
      owner_side VARCHAR(40),
      business_impact VARCHAR(240),
      FOREIGN KEY (acceptance_id) REFERENCES acceptance_records(acceptance_id),
      FOREIGN KEY (module_id) REFERENCES product_modules(module_id)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE payment_milestones (
      payment_id VARCHAR(70) PRIMARY KEY,
      contract_id VARCHAR(60) NOT NULL,
      phase VARCHAR(40),
      sequence_no INT,
      trigger_condition VARCHAR(260),
      ratio DECIMAL(8,4),
      basis_amount DECIMAL(14,2),
      planned_amount DECIMAL(14,2),
      due_date DATE,
      payment_status VARCHAR(40),
      acceptance_id VARCHAR(70),
      invoice_status VARCHAR(40),
      collection_status VARCHAR(40),
      mismatch_note VARCHAR(300),
      FOREIGN KEY (contract_id) REFERENCES contracts(contract_id),
      FOREIGN KEY (acceptance_id) REFERENCES acceptance_records(acceptance_id)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE invoices (
      invoice_id VARCHAR(70) PRIMARY KEY,
      payment_id VARCHAR(70) NOT NULL,
      invoice_no VARCHAR(80) NOT NULL,
      invoice_date DATE,
      tax_included_amount DECIMAL(14,2),
      tax_amount DECIMAL(14,2),
      invoice_status VARCHAR(40),
      days_after_trigger INT,
      FOREIGN KEY (payment_id) REFERENCES payment_milestones(payment_id),
      UNIQUE KEY uk_invoice_no (invoice_no)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE collections (
      collection_id VARCHAR(70) PRIMARY KEY,
      invoice_id VARCHAR(70) NOT NULL,
      received_date DATE,
      received_amount DECIMAL(14,2),
      bank_account_tail VARCHAR(20),
      writeoff_status VARCHAR(40),
      FOREIGN KEY (invoice_id) REFERENCES invoices(invoice_id)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE equipment_endpoints (
      endpoint_id VARCHAR(70) PRIMARY KEY,
      project_id VARCHAR(40) NOT NULL,
      equipment_code VARCHAR(60) NOT NULL,
      equipment_type VARCHAR(60),
      vendor VARCHAR(80),
      line_name VARCHAR(60),
      protocol VARCHAR(40),
      planned_connect_date DATE,
      actual_connect_date DATE,
      connection_status VARCHAR(40),
      rtd_enabled TINYINT(1),
      last_heartbeat DATETIME,
      remarks VARCHAR(240),
      FOREIGN KEY (project_id) REFERENCES projects(project_id),
      UNIQUE KEY uk_equipment_code (equipment_code)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE mes_lots (
      lot_id VARCHAR(70) PRIMARY KEY,
      project_id VARCHAR(40) NOT NULL,
      lot_no VARCHAR(80) NOT NULL,
      product_code VARCHAR(60),
      route_code VARCHAR(60),
      current_operation VARCHAR(80),
      current_equipment VARCHAR(60),
      qty INT,
      lot_status VARCHAR(40),
      hold_reason VARCHAR(180),
      created_at DATETIME,
      completed_at DATETIME,
      FOREIGN KEY (project_id) REFERENCES projects(project_id),
      UNIQUE KEY uk_lot_no (lot_no)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE rtd_dispatch_jobs (
      job_id VARCHAR(80) PRIMARY KEY,
      project_id VARCHAR(40) NOT NULL,
      lot_id VARCHAR(70),
      dispatch_time DATETIME,
      target_equipment VARCHAR(60),
      assigned_equipment VARCHAR(60),
      queue_seconds INT,
      rule_set_version VARCHAR(40),
      dispatch_result VARCHAR(40),
      override_flag TINYINT(1),
      override_reason VARCHAR(180),
      FOREIGN KEY (project_id) REFERENCES projects(project_id),
      FOREIGN KEY (lot_id) REFERENCES mes_lots(lot_id)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE eap_event_logs (
      event_id VARCHAR(80) PRIMARY KEY,
      project_id VARCHAR(40) NOT NULL,
      endpoint_id VARCHAR(70) NOT NULL,
      event_time DATETIME,
      event_type VARCHAR(50),
      transaction_id VARCHAR(80),
      recipe_id VARCHAR(80),
      event_result VARCHAR(40),
      latency_ms INT,
      alarm_code VARCHAR(60),
      FOREIGN KEY (project_id) REFERENCES projects(project_id),
      FOREIGN KEY (endpoint_id) REFERENCES equipment_endpoints(endpoint_id)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE interface_runs (
      run_id VARCHAR(80) PRIMARY KEY,
      project_id VARCHAR(40) NOT NULL,
      interface_name VARCHAR(80),
      direction VARCHAR(30),
      business_object VARCHAR(80),
      batch_no VARCHAR(80),
      started_at DATETIME,
      finished_at DATETIME,
      row_count INT,
      success_count INT,
      failed_count INT,
      run_status VARCHAR(40),
      error_sample VARCHAR(240),
      FOREIGN KEY (project_id) REFERENCES projects(project_id)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE change_requests (
      cr_id VARCHAR(70) PRIMARY KEY,
      project_id VARCHAR(40) NOT NULL,
      contract_id VARCHAR(60),
      module_id VARCHAR(40),
      cr_title VARCHAR(200),
      source VARCHAR(60),
      requested_at DATE,
      approved_at DATE,
      cr_status VARCHAR(40),
      scope_type VARCHAR(60),
      estimated_amount DECIMAL(14,2),
      charged_to_customer TINYINT(1),
      linked_supplement_no VARCHAR(80),
      FOREIGN KEY (project_id) REFERENCES projects(project_id),
      FOREIGN KEY (contract_id) REFERENCES contracts(contract_id),
      FOREIGN KEY (module_id) REFERENCES product_modules(module_id)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE internal_costs (
      cost_id VARCHAR(70) PRIMARY KEY,
      project_id VARCHAR(40) NOT NULL,
      module_id VARCHAR(40),
      cost_type VARCHAR(60),
      vendor_name VARCHAR(120),
      cost_month DATE,
      amount_untaxed DECIMAL(14,2),
      taxable TINYINT(1),
      tax_rate DECIMAL(6,4),
      linked_customer_contract VARCHAR(80),
      remark VARCHAR(240),
      FOREIGN KEY (project_id) REFERENCES projects(project_id),
      FOREIGN KEY (module_id) REFERENCES product_modules(module_id)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE service_tickets (
      ticket_id VARCHAR(80) PRIMARY KEY,
      project_id VARCHAR(40) NOT NULL,
      module_id VARCHAR(40),
      severity VARCHAR(10),
      title VARCHAR(200),
      opened_at DATETIME,
      responded_at DATETIME,
      resolved_at DATETIME,
      channel VARCHAR(40),
      ticket_status VARCHAR(40),
      response_minutes INT,
      resolve_hours DECIMAL(8,2),
      sla_response_met TINYINT(1),
      sla_resolve_met TINYINT(1),
      warranty_stage VARCHAR(40),
      customer_fault_flag TINYINT(1),
      FOREIGN KEY (project_id) REFERENCES projects(project_id),
      FOREIGN KEY (module_id) REFERENCES product_modules(module_id)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE sla_monthly_metrics (
      metric_id VARCHAR(80) PRIMARY KEY,
      project_id VARCHAR(40) NOT NULL,
      module_id VARCHAR(40),
      metric_month DATE,
      p1_p2_ticket_count INT,
      response_attainment DECIMAL(7,4),
      resolve_attainment DECIMAL(7,4),
      penalty_amount DECIMAL(14,2),
      warranty_extension_days INT,
      FOREIGN KEY (project_id) REFERENCES projects(project_id),
      FOREIGN KEY (module_id) REFERENCES product_modules(module_id)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE revenue_recognition (
      rev_id VARCHAR(80) PRIMARY KEY,
      project_id VARCHAR(40) NOT NULL,
      contract_id VARCHAR(60),
      revenue_month DATE,
      revenue_basis VARCHAR(80),
      recognized_amount DECIMAL(14,2),
      deferred_amount DECIMAL(14,2),
      evidence VARCHAR(240),
      confidence_level VARCHAR(40),
      FOREIGN KEY (project_id) REFERENCES projects(project_id),
      FOREIGN KEY (contract_id) REFERENCES contracts(contract_id)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE scenario_notes (
      note_id VARCHAR(60) PRIMARY KEY,
      note_category VARCHAR(60),
      note_text VARCHAR(500)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
]


def static_rows() -> dict[str, list[tuple[Any, ...]]]:
    customer = [(
        "CUS_SEEYA_HF",
        "合肥视涯显示科技有限公司",
        "12英寸硅基 OLED / 半导体显示",
        "安徽合肥新站区",
        "合肥综合保税区通淮中路99号",
        "宋厚阳",
        "客户IT-周工",
        "active",
    )]
    project = [(
        "PRJ_SEEYA_CIM_2023",
        "CUS_SEEYA_HF",
        "CIM项目软件",
        "CIM software implementation",
        "CGHT20230135",
        "5K",
        "10K",
        "苏澜",
        "宋厚阳",
        date(2023, 8, 10),
        date(2024, 12, 31),
        date(2025, 2, 28),
        date(2025, 3, 18),
        "warranty_hypercare_with_open_items",
    )]
    contracts = [
        (
            "CON_CGHT20230135",
            "PRJ_SEEYA_CIM_2023",
            "CGHT20230135",
            "MainContract",
            "软件采购合同",
            None,
            date(2023, 8, 10),
            d("4695800.00"),
            d("4695800.00"),
            "CNY",
            date(2024, 12, 31),
            12,
            "amended",
            "主合同金额和交付日期已被补充协议调整。",
        ),
        (
            "CON_CGHT20230135_BCXY_001",
            "PRJ_SEEYA_CIM_2023",
            "CGHT20230135-BCXY-001",
            "SupplementalAgreement",
            "CIM项目软件采购合同补充协议",
            "CGHT20230135",
            date(2024, 6, 15),
            d("1161760.00"),
            d("5857560.00"),
            "CNY",
            date(2025, 2, 28),
            24,
            "active",
            "追加SPC/FDC/RMS/ERP接口和扩容，项目实际仍存在验收条件项。",
        ),
        (
            "CON_CGHT20230135_SHXY_001",
            "PRJ_SEEYA_CIM_2023",
            "CGHT20230135-SHXY-001",
            "ServiceAgreement",
            "CIM项目售后技术服务协议",
            "CGHT20230135",
            date(2025, 1, 25),
            d("254400.00"),
            None,
            "CNY",
            None,
            24,
            "active",
            "质保后年度维保报价；当前仍处于质保服务期。",
        ),
    ]
    modules = [
        ("MOD_EAP", "EAP", "Equipment Automation Program", "equipment_automation", 1, "Automation", 1, "live_with_gaps"),
        ("MOD_MES", "MES", "Manufacturing Execution System 客制化", "execution", 1, "MES Delivery", 1, "live"),
        ("MOD_RTD", "RTD", "Real Time Dispatching", "dispatch", 1, "Scheduling", 1, "conditional_live"),
        ("MOD_AQM", "AQM", "Advanced Quality Management", "quality", 1, "Quality", 1, "conditional_live"),
        ("MOD_SPC", "SPC", "Statistical Process Control", "quality", 1, "Quality", 1, "uat_pass_with_issues"),
        ("MOD_FDC", "FDC", "Fault Detection Classification", "equipment_analytics", 1, "Equipment Analytics", 1, "uat_pass_with_issues"),
        ("MOD_RMS", "RMS", "Recipe Management System", "recipe", 1, "Automation", 1, "live"),
        ("MOD_WMS", "WMS", "Warehouse Management System", "logistics", 0, "MES Delivery", 1, "live"),
        ("MOD_REPORT", "Report", "Report & dashboard", "reporting", 0, "Data", 1, "live"),
        ("MOD_CP_WAT", "CP-WAT", "CP/WAT data integration", "test_data", 0, "Data", 1, "live"),
        ("MOD_PRMS", "PRMS", "Process recipe management support", "recipe", 0, "Automation", 1, "live"),
        ("MOD_IWF_OCAP", "iWorkflow&OCAP", "Workflow and OCAP", "workflow", 0, "MES Delivery", 1, "live"),
        ("MOD_ERP_IF", "ERP_IF", "ERP数据接口", "interface", 1, "Integration", 1, "blocked_by_master_data"),
        ("MOD_CIM_BASE", "CIM_BASE", "CIM集成底座", "platform", 1, "Architecture", 0, "live"),
        ("MOD_MCS_ADAPTER", "MCS_ADAPTER", "搬运自动化适配器", "material_control", 1, "Automation", 0, "live"),
        ("MOD_DATAHUB", "DATAHUB", "项目数据集成缓冲层", "data_platform", 0, "Data", 0, "internal_only"),
        ("MOD_IAM", "SSO_IAM", "SSO/权限集成", "security", 0, "Architecture", 0, "requested_not_contracted"),
    ]
    return {
        "customers": customer,
        "projects": project,
        "contracts": contracts,
        "product_modules": modules,
    }


def contract_line_rows() -> list[tuple[Any, ...]]:
    main = "CON_CGHT20230135"
    supplement = "CON_CGHT20230135_BCXY_001"
    rows = [
        ("CL_MAIN_001", main, "CIM一期", "MOD_EAP", "软件", d(11), "Type", d(120000), d(1320000), d("0.0600"), d(1399200), "11个Type（11个机台）", "合同写Type，实施系统按设备端点管理，口径不完全一致。"),
        ("CL_MAIN_002", main, "CIM一期", "MOD_IWF_OCAP", "软件", d(1), "套", d(280000), d(280000), d("0.0600"), d(296800), "", None),
        ("CL_MAIN_003", main, "CIM一期", "MOD_WMS", "软件", d(1), "套", d(250000), d(250000), d("0.0600"), d(265000), "", None),
        ("CL_MAIN_004", main, "CIM一期", "MOD_REPORT", "软件", d(1), "套", d(150000), d(150000), d("0.0600"), d(159000), "客户购买第三方平台license", "第三方license成本在internal_costs里独立体现。"),
        ("CL_MAIN_005", main, "CIM一期", "MOD_CP_WAT", "软件", d(1), "套", d(180000), d(180000), d("0.0600"), d(190800), "含第三方软件", None),
        ("CL_MAIN_006", main, "CIM一期", "MOD_PRMS", "软件", d(1), "套", d(200000), d(200000), d("0.0600"), d(212000), "", None),
        ("CL_MAIN_007", main, "CIM一期", "MOD_MES", "实施服务费", d(1), "项目", d(750000), d(750000), d("0.0600"), d(795000), "项目管理&MES客制化&维保", "项目管理和MES客制化被合在一个合同明细，实施数据拆分为多个任务。"),
        ("CL_MAIN_008", main, "CIM二期", "MOD_RTD", "软件", d(1), "套", d(580000), d(580000), d("0.0600"), d(614800), "", None),
        ("CL_MAIN_009", main, "CIM二期", "MOD_AQM", "软件", d(1), "套", d(720000), d(720000), d("0.0600"), d(763200), "", None),
        ("CL_SUP_001", supplement, "补充范围", "MOD_SPC", "软件", d(1), "套", d(280000), d(280000), d("0.0600"), d(296800), "新增SPC模块", None),
        ("CL_SUP_002", supplement, "补充范围", "MOD_FDC", "软件", d(1), "套", d(250000), d(250000), d("0.0600"), d(265000), "新增FDC模块", None),
        ("CL_SUP_003", supplement, "补充范围", "MOD_RMS", "软件", d(1), "套", d(180000), d(180000), d("0.0600"), d(190800), "新增RMS模块", None),
        ("CL_SUP_004", supplement, "补充范围", "MOD_ERP_IF", "接口", d(1), "项", d(220000), d(220000), d("0.0600"), d(233200), "SAP系统双向数据接口、中间件开发", "客户主数据字段变更导致联调验收滞后。"),
        ("CL_SUP_005", supplement, "扩容", "MOD_EAP", "授权扩展", d(7), "Type", d(18000), d(126000), d("0.0600"), d(133560), "EAP Type 11扩展至18", "合同按增量7个Type，license表按总授权18个Type。"),
        ("CL_SUP_006", supplement, "扩容", "MOD_WMS", "容量扩展", d(5000), "库位", d(5), d(25000), d("0.0600"), d(26500), "WMS库位 5000扩至10000", None),
        ("CL_SUP_007", supplement, "扩容", "MOD_REPORT", "并发扩展", d(30), "并发用户", d(500), d(15000), d("0.0600"), d(15900), "Report并发20扩至50", "并发授权已购买，但实际活跃用户峰值低于50。"),
    ]
    return rows


def entitlement_rows() -> list[tuple[Any, ...]]:
    project_id = "PRJ_SEEYA_CIM_2023"
    return [
        ("ENT_EAP_TYPE", project_id, "MOD_EAP", "tool_type", d(11), d(18), d(16), d(17), date(2024, 6, 15), "CGHT20230135-BCXY-001", "2个Type已授权未稳定接入，1个Type临时共用配方模板。"),
        ("ENT_WMS_BIN", project_id, "MOD_WMS", "storage_bin", d(5000), d(10000), d(9200), d(8740), date(2024, 9, 1), "CGHT20230135-BCXY-001", "WMS库位来自客户主数据，仍有部分虚拟库位未清理。"),
        ("ENT_REPORT_USER", project_id, "MOD_REPORT", "concurrent_user", d(20), d(50), d(50), d(37), date(2025, 1, 1), "CGHT20230135-BCXY-001", "合同授权50并发，最近30天峰值37。"),
        ("ENT_RTD_LINE", project_id, "MOD_RTD", "dispatch_line", d(1), d(1), d(1), d(1), date(2025, 1, 20), "CGHT20230135", "For 5K规则集已启用，10K扩产规则仍在调参。"),
        ("ENT_AQM_MODEL", project_id, "MOD_AQM", "quality_model", d(1), d(1), d(1), d(1), date(2025, 1, 20), "CGHT20230135", "AQM全自动策略部分场景仍需人工确认。"),
    ]


def milestone_rows() -> list[tuple[Any, ...]]:
    p = "PRJ_SEEYA_CIM_2023"
    return [
        ("MS_REQ_BASELINE", p, "CGHT20230135", "CIM一期", "需求调研与蓝图冻结", date(2023, 9, 15), date(2023, 9, 22), date(2023, 9, 25), "completed", 0, 0, "客户设备清单晚于计划冻结。"),
        ("MS_MES_TEMP", p, "CGHT20230135", "CIM一期", "MES上线(临时生产环境)", date(2024, 4, 30), date(2024, 5, 15), date(2024, 5, 18), "completed", 1, 1, "临时生产环境数据库权限审批延迟。"),
        ("MS_MCS_PROD", p, "CGHT20230135", "CIM一期", "搬运自动化(正式生产环境)", date(2024, 8, 31), date(2024, 9, 20), date(2024, 9, 28), "conditional_accepted", 1, 1, "部分搬运状态码需与MCS厂商二次确认。"),
        ("MS_PHASE1_ALL", p, "CGHT20230135", "CIM一期", "所有系统上线（不含RTD/AQM）", date(2024, 12, 31), date(2025, 1, 20), date(2025, 1, 20), "conditional_accepted", 1, 1, "验收单有条件通过，遗留P2/P3问题。"),
        ("MS_RTD_AQM_STUDY", p, "CGHT20230135", "CIM二期", "RTD/AQM调研结束", date(2024, 10, 31), date(2024, 11, 8), date(2024, 11, 12), "completed", 1, 1, "调研报告由客户生产部先签收，IT签字晚4天。"),
        ("MS_RTD_AQM_5K", p, "CGHT20230135", "CIM二期", "RTD/AQM上线（For 5K）", date(2025, 1, 31), date(2025, 2, 28), date(2025, 3, 18), "conditional_accepted", 1, 1, "派工延迟和AQM策略误报率仍在观察。"),
        ("MS_SPC_FDC_RMS", p, "CGHT20230135-BCXY-001", "补充范围", "SPC/FDC/RMS模块上线", date(2025, 1, 15), date(2025, 2, 8), date(2025, 2, 10), "conditional_accepted", 1, 1, "SPC规则上线后有两条控制图阈值调整。"),
        ("MS_ERP_IF_TEST", p, "CGHT20230135-BCXY-001", "补充范围", "ERP数据接口联调测试", date(2025, 1, 31), date(2025, 2, 28), None, "blocked", 1, 1, "SAP物料主数据字段长度与MES标准不一致。"),
        ("MS_STABLE_3M", p, "CGHT20230135-BCXY-001", "补充范围", "全部新增模块稳定运行3个月", date(2025, 5, 10), date(2025, 6, 18), None, "monitoring", 1, 1, "稳定运行窗口因RTD/AQM验收顺延。"),
        ("MS_SERVICE_HANDOVER", p, "CGHT20230135-SHXY-001", "售后", "质保服务交接", date(2025, 1, 25), date(2025, 1, 25), date(2025, 1, 27), "completed", 0, 0, "服务群和工单系统已启用，热线白名单补充中。"),
    ]


def acceptance_rows() -> list[tuple[Any, ...]]:
    p = "PRJ_SEEYA_CIM_2023"
    return [
        ("ACC_MES_TEMP", p, "MS_MES_TEMP", "MOD_MES", "MES临时生产环境验收", date(2024, 5, 15), date(2024, 5, 18), "pass", "客户IT/生产联合", "ACC-20240518-MES", 0, 1, "1个报表导出格式问题不影响付款。"),
        ("ACC_MCS_PROD", p, "MS_MCS_PROD", "MOD_MCS_ADAPTER", "搬运自动化正式环境验收", date(2024, 9, 20), date(2024, 9, 28), "conditional_pass", "客户自动化部", "ACC-20240928-MCS", 1, 4, "AGV状态码映射仍需现场复核。"),
        ("ACC_PHASE1", p, "MS_PHASE1_ALL", None, "CIM一期上线验收", date(2025, 1, 18), date(2025, 1, 20), "conditional_pass", "客户项目组", "CGHT20230135-YSB-001", 1, 8, "售后协议引用的验收单；客户有条件通过。"),
        ("ACC_RTD_STUDY", p, "MS_RTD_AQM_STUDY", "MOD_RTD", "RTD/AQM调研报告签收", date(2024, 11, 8), date(2024, 11, 12), "pass", "客户生产计划部", "ACC-20241112-RTD-AQM", 0, 0, "调研报告已归档。"),
        ("ACC_RTD_AQM_5K", p, "MS_RTD_AQM_5K", "MOD_RTD", "RTD/AQM For 5K上线验收", date(2025, 3, 12), date(2025, 3, 18), "conditional_pass", "客户生产/质量", "ACC-20250318-RTD-AQM", 1, 6, "RTD队列峰值时段偶发派工超30秒。"),
        ("ACC_SPC_FDC_RMS", p, "MS_SPC_FDC_RMS", "MOD_SPC", "SPC/FDC/RMS上线验收", date(2025, 2, 8), date(2025, 2, 10), "conditional_pass", "客户质量部", "ACC-20250210-QMS", 1, 5, "SPC阈值和FDC模型训练数据需补充。"),
        ("ACC_ERP_IF", p, "MS_ERP_IF_TEST", "MOD_ERP_IF", "ERP接口联调测试", date(2025, 3, 3), None, "failed", "客户IT", "UAT-ERP-202503", 1, 7, "主数据字段和财务成本中心映射未达成一致。"),
        ("ACC_EAP_EXP", p, None, "MOD_EAP", "EAP Type扩展验收", date(2025, 1, 10), date(2025, 1, 15), "partial_pass", "客户设备自动化", "ACC-20250115-EAP", 1, 3, "18个Type中16个稳定接入。"),
        ("ACC_SERVICE_HANDOVER", p, "MS_SERVICE_HANDOVER", None, "售后服务交接确认", date(2025, 1, 25), date(2025, 1, 27), "pass", "双方项目经理", "SH-HANDOVER-20250127", 0, 2, "服务群、工单系统、知识库均已启用。"),
    ]


def acceptance_issue_rows(rng: random.Random) -> list[tuple[Any, ...]]:
    issues: list[tuple[Any, ...]] = []
    templates = [
        ("ACC_PHASE1", "MOD_REPORT", "P3", "报表字段名称与客户模板不一致", "vendor", "影响月报自动出具"),
        ("ACC_PHASE1", "MOD_WMS", "P2", "WMS库位状态同步存在15分钟延迟", "joint", "影响线边仓库存可视化"),
        ("ACC_PHASE1", "MOD_EAP", "P2", "部分SECS变量命名与设备商手册不一致", "customer", "影响设备状态追踪"),
        ("ACC_MCS_PROD", "MOD_MCS_ADAPTER", "P2", "搬运完成回报偶发重复", "vendor", "可能造成批次状态重复更新"),
        ("ACC_RTD_AQM_5K", "MOD_RTD", "P2", "峰值时段派工队列超过30秒", "vendor", "影响生产调度效率"),
        ("ACC_RTD_AQM_5K", "MOD_AQM", "P3", "AQM误报率高于试运行目标", "vendor", "需继续校准质量模型"),
        ("ACC_SPC_FDC_RMS", "MOD_SPC", "P3", "两条SPC控制图阈值需调整", "customer", "不影响上线但影响预警准确率"),
        ("ACC_SPC_FDC_RMS", "MOD_FDC", "P2", "FDC训练样本不足导致分类不稳定", "joint", "影响故障根因分析可信度"),
        ("ACC_ERP_IF", "MOD_ERP_IF", "P1", "SAP物料编码长度超过接口字段", "customer", "阻塞ERP联调通过"),
        ("ACC_ERP_IF", "MOD_ERP_IF", "P2", "成本中心和工单号映射规则未冻结", "customer", "影响财务对账"),
        ("ACC_EAP_EXP", "MOD_EAP", "P2", "2个新增Type尚未完成Recipe下载验证", "vendor", "影响EAP扩容完整验收"),
        ("ACC_SERVICE_HANDOVER", "MOD_CIM_BASE", "P4", "客户热线白名单漏配一个值班号码", "vendor", "影响应急联系冗余"),
    ]
    base_dates = {
        "ACC_PHASE1": date(2025, 1, 20),
        "ACC_MCS_PROD": date(2024, 9, 28),
        "ACC_RTD_AQM_5K": date(2025, 3, 18),
        "ACC_SPC_FDC_RMS": date(2025, 2, 10),
        "ACC_ERP_IF": date(2025, 3, 3),
        "ACC_EAP_EXP": date(2025, 1, 15),
        "ACC_SERVICE_HANDOVER": date(2025, 1, 27),
    }
    for idx, (acc, module, severity, title, owner, impact) in enumerate(templates, start=1):
        opened = base_dates[acc] + timedelta(days=rng.randint(0, 3))
        still_open = acc == "ACC_ERP_IF" or (severity == "P2" and rng.random() < 0.35)
        closed = None if still_open else opened + timedelta(days=rng.randint(3, 35))
        status = "open" if still_open else "closed"
        issues.append((f"AI_{idx:03d}", acc, module, severity, title, opened, closed, status, owner, impact))
    for idx in range(13, 37):
        acc = rng.choice(["ACC_PHASE1", "ACC_RTD_AQM_5K", "ACC_SPC_FDC_RMS", "ACC_ERP_IF", "ACC_EAP_EXP"])
        module = rng.choice(["MOD_EAP", "MOD_RTD", "MOD_AQM", "MOD_SPC", "MOD_FDC", "MOD_RMS", "MOD_ERP_IF", "MOD_REPORT"])
        severity = rng.choices(["P2", "P3", "P4"], weights=[2, 5, 3])[0]
        opened = base_dates.get(acc, date(2025, 1, 20)) + timedelta(days=rng.randint(1, 45))
        open_prob = 0.15 if severity != "P2" else 0.28
        closed = None if rng.random() < open_prob else opened + timedelta(days=rng.randint(2, 30))
        status = "open" if closed is None else "closed"
        issues.append((
            f"AI_{idx:03d}",
            acc,
            module,
            severity,
            rng.choice([
                "字段字典与客户Excel模板存在差异",
                "历史数据迁移后校验数量不一致",
                "用户权限审批流缺少替代审批人",
                "接口重试后日志未合并显示",
                "现场网络波动导致状态回报延迟",
            ]),
            opened,
            closed,
            status,
            rng.choice(["vendor", "customer", "joint"]),
            rng.choice(["轻微影响使用体验", "影响单模块验收关闭", "影响付款资料完整性", "需现场复测确认"]),
        ))
    return issues


def payment_rows() -> list[tuple[Any, ...]]:
    main = "CON_CGHT20230135"
    sup = "CON_CGHT20230135_BCXY_001"
    return [
        ("PAY_MAIN_001", main, "CIM一期", 1, "签订合同后30天内", d("0.3000"), d(3317800), d(995340), date(2023, 9, 9), "collected", None, "invoiced", "collected", None),
        ("PAY_MAIN_002", main, "CIM一期", 2, "MES上线(临时生产环境)验收后30天内", d("0.1500"), d(3317800), d(497670), date(2024, 6, 17), "collected", "ACC_MES_TEMP", "invoiced", "collected", "验收证据晚于系统里程碑3天。"),
        ("PAY_MAIN_003", main, "CIM一期", 3, "搬运自动化(正式生产环境)验收后30天内", d("0.2500"), d(3317800), d(829450), date(2024, 10, 28), "partially_collected", "ACC_MCS_PROD", "invoiced", "partial", "客户扣留129,450元等待搬运状态码问题关闭。"),
        ("PAY_MAIN_004", main, "CIM一期", 4, "所有系统上线（不含RTD/AQM）验收后30天内", d("0.2000"), d(3317800), d(663560), date(2025, 2, 19), "invoiced_uncollected", "ACC_PHASE1", "invoiced", "uncollected", "有条件验收，客户财务要求附整改关闭计划。"),
        ("PAY_MAIN_005", main, "CIM一期", 5, "CIM一期产品质保期结束后30天内", d("0.1000"), d(3317800), d(331780), date(2027, 2, 18), "not_due", None, "not_invoiced", "not_due", None),
        ("PAY_MAIN_006", main, "CIM二期", 6, "RTD/AQM调研结束后30天内", d("0.1000"), d(1378000), d(137800), date(2024, 12, 12), "collected", "ACC_RTD_STUDY", "invoiced", "collected", None),
        ("PAY_MAIN_007", main, "CIM二期", 7, "RTD/AQM上线（For 5K）验收后30天内", d("0.5000"), d(1378000), d(689000), date(2025, 4, 17), "acceptance_pending_review", "ACC_RTD_AQM_5K", "not_invoiced", "uncollected", "虽有条件通过，但客户要求RTD派工延迟观察满30天。"),
        ("PAY_MAIN_008", main, "CIM二期", 8, "RTD/AQM质保结束后30天内", d("0.4000"), d(1378000), d(551200), date(2027, 2, 18), "not_due", None, "not_invoiced", "not_due", None),
        ("PAY_SUP_001", sup, "补充范围", 1, "本补充协议签订后30日内", d("0.3000"), d(1161760), d(348528), date(2024, 7, 15), "collected", None, "invoiced", "collected", None),
        ("PAY_SUP_002", sup, "补充范围", 2, "SPC、FDC、RMS模块上线验收后30日内", d("0.3500"), d(1161760), d(406616), date(2025, 3, 12), "partially_collected", "ACC_SPC_FDC_RMS", "invoiced", "partial", "客户只回款300,000元，剩余款项等待FDC训练样本补充说明。"),
        ("PAY_SUP_003", sup, "补充范围", 3, "ERP数据接口联调测试通过后30日内", d("0.2000"), d(1161760), d(232352), None, "blocked", "ACC_ERP_IF", "not_invoiced", "uncollected", "ERP接口尚未通过联调，不具备开票条件。"),
        ("PAY_SUP_004", sup, "补充范围", 4, "全部新增模块稳定运行3个月后", d("0.1000"), d(1161760), d(116176), None, "monitoring", None, "not_invoiced", "not_due", "稳定运行起算日因RTD/AQM顺延存在争议。"),
        ("PAY_SUP_005", sup, "补充范围", 5, "新增模块质保期（12个月）结束后30日内", d("0.0500"), d(1161760), d(58088), date(2027, 2, 18), "not_due", None, "not_invoiced", "not_due", None),
    ]


def invoice_and_collection_rows() -> tuple[list[tuple[Any, ...]], list[tuple[Any, ...]]]:
    invoice_specs = [
        ("INV_001", "PAY_MAIN_001", "INV-CIM-202309-001", date(2023, 9, 12), d(995340), "closed", 3, d(995340), date(2023, 9, 28)),
        ("INV_002", "PAY_MAIN_002", "INV-CIM-202406-001", date(2024, 6, 20), d(497670), "closed", 3, d(497670), date(2024, 7, 8)),
        ("INV_003", "PAY_MAIN_003", "INV-CIM-202410-001", date(2024, 10, 31), d(829450), "open_partial", 3, d(700000), date(2024, 11, 29)),
        ("INV_004", "PAY_MAIN_004", "INV-CIM-202502-001", date(2025, 2, 25), d(663560), "open", 6, None, None),
        ("INV_005", "PAY_MAIN_006", "INV-CIM-202412-001", date(2024, 12, 13), d(137800), "closed", 1, d(137800), date(2024, 12, 27)),
        ("INV_006", "PAY_SUP_001", "INV-CIM-202407-001", date(2024, 7, 18), d(348528), "closed", 3, d(348528), date(2024, 8, 5)),
        ("INV_007", "PAY_SUP_002", "INV-CIM-202503-001", date(2025, 3, 14), d(406616), "open_partial", 2, d(300000), date(2025, 4, 18)),
    ]
    invoices: list[tuple[Any, ...]] = []
    collections: list[tuple[Any, ...]] = []
    for idx, payment_id, invoice_no, invoice_date, amount, status, days, received, received_date in invoice_specs:
        tax = (amount / d("1.06") * d("0.06")).quantize(d("0.01"))
        invoices.append((idx, payment_id, invoice_no, invoice_date, amount, tax, status, days))
        if received is not None:
            collections.append((f"COL_{idx[-3:]}", idx, received_date, received, "0233", "written_off" if received == amount else "partial_open"))
    return invoices, collections


def task_rows(rng: random.Random) -> list[tuple[Any, ...]]:
    project_id = "PRJ_SEEYA_CIM_2023"
    modules = [
        "MOD_CIM_BASE", "MOD_MES", "MOD_EAP", "MOD_WMS", "MOD_REPORT", "MOD_CP_WAT", "MOD_PRMS",
        "MOD_IWF_OCAP", "MOD_MCS_ADAPTER", "MOD_RTD", "MOD_AQM", "MOD_SPC", "MOD_FDC", "MOD_RMS", "MOD_ERP_IF",
    ]
    stages = [
        ("需求确认", 0, 20),
        ("方案设计", 18, 35),
        ("开发配置", 36, 85),
        ("SIT联调", 86, 120),
        ("UAT支持", 121, 150),
        ("生产上线", 151, 165),
        ("超稳支持", 166, 190),
    ]
    owners = ["苏澜", "王工", "李工", "赵工", "客户IT-周工", "客户生产-陈工"]
    rows: list[tuple[Any, ...]] = []
    base = date(2024, 5, 1)
    idx = 1
    for module in modules:
        module_shift = {
            "MOD_CIM_BASE": -180, "MOD_MES": -120, "MOD_EAP": -115, "MOD_WMS": -90,
            "MOD_MCS_ADAPTER": -70, "MOD_RTD": 35, "MOD_AQM": 38, "MOD_SPC": 75,
            "MOD_FDC": 80, "MOD_RMS": 80, "MOD_ERP_IF": 86,
        }.get(module, -60)
        for stage_name, start_offset, duration in stages:
            if module in {"MOD_REPORT", "MOD_CP_WAT", "MOD_PRMS", "MOD_IWF_OCAP"} and stage_name == "超稳支持":
                continue
            planned_start = base + timedelta(days=module_shift + start_offset)
            planned_finish = planned_start + timedelta(days=duration)
            delay = rng.choice([-3, -1, 0, 2, 5, 9, 14])
            if module in {"MOD_RTD", "MOD_AQM", "MOD_ERP_IF", "MOD_FDC"}:
                delay += rng.choice([5, 9, 15, 21])
            actual_start = planned_start + timedelta(days=max(rng.choice([-2, 0, 1, 3]), 0))
            actual_finish = planned_finish + timedelta(days=delay)
            status = "completed"
            blocker = None
            if module == "MOD_ERP_IF" and stage_name in {"UAT支持", "生产上线", "超稳支持"}:
                status = "blocked" if stage_name != "超稳支持" else "not_started"
                actual_finish = None
                blocker = "SAP主数据字段和财务成本中心映射未冻结。"
            elif module in {"MOD_RTD", "MOD_AQM"} and stage_name == "超稳支持":
                status = "in_progress"
                actual_finish = None
                blocker = "等待For 5K稳定运行窗口数据。"
            rows.append((
                f"TASK_{idx:04d}",
                project_id,
                module,
                f"{stage_name}-{module.replace('MOD_', '')}",
                stage_name,
                planned_start,
                planned_finish,
                actual_start,
                actual_finish,
                rng.choice(owners),
                status,
                None if actual_finish is None else (actual_finish - planned_finish).days,
                blocker,
                1 if module not in {"MOD_CIM_BASE", "MOD_DATAHUB", "MOD_MCS_ADAPTER"} else 0,
            ))
            idx += 1
    return rows


def endpoint_rows(rng: random.Random) -> list[tuple[Any, ...]]:
    project_id = "PRJ_SEEYA_CIM_2023"
    vendors = ["TEL", "AMAT", "SCREEN", "KLA", "Nikon", "DNS", "ASM", "LocalTool"]
    types = ["ETCH", "CVD", "PVD", "LITHO", "WET", "METROLOGY", "IMPLANT", "TEST"]
    rows = []
    for idx in range(1, 23):
        equipment_type = rng.choice(types)
        planned = date(2024, 10, 1) + timedelta(days=rng.randint(0, 120))
        unstable = idx in {7, 18, 21}
        pending = idx in {17, 22}
        actual = None if pending else planned + timedelta(days=rng.randint(-5, 28))
        status = "pending_customer_network" if pending else ("unstable" if unstable else "connected")
        heartbeat = None if pending else dt("2026-05-19", rng.randint(0, 23), rng.randint(0, 59))
        rows.append((
            f"ENDP_{idx:03d}",
            project_id,
            f"{equipment_type}-{idx:03d}",
            equipment_type,
            rng.choice(vendors),
            rng.choice(["OLED-L1", "OLED-L2", "WAT-L1", "Pilot-Lab"]),
            rng.choice(["SECS/GEM", "OPC-UA", "REST-Adapter"]),
            planned,
            actual,
            status,
            1 if idx <= 16 and equipment_type not in {"TEST"} else 0,
            heartbeat,
            "新增Type尚未稳定接入" if unstable or pending else None,
        ))
    return rows


def lot_rows(rng: random.Random, endpoints: list[tuple[Any, ...]]) -> list[tuple[Any, ...]]:
    project_id = "PRJ_SEEYA_CIM_2023"
    equipment_codes = [row[2] for row in endpoints if row[9] != "pending_customer_network"]
    products = ["OLED12-A", "OLED12-B", "OLED12-C", "WAT-TEST", "ENG-SPLIT"]
    operations = ["PHOTO", "ETCH", "CVD", "PVD", "METROLOGY", "WET", "TEST", "PACK"]
    statuses = ["running", "queue", "hold", "completed", "scrapped_partial"]
    rows = []
    for idx in range(1, 321):
        created = dt("2025-01-20", rng.randint(0, 23), rng.randint(0, 59)) + timedelta(days=rng.randint(0, 120), hours=rng.randint(0, 23))
        status = rng.choices(statuses, weights=[42, 18, 11, 26, 3])[0]
        completed = None
        if status in {"completed", "scrapped_partial"}:
            completed = created + timedelta(days=rng.randint(4, 22), hours=rng.randint(0, 20))
        hold_reason = None
        if status == "hold":
            hold_reason = rng.choice(["SPC alarm review", "recipe mismatch", "equipment down", "customer engineering hold"])
        rows.append((
            f"LOT_{idx:04d}",
            project_id,
            f"HF26{idx:05d}",
            rng.choice(products),
            rng.choice(["RTE-OLED-01", "RTE-OLED-02", "RTE-WAT-01"]),
            rng.choice(operations),
            rng.choice(equipment_codes),
            rng.randint(12, 25),
            status,
            hold_reason,
            created,
            completed,
        ))
    return rows


def dispatch_rows(rng: random.Random, lots: list[tuple[Any, ...]], endpoints: list[tuple[Any, ...]]) -> list[tuple[Any, ...]]:
    project_id = "PRJ_SEEYA_CIM_2023"
    equipment_codes = [row[2] for row in endpoints if row[10] == 1 and row[9] != "pending_customer_network"]
    rows = []
    for idx in range(1, 721):
        lot = rng.choice(lots)
        target = rng.choice(equipment_codes)
        result = rng.choices(["auto_dispatched", "manual_override", "fallback_rule", "no_available_tool", "failed"], weights=[76, 10, 8, 4, 2])[0]
        assigned = target if result in {"auto_dispatched", "fallback_rule"} else rng.choice(equipment_codes)
        queue_seconds = max(3, int(rng.lognormvariate(3.1, 0.7)))
        if result in {"manual_override", "fallback_rule", "no_available_tool"}:
            queue_seconds += rng.randint(20, 180)
        dispatch_time = dt("2025-03-18", rng.randint(0, 23), rng.randint(0, 59)) + timedelta(days=rng.randint(0, 63), minutes=rng.randint(0, 1440))
        rows.append((
            f"RTD_JOB_{idx:05d}",
            project_id,
            lot[0],
            dispatch_time,
            target,
            assigned,
            queue_seconds,
            rng.choice(["RTD-F5K-v1.8", "RTD-F5K-v1.9", "RTD-10K-beta"]),
            result,
            1 if result == "manual_override" else 0,
            rng.choice(["customer priority hot lot", "equipment PM window", "recipe not qualified", "carrier location mismatch"]) if result != "auto_dispatched" else None,
        ))
    return rows


def eap_event_rows(rng: random.Random, endpoints: list[tuple[Any, ...]]) -> list[tuple[Any, ...]]:
    project_id = "PRJ_SEEYA_CIM_2023"
    active_endpoints = [row for row in endpoints if row[9] != "pending_customer_network"]
    rows = []
    for idx in range(1, 901):
        endpoint = rng.choice(active_endpoints)
        event_type = rng.choices(["state_change", "recipe_download", "recipe_compare", "alarm_report", "parameter_upload"], weights=[35, 16, 14, 15, 20])[0]
        fail_prob = 0.03 if endpoint[9] == "connected" else 0.18
        result = "failed" if rng.random() < fail_prob else "success"
        event_time = dt("2025-01-20", rng.randint(0, 23), rng.randint(0, 59)) + timedelta(days=rng.randint(0, 120), seconds=rng.randint(0, 86400))
        rows.append((
            f"EAP_EVT_{idx:05d}",
            project_id,
            endpoint[0],
            event_time,
            event_type,
            f"TX{event_time:%Y%m%d}{idx:05d}",
            f"RCP-{rng.randint(1, 48):03d}" if event_type in {"recipe_download", "recipe_compare"} else None,
            result,
            rng.randint(80, 1200) + (rng.randint(1000, 5000) if result == "failed" else 0),
            rng.choice(["ALM-301", "ALM-512", "COMM-TIMEOUT", "RCP-DIFF"]) if result == "failed" or event_type == "alarm_report" else None,
        ))
    return rows


def interface_rows(rng: random.Random) -> list[tuple[Any, ...]]:
    project_id = "PRJ_SEEYA_CIM_2023"
    interfaces = [
        ("SAP_ERP_MATERIAL", "inbound", "material_master"),
        ("SAP_ERP_COST_CENTER", "inbound", "cost_center"),
        ("SAP_ERP_WORK_ORDER", "outbound", "production_order"),
        ("WMS_LOCATION_SYNC", "bidirectional", "inventory_location"),
        ("REPORT_DAILY_KPI", "outbound", "kpi_snapshot"),
        ("TICKET_SYSTEM_SYNC", "outbound", "service_ticket"),
    ]
    rows = []
    for idx in range(1, 181):
        name, direction, obj = rng.choice(interfaces)
        started = dt("2025-01-10", rng.randint(0, 23), rng.randint(0, 59)) + timedelta(days=rng.randint(0, 130), minutes=rng.randint(0, 600))
        row_count = rng.randint(10, 2500)
        fail_bias = 0.16 if name.startswith("SAP_ERP") else 0.06
        failed = rng.randint(1, max(2, row_count // 12)) if rng.random() < fail_bias else 0
        success = row_count - failed
        status = "failed" if failed > row_count * 0.25 else ("partial_success" if failed else "success")
        rows.append((
            f"IF_RUN_{idx:05d}",
            project_id,
            name,
            direction,
            obj,
            f"BATCH-{started:%Y%m%d}-{idx:04d}",
            started,
            started + timedelta(seconds=rng.randint(15, 900)),
            row_count,
            success,
            failed,
            status,
            rng.choice(["字段长度超出接口定义", "客户主数据缺少成本中心", "重复批次号", "网络连接重试超时"]) if failed else None,
        ))
    return rows


def service_ticket_rows(rng: random.Random) -> list[tuple[Any, ...]]:
    project_id = "PRJ_SEEYA_CIM_2023"
    modules = ["MOD_MES", "MOD_EAP", "MOD_RTD", "MOD_AQM", "MOD_WMS", "MOD_REPORT", "MOD_SPC", "MOD_FDC", "MOD_RMS", "MOD_ERP_IF"]
    thresholds = {
        "P1": (15, 4),
        "P2": (30, 8),
        "P3": (120, 48),
        "P4": (240, 120),
    }
    titles = {
        "MOD_MES": ["MES批次状态卡住", "用户权限无法保存", "工单过账失败"],
        "MOD_EAP": ["EAP断线超过阈值", "Recipe下载失败", "设备状态回报延迟"],
        "MOD_RTD": ["RTD派工延迟超过30秒", "Hot lot优先级未生效", "设备队列选择不合理"],
        "MOD_AQM": ["AQM误报率偏高", "质量策略未自动放行", "异常批次复核超时"],
        "MOD_ERP_IF": ["ERP接口字段校验失败", "成本中心映射缺失", "接口批次重复"],
    }
    rows = []
    for idx in range(1, 91):
        module = rng.choice(modules)
        severity = rng.choices(["P1", "P2", "P3", "P4"], weights=[5, 18, 45, 32])[0]
        response_limit, resolve_limit = thresholds[severity]
        opened = dt("2025-01-20", rng.randint(0, 23), rng.randint(0, 59)) + timedelta(days=rng.randint(0, 120), minutes=rng.randint(0, 1440))
        response_minutes = max(3, int(rng.lognormvariate(2.5, 0.65)))
        if severity in {"P1", "P2"} and rng.random() < 0.18:
            response_minutes += rng.randint(response_limit, response_limit * 3)
        resolve_hours = Decimal(str(round(rng.lognormvariate(1.5, 0.75), 2)))
        if severity in {"P1", "P2"} and rng.random() < 0.22:
            resolve_hours += Decimal(str(rng.randint(resolve_limit, resolve_limit * 3)))
        resolved = opened + timedelta(hours=float(resolve_hours))
        if rng.random() < 0.12:
            resolved = None
            status = "open"
        else:
            status = "resolved"
        response_met = 1 if response_minutes <= response_limit else 0
        resolve_met = 1 if resolved is not None and resolve_hours <= d(resolve_limit) else 0
        rows.append((
            f"ST_{idx:05d}",
            project_id,
            module,
            severity,
            rng.choice(titles.get(module, ["系统使用咨询", "配置项调整", "报表显示异常"])),
            opened,
            opened + timedelta(minutes=response_minutes),
            resolved,
            rng.choice(["hotline", "ticket", "wechat_group", "email"]),
            status,
            response_minutes,
            resolve_hours,
            response_met,
            resolve_met,
            "year1_full_warranty" if opened.date() < date(2026, 1, 20) else "year2_extended_warranty",
            1 if rng.random() < 0.14 else 0,
        ))
    return rows


def sla_metric_rows(tickets: list[tuple[Any, ...]]) -> list[tuple[Any, ...]]:
    project_id = "PRJ_SEEYA_CIM_2023"
    modules = ["MOD_MES", "MOD_EAP", "MOD_RTD", "MOD_AQM", "MOD_WMS", "MOD_SPC", "MOD_FDC", "MOD_ERP_IF"]
    months = [date(2025, m, 1) for m in range(1, 6)]
    rows = []
    idx = 1
    for month in months:
        next_month = date(month.year + (month.month == 12), 1 if month.month == 12 else month.month + 1, 1)
        for module in modules:
            scoped = [t for t in tickets if t[2] == module and month <= t[5].date() < next_month]
            p1p2 = [t for t in scoped if t[3] in {"P1", "P2"}]
            response_att = d("1.0000") if not p1p2 else d(sum(t[12] for t in p1p2)) / d(len(p1p2))
            resolve_att = d("1.0000") if not p1p2 else d(sum(t[13] for t in p1p2)) / d(len(p1p2))
            penalty = d(2000 * sum(1 for t in p1p2 if not t[12] or not t[13]))
            extension = 7 if sum(1 for t in p1p2 if not t[12] or not t[13]) > 1 else 0
            rows.append((f"SLA_{idx:04d}", project_id, module, month, len(p1p2), response_att.quantize(d("0.0001")), resolve_att.quantize(d("0.0001")), penalty, extension))
            idx += 1
    return rows


def change_request_rows() -> list[tuple[Any, ...]]:
    p = "PRJ_SEEYA_CIM_2023"
    sup = "CON_CGHT20230135_BCXY_001"
    main = "CON_CGHT20230135"
    return [
        ("CR_001", p, sup, "MOD_SPC", "新增SPC统计过程控制", "customer_expansion", date(2024, 4, 8), date(2024, 6, 15), "contracted", "add_scope", d(296800), 1, "CGHT20230135-BCXY-001"),
        ("CR_002", p, sup, "MOD_FDC", "新增FDC故障检测分类", "customer_expansion", date(2024, 4, 8), date(2024, 6, 15), "contracted", "add_scope", d(265000), 1, "CGHT20230135-BCXY-001"),
        ("CR_003", p, sup, "MOD_RMS", "新增RMS配方管理", "customer_expansion", date(2024, 4, 12), date(2024, 6, 15), "contracted", "add_scope", d(190800), 1, "CGHT20230135-BCXY-001"),
        ("CR_004", p, sup, "MOD_ERP_IF", "SAP ERP双向接口", "data_integration", date(2024, 5, 6), date(2024, 6, 15), "contracted_but_blocked", "add_scope", d(233200), 1, "CGHT20230135-BCXY-001"),
        ("CR_005", p, sup, "MOD_EAP", "EAP Type从11扩至18", "capacity_10k", date(2024, 5, 16), date(2024, 6, 15), "contracted_partial_live", "capacity_expand", d(133560), 1, "CGHT20230135-BCXY-001"),
        ("CR_006", p, main, "MOD_IAM", "统一SSO和角色权限同步", "security_audit", date(2025, 1, 22), None, "pending_quote", "new_request", d(68000), 0, None),
        ("CR_007", p, main, "MOD_REPORT", "客户经营周报模板调整", "user_feedback", date(2025, 2, 14), date(2025, 2, 25), "included_in_warranty", "minor_customization", d(12000), 0, None),
        ("CR_008", p, main, "MOD_RTD", "10K派工规则预研", "capacity_10k", date(2025, 3, 30), None, "analysis_only", "new_request", d(120000), 0, None),
        ("CR_009", p, main, "MOD_DATAHUB", "数据中台缓冲表加密存储", "compliance", date(2024, 11, 18), date(2025, 1, 5), "delivered_internal", "technical_compliance", d(0), 0, None),
        ("CR_010", p, main, "MOD_AQM", "AQM策略误报率调优", "acceptance_issue", date(2025, 3, 18), None, "in_progress", "defect_fix", d(0), 0, None),
        ("CR_011", p, main, "MOD_EAP", "LocalTool设备商SECS变量映射补充", "site_issue", date(2025, 4, 2), None, "in_progress", "adapter_fix", d(0), 0, None),
        ("CR_012", p, main, "MOD_ERP_IF", "财务成本中心映射规则二次确认", "customer_master_data", date(2025, 4, 16), None, "waiting_customer", "data_mapping", d(0), 0, None),
    ]


def internal_cost_rows(rng: random.Random) -> list[tuple[Any, ...]]:
    p = "PRJ_SEEYA_CIM_2023"
    specs = [
        ("MOD_REPORT", "third_party_license", "北京辰星报表平台有限公司", 48000, "Report平台运行license"),
        ("MOD_CP_WAT", "third_party_license", "上海芯测数据科技有限公司", 36000, "CP/WAT解析组件license"),
        ("MOD_ERP_IF", "middleware_subscription", "南京启桥软件有限公司", 28000, "接口中间件订阅"),
        ("MOD_FDC", "outsourced_algorithm", "苏州智制算法咨询有限公司", 62000, "FDC模型训练辅导"),
        ("MOD_RTD", "onsite_consulting", "上海排程优化顾问工作室", 42000, "RTD规则参数调优"),
        ("MOD_EAP", "outsourced_adapter", "无锡自动化接口服务部", 76000, "设备端协议适配"),
        ("MOD_CIM_BASE", "cloud_test_resource", "华北云测试资源", 18500, "测试环境云资源，不含硬件设备采购"),
        (None, "travel", "项目差旅报销", 95000, "现场实施差旅"),
    ]
    rows = []
    idx = 1
    for module, cost_type, vendor, base_amount, remark in specs:
        for month in range(1, rng.randint(3, 7)):
            amount = d(base_amount) * d(str(round(rng.uniform(0.45, 1.25), 2)))
            rows.append((
                f"COST_{idx:04d}",
                p,
                module,
                cost_type,
                vendor,
                date(2024 + (month > 10), ((month + 7) % 12) + 1, 1),
                amount.quantize(d("0.01")),
                1,
                d("0.0600"),
                "CGHT20230135" if cost_type != "travel" else None,
                remark,
            ))
            idx += 1
    return rows


def revenue_rows() -> list[tuple[Any, ...]]:
    p = "PRJ_SEEYA_CIM_2023"
    rows = []
    idx = 1
    plan = [
        ("2023-09-01", "CON_CGHT20230135", "contract_signing", 580000, 4115800, "主合同启动和蓝图交付"),
        ("2023-12-01", "CON_CGHT20230135", "blueprint_progress", 320000, 3795800, "需求蓝图和CIM底座完成"),
        ("2024-03-01", "CON_CGHT20230135", "development_progress", 450000, 3345800, "MES/EAP开发配置进展"),
        ("2024-05-01", "CON_CGHT20230135", "mes_temp_acceptance", 620000, 2725800, "MES临时环境验收"),
        ("2024-07-01", "CON_CGHT20230135_BCXY_001", "supplement_signed", 250000, 3637560, "补充协议签署，新增范围开始"),
        ("2024-09-01", "CON_CGHT20230135", "mcs_acceptance", 730000, 2907560, "搬运自动化有条件验收"),
        ("2024-12-01", "CON_CGHT20230135", "phase1_go_live_precheck", 680000, 2227560, "一期上线前检查"),
        ("2025-01-01", "CON_CGHT20230135", "conditional_acceptance", 720000, 1507560, "一期有条件通过"),
        ("2025-02-01", "CON_CGHT20230135_BCXY_001", "spc_fdc_rms_acceptance", 420000, 1087560, "新增质量模块有条件通过"),
        ("2025-03-01", "CON_CGHT20230135", "rtd_aqm_conditional", 380000, 707560, "RTD/AQM For 5K有条件通过"),
        ("2025-04-01", "CON_CGHT20230135_BCXY_001", "erp_interface_blocked", 120000, 587560, "ERP接口未通过，仅确认部分开发进度"),
        ("2025-05-01", "CON_CGHT20230135_SHXY_001", "warranty_service", 28000, 559560, "质保服务投入，不等同于维保收费"),
    ]
    for month, contract_id, basis, recognized, deferred, evidence in plan:
        rows.append((f"REV_{idx:04d}", p, contract_id, date.fromisoformat(month), basis, d(recognized), d(deferred), evidence, "medium" if "conditional" in basis or "blocked" in basis else "high"))
        idx += 1
    return rows


def scenario_note_rows() -> list[tuple[Any, ...]]:
    return [
        ("NOTE_001", "boundary", "本数据库为cim_delivery_mock，独立于现有business_mock采购供应链库。"),
        ("NOTE_002", "domain", "数据主轴是CIM软件项目交付、合同履约、财务应收、客户现场运行和售后SLA，不是硬件设备采购。"),
        ("NOTE_003", "realism", "合同明细与业务数据不是一一对应：MES项目管理被拆成多个实施任务，EAP授权按Type，现场按设备端点记录。"),
        ("NOTE_004", "mismatch", "补充协议写EAP扩至18个Type，但当前只有16个Type稳定接入，付款和验收存在条件项。"),
        ("NOTE_005", "finance", "部分付款节点已开票未回款或部分回款，ERP接口因联调失败未触发开票。"),
        ("NOTE_006", "service", "售后SLA存在P1/P2超时样例，可能触发质保延长或扣减年度服务费。"),
        ("NOTE_007", "cost", "internal_costs包含第三方license、外包开发、云测试资源、差旅等项目成本，不模拟生产硬件设备采购。"),
    ]


def create_database(args: argparse.Namespace) -> None:
    db = args.database
    with connect(args) as conn:
        with conn.cursor() as cursor:
            cursor.execute("SELECT SCHEMA_NAME FROM information_schema.SCHEMATA WHERE SCHEMA_NAME=%s", (db,))
            exists = cursor.fetchone() is not None
            if exists and not args.reset:
                raise RuntimeError(f"Database {db!r} already exists. Re-run with --reset to recreate it.")
            if exists:
                protected = {"business_mock", "mysql", "sys", "information_schema", "performance_schema"}
                if db.lower() in protected or not db.startswith("cim_"):
                    raise RuntimeError(f"Refusing to drop protected or unexpected database: {db}")
                cursor.execute(f"DROP DATABASE {ident(db)}")
            cursor.execute(f"CREATE DATABASE {ident(db)} DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci")
    with connect(args, db) as conn:
        with conn.cursor() as cursor:
            for ddl in DDL:
                cursor.execute(ddl)


def insert_static(cursor) -> None:
    rows = static_rows()
    execute_many(cursor, "INSERT INTO customers VALUES (%s,%s,%s,%s,%s,%s,%s,%s, CURRENT_TIMESTAMP)", rows["customers"])
    execute_many(cursor, "INSERT INTO projects VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s)", rows["projects"])
    execute_many(cursor, "INSERT INTO contracts VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s)", rows["contracts"])
    execute_many(cursor, "INSERT INTO product_modules VALUES (%s,%s,%s,%s,%s,%s,%s,%s)", rows["product_modules"])
    execute_many(cursor, "INSERT INTO contract_lines VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s)", contract_line_rows())
    execute_many(cursor, "INSERT INTO license_entitlements VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s)", entitlement_rows())
    execute_many(cursor, "INSERT INTO delivery_milestones VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s)", milestone_rows())
    execute_many(cursor, "INSERT INTO acceptance_records VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s)", acceptance_rows())
    execute_many(cursor, "INSERT INTO payment_milestones VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s)", payment_rows())
    invoices, collections = invoice_and_collection_rows()
    execute_many(cursor, "INSERT INTO invoices VALUES (%s,%s,%s,%s,%s,%s,%s,%s)", invoices)
    execute_many(cursor, "INSERT INTO collections VALUES (%s,%s,%s,%s,%s,%s)", collections)
    execute_many(cursor, "INSERT INTO change_requests VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s)", change_request_rows())
    execute_many(cursor, "INSERT INTO revenue_recognition VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s)", revenue_rows())
    execute_many(cursor, "INSERT INTO scenario_notes VALUES (%s,%s,%s)", scenario_note_rows())


def insert_generated(cursor, rng: random.Random) -> None:
    tasks = task_rows(rng)
    execute_many(cursor, "INSERT INTO implementation_tasks VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s)", tasks)

    issues = acceptance_issue_rows(rng)
    execute_many(cursor, "INSERT INTO acceptance_issues VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s)", issues)

    endpoints = endpoint_rows(rng)
    execute_many(cursor, "INSERT INTO equipment_endpoints VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s)", endpoints)

    lots = lot_rows(rng, endpoints)
    execute_many(cursor, "INSERT INTO mes_lots VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s)", lots)

    dispatch_jobs = dispatch_rows(rng, lots, endpoints)
    execute_many(cursor, "INSERT INTO rtd_dispatch_jobs VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s)", dispatch_jobs)

    eap_events = eap_event_rows(rng, endpoints)
    execute_many(cursor, "INSERT INTO eap_event_logs VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s)", eap_events)

    interfaces = interface_rows(rng)
    execute_many(cursor, "INSERT INTO interface_runs VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s)", interfaces)

    costs = internal_cost_rows(rng)
    execute_many(cursor, "INSERT INTO internal_costs VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s)", costs)

    tickets = service_ticket_rows(rng)
    execute_many(cursor, "INSERT INTO service_tickets VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s)", tickets)

    sla_metrics = sla_metric_rows(tickets)
    execute_many(cursor, "INSERT INTO sla_monthly_metrics VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s)", sla_metrics)


def summarize(args: argparse.Namespace) -> None:
    tables = [
        "customers", "projects", "contracts", "product_modules", "contract_lines", "license_entitlements",
        "implementation_tasks", "delivery_milestones", "acceptance_records", "acceptance_issues",
        "payment_milestones", "invoices", "collections", "equipment_endpoints", "mes_lots",
        "rtd_dispatch_jobs", "eap_event_logs", "interface_runs", "change_requests", "internal_costs",
        "service_tickets", "sla_monthly_metrics", "revenue_recognition", "scenario_notes",
    ]
    with connect(args, args.database) as conn:
        with conn.cursor() as cursor:
            print(f"Initialized MySQL database: {args.database}")
            for table in tables:
                cursor.execute(f"SELECT COUNT(*) AS c FROM {ident(table)}")
                print(f"{table}: {cursor.fetchone()['c']}")
            cursor.execute(
                """
                SELECT SUM(planned_amount) AS planned,
                       SUM(CASE WHEN collection_status='collected' THEN planned_amount ELSE 0 END) AS fully_collected_basis,
                       SUM(CASE WHEN collection_status IN ('uncollected','partial') THEN planned_amount ELSE 0 END) AS open_or_partial_basis
                FROM payment_milestones
                """
            )
            print("payment_snapshot:", cursor.fetchone())


def main() -> None:
    args = parse_args()
    rng = random.Random(SEED)
    create_database(args)
    with connect(args, args.database) as conn:
        with conn.cursor() as cursor:
            insert_static(cursor)
            insert_generated(cursor, rng)
    summarize(args)


if __name__ == "__main__":
    main()
