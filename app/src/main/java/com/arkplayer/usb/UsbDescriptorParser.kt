package com.arkplayer.usb

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.util.Log

object UsbDescriptorParser {
    private const val TAG = "UsbDescriptorParser"

    private const val USB_CLASS_AUDIO = 1


    private const val AUDIO_SUBCLASS_AUDIOCONTROL = 1
    private const val AUDIO_SUBCLASS_AUDIOSTREAMING = 2

    fun findAudioIsochronousEndpoint(device: UsbDevice): AudioEndpointData? {

        for (i in 0 until device.interfaceCount) {
            val usbInterface = device.getInterface(i)


            if (usbInterface.interfaceClass == USB_CLASS_AUDIO &&
                usbInterface.interfaceSubclass == AUDIO_SUBCLASS_AUDIOSTREAMING) {

                for (j in 0 until usbInterface.endpointCount) {
                    val endpoint = usbInterface.getEndpoint(j)

                    if (endpoint.direction == UsbConstants.USB_DIR_OUT &&
                        endpoint.type == UsbConstants.USB_ENDPOINT_XFER_ISOC) {


                        return AudioEndpointData(
                            interfaceNumber = usbInterface.id,
                            alternateSetting = usbInterface.alternateSetting,
                            endpointAddress = endpoint.address,
                            maxPacketSize = endpoint.maxPacketSize
                        )
                    }
                }
            }
        }

        Log.w(TAG, "Nenhuma interface de streaming de saída detectada.")
        return null
    }

    data class AudioEndpointData(
        val interfaceNumber: Int,
        val alternateSetting: Int,
        val endpointAddress: Int,
        val maxPacketSize: Int
    )
}
