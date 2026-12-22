package com.bbacore.inventory.export

import com.bbacore.platform.api.export.ExportPart
import org.springframework.stereotype.Component

/** The tables of `inventory` in the company's data export (ADR-0026, UC-ORG-005). */
@Component
internal class InventoryExportPart : ExportPart {
    override val module = "inventory"

    override val tables =
        setOf(
            "item_class",
            "item_class_branch_account",
            "item_code_counter",
            "margin_light_rule",
            "margin_light_rule_change",
            "price_batch",
            "price_setting",
            "price_setting_change",
            "product",
            "product_branch_price",
            "product_price_change",
            "product_price_tier",
            "stock_adjustment",
            "stock_adjustment_line",
            "stock_balance",
            "stock_movement",
            "stock_opening",
            "stock_opening_line",
            "stock_transfer",
            "stock_transfer_line",
        )
}
