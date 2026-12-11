package suhareb.relay

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Rule
import org.junit.Test

/** UI navigation + error-state smoke tests. Run on a device or emulator: ./gradlew connectedDebugAndroidTest */
class NavigationTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    @Test fun bottomNavigationSwitchesScreens() {
        rule.onNodeWithText("Your connection, shared.").assertIsDisplayed()
        rule.onNodeWithTag("nav_devices").performClick()
        rule.onNodeWithText("No active session.").assertIsDisplayed()
        rule.onNodeWithTag("nav_stats").performClick()
        rule.onNodeWithText("This session").assertIsDisplayed()
        rule.onNodeWithTag("nav_settings").performClick()
        rule.onNodeWithText("Appearance").assertIsDisplayed()
        rule.onNodeWithTag("nav_home").performClick()
        rule.onNodeWithText("Start sharing").assertIsDisplayed()
    }
}
