package com.manul.lock

import android.content.Context
import android.os.Build
import android.util.Base64
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import io.github.muntashirakon.adb.LocalServices
import org.lsposed.hiddenapibypass.HiddenApiBypass
import android.sun.security.x509.AlgorithmId
import android.sun.security.x509.CertificateAlgorithmId
import android.sun.security.x509.CertificateSerialNumber
import android.sun.security.x509.CertificateValidity
import android.sun.security.x509.CertificateIssuerName
import android.sun.security.x509.CertificateSubjectName
import android.sun.security.x509.CertificateVersion
import android.sun.security.x509.CertificateX509Key
import android.sun.security.x509.X500Name
import android.sun.security.x509.X509CertImpl
import android.sun.security.x509.X509CertInfo
import java.io.ByteArrayInputStream
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.Date

class ManulAdbConnectionManager private constructor(
    private val privateKey: PrivateKey,
    private val certificate: Certificate,
) : AbsAdbConnectionManager() {
    private val targetOperationLock = Any()

    init {
        setApi(Build.VERSION.SDK_INT)
        HiddenApiBypass.addHiddenApiExemptions("L")
    }

    override fun getPrivateKey(): PrivateKey = privateKey

    override fun getCertificate(): Certificate = certificate

    override fun getDeviceName(): String = "Manul"

    fun connectToTarget(host: String, port: Int): Boolean = synchronized(targetOperationLock) {
        require(host.isNotBlank()) { "Enter the target device IP address." }
        require(port in 1..65535) { "Enter a valid ADB port." }
        if (isConnected()) disconnect()
        connect(host.trim(), port)
    }

    fun pairWithTarget(host: String, port: Int, pairingCode: String): Boolean =
        synchronized(targetOperationLock) {
            require(host.isNotBlank()) { "Enter the target device IP address." }
            require(port in 1..65535) { "Enter a valid pairing port." }
            require(pairingCode.matches(Regex("\\d{6}"))) { "The pairing code must contain six digits." }
            pair(host.trim(), port, pairingCode)
        }

    fun runTargetCommand(command: String): String = synchronized(targetOperationLock) {
        require(isConnected()) { "Connect to the target device first." }
        require(isReadOnlyDiagnosticCommand(command)) { "Only the listed read-only diagnostic commands are allowed." }
        runTargetShellCommand(command)
    }

    /**
     * Sets Manul as Device Owner on the currently connected ADB device.
     * For local setup, the connected endpoint is this phone's own Wireless ADB service.
     */
    fun setConnectedDeviceOwner(): String = synchronized(targetOperationLock) {
        require(isConnected()) {
            "ADB is not connected. Pair Wireless debugging and wait for the connection-success message first."
        }
        runTargetShellCommand("dpm set-device-owner com.manul.lock/.admin.ManulDeviceAdminReceiver")
    }

    fun setTargetDeviceOwner(): String = setConnectedDeviceOwner()

    private fun runTargetShellCommand(command: String): String {
        val stream = openStream(LocalServices.SHELL)
        return try {
            stream.openOutputStream().use { output ->
                output.write("$command\nexit\n".toByteArray(Charsets.UTF_8))
                output.flush()
            }
            stream.openInputStream().use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (output.size() < 64 * 1024) {
                    val count = input.read(buffer, 0, minOf(buffer.size, 64 * 1024 - output.size()))
                    if (count < 0) break
                    output.write(buffer, 0, count)
                }
                output.toString(Charsets.UTF_8.name()).ifBlank { "No output was returned." }
            }
        } finally {
            stream.close()
        }
    }

    fun disconnectTarget() = synchronized(targetOperationLock) {
        if (isConnected()) disconnect()
    }

    private fun isReadOnlyDiagnosticCommand(command: String): Boolean =
        command.matches(Regex("getprop(?:\\s+[A-Za-z0-9._-]+)?")) ||
            command.matches(Regex("pm list packages(?:\\s+-3)?")) ||
            command.matches(Regex("cmd package list packages(?:\\s+-3)?")) ||
            command == "dumpsys device_policy"

    companion object {
        @Volatile
        private var instance: ManulAdbConnectionManager? = null

        fun get(context: Context): ManulAdbConnectionManager =
            instance ?: synchronized(this) {
                instance ?: create(context.applicationContext).also { instance = it }
            }

        private fun create(context: Context): ManulAdbConnectionManager {
            val prefs = (context.applicationContext as ManulApplication).securePreferences
            val encodedPrivate = prefs.getString("adb_private_key", null)
            val encodedPublic = prefs.getString("adb_public_key", null)
            val encodedCertificate = prefs.getString("adb_certificate", null)
            val keyPair = if (encodedPrivate != null && encodedPublic != null) {
                val factory = KeyFactory.getInstance("RSA")
                KeyPair(
                    factory.generatePublic(
                        X509EncodedKeySpec(Base64.decode(encodedPublic, Base64.NO_WRAP)),
                    ),
                    factory.generatePrivate(
                        PKCS8EncodedKeySpec(Base64.decode(encodedPrivate, Base64.NO_WRAP)),
                    ),
                )
            } else {
                KeyPairGenerator.getInstance("RSA").run {
                    initialize(2048, SecureRandom())
                    generateKeyPair()
                }
            }
            val certificate = if (encodedCertificate != null) {
                CertificateFactory.getInstance("X.509").generateCertificate(
                    ByteArrayInputStream(Base64.decode(encodedCertificate, Base64.NO_WRAP)),
                )
            } else {
                createCertificate(keyPair)
            }
            if (encodedPrivate == null || encodedPublic == null || encodedCertificate == null) {
                prefs.edit()
                    .putString("adb_private_key", Base64.encodeToString(keyPair.private.encoded, Base64.NO_WRAP))
                    .putString("adb_public_key", Base64.encodeToString(keyPair.public.encoded, Base64.NO_WRAP))
                    .putString("adb_certificate", Base64.encodeToString(certificate.encoded, Base64.NO_WRAP))
                    .apply()
            }
            return ManulAdbConnectionManager(keyPair.private, certificate)
        }

        private fun createCertificate(keyPair: KeyPair): Certificate {
            val algorithm = "SHA256withRSA"
            val now = Date()
            val info = X509CertInfo().apply {
                set(X509CertInfo.VERSION, CertificateVersion(CertificateVersion.V3))
                set(X509CertInfo.SERIAL_NUMBER, CertificateSerialNumber(BigInteger(64, SecureRandom())))
                set(X509CertInfo.ALGORITHM_ID, CertificateAlgorithmId(AlgorithmId.get(algorithm)))
                set(X509CertInfo.SUBJECT, CertificateSubjectName(X500Name("CN=Manul ADB")))
                set(X509CertInfo.ISSUER, CertificateIssuerName(X500Name("CN=Manul ADB")))
                set(X509CertInfo.KEY, CertificateX509Key(keyPair.public))
                set(X509CertInfo.VALIDITY, CertificateValidity(now, Date(now.time + 10L * 365 * 24 * 60 * 60 * 1000)))
            }
            return X509CertImpl(info).apply { sign(keyPair.private, algorithm) }
        }
    }
}
