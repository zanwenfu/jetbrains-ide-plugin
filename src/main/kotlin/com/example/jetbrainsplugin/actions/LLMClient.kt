package com.example.jetbrainsplugin.actions

import com.example.jetbrainsplugin.ACRToolWindowFactory
import com.intellij.openapi.diagnostic.Logger
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

class LLMClient() {
    private val client = OkHttpClient.Builder()
        .connectTimeout(60, TimeUnit.SECONDS)   // default is 10
        .readTimeout(120, TimeUnit.SECONDS)     // time to wait for server's response
        .writeTimeout(60, TimeUnit.SECONDS)     // time to send request body
        .callTimeout(180, TimeUnit.SECONDS)     // total allowed time
        .build()

    private val url = "https://api.openai.com/v1/chat/completions"
    private val apiKey: String = System.getenv("OPENAI_API_KEY")
        ?: throw IllegalStateException("Environment variable OPENAI_API_KEY is not set")

    companion object {
        private val logger = Logger.getInstance(ACRToolWindowFactory::class.java)
    }
    private fun queryGPT(prompt: String, model: String = "gpt-4o", role: String, temperature: Double = 0.7): String {
        val requestBody = JSONObject().apply {
            put("model", model)
            put("messages", listOf(
                mapOf("role" to "system", "content" to role),
                mapOf("role" to "user", "content" to prompt)
            ))
            put("temperature", temperature)
        }

        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $apiKey")
            .header("Content-Type", "application/json")
            .post(requestBody.toString().toRequestBody("application/json".toMediaTypeOrNull()))
            .build()

        logger.info("🔍 Sending request to OpenAI...")
        logger.info("📏 Prompt length: ${prompt.length} characters")

        return try {
            client.newCall(request).execute().use { response ->
                val bodyString = response.body?.string() ?: ""

                logger.info("✅ Response Code: ${response.code}")

                if (!response.isSuccessful) throw IOException("Unexpected response code ${response.code}")

                val jsonResponse = JSONObject(bodyString)
                jsonResponse.getJSONArray("choices")
                    .getJSONObject(0)
                    .getJSONObject("message")
                    .getString("content")
            }
        } catch (e: Exception) {
            logger.info("❌ Exception during API call: ${e.message}")
            e.printStackTrace()
            "Error: ${e.message}"
        }
    }

    private fun getCodeOrder(ast: String, model: String = "gpt-4o"): String {
        val structuredPrompt = """
            The attached AST represents the GumTree-generated structure of a Java source file. Please analyze the AST carefully and return the exact sequence in which each class, object, method, and variable is declared, following the order as they appear in the tree.            
            AST: "$ast"
        """.trimIndent()

        return queryGPT(structuredPrompt, model, "You are a professional senior software engineer who parses an Abstract Syntax Tree (AST).")
    }

    fun convertASTToCode(ast: String, model: String = "gpt-4o"): String {
        val codeOrder = getCodeOrder(ast)

        val structuredPrompt = """
            The attached AST contains the GumTree AST structure of a Java source file. Carefully analyze the AST and reconstruct the corresponding Java source code.
Important: Ensure that all SimpleName elements (representing variable names, method names, class names, comments, etc.) are included in the final output, preserving their exact order and structure as reflected in the AST.

Note: I have also attached a reference list indicating the order of objects. While it may not be exhaustive, you may use it to guide the reconstruction.

Please return only the reconstructed Java source code.

***Reference List***
$codeOrder

***AST Structure***
"$ast"
        """.trimIndent()

        return queryGPT(structuredPrompt, model, "You are a professional senior software engineer that converts an AST to Java code.")
    }

    fun extractElementAndClass(issueDescription: String, model: String = "gpt-4o-mini"): Pair<String?, String?> {
        val structuredPrompt = """
            Given the following issue description, extract the function/variable name and class name.
            Respond only in JSON format like this: 
            {
              "element_name": "functionOrVariableName",
              "class_name": "ClassName"
            }
            
            Issue Description: "$issueDescription"
        """.trimIndent()

        val response = queryGPT(structuredPrompt, model, "You are an experienced software engineer that extracts function or object names and class names from an issue description.")

        return try {
            val jsonResponse = JSONObject(response)
            val elementName = jsonResponse.optString("element_name", null)
            val className = jsonResponse.optString("class_name", null)
            Pair(elementName, className)
        } catch (e: Exception) {
            logger.info("Error parsing GPT response: ${e.message}")
            Pair(null, null)
        }
    }
}
