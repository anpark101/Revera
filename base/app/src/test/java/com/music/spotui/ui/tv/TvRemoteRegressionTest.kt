/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.ui.tv

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Remote-only regression coverage at a typical 960 × 540 dp TV viewport. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w960dp-h540dp-land-television-xhdpi", application = Application::class)
class TvRemoteRegressionTest {
    @get:Rule val rule = createComposeRule()

    @Composable
    private fun Remote(content: @Composable () -> Unit) {
        val mode = LocalInputModeManager.current
        LaunchedEffect(Unit) { mode.requestInputMode(InputMode.Keyboard) }
        content()
    }

    @Test fun longPermissionsKeepConsentAndActionsVisible() {
        rule.setContent {
            Remote {
                var accepted by remember { mutableStateOf(false) }
                TvPermissionDialog({}, {}, { Text("Install extension") },
                    consent = { Checkbox(accepted, { accepted = it }) },
                    confirmButton = { TextButton({}, enabled = accepted) { Text("Install") } },
                    dismissButton = { TextButton({}) { Text("Cancel") } },
                ) { repeat(100) { Text("Permission $it: Explanation of access requested by this extension.") } }
            }
        }
        rule.onNodeWithText("Install").assertIsDisplayed().assertIsNotEnabled()
        rule.onNodeWithText("Cancel").assertIsDisplayed()
        rule.onNode(isToggleable()).assertIsDisplayed()
        // Scroll with the remote, never a touch swipe. The final permission must be reachable.
        repeat(80) { rule.onNode(isFocused()).performKeyInput { pressKey(Key.DirectionDown) } }
        rule.onNodeWithText("Permission 99: Explanation of access requested by this extension.").assertIsDisplayed()
        rule.onNode(isToggleable()).requestFocus()
        rule.onNode(isToggleable()).performKeyInput { pressKey(Key.DirectionCenter) }
        rule.onNodeWithText("Install").assertIsEnabled().assertIsDisplayed()
    }

    @Test fun searchFieldOpensEditsAndSubmitsUsingRemote() {
        var submitted = ""
        rule.setContent {
            Remote {
                var query by remember { mutableStateOf("") }
                Column {
                    TvSearchField(query, { query = it }, { submitted = query }, { query = "" })
                }
            }
        }
        // The button, not the IME, takes initial focus on entering Search.
        rule.onNode(hasText("Search") and hasClickAction() and !hasSetTextAction()).assertIsFocused()
        rule.onNode(hasSetTextAction()).performTextInput("M83")
        rule.onNode(hasText("Search") and hasClickAction() and !hasSetTextAction()).requestFocus()
        rule.onNode(hasText("Search") and hasClickAction() and !hasSetTextAction()).performKeyInput { pressKey(Key.DirectionCenter) }
        rule.runOnIdle { assertEquals("M83", submitted) }
        rule.onNode(hasText("Clear") and hasClickAction()).performClick()
        rule.onNode(hasSetTextAction()).assert(SemanticsMatcher.expectValue(
            androidx.compose.ui.semantics.SemanticsProperties.EditableText,
            androidx.compose.ui.text.AnnotatedString(""),
        ))
    }
}
