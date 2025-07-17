package com.example.jetbrainsplugin

import com.example.jetbrainsplugin.actions.applyDiffCodeToEditor
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.Messages
import com.intellij.ui.components.JBScrollPane
import javax.swing.Action
import javax.swing.JComponent
import javax.swing.JTextArea

class ApplyCodeToEditorAction : AnAction() {
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return

        // Show the dialog to input diff text
        val dialog = DiffInputDialog()
        if (dialog.showAndGet()) {
            val diffText = dialog.getDiffText()
            if (diffText.isNotBlank()) {
                applyDiffCodeToEditor(diffText, project)


                Messages.showInfoMessage("Diff applied", "Info")
            } else {
                Messages.showErrorDialog("Diff text cannot be empty.", "Error")
            }
        }
    }

    class DiffInputDialog : DialogWrapper(true) {
        private val textArea: JTextArea = JTextArea(20, 60)

        init {
            init()
            title = "Enter Diff Patch"
        }

        override fun createCenterPanel(): JComponent {
            return JBScrollPane(textArea)
        }

        fun getDiffText(): String {
            return textArea.text
        }

        override fun createActions(): Array<Action> {
            return arrayOf(okAction, cancelAction)
        }
    }


}
