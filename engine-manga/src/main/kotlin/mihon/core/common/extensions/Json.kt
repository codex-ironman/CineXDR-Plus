// As Mihon's (Apache-2.0): what its source models start from.
package mihon.core.common.extensions

import kotlinx.serialization.json.JsonObject

val JsonObject.Companion.EMPTY: JsonObject get() = EmptyJson
private val EmptyJson = JsonObject(emptyMap())
