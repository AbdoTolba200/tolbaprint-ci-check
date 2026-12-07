package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.AppSettings

/**
 * 18.1: whether the optional cost estimate is on for this user.
 *
 * The row asks for a switch, and the switch has three states, not two: the user turned it on, the user turned
 * it off, or the user has never touched it. A two-state default would take the estimate away from everyone who
 * had already configured a price before the switch existed, which is a change nobody asked for. So:
 *
 *  - an explicit false is off, whatever prices exist;
 *  - an explicit true is on;
 *  - no choice at all follows the rule the app had before the switch: an estimate only when the user has
 *    configured at least one price. Someone who never asked for a price never gets a cost line.
 */
object CostEstimationSwitch {

    fun hasAnyPrice(settings: AppSettings): Boolean =
        settings.paperCostPerSheet > 0.0 ||
            settings.pageCost > 0.0 ||
            settings.colorSurchargePerPage > 0.0 ||
            settings.tonerCostPerPercent > 0.0 ||
            settings.paperCostByType.isNotEmpty()

    fun isOn(settings: AppSettings): Boolean =
        settings.costEstimationEnabled ?: hasAnyPrice(settings)
}
