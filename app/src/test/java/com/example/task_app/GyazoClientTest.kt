package com.example.task_app

import java.io.IOException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class GyazoClientTest {
    @Test
    fun usesDirectImageUrlInMarkdown() {
        val response = JSONObject()
            .put("permalink_url", "https://gyazo.com/example")
            .put("url", "https://i.gyazo.com/example.jpg")

        assertEquals("![Gyazo](https://i.gyazo.com/example.jpg)", gyazoMarkdown(response))
    }

    @Test
    fun encodesParenthesesInMarkdownDestination() {
        val response = JSONObject().put("url", "https://i.gyazo.com/photo(1).jpg")

        assertEquals("![Gyazo](https://i.gyazo.com/photo%281%29.jpg)", gyazoMarkdown(response))
    }

    @Test(expected = IOException::class)
    fun rejectsMissingDirectImageUrl() {
        gyazoMarkdown(JSONObject().put("permalink_url", "https://gyazo.com/example"))
    }

    @Test(expected = IOException::class)
    fun rejectsUnexpectedImageHost() {
        gyazoMarkdown(JSONObject().put("url", "https://i.gyazo.com.example.org/photo.jpg"))
    }
}
