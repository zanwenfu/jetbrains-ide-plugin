package com.example.jetbrainsplugin.settings

import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.project.Project

@Service
@State(
    name = "ACRToolWindowSettings",
    storages = [Storage("ACRToolWindowPlugin.xml")]
)
class ACRToolWindowSettings(private val project: Project) : PersistentStateComponent<ACRToolWindowSettings.State> {

    data class State(
            var userName: String = "",
            var projectID: String = "",
            var LLMKeyName: String = "",
            var autocoderoverAPIKey: String = "",
            var autocoderoverAPIUrl: String = "",
            var provider: String = "",
            var model: String = ""
    )

    private var state = State()

    override fun getState(): State {
        return state
    }

    override fun loadState(state: State) {
        this.state = state
    }

    // Get settings for a specific project
    companion object {
        fun getInstance(project: Project): ACRToolWindowSettings {
            return project.getService(ACRToolWindowSettings::class.java)
        }
    }
}
