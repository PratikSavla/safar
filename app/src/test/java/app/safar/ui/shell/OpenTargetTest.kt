package app.safar.ui.shell

import app.safar.ui.nav.Route
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class OpenTargetTest {
    @Test
    fun keysMapToTheirPages() {
        assertEquals(OpenTarget.FUEL, OpenTarget.fromKey("fuel"))
        assertEquals(Route.Documents, OpenTarget.fromKey("papers")?.route)
        assertEquals(Route.Service, OpenTarget.fromKey("service")?.route)
        assertEquals(Route.Navigate, OpenTarget.fromKey("navigate")?.route)
        assertEquals(Route.Home, OpenTarget.fromKey("today")?.route)
    }

    @Test
    fun unknownOrMissingKeysOpenNothing() {
        assertNull(OpenTarget.fromKey("log"))
        assertNull(OpenTarget.fromKey(null))
    }

    @Test
    fun anOutsideOpenWaitsForOnboardingAndPairing() {
        assertNull(openNow(Route.Fuel, onboarded = false, top = Route.Onboarding))
        assertNull(openNow(Route.Fuel, onboarded = true, top = Route.Pair))
        assertNull(openNow(Route.Fuel, onboarded = true, top = null))
        assertEquals(Route.Fuel, openNow(Route.Fuel, onboarded = true, top = Route.Home))
        assertNull(openNow(null, onboarded = true, top = Route.Home))
    }
}
