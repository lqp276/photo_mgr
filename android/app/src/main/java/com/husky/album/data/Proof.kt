package com.husky.album.data

import java.security.MessageDigest

/**
 * Line credential per spec §6.1: proof = hex(sha256(username + ":" + password)).
 * The server treats the proof as the password; plaintext never crosses the wire.
 */
object Proof {
    fun of(username: String, password: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$username:$password".toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}