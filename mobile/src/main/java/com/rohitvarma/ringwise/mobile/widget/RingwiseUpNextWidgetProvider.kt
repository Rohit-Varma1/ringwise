package com.rohitvarma.ringwise.mobile.widget

/**
 * "Up Next": the next alarm as a full card with its actions, and the alarms after it as compact
 * rows underneath. It shares Glance's data, actions, Undo and settings; only its pages are laid
 * out differently (see [WidgetCollectionLayout.agendaRows] and RingwiseWidgetStackFactory).
 */
class RingwiseUpNextWidgetProvider : RingwiseCompactWidgetProvider()
