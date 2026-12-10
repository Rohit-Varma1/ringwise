package com.rohitvarma.ringwise.mobile.widget

import com.rohitvarma.ringwise.core.AlarmCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WidgetAlarmIconSuggestionTest {
    @Test
    fun everydayLabelsGetFittingIcons() {
        val expected = mapOf(
            "Take allergy medicine" to WidgetAlarmIcon.MEDICINE,
            "Take vitamin C medicine" to WidgetAlarmIcon.MEDICINE,
            "Take vitamin D tablet" to WidgetAlarmIcon.MEDICINE,
            "Use the inhaler" to WidgetAlarmIcon.MEDICINE,
            "Take antibiotic course" to WidgetAlarmIcon.MEDICINE,
            "Take daily probiotic" to WidgetAlarmIcon.MEDICINE,
            "Take the evening dose" to WidgetAlarmIcon.MEDICINE,
            "Apply sunscreen" to WidgetAlarmIcon.CREAM,
            "Apply lotion at night" to WidgetAlarmIcon.CREAM,
            "Wake up now" to WidgetAlarmIcon.WAKE,
            "Weigh in before breakfast" to WidgetAlarmIcon.HEALTH,
            "Move the dentist appointment" to WidgetAlarmIcon.HEALTH,
            "Pay the water bill due 25th of every month" to WidgetAlarmIcon.BILL,
            "Credit card payment due 3rd of month" to WidgetAlarmIcon.BILL,
            "Pay rent" to WidgetAlarmIcon.BILL,
            "Pick up package from the post office" to WidgetAlarmIcon.PACKAGE,
            "Return fedex package" to WidgetAlarmIcon.PACKAGE,
            "Start the laundry" to WidgetAlarmIcon.CHORES,
            "Turn on the dishwasher" to WidgetAlarmIcon.CHORES,
            "Throw out trash" to WidgetAlarmIcon.CHORES,
            "Water plants" to WidgetAlarmIcon.PLANT,
            "Take the cat to the vet" to WidgetAlarmIcon.PET,
            "Call the plumber" to WidgetAlarmIcon.CALL,
            "Message the landlord" to WidgetAlarmIcon.CALL,
            "leave for the airport" to WidgetAlarmIcon.CAR,
            "Charge car" to WidgetAlarmIcon.CAR,
        )
        expected.forEach { (label, icon) ->
            assertEquals(label, icon, suggestWidgetAlarmIcon(label))
        }
    }

    @Test
    fun unrelatedLabelsKeepTheClock() {
        assertNull(suggestWidgetAlarmIcon("Check google sign in issue on pixel watch"))
        assertNull(suggestWidgetAlarmIcon("Alarm"))
        assertNull(suggestWidgetAlarmIcon(""))
    }

    @Test
    fun wordsMatchWholeNotInsideOtherWords() {
        // "pay" inside "paypal"-like words or "car" inside "card" must not trigger.
        assertEquals(WidgetAlarmIcon.BILL, suggestWidgetAlarmIcon("pay retail store card 22nd"))
        assertNull(suggestWidgetAlarmIcon("Scarf"))
    }

    @Test
    fun everyIconHasASharedCategoryAndBack() {
        // The watch colours its ringing screen from AlarmCategory, so the two lists must match.
        assertEquals(
            AlarmCategory.entries.map { it.name },
            WidgetAlarmIcon.entries.map { it.category.name },
        )
    }
}
