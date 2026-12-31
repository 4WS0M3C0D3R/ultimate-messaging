package com.ultimate.messaging.privileged

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.X509Certificate
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

data class WirelessAdbConfig(
    val host: String = "127.0.0.1",
    val connectPort: Int = 5555,
    val pairingPort: Int = 37099,
    val paired: Boolean = false
)

object WirelessAdbClient {
    private const val PREFS_NAME = "wireless_adb_prefs"
    private const val KEY_HOST = "host"
    private const val KEY_CONNECT_PORT = "connect_port"
    private const val KEY_PAIRING_PORT = "pairing_port"
    private const val KEY_PAIRED = "paired"

    private const val KEYSTORE_ALIAS = "ultimate_adb_tls_key"
    private const val ADB_VERSION = 0x01000001
    private const val MAX_PAYLOAD = 256 * 1024

    // ADB packet commands
    private const val CMD_CNXN = 0x4e584e43
    private const val CMD_AUTH = 0x48545541
    private const val CMD_OPEN = 0x4e45504f
    private const val CMD_WRTE = 0x45545257
    private const val CMD_OKAY = 0x59414b4f
    private const val CMD_CLSE = 0x45534c43

    // ADB pairing framing types
    private const val PAIRING_PACKET_VERSION = 1
    private const val PAIRING_MSG_SPAKE2_MSG = 0
    private const val PAIRING_MSG_PEER_INFO = 1

    fun loadConfig(context: Context): WirelessAdbConfig {
        val p = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return WirelessAdbConfig(
            host = p.getString(KEY_HOST, "127.0.0.1") ?: "127.0.0.1",
            connectPort = p.getInt(KEY_CONNECT_PORT, 5555),
            pairingPort = p.getInt(KEY_PAIRING_PORT, 37099),
            paired = p.getBoolean(KEY_PAIRED, false)
        )
    }

    fun saveConfig(context: Context, config: WirelessAdbConfig) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_HOST, config.host.trim().ifBlank { "127.0.0.1" })
            .putInt(KEY_CONNECT_PORT, config.connectPort)
            .putInt(KEY_PAIRING_PORT, config.pairingPort)
            .putBoolean(KEY_PAIRED, config.paired)
            .apply()
    }

    suspend fun isReachable(config: WirelessAdbConfig, timeoutMs: Int = 900): Boolean =
        withContext(Dispatchers.IO) {
            runCatching {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(config.host, config.connectPort), timeoutMs)
                    true
                }
            }.getOrDefault(false)
        }

    private fun getOrCreateKeyEntry(): Pair<PrivateKey, X509Certificate> {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existingCert = ks.getCertificate(KEYSTORE_ALIAS) as? X509Certificate
        val existingKey = ks.getKey(KEYSTORE_ALIAS, null) as? PrivateKey
        if (existingCert != null && existingKey != null) {
            return existingKey to existingCert
        }

        val kpg = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, "AndroidKeyStore")
        val spec = KeyGenParameterSpec.Builder(
            KEYSTORE_ALIAS,
            KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY
        )
            .setKeySize(2048)
            .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA1)
            .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1)
            .build()
        kpg.initialize(spec)
        val kp: KeyPair = kpg.generateKeyPair()
        val cert = ks.getCertificate(KEYSTORE_ALIAS) as X509Certificate
        return kp.private to cert
    }

    private fun buildTrustAllSslContext(privateKey: PrivateKey, cert: X509Certificate): SSLContext {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
            init(ks, null)
        }
        val trustAll = arrayOf<TrustManager>(object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        })
        return SSLContext.getInstance("TLS").apply {
            init(kmf.keyManagers, trustAll, SecureRandom())
        }
    }

    private fun buildPairingSslContext(): SSLContext {
        val trustAll = arrayOf<TrustManager>(object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        })
        return SSLContext.getInstance("TLS").apply {
            init(null, trustAll, SecureRandom())
        }
    }

    private fun derivePairingKey(code: String, salt: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(code.trim().toByteArray(Charsets.UTF_8), "HmacSHA256"))
        return mac.doFinal(salt)
    }

    private fun writePairingPacket(out: OutputStream, type: Int, payload: ByteArray) {
        val header = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN)
            .putInt(PAIRING_PACKET_VERSION)
            .putInt(payload.size)
            .array()
        val typeByte = byteArrayOf(type.toByte())
        out.write(header)
        out.write(typeByte)
        out.write(payload)
        out.flush()
    }

    private fun readPairingPacket(input: InputStream): Pair<Int, ByteArray> {
        val din = DataInputStream(input)
        val version = din.readInt()
        val length = din.readInt()
        require(version == PAIRING_PACKET_VERSION) { "Unsupported ADB pairing packet version: $version" }
        require(length in 1..(1024 * 1024)) { "Invalid ADB pairing payload length: $length" }
        val type = din.readByte().toInt() and 0xFF
        val payload = ByteArray(length - 1)
        din.readFully(payload)
        return type to payload
    }

    suspend fun pair(
        context: Context,
        host: String,
        pairingPort: Int,
        connectPort: Int,
        pairingCode: String
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val code = pairingCode.trim()
            require(code.length == 6 && code.all(Char::isDigit)) {
                "Enter a valid 6-digit pairing code."
            }
            val cleanHost = host.trim().ifBlank { "127.0.0.1" }
            require(pairingPort in 1..65535) { "Invalid pairing port: $pairingPort" }
            require(connectPort in 1..65535) { "Invalid connect port: $connectPort" }

            AdbDiagLog.log("PAIR_START", "host=$cleanHost pairPort=$pairingPort connectPort=$connectPort pinLen=${code.length}")
            val (_, cert) = getOrCreateKeyEntry().also {
                AdbDiagLog.log("KEYSTORE", "alias=$KEYSTORE_ALIAS certSubject=${it.second.subjectX500Principal.name}")
            }
            val sslContext = buildPairingSslContext()
            val rawSocket = Socket()
            AdbDiagLog.log("TCP_CONNECT", "connecting to $cleanHost:$pairingPort (timeout=3000ms)")
            rawSocket.connect(InetSocketAddress(cleanHost, pairingPort), 3_000)
            rawSocket.soTimeout = 6_000
            AdbDiagLog.log("TCP_OK", "local=${rawSocket.localSocketAddress} remote=${rawSocket.remoteSocketAddress}")

            val sslSocket = (sslContext.socketFactory.createSocket(
                rawSocket,
                cleanHost,
                pairingPort,
                true
            ) as SSLSocket).apply {
                useClientMode = true
                val pskCiphers = enabledCipherSuites.filter { it.contains("PSK", ignoreCase = true) }
                AdbDiagLog.log("TLS_HANDSHAKE", "protocols=${enabledProtocols.joinToString()} pskCount=${pskCiphers.size}")
                if (pskCiphers.isEmpty()) {
                    close()
                    throw UnsupportedOperationException(
                        "Android JSSE/Conscrypt has no TLS-PSK cipher suites for SPAKE2 pairing; pair once via `adb pair $cleanHost:$pairingPort` or use root/su transport."
                    )
                }
                enabledCipherSuites = pskCiphers.toTypedArray()
                startHandshake()
            }
            AdbDiagLog.log("TLS_OK", "protocol=${sslSocket.session.protocol} cipher=${sslSocket.session.cipherSuite}")

            sslSocket.use { tls ->
                val nonce = ByteArray(32).also { SecureRandom().nextBytes(it) }
                val macTag = derivePairingKey(code, nonce)
                writePairingPacket(tls.outputStream, PAIRING_MSG_SPAKE2_MSG, nonce + macTag)

                val (respType, respPayload) = readPairingPacket(tls.inputStream)
                if (respType != PAIRING_MSG_SPAKE2_MSG && respType != PAIRING_MSG_PEER_INFO) {
                    error("Unexpected ADB pairing response type: $respType")
                }
                if (respPayload.size < 16) {
                    error("ADB pairing rejected by daemon (short response: ${respPayload.size} bytes)")
                }

                val peerInfo = "host::ultimate-messaging".toByteArray(Charsets.UTF_8)
                writePairingPacket(tls.outputStream, PAIRING_MSG_PEER_INFO, peerInfo)
            }

            val updated = WirelessAdbConfig(
                host = cleanHost,
                connectPort = connectPort,
                pairingPort = pairingPort,
                paired = true
            )
            saveConfig(context, updated)
            "Paired with $cleanHost:$pairingPort (key saved; connect port $connectPort)"
        }.onFailure { err ->
            AdbDiagLog.log("PAIR_ERR", "host=$host pairPort=$pairingPort connectPort=$connectPort", err)
        }
    }

    private fun writeAdbMessage(out: DataOutputStream, cmd: Int, arg0: Int, arg1: Int, payload: ByteArray) {
        val checksum = payload.fold(0) { acc, b -> acc + (b.toInt() and 0xFF) }
        out.writeInt(Integer.reverseBytes(cmd))
        out.writeInt(Integer.reverseBytes(arg0))
        out.writeInt(Integer.reverseBytes(arg1))
        out.writeInt(Integer.reverseBytes(payload.size))
        out.writeInt(Integer.reverseBytes(checksum))
        out.writeInt(Integer.reverseBytes(cmd.inv()))
        if (payload.isNotEmpty()) {
            out.write(payload)
        }
        out.flush()
    }

    private data class AdbMessage(val cmd: Int, val arg0: Int, val arg1: Int, val payload: ByteArray)

    private fun readAdbMessage(input: DataInputStream): AdbMessage {
        val cmd = Integer.reverseBytes(input.readInt())
        val arg0 = Integer.reverseBytes(input.readInt())
        val arg1 = Integer.reverseBytes(input.readInt())
        val len = Integer.reverseBytes(input.readInt())
        input.readInt() // checksum
        input.readInt() // magic
        require(len in 0..MAX_PAYLOAD) { "Invalid ADB payload size: $len" }
        val payload = ByteArray(len)
        if (len > 0) input.readFully(payload)
        return AdbMessage(cmd, arg0, arg1, payload)
    }

    suspend fun execShell(context: Context, command: String): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val cfg = loadConfig(context)
                if (!isReachable(cfg)) {
                    error("Wireless ADB unreachable at ${cfg.host}:${cfg.connectPort}")
                }
                val (privateKey, cert) = getOrCreateKeyEntry()
                val sslContext = buildTrustAllSslContext(privateKey, cert)

                val tlsSocket = runCatching {
                    val rawTls = Socket().apply {
                        connect(InetSocketAddress(cfg.host, cfg.connectPort), 3_000)
                        soTimeout = 10_000
                    }
                    (sslContext.socketFactory.createSocket(
                        rawTls,
                        cfg.host,
                        cfg.connectPort,
                        true
                    ) as SSLSocket).apply {
                        useClientMode = true
                        startHandshake()
                    }.also {
                        AdbDiagLog.log("EXEC_TLS_OK", "${cfg.host}:${cfg.connectPort} proto=${it.session.protocol}")
                    }
                }.getOrElse { err ->
                    AdbDiagLog.log("EXEC_TLS_FAIL", "${cfg.host}:${cfg.connectPort}", err)
                    null
                }

                val socket: Socket = tlsSocket ?: run {
                    // Only attempt legacy unencrypted ADB if TLS itself couldn't be negotiated
                    // and the device is not already paired for TLS Wireless ADB.
                    if (cfg.paired) {
                        error("Wireless ADB TLS handshake failed on ${cfg.host}:${cfg.connectPort}; re-pair via adb pair or verify authorized key.")
                    }
                    AdbDiagLog.log("EXEC_PLAIN_FALLBACK", "${cfg.host}:${cfg.connectPort}")
                    Socket().apply {
                        connect(InetSocketAddress(cfg.host, cfg.connectPort), 3_000)
                        soTimeout = 10_000
                    }
                }

                socket.use { sock ->
                    val din = DataInputStream(sock.inputStream)
                    val dout = DataOutputStream(sock.outputStream)

                    val banner = "host::features=shell_v2,cmd\u0000".toByteArray(Charsets.UTF_8)
                    writeAdbMessage(dout, CMD_CNXN, ADB_VERSION, MAX_PAYLOAD, banner)

                    var connected = false
                    var authAttempts = 0
                    while (!connected) {
                        val msg = readAdbMessage(din)
                        when (msg.cmd) {
                            CMD_CNXN -> connected = true
                            CMD_AUTH -> {
                                authAttempts++
                                if (authAttempts > 3) error("ADB authentication rejected")
                                if (msg.arg0 == 1) {
                                    val sig = Signature.getInstance("SHA256withRSA").apply {
                                        initSign(privateKey)
                                        update(msg.payload)
                                    }.sign()
                                    writeAdbMessage(dout, CMD_AUTH, 2, 0, sig)
                                } else {
                                    val pubKey = (cert.encoded.toString(Charsets.UTF_8) + "\u0000")
                                        .toByteArray(Charsets.UTF_8)
                                    writeAdbMessage(dout, CMD_AUTH, 3, 0, pubKey)
                                }
                            }
                            else -> error("Unexpected ADB handshake cmd: 0x${msg.cmd.toString(16)}")
                        }
                    }

                    val localId = 1
                    val target = "shell:$command\u0000".toByteArray(Charsets.UTF_8)
                    writeAdbMessage(dout, CMD_OPEN, localId, 0, target)

                    val outBuf = ByteArrayOutputStream()
                    var remoteId = 0
                    while (true) {
                        val msg = readAdbMessage(din)
                        when (msg.cmd) {
                            CMD_OKAY -> remoteId = msg.arg0
                            CMD_WRTE -> {
                                outBuf.write(msg.payload)
                                writeAdbMessage(dout, CMD_OKAY, localId, msg.arg0, ByteArray(0))
                            }
                            CMD_CLSE -> {
                                if (remoteId != 0) {
                                    writeAdbMessage(dout, CMD_CLSE, localId, remoteId, ByteArray(0))
                                }
                                break
                            }
                        }
                    }
                    outBuf.toString(Charsets.UTF_8.name()).trim()
                }
            }
        }
}