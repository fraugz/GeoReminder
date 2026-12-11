package com.example.georeminder

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Paint
import android.graphics.Color
import android.os.Bundle
import android.preference.PreferenceManager
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.example.georeminder.data.ReminderRepository
import com.google.android.gms.location.LocationServices
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polygon
import org.osmdroid.views.overlay.Polyline
import org.osmdroid.views.overlay.simplefastpoint.SimpleFastPointOverlay
import org.osmdroid.views.overlay.simplefastpoint.SimpleFastPointOverlayOptions
import org.osmdroid.views.overlay.simplefastpoint.SimplePointTheme

class GeoAreasActivity : AppCompatActivity() {
    private lateinit var repository: ReminderRepository
    private lateinit var mapView: MapView
    private lateinit var rootGeoAreas: View
    private lateinit var tvGeoAreasEmpty: TextView
    private lateinit var btnClearTrack: MaterialButton
    private var restoredViewport = false
    private var initialViewportDone = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureOsmdroid()
        setContentView(R.layout.activity_geo_areas)

        repository = ReminderRepository(this)
        rootGeoAreas = findViewById(R.id.rootGeoAreas)
        mapView = findViewById(R.id.mapGeoAreas)
        tvGeoAreasEmpty = findViewById(R.id.tvGeoAreasEmpty)
        btnClearTrack = findViewById(R.id.btnClearTrack)
        btnClearTrack.setOnClickListener { confirmClearTrack() }

        applySystemInsets()
        setupMap()
        renderGeofenceAreas()
        showCurrentLocationOnMap()
    }

    override fun onResume() {
        super.onResume()
        mapView.onResume()
        renderGeofenceAreas()
        showCurrentLocationOnMap()
    }

    override fun onPause() {
        saveViewport()
        mapView.onPause()
        super.onPause()
    }

    private fun applySystemInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(rootGeoAreas) { _, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            rootGeoAreas.setPadding(
                rootGeoAreas.paddingLeft,
                systemBars.top + dpToPx(4),
                rootGeoAreas.paddingRight,
                rootGeoAreas.paddingBottom + systemBars.bottom
            )
            insets
        }
    }

    private fun setupMap() {
        mapView.setTileSource(MapTiles.OSM_MAPNIK)
        mapView.setMultiTouchControls(true)
        restoredViewport = restoreViewport()
        if (!restoredViewport) {
            mapView.controller.setZoom(13.5)
            mapView.controller.setCenter(GeoPoint(DEFAULT_LATITUDE, DEFAULT_LONGITUDE))
        }
    }

    private fun renderGeofenceAreas() {
        mapView.overlays.clear()
        val notes = repository.getAllReminders()

        val allTrackPoints = repository.getLocationTrackPoints().sortedBy { it.timestamp }
        val allGeo = allTrackPoints.map { GeoPoint(it.latitude, it.longitude) }

        // LAYER 1: Polyline (trayecto completo)
        if (allGeo.size >= 2) {
            val polyline = Polyline(mapView).apply {
                setPoints(allGeo)
                outlinePaint.color = 0xCC00BCD4.toInt()
                outlinePaint.strokeWidth = 3f
            }
            mapView.overlays.add(polyline)
        }

        // LAYER 2: Áreas (verde/rojo, detrás de los puntos)
        if (!notes.isEmpty()) {
            tvGeoAreasEmpty.visibility = View.GONE
            val points = mutableListOf<GeoPoint>()

            notes.forEach { note ->
                val center = GeoPoint(note.latitude, note.longitude)
                points.add(center)

                val fillColor = if (note.isEnabled) {
                    0x3500C853.toInt()   // verde intenso semitransparente
                } else {
                    0x33FF1744.toInt()   // rojo semitransparente
                }
                val strokeColor = if (note.isEnabled) {
                    0xCC00C853.toInt()   // verde sólido
                } else {
                    0xCCFF1744.toInt()   // rojo sólido
                }

                val area = Polygon(mapView).apply {
                    this.points = Polygon.pointsAsCircle(center, note.radiusMeters.toDouble())
                    fillPaint.color = fillColor
                    outlinePaint.color = strokeColor
                    outlinePaint.strokeWidth = if (note.isEnabled) 3f else 2f
                    setOnClickListener { _, _, _ ->
                        val marker = Marker(mapView).apply {
                            position = center
                            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                            title = note.title
                            subDescription = "Radio ${note.radiusMeters.toInt()} m · ${if (note.isEnabled) "✅ activa" else "⛔ desactivada"}"
                        }
                        marker.showInfoWindow()
                        true
                    }
                }
                mapView.overlays.add(area)
            }

            if (!restoredViewport && !initialViewportDone) {
                fitAll(points)
            }
            initialViewportDone = true
        } else {
            tvGeoAreasEmpty.visibility = if (allGeo.size < 2) View.VISIBLE else View.GONE
        }

        // LAYER 3: Puntos de tracking (cian/naranja, encima de áreas)
        if (allGeo.isNotEmpty()) {
            allTrackPoints.forEachIndexed { index, trackPoint ->
                val pointNumber = index + 1
                val geoPoint = GeoPoint(trackPoint.latitude, trackPoint.longitude)
                val isSkipped = trackPoint.skipped
                val color = if (isSkipped) 0xFFFF9800.toInt() else 0xFF00E5FF.toInt()
                val areasContainingPoint = notes.filter { note ->
                    val distance = FloatArray(1)
                    android.location.Location.distanceBetween(
                        trackPoint.latitude, trackPoint.longitude,
                        note.latitude, note.longitude,
                        distance
                    )
                    distance[0] <= note.radiusMeters
                }

                val marker = Marker(mapView).apply {
                    position = geoPoint
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                    title = "📍 Punto #$pointNumber"
                    val skipStatus = if (isSkipped) "(omitido por tiempo)" else "(procesado)"
                    subDescription = if (areasContainingPoint.isNotEmpty()) {
                        "Dentro: ${areasContainingPoint.joinToString(", ") { it.title }} $skipStatus"
                    } else {
                        "Fuera de áreas $skipStatus"
                    }
                }
                marker.icon = createColoredCircleDrawable(color)
                mapView.overlays.add(marker)
            }
        }

        mapView.invalidate()
    }

    private fun createColoredCircleDrawable(color: Int): android.graphics.drawable.Drawable {
        val radius = 8
        val bitmap = android.graphics.Bitmap.createBitmap(radius * 2, radius * 2, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bitmap)
        val paint = Paint().apply {
            this.color = color
            style = Paint.Style.FILL
            isAntiAlias = true
        }
        canvas.drawCircle(radius.toFloat(), radius.toFloat(), radius.toFloat(), paint)
        return android.graphics.drawable.BitmapDrawable(resources, bitmap)
    }

    private fun saveViewport() {
        val center = mapView.mapCenter
        val zoom = mapView.zoomLevelDouble

        getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            .edit()
            .putFloat(KEY_LAST_LAT, center.latitude.toFloat())
            .putFloat(KEY_LAST_LON, center.longitude.toFloat())
            .putFloat(KEY_LAST_ZOOM, zoom.toFloat())
            .apply()
    }

    private fun restoreViewport(): Boolean {
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        if (!prefs.contains(KEY_LAST_LAT) || !prefs.contains(KEY_LAST_LON) || !prefs.contains(KEY_LAST_ZOOM)) {
            return false
        }

        val lat = prefs.getFloat(KEY_LAST_LAT, DEFAULT_LATITUDE.toFloat()).toDouble()
        val lon = prefs.getFloat(KEY_LAST_LON, DEFAULT_LONGITUDE.toFloat()).toDouble()
        val zoom = prefs.getFloat(KEY_LAST_ZOOM, 13.5f).toDouble()

        mapView.controller.setCenter(GeoPoint(lat, lon))
        mapView.controller.setZoom(zoom)
        return true
    }

    private fun fitAll(points: List<GeoPoint>) {
        if (points.isEmpty()) return
        if (points.size == 1) {
            mapView.controller.animateTo(points.first())
            mapView.controller.setZoom(15.5)
            return
        }

        val latNorth = points.maxOf { it.latitude }
        val latSouth = points.minOf { it.latitude }
        val lonEast = points.maxOf { it.longitude }
        val lonWest = points.minOf { it.longitude }

        val box = BoundingBox(latNorth, lonEast, latSouth, lonWest)
        mapView.post {
            mapView.zoomToBoundingBox(box, true, dpToPx(40))
        }
    }

    private fun showCurrentLocationOnMap() {
        val hasFine = ContextCompat.checkSelfPermission(
            this, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(
            this, Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasFine && !hasCoarse) return

        LocationServices.getFusedLocationProviderClient(this)
            .lastLocation
            .addOnSuccessListener { location ->
                if (location == null) return@addOnSuccessListener
                val point = GeoPoint(location.latitude, location.longitude)
                val dot = Marker(mapView).apply {
                    position = point
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                    title = "Tu ubicación"
                    subDescription = "lat=${"%.5f".format(point.latitude)}, lon=${"%.5f".format(point.longitude)}"
                }
                dot.icon = ContextCompat.getDrawable(this@GeoAreasActivity, android.R.drawable.ic_menu_mylocation)
                    ?.apply { setTint(Color.parseColor("#4FC3F7")) }
                mapView.overlays.add(dot)
                mapView.invalidate()
            }
    }

    private fun confirmClearTrack() {
        MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_GeoReminder_KeepDialog)
            .setMessage(getString(R.string.clear_track_confirm))
            .setNegativeButton(R.string.cancel_action, null)
            .setPositiveButton(R.string.clear_track_action) { _, _ ->
                repository.clearLocationTrackPoints()
                renderGeofenceAreas()
            }
            .show()
    }

    private fun configureOsmdroid() {
        val prefs = PreferenceManager.getDefaultSharedPreferences(this)
        Configuration.getInstance().load(this, prefs)
        // Use app-internal cache: always writable, no storage permission needed
        Configuration.getInstance().osmdroidBasePath = cacheDir
        Configuration.getInstance().osmdroidTileCache = java.io.File(cacheDir, "osmdroid")
        Configuration.getInstance().userAgentValue = "GeoReminder/1.0 (Android)"
    }

    private fun dpToPx(dp: Int): Int {
        return (dp * resources.displayMetrics.density).toInt()
    }

    companion object {
        private const val PREFS_NAME = "geo_areas_viewport"
        private const val KEY_LAST_LAT = "last_lat"
        private const val KEY_LAST_LON = "last_lon"
        private const val KEY_LAST_ZOOM = "last_zoom"

        private const val DEFAULT_LATITUDE = 40.4168
        private const val DEFAULT_LONGITUDE = -3.7038
    }
}
