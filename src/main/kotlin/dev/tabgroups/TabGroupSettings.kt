package dev.tabgroups

import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.service
import com.intellij.openapi.project.ProjectManager

/** Settings shared by all projects. */
@Service(Service.Level.APP)
@State(name = "TabGroupSettings", storages = [Storage("tabGroups.xml")])
class TabGroupSettings : PersistentStateComponent<TabGroupSettings.State> {
    data class State(var enabled: Boolean = true, var groups: String = ExtensionGroups.DEFAULT.toString())

    /** Read on background threads. */
    @Volatile
    var enabled = true
        private set

    @Volatile
    var groups = ExtensionGroups.DEFAULT
        private set

    /** Saves the settings and applies them to every open project. Call it on the EDT. */
    fun update(enabled: Boolean = this.enabled, groups: ExtensionGroups = this.groups) {
        if (enabled == this.enabled && groups == this.groups) return
        this.enabled = enabled
        this.groups = groups
        ProjectManager.getInstance().openProjects.forEach { TabGroupService.getInstance(it).settingsChanged() }
    }

    override fun getState() = State(enabled, groups.toString())

    override fun loadState(state: State) {
        enabled = state.enabled
        // The file may have been edited by hand.
        groups = runCatching { ExtensionGroups.parse(state.groups) }.getOrDefault(ExtensionGroups.DEFAULT)
    }

    override fun noStateLoaded() {
        // Where versions before 0.5 kept the on/off switch.
        enabled = PropertiesComponent.getInstance().getBoolean("dev.tabgroups.enabled", true)
    }

    companion object {
        fun getInstance(): TabGroupSettings = service()
    }
}
