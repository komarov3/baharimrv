package ke.co.baharilink.baharimrv.ui

import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.annotation.DrawableRes
import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.data.local.UserRole
import ke.co.baharilink.baharimrv.data.local.userRole
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavType
import androidx.navigation.NamedNavArgument
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import ke.co.baharilink.baharimrv.ui.auth.AuthScreen
import ke.co.baharilink.baharimrv.ui.auth.AuthViewModel
import ke.co.baharilink.baharimrv.ui.components.LoadingState
import ke.co.baharilink.baharimrv.ui.components.LocalSessionActive
import ke.co.baharilink.baharimrv.ui.components.OfflineBanner
import ke.co.baharilink.baharimrv.ui.credits.CreditsScreen
import ke.co.baharilink.baharimrv.ui.home.HomeScreen
import ke.co.baharilink.baharimrv.ui.marketplace.MarketplaceScreen
import ke.co.baharilink.baharimrv.ui.moduleentry.ModuleEntryScreen
import ke.co.baharilink.baharimrv.ui.notifications.NotificationsScreen
import ke.co.baharilink.baharimrv.ui.monitor.MonitorScreen
import ke.co.baharilink.baharimrv.ui.monitor.SubmissionHistoryScreen
import ke.co.baharilink.baharimrv.ui.onboarding.OnboardingScreen
import ke.co.baharilink.baharimrv.ui.onboarding.OnboardingStatus
import ke.co.baharilink.baharimrv.ui.onboarding.OnboardingViewModel
import ke.co.baharilink.baharimrv.ui.onboarding.TourRole
import ke.co.baharilink.baharimrv.ui.onboarding.shouldShowTour
import ke.co.baharilink.baharimrv.ui.planting.PlantingActivityScreen
import ke.co.baharilink.baharimrv.ui.planting.PlantingDetailScreen
import ke.co.baharilink.baharimrv.ui.planting.PlantingListScreen
import ke.co.baharilink.baharimrv.ui.projects.AddActivityScreen
import ke.co.baharilink.baharimrv.ui.projects.AddPlotScreen
import ke.co.baharilink.baharimrv.ui.projects.EditPlotScreen
import ke.co.baharilink.baharimrv.ui.projects.EditProjectScreen
import ke.co.baharilink.baharimrv.ui.projects.MonitorManagementScreen
import ke.co.baharilink.baharimrv.ui.projects.ProjectDetailScreen
import ke.co.baharilink.baharimrv.ui.projects.ProjectsScreen
import ke.co.baharilink.baharimrv.ui.profile.ProfileScreen
import ke.co.baharilink.baharimrv.ui.satellite.SatelliteMonitoringScreen
import ke.co.baharilink.baharimrv.ui.verification.VerifierQueueScreen
import ke.co.baharilink.baharimrv.ui.verification.VerificationScreen
import ke.co.baharilink.baharimrv.ui.wallet.WalletScreen

private object Routes {
    const val HOME = "home"
    const val MODULE_ENTRY = "module-entry"
    const val PROJECTS = "projects"
    const val MONITOR = "monitor"
    const val PLANTING = "planting"
    const val PLANTING_CREATE = "planting/create"
    const val PLANTING_DETAIL = "planting/detail/{activityId}"
    const val SATELLITE = "satellite/{projectId}"
    const val CREDITS = "credits"
    const val WALLET = "wallet"
    const val PROFILE = "profile"
    const val VERIFICATION = "verification?activityId={activityId}"
    const val PROJECT_DETAIL = "projectDetail/{projectId}"
    const val ADD_PLOT = "addPlot/{projectId}"
    const val EDIT_PROJECT = "editProject/{projectId}"
    const val EDIT_PLOT = "editPlot/{projectId}/{plotId}"
    const val ADD_ACTIVITY = "addActivity/{projectId}"
    const val MANAGE_MONITORS = "manageMonitors/{projectId}/{plotId}"
    const val SUBMISSION_HISTORY = "submissionHistory"
    const val MARKETPLACE = "marketplace"
    const val NOTIFICATIONS = "notifications"
    const val VERIFIER_QUEUE = "verifierQueue"

    fun verification(activityId: String = "") = "verification?activityId=${Uri.encode(activityId)}"
    fun plantingDetail(activityId: String) = "planting/detail/${Uri.encode(activityId)}"
    fun satellite(projectId: String) = "satellite/${Uri.encode(projectId)}"
}

/**
 * A bottom-bar destination. [tab] ties it to [ke.co.baharilink.baharimrv.ui.NavTab] so the bar can be
 * filtered by role without a second table that could drift from [tabsFor].
 */
private data class Destination(
    val tab: NavTab,
    val route: String,
    val labelRes: Int,
    @DrawableRes val iconRes: Int,
)

/** Every reachable tab. A role sees the subset [tabsFor] names, in the order it names them. */
private val allDestinations = listOf(
    Destination(NavTab.Home, Routes.HOME, R.string.nav_home, R.drawable.ic_home),
    Destination(NavTab.Projects, Routes.PROJECTS, R.string.nav_projects, R.drawable.ic_chart),
    Destination(NavTab.Monitor, Routes.MONITOR, R.string.nav_monitor, R.drawable.ic_plus),
    Destination(NavTab.History, Routes.SUBMISSION_HISTORY, R.string.nav_history, R.drawable.ic_book),
    Destination(NavTab.Marketplace, Routes.MARKETPLACE, R.string.nav_marketplace, R.drawable.ic_store),
    Destination(NavTab.Review, Routes.VERIFIER_QUEUE, R.string.nav_review, R.drawable.ic_check),
    Destination(NavTab.Credits, Routes.CREDITS, R.string.nav_credits, R.drawable.ic_co2),
    Destination(NavTab.Wallet, Routes.WALLET, R.string.nav_wallet, R.drawable.ic_wallet),
    Destination(NavTab.Profile, Routes.PROFILE, R.string.nav_profile, R.drawable.ic_user),
)

private fun destinationsFor(role: UserRole): List<Destination> {
    val byTab = allDestinations.associateBy { it.tab }
    return tabsFor(role).mapNotNull { byTab[it] }
}

@Composable
fun AppRoot(
    authCallback: Uri?,
    onAuthCallbackHandled: () -> Unit,
    externalRoute: String? = null,
    onExternalRouteHandled: () -> Unit = {},
    authViewModel: AuthViewModel = hiltViewModel(),
    shellViewModel: ShellViewModel = hiltViewModel(),
    onboardingViewModel: OnboardingViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val session by authViewModel.session.collectAsStateWithLifecycle()
    val online by shellViewModel.online.collectAsStateWithLifecycle()
    val onboardingStatus by onboardingViewModel.status.collectAsStateWithLifecycle()

    // Where the tour sends the user when it ends. Held here rather than in the shell so the shell
    // can keep HOME as its nav start destination, which the bottom bar's pop-to-start depends on.
    // A blank value means "no detour", which keeps this saveable across a rotation.
    var landingRoute by rememberSaveable { mutableStateOf("") }

    // The authorization URL is collected here because this composable outlives both
    // the signed-out and signed-in trees; a link started from Profile has nowhere else to land.
    LaunchedEffect(authViewModel) {
        authViewModel.openAuthorization.collect { uri ->
            CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(context, uri)
        }
    }
    LaunchedEffect(authCallback) {
        if (authCallback != null) {
            authViewModel.handleCallback(authCallback)
            onAuthCallbackHandled()
        }
    }
    // Signing out discards a pending landing screen; the next sign-in starts from the tour or home.
    LaunchedEffect(session?.isAuthenticated) {
        if (session?.isAuthenticated != true) landingRoute = ""
    }

    CompositionLocalProvider(LocalSessionActive provides { authViewModel.hasLocalSession() }) {
        when {
            session == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { LoadingState(stringResource(R.string.shell_loading_restoring_session)) }
            session?.isAuthenticated != true -> AuthScreen(authViewModel)
            // Wait for the stored preference before choosing between tour and shell, so a returning
            // user never sees the walkthrough painted over their dashboard for a frame.
            onboardingStatus is OnboardingStatus.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                LoadingState(stringResource(R.string.onboarding_restoring))
            }
            shouldShowTour(onboardingStatus, session) -> {
                val subject = session?.subject.orEmpty()
                OnboardingScreen(
                    session = session,
                    status = onboardingStatus,
                    viewModel = onboardingViewModel,
                    onFinish = { role ->
                        landingRoute = landingRouteFor(role)
                        onboardingViewModel.finish(subject, role)
                    },
                    // Skipping closes the tour without a detour: the user lands on the dashboard.
                    onSkip = { role ->
                        landingRoute = ""
                        onboardingViewModel.finish(subject, role)
                    },
                )
            }
            else -> AuthenticatedShell(
                online = online,
                role = session?.userRole ?: UserRole.Unknown,
                authViewModel = authViewModel,
                shellViewModel = shellViewModel,
                startRoute = landingRoute,
                onConsumeStartRoute = { landingRoute = "" },
                externalRoute = externalRoute,
                onConsumeExternalRoute = onExternalRouteHandled,
            )
        }
    }
}

/**
 * The screen each tour role actually works in. Manager stays on the dashboard, so it returns a
 * blank route instead of pushing a second copy of the start destination onto the stack.
 */
private fun landingRouteFor(role: TourRole): String = when (role) {
    TourRole.Manager -> ""
    TourRole.Monitor -> Routes.MONITOR
    TourRole.Verifier -> Routes.VERIFIER_QUEUE
    TourRole.Buyer -> Routes.MARKETPLACE
}

@Composable
private fun AuthenticatedShell(
    online: Boolean,
    role: UserRole,
    authViewModel: AuthViewModel,
    shellViewModel: ShellViewModel,
    startRoute: String,
    onConsumeStartRoute: () -> Unit,
    externalRoute: String? = null,
    onConsumeExternalRoute: () -> Unit = {},
) {
    val navController = rememberNavController()
    val backStack by navController.currentBackStackEntryAsState()
    val currentRoute = backStack?.destination?.route
    val selection by shellViewModel.selectedProjectId.collectAsStateWithLifecycle("")
    // A role's first tab is where signing in lands: a verifier has no dashboard to open,
    // and a buyer has no field module. navigateTo already resolves the start dynamically.
    val tabs = destinationsFor(role)
    val roleStart = tabs.first().route

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val compact = maxWidth < 600.dp
        Row(Modifier.fillMaxSize()) {
            if (!compact && currentRoute != Routes.PLANTING_CREATE) {
                AppNavigationRail(navController, currentRoute, tabs)
            }
            Scaffold(
                modifier = Modifier.weight(1f).fillMaxHeight(),
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                containerColor = MaterialTheme.colorScheme.background,
                // Each Conservation screen draws its own compact context header, so the shell
                // reserves the status inset only instead of repeating the screen title.
                topBar = {
                    Column {
                        Spacer(Modifier.windowInsetsPadding(WindowInsets.statusBars))
                        if (!online) OfflineBanner()
                    }
                },
                bottomBar = {
                    if (compact && currentRoute != Routes.PLANTING_CREATE) AppNavigationBar(navController, currentRoute, tabs)
                },
            ) { padding ->
                NavHost(
                    navController = navController,
                    startDestination = roleStart,
                    modifier = Modifier.fillMaxSize().padding(padding).imePadding(),
                ) {
                    bahariScreen(Routes.HOME) {
                        HomeScreen(
                            onFieldVisit = { navController.navigate(Routes.MONITOR) },
                            onVerification = { navController.navigate(Routes.verification()) },
                            onProjects = { navController.navigate(Routes.PROJECTS) },
                            onPlanting = { navController.navigate(Routes.PLANTING) },
                            onSatellite = { navController.navigate(Routes.satellite(selection)) },
                            onNotifications = { navController.navigate(Routes.NOTIFICATIONS) },
                        )
                    }
                    bahariScreen(Routes.NOTIFICATIONS) {
                        NotificationsScreen(
                            onBack = { navController.popBackStack() },
                            // A row that names an activity opens the surface that reads that id, the
                            // same route the verifier queue and the marketplace use for it.
                            onOpenActivity = { navController.navigate(Routes.verification(it)) },
                        )
                    }
                    bahariScreen(Routes.MODULE_ENTRY) {
                        ModuleEntryScreen(
                            onSignIn = { navController.navigate(Routes.HOME) },
                            onJoinMonitor = { navController.navigate(Routes.MONITOR) },
                        )
                    }
                    bahariScreen(Routes.MONITOR) {
                        MonitorScreen(onOpenHistory = { navController.navigate(Routes.SUBMISSION_HISTORY) })
                    }
                    bahariScreen(Routes.SUBMISSION_HISTORY) {
                        SubmissionHistoryScreen(onBack = { navController.popBackStack() })
                    }
                    bahariScreen(Routes.PLANTING) {
                        PlantingListScreen(
                            onBack = { navController.popBackStack() },
                            projectId = selection,
                            onActivityClick = { activityId ->
                                navController.navigate(Routes.plantingDetail(activityId))
                            },
                            onCreate = {
                                navController.navigate(Routes.PLANTING_CREATE)
                            },
                        )
                    }
                    bahariScreen(Routes.PLANTING_CREATE) {
                        PlantingActivityScreen(
                            onBack = { navController.popBackStack() },
                            onOpenActivity = { navController.navigate(Routes.plantingDetail(it)) },
                            projectId = selection,
                        )
                    }
                    bahariScreen(
                        route = Routes.PLANTING_DETAIL,
                        arguments = listOf(navArgument("activityId") { type = NavType.StringType }),
                    ) { backStackEntry ->
                        PlantingDetailScreen(
                            activityId = backStackEntry.arguments?.getString("activityId").orEmpty(),
                            onBack = { navController.popBackStack() },
                        )
                    }
                    bahariScreen(
                        route = Routes.SATELLITE,
                        arguments = listOf(navArgument("projectId") { type = NavType.StringType }),
                    ) { backStackEntry ->
                        SatelliteMonitoringScreen(
                            onBack = { navController.popBackStack() },
                            projectId = backStackEntry.arguments?.getString("projectId").orEmpty(),
                        )
                    }
                    bahariScreen(Routes.PROJECTS) { backStackEntry -> ProjectsScreen(onProjectClick = { id -> navController.navigate(Routes.PROJECT_DETAIL.replace("{projectId}", id)) }) }
                    bahariScreen(
                        route = Routes.PROJECT_DETAIL,
                        arguments = listOf(navArgument("projectId") { type = NavType.StringType }),
                    ) { backStackEntry ->
                        ProjectDetailScreen(
                            projectId = backStackEntry.arguments?.getString("projectId").orEmpty(),
                            onBack = { navController.popBackStack() },
                            onAddPlot = { navController.navigate(Routes.ADD_PLOT.replace("{projectId}", backStackEntry.arguments?.getString("projectId").orEmpty())) },
                            onAddActivity = { navController.navigate(Routes.ADD_ACTIVITY.replace("{projectId}", backStackEntry.arguments?.getString("projectId").orEmpty())) },
                            onManageMonitors = { plotId -> navController.navigate(Routes.MANAGE_MONITORS.replace("{projectId}", backStackEntry.arguments?.getString("projectId").orEmpty()).replace("{plotId}", plotId)) },
                            onEditProject = { navController.navigate(Routes.EDIT_PROJECT.replace("{projectId}", backStackEntry.arguments?.getString("projectId").orEmpty())) },
                            onEditPlot = { plotId -> navController.navigate(Routes.EDIT_PLOT.replace("{projectId}", backStackEntry.arguments?.getString("projectId").orEmpty()).replace("{plotId}", plotId)) },
                        )
                    }
                    bahariScreen(
                        route = Routes.EDIT_PROJECT,
                        arguments = listOf(navArgument("projectId") { type = NavType.StringType }),
                    ) { backStackEntry ->
                        EditProjectScreen(
                            projectId = backStackEntry.arguments?.getString("projectId").orEmpty(),
                            onBack = { navController.popBackStack() },
                            onSaved = { navController.popBackStack() },
                        )
                    }
                    bahariScreen(
                        route = Routes.EDIT_PLOT,
                        arguments = listOf(
                            navArgument("projectId") { type = NavType.StringType },
                            navArgument("plotId") { type = NavType.StringType },
                        ),
                    ) { backStackEntry ->
                        EditPlotScreen(
                            projectId = backStackEntry.arguments?.getString("projectId").orEmpty(),
                            plotId = backStackEntry.arguments?.getString("plotId").orEmpty(),
                            onBack = { navController.popBackStack() },
                            onSaved = { navController.popBackStack() },
                        )
                    }
                    bahariScreen(
                        route = Routes.MANAGE_MONITORS,
                        arguments = listOf(
                            navArgument("projectId") { type = NavType.StringType },
                            navArgument("plotId") { type = NavType.StringType },
                        ),
                    ) { backStackEntry ->
                        MonitorManagementScreen(
                            projectId = backStackEntry.arguments?.getString("projectId").orEmpty(),
                            plotId = backStackEntry.arguments?.getString("plotId").orEmpty(),
                            onBack = { navController.popBackStack() },
                        )
                    }
                    bahariScreen(
                        route = Routes.ADD_PLOT,
                        arguments = listOf(navArgument("projectId") { type = NavType.StringType }),
                    ) { backStackEntry ->
                        AddPlotScreen(
                            projectId = backStackEntry.arguments?.getString("projectId").orEmpty(),
                            onBack = { navController.popBackStack() },
                            onSaved = { navController.popBackStack() },
                        )
                    }
                    bahariScreen(
                        route = Routes.ADD_ACTIVITY,
                        arguments = listOf(navArgument("projectId") { type = NavType.StringType }),
                    ) { backStackEntry ->
                        AddActivityScreen(
                            projectId = backStackEntry.arguments?.getString("projectId").orEmpty(),
                            onBack = { navController.popBackStack() },
                        )
                    }
                    bahariScreen(Routes.CREDITS) {
                        CreditsScreen(onOpenMarketplace = { navController.navigate(Routes.MARKETPLACE) })
                    }
                    bahariScreen(Routes.MARKETPLACE) {
                        MarketplaceScreen(
                            onBack = onBackIfNotStart(Routes.MARKETPLACE, roleStart, navController),
                            onOpenActivity = { navController.navigate(Routes.verification(it)) },
                        )
                    }
                    bahariScreen(Routes.VERIFIER_QUEUE) {
                        VerifierQueueScreen(
                            onOpenActivity = { navController.navigate(Routes.verification(it)) },
                            onBack = onBackIfNotStart(Routes.VERIFIER_QUEUE, roleStart, navController),
                        )
                    }
                    bahariScreen(Routes.WALLET) { WalletScreen() }
                    bahariScreen(Routes.PROFILE) { ProfileScreen(authViewModel) }
                    bahariScreen(
                        route = Routes.VERIFICATION,
                        arguments = listOf(navArgument("activityId") {
                            type = NavType.StringType
                            defaultValue = ""
                        }),
                    ) {
                        VerificationScreen(
                            onBack = { navController.popBackStack() },
                            // The queue is a verifier's start tab, so go through the same pop-to-start
                            // rule the bar uses rather than stacking a second copy beneath the activity.
                            onOpenQueue = { navigateTo(navController, Routes.VERIFIER_QUEUE) },
                        )
                    }
                }
            }
        }
    }

    // Declared after the BoxWithConstraints so the NavHost has attached its graph before the tour's
    // landing screen is pushed. Consumed immediately so a rotation or recomposition cannot replay it.
    LaunchedEffect(startRoute) {
        if (startRoute.isNotBlank()) {
            runCatching { navController.navigate(startRoute) }
            onConsumeStartRoute()
        }
    }

    LaunchedEffect(externalRoute) {
        if (!externalRoute.isNullOrBlank()) {
            runCatching { navController.navigate(externalRoute) }
            onConsumeExternalRoute()
        }
    }
}

@Composable
private fun AppNavigationBar(navController: NavController, currentRoute: String?, destinations: List<Destination>) {
    Column {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 1.dp)
        NavigationBar(
            containerColor = MaterialTheme.colorScheme.surface,
            tonalElevation = 0.dp,
            modifier = Modifier.height(64.dp)
        ) {
            destinations.forEach { destination ->
                val isSelected = currentRoute == destination.route
                val iconColor = if (isSelected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }

                NavigationBarItem(
                    selected = isSelected,
                    onClick = { navigateTo(navController, destination.route) },
                    icon = {
                        Icon(
                            painter = painterResource(id = destination.iconRes),
                            contentDescription = stringResource(destination.labelRes),
                            tint = iconColor
                        )
                    },
                    label = {
                        Text(
                            text = stringResource(destination.labelRes),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                            color = iconColor
                        )
                    },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = MaterialTheme.colorScheme.primary,
                        selectedTextColor = MaterialTheme.colorScheme.primary,
                        indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    ),
                )
            }
        }
    }
}

@Composable
private fun AppNavigationRail(navController: NavController, currentRoute: String?, destinations: List<Destination>) {
    // The wireframe bar is flat white with a green selection; M3's default lavender container
    // and blue pill read as another product's brand, so both surfaces override them here.
    NavigationRail(
        modifier = Modifier.fillMaxHeight(),
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        destinations.forEach { destination ->
            val isSelected = currentRoute == destination.route
            NavigationRailItem(
                selected = isSelected,
                onClick = { navigateTo(navController, destination.route) },
                icon = {
                    Icon(
                        painter = painterResource(id = destination.iconRes),
                        contentDescription = stringResource(destination.labelRes)
                    )
                },
                label = { Text(stringResource(destination.labelRes)) },
                colors = NavigationRailItemDefaults.colors(
                    selectedIconColor = MaterialTheme.colorScheme.primary,
                    selectedTextColor = MaterialTheme.colorScheme.primary,
                    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                ),
            )
        }
    }
}

/**
 * A tab that is also the role's start destination has nothing to go back to, so it gets no
 * back arrow at all; every other tab pops as usual.
 */
private fun onBackIfNotStart(
    route: String,
    startRoute: String,
    navController: NavController,
): (() -> Unit)? {
    if (route == startRoute) return null
    return { navController.popBackStack() }
}

private fun navigateTo(navController: NavController, route: String) {
    val startDestination = navController.graph.findStartDestination().route
    // Returning to the start destination via navigate+popUpTo(start) collapses under
    // launchSingleTop and leaves the deep screen drawn, so pop the stack back to it instead.
    if (route == startDestination && navController.popBackStack(route = startDestination, inclusive = false)) {
        return
    }
    navController.navigate(route) {
        popUpTo(navController.graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

// One motion language for every destination: quick fade + short horizontal drift in,
// faster fade out. Forward and back mirror each other so hierarchy stays legible.
private fun NavGraphBuilder.bahariScreen(
    route: String,
    arguments: List<NamedNavArgument> = emptyList(),
    content: @Composable androidx.compose.animation.AnimatedContentScope.(androidx.navigation.NavBackStackEntry) -> Unit,
) = composable(
    route = route,
    arguments = arguments,
    enterTransition = { fadeIn(tween(220)) + slideInHorizontally(tween(220)) { it / 8 } },
    exitTransition = { fadeOut(tween(150)) },
    popEnterTransition = { fadeIn(tween(220)) + slideInHorizontally(tween(220)) { -it / 8 } },
    popExitTransition = { fadeOut(tween(150)) },
    content = content,
)
