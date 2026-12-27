package nl.elegast.app.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.elegast.app.ui.ElegastButton
import nl.elegast.app.ui.ElegastChip
import nl.elegast.app.ui.Icons
import nl.elegast.app.ui.IconBtn
import nl.elegast.app.ui.Segmented
import nl.elegast.app.ui.SettingGroup
import nl.elegast.app.ui.SwitchRow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** What a screen reader hears of the shared controls (#113) and how big their tap area is (#114). */
@RunWith(AndroidJUnit4::class)
class ControlSemanticsTest {
    @get:Rule val rule = createComposeRule()

    @Test fun aChipSaysWhetherItIsOn() {
        var on by mutableStateOf(false)
        rule.setScreen { ElegastChip("Home", on, { on = !on }) }
        rule.onNodeWithText("Home").assertIsOff()
        rule.onNodeWithText("Home").performClick()
        rule.onNodeWithText("Home").assertIsOn()
    }

    @Test fun aSegmentedChoiceSaysWhichOptionIsSelected() {
        var chosen by mutableStateOf("a")
        rule.setScreen { Segmented(listOf("a", "b"), chosen, { "Option $it" }, { chosen = it }) }
        rule.onNodeWithText("Option a").assertIsSelected()
        rule.onNodeWithText("Option b").assertIsNotSelected()
        rule.onNodeWithText("Option b").performClick()
        rule.onNodeWithText("Option b").assertIsSelected()
        rule.onNodeWithText("Option a").assertIsNotSelected()
        assertEquals("b", chosen)
    }

    @Test fun aSwitchRowToggleswhereverTheRowIsTapped() {
        var on by mutableStateOf(false)
        rule.setScreen { SettingGroup { SwitchRow("Live words", on, { on = it }, subtitle = "Shows words while you talk", last = true) } }
        rule.onNodeWithText("Live words").assertIsOff()
        // The title and the subtitle are part of the switch, so a tap on the text works.
        rule.onNodeWithText("Shows words while you talk").performClick()
        rule.onNodeWithText("Live words").assertIsOn()
        assertEquals(true, on)
    }

    @Test fun everyControlHasAtLeastAFortyEightDpTapArea() {
        rule.setScreen {
            Column {
                IconBtn(Icons.Close, "Icon button", {})
                ElegastButton("Plain button", {})
                ElegastChip("Chip", false, {})
                Segmented(listOf("a", "b"), "a", { "Option $it" }, {})
                SettingGroup { SwitchRow("Switch row", false, {}, last = true) }
            }
        }
        for (node in listOf(rule.onNodeWithContentDescription("Icon button"), rule.onNodeWithText("Plain button"), rule.onNodeWithText("Chip"), rule.onNodeWithText("Option a"), rule.onNodeWithText("Switch row"))) {
            node.assertHeightIsAtLeast(48.dp)
        }
        rule.onNodeWithContentDescription("Icon button").assertWidthIsAtLeast(48.dp)
    }
}
