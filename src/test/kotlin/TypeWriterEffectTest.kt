import org.junit.jupiter.api.Test
import java.awt.Color
import java.awt.Dimension
import java.awt.Font
import javax.swing.BorderFactory
import javax.swing.JTextPane

class TypeWriterEffectTest {

    private fun createSystemComponent(text: String): JTextPane {
        return JTextPane().apply {
            this.text = text
            background = Color(199, 215, 244, 100) // Dark background for code
            foreground = Color.BLACK // Light text color
            font = Font("Segoe UI", Font.PLAIN, 14) // Monospace font for code
            isOpaque = false
            isEditable = false
            border = BorderFactory.createEmptyBorder(5, 5, 5, 5)
//            minimumSize = Dimension(360, initialHeight)
            maximumSize = Dimension(400, Int.MAX_VALUE) // Start with a small initial height

        }
    }

    fun wrapText(text: String, maxWidth: Int): String {
        val lines = text.split("\n")
        val wrappedText = StringBuilder()

        val codePane = createSystemComponent(text)  // Creates the JTextPane to access FontMetrics
        val fontMetrics = codePane.getFontMetrics(codePane.font)

        // Process each line separately
        for (line in lines) {
            var currentLine = StringBuilder()
            var lineWidthWithChar = 0

            for (char in line) {
                val charWidth = fontMetrics.charWidth(char)
                lineWidthWithChar += charWidth
                if (lineWidthWithChar > maxWidth) {
                    currentLine.append("\n")
                    lineWidthWithChar = 0
                } else {
                    // Append the word to the current line
                    currentLine.append(char)
                }
            }

            println(currentLine.toString())

            // Append the last part of the current line after processing all words
            if (currentLine.isNotEmpty()) {
                wrappedText.append(currentLine.toString()).append("\n")
            }
        }

        return wrappedText.toString().trim()  // Return the wrapped text, trimming any trailing newlines

    }

    @Test
    fun typeWriterEffectTest() {
        val text = """
            Build/Test failure detected:
            running...
            build...
            build results are outdated for requested compile scope. subsequent incremental build will compile files for changed sources and remove obsolete results of the previous build.
            classes up-to-date check finished
            starting gradle daemon...
            gradle daemon started in 2 s 711 ms
            configure projects...

            run tasks...
            :compilejava
            > task :compilejava
            c:\users\uprv34\ideaprojects\cs2103t_tp\src\main\java\seedu\address\main.java:23: error: expected
            fsdfad
            ^
            1 error
            expected
            failed
            > task :compilejava failed
            failure:
            build failed with an exception.
            * what went wrong:
            execution failed for task ':compilejava'.
            >
            compilation failed; see the compiler error output for details.
            * try:
            run with
            --stacktrace
            option to get the stack trace.
            --info
            or
            --debug
            option to get more log output.
            --scan
            to get full insights.
            * get more help at
            https://help.gradle.org
            build failed
            in 17s
            1 actionable task: 1 executed
        """.trimIndent()

        val text2 = """
            ```diff
            diff --git a/src/main/java/seedu/address/logic/LogicManager.java b/src/main/java/seedu/address/logic/LogicManager.java
            index 96b4956f..066d1474 100644
            --- a/src/main/java/seedu/address/logic/LogicManager.java
            +++ b/src/main/java/seedu/address/logic/LogicManager.java
            @@ -43,9 +43,12 @@ public class LogicManager implements Logic {
             
                 @Override
                 public CommandResult execute(String commandText) throws CommandException, ParseException {
            -        // Validate and sanitize the commandText
            -        String sanitizedCommandText = sanitizeInput(commandText);
            -        logger.info("----------------[USER COMMAND][" + sanitizedCommandText + "]");
            +         // Validate and sanitize the commandText
            +         String sanitizedCommandText = sanitizeInput(commandText);
            +         if (sanitizedCommandText.isEmpty()) {
            +             throw new CommandException("Invalid command: Command cannot be empty or contain only invalid characters.");
            +         }
            +         logger.info("----------------[USER COMMAND][" + sanitizedCommandText + "]");
             
                     CommandResult commandResult;
                     Command command = healthContactParser.parseCommand(sanitizedCommandText);
            @@ -56,16 +59,16 @@ public class LogicManager implements Logic {
                         model.getHistory().clearRedoAppointmentsHistory();
                         model.getHistory().clearRedoBillsHistory();
                     }
            -        try {
            -            commandResult = command.execute(model);
            -        } catch (CommandException e) {
            -            logger.info("Invalid command: " + sanitizedCommandText);
            -            model.getHistory().deleteHealthContactHistory(model.getHistory().getHealthContactHistorySize() - 1);
            -            model.getHistory().deletePatientsHistory(model.getHistory().getPatientsHistorySize() - 1);
            -            model.getHistory().deleteAppointmentsHistory(model.getHistory().getAppointmentsHistorySize() - 1);
            -            model.getHistory().deleteBillsHistory(model.getHistory().getBillsHistorySize() - 1);
            -            throw e;
            -        }
            +         try {
            +             commandResult = command.execute(model);
            +         } catch (CommandException e) {
            +             logger.warning("Command execution failed: " + e.getMessage());
            +             model.getHistory().deleteHealthContactHistory(model.getHistory().getHealthContactHistorySize() - 1);
            +             model.getHistory().deletePatientsHistory(model.getHistory().getPatientsHistorySize() - 1);
            +             model.getHistory().deleteAppointmentsHistory(model.getHistory().getAppointmentsHistorySize() - 1);
            +             model.getHistory().deleteBillsHistory(model.getHistory().getBillsHistorySize() - 1);
            +             throw new CommandException("Command execution failed. Please check your input and try again.", e);
            +         }
             
             
                     try {

            ```
        """.trimIndent()
        val wrappedText = wrapText(text2, 300)
//        println(wrappedText)
    }
}