package com.duiye.reader

import com.duiye.reader.ai.AiConfig
import com.duiye.reader.ai.AiException
import com.duiye.reader.ai.DeepSeek
import com.duiye.reader.ai.WordPrompt
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.net.InetSocketAddress

/** 用本机假服务端检验请求格式、流式解析和出错时的提示。 */
class DeepSeekTest {
    private val bodies = ArrayList<String>()
    private val auth = ArrayList<String?>()
    private var handler: (HttpExchange, String) -> Unit = { _, _ -> }
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { x ->
            val b = x.requestBody.readBytes().decodeToString()
            bodies.add(b)
            auth.add(x.requestHeaders.getFirst("Authorization"))
            handler(x, b)
            x.close()
        }
        start()
    }
    private fun api(model: String = "", key: String = "sk-test") = DeepSeek { AiConfig("http://127.0.0.1:${server.address.port}/", key, model) }

    @After fun stop() = server.stop(0)

    private fun HttpExchange.reply(code: Int, text: String) {
        val b = text.toByteArray()
        sendResponseHeaders(code, b.size.toLong())
        responseBody.write(b)
    }

    private fun HttpExchange.sse(vararg parts: String) {
        responseHeaders.add("Content-Type", "text/event-stream")
        sendResponseHeaders(200, 0)
        responseBody.bufferedWriter().use { w ->
            w.write(": keep-alive\n\n")
            w.write("data: {\"choices\":[{\"index\":0,\"delta\":{\"role\":\"assistant\",\"content\":\"\"}}]}\n\n")
            for (p in parts) { w.write("data: {\"choices\":[{\"index\":0,\"delta\":{\"content\":\"${p.replace("\n", "\\n")}\"}}]}\n\n"); w.flush() }
            w.write("data: {\"choices\":[],\"usage\":{\"total_tokens\":9}}\n\ndata: [DONE]\n\n")
        }
    }

    @Test
    fun streamsAndParses() = runBlocking {
        handler = { x, _ -> x.sse("【音标】shabby /ˈʃæbi/\n【词", "义】adj. 破旧的，寒酸的\n【句中】形容沙发又旧又破", "，衬出两人的拮据。\n【易混】无") }
        val out = api().stream("sys", "user \"q\"").toList()
        assertTrue(out.size >= 3)
        assertEquals("Bearer sk-test", auth.single())
        assertTrue(bodies.single().contains("\"stream\":true") && bodies.single().contains("\"model\":\"deepseek-flash\"") && bodies.single().contains("\"thinking\":{\"type\":\"disabled\"}"))
        val a = WordPrompt.parse(out.last())
        assertEquals("shabby", a.headword)
        assertEquals("/ˈʃæbi/", a.phonetic)
        assertEquals(listOf("adj. 破旧的，寒酸的"), a.senses)
        assertTrue(a.inContext.endsWith("拮据。"))
        assertEquals("没有易混点就不显示", "", a.confusion)
        // 中途的半截标题不应露出来
        assertTrue(WordPrompt.parse(out.first()).senses.isEmpty())
    }

    @Test
    fun picksAnotherModelWhenDefaultIsGone() = runBlocking {
        handler = { x, b ->
            when {
                x.requestURI.path == "/models" -> x.reply(200, "{\"data\":[{\"id\":\"deepseek-v9-pro\"},{\"id\":\"deepseek-v9-flash\"}]}")
                "v9-flash" in b -> x.sse("【句中】好")
                else -> x.reply(400, "{\"error\":{\"message\":\"Model Not Exist\"}}")
            }
        }
        val api = api()
        assertEquals("【句中】好", api.stream("s", "u").toList().last())
        assertEquals("deepseek-v9-flash", api.currentModel)
    }

    @Test
    fun dropsUnknownField() = runBlocking {
        handler = { x, b -> if ("thinking" in b) x.reply(400, "{\"error\":{\"message\":\"unknown field thinking\"}}") else x.sse("ok") }
        assertEquals("ok", api("other-model").stream("s", "u").toList().last())
    }

    @Test
    fun errorsAreExplained() = runBlocking {
        fun message(code: Int): String {
            handler = { x, _ -> x.reply(code, "{}") }
            return runCatching { runBlocking { api().stream("s", "u").toList() } }.exceptionOrNull().let { assertTrue(it is AiException); it!!.message!! }
        }
        assertTrue("Key" in message(401))
        assertTrue("余额" in message(402))
        assertTrue("频繁" in message(429))
        assertTrue("繁忙" in message(503))
        assertTrue("Key" in runCatching { runBlocking { api(key = "").stream("s", "u").toList() } }.exceptionOrNull()!!.message!!)
    }

    @Test
    fun wrongAddressIsExplained() = runBlocking {
        for (page in listOf("<html>hello</html>", "{}", "data: {}", "[]", "{\"data\":1}")) {
            handler = { x, _ -> x.reply(200, page) }
            val e = runCatching { runBlocking { api().models() } }.exceptionOrNull()
            assertTrue("$page -> $e", e is AiException && "地址" in e.message!!)
        }
    }
}
