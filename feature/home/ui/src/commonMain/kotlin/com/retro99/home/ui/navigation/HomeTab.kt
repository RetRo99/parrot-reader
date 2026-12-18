package com.retro99.home.ui.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.outlined.Bookmark
import androidx.compose.ui.graphics.vector.ImageVector
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.StringResource
import resources.translations.home_tab_home
import resources.translations.home_tab_library
import resources.translations.home_tab_saved
import resources.translations.home_tab_you

/**
 * The four places of the app, in the same order and spot on every platform: the bottom bar on a
 * phone, the rail on a wide window, the header's links on the wide web (redesign rule 1).
 *
 * Series is a view inside [Library]; Statistics and Settings are pages inside [You]; Notes became
 * [Saved]. Each tab has its own back stack and keeps its navigation state apart from the others.
 *
 * @property icon The icon to display in the navigation bar item.
 * @property labelRes The string resource for the tab label.
 * @property startDestination The initial destination for this tab's back stack.
 */
enum class HomeTab(
    val icon: ImageVector,
    val labelRes: StringResource,
    val startDestination: HomeDestination,
) {
    Home(
        icon = Icons.Filled.Home,
        labelRes = StringRes.home_tab_home,
        startDestination = HomeDestination.HomeScreen,
    ),
    Library(
        icon = Icons.AutoMirrored.Filled.MenuBook,
        labelRes = StringRes.home_tab_library,
        startDestination = HomeDestination.BooksList,
    ),
    Saved(
        icon = Icons.Outlined.Bookmark,
        labelRes = StringRes.home_tab_saved,
        startDestination = HomeDestination.NotesHighlights(),
    ),
    You(
        icon = Icons.Filled.Person,
        labelRes = StringRes.home_tab_you,
        startDestination = HomeDestination.You,
    ),
    ;

    companion object {
        /**
         * The tab the app opens on. Library until the Home screen is more than the interim one
         * (run A4): the app still opens on the shelf, as before.
         */
        val DEFAULT = Library

        /** The tab a book opened from a link, the widget or a notification sits in: Back lands on the shelf. */
        val READER_LINK = Library
    }
}
