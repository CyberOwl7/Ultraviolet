package app.ultraviolet.ui.channel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ChannelScreenStoresTest {
    private class Probe : ViewModel() {
        var cleared = false
        override fun onCleared() { cleared = true }
    }

    private fun ViewModelStore.probe(): Probe = ViewModelProvider(
        object : ViewModelStoreOwner { override val viewModelStore = this@probe },
        object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = Probe() as T
        },
    )[Probe::class.java]

    @Test fun `the playing channel's screen outlives its entry and is picked up by its next screen`() {
        val stores = ChannelScreenStores()
        val first = stores.storeFor("a", "Shroud")
        val vm = first.probe()
        stores.prune(setOf("home"), playing = "shroud") // minimized: the stream plays on in the mini player
        assertFalse(vm.cleared)
        assertTrue(stores.keeps("shroud"))
        val again = stores.storeFor("b", "shroud") // the mini player expanded (or PiP): a new entry
        assertSame(first, again)
        assertSame(vm, again.probe())
        assertFalse(stores.keeps("shroud"))
    }

    @Test fun `a screen whose stream doesn't play on is cleared, and so is the kept one once another plays`() {
        val stores = ChannelScreenStores()
        val other = stores.storeFor("a", "other").probe()
        stores.prune(setOf("home"), playing = null)
        assertTrue(other.cleared)

        val kept = stores.storeFor("b", "shroud").probe()
        stores.prune(setOf("home"), playing = "shroud")
        stores.playing("shroud")
        assertFalse(kept.cleared)
        stores.playing("xqc") // another channel replaced the mini player's stream
        assertTrue(kept.cleared)
        assertNotSame(kept, stores.storeFor("c", "shroud").probe())
    }

    @Test fun `opened again before the last screen is gone, the playing channel goes on with the same store`() {
        val stores = ChannelScreenStores()
        val vm = stores.storeFor("a", "shroud").probe()
        // The mini player tapped while the shrinking screen is still there.
        assertSame(vm, stores.storeFor("b", "Shroud", playing = "shroud").probe())
        stores.prune(setOf("home", "b"), playing = "shroud") // the old screen is gone: the new one keeps it
        assertFalse(vm.cleared)
        assertFalse(stores.keeps("shroud"))
        stores.prune(setOf("home"), playing = "shroud")
        assertTrue(stores.keeps("shroud"))
        assertFalse(vm.cleared)
        assertSame(vm, stores.storeFor("c", "shroud", playing = "shroud").probe())
        stores.prune(setOf("home"), playing = null)
        assertTrue(vm.cleared)
    }

    @Test fun `a covered screen whose stream doesn't play is not shared`() {
        val stores = ChannelScreenStores()
        val old = stores.storeFor("a", "shroud").probe()
        assertNotSame(old, stores.storeFor("b", "shroud", playing = null).probe())
        assertNotSame(old, stores.storeFor("c", "shroud", playing = "xqc").probe())
    }

    @Test fun `screens still in the back stack stay, and nothing goes before the back stack is set up`() {
        val stores = ChannelScreenStores()
        val vm = stores.storeFor("a", "shroud").probe()
        stores.prune(emptySet(), playing = null)
        stores.prune(setOf("home", "a", "settings"), playing = null)
        assertFalse(vm.cleared)
        stores.clear()
        assertTrue(vm.cleared)
    }
}
