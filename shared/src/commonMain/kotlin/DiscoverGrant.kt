package com.cinexdr

/** A local unlock is valid only for the same login, portal account, profile and lock. */
internal fun discoverGrant(session: String, user: String, profile: String, password: String): String =
    sha256(listOf("discover-v1", session, user, profile, password).joinToString("") { "${it.length}:$it" })
