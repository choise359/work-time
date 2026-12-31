package app.worktime

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Bundle
import android.view.View
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.Projection
import org.osmdroid.views.overlay.Overlay
import java.io.File

/** Выбор места работы: метка стоит в центре, двигается карта под ней. */
class MapActivity : Activity() {
    private lateinit var map: MapView
    private lateinit var prefs: Prefs
    private val search = CancellationTokenSource()
    private var radius = 150

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // OpenStreetMap просит приложения представляться; картинки карты храним в кэше
        Configuration.getInstance().apply {
            userAgentValue = packageName
            osmdroidBasePath = File(cacheDir, "osm")
            osmdroidTileCache = File(cacheDir, "osm/tiles")
        }
        setContentView(R.layout.activity_map)
        prefs = Prefs(this)
        radius = savedInstanceState?.getInt("radius") ?: prefs.radius
        map = findViewById(R.id.map)
        map.setTileSource(TileSourceFactory.MAPNIK)
        map.setMultiTouchControls(true)
        map.isTilesScaledToDpi = true
        map.zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
        map.minZoomLevel = 3.0
        map.overlays.add(Circle())

        val saved = prefs.point
        when {
            savedInstanceState != null ->
                go(savedInstanceState.getDouble("lat"), savedInstanceState.getDouble("lon"), savedInstanceState.getDouble("zoom"))
            saved != null -> go(saved.first, saved.second, 17.0)
            else -> { go(48.0, 67.0, 5.0); locate(quiet = true) }
        }

        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
        findViewById<View>(R.id.btnMe).setOnClickListener { locate(quiet = false) }
        findViewById<View>(R.id.btnPlus).setOnClickListener { map.controller.zoomIn() }
        findViewById<View>(R.id.btnMinus).setOnClickListener { map.controller.zoomOut() }
        findViewById<View>(R.id.btnSave).setOnClickListener { save() }
        findViewById<SeekBar>(R.id.seekRadius).apply {
            max = 40
            progress = (radius - 100) / 10
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                    if (fromUser) { radius = 100 + value * 10; showRadius(); map.invalidate() }
                }
                override fun onStartTrackingTouch(bar: SeekBar) = Unit
                override fun onStopTrackingTouch(bar: SeekBar) = Unit
            })
        }
        showRadius()
    }

    override fun onResume() { super.onResume(); map.onResume() }
    override fun onPause() { map.onPause(); super.onPause() }
    override fun onDestroy() { search.cancel(); map.onDetach(); super.onDestroy() }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putDouble("lat", map.mapCenter.latitude)
        outState.putDouble("lon", map.mapCenter.longitude)
        outState.putDouble("zoom", map.zoomLevelDouble)
        outState.putInt("radius", radius)
    }

    private fun showRadius() { findViewById<TextView>(R.id.tvRadius).text = getString(R.string.meters, radius) }
    private fun toast(id: Int) = Toast.makeText(this, id, Toast.LENGTH_LONG).show()

    private fun go(lat: Double, lon: Double, zoom: Double) {
        map.controller.setZoom(zoom)
        map.controller.setCenter(GeoPoint(lat, lon))
    }

    /** Показать, где телефон сейчас. Точность не важна: точку человек поправит сам. */
    @SuppressLint("MissingPermission")
    private fun locate(quiet: Boolean) {
        if (!Zone.hasFine(this)) { if (!quiet) toast(R.string.need_permission); return }
        if (!Zone.locationOn(this)) { if (!quiet) toast(R.string.need_location); return }
        val before = map.mapCenter
        LocationServices.getFusedLocationProviderClient(this)
            .getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, search.token)
            .addOnCompleteListener { task ->
                if (isDestroyed) return@addOnCompleteListener
                val loc = if (task.isSuccessful) task.result else null
                val untouched = map.mapCenter.latitude == before.latitude && map.mapCenter.longitude == before.longitude
                when {
                    loc == null -> if (!quiet) toast(R.string.not_found)
                    // Пока искали, карту уже начали двигать: не мешаем
                    !quiet || untouched -> go(loc.latitude, loc.longitude, 17.0)
                }
            }
    }

    private fun save() {
        // На мелком масштабе промах на палец это десятки километров
        if (map.zoomLevelDouble < 14) return toast(R.string.map_zoom_in)
        val lat = map.mapCenter.latitude
        val lon = map.mapCenter.longitude
        confirmPoint(lat, lon) {
            prefs.radius = radius
            prefs.setPoint(lat, lon)
            Zone.start(this)
            toast(R.string.point_saved)
            finish()
        }
    }

    /** Круг вокруг центра карты в настоящих метрах. */
    private inner class Circle : Overlay() {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x332457E6 }
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = getColor(R.color.accent)
            style = Paint.Style.STROKE
            strokeWidth = 2 * resources.displayMetrics.density
        }

        override fun draw(canvas: Canvas, pj: Projection) {
            val c = map.mapCenter
            val p = pj.toPixels(c, null)
            val r = pj.metersToPixels(radius.toFloat(), c.latitude, pj.zoomLevel)
            canvas.drawCircle(p.x.toFloat(), p.y.toFloat(), r, fill)
            canvas.drawCircle(p.x.toFloat(), p.y.toFloat(), r, line)
        }
    }
}
