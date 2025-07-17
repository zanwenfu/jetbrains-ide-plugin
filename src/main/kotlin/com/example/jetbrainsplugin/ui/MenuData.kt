package com.example.jetbrainsplugin.ui

import com.intellij.openapi.util.IconLoader
import java.awt.Color

// Define the MenuItem class
class MenuItem(
    val title: String,
    val expandable: Boolean = false,
    private val subItems: MutableList<MenuItem> = mutableListOf()
) {
    var isExpanded: Boolean = false
    var renderBackgroundColor: Color? = null
    var model_resp_id: String = ""
    var filePathToOpen: String? = null

    // Function to add a sub-item
    fun addSubItem(item: MenuItem) {
        subItems.add(item)
    }

    // Function to retrieve sub-items
    fun getSubItems(): List<MenuItem> {
        return subItems
    }

    // Toggle expansion for UI purposes
    fun toggleExpand() {
        isExpanded = !isExpanded
    }
}

// Define the Menu class
class Menu(val title: String) {
    private val items: MutableList<MenuItem> = mutableListOf()
    val chevronUp = IconLoader.getIcon("icon/chevronUp.svg", javaClass)
    val chevronDown = IconLoader.getIcon("icon/chevronDown.svg", javaClass)
    val checkBox = IconLoader.getIcon("icon/gutterCheckBox.svg", javaClass)
    val checkBoxSelected = IconLoader.getIcon("icon/gutterCheckBoxSelected.svg", javaClass)
    val runSuccessIcon = IconLoader.getIcon("icon/runSuccess.svg", javaClass)
    val runFailureIcon = IconLoader.getIcon("icon/runError.svg", javaClass)

    // Add a MenuItem to the menu
    fun addSubItem(item: MenuItem) {
        items.add(item)
    }

    // Get all menu items
    fun getItems(): List<MenuItem> {
        return items
    }
}
