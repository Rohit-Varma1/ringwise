package com.rohitvarma.ringwise.mobile.widget

import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Formats the widget clock in one weight and colour. A 12-hour time drops its leading zero (4:30,
 * not 04:30) like the Pixel clock; a 24-hour time keeps it, as 24-hour clocks conventionally do.
 */
object WidgetClockText {

    fun format(time: ZonedDateTime, is24Hour: Boolean): String =
        time.format(DateTimeFormatter.ofPattern(if (is24Hour) "HH:mm" else "h:mm", Locale.getDefault()))
}
