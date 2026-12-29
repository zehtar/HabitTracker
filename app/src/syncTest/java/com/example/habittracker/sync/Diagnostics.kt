package com.example.habittracker.sync

import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder
import java.util.Base64
import java.util.UUID

internal class Endpoint private constructor(val host: String, val pin: String) {
    val origin = "https://$host:7187"

    companion object {
        fun parse(origin: String, pin: String): Endpoint {
            val host = URI(origin).host ?: stop(Failure.QR)
            require(origin == "https://$host:7187")
            val parts = host.split('.').map { part ->
                part.toInt().also { require(it in 0..255 && it.toString() == part) }
            }
            require(parts.size == 4 && (parts[0] == 10 ||
                parts[0] == 172 && parts[1] in 16..31 || parts[0] == 192 && parts[1] == 168))
            val bytes = Base64.getDecoder().decode(pin)
            require(bytes.size == 32 && Base64.getEncoder().encodeToString(bytes) == pin)
            return Endpoint(host, pin)
        }
    }
}

internal class Invitation(val endpoint: Endpoint, val code: String)
internal class Access(val endpoint: Endpoint, val device: UUID, val token: String) {
    init { require(token.isNotBlank() && token.all { it.code in 33..126 }) }
}

internal fun parseInvitation(raw: String): Invitation = try {
    require(raw.length <= 2048)
    val uri = URI(raw)
    require(uri.scheme == "tailap" && uri.rawAuthority == "pair" && uri.rawFragment == null)
    val code = uri.rawPath.removePrefix("/v1/")
    require(uri.rawPath == "/v1/$code" && code.matches(Regex("[a-fA-F0-9]{48}")))
    val query = uri.rawQuery.split('&')
    require(query.size == 2)
    val args = query.associate {
        val key = it.substringBefore('=')
        val encoded = it.substringAfter('=', "").replace("+", "%2B")
        key to URLDecoder.decode(encoded, "UTF-8")
    }
    Invitation(Endpoint.parse(args.getValue("server"), args.getValue("spki")), code)
} catch (_: Exception) {
    stop(Failure.QR)
}

internal interface Transport {
    fun register(invitation: Invitation): String
    fun firstChange(access: Access): String
}

internal class Diagnostics(private val transport: Transport) {
    fun pair(invitation: Invitation): Access {
        val body = transport.register(invitation)
        return try {
            val response = JSONObject(body)
            if (response.get("scope") != "sync") stop(Failure.SCOPE)
            Access(invitation.endpoint, (response.get("deviceId") as String).uuid(), response.get("token") as String)
        } catch (e: Stopped) {
            throw e
        } catch (_: Exception) {
            stop(Failure.PAIR)
        }
    }

    // Only the presence of a record leaves this method. No cursor, payload or acknowledgement.
    fun hasChanges(access: Access): Boolean {
        val page = decodePage(transport.firstChange(access))
        if (page.changes.size > 1 || (page.hasMore && page.changes.isEmpty())) stop(Failure.FORMAT)
        return page.changes.isNotEmpty()
    }
}
