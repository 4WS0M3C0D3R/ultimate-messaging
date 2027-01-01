package com.ultimate.messaging.privileged

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.math.BigInteger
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
import java.security.interfaces.RSAPublicKey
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
    private const val CMD_STLS = 0x534c5453

    private val configLock = Any()

    fun loadConfig(context: Context): WirelessAdbConfig {
        val p = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val cfg = WirelessAdbConfig(
            host = p.getString(KEY_HOST, "127.0.0.1") ?: "127.0.0.1",
            connectPort = p.getInt(KEY_CONNECT_PORT, 5555),
            pairingPort = p.getInt(KEY_PAIRING_PORT, 37099),
            paired = p.getBoolean(KEY_PAIRED, false)
        )
        WirelessAdbBus.publishConfig(cfg)
        return cfg
    }

    fun saveConfig(context: Context, config: WirelessAdbConfig) {
        val sanitized = config.copy(host = config.host.trim().ifBlank { "127.0.0.1" })
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_HOST, sanitized.host)
            .putInt(KEY_CONNECT_PORT, sanitized.connectPort)
            .putInt(KEY_PAIRING_PORT, sanitized.pairingPort)
            .putBoolean(KEY_PAIRED, sanitized.paired)
            .apply()
        WirelessAdbBus.publishConfig(sanitized)
    }

    fun updateConfig(
        context: Context,
        transform: (WirelessAdbConfig) -> WirelessAdbConfig
    ): WirelessAdbConfig = synchronized(configLock) {
        val current = loadConfig(context)
        val next = transform(current)
        saveConfig(context, next)
        next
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

    fun resetKeyAndPairing(context: Context) {
        runCatching {
            val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            if (ks.containsAlias(KEYSTORE_ALIAS)) {
                ks.deleteEntry(KEYSTORE_ALIAS)
            }
        }
        updateConfig(context) { it.copy(paired = false) }
    }

    private fun getOrCreateKeyEntry(): Pair<PrivateKey, X509Certificate> {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existingChain = ks.getCertificateChain(KEYSTORE_ALIAS)
        val existingCert = existingChain?.firstOrNull() as? X509Certificate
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
            .setDigests(KeyProperties.DIGEST_SHA256)
            .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1)
            .setCertificateSubject(javax.security.auth.x500.X500Principal("CN=ultimate-adb-tls"))
            .build()
        kpg.initialize(spec)
        val kp: KeyPair = kpg.generateKeyPair()
        val cert = ks.getCertificate(KEYSTORE_ALIAS) as X509Certificate
        return kp.private to cert
    }

    private fun encodeAdbPublicKey(cert: X509Certificate, identity: String): ByteArray {
        val rsaPub = cert.publicKey as? RSAPublicKey
            ?: error("ADB auth requires an RSA public key")
        val modulus = rsaPub.modulus
        val bitLength = modulus.bitLength()
        require(bitLength == 2048) { "Expected 2048-bit RSA key for ADB pubkey, got $bitLength" }

        val words = 64
        val mask = BigInteger.ONE.shiftLeft(32).subtract(BigInteger.ONE)
        val r32 = BigInteger.ONE.shiftLeft(32)
        val n0inv = modulus.mod(r32).modInverse(r32).negate().mod(r32)
        val rr = BigInteger.ONE.shiftLeft(4096).mod(modulus)

        val buf = ByteBuffer.allocate(4 + 4 + words * 4 + words * 4).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(words)
        buf.putInt(n0inv.toInt())

        var modRem = modulus
        repeat(words) {
            buf.putInt(modRem.and(mask).toInt())
            modRem = modRem.shiftRight(32)
        }
        var rrRem = rr
        repeat(words) {
            buf.putInt(rrRem.and(mask).toInt())
            rrRem = rrRem.shiftRight(32)
        }

        val b64 = Base64.encodeToString(buf.array(), Base64.NO_WRAP)
        return "$b64 $identity\u0000".toByteArray(Charsets.UTF_8)
    }

    private fun buildTrustAllSslContext(includeClientCert: Boolean = true): SSLContext {
        val keyManagers = if (!includeClientCert) {
            null
        } else {
            runCatching {
                val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
                val chain = ks.getCertificateChain(KEYSTORE_ALIAS)
                if (ks.containsAlias(KEYSTORE_ALIAS) && ks.isKeyEntry(KEYSTORE_ALIAS) && !chain.isNullOrEmpty()) {
                    KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
                        init(ks, null)
                    }.keyManagers
                } else {
                    AdbDiagLog.log("TLS_KM", "alias=$KEYSTORE_ALIAS missing or not a key entry; using null KeyManagers")
                    null
                }
            }.onFailure { err ->
                AdbDiagLog.log("TLS_KM_ERR", "Failed initializing KeyManagerFactory", err)
            }.getOrNull()
        }

        val trustAll = arrayOf<TrustManager>(object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        })

        return SSLContext.getInstance("TLS").apply {
            init(keyManagers, trustAll, SecureRandom())
        }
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

            AdbDiagLog.log(
                "PAIR_START",
                "host=$cleanHost pairPort=$pairingPort connectPort=$connectPort pinLen=${code.length}"
            )
            val (_, cert) = getOrCreateKeyEntry().also {
                AdbDiagLog.log(
                    "KEYSTORE",
                    "alias=$KEYSTORE_ALIAS certSubject=${it.second.subjectX500Principal.name}"
                )
            }
            val adbPubKey = encodeAdbPublicKey(cert, "ultimate@device")
            AdbDiagLog.log("NATIVE_PAIR", "host=$cleanHost pairPort=$pairingPort")

            val outcome = AdbNativePairing.pairWithDetails(
                host = cleanHost,
                port = pairingPort,
                pin = code,
                adbPubkey = adbPubKey
            )
            AdbDiagLog.log(
                "NATIVE_DETAIL",
                "code=${outcome.code} stage=${outcome.stage} detail=${outcome.detail}"
            )
            if (outcome.code != 0) {
                AdbDiagLog.captureNativeLogcatTail(maxLines = 60)
                error(
                    "Native SPAKE2 pairing failed (code=${outcome.code}, stage=${outcome.stage}): ${outcome.detail}"
                )
            }

            updateConfig(context) { current ->
                current.copy(
                    host = cleanHost,
                    connectPort = connectPort,
                    pairingPort = pairingPort,
                    paired = true
                )
            }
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

    private fun upgradeToWirelessTls(
        rawSocket: Socket,
        host: String,
        port: Int,
        sslContext: SSLContext
    ): Pair<InputStream, OutputStream> {
        val sslSocket = (sslContext.socketFactory.createSocket(
            rawSocket,
            host,
            port,
            true
        ) as SSLSocket).apply {
            useClientMode = true
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                sslParameters = sslParameters.apply {
                    applicationProtocols = arrayOf("adb-tls-connect")
                }
            }
            startHandshake()
        }
        val alpn = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            sslSocket.applicationProtocol ?: "none"
        } else {
            "legacy"
        }
        AdbDiagLog.log("EXEC_TLS_OK", "$host:$port proto=${sslSocket.session.protocol} alpn=$alpn")
        return sslSocket.inputStream to sslSocket.outputStream
    }

    suspend fun execShell(context: Context, command: String): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val cfg = loadConfig(context)
                if (!isReachable(cfg)) {
                    error("Wireless ADB unreachable at ${cfg.host}:${cfg.connectPort}")
                }
                val (privateKey, cert) = getOrCreateKeyEntry()
                var includeClientCert = true
                var sslContext = buildTrustAllSslContext(includeClientCert = true)

                var retrySocket: Socket? = null
                try {
                    Socket().use { rawSocket ->
                        rawSocket.connect(InetSocketAddress(cfg.host, cfg.connectPort), 3_000)
                        rawSocket.soTimeout = 10_000

                        var inputStream: InputStream = rawSocket.inputStream
                        var outputStream: OutputStream = rawSocket.outputStream
                        var din = DataInputStream(inputStream)
                        var dout = DataOutputStream(outputStream)

                        val banner = "host::features=shell_v2,cmd\u0000".toByteArray(Charsets.UTF_8)
                        writeAdbMessage(dout, CMD_CNXN, ADB_VERSION, MAX_PAYLOAD, banner)

                        var connected = false
                        var authAttempts = 0
                        var stlsAttempted = false

                        while (!connected) {
                            val msg = readAdbMessage(din)
                            when (msg.cmd) {
                                CMD_CNXN -> connected = true
                                CMD_STLS -> {
                                    if (stlsAttempted) error("Duplicate STLS negotiation")
                                    stlsAttempted = true
                                    writeAdbMessage(dout, CMD_STLS, 0, 0, ByteArray(0))
                                    val (tlsIn, tlsOut) = run {
                                        try {
                                            upgradeToWirelessTls(
                                                rawSocket = rawSocket,
                                                host = cfg.host,
                                                port = cfg.connectPort,
                                                sslContext = sslContext
                                            )
                                        } catch (e: javax.net.ssl.SSLHandshakeException) {
                                            if (!includeClientCert) throw e
                                            AdbDiagLog.log(
                                                "TLS_RETRY_NO_KM",
                                                "Retrying TLS without Keystore KeyManager",
                                                e
                                            )
                                            includeClientCert = false
                                            sslContext = buildTrustAllSslContext(includeClientCert = false)
                                            val nextSocket = Socket().apply {
                                                connect(InetSocketAddress(cfg.host, cfg.connectPort), 3_000)
                                                soTimeout = 10_000
                                            }
                                            retrySocket = nextSocket
                                            upgradeToWirelessTls(
                                                rawSocket = nextSocket,
                                                host = cfg.host,
                                                port = cfg.connectPort,
                                                sslContext = sslContext
                                            )
                                        }
                                    }
                                    inputStream = tlsIn
                                    outputStream = tlsOut
                                    din = DataInputStream(inputStream)
                                    dout = DataOutputStream(outputStream)
                                    writeAdbMessage(dout, CMD_CNXN, ADB_VERSION, MAX_PAYLOAD, banner)
                                }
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
                                        val pubKey = encodeAdbPublicKey(cert, "ultimate@device")
                                        writeAdbMessage(dout, CMD_AUTH, 3, 0, pubKey)
                                    }
                                }
                                else -> {
                                    if (cfg.paired && !stlsAttempted) {
                                        error(
                                            "Expected STLS for paired wireless ADB on ${cfg.host}:${cfg.connectPort}, got 0x${msg.cmd.toString(16)}"
                                        )
                                    }
                                    error("Unexpected ADB handshake cmd: 0x${msg.cmd.toString(16)}")
                                }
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
                } finally {
                    runCatching { retrySocket?.close() }
                }
            }
        }
}