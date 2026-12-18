package com.dong.homeworkbuddy.ui.theme

import com.dong.homeworkbuddy.core.time.Holiday
import org.junit.Assert.assertEquals
import org.junit.Test

class HolidayLauncherTest {
    @Test
    fun aliasClassUsesTheManifestPackageNotTheDebugApplicationId() {
        // `.LauncherChristmas` in the manifest is this namespace. Debug's application id adds
        // ".debug", and PackageManager crashes if the class name uses that id.
        assertEquals("com.dong.homeworkbuddy.LauncherDefault", HolidayLauncher.aliasClass(Holiday.NONE))
        assertEquals("com.dong.homeworkbuddy.LauncherNewYear", HolidayLauncher.aliasClass(Holiday.NEW_YEAR))
        assertEquals("com.dong.homeworkbuddy.LauncherTet", HolidayLauncher.aliasClass(Holiday.TET))
        assertEquals(
            "com.dong.homeworkbuddy.LauncherChildrensDay",
            HolidayLauncher.aliasClass(Holiday.CHILDRENS_DAY),
        )
        assertEquals("com.dong.homeworkbuddy.LauncherMidAutumn", HolidayLauncher.aliasClass(Holiday.MID_AUTUMN))
        assertEquals("com.dong.homeworkbuddy.LauncherChristmas", HolidayLauncher.aliasClass(Holiday.CHRISTMAS))
    }
}
