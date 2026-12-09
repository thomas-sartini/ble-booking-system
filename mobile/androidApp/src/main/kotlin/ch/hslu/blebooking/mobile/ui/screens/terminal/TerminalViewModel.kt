package ch.hslu.blebooking.mobile.ui.screens.terminal

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ch.hslu.blebooking.mobile.api.main.MobileCoreApi
import ch.hslu.blebooking.mobile.communication.ble.model.Terminal
import ch.hslu.blebooking.mobile.ble.common.*
import ch.hslu.blebooking.mobile.ble.scanning.*
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

/** Owns the selected terminal and its signal checks, independently of the discovery screen. */
@HiltViewModel
class TerminalViewModel @Inject constructor(
    discoveryFactory: TerminalDiscoveryFactory,
    savedStateHandle: SavedStateHandle,
    core: MobileCoreApi,
) : ViewModel() {
    private val discovery = discoveryFactory.create(viewModelScope)
    val state = discovery.state
    private val checkInController = CheckInController(core, viewModelScope)
    val checkInState = checkInController.state
    private val bookingId = savedStateHandle.get<String>("bookingId")

    init {
        checkInController.loadBooking(bookingId)
        val address = savedStateHandle.get<String>("address")
        val rssi = savedStateHandle.get<Int>("rssi")
        if (!address.isNullOrBlank() && rssi != null) {
            discovery.selectTerminal(DiscoveredTerminal(savedStateHandle["name"], address, rssi))
        }
    }

    fun refreshSignal() {
        if (!checkInState.value.running) discovery.refreshSignal()
    }
    fun reloadBooking() = checkInController.loadBooking(bookingId)
    fun connect() {
        val terminal = state.value.selectedTerminal ?: return
        discovery.stopDiscovery()
        checkInController.checkIn(Terminal(terminal.address, terminal.name))
    }
    fun stopRefresh() = discovery.stopDiscovery()
    override fun onCleared() = discovery.close()
}
