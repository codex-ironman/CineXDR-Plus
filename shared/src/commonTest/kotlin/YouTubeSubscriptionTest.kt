package com.cinexdr

import kotlin.test.*
import kotlinx.serialization.json.Json

class YouTubeSubscriptionTest {
    private val id = "UC" + "A".repeat(22)
    private val other = "UC" + "B".repeat(22)

    @Test fun identifiesOnlyTheUploader() {
        val data = Json.parseToJsonElement("""{"owner":{"videoOwnerRenderer":{"navigationEndpoint":{"browseEndpoint":{"browseId":"$id"}}}},"subscribeButton":{"subscribeButtonRenderer":{"channelId":"$id","subscribed":false,"serviceEndpoints":[{"subscribeEndpoint":{"channelIds":["$id"],"params":"abc"}}]}}}""")
        val channel = watchChannel(data)
        assertEquals(id, channel?.id)
        assertEquals(false, channel?.subscribed)
        assertEquals("abc", channel?.params)
        assertNull(watchChannel(Json.parseToJsonElement(data.toString().replace("[\"$id\"]", "[\"$other\"]"))))
        assertNull(watchChannel(Json.parseToJsonElement("""{"comments":{"browseEndpoint":{"browseId":"$other"}}}""")))
    }

    @Test fun requiresMatchingConfirmation() {
        val result = Json.parseToJsonElement("""{"actions":[{"updateSubscribeButtonAction":{"channelId":"$id","subscribed":true}}]}""")
        assertTrue(subscriptionConfirmed(result, id))
        assertFalse(subscriptionConfirmed(result, other))
        assertFalse(subscriptionConfirmed(Json.parseToJsonElement("{}"), id))
        assertFalse(subscriptionConfirmed(Json.parseToJsonElement("""{"responseContext":{"mainAppWebResponseContext":{"loggedOut":true}},"actions":[$result]}"""), id))
    }
}
