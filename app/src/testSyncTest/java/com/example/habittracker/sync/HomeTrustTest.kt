package com.example.habittracker.sync

import okhttp3.tls.HeldCertificate
import org.junit.Assert.assertThrows
import org.junit.Test
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.util.Base64

class HomeTrustTest {
    @Test fun onlyCurrentCertificateWithConfirmedKeyAndIpIsAccepted() {
        val ip = "192.168.10.5"
        val first = HeldCertificate.Builder().addSubjectAlternativeName(ip).build()
        val pin = Base64.getEncoder().encodeToString(
            MessageDigest.getInstance("SHA-256").digest(first.certificate.publicKey.encoded)
        )
        val trust = HomeTrust(Endpoint.parse("https://$ip:7187", pin))
        fun checkCertificate(cert: HeldCertificate) =
            trust.checkServerTrusted(arrayOf(cert.certificate), "EC")
        fun renewed() = HeldCertificate.Builder().keyPair(first.keyPair)
        checkCertificate(first)
        checkCertificate(renewed().addSubjectAlternativeName(ip).build())
        assertThrows(CertificateException::class.java) {
            checkCertificate(HeldCertificate.Builder().addSubjectAlternativeName(ip).build())
        }
        assertThrows(CertificateException::class.java) {
            checkCertificate(renewed().addSubjectAlternativeName("192.168.10.6").build())
        }
        assertThrows(CertificateException::class.java) {
            checkCertificate(renewed().addSubjectAlternativeName(ip).validityInterval(1000L, 2000L).build())
        }
    }
}
