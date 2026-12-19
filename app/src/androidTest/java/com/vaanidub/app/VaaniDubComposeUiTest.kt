package com.vaanidub.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VaaniDubComposeUiTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun homeAndModelsAndSettingsTabsNavigateCleanly() {
        composeRule.onNodeWithText("VaaniDub Studio").assertIsDisplayed()
        composeRule.onNodeWithText("Models").performClick()
        composeRule.onNodeWithText("Offline AI Models").assertIsDisplayed()
        composeRule.onNodeWithText("Settings").performClick()
        composeRule.onNodeWithText("Performance & App Settings").assertIsDisplayed()
    }
}
