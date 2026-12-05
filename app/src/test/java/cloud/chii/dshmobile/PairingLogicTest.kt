package cloud.chii.dshmobile

import cloud.chii.dshmobile.data.CookieCodec
import cloud.chii.dshmobile.data.GatewayMode
import cloud.chii.dshmobile.data.PairErrorClassifier
import cloud.chii.dshmobile.data.Pairing
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** T4.1/T4.2 纯逻辑单测：URL 规范化、Cookie 序列化/还原、模式识别、错误分型。 */
class PairingLogicTest {

    // ---- URL 规范化 ----

    @Test
    fun normalizeOrigin_keepsDefaultPortOmitted() {
        assertEquals("http://127.0.0.1:3080", Pairing.normalizeOrigin("http://127.0.0.1:3080/?t=abc"))
        assertEquals("http://127.0.0.1:3080", Pairing.normalizeOrigin("http://127.0.0.1:3080/"))
        assertEquals("https://dsh.example.com", Pairing.normalizeOrigin("https://dsh.example.com/some/path?x=1"))
        assertEquals("http://192.168.1.5:3080", Pairing.normalizeOrigin("  http://192.168.1.5:3080  "))
    }

    @Test
    fun normalizeOrigin_keepsNonDefaultPort() {
        assertEquals("https://dsh.example.com:8443", Pairing.normalizeOrigin("https://dsh.example.com:8443/?t=x"))
    }

    @Test
    fun normalizeOrigin_rejectsInvalid() {
        assertNull(Pairing.normalizeOrigin("127.0.0.1:3080/?t=x")) // 无 scheme
        assertNull(Pairing.normalizeOrigin("ftp://127.0.0.1"))
        assertNull(Pairing.normalizeOrigin(""))
    }

    // ---- 启动令牌提取 ----

    @Test
    fun extractLaunchToken_fromFullUrl() {
        assertEquals("abc.def", Pairing.extractLaunchToken("http://127.0.0.1:3080/?t=abc.def"))
        assertEquals("t1", Pairing.extractLaunchToken("http://host/a?b=2&t=t1"))
        assertNull(Pairing.extractLaunchToken("http://127.0.0.1:3080/"))
        assertNull(Pairing.extractLaunchToken("http://127.0.0.1:3080/?x=1"))
    }

    @Test
    fun launchUrl_encodesToken() {
        assertEquals("http://h:1/?t=a%2Bb", Pairing.launchUrl("http://h:1", "a+b"))
    }

    // ---- 模式识别 ----

    @Test
    fun detectMode_dgTokenMeansGateway() {
        assertEquals(
            GatewayMode.GATEWAY,
            Pairing.detectMode(listOf("dg_token=xyz; Path=/; Max-Age=31536000; HttpOnly")),
        )
    }

    @Test
    fun detectMode_dshAuthMeansDirect() {
        assertEquals(
            GatewayMode.DIRECT,
            Pairing.detectMode(listOf("dsh-auth-abcd=v2.sig; Max-Age=2592000; Path=/; HttpOnly; SameSite=Strict")),
        )
    }

    @Test
    fun detectMode_noneMeansNull() {
        assertNull(Pairing.detectMode(listOf("other=1")))
        assertNull(Pairing.detectMode(emptyList()))
    }

    @Test
    fun detectMode_gatewayWinsWhenBothPresent() {
        assertEquals(
            GatewayMode.GATEWAY,
            Pairing.detectMode(listOf("dsh-auth-x=1", "dg_token=g1")),
        )
    }

    // ---- Cookie 合并/序列化还原 ----

    private val origin = "http://127.0.0.1:3080/".toHttpUrlOrNull()!!
    private val dgCookie = "dg_token=tok1; Path=/; Max-Age=31536000"
    private val authCookie = "dsh-auth-abc=v2.payload.sig; Path=/; Max-Age=2592000"

    @Test
    fun merge_replacesSameNameKeepsOthers() {
        val merged = CookieCodec.merge(origin, listOf(dgCookie), listOf("dg_token=tok2; Path=/; Max-Age=31536000"), nowMs = 0)
        assertEquals(1, merged.size)
        assertTrue(merged.single().contains("dg_token=tok2"))
    }

    @Test
    fun merge_dropsExpiredIncomingButKeepsLiveExisting() {
        val expired = "dg_token=old; Path=/; Expires=Thu, 01 Jan 1970 00:00:00 GMT"
        val merged = CookieCodec.merge(origin, listOf(authCookie), listOf(expired), nowMs = 1_000)
        assertEquals(listOf(authCookie), merged)
    }

    @Test
    fun serializeRoundTrip_preservesHostToHeaders() {
        val map = mapOf("127.0.0.1" to listOf(dgCookie, authCookie), "dsh.example.com" to listOf(authCookie))
        val back = CookieCodec.deserialize(CookieCodec.serialize(map))
        assertEquals(map, back)
    }

    @Test
    fun deserialize_toleratesGarbage() {
        assertTrue(CookieCodec.deserialize("not-json").isEmpty())
    }

    // ---- 错误分型（T4.2） ----

    @Test
    fun classify_403_trustedHost() {
        val msg = PairErrorClassifier.userMessage(cloud.chii.dshmobile.data.GatewayException("pair/403", "HTTP 403"))
        assertTrue(msg.contains("--trusted-host"))
    }

    @Test
    fun classify_token_invalid() {
        val msg = PairErrorClassifier.userMessage(cloud.chii.dshmobile.data.GatewayException("pair/token", "未收到任何配对 Cookie"))
        assertTrue(msg.contains("启动令牌"))
    }

    @Test
    fun classify_tls() {
        val msg = PairErrorClassifier.userMessage(javax.net.ssl.SSLHandshakeException("cert"))
        assertTrue(msg.contains("证书不受信任"))
    }

    @Test
    fun classify_timeout_and_unreachable() {
        assertTrue(PairErrorClassifier.userMessage(java.net.SocketTimeoutException("t")).contains("连不上"))
        assertTrue(PairErrorClassifier.userMessage(java.net.ConnectException("refused")).contains("连不上"))
        assertTrue(PairErrorClassifier.userMessage(java.net.UnknownHostException("h")).contains("连不上"))
    }

    // ---- CookieJar 行为（SharedPreferences 用内存 map 桩替代） ----

    @Test
    fun cookieStore_saveLoadAndPersistRoundTrip() {
        val backing = mutableMapOf<String, String>()
        val prefs = FakePrefs(backing)
        val store = cloud.chii.dshmobile.data.DshCookieStore(prefs)
        val c = okhttp3.Cookie.parse(origin, authCookie)!!
        store.saveFromResponse(origin, listOf(c))
        // 持久化：新建实例读同一 prefs 仍能取回
        val store2 = cloud.chii.dshmobile.data.DshCookieStore(FakePrefs(backing))
        val loaded = store2.loadForRequest(origin)
        assertEquals(1, loaded.size)
        assertEquals("dsh-auth-abc", loaded[0].name)
        assertEquals("v2.payload.sig", loaded[0].value)
        assertFalse(store2.hasCookies("https://other.example.com"))
        assertTrue(store2.hasCookies("http://127.0.0.1:3080/?t=x"))
    }

    /** androidx SharedPreferences 的最小桩（单测 JVM 环境）。 */
    private class FakePrefs(val backing: MutableMap<String, String>) : android.content.SharedPreferences {
        override fun getString(key: String?, defValue: String?) = backing[key] ?: defValue
        override fun edit(): android.content.SharedPreferences.Editor = object : android.content.SharedPreferences.Editor {
            override fun putString(key: String, value: String?): android.content.SharedPreferences.Editor {
                if (value == null) backing.remove(key) else backing[key] = value
                return this
            }
            override fun apply() {}
            override fun remove(key: String): android.content.SharedPreferences.Editor { backing.remove(key); return this }
            override fun clear(): android.content.SharedPreferences.Editor { backing.clear(); return this }
            override fun commit() = true
            override fun putStringSet(key: String?, values: MutableSet<String>?) = throw UnsupportedOperationException()
            override fun putInt(key: String?, value: Int) = throw UnsupportedOperationException()
            override fun putLong(key: String?, value: Long) = throw UnsupportedOperationException()
            override fun putFloat(key: String?, value: Float) = throw UnsupportedOperationException()
            override fun putBoolean(key: String?, value: Boolean) = throw UnsupportedOperationException()
        }
        override fun getAll() = backing
        override fun getStringSet(key: String?, defValues: MutableSet<String>?) = defValues
        override fun getInt(key: String?, defValue: Int) = defValue
        override fun getLong(key: String?, defValue: Long) = defValue
        override fun getFloat(key: String?, defValue: Float) = defValue
        override fun getBoolean(key: String?, defValue: Boolean) = defValue
        override fun contains(key: String?) = backing.containsKey(key)
        override fun registerOnSharedPreferenceChangeListener(l: android.content.SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(l: android.content.SharedPreferences.OnSharedPreferenceChangeListener?) {}
    }
}
