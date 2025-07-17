package com.example.jetbrainsplugin.ui

import java.awt.*
import javax.swing.border.Border


class ProgressBorder(
    private val thickness: Float = 2f
) : Border {
    // This phase will be incremented over time to change color
    var phase: Float = 0f

    override fun paintBorder(
        c: Component,
        g: Graphics,
        x: Int,
        y: Int,
        width: Int,
        height: Int
    ) {
        val g2 = g.create() as Graphics2D
        val oldStroke = g2.stroke

        // Pick a color based on phase (using HSB)
        // For example, cycle through the hue and fix saturation & brightness
        // You could also do a pulse of alpha or any other effect you like
        val hue = (phase % 1.0f)
        val color = Color.getHSBColor(hue, 1.0f, 1.0f)

        g2.color = color
        g2.stroke = BasicStroke(thickness)

        // Draw the border rectangle
        // Subtract 1 because rectangles are drawn from top-left to bottom-right inclusive
        g2.drawRect(x, y, width - 1, height - 1)

        // Restore old settings
        g2.stroke = oldStroke
        g2.dispose()
    }

    override fun getBorderInsets(c: Component?): Insets {
        // Provide enough space so the border is not clipped
        return Insets(0, 5, 0, 5)
    }

    override fun isBorderOpaque(): Boolean {
        return false
    }
}
