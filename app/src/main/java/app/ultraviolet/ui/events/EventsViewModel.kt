package app.ultraviolet.ui.events

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import app.ultraviolet.background.screenScope
import app.ultraviolet.ui.ChannelRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

/** The [EventsRoom] of the channel being watched. */
@HiltViewModel
class EventsViewModel @Inject constructor(savedState: SavedStateHandle, rooms: EventsRooms) : ViewModel(screenScope()) {
    val room = rooms.room(savedState.toRoute<ChannelRoute>().login, viewModelScope)
}
