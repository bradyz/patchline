package dev.patchline.recorder.device

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import dev.patchline.recorder.data.AndroidAudioInputSummary
import dev.patchline.recorder.data.DeviceInventory
import dev.patchline.recorder.data.ExternalAudioDevice
import dev.patchline.recorder.data.UsbInterfaceSummary
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class UsbAudioDeviceManager(private val context: Context) {
    private val usbManager = context.getSystemService(UsbManager::class.java)
    private val audioManager = context.getSystemService(AudioManager::class.java)
    private val profileRepository = DeviceProfileRepository(context)
    private val _inventory = MutableStateFlow(DeviceInventory())
    val inventory: StateFlow<DeviceInventory> = _inventory.asStateFlow()

    private var receiverRegistered = false
    private var audioCallbackRegistered = false
    private val refreshHandler = Handler(Looper.getMainLooper())
    private val delayedRefresh = Runnable { refresh() }
    private val audioDeviceCallback =
        object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) = scheduleRefresh()

            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) = scheduleRefresh()
        }
    private val receiver =
        object : BroadcastReceiver() {
            override fun onReceive(
                context: Context,
                intent: Intent,
            ) {
                when (intent.action) {
                    UsbManager.ACTION_USB_DEVICE_ATTACHED,
                    UsbManager.ACTION_USB_DEVICE_DETACHED,
                    USB_PERMISSION_ACTION,
                    -> {
                        refresh()
                        scheduleRefresh()
                    }
                }
            }
        }

    fun start() {
        if (!receiverRegistered) {
            val filter =
                IntentFilter().apply {
                    addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
                    addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
                    addAction(USB_PERMISSION_ACTION)
                }
            ContextCompat.registerReceiver(
                context,
                receiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            receiverRegistered = true
        }
        if (!audioCallbackRegistered) {
            audioManager?.registerAudioDeviceCallback(audioDeviceCallback, refreshHandler)
            audioCallbackRegistered = audioManager != null
        }
        refresh()
    }

    fun stop() {
        refreshHandler.removeCallbacks(delayedRefresh)
        if (audioCallbackRegistered) {
            audioManager?.unregisterAudioDeviceCallback(audioDeviceCallback)
            audioCallbackRegistered = false
        }
        if (receiverRegistered) {
            context.unregisterReceiver(receiver)
            receiverRegistered = false
        }
    }

    fun refresh() {
        val usbDevices =
            usbManager?.deviceList?.values.orEmpty()
                .filter(::isAudioUsbDevice)
                .map(::toUsbSummary)
        val audioInputs =
            audioManager?.getDevices(AudioManager.GET_DEVICES_INPUTS)
                ?.filter { it.isUsbAudioType() }
                ?.map(::toAudioSummary)
                .orEmpty()

        val merged =
            usbDevices.map { usb ->
                val audio =
                    audioInputs
                        .map { input -> input to input.matchScore(usb.manufacturer, usb.productName) }
                        .filter { (_, score) -> score > 0 }
                        .maxByOrNull { (_, score) -> score }
                        ?.first
                        ?: audioInputs.singleOrNull()
                ExternalAudioDevice(
                    stableId = usb.stableId,
                    manufacturer = usb.manufacturer,
                    productName = usb.productName,
                    vendorId = usb.vendorId,
                    productId = usb.productId,
                    usbClass = usb.usbClass,
                    usbInterfaces = usb.interfaces,
                    usbPermissionGranted = usb.permissionGranted,
                    androidAudioDeviceId = audio?.id,
                    androidAudioDeviceType = audio?.type,
                    supportedSampleRates = audio?.sampleRates.orEmpty(),
                    supportedChannelCounts = audio?.channelCounts.orEmpty(),
                    supportedEncodings = audio?.encodings.orEmpty(),
                    profile = profileRepository.find(usb.vendorId, usb.productId),
                )
            }.toMutableList()

        audioInputs.filter { audio ->
            merged.none { it.androidAudioDeviceId == audio.id }
        }.forEach { audio ->
            merged +=
                ExternalAudioDevice(
                    stableId = "android-audio:${audio.id}",
                    manufacturer = "",
                    productName = audio.productName,
                    usbPermissionGranted = true,
                    androidAudioDeviceId = audio.id,
                    androidAudioDeviceType = audio.type,
                    supportedSampleRates = audio.sampleRates,
                    supportedChannelCounts = audio.channelCounts,
                    supportedEncodings = audio.encodings,
                )
        }

        _inventory.value =
            DeviceInventory(
                devices = merged,
                audioInputs = audioInputs,
                refreshedAt = System.currentTimeMillis(),
            )
    }

    fun requestPermission(device: ExternalAudioDevice): Boolean {
        val usbDevice =
            usbManager?.deviceList?.values?.firstOrNull {
                it.vendorId == device.vendorId && it.productId == device.productId
            } ?: return false
        if (usbManager.hasPermission(usbDevice)) return true

        val intent =
            PendingIntent.getBroadcast(
                context,
                PERMISSION_REQUEST_CODE,
                Intent(USB_PERMISSION_ACTION).setPackage(context.packageName),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        usbManager.requestPermission(usbDevice, intent)
        return false
    }

    fun diagnosticsText(): String =
        buildString {
            appendLine("Patchline diagnostics")
            appendLine("Android audio backend: AudioRecord with preferred USB input routing")
            appendLine("Refreshed: ${inventory.value.refreshedAt}")
            appendLine()
            appendLine("USB audio devices (${inventory.value.devices.size})")
            inventory.value.devices.forEach { device ->
                appendLine("- ${device.displayName}")
                appendLine("  manufacturer: ${device.manufacturer.ifBlank { "(not reported)" }}")
                appendLine(
                    "  VID/PID: ${device.vendorId?.let { "%04x".format(it) } ?: "?"}/${device.productId?.let { "%04x".format(it) } ?: "?"}",
                )
                appendLine("  permission: ${device.usbPermissionGranted}")
                appendLine("  Android audio id: ${device.androidAudioDeviceId ?: "not matched"}")
                appendLine(
                    "  detected rates: ${device.supportedSampleRates.ifEmpty {
                        listOf(
                            "not reported",
                        )
                    }.joinToString()}",
                )
                appendLine(
                    "  detected channels: ${device.supportedChannelCounts.ifEmpty {
                        listOf(
                            "not reported",
                        )
                    }.joinToString()}",
                )
                appendLine(
                    "  interfaces: ${device.usbInterfaces.joinToString { "${it.id}/${it.interfaceClass}/${it.subclass}/${it.protocol}" }}",
                )
            }
            appendLine()
            appendLine("Android input devices (${inventory.value.audioInputs.size})")
            inventory.value.audioInputs.forEach { input ->
                appendLine("- id=${input.id} type=${input.type} product=${input.productName} address=${input.address}")
                appendLine("  rates=${input.sampleRates.joinToString()} channels=${input.channelCounts.joinToString()}")
            }
        }

    private fun isAudioUsbDevice(device: UsbDevice): Boolean =
        device.deviceClass == UsbConstants.USB_CLASS_AUDIO ||
            (0 until device.interfaceCount).any {
                device.getInterface(it).interfaceClass == UsbConstants.USB_CLASS_AUDIO
            }

    private data class UsbSummary(
        val stableId: String,
        val manufacturer: String,
        val productName: String,
        val vendorId: Int,
        val productId: Int,
        val usbClass: Int,
        val interfaces: List<UsbInterfaceSummary>,
        val permissionGranted: Boolean,
    )

    private fun toUsbSummary(device: UsbDevice): UsbSummary =
        UsbSummary(
            stableId = "usb:${device.deviceName}:${device.vendorId}:${device.productId}",
            manufacturer = device.manufacturerName.orEmpty(),
            productName = device.productName.orEmpty(),
            vendorId = device.vendorId,
            productId = device.productId,
            usbClass = device.deviceClass,
            interfaces =
                (0 until device.interfaceCount).map { index ->
                    val usbInterface = device.getInterface(index)
                    UsbInterfaceSummary(
                        id = usbInterface.id,
                        interfaceClass = usbInterface.interfaceClass,
                        subclass = usbInterface.interfaceSubclass,
                        protocol = usbInterface.interfaceProtocol,
                    )
                },
            permissionGranted = usbManager?.hasPermission(device) == true,
        )

    private fun toAudioSummary(device: AudioDeviceInfo): AndroidAudioInputSummary =
        AndroidAudioInputSummary(
            id = device.id,
            type = device.type,
            productName = device.productName?.toString().orEmpty(),
            address = device.address.orEmpty(),
            sampleRates = device.sampleRates.toList(),
            channelCounts = device.channelCounts.toList(),
            encodings = device.encodings.toList(),
        )

    private fun AudioDeviceInfo.isUsbAudioType(): Boolean =
        type == AudioDeviceInfo.TYPE_USB_DEVICE ||
            type == AudioDeviceInfo.TYPE_USB_HEADSET ||
            type == AudioDeviceInfo.TYPE_USB_ACCESSORY

    private fun AndroidAudioInputSummary.matchScore(
        manufacturer: String,
        product: String,
    ): Int {
        val audioName = productName.trim().lowercase()
        val manufacturerName = manufacturer.trim().lowercase()
        val productName = product.trim().lowercase()
        val usbName = "$manufacturerName $productName".trim()
        if (audioName.isBlank()) return 0
        return when {
            productName.isNotBlank() && audioName == productName -> 100
            productName.isNotBlank() && audioName.contains(productName) -> 80
            manufacturerName.isNotBlank() && audioName.contains(manufacturerName) -> 60
            usbName.isNotBlank() && audioName.contains(usbName) -> 50
            else -> 0
        }
    }

    private fun scheduleRefresh() {
        refreshHandler.removeCallbacks(delayedRefresh)
        refreshHandler.postDelayed(delayedRefresh, DEVICE_LIST_SETTLE_DELAY_MS)
    }

    companion object {
        const val USB_PERMISSION_ACTION = "dev.patchline.recorder.USB_PERMISSION"
        private const val DEVICE_LIST_SETTLE_DELAY_MS = 500L
        private const val PERMISSION_REQUEST_CODE = 8401
    }
}
