package com.example.jetbrainsplugin

import com.example.jetbrainsplugin.actions.CursorTracker
import com.example.jetbrainsplugin.actions.analyzeFileWithSonarLint
import com.example.jetbrainsplugin.actions.applyDiffCodeToEditor
import com.example.jetbrainsplugin.actions.getCurrentRepoInfo
import com.example.jetbrainsplugin.actions.git.getLatestBranch
import com.example.jetbrainsplugin.listeners.BuildFailureListener
import com.example.jetbrainsplugin.parser.constructReferenceString
import com.example.jetbrainsplugin.settings.ACRToolWindowSettings
import com.example.jetbrainsplugin.ui.ProgressBorder
import com.example.jetbrainsplugin.ui.addACRMessages
import com.example.jetbrainsplugin.ui.addSonarLintIssueMessage
import com.intellij.ide.plugins.PluginManagerCore
import com.intellij.openapi.application.ApplicationInfo
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.extensions.PluginId
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.util.IconLoader
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.content.ContentFactory
import com.intellij.ui.util.*
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import org.json.JSONObject
import java.awt.*
import java.awt.datatransfer.StringSelection
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.io.BufferedReader
import java.io.File
import java.io.IOException
import java.io.InputStreamReader
import java.net.URL
import java.net.URLClassLoader
import java.security.KeyStore
import java.util.concurrent.TimeUnit
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import javax.swing.*
import javax.swing.text.StyleConstants
import kotlin.concurrent.fixedRateTimer

class ACRToolWindowFactory : ToolWindowFactory {

    private var buttonsClicked = false
    private var isInFixOrAddMode = false
    private var awaitingBugDescription = false
    private var awaitingUserFeedback = false
    private var bugDescription: String = ""
    private var featureDescription: String = ""
    private var ideRunId: String = ""
    private var model_resp_id: String = ""
    private var stepName: String = ""
    private var isACRRunning = false
    private lateinit var settings : ACRToolWindowSettings.State
    private var buildFailureListener: BuildFailureListener? = null
    private var currentJob: Job? = null
    private var parentJob = Job()
    private var runAllSLJob: Job? = null
    private var isStopOrReset = false
    private lateinit var cursorTracker: CursorTracker

    private object SandboxJarLoader {
        var classLoader: URLClassLoader? = null

        /**
         * Loads all JAR files from the plugin's /lib directory inside the sandbox.
         * @param pluginIdString Your plugin ID from plugin.xml, e.g. "com.example.myplugin"
         */
        fun loadAllJars(pluginIdString: String): ClassLoader {
            val pluginDescriptor = PluginManagerCore.getPlugin(PluginId.getId(pluginIdString))
                ?: throw IllegalArgumentException("Plugin ID '$pluginIdString' not found.")

            val pluginPath = pluginDescriptor.pluginPath.toFile()
            val libDir = File(pluginPath, "lib")

            val jarUrls = libDir.listFiles { f -> f.extension == "jar" }
                ?.map { it.toURI().toURL() }
                ?.toTypedArray() ?: emptyArray()

            classLoader = URLClassLoader(jarUrls, SandboxJarLoader::class.java.classLoader)
            return classLoader!!
        }

        /**
         * Load a class by name using the sandbox classloader.
         */
        fun loadClass(className: String): Class<*> {
            if (classLoader == null) throw IllegalStateException("Call loadAllJars first.")
            return classLoader!!.loadClass(className)
        }

        fun close() {
            classLoader?.close()
        }
    }

    companion object {
        private val logger = Logger.getInstance(ACRToolWindowFactory::class.java)
    }

    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
        SandboxJarLoader.loadAllJars("com.example.jetbrainsplugin")
        Thread.currentThread().contextClassLoader = SandboxJarLoader.classLoader

        settings = ACRToolWindowSettings.getInstance(project).state

        val missingFields = mutableListOf<String>()

        if (settings.autocoderoverAPIKey.isNullOrEmpty()) {
            missingFields.add("API Key")
        }
        if (settings.autocoderoverAPIUrl.isNullOrEmpty()) {
            missingFields.add("API URL")
        }
        if (settings.projectID.isNullOrEmpty()) {
            missingFields.add("Project ID")
        }
        if (settings.LLMKeyName.isNullOrEmpty()) {
            missingFields.add("LLM Key Name")
        }
        if (settings.provider.isNullOrEmpty()) {
            missingFields.add("Provider")
        }
        if (settings.model.isNullOrEmpty()) {
            missingFields.add("Model")
        }

        if (missingFields.isNotEmpty()) {
            val missingFieldsMessage = "Welcome to AutoCodeRover. Please remember to set up the following fields in the AutoCodeRover Plugin Settings: ${missingFields.joinToString(", ")}."

            Messages.showMessageDialog(
                project,
                missingFieldsMessage,
                "Setup Required",
                Messages.getWarningIcon()
            )
        }


        val (chatPanel, chatHistoryPanel, sendStopCardPanel, sonarButtonAll, pausingLine) = createChatPanel(project, toolWindow)

        // Set up the content for the tool window
        val contentFactory = ContentFactory.getInstance()
        val content = contentFactory.createContent(chatPanel, "", false)

        toolWindow.contentManager.addContent(content)

        // Add a button to manually trigger inspections from the chat UI
        addInspectionTriggerButton(chatHistoryPanel, project, sonarButtonAll, sendStopCardPanel, pausingLine)

        // Initialize the BuildFailureListener and pass a callback to capture the failure messages
        buildFailureListener = BuildFailureListener(project) { failureMessage ->
            // This block is the callback that gets invoked with the failure message
            logger.info("Captured build failure message: $failureMessage")

            // Check if both listeners have completed, then process the message
            processFailureMessage(failureMessage, project, chatHistoryPanel, sendStopCardPanel, pausingLine)
        }

        // Start listening for build failures
        buildFailureListener?.startListeningForBuildFailures()

        // Add a ContentManagerListener to stop the listener when the tool window is disposed
        toolWindow.contentManager.addContentManagerListener(object : com.intellij.ui.content.ContentManagerListener {
            override fun contentRemoved(event: com.intellij.ui.content.ContentManagerEvent) {
                if (toolWindow.contentManager.contentCount == 0) {
                    // Stop listener when the tool window is empty/disposed
                    stopAllProcessesAndListeners(chatHistoryPanel, sendStopCardPanel, pausingLine) {
                        logger.debug("Stopping BuildFailureListener due to tool window disposal")
                    }
                }
            }
        })
        cursorTracker = CursorTracker(project)
        try {
            Class.forName("com.github.gumtreediff.matchers.MappingStore")
            Class.forName("com.github.gumtreediff.matchers.Matchers")
            Class.forName("com.github.gumtreediff.tree.Tree")

            logger.debug("GumTree is accessible to the plugin!")
        } catch (e: ClassNotFoundException) {
            e.printStackTrace()
        }

    }

    private fun triggerSonarLintAnalysis(
        project: Project, chatHistoryPanel: JPanel,
        sendStopCardPanel: JPanel, pausingLine: JPanel,
        onComplete: () -> Unit
    ) {
        // Retrieve the currently open file in the editor
        val editor = FileEditorManager.getInstance(project).selectedTextEditor
        if (editor != null) {
            val virtualFile = FileDocumentManager.getInstance().getFile(editor.document)
            if (virtualFile != null) {
                // Get the file path
                val filePath = virtualFile.path
                logger.info("Running SonarLint analysis on: $filePath")

                currentJob = GlobalScope.launch(Dispatchers.IO) {
                    val sonarLintCompletion = CompletableDeferred<Unit>()

                        SwingUtilities.invokeLater {
                            showPausingLine(pausingLine)
                        }

                        try {
                            val issueDescription = analyzeFileWithSonarLint(
                                filePath,
                                project.basePath,
                                project,
                                onComplete = sonarLintCompletion
                            )
                            sonarLintCompletion.await()
                            SwingUtilities.invokeLater {
                                hidePausingLine(pausingLine)
                            }
                            if (isActive) {
                                if (issueDescription != "") {
                                    val logo = createLogo()
                                    val runIcon = createRunSLButton(chatHistoryPanel, project, pausingLine)
                                    val stopIcon = createStopSLButton(chatHistoryPanel, pausingLine)
                                    val askACRButton = createAskButton()
                                    val selectAllBox = createSelectAll()
                                    addSonarLintIssueMessage(issueDescription, chatHistoryPanel, project, logo, runIcon, stopIcon, askACRButton, selectAllBox)
                                    addRunAllSLButtons(
                                        chatHistoryPanel,
                                        project,
                                        pausingLine,
                                        selectAllBox,
                                        askACRButton
                                    )
                                    resetPromptButtons(chatHistoryPanel)
                                } else {
                                    logger.info("No issue descriptions found!")
                                    addChatMessage(
                                        chatHistoryPanel,
                                        "No issues found in ${filePath}",
                                        isSystemMessage = true,
                                        hasMaxHeight = true
                                    )
                                    resetPromptButtons(chatHistoryPanel)
                                }
                            }
                        } catch (e: Exception) {
                            logger.info("exception ${e}")
                            logger.info("SonarLint is canceled.")
                            if (e is java.lang.IllegalStateException) {
                                addChatMessage(
                                    chatHistoryPanel,
                                    "${e}",
                                    isSystemMessage = true,
                                    hasMaxHeight = true
                                )
                                resetPromptButtons(chatHistoryPanel)
                            }
                        } finally {
                            onComplete.invoke()
                        }
                }

            } else {
                logger.info("No open file detected.")
                onComplete.invoke()
            }
        } else {
            logger.info("No editor detected.")
            onComplete.invoke()
        }
    }

    // Add a trigger button to run SonarLint inspections from the chat panel
    private fun addInspectionTriggerButton(
        chatHistoryPanel: JPanel,
        project: Project,
        sonarButtonAll: JButton,
        sendStopCardPanel: JPanel,
        pausingLine: JPanel
    ) {

        sonarButtonAll.apply {
            addActionListener {
                logger.info("sonar button is pressed.")
                sonarButtonAll.isEnabled = false
                removePromptButton(chatHistoryPanel)
                triggerSonarLintAnalysis(project, chatHistoryPanel, sendStopCardPanel, pausingLine) {
                    sonarButtonAll.isEnabled = true
                }
            }
        }
    }

    private fun removePromptButton(chatHistoryPanel: JPanel) {
        chatHistoryPanel.components.filterIsInstance<JPanel>().forEach { panel ->
            if (panel.components.any { it is JButton && (it.text == "Fix a Bug" || it.text == "Add a Feature")}) {
                chatHistoryPanel.remove(panel)
            }
        }
        chatHistoryPanel.revalidate()
        chatHistoryPanel.repaint()
    }

    private fun processFailureMessage(failureMessage: String, project: Project, chatHistoryPanel: JPanel,
                                      sendStopCardPanel: JPanel, pausingLine: JPanel) {
        // Example: Send the failure message to AutoCodeRover

        CoroutineScope(Dispatchers.IO).launch {
            try {
                val description = failureMessage.trim()
                removePromptButton(chatHistoryPanel)
                SwingUtilities.invokeLater {
                    currentJob = CoroutineScope(Dispatchers.Main + parentJob).launch {
                        val messageCompletion = CompletableDeferred<Unit>()
                        try {
                            logger.info("Current Job in build is: $currentJob")
                            if (isActive) {
                                addChatMessage(
                                    chatHistoryPanel,
                                    "Build/Test failure detected:\n$description",
                                    isSystemMessage = true,
                                    onComplete = messageCompletion
                                )
                                messageCompletion.await()
                                logger.info("Current job is $currentJob")
                                if (isActive) {
                                    logger.info("2 Current Job in build: $currentJob")

                                    addAskButtons(
                                        chatHistoryPanel,
                                        project,
                                        sendStopCardPanel, pausingLine, description
                                    )
                                    resetPromptButtons(chatHistoryPanel)

                                } else {
                                    logger.info("Callback skipped because currentJob was canceled.")
                                }
                            }

                        } catch (e: Exception) {
                            logger.info("Coroutine was canceled.")
                        }
                    }
                }

            } catch (e: Exception) {
                logger.info("Error sending failure message to AutoCodeRover: ${e.message}")
            }
        }
    }

    private fun createAskButton(): JLabel {
        val askIcon = IconLoader.getIcon("/icon/runAll.svg", javaClass)
        val askButton = JLabel().apply {
            icon = askIcon
            toolTipText = "Fix Selected Issues"
            maximumSize = Dimension(100, 30)
            background = Color(244,244,244)
            isOpaque = false
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)// Set a fixed size for consistency
        }
        return askButton
    }

    private fun createSelectAll(): JLabel {
        val selectIcon = IconLoader.getIcon("/icon/gutterCheckBox.svg", javaClass)
        val selectAllIcon = IconLoader.getIcon("/icon/gutterCheckBoxSelected.svg", javaClass)

        val selectAllBox = JLabel(selectIcon).apply {
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR) // Hand cursor for interactivity
            toolTipText = "Select All"
            border = BorderFactory.createEmptyBorder(5, 10, 5, 10)

            addMouseListener(object : MouseAdapter() {
                override fun mouseClicked(e: MouseEvent) {
                    if (icon == selectIcon) {
                        icon = selectAllIcon
                        toolTipText = "Deselect All"
                    } else {
                        icon = selectIcon
                        toolTipText = "Select All"
                    }
                }
            })
        }
        return selectAllBox
    }

    private fun addRunAllSLButtons(chatHistoryPanel: JPanel, project: Project,
                              pausingLine: JPanel, selectAllBox:JLabel, askButton: JLabel) {
        val askPanel = JPanel().apply {
            layout = FlowLayout(FlowLayout.RIGHT)
            background = Color(244,244,244)
            isOpaque = false
        }

        askButton.apply {
            addMouseListener(object : MouseAdapter() {
                override fun mouseClicked(e: MouseEvent) {
                    removePromptButton(chatHistoryPanel)
                    // Apply the code to the editor
                    val parsedIssue = getClientProperty("parsedIssue") as MutableList<Pair<String, Pair<JPanel, JPanel>>>
                    if (parsedIssue.isEmpty()) {
                        addChatMessage(
                            chatHistoryPanel,
                            "No issue selected.",
                            isSystemMessage = true,
                            hasMaxHeight = true
                        )
                        resetPromptButtons(chatHistoryPanel)
                    } else {
                        runAllSLJob = CoroutineScope(Dispatchers.IO).launch {
                            for ((index, pair) in parsedIssue.withIndex()) {
                                runAllSLJob?.ensureActive()
                                val (issue, card) = pair
                                val (runStopCard, titleCard) = card
                                titleCard.preferredSize = Dimension(titleCard.preferredSize.width, titleCard.preferredSize.height)

                                addChatMessage(
                                    chatHistoryPanel,
                                    "AutoCodeRover is fixing issue: $issue",
                                    isSystemMessage = true,
                                    hasMaxHeight = true
                                )
                                val runningBorder = ProgressBorder(thickness = 3f)
                                titleCard.border = runningBorder
                                val timer = Timer(50) {
                                    // Increase the phase to cycle the hue
                                    runningBorder.phase += 0.01f
                                    // Request the panel to repaint with the new color
                                    titleCard.repaint()
                                }
                                val messageCompletion = CompletableDeferred<Unit>()
                                timer.start()
                                processBugWithAutoCodeRover(
                                    issue,
                                    chatHistoryPanel,
                                    project,
                                    type = "bug fixing",
                                    runStopCard,
                                    pausingLine,
                                    isSonarLint = true,
                                    onComplete = messageCompletion
                                )
                                val subsequentRunStopCards: MutableList<JPanel> =
                                    parsedIssue.subList(index + 1, parsedIssue.size)
                                        .map { it.second }
                                        .map { it.first }
                                        .toMutableList()

                                for (subRunStopCard in subsequentRunStopCards) {
                                    toggleSendAndStopButtons(false, subRunStopCard, isSpinning = true)
                                }
                                messageCompletion.await()
                                titleCard.border = BorderFactory.createLineBorder(Color(220, 220, 220), 1)
                                timer.stop()
                            }
                            resetPromptButtons(chatHistoryPanel)
                        }
                    }

                    // After applying, reset mode and ask what else the user wants to do
                    isInFixOrAddMode = false
                }
            })
        }

        askPanel.add(selectAllBox)
        askPanel.add(askButton)
        askPanel.preferredSize = Dimension(Int.MAX_VALUE, askPanel.preferredSize.height)
        askPanel.maximumSize = Dimension(Int.MAX_VALUE, askPanel.preferredSize.height)

        chatHistoryPanel.add(askPanel)
        chatHistoryPanel.revalidate()
        chatHistoryPanel.repaint()
    }

    private fun addAskButtons(chatHistoryPanel: JPanel, project: Project,
                              sendStopCardPanel: JPanel, pausingLine: JPanel, description: String) {
        val askPanel = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.X_AXIS) // Use BoxLayout to ensure consistent horizontal alignment
            background = Color(244,244,244)
            isOpaque = false
            border = BorderFactory.createEmptyBorder(5, 0, 5, 0)
        }

        val askButton = JButton("Ask ACR").apply {
            maximumSize = Dimension(100, 30)
            background = Color(244,244,244)
            foreground = Color.BLACK
            isContentAreaFilled = false
            isOpaque = false
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)// Set a fixed size for consistency
        }

        val notAskButton = JButton("Not Ask").apply {
            maximumSize = Dimension(100, 30)
            background = Color(244,244,244)
            foreground = Color.BLACK
            isContentAreaFilled = false
            isOpaque = false
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)// Set a fixed size for consistency
        }

        askButton.apply {
            addMouseListener(object : MouseAdapter() {
                override fun mouseClicked(e: MouseEvent) {
                    removePromptButton(chatHistoryPanel)
                    // Apply the code to the editor
                    processBugWithAutoCodeRover(
                        description, chatHistoryPanel, project, type = "bug fixing",
                        sendStopCardPanel, pausingLine
                    )
                    // After applying, reset mode and ask what else the user wants to do
                    isInFixOrAddMode = false
                }
            })
        }

        notAskButton.addActionListener {
            askPanel.isVisible = false
            // Reset mode and ask what else the user wants to do
            isInFixOrAddMode = false
        }

        askPanel.add(Box.createHorizontalGlue())
        askPanel.add(askButton)
        askPanel.add(Box.createRigidArea(Dimension(10, 0))) // Add a small gap between buttons
        askPanel.add(notAskButton)

        askPanel.maximumHeight = askPanel.preferredSize.height
        askPanel.preferredHeight = askPanel.preferredSize.height
        askPanel.minimumHeight = askPanel.preferredSize.height

        // Wrap the applyPanel in a messagePanel with consistent margins and alignment
        val messagePanel = JPanel(BorderLayout()).apply {
            isOpaque = false
            add(askPanel, BorderLayout.EAST)
            maximumSize = Dimension(Int.MAX_VALUE, askPanel.preferredSize.height) // Set a fixed height for consistent spacing
            minimumSize = Dimension(Int.MAX_VALUE, askPanel.preferredSize.height)
        }

        chatHistoryPanel.add(messagePanel)
        chatHistoryPanel.add(Box.createRigidArea(Dimension(0, 10))) // Consistent vertical gap between components

        chatHistoryPanel.revalidate()
        chatHistoryPanel.repaint()
    }


    data class ChatPanelComponents(
        val mainPanel: JPanel,
        val chatHistoryPanel: JPanel,
        val sendStopCardPanel: JPanel,
        val sonarButtonAll: JButton,
        val pausingLine: JPanel
    )

    private fun createChatPanel(project: Project, toolWindow: ToolWindow): ChatPanelComponents {
        val chatHistoryPanel = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            alignmentX = JPanel.LEFT_ALIGNMENT // Ensures consistent alignment
            background = Color(244,244,244)
            border = BorderFactory.createEmptyBorder(10, 10, 10, 10)
            isOpaque = true
        }

        chatHistoryPanel.addComponentListener(object : ComponentAdapter() {
            override fun componentResized(e: ComponentEvent?) {
                // Recalculate the height of all message bubbles on width adjustment
                for (component in chatHistoryPanel.components) {
                    if (component is JPanel &&
                        component.getClientProperty("isApplyPanel") != true &&
                        component.getClientProperty("isCodePanel") != true &&
                        component.getClientProperty("isSonarLintMessage") != true &&
                        component.getClientProperty("isACRMessage") != true) { // wrapperPanel
                        val wrapperPanel = component as JPanel
                        val bubblePanel = wrapperPanel.getComponent(0) as? JPanel // Retrieve the bubblePanel

                        if (bubblePanel != null &&
                            bubblePanel.getClientProperty("isApplyPanel") != true &&
                            bubblePanel.getClientProperty("isCodePanel") != true) {
                            // Retrieve the original text from the bubblePanel's client property
                            val originalText = bubblePanel.getClientProperty("originalText") as? String
                            if (!originalText.isNullOrEmpty()) {
                                val availableWidth = chatHistoryPanel.width - 40 // Subtract padding/margins
                                val messageComponent = bubblePanel.getComponent(0) // Get the text component
                                if (messageComponent is JTextArea || messageComponent is JTextPane) {
                                    val wrappedHeight = calculateWrappedTextHeight(
                                        originalText,
                                        messageComponent.getFontMetrics(messageComponent.font),
                                        availableWidth
                                    )
                                    bubblePanel.maximumSize = Dimension(availableWidth, wrappedHeight + 20)
                                    bubblePanel.preferredSize = bubblePanel.maximumSize

                                    // Adjust the wrapperPanel size accordingly
                                    wrapperPanel.maximumSize = bubblePanel.maximumSize
                                    wrapperPanel.preferredSize = bubblePanel.preferredSize
                                }
                            }
                        }
                    }

                    if (component is JPanel &&
                        (component.getClientProperty("isSonarLintMessage") == true ||
                                component.getClientProperty("isACRMessage") == true)) {
                        val availableWidth = chatHistoryPanel.width - 40
                        val wrapperPanel = component
                        val menuPanel = wrapperPanel.getComponent(0) as? JPanel
                        val topLevelPanel = menuPanel?.getComponent(0) as? JPanel
                        if (menuPanel != null && topLevelPanel != null) {
                            menuPanel.maximumWidth = availableWidth
                            topLevelPanel.maximumWidth = availableWidth
                            wrapperPanel.maximumWidth = availableWidth

                            menuPanel.preferredWidth = availableWidth
                            topLevelPanel.preferredWidth = availableWidth
                            wrapperPanel.preferredWidth = availableWidth

                            menuPanel.revalidate()
                            menuPanel.repaint()
                            wrapperPanel.revalidate()
                            wrapperPanel.repaint()
                        }
                    }
                }
                chatHistoryPanel.revalidate()
                chatHistoryPanel.repaint()
            }
        })

        // Initialize chatHistoryScrollPane first
        val chatHistoryScrollPane = JBScrollPane(chatHistoryPanel).apply {
            verticalScrollBar.unitIncrement = 16
            verticalScrollBarPolicy = JBScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED
            horizontalScrollBarPolicy = JBScrollPane.HORIZONTAL_SCROLLBAR_NEVER
            border = BorderFactory.createEmptyBorder(5, 5, 5, 5)
            isOpaque = true
        }

        val arrowIcon = IconLoader.getIcon("icon/arrow_down.svg", javaClass)
        // Initialize scrollToBottomButton after chatHistoryScrollPane
        val scrollToBottomButton = JButton().apply {
            icon = arrowIcon ?: ImageIcon() // Only set the icon if it’s found
            if (icon == null) {
                // Fallback: If the icon is not found, use text
                text = "↓"
                font = Font("Segoe UI", Font.BOLD, 16) // Slightly smaller font
                foreground = Color.BLACK
            }

            isVisible = false // Initially hidden
            background = Color.WHITE

            isContentAreaFilled = false
            border = BorderFactory.createEmptyBorder(8, 8, 8, 8)
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
            isOpaque = true
            maximumSize = Dimension(40, 40) // Set circular size
            preferredSize = Dimension(40, 40)

            // Add hover effect
            addChangeListener {
                background = if (model.isRollover) Color.LIGHT_GRAY else Color.WHITE
            }

            // Action to scroll to the bottom of the chat panel
            addActionListener {
                chatHistoryScrollPane.verticalScrollBar.value = chatHistoryScrollPane.verticalScrollBar.maximum
            }
        }


        // Add an adjustment listener to the scroll pane to show/hide the button
        chatHistoryScrollPane.verticalScrollBar.addAdjustmentListener { e ->
            val scrollBar = e.source as JScrollBar
            val isAtBottom = scrollBar.value + scrollBar.visibleAmount >= scrollBar.maximum
            scrollToBottomButton.isVisible = !isAtBottom
        }

        val pausingLine = createPausingLine()
        pausingLine.apply { isVisible = false }

        // Wrapper panel for the pausing line to center it
        val pausingLinePanel = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.X_AXIS)
            add(pausingLine)
            background = Color(244, 244, 244)
        }
        // Create a layered pane to position the scroll button above the input panel
        val layeredPane = JLayeredPane().apply {
            layout = BorderLayout()
            add(chatHistoryScrollPane, BorderLayout.CENTER) // Center chat history scroll pane
            add(scrollToBottomButton, BorderLayout.SOUTH)
        }

        val inputArea = JTextArea().apply {
            lineWrap = true
            wrapStyleWord = true
            rows = 3
            font = Font("Segoe UI", Font.PLAIN, 14)
            background = Color(244,244,244)
            foreground = Color.BLACK
            border = BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(Color(145,145,145)),
                BorderFactory.createEmptyBorder()
            )
            caretColor = Color.BLACK // White caret for better visibility
        }

        val inputScrollPane = JBScrollPane(inputArea).apply {
            border = BorderFactory.createEmptyBorder()
            background = Color(244,244,244)
        }

        val sendIcon = IconLoader.getIcon("/icon/send.svg", javaClass)

        val sendButton = JButton().apply {
            icon = sendIcon // Use icon, fallback to an empty icon if not found

            // Removing text if icon is present to avoid overlapping
            if (icon == null) {
                text = "Send"
                font = Font("Segoe UI", Font.BOLD, 14)
            } else {
                text = "" // No text when using an image icon
            }

            toolTipText = "Send"
            horizontalAlignment = SwingConstants.CENTER // Ensure the icon is centered horizontally
            verticalAlignment = SwingConstants.CENTER   // Ensure the icon is centered vertically

            isContentAreaFilled = false
            isOpaque = false
            border = BorderFactory.createEmptyBorder() // Remove the border for a cleaner look
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
            background = Color(244, 244, 244)
            preferredSize = Dimension(40, 40) // Maintain square size

            // Add hover effect
            addChangeListener {
                background = if (model.isRollover) Color.LIGHT_GRAY else Color.WHITE
            }
        }

        val stopIcon = IconLoader.getIcon("/icon/stop.svg", javaClass)
        val stopButton = JButton("Stop").apply {
            icon = stopIcon ?: ImageIcon() // Fallback to an empty icon if the image is not found
            if (icon == null) {
                // Fallback: If the icon is not found, use text as a backup
                text = "Stop"
                font = Font("Segoe UI", Font.BOLD, 14)
            } else {
                text = "" // No text when using an image icon
            }

            toolTipText = "Stop"
            horizontalAlignment = SwingConstants.CENTER // Ensure the icon is centered horizontally
            verticalAlignment = SwingConstants.CENTER   // Ensure the icon is centered vertically

            isContentAreaFilled = false
            isOpaque = false
            border = BorderFactory.createEmptyBorder() // Remove the border for a cleaner look
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
            background = Color(244, 244, 244)
            preferredSize = Dimension(40, 40) // Maintain square size

            // Add hover effect
            addChangeListener {
                background = if (model.isRollover) Color.LIGHT_GRAY else Color.WHITE
            }
        }

        val resetIcon = IconLoader.getIcon("/icon/reset.svg", javaClass)
        val resetButton = JButton("Reset").apply {
            icon = resetIcon ?: ImageIcon() // Fallback to an empty icon if the image is not found
            if (icon == null) {
                // Fallback: If the icon is not found, use text as a backup
                text = "Reset"
                font = Font("Segoe UI", Font.BOLD, 14)
            } else {
                text = "" // No text when using an image icon
            }

            toolTipText = "Reset"
            horizontalAlignment = SwingConstants.CENTER // Ensure the icon is centered horizontally
            verticalAlignment = SwingConstants.CENTER   // Ensure the icon is centered vertically

            isContentAreaFilled = false
            isOpaque = false
            border = BorderFactory.createEmptyBorder() // Remove the border for a cleaner look
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
            background = Color(244, 244, 244)
            preferredSize = Dimension(40, 40) // Maintain square size

            // Add hover effect
            addChangeListener {
                background = if (model.isRollover) Color.LIGHT_GRAY else Color.WHITE
            }
        }

        val sonarAllIcon = IconLoader.getIcon("/icon/sonar_icon.svg", javaClass)
        val sonarButtonAll = JButton().apply {
            icon = sonarAllIcon ?: ImageIcon() // Fallback to an empty icon if the image is not found
            if (icon == null) {
                // Fallback: If the icon is not found, use text as a backup
                text = "SonarLint All Files"
                font = Font("Segoe UI", Font.BOLD, 14)
            } else {
                text = "" // No text when using an image icon
            }

            toolTipText = "SonarLint analyze entire project"
            horizontalAlignment = SwingConstants.CENTER // Ensure the icon is centered horizontally
            verticalAlignment = SwingConstants.CENTER   // Ensure the icon is centered vertically

            isContentAreaFilled = false
            isOpaque = false
            border = BorderFactory.createEmptyBorder() // Remove the border for a cleaner look
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
            background = Color(244, 244, 244)
            preferredSize = Dimension(40, 40) // Maintain square size

            // Add hover effect
            addChangeListener {
                background = if (model.isRollover) Color.LIGHT_GRAY else Color.WHITE
            }
        }

        val sendStopCardPanel = JPanel(CardLayout()).apply {
            add(sendButton, "Send")
            add(stopButton, "Stop")
            isOpaque = false
        }
        val cardLayout = sendStopCardPanel.layout as CardLayout
        cardLayout.show(sendStopCardPanel, "Send")

        val buttonPanel = JPanel(GridLayout(3, 1, 2, 2)).apply {
            add(sendStopCardPanel)
            add(resetButton)
            add(sonarButtonAll)
            sendStopCardPanel.preferredSize = Dimension(40, 30)
            resetButton.preferredSize = Dimension(40, 30)
            sonarButtonAll.preferredSize = Dimension(40, 30)
            background = Color(244, 244, 244)
        }

        resetButton.apply {
            addActionListener {
                inputArea.text = "" // Clear the input area
                addChatMessage(
                    chatHistoryPanel,
                    "Please wait for AutoCodeRover to be fully reset.",
                    isSystemMessage = true,
                    hasMaxHeight = true
                )
                resetChat(project, toolWindow, chatHistoryPanel, sendStopCardPanel, pausingLine)
            }
        }

        // Create a panel to contain the input area and button panel
        val inputAndButtonPanel = JPanel(GridBagLayout()).apply {
            background = Color(244, 244, 244) // Ensure consistent background
        }

        // Use GridBagConstraints to align components properly
        val gbc = GridBagConstraints().apply {
            fill = GridBagConstraints.BOTH // Make components fill the allocated space
            weightx = 1.0 // Allow the input area to take available space horizontally
            weighty = 1.0 // Maintain height consistency with the buttons
        }

        // Add the input area (with scroll pane) to the left side of the panel
        gbc.gridx = 0 // First column
        gbc.insets = Insets(0, 5, 0, 5) // Add space between input area and buttons
        inputAndButtonPanel.add(inputScrollPane, gbc)

        // Add the button panel to the right side of the input-and-button panel
        gbc.gridx = 1 // Second column
        gbc.weightx = 0.0 // Do not expand button panel horizontally
        gbc.insets = Insets(0, 0, 0, 0) // No extra padding for buttons
        inputAndButtonPanel.add(buttonPanel, gbc)

        // Combine input panel and scroll button in a bottom panel
        val bottomPanel = JPanel(BorderLayout()).apply {
            add(pausingLinePanel, BorderLayout.NORTH)
            add(inputAndButtonPanel, BorderLayout.CENTER)
            background = Color(244,244,244)
        }

        val mainPanel = JPanel(BorderLayout()).apply {
            add(layeredPane, BorderLayout.CENTER) // Use the layered pane here
            add(bottomPanel, BorderLayout.SOUTH)
            background = Color(244, 244, 244)
            isOpaque = true
        }

        stopButton.addActionListener {
            // Add logic to cancel request
            CoroutineScope(Dispatchers.IO).launch {
                stopButton.isEnabled = false
                addChatMessage(
                    chatHistoryPanel,
                    "Please wait for AutoCodeRover to be fully stopped.",
                    isSystemMessage = true,
                    hasMaxHeight = true
                )
                sendStopRequestToAutoCodeRover(ideRunId, chatHistoryPanel)
                try {
                    logger.info("parentJob: $parentJob")
                    parentJob.cancel()
                    logger.info("current job: $currentJob")
                    currentJob?.cancel()

                } catch (e: CancellationException) {
                    logger.info("Coroutine canceled: ${e.message}")
                } finally {
                    isACRRunning = false
                    logger.info("1")
                    stopButton.isEnabled = true
                    hidePausingLine(pausingLine)
                }
            }
        }

        // Initial greetings and prompt buttons
        addChatMessage(
            chatHistoryPanel,
            "I'm your AutoCodeRover assistant. Enter a prompt or choose a suggestion to start a conversation.",
            isSystemMessage = true,
            isFirstMessage = true,
            hasMaxHeight = true
        )
        addPromptButtons(chatHistoryPanel)
        chatHistoryPanel.revalidate()
        chatHistoryPanel.repaint()

        // Send button action
        sendButton.addActionListener {
            val settings = ACRToolWindowSettings.getInstance(project).state
            val missingFields = mutableListOf<String>()

            if (settings.autocoderoverAPIKey.isNullOrEmpty()) {
                missingFields.add("API Key")
            }
            if (settings.autocoderoverAPIUrl.isNullOrEmpty()) {
                missingFields.add("API URL")
            }
            if (settings.projectID.isNullOrEmpty()) {
                missingFields.add("Project ID")
            }
            if (settings.LLMKeyName.isNullOrEmpty()) {
                missingFields.add("LLM Key Name")
            }
            if (settings.provider.isNullOrEmpty()) {
                missingFields.add("Provider")
            }
            if (settings.model.isNullOrEmpty()) {
                missingFields.add("Model")
            }

            if (missingFields.isNotEmpty()) {
                val missingFieldsMessage = "Please set up the following fields in the AutoCodeRover Plugin Settings: ${missingFields.joinToString(", ")}."

                Messages.showMessageDialog(
                    project,
                    missingFieldsMessage,
                    "Setup Required",
                    Messages.getWarningIcon()
                )
                return@addActionListener // Stop further processing
            }

            val userInput = inputArea.text.trim()

            if (userInput.isNotEmpty()) {
                if (userInput.equals("/reset", ignoreCase = true)) {
                    // Handle reset functionality
                    inputArea.text = ""
                    resetChat(project, toolWindow, chatHistoryPanel, sendStopCardPanel, pausingLine)
                } else {
                    if (awaitingBugDescription || isInFixOrAddMode) {
                        addChatMessage(
                            chatHistoryPanel,
                            "$userInput",
                            isSystemMessage = false,
                            hasMaxHeight = true
                        )
                        inputArea.text = ""
                        if (awaitingBugDescription) {
                            bugDescription = userInput
                            processBugWithAutoCodeRover(
                                bugDescription, chatHistoryPanel, project, type = "bug fixing",
                                sendStopCardPanel, pausingLine
                            )
                            awaitingBugDescription = false
                        } else if (isInFixOrAddMode) {
                            featureDescription = userInput
                            processBugWithAutoCodeRover(
                                featureDescription,
                                chatHistoryPanel,
                                project,
                                type = "feature addition",
                                sendStopCardPanel, pausingLine
                            )
                            isInFixOrAddMode = false
                        }
                    } else if (awaitingUserFeedback) {
                        addChatMessage(chatHistoryPanel, "$userInput", isSystemMessage = false, hasMaxHeight = true)
                        inputArea.text = ""
                        processFeedbackWithAutoCodeRover(userInput, model_resp_id, stepName, ideRunId, chatHistoryPanel, project, sendStopCardPanel, pausingLine)
                        awaitingUserFeedback = false
                    } else {
                        JOptionPane.showMessageDialog(null, "Please click prompt buttons first!")
                    }
                }
            }

            // Auto-scroll to the bottom after sending a message
            SwingUtilities.invokeLater {
                chatHistoryScrollPane.verticalScrollBar.value = chatHistoryScrollPane.verticalScrollBar.maximum
            }

        }

        return ChatPanelComponents(mainPanel, chatHistoryPanel, sendStopCardPanel, sonarButtonAll, pausingLine)
    }

    private fun toggleSendAndStopButtons(isWaiting: Boolean, sendStopCardPanel: JPanel,
                                         isSonarLint: Boolean = false, isSuccessful: Boolean = true, isSpinning: Boolean = false) {
        val cardLayout = sendStopCardPanel.layout as CardLayout
        if (isSpinning) {
            cardLayout.show(sendStopCardPanel, "Wait")
        } else {
            if (isWaiting) {
                cardLayout.show(sendStopCardPanel, "Stop")  // Show the stop button
            } else {
                if (!isSonarLint) {
                    cardLayout.show(sendStopCardPanel, "Send")  // Show the send button
                } else {
                    if (isSuccessful) {
                        cardLayout.show(sendStopCardPanel, "Success")  // Show the send button
                    } else {
                        cardLayout.show(sendStopCardPanel, "Failure")  // Show the stop button
                    }
                }
            }
        }
        sendStopCardPanel.revalidate()  // Ensure the UI is updated
        sendStopCardPanel.repaint()
    }


    private fun resetChat(project: Project,
                          toolWindow: ToolWindow,
                          chatHistoryPanel: JPanel,
                          sendStopCardPanel: JPanel,
                          pausingLine: JPanel) {
        stopAllProcessesAndListeners(chatHistoryPanel, sendStopCardPanel, pausingLine) {
            // Clear all chat history components
            chatHistoryPanel.removeAll()

            // Reset all the state variables
            buttonsClicked = false
            isInFixOrAddMode = false
            awaitingBugDescription = false
            bugDescription = ""
            featureDescription = ""
            ideRunId = ""
            awaitingUserFeedback = false
            model_resp_id = ""
            stepName = ""
            isACRRunning = false
            isStopOrReset = false

            // Revalidate and repaint the chatHistoryPanel to apply changes
            chatHistoryPanel.revalidate()
            chatHistoryPanel.repaint()

            // Re-add the initial greeting and prompt buttons
            addChatMessage(
                chatHistoryPanel,
                "I'm your AutoCodeRover assistant. Enter a prompt or choose a suggestion to start a conversation.",
                isSystemMessage = true,
                isFirstMessage = true,
                hasMaxHeight = true
            )
            addPromptButtons(chatHistoryPanel)

            SwingUtilities.invokeLater {
                parentJob = SupervisorJob()
                logger.info("parent Job is: $parentJob")
            }
        }
    }

    private fun stopAllProcessesAndListeners(chatHistoryPanel: JPanel,
                                             sendStopCardPanel: JPanel,
                                             pausingLine: JPanel,
                                             onComplete: () -> Unit) {
        // Stop the build failure listener
        CoroutineScope(Dispatchers.IO).launch {
            try {
                runAllSLJob?.cancel()
                logger.info("runAllSLJob: $runAllSLJob")
                logger.info("parentJob: $parentJob")
                parentJob.cancel()
                logger.info("current job: $currentJob")
                currentJob?.cancel()
                sendStopRequestToAutoCodeRover(ideRunId, chatHistoryPanel)
            } catch (e: CancellationException) {
                logger.info("Coroutine canceled: ${e.message}")
            } finally {
                hidePausingLine(pausingLine)
                if (isACRRunning) {
                    logger.info("2")
                    toggleSendAndStopButtons(false, sendStopCardPanel)
                }
                onComplete.invoke()
            }
        }
    }

    private fun addChatMessage(
        chatHistoryPanel: JPanel,
        message: String,
        isSystemMessage: Boolean,
        hasMaxHeight: Boolean = false,
        isFirstMessage: Boolean = false,
        isCode: Boolean = false,
        isResetMessage: Boolean = false,
        ideRunId: String = "",
        patchId: String = "",
        onComplete: CompletableDeferred<Unit>? = null // Optional callback for when the message is fully displayed
    ) {
        val maxWidth = 300 // Fixed width for chat bubbles
        val initialHeight = 30

        // Split message into chunks if too long
        var chunkedMessages = message.chunked(Int.MAX_VALUE)

        for (chunk in chunkedMessages) {
            // Create a component for the message text with dynamic sizing
            val messageComponent = if (isCode) {
                createCodeComponent(chunk, 350, initialHeight)
            } else if (isSystemMessage and !isFirstMessage) {
                createSystemComponent(chunk, 350, initialHeight)
            } else {
                createTextComponent(chunk, 350)
            }

            // Create the "Copy" button
            val copyLabel = createCopyButton(chunk, isCode, chatHistoryPanel)
            val feedbackIcon = createFeedbackButton(ideRunId, chatHistoryPanel)

            // Chat bubble panel with the message and copy button
            val bubblePanel = JPanel(BorderLayout()).apply {
                background = if (isSystemMessage) Color(199, 215, 244, 100) else Color(202, 197, 197)
                if (isCode) background = Color(40, 40, 40) // Code background
                isOpaque = false
                border = RoundedBorderWithShadow(5, background)
                add(messageComponent, BorderLayout.CENTER)

                putClientProperty("originalText", chunk)

                // Copy button in the top-right corner
                val buttonPanel = JPanel().apply {
                    layout = FlowLayout(FlowLayout.RIGHT, 5, 0)
                    isOpaque = false
                    if (ideRunId.isNotEmpty() && isCode) {
                        add(feedbackIcon)
                        feedbackIcon.putClientProperty("modelRespId", patchId)
                        feedbackIcon.putClientProperty("respTitle", "Patch Generation")
                    }
                    add(copyLabel)

                    if (ideRunId.isNotEmpty() && isCode) {
                        lateinit var thumbsUpLabel: JLabel
                        lateinit var thumbsDownLabel: JLabel

                        // Initialize the thumbs up button
                        thumbsUpLabel = createThumbsUpButton().apply {
                            addMouseListener(object : MouseAdapter() {
                                override fun mouseClicked(e: MouseEvent?) {
                                    if (!isEnabled) return // Prevent multiple clicks
                                    sendRatingToAutoCodeRover(ideRunId, 1, chatHistoryPanel)
                                    isEnabled = false // Disable this button
                                    thumbsDownLabel.isEnabled = false // Disable the other button
                                    background = Color(15, 101, 218) // Green color for thumbs up
                                    isOpaque = true
                                    repaint()
                                }
                            })
                        }

                        // Initialize the thumbs down button
                        thumbsDownLabel = createThumbsDownButton().apply {
                            addMouseListener(object : MouseAdapter() {
                                override fun mouseClicked(e: MouseEvent?) {
                                    if (!isEnabled) return // Prevent multiple clicks
                                    sendRatingToAutoCodeRover(ideRunId, 2, chatHistoryPanel)
                                    isEnabled = false // Disable this button
                                    thumbsUpLabel.isEnabled = false // Disable the other button
                                    background = Color(255, 69, 0) // Red color for thumbs down
                                    isOpaque = true
                                    repaint()
                                }
                            })
                        }                        // Only add thumbs up and thumbs down if it's a code message
                        add(thumbsUpLabel)
                        add(thumbsDownLabel)
                    }
                }

                add(buttonPanel, BorderLayout.EAST) // Place button without affecting the main text
            }

            val logoAndSpacerPanel = if (isSystemMessage) {
                createLogo()
            } else {
                createLogo(isSystemMessage = false)
            }

            val wrapperPanel = JPanel(BorderLayout()).apply {
                add(bubblePanel, BorderLayout.CENTER)
                add(logoAndSpacerPanel, BorderLayout.WEST)
                isOpaque = false
            }

            // Set the layout manager of chatHistoryPanel to BoxLayout
            chatHistoryPanel.layout = BoxLayout(chatHistoryPanel, BoxLayout.Y_AXIS)

            // Add the wrapper panel to the chat history panel
            chatHistoryPanel.add(wrapperPanel)

            // Add only one filler for consistent spacing
            chatHistoryPanel.add(Box.createRigidArea(Dimension(0, 10)))

            if (isCode) {
                val codePane = messageComponent as JTextPane
                codePane.text = ""
                messageComponent.revalidate()
                codePane.revalidate()

                // Adjust the height incrementally as the text is displayed
                SwingUtilities.invokeLater {
                    typewriterEffectForCode(codePane, chunk, isCode, isResetMessage) {
                        logger.info("Code fully displayed in JTextPane.") // Debug
                        recalculateHeights(chatHistoryPanel)
                        chatHistoryPanel.revalidate() // Ensure revalidation after first time
                        chatHistoryPanel.repaint()
                        onComplete?.complete(Unit)
                        // Call the onComplete callback if provided after the code is fully displayed
                    }
                }
            } else if (isSystemMessage and !isFirstMessage and !isResetMessage) {
                val codePane = messageComponent as JTextArea
                codePane.text = ""
                messageComponent.revalidate()
                codePane.revalidate()

                // Adjust the height incrementally as the text is displayed
                SwingUtilities.invokeLater {
                    typewriterEffectForSystemMessage(codePane, chunk, isCode, isResetMessage) {
                        logger.info("System message fully displayed in JTextPane.") // Debug
                        recalculateHeights(chatHistoryPanel)
                        chatHistoryPanel.revalidate() // Ensure revalidation after first time
                        chatHistoryPanel.repaint()
                        onComplete?.complete(Unit)
                        // Call the onComplete callback if provided after the code is fully displayed
                    }
                }
            } else {
                recalculateHeights(chatHistoryPanel)
                chatHistoryPanel.revalidate()
                chatHistoryPanel.repaint()
                onComplete?.complete(Unit)
            }

            chatHistoryPanel.revalidate()
            chatHistoryPanel.repaint()
        }

    }

    private fun createLogo(isSystemMessage: Boolean = true): JPanel {
        val acrIcon = if (isSystemMessage) {
            IconLoader.getIcon("/icon/acr_logo_vector.svg", javaClass)
        } else {
            IconLoader.getIcon("/icon/user.svg", javaClass)
        }
        // Create a label for the logo with the specified size
        val logoLabel = JLabel(acrIcon).apply {
            horizontalAlignment = SwingConstants.CENTER
            verticalAlignment = SwingConstants.CENTER
        }
        val spacer = Box.createRigidArea(Dimension(10, 0)) // A 10-pixel horizontal gap
        val logoAndSpacerPanel = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.X_AXIS)
            add(logoLabel) // Add the logo
            add(spacer) // Add the spacer for the gap
            isOpaque = false // Transparent background
        }
        return logoAndSpacerPanel
    }

    private fun createThumbsUpButton(): JLabel {
        val thumbsUpIcon = IconLoader.getIcon("/icon/thumbs_up_icon.svg", javaClass)

        return JLabel(thumbsUpIcon).apply {
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
            toolTipText = "Thumbs Up"
        }
    }

    private fun createThumbsDownButton(): JLabel {
        val thumbsDownIcon = IconLoader.getIcon("/icon/thumbs_down_icon.svg", javaClass)

        return JLabel(thumbsDownIcon).apply {
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
            toolTipText = "Thumbs Down"
        }
    }

    private fun createCopyButton(chunk: String, isCode: Boolean, component: Component): JLabel {
        val imageIcon = IconLoader.getIcon("/icon/copy2.svg", javaClass)
        if (imageIcon.iconWidth == -1) {
            logger.info("Image not loaded.")
        }

        return JLabel(imageIcon).apply {
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
            toolTipText = "Copy to clipboard"
            addMouseListener(object : MouseAdapter() {
                override fun mouseClicked(e: MouseEvent?) {
                    var copyMsg = chunk
                    val stringSelection = StringSelection(copyMsg)
                    val clipboard = Toolkit.getDefaultToolkit().systemClipboard
                    clipboard.setContents(stringSelection, null)
                }
            })
        }
    }

    private fun createTextComponent(text: String, maxWidth: Int): JTextArea {
        return JTextArea(text).apply {
            font = Font("Segoe UI", Font.PLAIN, 14) // Standard UI font
            foreground = Color.BLACK // Black text color for readability
            background = Color(199, 215, 244, 100) // Light gray background
            lineWrap = true // Enable word wrapping
            wrapStyleWord = true
            isEditable = false // Make the text area non-editable
            border = BorderFactory.createEmptyBorder(0, 0, 5, 5) // Add padding
            isOpaque = false
        }
    }

    private fun createSystemComponent(text: String, maxWidth: Int, initialHeight: Int): JTextArea {
        return JTextArea(text).apply {
            background = Color(199, 215, 244, 100) // Dark background for code
            foreground = Color.BLACK // Light text color
            font = Font("Segoe UI", Font.PLAIN, 14) // Monospace font for code
            lineWrap = true
            isOpaque = false
            isEditable = false
            border = BorderFactory.createEmptyBorder(0, 0, 8, 0)
            preferredSize = Dimension(400, initialHeight)
        }
    }


    private fun createCodeComponent(diffText: String, maxWidth: Int, initialHeight: Int): JTextPane {
        val textPane = JTextPane()
        textPane.isEditable = false
        textPane.background = Color(40, 40, 40) // Dark background for code
        textPane.foreground = Color(230, 230, 230) // Default light text color
        textPane.font = Font("Consolas", Font.PLAIN, 13) // Monospace font for code
        textPane.border = BorderFactory.createEmptyBorder(5, 5, 5, 5)
        textPane.preferredSize = Dimension(maxWidth, initialHeight)
        textPane.putClientProperty("isCodePanel", true)

        val doc = textPane.styledDocument

        // Define styles
        val defaultStyle = doc.addStyle("default", null).apply {
            StyleConstants.setForeground(this, Color(230, 230, 230)) // Default light text
        }
        val additionStyle = doc.addStyle("addition", null).apply {
            StyleConstants.setForeground(this, Color(0, 200, 0)) // Green for additions
        }
        val deletionStyle = doc.addStyle("deletion", null).apply {
            StyleConstants.setForeground(this, Color(200, 0, 0)) // Red for deletions
        }
        val metadataStyle = doc.addStyle("metadata", null).apply {
            StyleConstants.setForeground(this, Color(0, 120, 215)) // Blue for metadata
        }
        val contextStyle = doc.addStyle("context", null).apply {
            StyleConstants.setForeground(this, Color(150, 150, 150)) // Gray for context lines
        }

        // Parse the diff text and apply styles line by line
        diffText.lines().forEach { line ->
            if (line.startsWith("+") || line.startsWith("-")) {
                // Handle mixed content
                var currentStyle = if (line.startsWith("+")) additionStyle else deletionStyle
                line.forEachIndexed { index, char ->
                    if (char == '+' || char == '-') {
                        currentStyle = if (char == '+') additionStyle else deletionStyle
                        doc.insertString(doc.length, char.toString(), currentStyle)
                    } else {
                        doc.insertString(doc.length, char.toString(), contextStyle)
                    }
                }
                doc.insertString(doc.length, "\n", defaultStyle) // Add newline
            } else if (line.startsWith("@@") || line.startsWith("diff")) {
                doc.insertString(doc.length, "$line\n", metadataStyle) // Metadata
            } else {
                doc.insertString(doc.length, "$line\n", contextStyle) // Context lines
            }
        }

        return textPane
    }

    private fun typewriterEffectForCode(
        codePane: JTextPane,
        fullText: String,
        isCode: Boolean,
        isResetMessage: Boolean,
        onComplete: () -> Unit
    ) {
        val initialDelay = 10 // Initial delay in milliseconds between each character
        val speedUpTime = 5000L // Time (in ms) to switch to fast display
        val stringBuilder = StringBuilder()

        val startTime = System.currentTimeMillis()
        val doc = codePane.styledDocument // Use StyledDocument for incremental updates
        val timer = Timer(initialDelay, null)
        var isNewLine = true
        var prevType = ""

        timer.addActionListener {
            val nextCharIndex = stringBuilder.length

            if (nextCharIndex < fullText.length) {
                val nextChar = fullText[nextCharIndex]
                stringBuilder.append(nextChar)

                // Determine the style for the next character
                var currType = when {
                    nextChar == '+' && isNewLine -> "addition"
                    nextChar == '-' && isNewLine -> "deletion"
                    nextChar == '@' && isNewLine || stringBuilder.toString().startsWith("diff") -> "metadata"
                    nextChar == '\n' -> "reset"
                    else -> when {
                        !isNewLine -> "same"
                        else -> "not initialized"
                    }
                }

                var style = when {
                    currType == "not initialized" -> {
                        isNewLine = false
                        prevType = "context"
                        doc.getStyle("context")
                    }
                    currType == "reset" -> {
                        isNewLine = true
                        prevType = "context"
                        doc.getStyle("context")
                    }
                    currType == "same" -> doc.getStyle(prevType)
                    else -> {
                        isNewLine = false
                        prevType = currType
                        doc.getStyle(currType)
                    }
                }

                // Append the next character with the determined style
                SwingUtilities.invokeLater {
                    try {
                        doc.insertString(doc.length, nextChar.toString(), style)
                        adjustHeightWhileTypingCode(codePane, isCode)
                    } catch (e: Exception) {
                        e.printStackTrace()
                    }
                }

                codePane.revalidate()
                codePane.repaint()

                // Speed up after the specified time
                if (System.currentTimeMillis() - startTime > speedUpTime) {
                    SwingUtilities.invokeLater {
                        try {
                            // Append the remaining text character by character
                            fullText.substring(nextCharIndex + 1).forEach { char ->
                                var currType = when {
                                    char == '+' && isNewLine -> "addition"
                                    char == '-' && isNewLine -> "deletion"
                                    char == '@' && isNewLine || stringBuilder.toString().startsWith("diff") -> "metadata"
                                    char == '\n' -> "reset"
                                    else -> when {
                                        !isNewLine -> "same"
                                        else -> "not initialized"
                                    }
                                }

                                var charStyle = when {
                                currType == "not initialized" -> {
                                    isNewLine = false
                                    prevType = "context"
                                    doc.getStyle("context")
                                }
                                currType == "reset" -> {
                                    isNewLine = true
                                    prevType = "context"
                                    doc.getStyle("context")
                                }
                                currType == "same" -> doc.getStyle(prevType)
                                else -> {
                                    isNewLine = false
                                    prevType = currType
                                    doc.getStyle(currType)
                                }
                            }

                                doc.insertString(doc.length, char.toString(), charStyle)
                            }
                            adjustHeightWhileTypingCode(codePane, isCode)
                        } catch (e: Exception) {
                            e.printStackTrace()
                        }
                    }
                    timer.stop()
                    onComplete.invoke()
                }
            } else {
                timer.stop()
                onComplete.invoke()
            }
        }

        timer.start()
        SwingUtilities.invokeLater {
            adjustHeightWhileTypingCode(codePane, isCode)
        }
    }



    private fun adjustHeightWhileTypingCode(codePane: JTextPane, isCode: Boolean) {
        var height = 0

        try {
            // Traverse through the document to calculate the height
            for (i in 0 until codePane.document.length) {
                val rect = codePane.modelToView(i)
                if (rect != null) {
                    height = Math.max(height, rect.y + rect.height)
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }

        if (isCode) {
            height += 20 // Add some padding for code-specific styling
        }

        // Update JTextPane dimensions
        codePane.minimumSize = Dimension(codePane.width, height)
        codePane.maximumSize = Dimension(codePane.width, height)
        codePane.preferredSize = Dimension(codePane.width, height)
        codePane.size = Dimension(codePane.width, height)

        codePane.revalidate()
        codePane.repaint()
    }


    private fun typewriterEffectForSystemMessage(
        codePane: JTextArea,
        fullText: String,
        isCode: Boolean,
        isResetMessage: Boolean,
        onComplete: () -> Unit
    ) {
        val initialDelay = 10 // Initial delay in milliseconds between each character
        val speedUpDelay = 1   // Faster delay after 5 seconds
        val speedUpTime = 5000L // Time (in ms) to switch to fast display
        val stringBuilder = StringBuilder()

        // Record the start time of the effect
        val startTime = System.currentTimeMillis()

        // Timer for typing effect
        val timer = Timer(initialDelay, null)

        timer.addActionListener { e ->
            val nextCharIndex = stringBuilder.length

            if (nextCharIndex < fullText.length) {
                // Append one character at a time
                stringBuilder.append(fullText[nextCharIndex])
                val currentText = stringBuilder.toString()

                // Set the wrapped text to the JTextPane
                codePane.text = currentText

                // Adjust the height as the text grows
                SwingUtilities.invokeLater {
                    adjustHeightWhileTyping(codePane, isCode)
                }

                codePane.revalidate()
                codePane.repaint()

                // Check if 5 seconds have passed to speed up
                if (System.currentTimeMillis() - startTime > speedUpTime) {
                    // Switch to faster speed: display the rest of the message instantly
                    codePane.text = fullText
                    timer.stop()
                    onComplete.invoke() // Call the onComplete callback
                }
            } else {
                // Stop the timer when done
                timer.stop()
                onComplete.invoke() // Call the onComplete callback
            }
        }

        timer.start()

        SwingUtilities.invokeLater {
            adjustHeightWhileTyping(codePane, isCode)
        }
    }

    private fun recalculateHeights(chatHistoryPanel: JPanel) {
        val availableWidth = chatHistoryPanel.width - 40 // Subtract padding/margins

        for (component in chatHistoryPanel.components) {
            if (component is JPanel &&
                component.getClientProperty("isApplyPanel") != true &&
                component.getClientProperty("isCodePanel") != true &&
                component.getClientProperty("isSonarLintMessage") != true &&
                component.getClientProperty("isACRMessage") != true) { // wrapperPanel
                val wrapperPanel = component as JPanel
                val bubblePanel = wrapperPanel.getComponent(0) as? JPanel // Retrieve the bubblePanel

                if (bubblePanel != null &&
                    bubblePanel.getClientProperty("isApplyPanel") != true &&
                    bubblePanel.getClientProperty("isCodePanel") != true) {
                    // Retrieve the original text from the bubblePanel's client property
                    val originalText = bubblePanel.getClientProperty("originalText") as? String
                    if (!originalText.isNullOrEmpty()) {
                        val messageComponent = bubblePanel.getComponent(0) // Get the text component
                        if (messageComponent is JTextArea || messageComponent is JTextPane) {
                            val wrappedHeight = calculateWrappedTextHeight(
                                originalText,
                                messageComponent.getFontMetrics(messageComponent.font),
                                availableWidth
                            )
                            bubblePanel.maximumSize = Dimension(availableWidth, wrappedHeight + 20)
                            bubblePanel.preferredSize = bubblePanel.maximumSize

                            // Adjust the wrapperPanel size accordingly
                            wrapperPanel.maximumSize = bubblePanel.maximumSize
                            wrapperPanel.preferredSize = bubblePanel.preferredSize
                        }
                    }
                }
            }
        }
        chatHistoryPanel.revalidate()
        chatHistoryPanel.repaint()
    }



    private fun calculateWrappedTextHeight(text: String, fontMetrics: FontMetrics, maxWidth: Int): Int {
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

    // Properly adjust height while typing
    private fun adjustHeightWhileTyping(codePane: JTextArea, isCode: Boolean) {
        val view = codePane.ui.getRootView(codePane) // Get the root view of the JTextPane's content
        var height = 0

        try {
            // Traverse through the entire document to calculate the height based on rendered content
            for (i in 0 until codePane.document.length) {
                val r = codePane.modelToView2D(i)
                if (r != null) {
                    height = Math.max(height, r.bounds.y + r.bounds.height)
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }

        if (isCode) {
            height += 20 // Add some padding for code-specific styling
        }

        // Set the JTextPane dimensions based on the calculated height
        codePane.minimumSize = Dimension(codePane.width, height)
        codePane.maximumSize = Dimension(codePane.width, height)
        codePane.size = Dimension(codePane.width, height)

        codePane.revalidate()
        codePane.repaint()
    }

    private fun createFeedbackButton(runId: String, chatHistoryPanel: JPanel): JLabel {
        val imageIcon = IconLoader.getIcon("/icon/feedback.svg", javaClass)
        if (imageIcon.iconWidth == -1) {
            logger.info("Feedback image not loaded.")
        }

        return JLabel(imageIcon).apply {
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
            toolTipText = "Provide feedback"
            border = BorderFactory.createEmptyBorder(5, 10, 5, 0)

            addMouseListener(object : MouseAdapter() {
                override fun mouseClicked(e: MouseEvent?) {
                    val respId = getClientProperty("modelRespId") as? String
                    val respTitle = getClientProperty("respTitle") as? String
                    logger.info("Feedback clicked for modelRespId: $respId")
                    isInFixOrAddMode = false
                    awaitingUserFeedback = true
                    ideRunId = runId
                    if (respId != null) {
                        model_resp_id = respId
                    }
                    if (respTitle == "Patch Generation") {
                        stepName = "WP"
                    } else {
                        stepName = "CR"
                    }
                    removePromptButton(chatHistoryPanel)
                    addChatMessage(
                        chatHistoryPanel,
                        "Your are providing feedback on:\n $respTitle",
                        isSystemMessage = true,
                        isResetMessage = true,
                        hasMaxHeight = true
                    )
                }
            })
        }
    }

    private fun createRunSLButton(chatHistoryPanel: JPanel, project: Project, pausingLine: JPanel): JLabel {
        val imageIcon = IconLoader.getIcon("/icon/runSonarLint.svg", javaClass)
        if (imageIcon.iconWidth == -1) {
            logger.info("run SonarLint image not loaded.")
        }

        return JLabel(imageIcon).apply {
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
            toolTipText = "Ask ACR to fix this issue"
            border = BorderFactory.createEmptyBorder(5, 10, 5, 0)

            addMouseListener(object : MouseAdapter() {
                override fun mouseClicked(e: MouseEvent?) {
                    val description = getClientProperty("description") as String
                    val sendStopCardPanel = getClientProperty("sendStopCardPanel") as JPanel
                    val titlePanel = getClientProperty("titlePanel") as JPanel
                    val runningBorder = ProgressBorder(thickness = 3f)

                    // This is only for processing one issue in the SonarLint
                    // It will not resetChatHistory, and remove pauseLine, remove prompt buttons
                    removePromptButton(chatHistoryPanel)
                    currentJob = CoroutineScope(Dispatchers.IO).launch {
                        val messageCompletion = CompletableDeferred<Unit>()
                        titlePanel.border = runningBorder
                        val timer = Timer(50) {
                            // Increase the phase to cycle the hue
                            runningBorder.phase += 0.01f
                            // Request the panel to repaint with the new color
                            titlePanel.repaint()
                        }
                        timer.start()
                        processBugWithAutoCodeRover(
                            description, chatHistoryPanel, project, type = "bug fixing",
                            sendStopCardPanel, pausingLine, isSonarLint = true, onComplete = messageCompletion
                        )
                        messageCompletion.await()
                        isInFixOrAddMode = false
                        titlePanel.border = BorderFactory.createLineBorder(Color(220, 220, 220), 1)
                        timer.stop()
                        hidePausingLine(pausingLine)
                        resetPromptButtons(chatHistoryPanel)
                    }
                }
            })
        }
    }

    private fun createStopSLButton(chatHistoryPanel: JPanel, pausingLine: JPanel): JLabel {
        val imageIcon = IconLoader.getIcon("/icon/stop.svg", javaClass)
        if (imageIcon.iconWidth == -1) {
            logger.info("Stop icon not loaded.")
        }

        return JLabel(imageIcon).apply {
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
            toolTipText = "Stop"
            border = BorderFactory.createEmptyBorder(5, 10, 5, 0)

            addMouseListener(object : MouseAdapter() {
                override fun mouseClicked(e: MouseEvent?) {
                    val sendStopCardPanel = getClientProperty("sendStopCardPanel") as JPanel
                    val runId = sendStopCardPanel.getClientProperty("runId") as String
                    // This is only for processing one issue in the SonarLint
                    // It will not resetChatHistory, and remove pauseLine
                    var stopButton: JLabel
                    sendStopCardPanel.components.first { it.isVisible }.let {
                        stopButton = it as JLabel
                        stopButton.isEnabled = false
                    }
                    addChatMessage(
                        chatHistoryPanel,
                        "Please wait for AutoCodeRover to be fully stopped.",
                        isSystemMessage = true,
                        hasMaxHeight = true
                    )
                    CoroutineScope(Dispatchers.IO).launch {
                        sendStopRequestToAutoCodeRover(runId, chatHistoryPanel)
                        try {
                            logger.info("parentJob: $parentJob")
                            parentJob.cancel()
                            logger.info("current job: $currentJob")
                            currentJob?.cancel()
                        } catch (e: CancellationException) {
                            logger.info("Coroutine canceled: ${e.message}")
                        } finally {
                            isACRRunning = false
                            stopButton.isEnabled = true
                            hidePausingLine(pausingLine)
                        }
                        isInFixOrAddMode = false
                    }
                }
            })
        }
    }

    private fun processBugWithAutoCodeRover(
        description: String,
        chatHistoryPanel: JPanel,
        project: Project,
        type: String,
        sendStopCardPanel: JPanel,
        pausingLine: JPanel,
        isSonarLint: Boolean = false,
        onComplete: CompletableDeferred<Unit>? = null // Add an optional onComplete callback
    ) {
        ApplicationManager.getApplication().executeOnPooledThread {
            var repoUrl: String? = null

            try {
                val (url, _) = getCurrentRepoInfo(project)
                repoUrl = url
            } catch (e: Exception) {
                currentJob = CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
                    try {
                        SwingUtilities.invokeLater {
                            JOptionPane.showMessageDialog(null, "Error retrieving repository URL: ${e.message}")
                            addChatMessage(chatHistoryPanel, "Error retrieving repository URL.", isSystemMessage = true, hasMaxHeight = true)
                            if (!isSonarLint) {
                                resetPromptButtons(chatHistoryPanel)
                            }
                            // Call onComplete even if an error occurred
                            onComplete?.complete(Unit)
                        }
                    } catch (e: CancellationException) {
                        logger.info("Job is canceled.")
                    }
                }
                return@executeOnPooledThread
            }

            if (repoUrl.isNullOrEmpty()) {
                currentJob = CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
                    try {
                        SwingUtilities.invokeLater {
                            addChatMessage(
                                chatHistoryPanel,
                                "Error: Unable to retrieve repository URL.",
                                isSystemMessage = true,
                                hasMaxHeight = true
                            )
                            if (!isSonarLint) {
                                resetPromptButtons(chatHistoryPanel)
                            }
                            onComplete?.complete(Unit)
                        }
                    } catch (e: CancellationException) {
                        onComplete?.complete(Unit)
                        logger.info("Job is canceled.")
                    }
                }
                return@executeOnPooledThread
            }

            currentJob = CoroutineScope(Dispatchers.IO).launch {
                logger.info("11111 current job: $currentJob")
                try {
                    isACRRunning = true
                    toggleSendAndStopButtons(true, sendStopCardPanel)
                    val (responseUrl, runId) = sendRequestToAutoCodeRover(project, repoUrl!!, description, type)
                    if (isSonarLint) {
                        sendStopCardPanel.putClientProperty("runId", runId)
                    }
                    if (responseUrl != null) {
                        val rawResponse = subscribeToAutoCodeRoverUpdates(responseUrl, chatHistoryPanel, pausingLine)
                        val modelResponse = rawResponse.messages
                        val diffMessage = rawResponse.diff
                        val patchId = rawResponse.respId
                        val feedbackIcon = createFeedbackButton(ideRunId, chatHistoryPanel)
                        val logo = createLogo()

                        SwingUtilities.invokeLater {
                            isACRRunning = false
                            if (!isSonarLint) {
                                toggleSendAndStopButtons(false, sendStopCardPanel)
                                hidePausingLine(pausingLine)
                            }
                            currentJob = CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
                                logger.info("22222 current job: $currentJob")
                                val messageCompletion = CompletableDeferred<Unit>()
                                try {
                                    ensureActive()
                                    if (diffMessage == "") {
                                        logger.info("ACR run is stopped or reset.")
                                    }
                                    else if (diffMessage == null || patchId == null) {
                                        logger.info("diff message is null")
                                        if (isSonarLint) {
                                            toggleSendAndStopButtons(false, sendStopCardPanel, isSonarLint = true, isSuccessful = false)
                                        }
                                        addACRMessages(modelResponse, chatHistoryPanel, feedbackIcon, logo)
                                        addChatMessage(chatHistoryPanel, "No patch returned from ACR.", isSystemMessage = true, hasMaxHeight = true)
                                        if (!isSonarLint) {
                                            resetPromptButtons(chatHistoryPanel)
                                        }
                                    }
                                    else if (!diffMessage.startsWith("Error receiving updates:")) {
                                        if (isSonarLint) {
                                            toggleSendAndStopButtons(false, sendStopCardPanel, isSonarLint = true, isSuccessful = true)
                                        }
                                        addACRMessages(modelResponse, chatHistoryPanel, feedbackIcon, logo)
                                        addChatMessage(
                                            chatHistoryPanel,
                                            diffMessage,
                                            ideRunId = ideRunId,
                                            patchId = patchId,
                                            isSystemMessage = true,
                                            isCode = true,
                                            onComplete = messageCompletion
                                        )

                                        messageCompletion.await()
                                        ensureActive()
                                        addApplyButtons(chatHistoryPanel, diffMessage, project, ideRunId)

                                        if (!isSonarLint) {
                                            resetPromptButtons(chatHistoryPanel)
                                        }
                                    }

                                } catch (e: Exception) {
                                    logger.info("Coroutine was canceled.")
                                }
                            }
                            onComplete?.complete(Unit)
                        }
                    } else {
                        SwingUtilities.invokeLater {
                            isACRRunning = false
                            if (!isSonarLint) {
                                toggleSendAndStopButtons(false, sendStopCardPanel)
                            } else {
                                toggleSendAndStopButtons(false, sendStopCardPanel, isSonarLint = true, isSuccessful = false)
                            }
                            currentJob = CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
                                try {
                                    addChatMessage(
                                        chatHistoryPanel,
                                        "Error: Failed to initiate AutoCodeRover process.",
                                        isSystemMessage = true,
                                        hasMaxHeight = true
                                    )
                                    if (!isSonarLint) {
                                        resetPromptButtons(chatHistoryPanel)
                                    }
                                } catch (e: CancellationException) {
                                    logger.info("Job is canceled.")
                                }
                            }
                            onComplete?.complete(Unit)
                        }
                    }
                } catch (e: Exception) {
                    SwingUtilities.invokeLater {
                        isACRRunning = false
                        if (!isSonarLint) {
                            toggleSendAndStopButtons(false, sendStopCardPanel)
                        } else {
                            toggleSendAndStopButtons(false, sendStopCardPanel, isSonarLint = true, isSuccessful = false)
                        }
                        currentJob = CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
                            try {
                                if (!isSonarLint) {
                                    resetPromptButtons(chatHistoryPanel)
                                }
                            } catch (e: CancellationException) {
                                logger.info("Job is canceled.")
                            }
                        }
                        onComplete?.complete(Unit)
                    }
                }
            }
        }
    }

    private fun processFeedbackWithAutoCodeRover(
        feedback: String,
        model_resp_id: String,
        stepName: String,
        ideRunId: String,
        chatHistoryPanel: JPanel,
        project: Project,
        sendStopCardPanel: JPanel,
        pausingLine: JPanel,
        onComplete: (() -> Unit)? = null // Add an optional onComplete callback
    ) {
        ApplicationManager.getApplication().executeOnPooledThread {

            CoroutineScope(Dispatchers.IO).launch {
                try {
                    isACRRunning = true
                    toggleSendAndStopButtons(true, sendStopCardPanel)
                    val responseUrl = sendFeedbackToAutoCodeRover(ideRunId, feedback, model_resp_id, stepName, chatHistoryPanel)
                    if (responseUrl != null) {
                        val rawResponse = subscribeToAutoCodeRoverUpdates(responseUrl, chatHistoryPanel, pausingLine)
                        val modelResponse = rawResponse.messages
                        val diffMessage = rawResponse.diff
                        val patchId = rawResponse.respId
                        val feedbackIcon = createFeedbackButton(ideRunId, chatHistoryPanel)
                        val logo = createLogo()

                        SwingUtilities.invokeLater {
                            isACRRunning = false
                            toggleSendAndStopButtons(false, sendStopCardPanel)
                            currentJob = CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
                                val messageCompletion = CompletableDeferred<Unit>()
                                try {
                                    ensureActive()
                                    if (diffMessage == null || patchId == null) {
                                        logger.info("diff message is null")
                                        addACRMessages(modelResponse, chatHistoryPanel, feedbackIcon, logo)
                                        addChatMessage(chatHistoryPanel, "No patch returned from ACR.", isSystemMessage = true, hasMaxHeight = true)
                                        resetPromptButtons(chatHistoryPanel)
                                    }
                                    else if (!diffMessage.startsWith("Error receiving updates:")) {
                                        addACRMessages(modelResponse, chatHistoryPanel, feedbackIcon, logo)
                                        addChatMessage(
                                            chatHistoryPanel,
                                            diffMessage,
                                            ideRunId = ideRunId,
                                            patchId = patchId,
                                            isSystemMessage = true,
                                            isCode = true,
                                            onComplete = messageCompletion
                                        )

                                        messageCompletion.await()
                                        ensureActive()
                                        addApplyButtons(chatHistoryPanel, diffMessage, project, ideRunId)

                                        // Defer the reset prompt until after the "Apply" button is added, again only if resetting hasn't been triggered
                                        resetPromptButtons(chatHistoryPanel)
                                    }

                                } catch (e: Exception) {
                                    logger.info("Coroutine was canceled.")
                                }
                            }
                        }

                    } else {
                        SwingUtilities.invokeLater {
                            isACRRunning = false
                            toggleSendAndStopButtons(false, sendStopCardPanel)
                            currentJob = CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
                                try {
                                    addChatMessage(
                                        chatHistoryPanel,
                                        "Error: Failed to initiate AutoCodeRover process.",
                                        isSystemMessage = true,
                                        hasMaxHeight = true
                                    )
                                    resetPromptButtons(chatHistoryPanel)
                                } catch (e: CancellationException) {
                                    logger.info("Job is canceled.")
                                }
                            }
                        }
                    }

                } catch (e: Exception) {
                    SwingUtilities.invokeLater {
                        isACRRunning = false
                        toggleSendAndStopButtons(false, sendStopCardPanel)
                        currentJob = CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
                            try {
                                resetPromptButtons(chatHistoryPanel)
                            } catch (e: CancellationException) {
                                logger.info("Job is canceled.")
                            }
                        }
                    }
                } finally {
                    // Ensure onComplete is invoked no matter what, after the process is finished
                    onComplete?.invoke()
                }
            }
        }

    }

    private fun sendRatingToAutoCodeRover(ideRunId: String, rating: Int, chatHistoryPanel: JPanel): Boolean {
        val apiUrl = settings.autocoderoverAPIUrl + "/ide/jetbrains/repo/task/rate"
        val url = URL(apiUrl)

        // Ensure the connection is HTTPS
        if (url.protocol != "https") {
            addChatMessage(chatHistoryPanel, "The API URL is not HTTPS, which is insecure.", isSystemMessage = true, hasMaxHeight = true)
            return false
        }

        val connection = (url.openConnection() as HttpsURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Content-Type", "application/json")

            // Add the acr-auth-token header for authentication
            setRequestProperty("acr-auth-token", settings.autocoderoverAPIKey)

            // Use the default SSL context and hostname verifier
            sslSocketFactory = HttpsURLConnection.getDefaultSSLSocketFactory()
            hostnameVerifier = HttpsURLConnection.getDefaultHostnameVerifier()
        }

        val jsonInputString = """{
        "ideRunId": "$ideRunId",
        "rating": "$rating"
    }"""

        return try {
            // Write data to the output stream
            connection.outputStream.use { os ->
                val input = jsonInputString.toByteArray(Charsets.UTF_8)
                os.write(input, 0, input.size)
            }

            val responseCode = connection.responseCode
            logger.info("HTTP Response Code from Rating API: $responseCode")

            if (responseCode in 200..299) {
                val response = BufferedReader(InputStreamReader(connection.inputStream)).readText()
                logger.info("Rating request response: $response")
                true
            } else {
                val errorMessage = BufferedReader(InputStreamReader(connection.errorStream)).readText()
                logger.info("Error message from Rating API: $errorMessage")
                addChatMessage(chatHistoryPanel, "Error sending user's rating: HTTP $responseCode\n$errorMessage", isSystemMessage = true, hasMaxHeight = true)
                resetPromptButtons(chatHistoryPanel)
                false
            }
        } catch (e: Exception) {
            addChatMessage(chatHistoryPanel, "Error sending user's rating: ${e.message}", isSystemMessage = true, hasMaxHeight = true)
            resetPromptButtons(chatHistoryPanel)
            false
        } finally {
            connection.disconnect()
        }
    }

    private fun sendStopRequestToAutoCodeRover(ideRunId: String, chatHistoryPanel: JPanel): Boolean {
        val apiUrl = settings.autocoderoverAPIUrl + "/ide/jetbrains/repo/task/stop"
        val url = URL(apiUrl)
        // Ensure the connection is HTTPS
        if (url.protocol != "https") {
            addChatMessage(chatHistoryPanel, "The API URL is not HTTPS, which is insecure.", isSystemMessage = true, hasMaxHeight = true)
            return false
        }

        val connection = (url.openConnection() as HttpsURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Content-Type", "application/json")

            // Add the acr-auth-token header for authentication
            setRequestProperty("acr-auth-token", settings.autocoderoverAPIKey)

            // Use the default SSL context and hostname verifier
            sslSocketFactory = HttpsURLConnection.getDefaultSSLSocketFactory()
            hostnameVerifier = HttpsURLConnection.getDefaultHostnameVerifier()
        }

        // JSON input with ideRunId
        val jsonInputString = """{
        "ideRunId": "$ideRunId"
    }"""

        return try {
            // Write data to output stream
            connection.outputStream.use { os ->
                val input = jsonInputString.toByteArray(Charsets.UTF_8)
                os.write(input, 0, input.size)
            }

            // Get the HTTP response code after writing the output
            val responseCode = connection.responseCode
            logger.info("HTTP Response Code from STOP API: $responseCode")

            if (responseCode in 200..299) {
                // Success: Read the response
                val response = BufferedReader(InputStreamReader(connection.inputStream)).readText()
                logger.info("Stop request response: $response")
                return true
            } else {
                // Handle error response codes
                val errorMessage = BufferedReader(InputStreamReader(connection.errorStream)).readText()
                logger.info("Error message from STOP API: $errorMessage")
                addChatMessage(chatHistoryPanel, "Error: HTTP $responseCode\n$errorMessage", isSystemMessage = true, hasMaxHeight = true)
                resetPromptButtons(chatHistoryPanel)
                return false
            }
        } catch (e: Exception) {
            addChatMessage(chatHistoryPanel, "Error sending stop request: ${e.message}", isSystemMessage = true, hasMaxHeight = true)
            resetPromptButtons(chatHistoryPanel)
            return false
        } finally {
            connection.disconnect()
        }
    }

    private fun getCurrentIDE(): String {
        val appInfo = ApplicationInfo.getInstance()
        return appInfo.versionName
    }

    private fun getCurrentFileLanguage(project: Project): String? {
        return ApplicationManager.getApplication().runReadAction<String?> {
            val editor = FileEditorManager.getInstance(project).selectedTextEditor
            val virtualFile = editor?.virtualFile ?: return@runReadAction null
            val psiFile: PsiFile? = PsiManager.getInstance(project).findFile(virtualFile)
            val detectedLanguage = psiFile?.language?.displayName?.lowercase() ?: return@runReadAction null

            // Mapping variations of language names
            return@runReadAction when (detectedLanguage) {
                "python" -> "python"
                "c" -> "c"
                "c++", "cpp" -> "c++"
                "java" -> "java"
                "javascript", "js" -> "javascript"
                "typescript", "ts" -> "typescript"
                "php" -> "php"
                "go", "golang" -> "go"
                else -> null // If the language is not in the available list
            }
        }
    }

    private fun getOpenFiles(project: Project): List<String> {
        val fileEditorManager = FileEditorManager.getInstance(project)
        val openFiles: Array<VirtualFile> = fileEditorManager.openFiles
        return openFiles.map { file -> fileEditorManager.project.basePath?.let { basePath -> file.path.removePrefix("$basePath/") } ?: file.path }
    }


    private fun escapeSpecialCharacters(input: String): String {
        val sb = StringBuilder()
        for (char in input) {
            when (char) {
                '\\' -> sb.append("\\\\") // Escape backslashes
                '"' -> sb.append("\\\"")  // Escape double quotes
                '\b' -> sb.append("\\b")  // Escape backspace
                '\n' -> sb.append("\\n")  // Escape newline
                '\r' -> sb.append("\\r")  // Escape carriage return
                '\t' -> sb.append("\\t")  // Escape tab
                '\u000C' -> sb.append("\\f")  // Escape form feed
                else -> {
                    // Check if the character is a control character
                    if (char.isISOControl()) {
                        sb.append(String.format("\\u%04x", char.code))  // Unicode escape
                    } else {
                        sb.append(char)
                    }
                }
            }
        }
        return sb.toString()
    }

    private fun getCurrentProjectPath(): String? {
        // Get the currently open project
        val project = ProjectManager.getInstance().openProjects.firstOrNull() ?: return null

        // Get the base path of the project
        return project.basePath
    }

    private fun sendRequestToAutoCodeRover(project: Project, repoUrl: String, description: String, type: String): Pair<String?, String?> {
        val IDEName = getCurrentIDE()
        logger.info("The IDE is $IDEName")

        val fileLanguage = getCurrentFileLanguage(project) ?: "unknown"
        logger.info("The current open file is in: $fileLanguage")

        val branch = getLatestBranch(project)
        logger.info("The current branch in remote is: $branch")

        val localPath = getCurrentProjectPath()
        logger.info("The current project local path is: $localPath")

        val apiUrl = settings.autocoderoverAPIUrl + "/ide/jetbrains/repo/task"
        val url = URL(apiUrl)
        // Ensure the connection is HTTPS
        if (url.protocol != "https") {
            return Pair(null, null)
        }

        val connection: HttpsURLConnection
        try {
            logger.info("[DEBUG] Opening HTTPS connection...")
            connection = url.openConnection() as HttpsURLConnection

            logger.info("[DEBUG] Configuring HTTPS connection...")
            connection.requestMethod = "POST"
            connection.doOutput = true

            logger.info("[DEBUG] Setting request headers...")
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("acr-auth-token", settings.autocoderoverAPIKey)
            logger.info("[DEBUG] Headers set: Content-Type=application/json, acr-auth-token=[REDACTED]")

            logger.info("[DEBUG] Setting SSL context and hostname verifier...")
            connection.sslSocketFactory = HttpsURLConnection.getDefaultSSLSocketFactory()
            connection.hostnameVerifier = HttpsURLConnection.getDefaultHostnameVerifier()

        } catch (e: IOException) {
            logger.info("[ERROR] Failed to establish HTTPS connection.")
            e.printStackTrace()
            return Pair(null, null)
        }

        var parsed_description = description

        val references = constructReferenceString(parsed_description, project)
        logger.info("The references are: $references")
        if (references != null) {
            if (references.isNotEmpty()) {
                parsed_description += "\n\nThe following references are detected in the code:\n$references"
            }
        }

        val cursorHistory = cursorTracker.getCursorHistory()
        logger.info("Cursor History: $cursorHistory")
        if (cursorHistory.isNotEmpty()) {
            parsed_description += "\n\nThe user’s most recent 10 cursor movements in the IDE have been tracked. These positions may indicate areas of interest or potential issues related to the task:\n${cursorHistory.joinToString("\n")}"
        }

        val openFiles = getOpenFiles(project)
        logger.info("The currently open files are: $openFiles")
        if (openFiles.isNotEmpty()) {
            parsed_description += "\n\nThe currently open files in the IDE are:\n${openFiles.joinToString("\n")}"
        }

        parsed_description = escapeSpecialCharacters(parsed_description)
        logger.info("The description is: $parsed_description")

        // JSON input with required fields
        var jsonInputString = """{
        "agent": "$IDEName",
        "language": "$fileLanguage",
        "description": "$parsed_description",
        "type": "$type",
        "provider": "${settings.provider}",
        "model": "${settings.model}",
        "keyName": "${settings.LLMKeyName}",
        "projectId": "${settings.projectID}",
        "localPath": "${localPath}",
        "branch": "${branch}",
        "commit": ""
    }"""

        if (settings.provider.contains("trial")) {
            logger.info("LLM provider is ${settings.provider}")
            jsonInputString = jsonInputString.replace(Regex("\"keyName\":\\s*\".*?\""), "\"keyName\": \"\"") // Remove the key-value pair if blank
        }

        logger.info("[DEBUG] Prepared JSON payload:\n$jsonInputString")

        try {
            logger.info("[DEBUG] Writing request to output stream...")
            connection.outputStream.use { os ->
                val input = jsonInputString.toByteArray(Charsets.UTF_8)
                os.write(input, 0, input.size)
                logger.info("[DEBUG] Request sent successfully.")
            }
        } catch (e: IOException) {
            logger.info("[ERROR] Failed to write to output stream.")
            e.printStackTrace()
            return Pair(null, null)
        }

        return try {
            logger.info("[DEBUG] Waiting for server response...")
            val responseCode = connection.responseCode
            logger.info("[DEBUG] Response Code: $responseCode")

            val responseStream = if (responseCode in 200..299) {
                connection.inputStream
            } else {
                logger.info("[WARNING] Non-success HTTP code. Reading from error stream.")
                connection.errorStream
            }

            val response = BufferedReader(InputStreamReader(responseStream)).use { it.readText() }
            logger.info("[DEBUG] Full Response:\n$response")

            val responseUrl = extractSubscribeUrlFromResponse(response)
            ideRunId = extractIdeRunIdFromResponse(response).toString()

            logger.info("[DEBUG] Parsed response URL: $responseUrl")
            logger.info("[DEBUG] Parsed IDE Run ID: $ideRunId")

            Pair(responseUrl, ideRunId)

        } catch (e: Exception) {
            logger.info("[ERROR] Exception during reading response:")
            e.printStackTrace()
            JOptionPane.showMessageDialog(null, e.message)
            Pair(null, null)
        } finally {
            logger.info("[DEBUG] Disconnecting HTTPS connection.")
            connection.disconnect()
        }
    }

    private fun sendFeedbackToAutoCodeRover(ideRunId: String, feedback: String, model_resp_id: String, stepName: String,
                                            chatHistoryPanel: JPanel): String? {
        val apiUrl = settings.autocoderoverAPIUrl + "/ide/jetbrains/repo/rerun"
        val url = URL(apiUrl)
        // Ensure the connection is HTTPS
        if (url.protocol != "https") {
            addChatMessage(chatHistoryPanel, "The API URL is not HTTPS, which is insecure.", isSystemMessage = true, hasMaxHeight = true)
            return null
        }

        val connection = (url.openConnection() as HttpsURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Content-Type", "application/json")

            // Add the acr-auth-token header for authentication
            setRequestProperty("acr-auth-token", settings.autocoderoverAPIKey)

            // Use the default SSL context and hostname verifier
            sslSocketFactory = HttpsURLConnection.getDefaultSSLSocketFactory()
            hostnameVerifier = HttpsURLConnection.getDefaultHostnameVerifier()
        }

        val description = escapeSpecialCharacters(feedback)

        // JSON input with ideRunId
        val jsonInputString = """{
        "ideRunId": "$ideRunId",
        "stepName": "$stepName",
        "feedback": "$description",
        "model_resp_id": "$model_resp_id"
    }"""
        logger.info("jsonInputString is: $jsonInputString")
        connection.outputStream.use { os ->
            val input = jsonInputString.toByteArray(Charsets.UTF_8)
            os.write(input, 0, input.size)
        }

        return try {
            val response = BufferedReader(InputStreamReader(connection.inputStream)).readText()
            logger.info("Full Response: $response")
            // Assuming the response contains the subscribe URL in a specific field
            val responseUrl = extractSubscribeUrlFromResponse(response)
            logger.info("response url is: ${responseUrl}")
            responseUrl
        } catch (e: Exception) {
            JOptionPane.showMessageDialog(null, e.message)
            addChatMessage(chatHistoryPanel, "Error sending user's feedback: ${e.message}", isSystemMessage = true, hasMaxHeight = true)
            null
        } finally {
            connection.disconnect()
        }

    }

    private fun extractSubscribeUrlFromResponse(response: String): String? {
        return try {
            val jsonObject = JSONObject(response)
            jsonObject.getString("subscribe_link")
        } catch (e: Exception) {
            logger.info("Error parsing response: ${e.message}")
            null
        }
    }

    private fun extractIdeRunIdFromResponse(response: String): String? {
        return try {
            val jsonObject = JSONObject(response)
            jsonObject.get("ideRunId").toString()
        } catch (e: Exception) {
            logger.info("Error parsing response: ${e.message}")
            null
        }
    }


    // Create a fancy pausing line with a flowing color animation
    private fun createPausingLine(): JPanel {
        val panel = JPanel(BorderLayout()) // Use BorderLayout to fill the entire width
        panel.background = Color(200, 200, 200) // Set background color to match the panel

        // Custom JPanel for the animated progress line
        val progressLine = object : JPanel() {
            private var progress = 0 // Tracks the current position of the glowing bar
            private val barHeight = 4 // Height of the glowing bar
            private val barColor = Color(30, 144, 255) // IntelliJ-like blue color

            init {
                preferredSize = Dimension(0, barHeight) // Only height is fixed; width will adjust dynamically
                isOpaque = false // Ensure the background stays transparent
                startAnimation()
            }

            override fun paintComponent(g: Graphics) {
                super.paintComponent(g)
                val g2d = g as Graphics2D

                // Enable anti-aliasing for smooth drawing
                g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)

                // Calculate the position of the glowing bar
                val barWidth = width / 5 // Dynamic width relative to the panel size
                val x = progress % (width + barWidth) - barWidth // Loop the progress position

                // Create a gradient for the glowing effect
                val gradient = GradientPaint(
                    x.toFloat(), 0f, barColor, // Start color
                    (x + barWidth).toFloat(), 0f, barColor.darker(), // End color
                    true // Cycle the gradient
                )

                g2d.paint = gradient
                g2d.fillRect(x, 0, barWidth, barHeight) // Draw the glowing bar
            }

            // Start the animation to update the progress periodically
            private fun startAnimation() {
                fixedRateTimer("progressLineAnimation", period = 30) {
                    progress += 10 // Increment progress to move the bar
                    repaint() // Repaint the panel to reflect changes
                }
            }
        }

        // Add the progress line to the top of the panel
        panel.add(progressLine, BorderLayout.CENTER)

        return panel
    }

    fun showPausingLine(pausingLine: JPanel) {
        SwingUtilities.invokeLater {
            pausingLine.isVisible = true
            pausingLine.parent.revalidate()
            pausingLine.parent.repaint()
            logger.info("Pausing line shown")
        }
    }

    // Function to hide the pausing line
    fun hidePausingLine(pausingLine: JPanel) {
        SwingUtilities.invokeLater {
            pausingLine.isVisible = false
            pausingLine.parent.revalidate()
            pausingLine.parent.repaint()
            logger.info("Pausing line hidden")
        }
    }

    data class PatchResult (
        val diff: String?,
        val patchId: String?
    )

    private fun getDiffMessage(response: String): PatchResult? {
        return try {
            logger.info("raw patch is: $response")
            val jsonObject = JSONObject(response)
            val messageObject = jsonObject.getJSONObject("message")
            val diff = messageObject.getString("message")
            val respId = messageObject?.optString("ID")
            if (diff.contains("diff")) {
                PatchResult(diff, respId)
            } else {
                null
            }
        } catch (e: Exception) {
            logger.info("exception occurred in getDiffMessage: $e")
            null
        }
    }

    data class SubscriptionResult(
        val messages: List<String>,
        val diff: String?,
        val respId: String?
    )

    private suspend fun subscribeToAutoCodeRoverUpdates(subscribeUrl: String, chatHistoryPanel: JPanel, pausingLine: JPanel): SubscriptionResult {
        val result = CompletableDeferred<String?>()

        val messageList: MutableList<String> = ArrayList()
        var patchId: String? = null

        withContext(Dispatchers.IO) {
            val client = createOkHttpClient()

            val request = Request.Builder()
                .url(subscribeUrl)
                .build()

            SwingUtilities.invokeLater {
                // Add the shining line when the process starts
                showPausingLine(pausingLine)
            }

            val eventSourceListener = object : EventSourceListener() {
                override fun onOpen(eventSource: EventSource, response: okhttp3.Response) {
                    logger.info("Connection opened")
                }

                override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
                    // Process each line of the incoming message
                    SwingUtilities.invokeLater {
                        if (isStopOrReset) {
                            result.complete("")
                        }
                        messageList.add(data)
                        logger.info(data)
                        val status = JSONObject(data).getString("status")
                        if (status == "Finished") {
                            val diff: String? = getDiffMessage(messageList[messageList.size - 2])?.diff
                            patchId = getDiffMessage(messageList[messageList.size - 2])?.patchId
                            result.complete(diff)
                            SwingUtilities.invokeLater {
                                hidePausingLine(pausingLine)
                                logger.info("3")
                                logger.info("diff message is: $diff")

                            }
                        }
                    }
                }

                override fun onClosed(eventSource: EventSource) {
                    logger.info("Connection closed")
                }

                override fun onFailure(eventSource: EventSource, t: Throwable?, response: okhttp3.Response?) {
                    SwingUtilities.invokeLater {
                        if (isStopOrReset) {
                            result.complete("")
                        }
                        logger.info("5")
                        logger.info(t?.message)
                        logger.info("Failure occurred")
                        logger.info("Throwable message: ${t?.message}")
                        logger.info("Throwable cause: ${t?.cause}")
                        logger.info("Throwable stack trace: ${t?.stackTrace?.joinToString("\n")}")

                        if (response != null) {
                            logger.info("Response code: ${response.code}")
                            logger.info("Response message: ${response.message}")
                            logger.info("Response headers: ${response.headers}")
                            response.body?.let {
                                logger.info("Response body: ${it.string()}")
                            }
                        } else {
                            logger.info("Response is null")
                        }
                    }
                    SwingUtilities.invokeLater {
                        removeEmptySpaceAfterFixBug(chatHistoryPanel)
                    }
                    // Complete with an error message
                    if (!result.isCompleted) {
                        result.complete("Error receiving updates: ${t?.message}")
                    }

                }
            }

            val eventSourceFactory = EventSources.createFactory(client)
            eventSourceFactory.newEventSource(request, eventSourceListener)
        }

        // Await the result and return it
        val finalResult = result.await()
        return SubscriptionResult(messages = messageList, diff = finalResult, respId = patchId)
    }

    private fun createOkHttpClient(): OkHttpClient {
        return OkHttpClient.Builder()
            .sslSocketFactory(
                SSLContext.getInstance("TLSv1.2").apply {
                    init(null, null, null)
                }.socketFactory,
                TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).let { tmf ->
                    tmf.init(null as KeyStore?)
                    tmf.trustManagers[0] as X509TrustManager
                }
            )
            .hostnameVerifier { _, _ -> true } // Disable hostname verification
            .connectTimeout(120, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .writeTimeout(120, TimeUnit.SECONDS)
            .build()
    }


    // Custom border class for rounded corners, shadow, and optional tail
    class RoundedBorderWithShadow(
        private val radius: Int,
        private val bubbleColor: Color
    ) : javax.swing.border.AbstractBorder() {
        override fun paintBorder(c: java.awt.Component, g: java.awt.Graphics, x: Int, y: Int, width: Int, height: Int) {
            val g2 = g as java.awt.Graphics2D
            g2.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON)
            // Bubble background
            g2.color = bubbleColor
            g2.fillRoundRect(x, y, width, height, radius, radius)

            c.parent.background = Color(0, 0, 0, 0)
            // Draw the border
            g2.color = bubbleColor.darker()
//            g2.drawRoundRect(x, y, width, height, radius + 2, radius + 2)
        }

        override fun getBorderInsets(c: java.awt.Component): java.awt.Insets {
            return java.awt.Insets(this.radius + 5, this.radius + 5, this.radius + 5, this.radius + 10)
        }

        override fun isBorderOpaque(): Boolean {
            return false
        }
    }

    private fun removeEmptySpaceAfterFixBug(chatHistoryPanel: JPanel) {
        val components = chatHistoryPanel.components
        for (i in components.indices) {
            val component = components[i]
            logger.info("Component type: ${component::class.java}") // Debug print for component types

            // Process only JPanel components safely
            if (component is JPanel) {
                val innerComponent = component.components.getOrNull(0)
                if (innerComponent is JLabel) {
                    val label = innerComponent
                    if (label.text.contains("Fix a Bug")) {
                        // Check if the next component is a Box.Filler
                        if (i + 1 < components.size) {
                            val nextComponent = components[i + 1]
                            if (nextComponent is Box.Filler) {
                                chatHistoryPanel.remove(nextComponent)
                                chatHistoryPanel.revalidate()
                                chatHistoryPanel.repaint()
                                break
                            }
                        }
                    }
                }
            }
        }
    }

    private fun addPromptButtons(chatHistoryPanel: JPanel) {
        val promptPanel = JPanel().apply {
            layout = FlowLayout(FlowLayout.RIGHT)
            background = Color(244,244,244)
            isOpaque = false
        }

        val fixBugButton = JButton("Fix a Bug").apply {
            maximumSize = Dimension(100, 30)
            background = Color(244,244,244)
            foreground = Color.BLACK
            isContentAreaFilled = false
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
            isOpaque = false
        }

        // Button for "Add a Feature"
        val addFeatureButton = JButton("Add a Feature").apply {
            maximumSize = Dimension(100, 30)
            background = Color(244,244,244)
            foreground = Color.BLACK
            isContentAreaFilled = false
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
            isOpaque = false
        }

        fixBugButton.addActionListener {

            addChatMessage(chatHistoryPanel, "Fix a Bug", isSystemMessage = false, hasMaxHeight = true)
            addChatMessage(
                chatHistoryPanel,
                "Please describe the bug:",
                isSystemMessage = true,
                isResetMessage = true,
                hasMaxHeight = true
            )

            // Check if there are any unnecessary components or empty space
            chatHistoryPanel.components.filterIsInstance<JPanel>().forEach { panel ->
                if (panel.components.isEmpty()) {
                    chatHistoryPanel.remove(panel)
                }
            }
            chatHistoryPanel.doLayout()
            chatHistoryPanel.revalidate()
            chatHistoryPanel.repaint()
            promptPanel.isVisible = false
            buttonsClicked = true
            awaitingBugDescription = true
            isInFixOrAddMode = false
        }

        addFeatureButton.addActionListener {
            addChatMessage(
                chatHistoryPanel,
                "Add a Feature",
                isSystemMessage = false,
                hasMaxHeight = true
            )
            addChatMessage(
                chatHistoryPanel,
                "Please describe the feature you want to add:",
                isSystemMessage = true,
                isResetMessage = true,
                hasMaxHeight = true
            )

            chatHistoryPanel.doLayout()
            chatHistoryPanel.revalidate()
            chatHistoryPanel.repaint()
            promptPanel.isVisible = false
            buttonsClicked = true
            awaitingBugDescription = false
            isInFixOrAddMode = true
        }

        promptPanel.add(fixBugButton)
        promptPanel.add(addFeatureButton)

        chatHistoryPanel.add(promptPanel)
        chatHistoryPanel.revalidate()
        chatHistoryPanel.repaint()
    }

    private fun addApplyButtons(chatHistoryPanel: JPanel, response: String, project: Project, runId: String) {
        val applyPanel = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.X_AXIS) // Use BoxLayout to ensure consistent horizontal alignment
            background = Color(244,244,244)
            isOpaque = false
            border = BorderFactory.createEmptyBorder(5, 0, 5, 0)
            putClientProperty("isApplyPanel", true)
        }

        val applyButton = JButton("Apply").apply {
            maximumSize = Dimension(100, 30)
            background = Color(244,244,244)
            foreground = Color.BLACK
            isContentAreaFilled = false
            isOpaque = false
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)// Set a fixed size for consistency
        }

        val notApplyButton = JButton("Not Apply").apply {
            maximumSize = Dimension(100, 30)
            background = Color(244,244,244)
            foreground = Color.BLACK
            isContentAreaFilled = false
            isOpaque = false
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)// Set a fixed size for consistency
        }

        applyButton.addActionListener {
            // Apply the code to the editor

            val errorMessage = applyDiffCodeToEditor(response, project)
            if (errorMessage != "") {
                removePromptButton(chatHistoryPanel)
                addChatMessage(chatHistoryPanel, errorMessage, isSystemMessage = true, hasMaxHeight = true)
                resetPromptButtons(chatHistoryPanel)
            }
            // After applying, reset mode and ask what else the user wants to do
            isInFixOrAddMode = false
        }

        notApplyButton.addActionListener {
            applyPanel.isVisible = false

            // Reset mode and ask what else the user wants to do
            isInFixOrAddMode = false
        }

        applyPanel.add(Box.createHorizontalGlue())
        applyPanel.add(Box.createRigidArea(Dimension(10, 0)))
        applyPanel.add(applyButton)
        applyPanel.add(Box.createRigidArea(Dimension(10, 0))) // Add a small gap between buttons
        applyPanel.add(notApplyButton)

        applyPanel.maximumHeight = applyPanel.preferredSize.height
        applyPanel.preferredHeight = applyPanel.preferredSize.height
        applyPanel.minimumHeight = applyPanel.preferredSize.height

        // Wrap the applyPanel in a messagePanel with consistent margins and alignment
        val messagePanel = JPanel(BorderLayout()).apply {
            isOpaque = false
            add(applyPanel, BorderLayout.EAST)
            putClientProperty("isApplyPanel", true)
        }

        chatHistoryPanel.add(messagePanel)
        chatHistoryPanel.add(Box.createRigidArea(Dimension(0, 10))) // Consistent vertical gap between components

        chatHistoryPanel.revalidate()
        chatHistoryPanel.repaint()
    }

    private fun resetPromptButtons(chatHistoryPanel: JPanel) {
        // Remove only the prompt buttons (like "Fix a Bug" and "Add a Feature")
        chatHistoryPanel.components.filterIsInstance<JPanel>().forEach { panel ->
            if (panel.components.any { it is JButton && (it.text == "Fix a Bug" || it.text == "Add a Feature" || it.text == "Apply" || it.text == "Not Apply")}) {
                chatHistoryPanel.remove(panel)
            }
        }
        chatHistoryPanel.revalidate()
        chatHistoryPanel.repaint()

        addChatMessage(
            chatHistoryPanel,
            "Enter a prompt or choose a suggestion to start a conversation.",
            isSystemMessage = true,
            hasMaxHeight = true,
            isResetMessage = true
        )
        addPromptButtons(chatHistoryPanel)
    }

}