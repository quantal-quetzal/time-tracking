package de.felix.zeitfluss

import android.app.Application
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class TimeWidgetTest {
    private val context get() = ApplicationProvider.getApplicationContext<Application>()
    private fun widget(width: Int, height: Int, active: Boolean = false): View {
        val entry = if (active) Interval("running", "default", Instant.now().minusSeconds(3600), null) else null
        return TimeWidget.render(context, 3600, entry, width, height).apply(context, FrameLayout(context))
    }

    @Test fun squareWidgetInflatesAsLegalRemoteViewsWithARealButton() {
        val view = widget(240, 240)
        assertEquals("1:00:00", view.findViewById<TextView>(R.id.widget_total).text.toString())
        assertTrue(view.findViewById<View>(R.id.widget_action) is ImageButton)
        assertEquals("Starten", view.findViewById<View>(R.id.widget_action).contentDescription)
        assertEquals(View.GONE, view.findViewById<View>(R.id.widget_clock).visibility)
    }

    @Test fun wideWidgetFitsTimerAndButtonWithoutOverlapping() {
        val view = widget(240, 110)
        val density = context.resources.displayMetrics.density
        val w = (240 * density).toInt(); val h = (110 * density).toInt()
        view.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, w, h)
        assertNotNull(view.findViewById<View>(R.id.widget_action_frame))
        val total = view.findViewById<TextView>(R.id.widget_total)
        assertTrue(total.measuredWidth <= (total.parent as View).measuredWidth)
        assertTrue(view.findViewById<View>(R.id.widget_action_frame).right <= w)
    }

    @Test fun activeWidgetShowsChronometerAndStopWithoutModernMotionOnLegacyAndroid() {
        val view = widget(240, 240, true)
        assertEquals(View.VISIBLE, view.findViewById<View>(R.id.widget_clock).visibility)
        assertEquals(View.GONE, view.findViewById<View>(R.id.widget_total).visibility)
        assertEquals("Stoppen", view.findViewById<View>(R.id.widget_action).contentDescription)
        assertEquals(View.GONE, view.findViewById<View>(R.id.widget_rotor).visibility)
        assertEquals(View.VISIBLE, view.findViewById<View>(R.id.widget_shape).visibility)
    }

    @Test fun compactWidgetOmitsSecondaryLabels() {
        val view = widget(120, 120)
        assertEquals(View.GONE, view.findViewById<View>(R.id.widget_title).visibility)
        assertEquals(View.GONE, view.findViewById<View>(R.id.widget_status).visibility)
        assertEquals(View.GONE, view.findViewById<View>(R.id.widget_start).visibility)
    }
}
