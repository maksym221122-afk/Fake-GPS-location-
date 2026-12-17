package cz.fakegps

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Criteria
import android.location.Location
import android.location.LocationManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.google.android.gms.location.LocationServices

class MockLocationService : Service() {

    companion object {
        const val ACTION_STOP = "cz.fakegps.STOP"
        @Volatile var running = false
    }

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var lm: LocationManager
    private val fused by lazy { LocationServices.getFusedLocationProviderClient(this) }
    private val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
    private var lat = 0.0
    private var lon = 0.0

    private val tick = object : Runnable {
        override fun run() {
            push()
            handler.postDelayed(this, 1000)
        }
    }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        lat = intent?.getDoubleExtra("lat", lat) ?: lat
        lon = intent?.getDoubleExtra("lon", lon) ?: lon

        if (!running) {
            startFg()
            if (!setup()) {
                Toast.makeText(
                    this,
                    "Nastav Fake GPS jako aplikaci pro simulaci polohy ve Vývojářských možnostech",
                    Toast.LENGTH_LONG
                ).show()
                stopSelf()
                return START_NOT_STICKY
            }
            running = true
            handler.post(tick)
        }
        return START_NOT_STICKY
    }

    private fun startFg() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel("mock", "Simulace polohy", NotificationManager.IMPORTANCE_LOW)
        )
        val stop = PendingIntent.getService(
            this, 0,
            Intent(this, MockLocationService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val n: Notification = NotificationCompat.Builder(this, "mock")
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("Fake GPS běží")
            .setContentText("Simulovaná poloha je aktivní")
            .addAction(0, "Zastavit", stop)
            .setOngoing(true)
            .build()
        ServiceCompat.startForeground(this, 1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
    }

    private fun setup(): Boolean {
        lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        return try {
            for (p in providers) {
                try { lm.removeTestProvider(p) } catch (_: Exception) {}
                lm.addTestProvider(
                    p, false, false, false, false, true, true, true,
                    Criteria.POWER_LOW, Criteria.ACCURACY_FINE
                )
                lm.setTestProviderEnabled(p, true)
            }
            try { fused.setMockMode(true) } catch (_: Exception) {}
            true
        } catch (e: SecurityException) {
            false
        }
    }

    private fun build(provider: String) = Location(provider).apply {
        latitude = lat
        longitude = lon
        accuracy = 5f
        altitude = 0.0
        speed = 0f
        time = System.currentTimeMillis()
        elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
    }

    private fun push() {
        for (p in providers) {
            try { lm.setTestProviderLocation(p, build(p)) } catch (_: Exception) {}
        }
        try { fused.setMockLocation(build("fused")) } catch (_: Exception) {}
    }

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        running = false
        if (::lm.isInitialized) {
            for (p in providers) {
                try { lm.removeTestProvider(p) } catch (_: Exception) {}
            }
        }
        try { fused.setMockMode(false) } catch (_: Exception) {}
        super.onDestroy()
    }
}
