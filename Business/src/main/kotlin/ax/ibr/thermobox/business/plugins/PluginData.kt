package ax.ibr.thermobox.business.plugins

import ax.ibr.thermobox.business.implementations.BusinessFactory
import ax.ibr.thermobox.common.access.AccessScope
import ax.ibr.thermobox.common.entities.kind
import java.time.Instant
import java.time.ZoneId

/**
 * The ThermoBox data a plugin may read, never write: the hierarchy (rooms.read) and the
 * temperatures (climate.read). Answering a user (a route), only what that user may see.
 */
interface PluginData {
    fun rooms(scope: AccessScope?): List<Map<String, Any?>>
    fun current(id: Long, scope: AccessScope?): Map<String, Any?>?
    fun history(id: Long, from: Instant, to: Instant, scope: AccessScope?): List<Map<String, Any?>>?
}

/** Through the business services. */
class BusinessPluginData : PluginData {

    private fun visible(id: Long, scope: AccessScope?) = scope == null || scope.canSee(id)

    override fun rooms(scope: AccessScope?): List<Map<String, Any?>> {
        val tree = BusinessFactory.getHierarchyCache().tree()
        return tree.elements.values.filter { visible(it.id!!, scope) }.sortedBy { it.id }.map { r ->
            mapOf(
                "id" to r.id,
                "name" to r.name,
                "kind" to r.kind.name.lowercase(),
                "parent" to tree.parents[r.id!!]?.takeIf { visible(it, scope) },
                "children" to (tree.children[r.id!!] ?: emptyList()).filter { visible(it, scope) },
            )
        }
    }

    override fun current(id: Long, scope: AccessScope?): Map<String, Any?>? {
        if (!visible(id, scope)) return null
        val room = BusinessFactory.getHierarchyCache().tree().elements[id] ?: return null
        val climate = BusinessFactory.getClimateService()
        val setpoint = climate.getEffectiveSetpoint(room)
        return mapOf(
            "id" to id,
            "average" to climate.getAverage(room),
            "setpoint" to setpoint?.setpoint?.value,
            "setpointFrom" to setpoint?.source?.id,
        )
    }

    override fun history(id: Long, from: Instant, to: Instant, scope: AccessScope?): List<Map<String, Any?>>? {
        if (!visible(id, scope)) return null
        val room = BusinessFactory.getHierarchyCache().tree().elements[id] ?: return null
        return BusinessFactory.getClimateService().getAverageHistory(room, from, to).mapNotNull { t ->
            val date = t.date ?: return@mapNotNull null
            mapOf("date" to date.atZone(ZoneId.systemDefault()).toInstant().toString(), "value" to t.value)
        }
    }
}
