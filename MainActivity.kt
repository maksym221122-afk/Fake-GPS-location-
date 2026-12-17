package cz.fakegps

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.osmdroid.config.Configuration
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import kotlin.concurrent.thread

class MainActivity : ComponentActivity() {

    private lateinit var map: MapView
    private lateinit var status: TextView
    private lateinit var toggle: Button
    private var marker: Marker? = null
    private var point: GeoPoint? = null
    private val ui = Handler(Looper.getMainLooper())

    private val refresh = object : Runnable {
        override fun run() {
            toggle.text = if (MockLocationService.running) "Zastavit simulaci" else "Spustit simulaci"
            ui.postDelayed(this, 1000)
        }
    }

    private val permLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            if (granted(Manifest.permission.ACCESS_FINE_LOCATION)) startMock()
            else toast("Bez oprávnění k poloze to nejde")
        }

    private fun granted(p: String) =
        ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Configuration.getInstance().load(this, getSharedPreferences("osm", MODE_PRIVATE))
        Configuration.getInstance().userAgentValue = packageName

        val d = resources.displayMetrics.density
        fun px(v: Int) = (v * d).toInt()

        val search = EditText(this).apply {
            hint = "Město nebo souřadnice (lat, lon)"
            setSingleLine()
            imeOptions = EditorInfo.IME_ACTION_SEARCH
        }
        val go = Button(this).apply { text = "Hledat" }
        val row = LinearLayout(this).apply {
            addView(search, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(go)
        }

        map = MapView(this).apply {
            setMultiTouchControls(true)
            controller.setZoom(4.0)
            controller.setCenter(GeoPoint(49.8, 15.5))
            overlays.add(MapEventsOverlay(object : MapEventsReceiver {
                override fun singleTapConfirmedHelper(p: GeoPoint): Boolean { setPoint(p); return true }
                override fun longPressHelper(p: GeoPoint) = false
            }))
        }

        status = TextView(this).apply { text = "Klepni na mapu nebo vyhledej místo"; setPadding(px(4), px(6), px(4), px(6)) }
        toggle = Button(this).apply { text = "Spustit simulaci" }
        val dev = Button(this).apply { text = "Vývojářské možnosti (vybrat aplikaci pro simulaci polohy)" }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(8), px(8), px(8), px(8))
            addView(row)
            addView(map, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(status)
            addView(toggle)
            addView(dev)
        }
        setContentView(root)

        go.setOnClickListener { doSearch(search.text.toString()) }
        search.setOnEditorActionListener { _, id, _ ->
            if (id == EditorInfo.IME_ACTION_SEARCH) { doSearch(search.text.toString()); true } else false
        }
        toggle.setOnClickListener {
            if (MockLocationService.running) {
                startService(Intent(this, MockLocationService::class.java).setAction(MockLocationService.ACTION_STOP))
            } else {
                startMock()
            }
        }
        dev.setOnClickListener {
            try { startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) }
            catch (e: Exception) { toast("Otevři Nastavení > Možnosti pro vývojáře ručně") }
        }
    }

    override fun onResume() { super.onResume(); map.onResume(); ui.post(refresh) }
    override fun onPause() { super.onPause(); map.onPause(); ui.removeCallbacks(refresh) }

    private fun setPoint(p: GeoPoint) {
        point = p
        marker?.let { map.overlays.remove(it) }
        marker = Marker(map).apply {
            position = p
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
        }
        map.overlays.add(marker)
        map.invalidate()
        status.text = String.format(Locale.US, "Vybráno: %.5f, %.5f", p.latitude, p.longitude)
        if (MockLocationService.running) startMock() // přesun za běhu
    }

    private fun doSearch(q: String) {
        val text = q.trim()
        if (text.isEmpty()) return
        val m = Regex("^(-?\\d+(?:\\.\\d+)?)\\s*[,; ]\\s*(-?\\d+(?:\\.\\d+)?)$").find(text)
        if (m != null) {
            val lat = m.groupValues[1].toDouble()
            val lon = m.groupValues[2].toDouble()
            if (lat in -90.0..90.0 && lon in -180.0..180.0) {
                val p = GeoPoint(lat, lon)
                map.controller.setZoom(12.0); map.controller.animateTo(p); setPoint(p)
            } else toast("Neplatné souřadnice")
            return
        }
        thread {
            try {
                val url = URL("https://nominatim.openstreetmap.org/search?format=json&limit=1&q=" +
                        URLEncoder.encode(text, "UTF-8"))
                val c = url.openConnection() as HttpURLConnection
                c.setRequestProperty("User-Agent", packageName)
                val arr = JSONArray(c.inputStream.bufferedReader().readText())
                runOnUiThread {
                    if (arr.length() == 0) { toast("Nic nenalezeno"); return@runOnUiThread }
                    val o = arr.getJSONObject(0)
                    val p = GeoPoint(o.getString("lat").toDouble(), o.getString("lon").toDouble())
                    map.controller.setZoom(12.0); map.controller.animateTo(p); setPoint(p)
                }
            } catch (e: Exception) {
                runOnUiThread { toast("Hledání selhalo (zkontroluj internet)") }
            }
        }
    }

    private fun startMock() {
        val p = point ?: return toast("Nejdřív klepni na mapu")
        val need = mutableListOf<String>()
        if (!granted(Manifest.permission.ACCESS_FINE_LOCATION)) need += Manifest.permission.ACCESS_FINE_LOCATION
        if (Build.VERSION.SDK_INT >= 33 && !granted(Manifest.permission.POST_NOTIFICATIONS)) need += Manifest.permission.POST_NOTIFICATIONS
        if (need.isNotEmpty()) { permLauncher.launch(need.toTypedArray()); return }
        ContextCompat.startForegroundService(
            this,
            Intent(this, MockLocationService::class.java)
                .putExtra("lat", p.latitude)
                .putExtra("lon", p.longitude)
        )
    }
}
