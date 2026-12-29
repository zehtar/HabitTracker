package com.example.habittracker.sync

import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.net.ssl.*

internal class HomeTrust(private val endpoint: Endpoint) : X509TrustManager {
    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        throw CertificateException()
    }
    override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        val cert = chain?.firstOrNull() ?: throw CertificateException()
        cert.checkValidity()
        val hash = MessageDigest.getInstance("SHA-256").digest(cert.publicKey.encoded)
        if (!MessageDigest.isEqual(hash, Base64.getDecoder().decode(endpoint.pin))) throw CertificateException()
        if (cert.subjectAlternativeNames?.any { it.getOrNull(0) == 7 && it.getOrNull(1) == endpoint.host } != true)
            throw CertificateException()
    }
}

internal class HomeTransport : Transport {
    override fun register(invitation: Invitation): String {
        val body = JSONObject().put("code", invitation.code).toString()
        return send(invitation.endpoint, Request.Builder().url(invitation.endpoint.origin + "/api/v1/pair")
            .post(body.toRequestBody("application/json; charset=utf-8".toMediaType())).build(), true)
    }

    override fun firstChange(access: Access) = send(access.endpoint, Request.Builder()
        .url(access.endpoint.origin + "/api/v1/habit-tracker/sync/changes?limit=1")
        .header("Authorization", "Bearer " + access.token).get().build(), false)

    fun exchangeFor(access: Access): BootstrapApi = object : BootstrapApi {
        private val base = access.endpoint.origin + "/api/v1/habit-tracker/sync"
        private fun request(url: String) = Request.Builder().url(url)
            .header("Authorization", "Bearer " + access.token)

        override fun post(cursor: String, frozen: Frozen, commit: Boolean): JSONObject {
            val action = if (commit) "commit" else "preview"
            val builder = request("$base/bootstrap/$action").header("X-Sync-Cursor", cursor)
            if (commit) builder.header("X-Import-SHA256", frozen.sha)
                .header("X-Confirm-Import", frozen.id)
            val body = frozen.bytes.toRequestBody("application/json".toMediaType())
            return JSONObject(send(access.endpoint, builder.post(body).build(), false))
        }

        override fun page(cursor: String?): String {
            val url = request("$base/changes").build().url.newBuilder().addQueryParameter("limit", "50")
            if (cursor != null) url.addQueryParameter("cursor", cursor)
            return send(access.endpoint, request(url.build().toString()).get().build(), false)
        }

        override fun put(cursor: String, op: Pending) {
            require(op.device == access.device.toString())
            op.validatePath()
            val body = op.body.toRequestBody("application/json; charset=utf-8".toMediaType())
            val response = send(access.endpoint, request(access.endpoint.origin + op.path)
                .header("X-Sync-Cursor", cursor).put(body).build(), false)
            val receipt = JSONObject(response)
            if (receipt.getLong("sequence") <= 0 || receipt.getLong("version") != op.baseVersion + 1)
                stop(Failure.FORMAT)
        }

        override fun acknowledge(cursor: String): java.time.OffsetDateTime {
            val response = send(access.endpoint, request("$base/ack")
                .header("X-Sync-Cursor", cursor).post("".toRequestBody(null)).build(), false)
            return java.time.OffsetDateTime.parse(JSONObject(response).getString("lastSuccessfulSyncUtc"))
        }
    }


    private fun send(endpoint: Endpoint, request: Request, pairing: Boolean): String {
        val trust = HomeTrust(endpoint)
        val tls = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }
        var started = false
        val client = OkHttpClient.Builder()
            .sslSocketFactory(tls.socketFactory, trust)
            .proxy(java.net.Proxy.NO_PROXY)
            .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
            .connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
            .callTimeout(12, TimeUnit.SECONDS).connectTimeout(6, TimeUnit.SECONDS)
            .addNetworkInterceptor { chain ->
                if (started || chain.request().url != request.url) throw IOException()
                started = true
                chain.proceed(chain.request())
            }.build()
        try {
            client.newCall(request).execute().use { response ->
                if (response.code != 200) {
                    val error = if (response.code == 409 || response.code == 412) response.peekBody(4096).string() else ""
                    stop(httpFailure(response.code, error, pairing))
                }
                val source = response.body?.source() ?: stop(Failure.FORMAT)
                if (source.request(4194305L)) stop(Failure.FORMAT)
                return source.readUtf8()
            }
        } catch (e: IOException) {
            stop(when {
                e is SSLPeerUnverifiedException || generateSequence<Throwable>(e) { it.cause }
                    .any { it is CertificateException } -> Failure.CERT
                e is SSLException -> Failure.TLS
                pairing && started -> Failure.PAIR
                else -> Failure.NETWORK
            })
        }
    }
}
