package app.worktime

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingEvent
import com.google.android.gms.location.GeofencingRequest
import com.google.android.gms.location.LocationServices

/**
 * Слежение за работой без постоянного GPS.
 * Мы просим систему разбудить нас, когда телефон пересечёт круг или подключится к Wi‑Fi,
 * а всё остальное время приложение не запущено и батарею не тратит.
 */
object Zone {
    private const val JOB_HOURLY = 1
    private const val JOB_CHECK = 2

    fun hasFine(c: Context) = granted(c, Manifest.permission.ACCESS_FINE_LOCATION)
    fun hasBackground(c: Context) = granted(c, Manifest.permission.ACCESS_BACKGROUND_LOCATION)
    fun locationOn(c: Context) = c.getSystemService(LocationManager::class.java).isLocationEnabled
    fun ready(c: Context) = hasFine(c) && hasBackground(c) && Prefs(c).point != null

    private fun granted(c: Context, p: String) = c.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    private fun signal(c: Context, action: String, code: Int): PendingIntent = PendingIntent.getBroadcast(
        c, code, Intent(c, SignalReceiver::class.java).setAction(action),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
    )

    /**
     * Включает слежение. Повторный вызов безопасен: круг заменяется, а система сразу
     * сообщает, внутри мы или снаружи. Так исправляется и пропущенное событие.
     */
    @SuppressLint("MissingPermission")
    fun start(context: Context, done: () -> Unit = {}) {
        val c = context.applicationContext
        val point = Prefs(c).point
        if (!ready(c) || point == null) return done()
        scheduleHourly(c)
        watchWifi(c)
        val fence = Geofence.Builder()
            .setRequestId("work")
            .setCircularRegion(point.first, point.second, Prefs(c).radius.toFloat())
            .setExpirationDuration(Geofence.NEVER_EXPIRE)
            .setTransitionTypes(Geofence.GEOFENCE_TRANSITION_ENTER or Geofence.GEOFENCE_TRANSITION_EXIT)
            // До двух минут задержки в обмен на заметно меньший расход батареи
            .setNotificationResponsiveness(120_000)
            .build()
        val request = GeofencingRequest.Builder()
            .setInitialTrigger(GeofencingRequest.INITIAL_TRIGGER_ENTER or GeofencingRequest.INITIAL_TRIGGER_EXIT)
            .addGeofence(fence)
            .build()
        LocationServices.getGeofencingClient(c)
            .addGeofences(request, signal(c, SignalReceiver.GEO, 1))
            .addOnCompleteListener { task ->
                Prefs(c).fenceError =
                    if (task.isSuccessful) 0 else (task.exception as? ApiException)?.statusCode ?: -1
                done()
            }
    }

    private fun watchWifi(c: Context) {
        if (Prefs(c).wifi == null) return
        val request = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()
        try {
            c.getSystemService(ConnectivityManager::class.java)
                .registerNetworkCallback(request, signal(c, SignalReceiver.WIFI, 2))
        } catch (_: RuntimeException) {
            // Без сигнала Wi‑Fi остаётся геозона
        }
    }

    /** Имя сети, к которой телефон подключён сейчас. Android отдаёт его только при включённой геолокации. */
    @Suppress("DEPRECATION")
    fun currentWifi(c: Context): String? {
        val name = c.applicationContext.getSystemService(WifiManager::class.java).connectionInfo?.ssid ?: return null
        return name.trim('"').takeIf { it.isNotEmpty() && it != "<unknown ssid>" && it != "0x" }
    }

    fun onWorkWifi(c: Context): Boolean = Prefs(c).wifi?.let { it == currentWifi(c) } ?: false

    @Synchronized
    fun apply(c: Context, next: (Presence) -> Presence.Step) {
        val prefs = Prefs(c)
        val step = next(prefs.presence)
        prefs.presence = step.state
        step.event?.let { if (Store.get(c).add(it)) Notifier.show(c, it) }
        val jobs = c.getSystemService(JobScheduler::class.java)
        if (step.checkInMin != null) {
            val wait = step.checkInMin * 60_000L
            jobs.schedule(
                JobInfo.Builder(JOB_CHECK, ComponentName(c, CheckJob::class.java))
                    .setMinimumLatency(wait).setOverrideDeadline(wait * 2).setPersisted(true).build()
            )
        } else if (!step.state.wifiHold) jobs.cancel(JOB_CHECK)
    }

    /** Раз в час сверяемся с системой: после сбоя геолокации круг мог пропасть. */
    private fun scheduleHourly(c: Context) {
        val jobs = c.getSystemService(JobScheduler::class.java)
        if (jobs.getPendingJob(JOB_HOURLY) != null) return
        jobs.schedule(
            JobInfo.Builder(JOB_HOURLY, ComponentName(c, CheckJob::class.java))
                .setPeriodic(60 * 60_000L).setPersisted(true).build()
        )
    }

    fun isHourly(jobId: Int) = jobId == JOB_HOURLY
}

/** Сюда система присылает события круга и Wi‑Fi. */
class SignalReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val now = System.currentTimeMillis()
        when (intent.action) {
            WIFI -> Zone.apply(context) { it.onWifi(now, Zone.onWorkWifi(context)) }
            GEO -> {
                val event = GeofencingEvent.fromIntent(intent) ?: return
                if (event.hasError()) return // круг восстановит ежечасная сверка
                // Момент, когда получены координаты, точнее момента доставки события
                val fix = event.triggeringLocation?.time ?: now
                val time = if (fix in (now - 10 * 60_000L)..now) fix else now
                when (event.geofenceTransition) {
                    Geofence.GEOFENCE_TRANSITION_ENTER -> Zone.apply(context) { it.onGeoEnter(time) }
                    Geofence.GEOFENCE_TRANSITION_EXIT -> Zone.apply(context) { it.onGeoExit(time, Zone.onWorkWifi(context)) }
                }
            }
        }
    }

    companion object {
        const val GEO = "app.worktime.GEO"
        const val WIFI = "app.worktime.WIFI"
    }
}

/** После перезагрузки и обновления Android забывает круги: ставим заново. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        Zone.start(context) { pending?.finish() }
    }
}

class CheckJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        if (Zone.isHourly(params.jobId)) {
            Zone.start(this) { jobFinished(params, false) }
            return true
        }
        // Свою же задачу нельзя перепланировать, пока она не завершена
        jobFinished(params, false)
        Zone.apply(this) { it.onCheck(System.currentTimeMillis(), Zone.onWorkWifi(this)) }
        return false
    }

    override fun onStopJob(params: JobParameters) = false
}
