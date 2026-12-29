package com.chanuk.auroratrigger.core

/** Connection status shared by the phone camera, the Canon 6D (USB) and the Sony A7M4 (BLE). */
enum class LinkStatus { DISCONNECTED, CONNECTING, CONNECTED, ERROR }

/** UI-facing state of one of the three cameras. */
data class DeviceState(
    val status: LinkStatus = LinkStatus.DISCONNECTED,
    val detail: String = "",
) {
    val isConnected: Boolean get() = status == LinkStatus.CONNECTED
    val isBusy: Boolean get() = status == LinkStatus.CONNECTING
}
