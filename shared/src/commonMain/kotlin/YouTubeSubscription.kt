package com.cinexdr

import kotlinx.serialization.json.*

private val channelPattern = Regex("UC[a-zA-Z0-9_-]{22}")
internal fun String.validChannelId() = channelPattern.matches(this)
private fun JsonElement?.field(key: String) = (this as? JsonObject)?.get(key)
private fun JsonElement?.value(key: String) = (field(key) as? JsonPrimitive)?.contentOrNull
private fun JsonElement?.flag(key: String) = (field(key) as? JsonPrimitive)?.booleanOrNull
private fun JsonElement?.findField(key: String): JsonElement? = when (this) {
    is JsonObject -> get(key) ?: values.firstNotNullOfOrNull { it.findField(key) }
    is JsonArray -> firstNotNullOfOrNull { it.findField(key) }
    else -> null
}

/** Search only the uploader's metadata. Related videos and comments can name other channels. */
internal fun uploaderId(owner: JsonElement?): String? =
    owner.findField("browseEndpoint").value("browseId")?.takeIf { it.validChannelId() }

class YouTubeChannel(val id: String, val subscribed: Boolean?, val params: String?)

internal fun watchChannel(secondary: JsonElement?): YouTubeChannel? {
    val owner = secondary.field("owner")
    val button = secondary.field("subscribeButton")
    val model = button.findField("subscribeButtonRenderer") ?: button.findField("subscribeButtonViewModel")
    val endpoint = button.findField("subscribeEndpoint")
    val target = (endpoint.field("channelIds") as? JsonArray)?.singleOrNull()?.let { (it as? JsonPrimitive)?.contentOrNull }
    val id = uploaderId(owner) ?: model.value("channelId") ?: target ?: return null
    if (!id.validChannelId() || (target != null && target != id) || model.value("channelId")?.let { it != id } == true) return null
    return YouTubeChannel(id, model.flag("subscribed") ?: model.flag("isSubscribed"), endpoint.value("params"))
}

internal fun subscriptionConfirmed(root: JsonElement?, id: String): Boolean {
    if (root == null || root.field("error") != null ||
        root.field("responseContext").field("mainAppWebResponseContext").flag("loggedOut") == true) return false
    val action = root.findField("updateSubscribeButtonAction") ?: root.findField("subscriptionStateEntity")
    return action.value("channelId") == id && (action.flag("subscribed") ?: action.flag("isSubscribed")) == true
}
