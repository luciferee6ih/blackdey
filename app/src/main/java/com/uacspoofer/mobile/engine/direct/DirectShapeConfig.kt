package com.uacspoofer.mobile.engine.direct

import com.uacspoofer.mobile.engine.direct.shape.ShapeRecipe

internal object DirectShapeConfig {
    fun toFragmentStageJson(recipe: ShapeRecipe): String? {
        if (!recipe.mapsCleanlyToXray) return null
        val packets = q(recipe.xrayFragPackets!!)
        val lengths = recipe.xrayFragLengths!!.split(',').joinToString(",") { "\"${q(it.trim())}\"" }
        val delays = recipe.xrayFragDelays!!.split(',').joinToString(",") { "\"${q(it.trim())}\"" }
        return """{"type":"fragment","settings":{"packets":"$packets","lengths":[$lengths],"delays":[$delays],"maxSplit":"${recipe.xrayMaxSplit}"}}"""
    }

    fun toFinalmaskJson(recipe: ShapeRecipe): String? {
        val stage = toFragmentStageJson(recipe) ?: return null
        return """{"tcp":[$stage]}"""
    }

    fun buildTcpOutboundJson(
        tag: String,
        recipe: ShapeRecipe,
        sockoptJson: String,
        relayDialerTag: String?,
    ): String {
        val stage = toFragmentStageJson(recipe)
        if (stage != null) {
            return """{"tag":"$tag","protocol":"freedom","settings":{},"streamSettings":{"finalmask":{"tcp":[$stage]},$sockoptJson}}"""
        }
        if (relayDialerTag != null) {
            val injected = injectDialerProxy(sockoptJson, relayDialerTag)
            return """{"tag":"$tag","protocol":"freedom","settings":{},"streamSettings":{$injected}}"""
        }
        return """{"tag":"$tag","protocol":"freedom","settings":{},"streamSettings":{$sockoptJson}}"""
    }

    private fun injectDialerProxy(sockoptJson: String, dialerTag: String): String {
        val idx = sockoptJson.lastIndexOf('}')
        if (idx <= 0) return sockoptJson
        return sockoptJson.substring(0, idx) + ""","dialerProxy":"$dialerTag"}"""
    }

    private fun q(v: String) = v.replace("\\", "\\\\").replace("\"", "\\\"")
}
