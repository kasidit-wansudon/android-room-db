package com.oakstack.roomdb.shop

import android.net.Uri
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.ViewModelProvider
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The whole app on the seed database, which has version 1. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class ShopTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    private fun waitFor(text: String) = ui.waitUntil(10_000) { ui.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty() }
    private fun waitGone(text: String) = ui.waitUntil(10_000) { ui.onAllNodes(hasText(text)).fetchSemanticsNodes().isEmpty() }
    private fun field(label: String) = ui.onNode(hasText(label) and hasSetTextAction())

    @Test fun `search, sell, change and restore`() {
        waitFor("Hand grinder")
        field("Name, SKU or description").performTextInput("คั่ว ดอย")
        waitGone("Hand grinder")
        ui.onAllNodesWithContentDescription("Take one", substring = true).assertCountEquals(1)

        val backup = Uri.fromFile(File(ui.activity.cacheDir, "test.db"))
        val model = ViewModelProvider(ui.activity)[ShopViewModel::class.java]
        model.backup(backup)
        waitFor("Backup written")

        ui.onNodeWithContentDescription("Take one", substring = true).performClick()
        waitFor("13")
        ui.onNodeWithText("กาแฟคั่วเข้ม", substring = true).performClick()
        waitFor("285.00")
        field("Price").performTextReplacement("1.234")
        ui.onNodeWithText("Save").assertIsNotEnabled()
        field("Price").performTextReplacement("299")
        ui.onNodeWithText("Save").performClick()
        waitFor("CF-101  ·  ฿299.00  ·  Coffee")
        ui.onNodeWithText("13").assertExists()

        model.restore(backup)
        waitFor("CF-101  ·  ฿285.00  ·  Coffee")
        waitFor("14")
        ui.onNodeWithText("Hand grinder").assertExists()
    }
}
