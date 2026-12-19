package com.example.pos.sync

import androidx.room.withTransaction
import androidx.work.Configuration
import androidx.work.Data
import androidx.work.ForegroundUpdater
import androidx.work.ProgressUpdater
import androidx.work.WorkManager
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.impl.utils.taskexecutor.SerialExecutor
import androidx.work.impl.utils.taskexecutor.TaskExecutor
import com.example.pos.BuildConfig
import com.example.pos.auth.SessionAuthPolicy
import com.example.pos.data.LocalSaleDocumentEntity
import com.example.pos.data.LocalSaleVerificationOutboxEntity
import com.example.pos.data.LocalSaleFifoAllocationEntity
import com.example.pos.data.LocalFifoLotEntity
import com.example.pos.data.LocalLedgerAccountEntity
import com.example.pos.data.LocalLedgerLineEntity
import com.example.pos.data.LocalLedgerVoucherEntity
import com.example.pos.data.PosDb
import com.example.pos.data.ProductEntity
import com.example.pos.net.PosApi
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.net.ServerSocket
import java.io.InputStream
import java.io.OutputStream
import java.security.Key
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStoreSpi
import java.security.Provider
import java.security.SecureRandom
import java.security.KeyFactory
import java.security.Security
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.security.cert.Certificate
import java.security.spec.AlgorithmParameterSpec
import java.security.spec.ECGenParameterSpec
import java.util.Collections
import java.util.Date
import java.util.Enumeration
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.Executor

@RunWith(RobolectricTestRunner::class)
class LocalSaleVerificationWorkerRecoveryTest {
    private var previousKeyStoreProvider: Provider? = null
    private var installedKeyStoreProvider = false

    @After
    fun restoreSecurityProvider() {
        if (!installedKeyStoreProvider) return
        Security.removeProvider("AndroidKeyStore")
        MemoryAndroidKeyStoreEntries.entries.clear()
        previousKeyStoreProvider?.let { Security.insertProviderAt(it, 1) }
        listOf("sessionToken", "session", "persistenceContext").forEach { name ->
            runCatching {
                PosApi::class.java.getDeclaredField(name).apply {
                    isAccessible = true
                    set(PosApi, null)
                }
            }
        }
    }

    @Test
    fun transportFailureKeepsOutboxPendingAndRetryVerifiesIt() = runBlocking {
        val apiBase = "http://127.0.0.1:18765"
        assumeTrue("Run this integration test with -PapiBase=$apiBase", BuildConfig.API_BASE == apiBase)

        val app = RuntimeEnvironment.getApplication()
        val testKeyPair = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
        previousKeyStoreProvider = Security.getProvider("AndroidKeyStore")
        Security.removeProvider("AndroidKeyStore")
        MemoryAndroidKeyStoreEntries.entries.clear()
        MemoryAndroidKeyStoreEntries.provision(testKeyPair)
        Security.insertProviderAt(MemoryAndroidKeyStoreProvider(), 1)
        installedKeyStoreProvider = true
        ensureWorkManager(app)
        val scope = "verify-recovery-${UUID.randomUUID()}"
        installAdminSession(scope)
        val contextField = PosApi::class.java.getDeclaredField("persistenceContext")
        contextField.isAccessible = true
        contextField.set(PosApi, app)
        val providerProbe = KeyPairGenerator.getInstance("EC", "AndroidKeyStore")
        providerProbe.initialize(
            android.security.keystore.KeyGenParameterSpec.Builder(
                "hisab.offline-verification.p256.v1",
                android.security.keystore.KeyProperties.PURPOSE_SIGN,
            ).setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                .setDigests(android.security.keystore.KeyProperties.DIGEST_SHA256)
                .setUserAuthenticationRequired(false)
                .build(),
        )
        providerProbe.generateKeyPair()
        val keyStore = OfflineDeviceKeyStore(app)
        val identity = keyStore.createIdentity()
        assertNotNull("Robolectric must provide AndroidKeyStore for this signed-flow test", identity)
        val deviceId = requireNotNull(identity).deviceId
        keyStore.rememberWriterAssignment(scope, deviceId, 1, "admin", "active", primaryWriter = true)
        assertTrue(keyStore.isApprovedPrimaryWriter(scope, 1))
        assertTrue(PosApi.signedIn && PosApi.isAdmin && PosApi.configured)

        val businessDate = LocalDate.now(ZoneId.of("Asia/Kolkata")).toString()
        val cutoff = LocalDate.now(ZoneId.of("Asia/Kolkata")).plusDays(1)
            .atStartOfDay(ZoneId.of("Asia/Kolkata")).toInstant().toEpochMilli()
        val clientRef = "retry-sale-${UUID.randomUUID()}"
        val database = PosDb.get(app)
        val dao = database.dao()
        dao.insertLocalSaleDocument(
            LocalSaleDocumentEntity(
                scope = scope,
                clientRef = clientRef,
                businessDate = businessDate,
                documentNumber = "INV/26-27/0001",
                totalPaise = 10_000L,
                paymentMode = "cash",
                partyId = null,
                sourceJson = "{}",
                calculationJson = "{}",
                createdAtMillis = cutoff - 1_000L,
                deviceId = deviceId,
                deviceSequence = 1L,
            ),
        )
        dao.insertLocalSaleOutbox(
            LocalSaleVerificationOutboxEntity(scope, clientRef, businessDate, cutoff - 1_000L),
        )
        assertEquals(1, dao.localSaleVerificationDay(scope, businessDate, cutoff).size)

        val requests = mutableListOf<JSONObject>()
        val server = ServerSocket(18765)
        val serverThread = Thread {
            var requestNumber = 0
            while (!server.isClosed) {
                val socket = try { server.accept() } catch (_: Exception) { break }
                socket.use { client ->
                    val input = client.getInputStream().bufferedReader()
                    val requestLine = input.readLine().orEmpty()
                    var header = input.readLine()
                    var contentLength = 0
                    while (!header.isNullOrEmpty()) {
                        if (header.startsWith("content-length:", ignoreCase = true)) {
                            contentLength = header.substringAfter(':').trim().toIntOrNull() ?: 0
                        }
                        header = input.readLine()
                    }
                    val body = CharArray(contentLength)
                    var offset = 0
                    while (offset < contentLength) {
                        val read = input.read(body, offset, contentLength - offset)
                        if (read < 0) break
                        offset += read
                    }
                    val path = requestLine.split(' ').getOrNull(1).orEmpty()
                    val request = if (path == "/offline/verify-sales") JSONObject(String(body, 0, offset)) else null
                    request?.let { synchronized(requests) { requests += it } }
                    val output = client.getOutputStream()
                    requestNumber += 1
                    val response = if (path == "/auth/logout") {
                        "{}"
                    } else if (requestNumber == 1) {
                        "{\"error\":\"temporary\"}"
                    } else {
                        successfulResponse(requireNotNull(request))
                    }
                    val status = if (path != "/auth/logout" && requestNumber == 1) "503 Service Unavailable" else "200 OK"
                    val bytes = response.toByteArray(Charsets.UTF_8)
                    output.write("HTTP/1.1 $status\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray(Charsets.UTF_8))
                    output.write(bytes)
                    output.flush()
                }
            }
        }
        serverThread.start()

        try {
            val first = LocalSaleVerificationWorker(app, workerParameters(input(scope, businessDate, cutoff))).doWork()
            assertEquals("Retry", first.javaClass.simpleName)
            synchronized(requests) { assertEquals(1, requests.size) }
            val pendingAfterFailure = dao.localSaleVerificationDay(scope, businessDate, cutoff).single()
            assertEquals("pending", pendingAfterFailure.status)
            assertEquals(1, pendingAfterFailure.attemptCount)
            assertEquals("transport", pendingAfterFailure.lastErrorCode)

            val second = LocalSaleVerificationWorker(app, workerParameters(input(scope, businessDate, cutoff))).doWork()
            assertEquals("Success", second.javaClass.simpleName)
            val verified = dao.localSaleVerificationDay(scope, businessDate, cutoff).single()
            assertEquals("verified", verified.status)
            assertEquals(null, verified.lastErrorCode)
            assertNotNull(verified.verifiedAtMillis)

            synchronized(requests) {
                assertEquals(2, requests.size)
                requests.forEach { request ->
                    assertTrue(request.has("signature"))
                    assertEquals(scope, request.getString("company_id"))
                    assertEquals(deviceId, request.getJSONObject("manifest").getString("device_id"))
                    assertEquals(clientRef, request.getJSONArray("entries").getJSONObject(0).getString("client_ref"))
                }
            }
        } finally {
            PosApi.logout()
            server.close()
            serverThread.join(2_000)
        }
    }

    @Test
    fun androidSignedSalePassesThroughRealWorker() = runBlocking {
        val apiBase = System.getenv("ANDROID_LOCAL_VERIFIER_BASE")
            ?: assumeTrue("Run through run-android-verifier-integration.mjs", false).let { error("unreachable") }
        assumeTrue("The Gradle API base must point at the disposable Worker", BuildConfig.API_BASE == apiBase)
        assumeTrue("This case is enabled only by the disposable Worker runner", System.getenv("ANDROID_LOCAL_VERIFIER_INTEGRATION") == "1")

        val app = RuntimeEnvironment.getApplication()
        val privateKey = KeyFactory.getInstance("EC").generatePrivate(
            PKCS8EncodedKeySpec(android.util.Base64.decode(System.getenv("ANDROID_LOCAL_VERIFIER_PRIVATE_KEY"), android.util.Base64.DEFAULT)),
        )
        val publicKey = KeyFactory.getInstance("EC").generatePublic(
            X509EncodedKeySpec(android.util.Base64.decode(System.getenv("ANDROID_LOCAL_VERIFIER_PUBLIC_KEY"), android.util.Base64.DEFAULT)),
        )
        val testKeyPair = KeyPair(publicKey, privateKey)
        previousKeyStoreProvider = Security.getProvider("AndroidKeyStore")
        Security.removeProvider("AndroidKeyStore")
        MemoryAndroidKeyStoreEntries.entries.clear()
        MemoryAndroidKeyStoreEntries.provision(testKeyPair)
        Security.insertProviderAt(MemoryAndroidKeyStoreProvider(), 1)
        installedKeyStoreProvider = true
        ensureWorkManager(app)

        val scope = requireNotNull(System.getenv("ANDROID_LOCAL_VERIFIER_COMPANY"))
        val token = requireNotNull(System.getenv("ANDROID_LOCAL_VERIFIER_SESSION"))
        installAdminSession(scope, token)
        PosApi::class.java.getDeclaredField("persistenceContext").apply {
            isAccessible = true
            set(PosApi, app)
        }
        assertTrue(PosApi.configured)

        val identity = requireNotNull(OfflineDeviceKeyStore(app).createIdentity())
        OfflineDeviceKeyStore(app).rememberWriterAssignment(scope, identity.deviceId, 1, "admin", "active", true)
        val date = "2026-12-15"
        val cutoff = LocalDate.parse(date).atTime(16, 0).atZone(ZoneId.of("Asia/Kolkata")).toInstant().toEpochMilli()
        val createdAt = java.time.Instant.parse("2026-12-15T04:30:00Z").toEpochMilli()
        val clientRef = "android-worker-${UUID.randomUUID()}"
        val source = """{"source":"android","registration":"regular","seller_state_code":"19","place_of_supply":"27","round_off_enabled":true,"invoice_discount_paise":200,"payment_mode":"split","payments":[{"payment_mode":"cash","amount_paise":5000},{"payment_mode":"credit","amount_paise":6400}],"items":[{"id":"tea-1","kind":"good","gst_rate_bps":1800,"price_mode":"inclusive","qty":1,"price":11800,"discount_paise":100}]}"""
        val calculation = """{"registration":"regular","place_of_supply":"27","total_paise":11400,"goods_taxable_paise":9700,"service_taxable_paise":0,"cgst_paise":0,"sgst_paise":0,"igst_paise":1746,"round_off_paise":-46,"lines":[{"product_id":"tea-1","kind":"good","quantity_milli":1000,"taxable_paise":9700,"cgst_paise":0,"sgst_paise":0,"igst_paise":1746}]}"""

        PosDb.switchCatalogScope(app, scope)
        val database = PosDb.get(app)
        val dao = database.dao()
        dao.upsertProducts(listOf(ProductEntity("tea-1", "Tea", 11_800, 1_500L, "good", "0902", 1_800, "PCS")))
        dao.upsertLocalFifoLots(listOf(LocalFifoLotEntity(scope, 17, "tea-1", null, 2_500, 6_250, "2026-12-15T00:00:00Z")))
        dao.mergeLocalLedgerAccounts(scope,
            listOf("1000" to "asset", "1100" to "asset", "1200" to "asset", "2120" to "liability", "4000" to "income", "5000" to "expense", "5900" to "expense")
                .map { (code, type) -> LocalLedgerAccountEntity(scope, code, "Account $code", type) },
        )
        dao.insertLocalSaleDocument(
            LocalSaleDocumentEntity(scope, clientRef, date, "INV/26-27/${identity.deviceId.take(8)}", 11_400, "split", null, source, calculation, createdAt, identity.deviceId, 1),
        )
        dao.insertLocalSaleOutbox(LocalSaleVerificationOutboxEntity(scope, clientRef, date, createdAt))
        dao.insertLocalSaleFifoAllocations(listOf(LocalSaleFifoAllocationEntity(scope, clientRef, 0, 0, 17, 1_000, 2_500)))
        val journal = listOf(
            "1000" to (5_000L to 0L), "1100" to (6_400L to 0L), "4000" to (0L to 9_700L),
            "2120" to (0L to 1_746L), "5900" to (46L to 0L), "5000" to (2_500L to 0L), "1200" to (0L to 2_500L),
        )
        database.withTransaction {
            dao.insertLocalLedgerLines(journal.mapIndexed { index, (account, amounts) ->
                LocalLedgerLineEntity(scope, clientRef, index, account, amounts.first, amounts.second)
            })
            dao.insertLocalLedgerVoucher(LocalLedgerVoucherEntity(scope, clientRef, "sale", "INV/26-27/0001", "Offline sale", date, 13_946, journal.size, createdAt))
        }

        val result = LocalSaleVerificationWorker(
            app,
            workerParameters(input(scope, date, cutoff)),
        ).doWork()

        assertEquals("Success", result.javaClass.simpleName)
        val verified = dao.localSaleVerificationDay(scope, date, cutoff).single()
        assertEquals("verified", verified.status)
        assertEquals(null, verified.lastErrorCode)
        assertNotNull(verified.verifiedAtMillis)
        assertEquals(1, verified.attemptCount)

        val secondRef = "android-worker-late-${UUID.randomUUID()}"
        val secondCreatedAt = java.time.Instant.parse("2026-12-15T12:30:00Z").toEpochMilli()
        dao.insertLocalSaleDocument(
            LocalSaleDocumentEntity(scope, secondRef, date, "INV/26-27/${identity.deviceId.take(8)}-2", 11_400, "split", null, source, calculation, secondCreatedAt, identity.deviceId, 2),
        )
        dao.insertLocalSaleOutbox(LocalSaleVerificationOutboxEntity(scope, secondRef, date, secondCreatedAt))
        dao.insertLocalSaleFifoAllocations(listOf(LocalSaleFifoAllocationEntity(scope, secondRef, 0, 0, 17, 1_000, 2_500)))
        database.withTransaction {
            dao.insertLocalLedgerLines(journal.mapIndexed { index, (account, amounts) ->
                LocalLedgerLineEntity(scope, secondRef, index, account, amounts.first, amounts.second)
            })
            dao.insertLocalLedgerVoucher(LocalLedgerVoucherEntity(scope, secondRef, "sale", "INV/26-27/0002", "Offline sale", date, 13_946, journal.size, secondCreatedAt))
        }
        val midnightCutoff = LocalDate.parse(date).plusDays(1).atStartOfDay(ZoneId.of("Asia/Kolkata")).toInstant().toEpochMilli()
        val dayCloseResult = LocalSaleVerificationWorker(app, workerParameters(input(scope, date, midnightCutoff))).doWork()
        assertEquals("Success", dayCloseResult.javaClass.simpleName)
        val dayCloseRows = dao.localSaleVerificationDay(scope, date, midnightCutoff)
        assertEquals(2, dayCloseRows.size)
        assertTrue(dayCloseRows.all { it.status == "verified" })

        val mismatchDate = "2026-12-16"
        val mismatchCutoff = LocalDate.parse(mismatchDate).atTime(16, 0).atZone(ZoneId.of("Asia/Kolkata")).toInstant().toEpochMilli()
        val mismatchCreatedAt = java.time.Instant.parse("2026-12-16T04:30:00Z").toEpochMilli()
        val mismatchRef = "android-worker-mismatch-${UUID.randomUUID()}"
        val mismatchedCalculation = JSONObject(calculation).put("total_paise", 11_401).toString()
        dao.insertLocalSaleDocument(
            LocalSaleDocumentEntity(scope, mismatchRef, mismatchDate, "INV/26-27/${identity.deviceId.take(8)}-3", 11_400, "split", null, source, mismatchedCalculation, mismatchCreatedAt, identity.deviceId, 3),
        )
        dao.insertLocalSaleOutbox(LocalSaleVerificationOutboxEntity(scope, mismatchRef, mismatchDate, mismatchCreatedAt))
        dao.insertLocalSaleFifoAllocations(listOf(LocalSaleFifoAllocationEntity(scope, mismatchRef, 0, 0, 17, 1_000, 2_500)))
        database.withTransaction {
            dao.insertLocalLedgerLines(journal.mapIndexed { index, (account, amounts) ->
                LocalLedgerLineEntity(scope, mismatchRef, index, account, amounts.first, amounts.second)
            })
            dao.insertLocalLedgerVoucher(LocalLedgerVoucherEntity(scope, mismatchRef, "sale", "INV/26-27/0003", "Offline sale", mismatchDate, 13_946, journal.size, mismatchCreatedAt))
        }
        val mismatchResult = LocalSaleVerificationWorker(app, workerParameters(input(scope, mismatchDate, mismatchCutoff))).doWork()
        assertEquals("Success", mismatchResult.javaClass.simpleName)
        val mismatchRow = dao.localSaleVerificationDay(scope, mismatchDate, mismatchCutoff).single()
        assertEquals("mismatch", mismatchRow.status)
        assertTrue(mismatchRow.lastErrorCode.orEmpty().contains("total_paise"))
        assertEquals(null, mismatchRow.verifiedAtMillis)
    }

    private fun successfulResponse(request: JSONObject): String {
        val entries = request.getJSONArray("entries")
        val results = JSONArray()
        repeat(entries.length()) { index ->
            val ref = entries.getJSONObject(index).getString("client_ref")
            results.put(JSONObject()
                .put("client_ref", ref)
                .put("matches", true)
                .put("mismatches", JSONArray()))
        }
        return JSONObject()
            .put("batch_id", request.getString("batch_id"))
            .put("business_date", request.getString("business_date"))
            .put("verified_count", entries.length())
            .put("results", results)
            .toString()
    }

    private fun installAdminSession(companyId: String, token: String = "verification-test-token") {
        val session = SessionAuthPolicy.Session(
            token = token,
            userId = 1,
            username = "verification-test",
            role = "admin",
            displayName = "Verification Test",
            companyId = companyId,
        )
        val setter = PosApi::class.java.getDeclaredMethod("setActiveSession", SessionAuthPolicy.Session::class.java)
        setter.isAccessible = true
        setter.invoke(PosApi, session)
    }

    private fun input(scope: String, businessDate: String, cutoffMillis: Long) = Data.Builder()
        .putString("scope", scope)
        .putString("business_date", businessDate)
        .putLong("cutoff_millis", cutoffMillis)
        .putLong("checkpoint_millis", cutoffMillis)
        .build()

    private fun workerParameters(input: Data): WorkerParameters {
        val serialExecutor = object : SerialExecutor {
            override fun execute(command: Runnable) = command.run()
            override fun hasPendingTasks(): Boolean = false
        }
        val taskExecutor = object : TaskExecutor {
            override fun getMainThreadExecutor(): Executor = Executor { it.run() }
            override fun getSerialTaskExecutor(): SerialExecutor = serialExecutor
            override fun getTaskCoroutineDispatcher() = Dispatchers.IO
        }
        val progressUpdater = ProgressUpdater { _, _, _ -> immediateVoidFuture() }
        val foregroundUpdater = ForegroundUpdater { _, _, _ -> immediateVoidFuture() }
        return WorkerParameters(
            UUID.randomUUID(), input, emptyList(), WorkerParameters.RuntimeExtras(), 0, 0,
            Executor { it.run() }, taskExecutor, WorkerFactory.getDefaultWorkerFactory(),
            progressUpdater, foregroundUpdater,
        )
    }

    private fun ensureWorkManager(context: android.content.Context) {
        runCatching { WorkManager.getInstance(context) }.getOrElse {
            WorkManager.initialize(context, Configuration.Builder().build())
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun immediateVoidFuture(): ListenableFuture<Void> = Futures.immediateVoidFuture() as ListenableFuture<Void>
}

internal object MemoryAndroidKeyStoreEntries {
    data class Entry(val privateKey: java.security.PrivateKey, val certificate: Certificate)
    val entries = mutableMapOf<String, Entry>()

    fun provision(pair: KeyPair) {
        entries["hisab.offline-verification.p256.v1"] = Entry(pair.private, MemoryPublicKeyCertificate(pair.public))
    }
}

class MemoryAndroidKeyStoreProvider : Provider(
    "AndroidKeyStore",
    1.0,
    "Robolectric-only in-memory provider for the offline signing-flow test",
) {
    init {
        put("KeyStore.AndroidKeyStore", MemoryAndroidKeyStoreSpi::class.java.name)
        put("KeyPairGenerator.EC", MemoryAndroidKeyPairGenerator::class.java.name)
    }
}

class MemoryAndroidKeyStoreSpi : KeyStoreSpi() {
    override fun engineGetKey(alias: String, password: CharArray?): Key? =
        MemoryAndroidKeyStoreEntries.entries[alias]?.privateKey
    override fun engineGetCertificateChain(alias: String): Array<Certificate>? =
        engineGetCertificate(alias)?.let { arrayOf(it) }
    override fun engineGetCertificate(alias: String): Certificate? =
        MemoryAndroidKeyStoreEntries.entries[alias]?.certificate
    override fun engineGetCreationDate(alias: String): Date? =
        if (engineContainsAlias(alias)) Date(0) else null
    override fun engineSetKeyEntry(alias: String, key: Key, password: CharArray?, chain: Array<out Certificate>?) {
        val privateKey = key as? java.security.PrivateKey ?: throw IllegalArgumentException("private key required")
        val certificate = chain?.firstOrNull() ?: throw IllegalArgumentException("certificate required")
        MemoryAndroidKeyStoreEntries.entries[alias] = MemoryAndroidKeyStoreEntries.Entry(privateKey, certificate)
    }
    override fun engineSetKeyEntry(alias: String, key: ByteArray, chain: Array<out Certificate>?) =
        throw UnsupportedOperationException()
    override fun engineSetCertificateEntry(alias: String, cert: Certificate) = throw UnsupportedOperationException()
    override fun engineDeleteEntry(alias: String) { MemoryAndroidKeyStoreEntries.entries.remove(alias) }
    override fun engineAliases(): Enumeration<String> = Collections.enumeration(MemoryAndroidKeyStoreEntries.entries.keys.toList())
    override fun engineContainsAlias(alias: String): Boolean = MemoryAndroidKeyStoreEntries.entries.containsKey(alias)
    override fun engineSize(): Int = MemoryAndroidKeyStoreEntries.entries.size
    override fun engineIsKeyEntry(alias: String): Boolean = engineContainsAlias(alias)
    override fun engineIsCertificateEntry(alias: String): Boolean = false
    override fun engineGetCertificateAlias(cert: Certificate): String? =
        MemoryAndroidKeyStoreEntries.entries.entries.firstOrNull { it.value.certificate == cert }?.key
    override fun engineStore(stream: OutputStream?, password: CharArray?) = Unit
    override fun engineLoad(stream: InputStream?, password: CharArray?) = Unit
}

class MemoryAndroidKeyPairGenerator : java.security.KeyPairGeneratorSpi() {
    private var random: SecureRandom = SecureRandom()

    override fun initialize(keysize: Int, random: SecureRandom?) {
        this.random = random ?: SecureRandom()
    }

    override fun initialize(params: AlgorithmParameterSpec?, random: SecureRandom?) {
        this.random = random ?: SecureRandom()
    }

    override fun generateKeyPair(): KeyPair {
        return MemoryAndroidKeyStoreEntries.entries["hisab.offline-verification.p256.v1"]
            ?.let { KeyPair(it.certificate.publicKey, it.privateKey) }
            ?: error("Test EC key was not provisioned")
    }
}

class MemoryPublicKeyCertificate(private val key: java.security.PublicKey) : Certificate("X.509") {
    override fun getEncoded(): ByteArray = key.encoded
    override fun verify(key: java.security.PublicKey) = Unit
    override fun verify(key: java.security.PublicKey, sigProvider: String) = Unit
    override fun toString(): String = "Robolectric test certificate"
    override fun getPublicKey(): java.security.PublicKey = key
}
