package com.example.jetbrainsplugin.ui

import org.json.JSONObject
import java.awt.*
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.*

private const val GAP = 40

private fun displayACRMenu(menu: Menu, chatHistoryPanel: JPanel, logo: JPanel, feedbackIcon: JLabel = JLabel()) {
    var totalHeight = 0

    val sharedItems = buildBasicItems(true, menu)
    val menuPanel = sharedItems.menuPanel
    val topLevelPanel = sharedItems.topLevelPanel
    val topLevelLabel = sharedItems.topLevelLabel
    val expandedPanel = sharedItems.expandedPanel
    val toggleIconLabel = sharedItems.toggleIconLabel
    val collapsedIcon = sharedItems.collapsedIcon
    val expandedIcon = sharedItems.expandedIcon

    // Add menu items to the expanded panel
    fun addMenuItemsToPanel(wrapperPanel: JPanel, parentPanel: JPanel, items: List<MenuItem>) {
        items.forEach { item ->
            val titlePanel = JPanel(BorderLayout()).apply {
                background = item.renderBackgroundColor ?: Color(250, 250, 250) // Default for others
                border = BorderFactory.createLineBorder(Color(220, 220, 220), 1)
            }

            val titleLabel = JTextArea(item.title).apply {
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

            val subPanel = JPanel().apply {
                layout = BoxLayout(this, BoxLayout.Y_AXIS)
                background = Color(240, 240, 240) // Light gray for sub-content
                border = BorderFactory.createEmptyBorder(5, 10, 5, 10)
                isVisible = item.isExpanded
            }
            

            if (item.expandable) {
                titleLabel.preferredSize = Dimension(chatHistoryPanel.width - GAP, titleLabel.preferredSize.height)
                titleLabel.maximumSize = Dimension(chatHistoryPanel.width - GAP, titleLabel.preferredSize.height)
                titlePanel.preferredSize = Dimension(chatHistoryPanel.width - GAP, titleLabel.preferredSize.height)
                titlePanel.maximumSize = Dimension(chatHistoryPanel.width - GAP, titleLabel.preferredSize.height)

                addMenuItemsToPanel(wrapperPanel, subPanel, item.getSubItems())

                titleLabel.addMouseListener(object : MouseAdapter() {
                    override fun mouseClicked(e: MouseEvent) {
                        item.toggleExpand()
                        subPanel.isVisible = item.isExpanded
                        if (subPanel.isVisible) {
                            totalHeight += subPanel.preferredSize.height
                            subPanel.preferredSize = Dimension(chatHistoryPanel.width - GAP, subPanel.preferredSize.height)
                            subPanel.maximumSize = Dimension(chatHistoryPanel.width - GAP, subPanel.preferredSize.height )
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
                        titlePanel.background = when (item.renderBackgroundColor) {
                            Color(232, 244, 250) -> Color(212, 224, 240) // Darkened light blue
                            else -> Color(220, 220, 220) // Default hover gray
                        }
                        titleLabel.foreground = Color(60, 60, 60) // Darker text on hover
                    }

                    override fun mouseExited(e: MouseEvent) {
                        // Revert to the original assigned background color
                        titlePanel.background = item.renderBackgroundColor ?: Color(250, 250, 250)
                        titleLabel.foreground = Color(80, 80, 80) // Revert to original text color
                    }
                })
            } else {
                titleLabel.preferredSize = Dimension(chatHistoryPanel.width - GAP, titleLabel.preferredSize.height + GAP)
                titleLabel.maximumSize = Dimension(chatHistoryPanel.width - GAP, titleLabel.preferredSize.height + GAP)
                titlePanel.preferredSize = Dimension(chatHistoryPanel.width - GAP, titleLabel.preferredSize.height + GAP)
                titlePanel.maximumSize = Dimension(chatHistoryPanel.width - GAP, titleLabel.preferredSize.height + GAP)
            }


            titlePanel.add(titleLabel, BorderLayout.CENTER)
            if (item.renderBackgroundColor != null && item.expandable) {
                val feedbackClone = JLabel(feedbackIcon.icon).apply {
                    cursor = feedbackIcon.cursor
                    toolTipText = feedbackIcon.toolTipText
                    border = BorderFactory.createEmptyBorder(5, 10, 5, 10)

                    addMouseListener(object : MouseAdapter() {
                        override fun mouseClicked(e: MouseEvent) {
                            feedbackIcon.putClientProperty("modelRespId", item.model_resp_id)
                            feedbackIcon.putClientProperty("respTitle", item.title)
                            val clickEvent = MouseEvent(
                                feedbackIcon,
                                MouseEvent.MOUSE_CLICKED,
                                System.currentTimeMillis(),
                                0,
                                0,
                                0,
                                1,
                                false
                            )
                            feedbackIcon.dispatchEvent(clickEvent)
                        }
                    })
                }
                titlePanel.add(feedbackClone, BorderLayout.EAST)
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

    val wrapperPanel = JPanel(BorderLayout()).apply {
        add(menuPanel, BorderLayout.CENTER)
        add(logo, BorderLayout.WEST)
        putClientProperty("isACRMessage", true)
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
                if (totalHeight == topLevelPanel.preferredSize.height) {
                    menuPanel.preferredSize = Dimension(chatHistoryPanel.width - GAP, menuPanel.preferredSize.height)
                    menuPanel.maximumSize = Dimension(chatHistoryPanel.width - GAP, menuPanel.preferredSize.height)
                    wrapperPanel.preferredSize = Dimension(chatHistoryPanel.width - GAP, wrapperPanel.preferredSize.height)
                    wrapperPanel.maximumSize = Dimension(chatHistoryPanel.width - GAP, wrapperPanel.preferredSize.height)
                    totalHeight = wrapperPanel.preferredSize.height
                } else {
                    menuPanel.preferredSize = Dimension(chatHistoryPanel.width - GAP, totalHeight)
                    menuPanel.maximumSize = Dimension(chatHistoryPanel.width - GAP, totalHeight)
                    wrapperPanel.preferredSize = Dimension(chatHistoryPanel.width - GAP, totalHeight)
                    wrapperPanel.maximumSize = Dimension(chatHistoryPanel.width - GAP, totalHeight)
                }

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


fun addACRMessages(jsonList: List<String>, chatHistoryPanel: JPanel, feedbackIcon: JLabel, logo: JPanel) {
    val mainMenu = Menu("AutoCodeRover Response Details")

    jsonList.forEach { jsonString ->
        val jsonObject = JSONObject(jsonString)
        val messageObject = jsonObject.optJSONObject("message")
        val title = messageObject?.optString("title")
        val message = messageObject?.optString("message", "No message available") ?: "No message available"
        val respId = messageObject?.optString("ID")

        if (title.isNullOrBlank()) return@forEach

        // Determine the background color based on the title
        val isModelResponse = title.contains("Model response", ignoreCase = true) ||
                title.contains("Patch Generation", ignoreCase = true)
        val titleBackgroundColor = if (isModelResponse) {
            Color(232, 244, 250) // Light blue for "Model response"
        } else {
            null // Use default background for other messages
        }

        // Create menu items and assign background colors directly
        val titleMenuItem = MenuItem(title, expandable = true).apply {
            renderBackgroundColor = titleBackgroundColor
            if (respId != null) {
                model_resp_id = respId
            }
        }
        val messageDetailItem = MenuItem(message, expandable = false).apply {
            renderBackgroundColor = titleBackgroundColor
        }

        titleMenuItem.addSubItem(messageDetailItem)
        mainMenu.addSubItem(titleMenuItem)
    }

    displayACRMenu(mainMenu, chatHistoryPanel, logo, feedbackIcon)
}

