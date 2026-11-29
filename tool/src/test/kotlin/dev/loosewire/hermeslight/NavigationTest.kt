package dev.loosewire.hermeslight

import kotlin.test.Test
import kotlin.test.assertEquals

class NavigationTest {
    @Test
    fun `thread leading control is Menu on every arrival path while Back returns to Sessions`() {
        for (arrival in listOf(Route.Home, Route.Sessions, Route.Bots, Route.Menu)) {
            val stack = mutableListOf(Route.Home)
            stack.open(arrival)
            stack.open(Route.Thread)
            assertEquals("Menu", stack.last().leadingLabel)
            assertEquals(Route.Menu, stack.last().leadingDestination)
            val backStack = stack.toMutableList()
            backStack.removeAt(backStack.lastIndex)
            assertEquals(Route.Sessions, backStack.last())
            stack.open(requireNotNull(stack.last().leadingDestination))
            assertEquals(listOf(Route.Home, Route.Menu), stack)
        }
    }

    @Test
    fun `Sessions opens a thread with exactly one parent per back press`() {
        val stack = mutableListOf(Route.Home)
        stack.open(Route.Menu)
        stack.open(Route.Sessions)
        stack.open(Route.Thread)
        assertEquals(listOf(Route.Home, Route.Menu, Route.Sessions, Route.Thread), stack)
        stack.removeAt(stack.lastIndex)
        assertEquals(Route.Sessions, stack.last())
        stack.removeAt(stack.lastIndex)
        assertEquals(Route.Menu, stack.last())
        stack.removeAt(stack.lastIndex)
        assertEquals(listOf(Route.Home), stack)
    }

    @Test
    fun `direct Home thread activation includes Menu and Sessions in the SDK stack`() {
        val stack = mutableListOf(Route.Home)
        stack.open(Route.Thread)
        assertEquals(listOf(Route.Home, Route.Menu, Route.Sessions, Route.Thread), stack)
    }

    @Test
    fun `Home back stays on the existing Home`() {
        val stack = mutableListOf(Route.Home)
        stack.open(Route.Home)
        assertEquals(listOf(Route.Home), stack)
    }

    @Test
    fun `bot long press opens Sessions with the same back chain`() {
        val stack = mutableListOf(Route.Home)
        stack.open(Route.Bots)
        assertEquals(listOf(Route.Home, Route.Menu, Route.Bots), stack)
        stack.open(Route.Sessions)
        assertEquals(listOf(Route.Home, Route.Menu, Route.Sessions), stack)
        stack.open(Route.Thread)
        assertEquals(listOf(Route.Home, Route.Menu, Route.Sessions, Route.Thread), stack)
    }

    @Test
    fun `bot main session opens a thread directly with Sessions as hardware Back parent`() {
        val stack = mutableListOf(Route.Home)
        stack.open(Route.Bots)
        stack.open(Route.Thread)
        assertEquals(listOf(Route.Home, Route.Menu, Route.Sessions, Route.Thread), stack)
        stack.removeAt(stack.lastIndex)
        assertEquals(Route.Sessions, stack.last())
    }

    @Test
    fun `recent thread from the Menu uses the full thread-session-menu-home chain`() {
        val stack = mutableListOf(Route.Home)
        stack.open(Route.Menu)
        stack.open(Route.Thread)
        assertEquals(listOf(Route.Home, Route.Menu, Route.Sessions, Route.Thread), stack)
        stack.removeAt(stack.lastIndex)
        assertEquals(Route.Sessions, stack.last())
        stack.removeAt(stack.lastIndex)
        assertEquals(Route.Menu, stack.last())
        stack.removeAt(stack.lastIndex)
        assertEquals(listOf(Route.Home), stack)
    }

    @Test
    fun `long back Setup returns to Home or its calling thread`() {
        val stack = mutableListOf(Route.Home)
        stack.open(Route.Setup)
        assertEquals(listOf(Route.Home, Route.Setup), stack)
        stack.removeAt(stack.lastIndex)
        assertEquals(Route.Home, stack.last())
        stack.open(Route.Thread)
        stack.open(Route.Setup)
        stack.removeAt(stack.lastIndex)
        assertEquals(Route.Thread, stack.last())
    }

    @Test
    fun `Settings is a Menu child and the connection editor returns to Settings`() {
        val stack = mutableListOf(Route.Home)
        stack.open(Route.Settings)
        assertEquals(listOf(Route.Home, Route.Menu, Route.Settings), stack)
        stack.open(Route.Setup)
        assertEquals(listOf(Route.Home, Route.Menu, Route.Settings, Route.Setup), stack)
        stack.removeAt(stack.lastIndex)
        assertEquals(Route.Settings, stack.last())
        stack.removeAt(stack.lastIndex)
        assertEquals(Route.Menu, stack.last())
    }

    private fun MutableList<Route>.open(destination: Route) {
        destination.openFrom(
            from = last(),
            back = { removeAt(lastIndex) },
            forward = { add(it) },
        )
    }
}
