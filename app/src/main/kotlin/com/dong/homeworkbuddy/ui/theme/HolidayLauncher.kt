package com.dong.homeworkbuddy.ui.theme

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import com.dong.homeworkbuddy.core.time.Holiday

/**
 * Picks the launcher alias whose splash color matches [holiday].
 *
 * Android paints the splash from the activity theme before app code runs, so this changes the
 * *next* cold start. The icon and the label stay the same. The alias changes only when the
 * holiday changes, because Samsung can move the home-screen icon when the launcher component changes.
 */
internal object HolidayLauncher {
    private val aliases = listOf(
        Holiday.NONE to "LauncherDefault",
        Holiday.NEW_YEAR to "LauncherNewYear",
        Holiday.TET to "LauncherTet",
        Holiday.CHILDRENS_DAY to "LauncherChildrensDay",
        Holiday.MID_AUTUMN to "LauncherMidAutumn",
        Holiday.CHRISTMAS to "LauncherChristmas",
    )

    fun apply(context: Context, holiday: Holiday) {
        val manager = context.packageManager
        val packageName = context.packageName
        // Turn the new alias on first, so the home screen always has one icon.
        setEnabled(manager, component(packageName, holiday), true)
        aliases.forEach { (key, _) ->
            if (key != holiday) setEnabled(manager, component(packageName, key), false)
        }
    }

    private fun component(packageName: String, holiday: Holiday): ComponentName {
        val name = aliases.first { it.first == holiday }.second
        return ComponentName(packageName, "$packageName.$name")
    }

    private fun setEnabled(manager: PackageManager, component: ComponentName, enabled: Boolean) {
        val enabledNow = when (manager.getComponentEnabledSetting(component)) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true

            PackageManager.COMPONENT_ENABLED_STATE_DISABLED -> false

            // Only LauncherDefault is enabled in the manifest. The others start disabled.
            else -> component.className.endsWith("LauncherDefault")
        }
        if (enabledNow == enabled) return
        val state = if (enabled) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }
        manager.setComponentEnabledSetting(component, state, PackageManager.DONT_KILL_APP)
    }
}
