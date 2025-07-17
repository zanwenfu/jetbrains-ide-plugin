package com.example.jetbrainsplugin.settings

import com.example.jetbrainsplugin.ACRToolWindowFactory
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.options.Configurable
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.ui.ComboBox
import java.awt.*
import java.awt.event.ItemEvent
import javax.swing.*

class ACRToolWindowConfigurable : Configurable {

    private var settingsPanel: JPanel? = null
    private var userName: JTextField? = null
    private var projectID: JTextField? = null
    private var LLMKeyField: JTextField? = null
    private var autocoderoverAPIKeyField: JTextField? = null
    private var autocoderoverAPIUrlField: JTextField? = null
    private var providerDropdown: JComboBox<String>? = null
    private var modelDropdown: JComboBox<String>? = null
    private var modelLabel: JLabel? = null // Label for model
    private var project: Project? = null

    companion object {
        private val logger = Logger.getInstance(ACRToolWindowConfigurable::class.java)
    }

    override fun createComponent(): JComponent? {
        project = ProjectManager.getInstance().openProjects.firstOrNull()

        settingsPanel = JPanel().apply {
            layout = BorderLayout(10, 10)
            preferredSize = Dimension(600, 400)
        }

        // Create title section
        val titlePanel = JPanel().apply {
            layout = FlowLayout(FlowLayout.LEFT)
            border = BorderFactory.createEmptyBorder(10, 10, 10, 10)
        }
        val titleLabel = JLabel("AutoCodeRover Plugin Settings").apply {
            font = Font("Segoe UI", Font.BOLD, 20)
        }
        titlePanel.add(titleLabel)

        // Main content panel
        val mainPanel = JPanel(GridBagLayout()).apply {
            border = BorderFactory.createEmptyBorder(10, 10, 10, 10)
            maximumSize = Dimension(600, 300)
        }
        val constraints = GridBagConstraints().apply {
            fill = GridBagConstraints.HORIZONTAL
            insets = Insets(5, 5, 5, 5)
        }

        // Left panel (description)
        val descriptionPanel = JPanel(GridBagLayout())
        val descriptionConstraints = GridBagConstraints().apply {
            fill = GridBagConstraints.HORIZONTAL
            insets = Insets(5, 5, 5, 5)
            weightx = 0.4
            anchor = GridBagConstraints.NORTHWEST
        }

        val descriptionLabel = JLabel("<html>This plugin helps automate code generation, testing, and bug fixing using large language models (LLMs).<br><br>Features:<br>- Automated bug fixing with intelligent suggestions<br>- Feature addition support<br></html>").apply {
            font = Font("Segoe UI", Font.PLAIN, 14)
            verticalAlignment = JLabel.TOP
        }

        descriptionConstraints.gridx = 0
        descriptionConstraints.gridy = 0
        descriptionConstraints.gridheight = GridBagConstraints.REMAINDER
        descriptionConstraints.weighty = 1.0
        descriptionPanel.add(descriptionLabel, descriptionConstraints)

        // Right panel (input fields)
        val inputPanel = JPanel(GridBagLayout())
        val inputConstraints = GridBagConstraints().apply {
            fill = GridBagConstraints.HORIZONTAL
            insets = Insets(5, 5, 5, 5)
            weightx = 1.0
        }

        // Access settings using ApplicationManager
        val settings = ACRToolWindowSettings.getInstance(project!!).state

        userName = JTextField(settings.userName)
        projectID = JTextField(settings.projectID)
        LLMKeyField = JTextField(settings.LLMKeyName)
        autocoderoverAPIKeyField = JTextField(settings.autocoderoverAPIKey)
        autocoderoverAPIUrlField = JTextField(settings.autocoderoverAPIUrl)

        val providerOptions = arrayOf("Anthropic", "Gemini", "OpenAI", "OpenAI_with_acr_trial_runs", "Anthropic_with_acr_trial_runs")
        providerDropdown = ComboBox(providerOptions).apply {
            selectedItem = settings.provider
        }

        // Initially hide the model dropdown
        modelDropdown = ComboBox(arrayOf<String>()).apply {
            isVisible = true
        }

        modelLabel = JLabel("Model:").apply {
            font = Font("Segoe UI", Font.PLAIN, 12)
            isVisible = true
        }

        // Add input labels and fields to the input panel
        addInputField("User Name:", userName!!, inputPanel, inputConstraints, 0)
        addInputField("AutoCodeRover Authentication Token:", autocoderoverAPIKeyField!!, inputPanel, inputConstraints, 1)
        addInputField("AutoCodeRover API Domain:", autocoderoverAPIUrlField!!, inputPanel, inputConstraints, 2)
        addInputField("Project ID:", projectID!!, inputPanel, inputConstraints, 3)
        addInputField("LLM Key Name:", LLMKeyField!!, inputPanel, inputConstraints, 4)
        addInputField("Provider:", providerDropdown as ComboBox<String>, inputPanel, inputConstraints, 5)
        addInputField("Model:", modelDropdown as ComboBox<String>, inputPanel, inputConstraints, 6)

        // Add description and input panels to the main panel
        constraints.gridx = 0
        constraints.gridy = 0
        constraints.weightx = 0.4
        constraints.weighty = 1.0
        constraints.fill = GridBagConstraints.BOTH
        mainPanel.add(descriptionPanel, constraints)

        constraints.gridx = 1
        constraints.weightx = 0.6
        mainPanel.add(inputPanel, constraints)

        // Add title and main content to the settings panel
        settingsPanel?.add(titlePanel, BorderLayout.NORTH)
        settingsPanel?.add(mainPanel, BorderLayout.CENTER)

        SwingUtilities.invokeLater {
            // Update model dropdown initially based on the selected provider
            if (settings.provider != "") {
                updateModelDropdown(settings.provider)
            } else {
                updateModelDropdown("Anthropic")
            }
        }

        // Listen for provider dropdown changes to update model options
        providerDropdown?.addItemListener { event ->
            if (event.stateChange == ItemEvent.SELECTED) {
                val selectedProvider = event.item.toString()
                logger.info("Provider selected: $selectedProvider")
                updateModelDropdown(selectedProvider)
            }
        }

        return settingsPanel
    }

    private fun addInputField(labelText: String, field: JComponent, panel: JPanel, constraints: GridBagConstraints, row: Int) {
        val label = JLabel(labelText).apply {
            font = Font("Segoe UI", Font.PLAIN, 12)
        }

        constraints.gridx = 0
        constraints.gridy = row
        panel.add(label, constraints)

        constraints.gridx = 1
        panel.add(field, constraints)
    }

    private fun updateModelDropdown(provider: String) {
        logger.info("Updating model dropdown for provider: $provider")
        modelDropdown?.removeAllItems() // Clear the previous items first

        val models = when (provider) {
            "Anthropic" -> arrayOf("claude-3-5-sonnet-20240620", "claude-3-opus-20240229", "claude-3-sonnet-20240229", "claude-3-haiku-20240307")
            "Gemini" -> arrayOf("gemini-1.0-pro-002", "gemini-1.5-pro-preview-0409")
            "OpenAI" -> arrayOf("gpt-4o-2024-11-20", "gpt-4o-2024-08-06", "gpt-4o-2024-05-13", "gpt-4-turbo-2024-04-09", "gpt-4-0125-preview", "gpt-4-1106-preview")
            "OpenAI_with_acr_trial_runs" -> arrayOf("gpt-4o-2024-11-20", "gpt-4o-2024-08-06", "gpt-4o-2024-05-13", "gpt-4-turbo-2024-04-09", "gpt-4-0125-preview", "gpt-4-1106-preview", "gpt-3.5-turbo-0125", "gpt-3.5-turbo-1106", "gpt-3.5-turbo-16k-0613", "gpt-3.5-turbo-0613", "gpt-4-0613")
            "Anthropic_with_acr_trial_runs" -> arrayOf("claude-3-opus-20240229", "claude-3-sonnet-20240229", "claude-3-haiku-20240307")
            else -> arrayOf()
        }

        logger.info("Models: $models") // Check what models are being added
        models.forEach { model ->
            modelDropdown?.addItem(model)
        }

        // After adding the models, set the first one as the default (optional)
        if (models.isNotEmpty()) {
            modelDropdown?.selectedIndex = 0
        }
        modelDropdown?.isVisible = true
        modelDropdown?.revalidate()
        modelDropdown?.repaint() // Force a repaint to ensure visibility
    }

    override fun isModified(): Boolean {
        val settings = ACRToolWindowSettings.getInstance(project!!).state
        return  userName?.text != settings.userName ||
                projectID?.text != settings.projectID ||
                LLMKeyField?.text != settings.LLMKeyName  ||
                autocoderoverAPIKeyField?.text != settings.autocoderoverAPIKey ||
                autocoderoverAPIUrlField?.text != settings.autocoderoverAPIUrl ||
                providerDropdown?.selectedItem != settings.provider ||
                modelDropdown?.selectedItem != settings.model
    }

    override fun apply() {
        val settings = ACRToolWindowSettings.getInstance(project!!).state
        settings.userName = userName?.text ?: ""
        settings.projectID = projectID?.text ?: ""
        settings.LLMKeyName = LLMKeyField?.text ?: ""
        settings.autocoderoverAPIKey = autocoderoverAPIKeyField?.text ?: ""
        settings.autocoderoverAPIUrl = autocoderoverAPIUrlField?.text ?: ""
        settings.provider = providerDropdown?.selectedItem as? String ?: ""
        settings.model = modelDropdown?.selectedItem as? String ?: ""

        ACRToolWindowSettings.getInstance(project!!).loadState(settings)
    }

    override fun getDisplayName(): String {
        return "AutoCodeRover Plugin Settings"
    }

    override fun reset() {
        val settings = ACRToolWindowSettings.getInstance(project!!).state
        userName?.text = settings.userName
        projectID?.text = settings.projectID
        LLMKeyField?.text = settings.LLMKeyName
        autocoderoverAPIKeyField?.text = settings.autocoderoverAPIKey
        autocoderoverAPIUrlField?.text = settings.autocoderoverAPIUrl
        providerDropdown?.selectedItem = settings.provider
        modelDropdown?.selectedItem = settings.model
    }
}
