package org.qaqrevival.amr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.qaqrevival.amr.ui.Navigator
import org.qaqrevival.amr.ui.Route
import top.yukonga.miuix.kmp.nav.core.NavKey
import top.yukonga.miuix.kmp.nav.core.navBackStackOf

/** The pages on screen with one pane and with two, from the same stack. */
class NavigatorTest {
    private val list = Route.Operator("char_002_amiya")
    private val art = Route.Part("chararts/char_002_amiya.ab", "art:char_002_amiya_2")
    private val model = Route.Part("chararts/char_002_amiya.ab", "battle:char_002_amiya")
    private val mod = Route.Mod("mod")

    private fun navigator(panes: Boolean, vararg above: NavKey) = Navigator(navBackStackOf(Route.Main, *above), panes)

    @Test fun `a part opens over its list with one pane and beside it with two`() {
        val phone = navigator(false, list)
        phone.openPart(list, art)
        assertEquals(listOf(Route.Main, list, art), phone.shown.toList())
        assertNull(phone.partBeside(list))

        val tablet = navigator(true, list)
        tablet.openPart(list, art)
        assertEquals(listOf(Route.Main, list), tablet.shown.toList())
        assertEquals(art, tablet.partBeside(list))
        tablet.openPart(list, model)
        assertEquals(model, tablet.partBeside(list))
        assertEquals(listOf(Route.Main, list, model), tablet.backStack.toList())
    }

    @Test fun `turning the device keeps the open part`() {
        val navigator = navigator(false, list, art)
        navigator.arrange(panes = true)
        assertEquals(listOf(Route.Main, list), navigator.shown.toList())
        assertEquals(art, navigator.partBeside(list))
        navigator.arrange(panes = false)
        assertEquals(listOf(Route.Main, list, art), navigator.shown.toList())
    }

    @Test fun `back leaves a list together with the part beside it`() {
        val tablet = navigator(true, list, art)
        tablet.pop()
        assertEquals(listOf<NavKey>(Route.Main), tablet.backStack.toList())
        tablet.pop()
        assertEquals(listOf<NavKey>(Route.Main), tablet.shown.toList())

        val phone = navigator(false, list, art)
        phone.pop()
        assertEquals(listOf(Route.Main, list), phone.shown.toList())
    }

    @Test fun `a page opened from the second pane returns to both`() {
        val tablet = navigator(true, list, art)
        tablet.push(mod)
        assertEquals(listOf(Route.Main, list, mod), tablet.shown.toList())
        tablet.pop()
        assertEquals(listOf(Route.Main, list), tablet.shown.toList())
        assertEquals(art, tablet.partBeside(list))
    }

    @Test fun `a part is in the stack once, whichever lists have it`() {
        val story = Route.Story("main_1")
        val tablet = navigator(true, list, art, mod, story)
        tablet.openPart(story, art)
        assertEquals(listOf(Route.Main, list, mod, story, art), tablet.backStack.toList())
        // Turned upright, no page may be there twice.
        tablet.arrange(panes = false)
        assertEquals(tablet.shown.toList(), tablet.shown.distinct())
    }

    @Test fun `a part opened from a version is a page of its own`() {
        val tablet = navigator(true, mod)
        tablet.push(art)
        assertEquals(listOf(Route.Main, mod, art), tablet.shown.toList())
        // Already chosen beside a list, it is returned to there.
        val before = navigator(true, list, art, mod)
        before.push(art)
        assertEquals(listOf(Route.Main, list), before.shown.toList())
        assertEquals(art, before.partBeside(list))
    }
}
