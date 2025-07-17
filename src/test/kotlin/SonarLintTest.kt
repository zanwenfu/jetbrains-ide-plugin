import com.example.jetbrainsplugin.actions.ResourceLoader
import org.junit.jupiter.api.Test
import java.awt.Color
import java.awt.Font
import java.awt.FontMetrics
import javax.swing.BorderFactory
import javax.swing.JLabel

class SonarLintTest {
    @Test
    fun testSonarLint() {
        val resourceLoader = ResourceLoader()
        println(resourceLoader.loadResourcePath("sonarlint-intellij/plugins/sonar-java-plugin-8.4.0.37032.jar"))
    }

    @Test
    fun dummyTest() {
        fun createTextComponent(text: String, maxWidth: Int): JLabel {
            return JLabel("<html><body style='width: ${maxWidth}px;'>${text.replace("\n", "<br>")}</body></html>").apply {
                border = BorderFactory.createEmptyBorder(1,1,1,1)
                foreground = Color.BLACK
                font = Font("Segoe UI", Font.PLAIN, 14)
//            maximumSize = Dimension(maxWidth, Int.MAX_VALUE) // Allow height to expand based on content
            }
        }

        fun calculateWrappedTextHeight(text: String, fontMetrics: FontMetrics, maxWidth: Int): Int {
            val lines = text.split("\n")
            var totalLines = 0

            for (line in lines) {
                var lineWidthWithChar = 0
                var lineCountForCurrentLine = 1

                for (char in line) {
                    val charWidth = fontMetrics.charWidth(char)
                    lineWidthWithChar += charWidth

                    // Check if adding this character exceeds the maxWidth
                    if (lineWidthWithChar > maxWidth) {
                        lineCountForCurrentLine++
                        lineWidthWithChar = charWidth // Start new line with current character
                    }
                }

                // Add the wrapped line count for the current line to total lines
                totalLines += lineCountForCurrentLine
            }

            // Calculate total height by multiplying total line count by line height
            return totalLines * fontMetrics.height
        }

        val chunk = "I'm your AutoCodeRover assistant. Enter a prompt or choose a suggestion to start a conversation."

        val messageComponent = createTextComponent(chunk, 350)

        val messageHeight = calculateWrappedTextHeight(chunk, messageComponent.getFontMetrics(messageComponent.getFont()), 400)
        println(messageHeight)
        println(messageComponent.preferredSize.height)
    }
}