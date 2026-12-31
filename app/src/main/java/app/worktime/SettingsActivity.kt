package app.worktime

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.util.Locale

class SettingsActivity : Activity() {
    private lateinit var prefs: Prefs

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        prefs = Prefs(this)
        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
        findViewById<View>(R.id.btnMap).setOnClickListener { startActivity(Intent(this, MapActivity::class.java)) }
        findViewById<View>(R.id.btnCoords).setOnClickListener { enterCoordinates() }
        findViewById<View>(R.id.rowWifi).setOnClickListener { chooseWifi() }
        findViewById<View>(R.id.rowLunch).setOnClickListener { chooseLunch() }
        findViewById<View>(R.id.rowNews).setOnClickListener { Update.showNews(this) }
        findViewById<View>(R.id.rowUpdate).setOnClickListener { update() }
        findViewById<View>(R.id.rowLog).setOnClickListener { startActivity(Intent(this, JournalActivity::class.java)) }

        findViewById<SeekBar>(R.id.seekRadius).apply {
            max = 40 // 100..500 м с шагом 10
            progress = (prefs.radius - 100) / 10
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                    if (fromUser) { prefs.radius = 100 + value * 10; render() }
                }
                override fun onStartTrackingTouch(bar: SeekBar) = Unit
                override fun onStopTrackingTouch(bar: SeekBar) = Zone.start(this@SettingsActivity)
            })
        }
        findViewById<Switch>(R.id.swDeduct).apply {
            isChecked = prefs.deductLunch
            setOnCheckedChangeListener { _, on -> prefs.deductLunch = on; render() }
        }
        findViewById<Switch>(R.id.swWeekend).apply {
            isChecked = prefs.autoWeekend
            setOnCheckedChangeListener { _, on -> prefs.autoWeekend = on }
        }
        findViewById<Switch>(R.id.swNotify).apply {
            isChecked = prefs.notify
            setOnCheckedChangeListener { _, on -> prefs.notify = on }
        }
        render()
    }

    override fun onResume() {
        super.onResume()
        // На карте могли поменять точку и радиус
        findViewById<SeekBar>(R.id.seekRadius).progress = (prefs.radius - 100) / 10
        render()
        Update.listener = ::renderUpdate
        Update.resume(this)
        renderUpdate()
    }

    override fun onPause() {
        Update.listener = null
        super.onPause()
    }

    private fun renderUpdate() = text(R.id.tvUpdate, Update.text(this) ?: getString(R.string.update_version, Update.currentName(this)))

    private fun update() {
        if (Update.text(this) != null) return Update.tap(this)
        text(R.id.tvUpdate, getString(R.string.update_checking))
        Update.check(this) { found, error ->
            if (isDestroyed || found) return@check
            text(R.id.tvUpdate, if (error == null) getString(R.string.update_none, Update.currentName(this))
            else getString(R.string.update_check_failed, error))
        }
    }

    private fun text(id: Int, s: String) { findViewById<TextView>(id).text = s }
    private fun toast(id: Int) = Toast.makeText(this, id, Toast.LENGTH_LONG).show()

    private fun render() {
        val p = prefs.point
        text(R.id.tvPoint, getString(if (p == null) R.string.point_none else R.string.point_set))
        text(R.id.tvPointNote, if (p == null) getString(R.string.point_none_note) else String.format(Locale.US, "%.5f, %.5f", p.first, p.second))
        text(R.id.tvRadius, getString(R.string.meters, prefs.radius))
        text(R.id.tvWifi, prefs.wifi ?: getString(R.string.wifi_none))
        text(R.id.tvLunch, WorkLogic.formatLong(prefs.lunchMin))
        text(R.id.tvDeductNote, getString(if (prefs.deductLunch) R.string.deduct_on else R.string.deduct_off))
    }

    private fun savePoint(lat: Double, lon: Double) {
        prefs.setPoint(lat, lon)
        render()
        Zone.start(this)
        toast(R.string.point_saved)
    }

    private fun enterCoordinates() {
        val pad = (20 * resources.displayMetrics.density).toInt()
        val field = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            hint = "43.23800, 76.94500"
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.coords_title)
            .setMessage(R.string.coords_note)
            .setView(FrameLayout(this).apply { setPadding(pad, 0, pad, 0); addView(field) })
            .setPositiveButton(R.string.save) { _, _ ->
                val c = WorkLogic.parseCoordinates(field.text.toString())
                if (c == null) toast(R.string.coords_wrong) else confirmPoint(c.first, c.second) { savePoint(c.first, c.second) }
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun chooseWifi() {
        val current = Zone.currentWifi(this)
        val b = AlertDialog.Builder(this).setTitle(R.string.wifi_title).setNegativeButton(R.string.close, null)
        if (current == null) b.setMessage(R.string.wifi_not_connected)
        else b.setMessage(getString(R.string.wifi_ask, current)).setPositiveButton(R.string.wifi_use) { _, _ ->
            prefs.wifi = current; render(); Zone.start(this)
        }
        if (prefs.wifi != null) b.setNeutralButton(R.string.wifi_forget) { _, _ -> prefs.wifi = null; render() }
        b.show()
    }

    private fun chooseLunch() {
        val options = listOf(30, 45, 60, 90)
        AlertDialog.Builder(this)
            .setTitle(R.string.lunch_length)
            .setSingleChoiceItems(options.map(WorkLogic::formatLong).toTypedArray(), options.indexOf(prefs.lunchMin)) { dialog, i ->
                prefs.lunchMin = options[i]; render(); dialog.dismiss()
            }
            .show()
    }
}
