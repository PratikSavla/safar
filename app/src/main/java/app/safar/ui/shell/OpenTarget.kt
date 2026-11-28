package app.safar.ui.shell

import app.safar.ui.nav.Route

/**
 * A page Safar can be opened on from outside the app: a notification or the home-screen widget. [key] travels
 * in the launch intent, so it must stay stable across versions.
 */
enum class OpenTarget(val key: String, val route: Route) {
    TODAY("today", Route.Home),
    FUEL("fuel", Route.Fuel),
    SERVICE("service", Route.Service),
    PAPERS("papers", Route.Documents),
    NAVIGATE("navigate", Route.Navigate),
    ;

    companion object {
        /** The target for an intent extra; null for none or one this version does not know. */
        fun fromKey(key: String?): OpenTarget? = entries.firstOrNull { it.key == key }
    }
}

/** Pages an outside open must not be pushed over: the rider is still setting Safar up. */
internal val SETUP_ROUTES: Set<Route> = setOf(Route.Onboarding, Route.Pair)

/** The route to open now: [pending] once the rider is onboarded and past setup, else null (keep waiting). */
internal fun openNow(pending: Route?, onboarded: Boolean, top: Route?): Route? =
    pending?.takeIf { onboarded && top != null && top !in SETUP_ROUTES }
