package app.drivedeck

import android.content.Context
import android.content.SharedPreferences

/** Settings shared between the home screen and the home-gesture service. */
object Prefs {
    const val NAME = "drivedeck"

    const val KEY_DOCK = "dock"
    const val KEY_NAV = "nav"
    const val KEY_HOME_BUTTON = "home_button"
    const val KEY_SWIPE_HOME = "swipe_home"
    const val KEY_HIDE_IN = "hide_in"
    const val KEY_BTN_X = "btn_x"
    const val KEY_BTN_Y = "btn_y"
    const val KEY_TILE_APP = "tile_app"
    const val KEY_THEME = "theme"
    const val KEY_LAT = "lat"
    const val KEY_LON = "lon"

    const val KEY_SHOW_ON_HOME = "show_on_home"
    const val KEY_PINS = "pins"
    const val KEY_AUTOSTART = "autostart_tile_app"
    const val KEY_LAST_BOOT = "last_boot"
    const val KEY_HOTSPOT_AT_START = "hotspot_at_start"
    const val KEY_PHONE = "phone_app"
    const val KEY_OWN_SWITCHER = "own_switcher"
    const val KEY_OWN_SPLIT = "own_split"
    const val KEY_APP_DOCK = "app_dock"
    const val KEY_NAVCARD = "nav_card"
    const val KEY_NAVCARD_ALWAYS = "nav_card_always"
    const val KEY_MINI_PLAYER = "mini_player"
    const val KEY_APP_ORDER = "app_order"
    /** Set once the first app page has been filled with the chosen ten apps. */
    const val KEY_FIRST_PAGE_SET = "first_page_set_v1"
    const val KEY_PLACE_PREFIX = "place_"
    const val KEY_NAVCARD_X = "nav_card2_x_"
    const val KEY_NAVCARD_Y = "nav_card2_y_"

    const val DEFAULT_TILE_APP = "nl.flitsmeister"
    const val MAX_PINS = 2

    /** The app shown in the small tile; Flitsmeister unless the user picked another. */
    fun tileApp(prefs: SharedPreferences): String? =
        prefs.getString(KEY_TILE_APP, DEFAULT_TILE_APP)?.takeIf { it.isNotBlank() }

    fun get(context: Context): SharedPreferences =
        context.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    fun hideIn(prefs: SharedPreferences): Set<String> =
        prefs.getString(KEY_HIDE_IN, "")!!.split(",").filter { it.isNotBlank() }.toSet()

    fun setHideIn(prefs: SharedPreferences, packages: Collection<String>) {
        prefs.edit().putString(KEY_HIDE_IN, packages.joinToString(",")).apply()
    }
}
