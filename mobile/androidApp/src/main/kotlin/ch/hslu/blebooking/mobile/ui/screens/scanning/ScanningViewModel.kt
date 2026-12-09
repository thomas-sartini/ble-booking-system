package ch.hslu.blebooking.mobile.ui.screens.scanning

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ch.hslu.blebooking.mobile.ble.common.*
import ch.hslu.blebooking.mobile.ble.scanning.*
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
class ScanningViewModel @Inject constructor(discoveryFactory: TerminalDiscoveryFactory) : ViewModel() {
    private val discovery = discoveryFactory.create(viewModelScope)
    val state = discovery.state

    fun startScanning() = discovery.startDiscovery()
    fun stopScanning() = discovery.stopDiscovery()
    fun availabilityChanged() = discovery.availabilityChanged()
    override fun onCleared() = discovery.close()
}
