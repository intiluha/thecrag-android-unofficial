package xyz.intiluha.thecrag.ui

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import xyz.intiluha.thecrag.TheCragApp
import xyz.intiluha.thecrag.domain.WORLD_ID
import xyz.intiluha.thecrag.ui.about.AboutScreen
import xyz.intiluha.thecrag.ui.account.AccountScreen
import xyz.intiluha.thecrag.ui.logbook.LogbookScreen
import xyz.intiluha.thecrag.ui.browse.AreaScreen
import xyz.intiluha.thecrag.ui.common.LocalMainNav
import xyz.intiluha.thecrag.ui.common.MainPage
import xyz.intiluha.thecrag.ui.common.OfflineBar
import xyz.intiluha.thecrag.ui.favourites.FavouritesScreen
import xyz.intiluha.thecrag.ui.map.MapScreen
import xyz.intiluha.thecrag.ui.route.RouteScreen
import xyz.intiluha.thecrag.ui.search.SearchScreen
import xyz.intiluha.thecrag.ui.theme.TheCragTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { TheCragTheme { AppNav() } }
    }
}

/**
 * The Offline bar above whatever screen is showing. Each screen keeps its own
 * Scaffold; while the bar is up it has taken the status bar inset, so the screen
 * below is told that inset is consumed and its top bar sits right under the bar.
 */
@Composable
fun AppNav() {
    val online by TheCragApp.graph(LocalContext.current).connectivity.online.collectAsState()
    Column(Modifier.fillMaxSize()) {
        if (!online) OfflineBar()
        Box(if (online) Modifier else Modifier.consumeWindowInsets(WindowInsets.statusBars)) { NavGraph() }
    }
}

@Composable
private fun NavGraph() {
    val nav = rememberNavController()
    // The "⋮" menu of every page. World goes back to the page the app started on; the others open on top
    // (the menu greys out the page one is on, so none opens over itself).
    val go: (MainPage) -> Unit = { page ->
        when (page) {
            MainPage.WORLD -> while (nav.previousBackStackEntry != null) nav.popBackStack()
            MainPage.OFFLINE -> nav.navigate("favourites")
            MainPage.LOGBOOK -> nav.navigate("logbook")
            MainPage.ACCOUNT -> nav.navigate("account")
            MainPage.ABOUT -> nav.navigate("about")
        }
    }
    CompositionLocalProvider(LocalMainNav provides go) { NavGraph(nav) }
}

@Composable
private fun NavGraph(nav: NavHostController) {
    NavHost(nav, startDestination = "area/$WORLD_ID") {
        composable("area/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { entry ->
            val id = entry.arguments?.getLong("id") ?: WORLD_ID
            AreaScreen(
                areaId = id,
                onOpenArea = { nav.navigate("area/$it") },
                onOpenRoute = { nav.navigate("route/$it") },
                onSearch = { ancestor, name -> nav.navigate("search?ancestor=$ancestor&name=${Uri.encode(name)}") },
                onOpenMap = { loc, zoom ->
                    nav.navigate("map/${loc?.lat ?: 20.0}/${loc?.lon ?: 0.0}/${if (loc == null) 1 else zoom}")
                },
                onFavourites = { nav.navigate("favourites") },
                onAccount = { nav.navigate("account") },
            )
        }
        composable("route/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { entry ->
            val id = entry.arguments?.getLong("id") ?: return@composable
            RouteScreen(
                routeId = id,
                onOpenArea = { nav.navigate("area/$it") },
                onAccount = { nav.navigate("account") },
            )
        }
        composable(
            "map/{lat}/{lon}/{zoom}",
            arguments = listOf(
                navArgument("lat") { type = NavType.StringType },
                navArgument("lon") { type = NavType.StringType },
                navArgument("zoom") { type = NavType.StringType },
            ),
        ) { entry ->
            val a = entry.arguments
            MapScreen(
                lat = a?.getString("lat")?.toDoubleOrNull() ?: 20.0,
                lon = a?.getString("lon")?.toDoubleOrNull() ?: 0.0,
                zoom = a?.getString("zoom")?.toDoubleOrNull() ?: 1.0,
                onOpenArea = { nav.navigate("area/$it") },
            )
        }
        composable(
            "search?ancestor={ancestor}&name={name}",
            arguments = listOf(
                navArgument("ancestor") { type = NavType.LongType; defaultValue = WORLD_ID },
                navArgument("name") { type = NavType.StringType; nullable = true; defaultValue = null },
            ),
        ) { entry ->
            SearchScreen(
                scopeId = entry.arguments?.getLong("ancestor") ?: WORLD_ID,
                scopeName = entry.arguments?.getString("name"),
                onOpenArea = { nav.navigate("area/$it") },
                onOpenRoute = { nav.navigate("route/$it") },
            )
        }
        composable("about") { AboutScreen() }
        composable("favourites") { FavouritesScreen(onOpenArea = { nav.navigate("area/$it") }) }
        composable("account") { AccountScreen(onLogbook = { nav.navigate("logbook") }) }
        composable("logbook") {
            LogbookScreen(onOpenRoute = { nav.navigate("route/$it") }, onAccount = { nav.navigate("account") })
        }
    }
}
