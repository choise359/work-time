package app.worktime

import android.annotation.SuppressLint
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
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

class SettingsActivity : Activity() {
    private lateinit var prefs: Prefs
    private var search: CancellationTokenSource? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        prefs = Prefs(this)
        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
        findViewById<View>(R.id.btnMap).setOnClickListener { startActivity(Intent(this, MapActivity::class.java)) }
        findViewById<View>(R.id.btnHere).setOnClickListener { pointHere() }
        findViewById<View>(R.id.btnCoords).setOnClickListener { enterCoordinates() }
        findViewById<View>(R.id.rowWifi).setOnClickListener { chooseWifi() }
        findViewById<View>(R.id.rowLunch).setOnClickListener { chooseLunch() }
        findViewById<View>(R.id.rowLog).setOnClickListener { showLog() }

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
    }

    override fun onDestroy() {
        search?.cancel()
        super.onDestroy()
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

    @SuppressLint("MissingPermission")
    private fun pointHere() {
        if (!Zone.hasFine(this)) return toast(R.string.need_permission)
        if (!Zone.locationOn(this)) return toast(R.string.need_location)
        val button = findViewById<TextView>(R.id.btnHere)
        button.isEnabled = false
        button.setText(R.string.searching)
        val source = CancellationTokenSource().also { search = it }
        LocationServices.getFusedLocationProviderClient(this)
            .getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, source.token)
            .addOnCompleteListener { task ->
                if (isDestroyed) return@addOnCompleteListener
                button.isEnabled = true
                button.setText(R.string.here)
                val loc = if (task.isSuccessful) task.result else null
                when {
                    loc == null -> toast(R.string.not_found)
                    loc.accuracy > 100 -> toast(R.string.not_accurate)
                    else -> {
                        if (prefs.wifi == null) prefs.wifi = Zone.currentWifi(this)
                        savePoint(loc.latitude, loc.longitude)
                    }
                }
            }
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
                if (c == null) toast(R.string.coords_wrong) else savePoint(c.first, c.second)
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

    private fun showLog() {
        val f = DateTimeFormatter.ofPattern("d MMM, HH:mm", Locale("ru"))
        val lines = Store.get(this).recent(60).joinToString("\n") {
            val t = Instant.ofEpochMilli(it.time).atZone(ZoneId.systemDefault()).format(f)
            "$t   ${getString(if (it.type == EventType.ENTER) R.string.log_in else R.string.log_out)}"
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.log)
            .setMessage(lines.ifEmpty { getString(R.string.log_empty) })
            .setPositiveButton(R.string.close, null)
            .show()
    }
}
