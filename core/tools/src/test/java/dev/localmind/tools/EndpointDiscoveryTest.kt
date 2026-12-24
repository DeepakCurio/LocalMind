package dev.localmind.tools

import dev.localmind.tools.browser.EndpointDiscovery
import dev.localmind.tools.browser.JsonShape
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The two parsers behind api_discover and api_probe.
 *
 * Both feed a 2B model's context, so the checks are about what must NOT come out:
 * no static assets, no javascript: URLs, no raw response bodies.
 */
class EndpointDiscoveryTest {

    @Test
    fun `it finds fetch and axios calls`() {
        val html = """
            <script>
              fetch("/api/v1/products?page=2").then(r => r.json());
              axios.get('https://shop.example.com/api/cart');
            </script>
        """.trimIndent()
        val found = EndpointDiscovery.find(html, "https://shop.example.com/products", 10)
        assertTrue(found.any { it == "https://shop.example.com/api/v1/products?page=2" })
        assertTrue(found.any { it == "https://shop.example.com/api/cart" })
    }

    @Test
    fun `it resolves a relative endpoint against the page`() {
        val found = EndpointDiscovery.find("""url: "/api/orders"""", "https://a.example.com/x/y", 5)
        assertTrue(found.contains("https://a.example.com/api/orders"))
    }

    @Test
    fun `it skips assets, javascript and data urls`() {
        val html = """
            <img src="/assets/logo.png">
            <a href="javascript:void(0)">x</a>
            <script src="/api/real"></script>
            <script>fetch("/api/keep")</script>
        """.trimIndent()
        val found = EndpointDiscovery.find(html, "https://x.example.com/", 10)
        assertFalse(found.any { it.endsWith(".png") })
        assertFalse(found.any { it.startsWith("javascript") })
        assertTrue(found.any { it.endsWith("/api/keep") })
    }

    @Test
    fun `it dedupes and respects the limit`() {
        val html = (1..30).joinToString("\n") { """fetch("/api/item/$it")""" }
        val found = EndpointDiscovery.find(html, "https://x.example.com/", 5)
        assertTrue(found.size <= 5)
        assertTrue(found.size == found.toSet().size)
    }

    @Test
    fun `a page with no endpoints returns nothing`() {
        assertTrue(EndpointDiscovery.find("<html><body>hi</body></html>", "https://x.example.com/", 5).isEmpty())
    }

    @Test
    fun `the json shape shows keys and types, not values`() {
        val json = """{"id":42,"title":"Widget","price":{"amount":9.5,"currency":"INR"},"tags":["a","b"]}"""
        val shape = JsonShape.describe(json)
        assertNotNull(shape)
        requireNotNull(shape)
        assertTrue(shape.contains("id"))
        assertTrue(shape.contains("title"))
        assertTrue(shape.contains("price"))
        assertTrue(shape.contains("amount"))
        // The values themselves must not leak into the context.
        assertFalse(shape.contains("Widget"))
        assertFalse(shape.contains("INR"))
    }

    @Test
    fun `an array of objects describes its first element`() {
        val json = """[{"id":1,"name":"a"},{"id":2,"name":"b"}]"""
        val shape = requireNotNull(JsonShape.describe(json))
        assertTrue(shape.contains("array of 2"))
        assertTrue(shape.contains("id"))
    }

    @Test
    fun `a non-json body is not a shape`() {
        assertTrue(JsonShape.describe("<html>nope</html>") == null)
    }

    @Test
    fun `a deep document is bounded`() {
        val deep = buildString {
            repeat(40) { append("""{"a":""") }
            append("1")
            repeat(40) { append("}") }
        }
        val shape = requireNotNull(JsonShape.describe(deep))
        assertTrue(shape.lines().size <= 60)
    }
}
