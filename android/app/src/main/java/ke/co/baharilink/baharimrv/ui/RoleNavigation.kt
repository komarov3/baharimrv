package ke.co.baharilink.baharimrv.ui

import ke.co.baharilink.baharimrv.data.local.UserRole

/** A destination the bottom bar can show. Mapped to a route only in AppRoot, which owns the graph. */
enum class NavTab { Home, Projects, Monitor, History, Marketplace, Review, Credits, Wallet, Profile }

/**
 * The tabs one role is offered, in bar order. Derived from the capabilities each role is given in
 * SPEC section 4, so a tab never leads to a screen whose primary action the server would refuse.
 * The first entry is also the signed-in start destination.
 */
fun tabsFor(role: UserRole): List<NavTab> = when (role) {
    UserRole.Manager -> listOf(NavTab.Home, NavTab.Projects, NavTab.Credits, NavTab.Wallet, NavTab.Profile)
    UserRole.Admin -> listOf(NavTab.Home, NavTab.Projects, NavTab.Credits, NavTab.Wallet, NavTab.Profile)
    UserRole.Monitor -> listOf(NavTab.Home, NavTab.Monitor, NavTab.History, NavTab.Profile)
    UserRole.Verifier -> listOf(NavTab.Review, NavTab.Profile)
    UserRole.Buyer -> listOf(NavTab.Marketplace, NavTab.Profile)
    UserRole.Finance -> listOf(NavTab.Wallet, NavTab.Profile)
    // A role the app does not know cannot be given a workspace; Home keeps a route out of a dead end.
    UserRole.Unknown -> listOf(NavTab.Home, NavTab.Profile)
}
