package com.example.jetbrainsplugin.ui

import com.intellij.icons.AllIcons
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.ui.util.maximumHeight
import com.intellij.util.ui.AnimatedIcon
import java.awt.*
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.nio.file.Paths
import javax.swing.*

private const val GAP = 40

data class ParsedIssue(
    val fileName: String,
    val filePath: String,
    val message: String,
    val lineNumber: Int,
    val ruleKey: String,
    var suggestedFix: String?
)

private val logger = com.intellij.openapi.diagnostic.Logger.getInstance("addSonarLintMenu")

private fun parseSonarLintOutput(output: String): Map<String, List<ParsedIssue>> {
    val issueMap = mutableMapOf<String, MutableList<ParsedIssue>>()
    val lines = output.lines()

    var currentFileName = ""
    var currentFilePath = ""
    var currentIssue: ParsedIssue? = null

    for (line in lines) {
        when {
            line.startsWith("Issues found in class:") -> {
                currentFilePath = line.removePrefix("Issues found in class:").trim()
                currentFileName = currentFilePath.substringAfterLast('/')
            }
            line.startsWith("Issue detected:") -> {
                val message = line.substringAfter("Issue detected:").substringBefore(", rule:").trim()
                val lineNumber = line.substringAfter("at line ").substringBefore(", rule").toIntOrNull() ?: -1
                val ruleKey = line.substringAfter("rule:").trim()

                currentIssue = ParsedIssue(
                    fileName = currentFileName,
                    filePath = currentFilePath,
                    message = message,
                    lineNumber = lineNumber,
                    ruleKey = ruleKey,
                    suggestedFix = null
                )

                issueMap.computeIfAbsent(currentFileName) { mutableListOf() }.add(currentIssue)
            }
            line.startsWith("Suggested fixes:") -> {
                val suggestedFix = line.removePrefix("Suggested fixes:").trim()
                currentIssue?.suggestedFix = suggestedFix
            }
        }
    }
    return issueMap
}

// Function to display the menu structure in the chat panel
private fun displaySonarLintMenu(menu: Menu, chatHistoryPanel: JPanel, project: Project, logo: JPanel,
                         askACRIcon: JLabel, stopACRIcon: JLabel, askButton: JLabel, selectAllBox: JLabel) {
    var totalHeight = 0
    var issueDict = mutableMapOf<String, MutableList<Pair<String, Pair<JPanel, JPanel>>>>()
    var selectAllBoxList = mutableListOf<JLabel>()

    val sharedItems = buildBasicItems(false, menu)
    val menuPanel = sharedItems.menuPanel
    val topLevelPanel = sharedItems.topLevelPanel
    val topLevelLabel = sharedItems.topLevelLabel
    val expandedPanel = sharedItems.expandedPanel
    val toggleIconLabel = sharedItems.toggleIconLabel
    val collapsedIcon = sharedItems.collapsedIcon
    val expandedIcon = sharedItems.expandedIcon

    // Add menu items to the expanded panel
    fun addMenuItemsToPanel(wrapperPanel: JPanel, parentPanel: JPanel, items: List<MenuItem>, currFilePath: String = "") {
        items.forEach { item ->
            val titlePanel = JPanel(BorderLayout()).apply {
                background = Color(250, 250, 250) // Default for others
                border = BorderFactory.createLineBorder(Color(220, 220, 220), 1)
            }

            var titleLabel: Component

            val subPanel = JPanel().apply {
                layout = BoxLayout(this, BoxLayout.Y_AXIS)
                background = Color(240, 240, 240) // Light gray for sub-content
                border = BorderFactory.createEmptyBorder(5, 10, 5, 10)
                isVisible = item.isExpanded
            }

            if (item.expandable) {
                val pathLabel = JTextArea(item.title).apply {
                    font = Font("Segoe UI", Font.PLAIN, 14)
                    foreground = Color(80, 80, 80) // Medium gray for inner title text
                    background = Color(250, 250, 250) // Default for others
                    isOpaque = false
                    isEditable = false
                    lineWrap = true
                    wrapStyleWord = true
                    border = BorderFactory.createEmptyBorder(5, 10, 5, 0)
                    val fontMetrics = getFontMetrics(font) // Get FontMetrics of the current font
                    val textWidth = fontMetrics.stringWidth(item.title) // Measure the width of the text

                    // Set preferred width based on the calculated text width
                    preferredSize = Dimension(textWidth + 20, preferredSize.height)

                    if (item.filePathToOpen != null) {
                        cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
                        addMouseListener(object : MouseAdapter() {
                            override fun mouseClicked(e: MouseEvent) {
                                val path = item.filePathToOpen ?: return
                                val virtualFile = LocalFileSystem.getInstance().findFileByPath(path)
                                if (virtualFile != null) {
                                    FileEditorManager.getInstance(project).openFile(virtualFile, true)
                                } else {
                                    logger.error("File not found: $path")
                                }
                            }

                            override fun mouseEntered(e: MouseEvent) {
                                foreground = Color(0, 178, 255) // Darker text on hover
                            }

                            override fun mouseExited(e: MouseEvent) {
                                foreground = Color(80, 80, 80) // Revert to original text color
                            }
                        })
                    }
                }

                val checkBox = menu.checkBox
                val checkBoxSelected = menu.checkBoxSelected
                val toggleCheckBox = JLabel(checkBox).apply {
                    cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR) // Hand cursor for interactivity
                    toolTipText = "Select All"
                    border = BorderFactory.createEmptyBorder(5, 10, 5, 10)

                    addMouseListener(object : MouseAdapter() {
                        override fun mouseClicked(e: MouseEvent) {
                            if (icon == checkBox) {
                                icon = checkBoxSelected
                                toolTipText = "Deselect All"
                            } else {
                                icon = checkBox
                                toolTipText = "Select All"
                            }

                            for (component in subPanel.components) {
                                if (component is JPanel) {
                                    component.getClientProperty("isTitlePanel") ?: continue
                                    val toolPanel = component.getComponent(1) as JPanel
                                    val checkBox = toolPanel.getComponent(0) as JLabel
                                    if (checkBox.icon != icon) {
                                        val clickEvent = MouseEvent(
                                            checkBox,
                                            MouseEvent.MOUSE_CLICKED,
                                            System.currentTimeMillis(),
                                            0,
                                            0,
                                            0,
                                            1,
                                            false
                                        )
                                        checkBox.dispatchEvent(clickEvent)
                                    }
                                }
                            }
                        }
                    })
                }

                selectAllBoxList.add(toggleCheckBox)

                titleLabel = JPanel(BorderLayout()).apply {
                    background = Color(250, 250, 250) // Default for others
                    isOpaque = false
                    add(pathLabel, BorderLayout.WEST)
                    add(toggleCheckBox, BorderLayout.EAST)
                }

            } else {
                titleLabel = JTextArea(item.title).apply {
                    font = Font("Segoe UI", Font.PLAIN, 14)
                    foreground = Color(80, 80, 80) // Medium gray for inner title text
                    background = item.renderBackgroundColor ?: Color(250, 250, 250) // Default for others
                    isOpaque = false
                    isEditable = false
                    lineWrap = true
                    wrapStyleWord = true
                    border = BorderFactory.createEmptyBorder(5, 10, 5, 10)
                    maximumSize = Dimension(Int.MAX_VALUE, preferredSize.height)
                }
            }

            titleLabel.preferredSize = Dimension(chatHistoryPanel.width - GAP, titleLabel.preferredSize.height)
            titleLabel.maximumSize = Dimension(chatHistoryPanel.width - GAP, titleLabel.preferredSize.height)
            titlePanel.preferredSize = Dimension(chatHistoryPanel.width - GAP, titleLabel.preferredSize.height)
            titlePanel.maximumSize = Dimension(chatHistoryPanel.width - GAP, titleLabel.preferredSize.height)

            if (item.expandable) {
                addMenuItemsToPanel(wrapperPanel, subPanel, item.getSubItems(), currFilePath = item.title)

                titleLabel.addMouseListener(object : MouseAdapter() {
                    override fun mouseClicked(e: MouseEvent) {
                        item.toggleExpand()
                        subPanel.isVisible = item.isExpanded
                        if (subPanel.isVisible) {
                            subPanel.preferredSize = Dimension(chatHistoryPanel.width - GAP, subPanel.preferredSize.height)
                            subPanel.maximumSize = Dimension(chatHistoryPanel.width - GAP, subPanel.preferredSize.height)
                            totalHeight += subPanel.preferredSize.height
                        } else {
                            totalHeight -= subPanel.preferredSize.height
                        }
                        subPanel.revalidate()
                        subPanel.repaint()
                        menuPanel.preferredSize = Dimension(chatHistoryPanel.width - GAP, totalHeight)
                        menuPanel.maximumSize = Dimension(chatHistoryPanel.width - GAP, totalHeight)
                        wrapperPanel.preferredSize = Dimension(chatHistoryPanel.width - GAP, totalHeight)
                        wrapperPanel.maximumSize = Dimension(chatHistoryPanel.width - GAP, totalHeight)
                        parentPanel.revalidate()
                        parentPanel.repaint()
                        menuPanel.revalidate()
                        menuPanel.repaint()
                        wrapperPanel.revalidate()
                        wrapperPanel.repaint()
                    }

                    override fun mouseEntered(e: MouseEvent) {
                        // Darken the assigned background color on hover
                        titlePanel.background = Color(220, 220, 220) // Default hover gray
                        titleLabel.foreground = Color(60, 60, 60) // Darker text on hover
                    }

                    override fun mouseExited(e: MouseEvent) {
                        // Revert to the original assigned background color
                        titlePanel.background = Color(250, 250, 250)
                        titleLabel.foreground = Color(80, 80, 80) // Revert to original text color
                    }
                })
            }

            titlePanel.add(titleLabel, BorderLayout.CENTER)

            if (!item.expandable) {
                val runIcon = JLabel(askACRIcon.icon).apply {
                    cursor = askACRIcon.cursor
                    toolTipText = askACRIcon.toolTipText
                    border = BorderFactory.createEmptyBorder(5, 10, 5, 10)
                }

                val stopIcon = JLabel(stopACRIcon.icon).apply {
                    cursor = stopACRIcon.cursor
                    toolTipText = stopACRIcon.toolTipText
                    border = BorderFactory.createEmptyBorder(5, 10, 5, 10)
                }

                val runSuccessIcon = JLabel(menu.runSuccessIcon).apply {
                    toolTipText = "Fix successful"
                    border = BorderFactory.createEmptyBorder(5, 10, 5, 10)
                }
                val runFailureIcon = JLabel(menu.runFailureIcon).apply {
                    toolTipText = "Fix failed"
                    border = BorderFactory.createEmptyBorder(5, 10, 5, 10)
                }
                val spinnerIcon = createSpinner()

                val sendStopCardPanel = JPanel(CardLayout()).apply {
                    add(runIcon, "Send")
                    add(stopIcon, "Stop")
                    add(runSuccessIcon, "Success")
                    add(runFailureIcon, "Failure")
                    add(spinnerIcon, "Wait")
                    isOpaque = false
                }
                sendStopCardPanel.preferredSize = Dimension(runIcon.preferredSize.width, runIcon.preferredSize.height)
                val cardLayout = sendStopCardPanel.layout as CardLayout
                cardLayout.show(sendStopCardPanel, "Send")

                runIcon.apply {
                    addMouseListener(object : MouseAdapter() {
                        override fun mouseClicked(e: MouseEvent) {
                            val description = "Fix the following issues in file: $currFilePath\n${item.title}"
                            logger.info(description)
                            askACRIcon.putClientProperty("description", description)
                            askACRIcon.putClientProperty("sendStopCardPanel", sendStopCardPanel)
                            askACRIcon.putClientProperty("titlePanel", titlePanel)
                            val clickEvent = MouseEvent(
                                askACRIcon,
                                MouseEvent.MOUSE_CLICKED,
                                System.currentTimeMillis(),
                                0,
                                0,
                                0,
                                1,
                                false
                            )
                            askACRIcon.dispatchEvent(clickEvent)
                        }
                    })
                }
                stopIcon.apply {
                    addMouseListener(object : MouseAdapter() {
                        override fun mouseClicked(e: MouseEvent) {
                            stopACRIcon.putClientProperty("sendStopCardPanel", sendStopCardPanel)
                            val clickEvent = MouseEvent(
                                stopACRIcon,
                                MouseEvent.MOUSE_CLICKED,
                                System.currentTimeMillis(),
                                0,
                                0,
                                0,
                                1,
                                false
                            )
                            stopACRIcon.dispatchEvent(clickEvent)
                            toggleSendAndStopButtons(false, sendStopCardPanel)
                        }
                    })
                }

                val checkBox = menu.checkBox
                val checkBoxSelected = menu.checkBoxSelected
                val toggleCheckBox = JLabel(checkBox).apply {
                    cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR) // Hand cursor for interactivity
                    toolTipText = "Select"
                    border = BorderFactory.createEmptyBorder(5, 10, 5, 10)
                    val currPath = currFilePath

                    addMouseListener(object : MouseAdapter() {
                        override fun mouseClicked(e: MouseEvent) {
                            if (icon == checkBox) {
                                icon = checkBoxSelected
                                toolTipText = "Deselect"
                                issueDict = addIssue(currPath, item.title, sendStopCardPanel, titlePanel, issueDict)
                            } else {
                                icon = checkBox
                                toolTipText = "Select"
                                issueDict = removeIssue(currPath, item.title, sendStopCardPanel, titlePanel, issueDict)
                            }
                            val parsedIssue = parseIssueDict(issueDict)
                            askButton.putClientProperty("parsedIssue", parsedIssue)
                        }
                    })
                }

                val toolPanel = JPanel().apply {
                    layout = BoxLayout(this, BoxLayout.X_AXIS)
                    background = Color(250, 250, 250)
                    border = BorderFactory.createEmptyBorder(5, 10, 5, 10)
                    isOpaque = false
                    add(toggleCheckBox)
                    add(sendStopCardPanel)
                    maximumHeight = sendStopCardPanel.preferredSize.height
                    putClientProperty("isToolPanel", true)
                }

                titlePanel.add(toolPanel, BorderLayout.EAST)
                titlePanel.putClientProperty("isTitlePanel", true)
            }
            parentPanel.add(titlePanel)
            parentPanel.add(subPanel)
        }
        parentPanel.revalidate()
        parentPanel.repaint()
    }

    topLevelPanel.add(topLevelLabel, BorderLayout.CENTER)
    topLevelPanel.add(toggleIconLabel, BorderLayout.EAST)
    menuPanel.add(topLevelPanel)
    menuPanel.add(expandedPanel)

    selectAllBox.apply {
        addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                for (checkBox in selectAllBoxList) {
                    if (!selectAllBox.toolTipText.contains(checkBox.toolTipText)) {
                        val clickEvent = MouseEvent(
                            checkBox,
                            MouseEvent.MOUSE_CLICKED,
                            System.currentTimeMillis(),
                            0,
                            0,
                            0,
                            1,
                            false
                        )
                        checkBox.dispatchEvent(clickEvent)
                    }
                }
            }
        })
    }

    val wrapperPanel = JPanel(BorderLayout()).apply {
        add(menuPanel, BorderLayout.CENTER)
        add(logo, BorderLayout.WEST)
        putClientProperty("isSonarLintMessage", true)
        isOpaque = false
    }

    addMenuItemsToPanel(wrapperPanel, expandedPanel, menu.getItems())
    topLevelLabel.preferredSize = Dimension(chatHistoryPanel.width - GAP, topLevelLabel.preferredSize.height)
    topLevelLabel.maximumSize = Dimension(chatHistoryPanel.width - GAP, topLevelLabel.preferredSize.height)
    topLevelPanel.preferredSize = Dimension(chatHistoryPanel.width - GAP, topLevelLabel.preferredSize.height)
    topLevelPanel.maximumSize = Dimension(chatHistoryPanel.width - GAP, topLevelLabel.preferredSize.height)

    if (expandedPanel.isVisible) {
        wrapperPanel.preferredSize = Dimension(chatHistoryPanel.width - GAP, wrapperPanel.preferredSize.height)
        wrapperPanel.maximumSize = Dimension(chatHistoryPanel.width - GAP, wrapperPanel.preferredSize.height)
        totalHeight = wrapperPanel.preferredSize.height
    } else {
        expandedPanel.isVisible = true
        wrapperPanel.preferredSize = Dimension(chatHistoryPanel.width - GAP, wrapperPanel.preferredSize.height)
        wrapperPanel.maximumSize = Dimension(chatHistoryPanel.width - GAP, wrapperPanel.preferredSize.height)
        totalHeight = wrapperPanel.preferredSize.height
        expandedPanel.isVisible = false
        resizePanelsToHeight(wrapperPanel, menuPanel, chatHistoryPanel.width - GAP, topLevelPanel.preferredSize.height)
    }

    topLevelLabel.addMouseListener(object : MouseAdapter() {
        override fun mouseClicked(e: MouseEvent) {
            expandedPanel.isVisible = !expandedPanel.isVisible

            if (!expandedPanel.isVisible) {
                toggleIconLabel.icon = collapsedIcon
                toggleIconLabel.toolTipText = "Click to expand"
                // Adjust menuPanel height
                resizePanelsToHeight(wrapperPanel, menuPanel, chatHistoryPanel.width - GAP, topLevelPanel.preferredSize.height)
            } else {
                toggleIconLabel.icon = expandedIcon
                toggleIconLabel.toolTipText = "Click to collapse"
                // Reset menuPanel size
                menuPanel.preferredSize = Dimension(chatHistoryPanel.width - GAP, totalHeight)
                menuPanel.maximumSize = Dimension(chatHistoryPanel.width - GAP, totalHeight)
                wrapperPanel.preferredSize = Dimension(chatHistoryPanel.width - GAP, totalHeight)
                wrapperPanel.maximumSize = Dimension(chatHistoryPanel.width - GAP, totalHeight)
            }

            // Revalidate and repaint all panels
            menuPanel.revalidate()
            menuPanel.repaint()
            wrapperPanel.revalidate()
            wrapperPanel.repaint()
            chatHistoryPanel.revalidate()
            chatHistoryPanel.repaint()
        }
    })

    chatHistoryPanel.add(wrapperPanel)
    chatHistoryPanel.revalidate()
    chatHistoryPanel.repaint()
}

private fun toggleSendAndStopButtons(isWaiting: Boolean, sendStopCardPanel: JPanel) {
    val cardLayout = sendStopCardPanel.layout as CardLayout
    if (isWaiting) {
        cardLayout.show(sendStopCardPanel, "Stop")  // Show the stop button
    } else {
        cardLayout.show(sendStopCardPanel, "Send")  // Show the send button
    }
    sendStopCardPanel.revalidate()  // Ensure the UI is updated
    sendStopCardPanel.repaint()
}

fun addSonarLintIssueMessage(sonarLintOutput: String, chatHistoryJPanel: JPanel, project: Project, logo: JPanel,
                             runIcon: JLabel, stopIcon: JLabel, askACRIcon: JLabel, selectAllBox: JLabel) {
    // Step 1: Parse the SonarLint output to get structured issue data
    val parsedIssues = parseSonarLintOutput(sonarLintOutput)

    // Step 2: Create the top-level menu for all SonarLint issues
    val fileMenu = Menu("SonarLint Issues Summary")

    // Step 3: Populate the menu with issues organized by file
    parsedIssues.forEach { (fileName, issues) ->
        val absolutePath = project.basePath?.let { basePath ->
            Paths.get(basePath, fileName).toString()
        }

        // Create a sub-menu for each file showing the count of issues
        val fileMenuItem = MenuItem("$fileName (${issues.size} issues)", expandable = true).apply{
            filePathToOpen = absolutePath
        }

        issues.forEach { issue ->
            // Create a detailed text block for each issue, including suggested fixes if available
            val issueDetailText = StringBuilder().apply {
                append("Message: ${issue.message}\n")
                append("Rule Key: ${issue.ruleKey}\n")
                if (issue.suggestedFix != null) {
                    append("Suggested Fix: ${issue.suggestedFix}\n")
                } else {
                    append("Suggested Fix: Not available\n")
                }
            }.toString()

            // Add the detailed description of the issue as a sub-item
            val issueDetailItem = MenuItem(issueDetailText, expandable = false)

            // Attach the detailed item to the issue summary item
            fileMenuItem.addSubItem(issueDetailItem)
        }

        // Attach the file menu item to the top-level menu
        fileMenu.addSubItem(fileMenuItem)
    }

    // Step 4: Display the entire menu structure in the chat panel
    displaySonarLintMenu(fileMenu, chatHistoryJPanel, project, logo, askACRIcon = runIcon, stopACRIcon = stopIcon, askButton = askACRIcon, selectAllBox = selectAllBox)
}

private fun addIssue(filePath: String, description: String, sendStopCardPanel: JPanel, titlePanel: JPanel, issueDict: MutableMap<String, MutableList<Pair<String, Pair<JPanel, JPanel>>>>): MutableMap<String, MutableList<Pair<String, Pair<JPanel, JPanel>>>> {
    val list = issueDict.getOrPut(filePath) { mutableListOf() }
    list.add(Pair(description, Pair(sendStopCardPanel, titlePanel)))
    issueDict[filePath] = list
    return issueDict
}

private fun removeIssue(filePath: String, description: String, sendStopCardPanel: JPanel, titlePanel: JPanel, issueDict: MutableMap<String, MutableList<Pair<String, Pair<JPanel, JPanel>>>>): MutableMap<String, MutableList<Pair<String, Pair<JPanel, JPanel>>>> {
    val list = issueDict.getOrPut(filePath) { mutableListOf() }
    list.remove(Pair(description, Pair(sendStopCardPanel, titlePanel)))
    issueDict[filePath] = list
    return issueDict
}

private fun parseIssueDict(issueDict: MutableMap<String, MutableList<Pair<String, Pair<JPanel, JPanel>>>>): MutableList<Pair<String, Pair<JPanel, JPanel>>> {
    val issueList = mutableListOf<Pair<String, Pair<JPanel, JPanel>>>()
    issueDict.forEach { (filePath, descriptions) ->
        descriptions.forEach { (description, runStopPanel) ->
            issueList.add(Pair("Fix the following issue in file $filePath: $description", runStopPanel))
        }
    }
    return issueList
}

private fun createSpinner(): AnimatedIcon {
    val frames = arrayOf(
        AllIcons.Process.Step_passive,
        AllIcons.Process.Step_1,
        AllIcons.Process.Step_2,
        AllIcons.Process.Step_3,
        AllIcons.Process.Step_4,
        AllIcons.Process.Step_5,
        AllIcons.Process.Step_6,
        AllIcons.Process.Step_7,
        AllIcons.Process.Step_8
    )

    val spinner = AnimatedIcon(
        "LoadingSpinner",
        frames,
        AllIcons.Process.Step_passive,
        800
    )

    spinner.toolTipText = "Queueing fix..."

    return spinner
}
