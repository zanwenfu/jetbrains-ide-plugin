import org.junit.jupiter.api.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.*
import javax.swing.JOptionPane

class ACRTest {

    private fun sendRequestToAutoCodeRover(): String? {
        val apiUrl = "https://uat.autocoderover.dev/ide/jetbrains/repo/task"
        val url = URL(apiUrl)
        val connection = url.openConnection() as HttpURLConnection
        connection.requestMethod = "POST"
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json")

        // Add the acr-auth-token header for authentication
        connection.setRequestProperty("acr-auth-token", "sk-a3dc9c7040fcaf32359bc948d340886f-0f61ce342289449d12aa8d34d23d10bc")  // Use the correct token here

        // Handle insecure HTTPS connection (not recommended for production)
        if (url.protocol == "https") {
            val sslContext = SSLContext.getInstance("TLS")
            sslContext.init(null, arrayOf<TrustManager>(object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
                override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
                override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf()
            }), SecureRandom())
            HttpsURLConnection.setDefaultSSLSocketFactory(sslContext.socketFactory)
            (connection as HttpsURLConnection).hostnameVerifier = HostnameVerifier { _, _ -> true }
        }

        // JSON input with required fields
        val jsonInputString = """{
        "agent": "PyCharm",
        "repository_url": "https://github.com/langchain-ai/langchain",
        "language": "Python",
        "description": "PaiEasChatEndpoint._call_eas should return bytes type instead of str type",
        "type": "bug fixing",
        "provider": "OpenAI",
        "model": "gpt-4o-2024-11-20",
        "keyName": "joseph-dev-only-key",
        "projectId": "31",
        "localPath": "test"
    }"""

        connection.outputStream.use { os ->
            val input = jsonInputString.toByteArray(Charsets.UTF_8)
            os.write(input, 0, input.size)
        }

        return try {
            val response = BufferedReader(InputStreamReader(connection.inputStream)).readText()
            println("Full Response: $response")
            // Assuming the response contains the subscribe URL in a specific field
            response
        } catch (e: Exception) {
            JOptionPane.showMessageDialog(null, e.message)
            println(e)
            null
        } finally {
            connection.disconnect()
        }
    }

    @Test
    fun ACRRequestTest() {
        sendRequestToAutoCodeRover()
    }
}