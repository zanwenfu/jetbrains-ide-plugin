package com.example.jetbrainsplugin.ui

import java.awt.*
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.*

data class SharedItems (
    val menuPanel: JPanel,
    val topLevelPanel: JPanel,
    val topLevelLabel: JLabel,
    val expandedPanel: JPanel,
    val toggleIconLabel: JLabel,
    val collapsedIcon: Icon,
    val expandedIcon: Icon
)


fun buildBasicItems(isACR: Boolean, menu: Menu): SharedItems {
    val menuPanel = JPanel().apply {
        layout = BoxLayout(this, BoxLayout.Y_AXIS)
        background = Color(245, 247, 250) // Soft neutral background
        isOpaque = true
    }

    // Create the top-level menu item
    val topLevelPanel = JPanel(BorderLayout()).apply {
        background = Color(223, 236, 247) // Soft blue-gray for top-level menu
        border = BorderFactory.createLineBorder(Color(200, 200, 200), 1)
        isOpaque = true
    }

    val topLevelLabel = JLabel(menu.title).apply {
        font = Font("Segoe UI", Font.BOLD, 16)
        foreground = Color(50, 50, 50) // Dark gray for modern text
        horizontalAlignment = SwingConstants.CENTER
        alignmentX = Component.CENTER_ALIGNMENT
        border = BorderFactory.createEmptyBorder(10, 0, 10, 0)
        cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
    }

    // Add hover effect for the top-level label
    topLevelLabel.addMouseListener(object : MouseAdapter() {
        override fun mouseEntered(e: MouseEvent) {
            topLevelPanel.background = Color(210, 228, 242) // Slightly darker blue-gray on hover
        }

        override fun mouseExited(e: MouseEvent) {
            topLevelPanel.background = Color(223, 236, 247) // Revert to original color
        }
    })

    // Panel for the expanded content
    val expandedPanel = JPanel().apply {
        layout = BoxLayout(this, BoxLayout.Y_AXIS)
        background = Color(240, 240, 240) // Light gray for expanded content
        border = BorderFactory.createEmptyBorder(10, 10, 10, 10)
        isVisible = !isACR // Initially hidden if isACR is true
    }

    val collapsedIcon = menu.chevronDown
    val expandedIcon = menu.chevronUp
    val toggleIconLabel = JLabel().apply {
        cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR) // Hand cursor for interactivity
        icon = if (expandedPanel.isVisible) expandedIcon else collapsedIcon
        toolTipText = if (expandedPanel.isVisible) "Click to collapse" else "Click to expand"
    }

    return SharedItems(
        menuPanel = menuPanel,
        topLevelPanel = topLevelPanel,
        topLevelLabel = topLevelLabel,
        expandedPanel = expandedPanel,
        toggleIconLabel = toggleIconLabel,
        collapsedIcon = collapsedIcon,
        expandedIcon = expandedIcon
    )
}

fun resizePanelsToHeight(
    wrapperPanel: JPanel,
    menuPanel: JPanel,
    width: Int,
    height: Int
) {
    val size = Dimension(width, height)

    wrapperPanel.preferredSize = size
    wrapperPanel.maximumSize = size
    menuPanel.preferredSize = size
    menuPanel.maximumSize = size
}

