package com.mtolba.printerhubpro.flutter

/**
 * A USB print was refused before anything was sent, because the USB permission gate said the printer
 * is not ready. [code] is one of USB_PERMISSION_DENIED, USB_NO_TARGET, USB_HOST_UNAVAILABLE,
 * USB_NOT_CONNECTED, USB_REQUEST_CANCELED (the gate's codes, unchanged). Nothing was sent, so the
 * screen may say so. The message names the printer; the name also travels as error details.
 */
class UsbPermissionRefused(val code: String, val printerName: String) :
    IllegalStateException("$code: $printerName")
