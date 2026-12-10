package com.music.spotui.ui.tv

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.music.spotui.ui.navigation.Routes
import com.music.spotui.ui.screens.ExtensionEntryScreen
import com.music.spotui.ui.screens.ExtensionPageScreen
import com.music.spotui.ui.screens.ExtensionScreen
import com.music.spotui.ui.screens.ExtensionsScreen

/**
 * Extensions on TV: store, installed extensions, extension pages and settings, mounted below
 * BitChord's floating tvOS capsule top bar with full D-pad/remote navigation support.
 */
@Composable
internal fun TvExtensions() {
    TvChromePinned()
    val nav = rememberNavController()
    val id = listOf(navArgument("id") { type = NavType.StringType; defaultValue = "" })
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = TvDimensions.ContentTop),
    ) {
        NavHost(nav, startDestination = Routes.Extensions.route) {
            composable(Routes.Extensions.route) { ExtensionsScreen(nav) }
            composable("${Routes.Extension.route}/{id}", arguments = id) {
                ExtensionScreen(nav, it.arguments?.getString("id").orEmpty())
            }
            composable("${Routes.ExtensionEntry.route}/{id}", arguments = id) {
                ExtensionEntryScreen(nav, it.arguments?.getString("id").orEmpty())
            }
            composable("extension-page/{id}", arguments = id) {
                ExtensionPageScreen(nav, it.arguments?.getString("id").orEmpty())
            }
        }
    }
}
