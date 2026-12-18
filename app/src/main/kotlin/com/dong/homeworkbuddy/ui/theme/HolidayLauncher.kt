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
        // The application id. Debug is the manifest package plus ".debug".
        val packageName = context.packageName
        // Turn the new alias on first, so the home screen always has one icon.
        setEnabled(manager, component(packageName, holiday), true)
        aliases.forEach { (key, _) ->
            if (key != holiday) setEnabled(manager, component(packageName, key), false)
        }
    }

    /**
     * Class name of the activity-alias for [holiday].
     *
     * The manifest writes `.LauncherChristmas` against the namespace [MANIFEST_PACKAGE].
     * Debug's application id is that package plus `.debug`, so this must not use
     * [Context.getPackageName].
     */
    fun aliasClass(holiday: Holiday): String {
        val name = aliases.first { it.first == holiday }.second
        return "$MANIFEST_PACKAGE.$name"
    }

    private fun component(packageName: String, holiday: Holiday): ComponentName =
        ComponentName(packageName, aliasClass(holiday))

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

/** `namespace` in app/build.gradle.kts. Not the debug application id. */
private const val MANIFEST_PACKAGE = "com.dong.homeworkbuddy"
