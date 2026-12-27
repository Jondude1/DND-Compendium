package compendium.app

import compendium.app.ai.*
import kotlinx.serialization.json.*
import java.io.File
import java.net.ServerSocket
import kotlin.concurrent.thread
import kotlin.io.path.createTempDirectory
import kotlin.test.*

/** Answers from a script and remembers what it was asked. */
class ScriptedWeb(vararg replies: WebReply) : Web {
    private val left = ArrayDeque(replies.toList())
    val asked = ArrayList<WebRequest>()
    override fun send(request: WebRequest): WebReply { asked += request; return left.removeFirstOrNull() ?: WebReply(0, "", "no more replies") }
}

class PlainVault : KeyVault {
    val keys = HashMap<String, String>()
    override fun put(id: String, key: String) { keys[id] = key }
    override fun get(id: String) = keys[id]
    override fun forget(id: String) { keys.remove(id) }
}

fun claudeSays(text: String, stop: String = "end_turn") =
    WebReply(200, """{"content":[{"type":"thinking","thinking":""},{"type":"text","text":${JsonPrimitive(text)}}],"stop_reason":"$stop","usage":{"input_tokens":900,"output_tokens":40}}""")

fun serverSays(text: String) = WebReply(200, """{"choices":[{"message":{"role":"assistant","content":${JsonPrimitive(text)}},"finish_reason":"stop"}],"usage":{"prompt_tokens":500,"completion_tokens":20}}""")

class ModelsTest {
    private val vault = PlainVault()
    private val dir: File = createTempDirectory("ai").toFile()
    private val claude = Connection("c1", Kind.CLAUDE, "Claude", model = "claude-haiku-5-5")
    private val home = Connection("s1", Kind.SERVER, "Home", "http://192.168.1.20:11434/v1", "qwen3:8b")
    private val shape = buildJsonObject { put("type", "object") }

    private fun models(web: Web) = Models(dir, vault, web).apply { put(claude, "sk-test"); put(home, null) }
    private fun WebRequest.json() = Json.parseToJsonElement(body!!).jsonObject

    @Test fun `a Claude question carries the key, the version and the shape, and nothing Claude refuses`() {
        val web = ScriptedWeb(claudeSays("{\"choice\":2}"))
        val answer = models(web).ask("c1", "You are Tamsin.", "What now?", shape)
        assertEquals(Answer.Words("{\"choice\":2}", 900, 40), answer)
        val sent = web.asked.single()
        assertEquals("https://api.anthropic.com/v1/messages", sent.url)
        assertEquals("sk-test", sent.headers["x-api-key"])
        assertEquals("2026-10-21", sent.headers["anthropic-version"])
        val body = sent.json()
        assertEquals("claude-haiku-5-5", body["model"]!!.jsonPrimitive.content)
        assertEquals("You are Tamsin.", body["system"]!!.jsonPrimitive.content)
        assertEquals("json_schema", body["output_config"]!!.jsonObject["format"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("low", body["output_config"]!!.jsonObject["effort"]!!.jsonPrimitive.content)
        assertTrue(body["max_tokens"]!!.jsonPrimitive.int >= 2048, "thinking counts against the limit")
        for (gone in listOf("temperature", "top_p", "top_k", "thinking")) assertFalse(gone in body)
        assertEquals("user", body["messages"]!!.jsonArray.last().jsonObject["role"]!!.jsonPrimitive.content)
    }

    @Test fun `a server question goes to its own address in the chat format`() {
        val web = ScriptedWeb(serverSays("hello"))
        assertEquals(Answer.Words("hello", 500, 20), models(web).ask("s1", "Be brief.", "Hi", shape))
        val sent = web.asked.single()
        assertEquals("http://192.168.1.20:11434/v1/chat/completions", sent.url)
        assertNull(sent.headers["Authorization"])
        assertEquals(listOf("system", "user"), sent.json()["messages"]!!.jsonArray.map { it.jsonObject["role"]!!.jsonPrimitive.content })
        assertEquals("json_schema", sent.json()["response_format"]!!.jsonObject["type"]!!.jsonPrimitive.content)
    }

    @Test fun `when the shape or effort is refused it asks once more without them`() {
        val web = ScriptedWeb(WebReply(400, """{"type":"error","error":{"type":"invalid_request_error","message":"output_config.effort is not supported"}}"""), claudeSays("ok"))
        assertIs<Answer.Words>(models(web).ask("c1", "s", "p", shape))
        assertFalse("output_config" in web.asked[1].json())
    }

    @Test fun `a busy service is asked once more, a wrong key is not`() {
        val busy = ScriptedWeb(WebReply(529, """{"type":"error","error":{"type":"overloaded_error","message":"Overloaded"}}"""), claudeSays("ok"))
        assertIs<Answer.Words>(models(busy).ask("c1", "s", "p"))
        assertEquals(2, busy.asked.size)
        val wrong = ScriptedWeb(WebReply(401, """{"type":"error","error":{"type":"authentication_error","message":"invalid x-api-key"}}"""), claudeSays("ok"))
        val failed = assertIs<Answer.Failed>(models(wrong).ask("c1", "s", "p"))
        assertEquals(1, wrong.asked.size)
        assertTrue("key" in failed.why, failed.why)
        assertFalse("sk-test" in failed.why)
    }

    @Test fun `an answer that was cut off or refused is a failure, not words`() {
        for (stop in listOf("refusal", "max_tokens", "schema_enforcement_failed"))
            assertIs<Answer.Failed>(models(ScriptedWeb(claudeSays("{\"cho", stop))).ask("c1", "s", "p", shape), stop)
        assertIs<Answer.Failed>(models(ScriptedWeb(WebReply(200, "<html>login</html>"))).ask("s1", "s", "p"))
        assertIs<Answer.Failed>(models(ScriptedWeb()).ask("s1", "s", "p"))
        assertIs<Answer.Failed>(models(ScriptedWeb()).ask("nobody", "s", "p"))
    }

    @Test fun `a missing key says to add it again`() {
        val m = models(ScriptedWeb()); vault.keys.clear()
        assertTrue("again" in assertIs<Answer.Failed>(m.ask("c1", "s", "p")).why)
    }

    @Test fun `the models a connection offers are listed`() {
        val web = ScriptedWeb(WebReply(200, """{"data":[{"id":"claude-opus-5-6","display_name":"Claude Opus 5.6"},{"id":"claude-haiku-5-5","display_name":"Claude Haiku 5.5"}]}"""), WebReply(200, """{"object":"list","data":[{"id":"qwen3:8b"}]}"""))
        val m = models(web)
        assertEquals(listOf("claude-opus-5-6" to "Claude Opus 5.6", "claude-haiku-5-5" to "Claude Haiku 5.5"), m.offered(claude, "sk-test").getOrThrow())
        assertEquals(listOf("qwen3:8b" to "qwen3:8b"), m.offered(home, null).getOrThrow())
        assertTrue(web.asked[0].url.startsWith("https://api.anthropic.com/v1/models"))
        assertEquals("http://192.168.1.20:11434/v1/models", web.asked[1].url)
    }

    @Test fun `addresses are tidied, and plain http only works at home`() {
        assertEquals("http://192.168.1.20:11434/v1", tidyAddress(" 192.168.1.20:11434/ "))
        assertEquals("https://ai.example.com/v1", tidyAddress("https://ai.example.com/v1/"))
        assertEquals("https://ai.example.com/v1", tidyAddress("ai.example.com"))
        assertEquals("https://ai.example.com/v1", tidyAddress("https://ai.example.com/v1/chat/completions"))
        for (fine in listOf("http://10.0.2.2:8123/v1", "http://192.168.1.20/v1", "http://172.20.0.4/v1", "http://athena:11434/v1", "http://athena.local/v1", "http://100.101.102.103/v1", "http://box.tail1234.ts.net/v1", "https://ai.example.com/v1")) assertNull(addressProblem(fine), fine)
        for (bad in listOf("http://ai.example.com/v1", "http://8.8.8.8/v1", "http://172.32.0.1/v1", "http://192.168.1.20.evil.com/v1", "http://user:pass@192.168.1.20/v1", "ftp://192.168.1.20/v1", "http:///v1", "nonsense here")) assertNotNull(addressProblem(bad), bad)
    }

    @Test fun `connections are remembered without their keys`() {
        models(ScriptedWeb())
        val again = Models(dir, vault, ScriptedWeb())
        assertEquals(listOf(claude, home), again.connections)
        assertFalse(dir.walk().filter { it.isFile }.any { "sk-test" in it.readText() })
        again.forget("c1")
        assertEquals(listOf(home), Models(dir, vault, ScriptedWeb()).connections)
        assertTrue(vault.keys.isEmpty())
    }

    @Test fun `it counts what has been used`() {
        val m = models(ScriptedWeb(claudeSays("a"), serverSays("b")))
        m.ask("c1", "s", "p"); m.ask("s1", "s", "p")
        assertEquals(Used(2, 1400, 60), m.used)
    }

    /** One real request over a real socket. */
    @Test fun `the web part sends and reads real http, and does not follow redirects`() {
        ServerSocket(0).use { server ->
            val heard = StringBuilder()
            val t = thread {
                repeat(2) { n ->
                    server.accept().use { s ->
                        val input = s.getInputStream().bufferedReader()
                        var length = 0
                        while (true) { val line = input.readLine() ?: break; heard.appendLine(line); if (line.isEmpty()) break; if (line.startsWith("Content-Length:", true)) length = line.substringAfter(":").trim().toInt() }
                        repeat(length) { heard.append(input.read().toChar()) }
                        val body = "{\"ok\":\"é\"}".toByteArray()
                        val head = if (n == 0) "HTTP/1.1 200 OK\r\n" else "HTTP/1.1 302 Found\r\nLocation: http://example.com/\r\n"
                        s.getOutputStream().apply { write((head + "Content-Length: ${body.size}\r\nConnection: close\r\n\r\n").toByteArray()); write(body); flush() }
                    }
                }
            }
            val url = "http://127.0.0.1:${server.localPort}/v1/x"
            assertEquals(WebReply(200, "{\"ok\":\"é\"}"), PlainWeb().send(WebRequest(url, mapOf("x-api-key" to "k"), "{\"hi\":1}")))
            assertEquals(302, PlainWeb().send(WebRequest(url, emptyMap(), null)).status)
            t.join(5000)
            assertTrue("x-api-key: k" in heard && "{\"hi\":1}" in heard, heard.toString())
        }
        val dead = PlainWeb().send(WebRequest("http://127.0.0.1:1/x", emptyMap(), null))
        assertEquals(0, dead.status); assertNotNull(dead.problem)
    }
}
