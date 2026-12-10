package com.uacspoofer.mobile.ui.tour

import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.InspectorInfo

/**
 * Where each part of the app the guided tour points at sits on screen.
 *
 * A screen marks a part with [tourTarget]; the mark only keeps a reference to the part's
 * layout, so it costs nothing while no tour is running (no state writes, no recomposition).
 * The tour reads the bounds when it needs them. A scrolling list marks itself with
 * [tourScrollHost] so the tour can scroll a part into view, including list items that are
 * not composed yet.
 */
object TourTargets {
    private class Entry(val owner: Any, val coords: LayoutCoordinates)

    private val targets = HashMap<String, Entry>()
    private val hosts = HashMap<String, Pair<Any, ScrollableState>>()

    @Synchronized
    internal fun put(id: String, owner: Any, coords: LayoutCoordinates) {
        targets[id] = Entry(owner, coords)
    }

    @Synchronized
    internal fun remove(id: String, owner: Any) {
        if (targets[id]?.owner === owner) targets.remove(id)
    }

    /** Bounds of [id] in root coordinates, or null when that part is not on screen. */
    @Synchronized
    fun bounds(id: String): Rect? {
        val c = targets[id]?.coords ?: return null
        if (!c.isAttached) return null
        val r = runCatching { c.boundsInRoot() }.getOrNull() ?: return null
        return r.takeIf { it.width > 1f && it.height > 1f }
    }

    /** First of [ids] that is on screen. */
    fun firstBounds(ids: List<String>): Pair<String, Rect>? {
        for (id in ids) bounds(id)?.let { return id to it }
        return null
    }

    @Synchronized
    internal fun putHost(key: String, owner: Any, state: ScrollableState) {
        hosts[key] = owner to state
    }

    @Synchronized
    internal fun removeHost(key: String, owner: Any) {
        if (hosts[key]?.first === owner) hosts.remove(key)
    }

    @Synchronized
    fun host(key: String): ScrollableState? = hosts[key]?.second
}

/** Marks this element as the tour's target [id] (see [TourSteps]). */
fun Modifier.tourTarget(id: String): Modifier = this then TourTargetElement(id)

/** Marks the list driven by [state] as the scroll host named [key] for tour steps on that screen. */
fun Modifier.tourScrollHost(key: String, state: ScrollableState): Modifier = this then TourHostElement(key, state)

private data class TourTargetElement(val id: String) : ModifierNodeElement<TourTargetNode>() {
    override fun create() = TourTargetNode(id)
    override fun update(node: TourTargetNode) {
        if (node.id != id) {
            TourTargets.remove(node.id, node)
            node.id = id
        }
    }
    override fun InspectorInfo.inspectableProperties() {
        name = "tourTarget"
        properties["id"] = id
    }
}

private class TourTargetNode(var id: String) : Modifier.Node(), GlobalPositionAwareModifierNode {
    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        TourTargets.put(id, this, coordinates)
    }
    override fun onDetach() {
        TourTargets.remove(id, this)
    }
}

private data class TourHostElement(val key: String, val state: ScrollableState) : ModifierNodeElement<TourHostNode>() {
    override fun create() = TourHostNode(key, state)
    override fun update(node: TourHostNode) {
        TourTargets.removeHost(node.key, node)
        node.key = key
        node.state = state
        if (node.isAttached) TourTargets.putHost(key, node, state)
    }
    override fun InspectorInfo.inspectableProperties() {
        name = "tourScrollHost"
        properties["key"] = key
    }
}

private class TourHostNode(var key: String, var state: ScrollableState) : Modifier.Node() {
    override fun onAttach() {
        TourTargets.putHost(key, this, state)
    }
    override fun onDetach() {
        TourTargets.removeHost(key, this)
    }
}
