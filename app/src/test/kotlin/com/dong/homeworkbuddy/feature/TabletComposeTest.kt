package com.dong.homeworkbuddy.feature

import android.content.Context
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Galaxy Tab S10 FE in landscape: 1316×823 dp at 280 dpi (2304×1440 px).
 * Animations are off before the activity starts, so the owl's frame clock does not hang waitForIdle.
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "sw600dp-w1316dp-h823dp-land-280dpi")
abstract class TabletComposeTest {
    protected val composeRule = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val rules: TestRule = RuleChain.outerRule(StillAnimationsRule()).around(composeRule)

    protected fun capture(name: String) {
        val file = File("build/outputs/roborazzi/$name.png")
        file.parentFile?.mkdirs()
        composeRule.onRoot().captureRoboImage(file)
    }
}

/** Turns system animations off. Must run before the Compose activity is created. */
private class StillAnimationsRule : TestRule {
    override fun apply(base: Statement, description: Description): Statement = object : Statement() {
        override fun evaluate() {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val resolver = context.contentResolver
            Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
            Settings.Global.putFloat(resolver, Settings.Global.TRANSITION_ANIMATION_SCALE, 0f)
            Settings.Global.putFloat(resolver, Settings.Global.WINDOW_ANIMATION_SCALE, 0f)
            base.evaluate()
        }
    }
}
