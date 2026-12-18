package app.tvremote.protocol

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.concurrent.TimeUnit

class EndToEndTest {
    private val tv = FakeTv()
    private val scope = CoroutineScope(Job())

    @After
    fun tearDown() {
        scope.cancel()
        tv.close()
    }

    private fun pair(identity: ClientIdentity) = runBlocking {
        PairingSession("127.0.0.1", tv.pairingPort, identity, clientName = "Test Phone").use { session ->
            session.begin()
            session.submitCode(tv.shownCode.get(5, TimeUnit.SECONDS))
        }
    }

    private fun client(
        identity: ClientIdentity,
        pin: String? = null,
        learned: (String) -> Unit = {},
    ) = RemoteClient(
        host = "127.0.0.1",
        port = tv.remotePort,
        identity = identity,
        clientModel = "Pixel Test",
        clientVendor = "Google",
        appVersion = "1.0.0",
        pinnedFingerprint = pin,
        onFingerprintLearned = learned,
        parentScope = scope,
        log = { System.err.println("client: $it") },
    )

    @Test
    fun `pairing with the code shown on the tv succeeds`() {
        val identity = ClientIdentity.generate("phone")
        pair(identity)
        assertTrue(tv.isPaired(identity.certificate))
    }

    @Test
    fun `a mistyped code is caught locally and can be corrected`(): Unit = runBlocking {
        val identity = ClientIdentity.generate("phone")
        PairingSession("127.0.0.1", tv.pairingPort, identity, clientName = "Test Phone").use { session ->
            session.begin()
            val code = tv.shownCode.get(5, TimeUnit.SECONDS)
            val typo = "%02X".format((code.substring(0, 2).toInt(16) + 1) and 0xFF) + code.substring(2)
            try {
                session.submitCode(typo)
                fail("typo must be rejected")
            } catch (_: InvalidPairingCodeException) {
            }
            assertFalse(tv.isPaired(identity.certificate))
            session.submitCode(code.lowercase())
        }
        assertTrue(tv.isPaired(identity.certificate))
    }

    @Test
    fun `a secret rejected by the tv is reported`(): Unit = runBlocking {
        tv.rejectSecret = true
        val identity = ClientIdentity.generate("phone")
        PairingSession("127.0.0.1", tv.pairingPort, identity, clientName = "Test Phone").use { session ->
            session.begin()
            try {
                session.submitCode(tv.shownCode.get(5, TimeUnit.SECONDS))
                fail("expected rejection")
            } catch (e: PairingRejectedException) {
                assertEquals(PairingProtocol.STATUS_BAD_SECRET, e.status)
            }
        }
    }

    @Test
    fun `paired client connects, answers the tv and sends keys`(): Unit = runBlocking {
        val identity = ClientIdentity.generate("phone")
        pair(identity)
        var learnedPin: String? = null
        val remote = client(identity, learned = { learnedPin = it })
        val keyboardRequest = scope.async(start = CoroutineStart.UNDISPATCHED) { remote.keyboardRequests.first() }
        val keyboardDismissal = scope.async(start = CoroutineStart.UNDISPATCHED) { remote.keyboardDismissals.first() }
        remote.start()

        withTimeout(10_000) { remote.state.first { it == ConnectionState.Connected } }

        val configure = tv.nextRemoteMessage().message(RemoteProtocol.FIELD_CONFIGURE)!!
        assertEquals(RemoteProtocol.SUPPORTED_FEATURES and 622, configure.int(1))
        assertEquals("Pixel Test", configure.message(2)!!.string(1))
        assertTrue(tv.nextRemoteMessage().has(RemoteProtocol.FIELD_SET_ACTIVE))
        val ping = tv.nextRemoteMessage().message(RemoteProtocol.FIELD_PING_RESPONSE)!!
        assertEquals(5, ping.int(1))

        val state = withTimeout(5_000) { remote.tvState.first { it.currentApp != null && it.volume != null } }
        assertEquals(true, state.powerOn)
        assertEquals(VolumeInfo(level = 25, max = 100, muted = false), state.volume)
        assertEquals("com.netflix.ninja", state.currentApp)
        assertEquals("FakeTV 4K", state.model)
        assertEquals(PinningTrustManager.fingerprint(tv.identity.certificate), learnedPin)

        // Keys are delivered in order, including long presses.
        assertTrue(remote.sendKey(TvKey.DPAD_UP))
        assertTrue(remote.sendKey(TvKey.DPAD_CENTER, KeyDirection.START_LONG))
        assertTrue(remote.sendKey(TvKey.DPAD_CENTER, KeyDirection.END_LONG))
        assertTrue(remote.launchAppLink("https://www.youtube.com"))
        val up = tv.nextRemoteMessage().message(RemoteProtocol.FIELD_KEY_INJECT)!!
        assertEquals(TvKey.DPAD_UP to KeyDirection.SHORT.wireValue, up.int(1) to up.int(2))
        val start = tv.nextRemoteMessage().message(RemoteProtocol.FIELD_KEY_INJECT)!!
        assertEquals(TvKey.DPAD_CENTER to KeyDirection.START_LONG.wireValue, start.int(1) to start.int(2))
        val end = tv.nextRemoteMessage().message(RemoteProtocol.FIELD_KEY_INJECT)!!
        assertEquals(TvKey.DPAD_CENTER to KeyDirection.END_LONG.wireValue, end.int(1) to end.int(2))
        val link = tv.nextRemoteMessage().message(RemoteProtocol.FIELD_APP_LINK_LAUNCH)!!
        assertEquals("https://www.youtube.com", link.string(1))

        // Text goes to the focused field, with the counters the TV announced for it.
        assertTrue(remote.sendText("Tatort"))
        val edit = tv.nextRemoteMessage().message(RemoteProtocol.FIELD_IME_BATCH_EDIT)!!
        assertEquals(FakeTv.IME_COUNTER, edit.int(1))
        assertEquals(FakeTv.FIELD_COUNTER, edit.int(2))
        val info = edit.messages(3).single()
        assertEquals(1, info.int(1))
        val field = info.message(2)!!
        assertEquals(listOf(6, 6, "Tatort"), listOf(field.int(1), field.int(2), field.string(3)))

        // The TV asked for a keyboard and told what its field contains.
        assertEquals(ImeField("Ta", 2, 2, "Suche"), withTimeout(5_000) { keyboardRequest.await() })

        // Live typing: the TV inserts every edit, so after each keystroke its field must show exactly
        // what the phone shows (this caught "i" + "im" + "imx" ending up as "iimimx").
        tv.fieldText = "Ta"
        var shown = "Ta"
        for (next in listOf("Tat", "Tato", "Tat", "Taxort", "Taxort 👍", "Taxort", "T", "", "imx")) {
            assertTrue(remote.typeLive(shown, next))
            shown = next
            withTimeout(5_000) { while (tv.fieldText != next) delay(10) }
        }
        assertEquals("imx", remote.imeField.value?.value)

        // Another app comes to the front: no text field any more, the phone keyboard can close.
        remote.launchApp(AppLinks.launchCandidates("com.example.other")[1], attemptTimeoutMs = 2_000)
        withTimeout(5_000) { keyboardDismissal.await() }
        assertEquals(null, remote.imeField.value)

        remote.stop()
        assertEquals(ConnectionState.Disconnected, remote.state.value)
        assertFalse(remote.sendKey(TvKey.DPAD_UP))
    }

    @Test
    fun `an app the market link cannot start is started with the next method`(): Unit = runBlocking {
        val identity = ClientIdentity.generate("phone")
        pair(identity)
        val remote = client(identity)
        remote.start()
        withTimeout(10_000) { remote.tvState.first { it.currentApp == "com.netflix.ninja" } }

        val worked = remote.launchApp("com.ottplay.ottplay", attemptTimeoutMs = 500)

        val leanback = AppLinks.launchCandidates("com.ottplay.ottplay")[1]
        assertEquals(LaunchResult.Started(leanback), worked)
        assertEquals("com.ottplay.ottplay", remote.tvState.value.currentApp)
        // A method that worked once is used directly next time.
        assertEquals(worked, remote.launchApp(leanback, attemptTimeoutMs = 500))
        remote.stop()
    }

    @Test
    fun `a tv without app link support is not sent links`(): Unit = runBlocking {
        tv.announcedFeatures = 0x7F // everything but APP_LINK (512)
        val identity = ClientIdentity.generate("phone")
        pair(identity)
        val remote = client(identity)
        remote.start()
        withTimeout(10_000) { remote.state.first { it == ConnectionState.Connected } }
        withTimeout(10_000) { remote.tvState.first { it.tvFeatures != null } }
        assertFalse(remote.tvState.value.supports(RemoteProtocol.FEATURE_APP_LINK))
        assertEquals(LaunchResult.Unsupported, remote.launchApp("com.ottplay.ottplay"))
        assertEquals(ConnectionState.Connected, remote.state.value)
        remote.stop()
    }

    @Test
    fun `a link the tv answers by dropping the connection stops further attempts`(): Unit = runBlocking {
        tv.dropOnAppLink = true
        val identity = ClientIdentity.generate("phone")
        pair(identity)
        val remote = client(identity)
        remote.start()
        withTimeout(10_000) { remote.tvState.first { it.currentApp == "com.netflix.ninja" } }
        assertEquals(LaunchResult.Rejected, remote.launchApp("com.ottplay.ottplay", attemptTimeoutMs = 2_000))
        assertEquals(1, tv.appLinksReceived)
        remote.stop()
    }

    @Test
    fun `a tv that answers with the store page gets no further attempts`(): Unit = runBlocking {
        tv.marketOpensStore = true
        val identity = ClientIdentity.generate("phone")
        pair(identity)
        val remote = client(identity)
        remote.start()
        withTimeout(10_000) { remote.tvState.first { it.currentApp == "com.netflix.ninja" } }
        assertEquals(LaunchResult.StoreOpened, remote.launchApp("com.ottplay.ottplay", attemptTimeoutMs = 2_000))
        assertEquals(1, tv.appLinksReceived)
        assertEquals(listOf(LaunchResult.StoreOpened), remote.lastLaunch.value.map { it.result })
        remote.stop()
    }

    @Test
    fun `pinned certificate is accepted on reconnect`(): Unit = runBlocking {
        val identity = ClientIdentity.generate("phone")
        pair(identity)
        val remote = client(identity, pin = PinningTrustManager.fingerprint(tv.identity.certificate))
        remote.start()
        withTimeout(10_000) { remote.state.first { it == ConnectionState.Connected } }
        remote.stop()
    }

    @Test
    fun `unpaired client is told to pair`(): Unit = runBlocking {
        val remote = client(ClientIdentity.generate("stranger"))
        remote.start()
        withTimeout(10_000) { remote.state.first { it == ConnectionState.NeedsPairing } }
    }

    @Test
    fun `changed tv certificate is detected`(): Unit = runBlocking {
        val identity = ClientIdentity.generate("phone")
        pair(identity)
        val remote = client(identity, pin = "00".repeat(32))
        remote.start()
        withTimeout(10_000) { remote.state.first { it == ConnectionState.CertificateChanged } }
    }

    @Test
    fun `unreachable tv keeps retrying with an error`(): Unit = runBlocking {
        val port = tv.remotePort
        tv.close()
        val remote = RemoteClient(
            "127.0.0.1", port, ClientIdentity.generate("phone"), "m", "v", "1", null, {}, scope,
        )
        remote.start()
        val state = withTimeout(10_000) {
            remote.state.first { it is ConnectionState.Connecting && it.lastError != null }
        } as ConnectionState.Connecting
        assertTrue(state.lastError is java.net.ConnectException)
        remote.stop()
    }
}
