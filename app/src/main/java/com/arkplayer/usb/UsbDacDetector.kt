package com.arkplayer.usb

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log




data class UsbDacInfo(
    val productName: String = "",
    val vendorName: String = "",
    val vendorId: Int = 0,
    val productId: Int = 0,
    val hasVolumeButtons: Boolean = false,
    val isConnected: Boolean = false
) {
    val displayName: String
        get() = when {
            productName.isNotBlank() -> productName
            vendorName.isNotBlank() -> "$vendorName USB DAC"
            isConnected -> "USB DAC"
            else -> ""
        }
}

interface UsbDacListener {
    fun onDacConnected(info: UsbDacInfo)
    fun onDacDisconnected()
    fun onPermissionGranted(device: UsbDevice)
    fun onPermissionDenied(device: UsbDevice)
}





object UsbDacDetector {

    private const val TAG = "UsbDacDetector"

    const val ACTION_USB_PERMISSION = "com.arkplayer.app.USB_PERMISSION"

    private const val USB_CLASS_AUDIO = 1
    private const val USB_CLASS_HID = 3

    private val KNOWN_HIFI_VENDORS = mapOf(
        0x2FC6 to "Hiby",
        0x2972 to "FiiO",
        0x0DB0 to "Shanling",
        0x262A to "iFi",
        0x20B1 to "XMOS",
        0x1852 to "GYROCOM",
        0x152A to "Thesycon",
        0x2AB5 to "Qudelix",
        0x045E to "Microsoft",
        0x1395 to "Sennheiser",
        0x2B73 to "Moondrop",
        0x0BDA to "Realtek",
        0x1B3F to "Generalplus",
        0x0D8C to "C-Media"
    )

    private var dacListener: UsbDacListener? = null
    private var isReceiverRegistered = false
    private var usbManager: UsbManager? = null
    private var audioDeviceCallback: android.media.AudioDeviceCallback? = null

    var isDacConnected: Boolean = false
        private set

    var isExclusiveModeCapable: Boolean = false
        private set

    var connectedDeviceName: String? = null
        private set

    fun setListener(listener: UsbDacListener?) {
        dacListener = listener
    }

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                ACTION_USB_PERMISSION -> {
                    val device: UsbDevice? =
                        intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)

                    val granted = intent.getBooleanExtra(
                        UsbManager.EXTRA_PERMISSION_GRANTED,
                        false
                    )

                    if (granted) {
                        device?.let {

                            val endpointData =
                                UsbDescriptorParser.findAudioIsochronousEndpoint(it)

                            if (endpointData != null) {
                            }

                            dacListener?.onPermissionGranted(it)
                        }
                    } else {

                        device?.let {
                            dacListener?.onPermissionDenied(it)
                        }
                    }
                }

                UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
                    val device: UsbDevice? =
                        intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)

                    device?.let {
                        if (isAudioDevice(it)) {
                            val info = extractDacInfo(it)


                            isDacConnected = true
                            isExclusiveModeCapable = false
                            connectedDeviceName = info.productName

                            dacListener?.onDacConnected(info)

                        }
                    }
                }

                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    val device: UsbDevice? =
                        intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)

                    device?.let {
                        if (isAudioDevice(it)) {

                            isDacConnected = false
                            isExclusiveModeCapable = false
                            connectedDeviceName = null

                            dacListener?.onDacDisconnected()
                        }
                    }
                }
            }
        }
    }




    fun startListening(context: Context, listener: UsbDacListener) {
        if (isReceiverRegistered) {
            dacListener = listener
            checkForExistingDevices(context)
            return
        }

        dacListener = listener
        usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager

        val filter = IntentFilter().apply {
            addAction(ACTION_USB_PERMISSION)
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(
                usbReceiver,
                filter,
                Context.RECEIVER_EXPORTED
            )
        } else {
            @Suppress("DEPRECATION")
            context.registerReceiver(usbReceiver, filter)
        }

        isReceiverRegistered = true

        setupAudioDeviceCallback(context)
        checkForExistingDevices(context)
    }

    private fun setupAudioDeviceCallback(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return

        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

        audioDeviceCallback = object : android.media.AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<AudioDeviceInfo>) {
                val hasUsb = addedDevices.any {
                    it.type == AudioDeviceInfo.TYPE_USB_DEVICE ||
                        it.type == AudioDeviceInfo.TYPE_USB_ACCESSORY ||
                        it.type == AudioDeviceInfo.TYPE_USB_HEADSET
                }

                if (hasUsb) {
                    checkForExistingDevices(context)
                }
            }

            override fun onAudioDevicesRemoved(removedDevices: Array<AudioDeviceInfo>) {
                val removedUsb = removedDevices.any {
                    it.type == AudioDeviceInfo.TYPE_USB_DEVICE ||
                        it.type == AudioDeviceInfo.TYPE_USB_ACCESSORY ||
                        it.type == AudioDeviceInfo.TYPE_USB_HEADSET
                }

                if (removedUsb) {

                    isDacConnected = false
                    isExclusiveModeCapable = false
                    connectedDeviceName = null

                    dacListener?.onDacDisconnected()
                }
            }
        }

        audioManager.registerAudioDeviceCallback(
            audioDeviceCallback,
            Handler(Looper.getMainLooper())
        )
    }

    fun stopListening(context: Context) {
        if (!isReceiverRegistered) return

        try {
            context.unregisterReceiver(usbReceiver)
        } catch (e: Exception) {
            Log.w(TAG, "Receiver já estava desregistrado: ${e.message}")
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            audioDeviceCallback?.let {
                val audioManager =
                    context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

                audioManager.unregisterAudioDeviceCallback(it)
            }
        }

        audioDeviceCallback = null
        dacListener = null
        isReceiverRegistered = false
    }

    private fun checkForExistingDevices(context: Context) {
        val manager = usbManager
            ?: context.getSystemService(Context.USB_SERVICE) as? UsbManager
            ?: return

        usbManager = manager

        var found = false

        manager.deviceList.values.forEach { device ->
            if (isAudioDevice(device)) {
                val info = extractDacInfo(device)

                isDacConnected = true
                isExclusiveModeCapable = false
                connectedDeviceName = info.productName

                dacListener?.onDacConnected(info)


                found = true
            }
        }

        if (!found) {
            isDacConnected = false
            isExclusiveModeCapable = false
            connectedDeviceName = null
        }
    }

    fun requestPermission(context: Context, device: UsbDevice) {
        val intent = Intent(ACTION_USB_PERMISSION).apply {
            setPackage(context.packageName)
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        }

        val flags =
            PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    PendingIntent.FLAG_IMMUTABLE
                } else {
                    0
                }

        val pendingIntent = PendingIntent.getBroadcast(
            context,
            0,
            intent,
            flags
        )

        val manager = context.getSystemService(Context.USB_SERVICE) as UsbManager
        manager.requestPermission(device, pendingIntent)
    }

    private fun extractDacInfo(device: UsbDevice): UsbDacInfo {
        val vendorId = device.vendorId
        val productId = device.productId
        val productName = device.productName?.trim().orEmpty()
        val vendorName =
            KNOWN_HIFI_VENDORS[vendorId] ?: device.manufacturerName?.trim().orEmpty()

        val hasHidInterface = hasHidVolumeControl(device)

        val isKnownBrand = vendorId in setOf(
            0x2FC6,
            0x2972,
            0x0DB0,
            0x262A,
            0x2AB5,
            0x2B73
        )

        val isGenericRealtek = vendorId == 0x0BDA

        val isBlacklistedModel =
            productName.contains("CDS.KT", ignoreCase = true) ||
                (
                    productName.contains("USB Audio", ignoreCase = true) &&
                        !isKnownBrand
                    )

        val actuallyHasButtons =
            hasHidInterface &&
                when {
                    isBlacklistedModel -> false
                    isKnownBrand -> true
                    isGenericRealtek -> false
                    productName.contains("Hiby", ignoreCase = true) -> true
                    productName.contains("FiiO", ignoreCase = true) -> true
                    productName.contains("Shanling", ignoreCase = true) -> true
                    else -> false
                }

        return UsbDacInfo(
            productName = productName,
            vendorName = vendorName,
            vendorId = vendorId,
            productId = productId,
            hasVolumeButtons = actuallyHasButtons,
            isConnected = true
        )
    }

    fun detect(context: Context): UsbDacInfo {
        val audioManager =
            context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

        val outputDevices =
            audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)

        val hasUsbAudioOutput = outputDevices.any {
            it.type == AudioDeviceInfo.TYPE_USB_DEVICE ||
                it.type == AudioDeviceInfo.TYPE_USB_ACCESSORY ||
                it.type == AudioDeviceInfo.TYPE_USB_HEADSET
        }

        if (!hasUsbAudioOutput) {
            return UsbDacInfo(isConnected = false)
        }

        val manager =
            context.getSystemService(Context.USB_SERVICE) as? UsbManager
                ?: return UsbDacInfo(isConnected = true)

        for ((_, device) in manager.deviceList) {
            if (isAudioDevice(device)) {
                return extractDacInfo(device)
            }
        }

        return UsbDacInfo(isConnected = true)
    }

    private fun isAudioDevice(device: UsbDevice): Boolean {
        for (i in 0 until device.interfaceCount) {
            val iface = device.getInterface(i)
            if (iface.interfaceClass == USB_CLASS_AUDIO) return true
        }

        return false
    }

    private fun hasHidVolumeControl(device: UsbDevice): Boolean {
        for (i in 0 until device.interfaceCount) {
            val iface = device.getInterface(i)
            if (iface.interfaceClass == USB_CLASS_HID) {
                return true
            }
        }

        return false
    }




    fun isFormatSupported(
        context: Context,
        targetSampleRate: Int,
        isHiRes: Boolean
    ): Boolean {
        return true
    }




    fun buildExclusiveAudioFormat(
        context: Context,
        sampleRate: Int,
        bitDepth: Int,
        channelCount: Int
    ): AudioFormat? {
        return null
    }
}