package com.example.georeminder

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.preference.PreferenceManager
import android.text.SpannableString
import android.text.Spanned
import android.text.style.AbsoluteSizeSpan
import android.text.style.ForegroundColorSpan
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import android.location.LocationManager
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.example.georeminder.data.ReminderRepository
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONArray
import org.json.JSONObject
import org.osmdroid.config.Configuration
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Overlay
import org.osmdroid.views.overlay.Polygon
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors

class CreateNoteActivity : AppCompatActivity() {
    private lateinit var repository: ReminderRepository

    private lateinit var etTitle: EditText
    private lateinit var etBody: EditText
    private lateinit var etPlaceSearch: EditText
    private lateinit var btnSearchPlace: ImageButton
    private lateinit var btnCenterMap: ImageButton
    private lateinit var progressLocation: android.widget.ProgressBar
    private lateinit var btnActionColor: ImageButton
    private lateinit var btnActionRadius: ImageButton
    private lateinit var btnActionRepeats: ImageButton
    private lateinit var btnActionAlert: ImageButton
    private lateinit var btnActionSave: ImageButton
    private lateinit var tvSettingsSummary: TextView
    private lateinit var tvDisabledWarning: TextView
    private lateinit var rootCreate: View
    private lateinit var scrollCreate: androidx.core.widget.NestedScrollView
    private lateinit var rootOuter: View
    private lateinit var cardMap: com.google.android.material.card.MaterialCardView
    private lateinit var cardActions: com.google.android.material.card.MaterialCardView
    private lateinit var actionsContent: android.widget.LinearLayout
    private lateinit var dragHandle: View
    private lateinit var tvDragHint: TextView
    private lateinit var mapView: MapView
    private var navBarInset: Int = 0

    private var selectedPoint = GeoPoint(DEFAULT_LATITUDE, DEFAULT_LONGITUDE)
    private var radiusMeters = DEFAULT_RADIUS
    private var repeatCount = 1
    private var alertMode = ALERT_MODE_BOTH
    private var vibrationStrength = VIBRATION_LOW
    private var currentColorHex = COLOR_NONE
    private var editingNoteId: Long? = null
    private var editingNoteWasDisabled = false
    private var lastAutoTitle: String? = null
    private val pendingPermissionGuidance = ArrayDeque<PermissionGuidanceType>()
    private var awaitingSettingsReturn = false

    private enum class PermissionGuidanceType {
        NOTIFICATIONS,
        LOCATION_PERMISSION,
        LOCATION_SERVICES,
        BACKGROUND_LOCATION
    }

    private enum class PanelState { MINIMAL, MAP, FULL }
    private var currentState = PanelState.MINIMAL

    private var marker: Marker? = null
    private var circle: Polygon? = null
    private val existingAreaOverlays = mutableListOf<Overlay>()

    private val networkExecutor = Executors.newSingleThreadExecutor()

    private val locationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { granted ->
        val hasFine = granted[Manifest.permission.ACCESS_FINE_LOCATION] == true
        val hasCoarse = granted[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (hasFine || hasCoarse) {
            centerOnCurrentLocation()
        } else {
            Toast.makeText(this, R.string.location_permission_denied, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        configureOsmdroid(this)
        setContentView(R.layout.activity_create_note)

        repository = ReminderRepository(this)
        restoreDefaultSelectionFromLastUsed()

        bindViews()
        loadEditModeIfNeeded()
        setupMap()
        setupActions()
        renderExistingAreas()
        renderSelection()
    }

    override fun onResume() {
        super.onResume()
        mapView.onResume()
        if (awaitingSettingsReturn) {
            awaitingSettingsReturn = false
            showNextPermissionGuidanceDialogOrFinish()
        }
    }

    override fun onPause() {
        mapView.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        networkExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun bindViews() {
        etTitle = findViewById(R.id.etTitle)
        etBody = findViewById(R.id.etBody)
        etPlaceSearch = findViewById(R.id.etPlaceSearch)
        btnSearchPlace = findViewById(R.id.btnSearchPlace)
        btnCenterMap = findViewById(R.id.btnCenterMap)
        progressLocation = findViewById(R.id.progressLocation)
        btnActionColor = findViewById(R.id.btnActionColor)
        btnActionRadius = findViewById(R.id.btnActionRadius)
        btnActionRepeats = findViewById(R.id.btnActionRepeats)
        btnActionAlert = findViewById(R.id.btnActionAlert)
        btnActionSave = findViewById(R.id.btnActionSave)
        tvSettingsSummary = findViewById(R.id.tvSettingsSummary)
        tvDisabledWarning = findViewById(R.id.tvDisabledWarning)
        rootCreate = findViewById(R.id.rootCreate)
        scrollCreate = findViewById(R.id.scrollCreate)
        rootOuter = findViewById(R.id.rootOuter)
        cardMap = findViewById(R.id.cardMap)
        cardActions = findViewById(R.id.cardActions)
        actionsContent = findViewById(R.id.actionsContent)
        dragHandle = findViewById(R.id.dragHandle)
        tvDragHint = findViewById(R.id.tvDragHint)
        mapView = findViewById(R.id.mapView)

        applySystemInsets()
        initPanelState()
        setupPanelGesture()
    }

    private fun restoreDefaultSelectionFromLastUsed() {
        repository.getLastMapSelection()?.let { last ->
            selectedPoint = GeoPoint(last.latitude, last.longitude)
            radiusMeters = last.radiusMeters
        }
    }

    private fun loadEditModeIfNeeded() {
        val noteId = intent.getLongExtra(EXTRA_NOTE_ID, -1L).takeIf { it > 0 } ?: return
        val note = repository.getReminderById(noteId) ?: return

        editingNoteId = note.id
        etTitle.setText(note.title)
        etBody.setText(note.content)
        selectedPoint = GeoPoint(note.latitude, note.longitude)
        radiusMeters = note.radiusMeters
        currentColorHex = note.colorHex
        repeatCount = note.repeatCount
        alertMode = note.alertMode
        vibrationStrength = note.vibrationStrength
        editingNoteWasDisabled = !note.isEnabled

        btnActionSave.contentDescription = getString(R.string.update_note)
        refreshDisabledSaveState()
        currentState = PanelState.FULL
        applyState(animate = false)
    }

    private fun updateSettingsSummary() {
        val color = COLOR_OPTIONS.firstOrNull { it.hex == currentColorHex }?.label ?: "Sin color"
        val alert = when (alertMode) {
            ALERT_MODE_SOUND -> "Sonido"
            ALERT_MODE_VIBRATION -> "Vibracion"
            else -> "Sonido + vibracion"
        }
        val vibration = if (vibrationStrength == VIBRATION_HIGH) "Mayor" else "Menor"

        tvSettingsSummary.text = getString(
            R.string.note_settings_summary,
            color,
            radiusMeters.toInt(),
            repeatCount,
            alert,
            vibration
        )

        applyEditorBackgroundColor()
    }

    private fun applyEditorBackgroundColor() {
        val bgColor = if (currentColorHex == COLOR_NONE) {
            ContextCompat.getColor(this, R.color.bg_primary)
        } else {
            Color.parseColor(currentColorHex)
        }
        rootCreate.setBackgroundColor(bgColor)
        scrollCreate.setBackgroundColor(bgColor)
    }

    private fun applySystemInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(rootOuter) { _, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val navBars = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            navBarInset = navBars.bottom
            rootCreate.setPadding(
                dpToPx(12),
                systemBars.top + dpToPx(20),
                dpToPx(12),
                dpToPx(8)
            )
            // rootOuter solo gestiona el IME; la nav bar se absorbe en actionsContent
            rootOuter.setPadding(0, 0, 0, if (ime.bottom > navBars.bottom) ime.bottom else 0)
            // Aplicar inset de nav bar al contenido de la carta (llega al borde físico)
            actionsContent.setPadding(
                actionsContent.paddingLeft,
                actionsContent.paddingTop,
                actionsContent.paddingRight,
                dpToPx(8) + navBarInset
            )
            insets
        }
    }

    private fun dpToPx(dp: Int): Int {
        val density = resources.displayMetrics.density
        return (dp * density).toInt()
    }

    private fun initPanelState() {
        applyState(animate = false)
    }

    private fun setupPanelGesture() {
        val threshold = dpToPx(SWIPE_THRESHOLD_DP).toFloat()
        var downY = 0f
        dragHandle.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    downY = event.rawY
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val diff = event.rawY - downY
                    when {
                        diff < -threshold -> advanceState()
                        diff >  threshold -> retreatState()
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> true
                MotionEvent.ACTION_MOVE   -> true
                else -> false
            }
        }
    }

    private fun advanceState() {
        currentState = when (currentState) {
            PanelState.MINIMAL -> PanelState.MAP
            PanelState.MAP     -> PanelState.FULL
            PanelState.FULL    -> PanelState.FULL
        }
        applyState(animate = true)
    }

    private fun retreatState() {
        currentState = when (currentState) {
            PanelState.FULL    -> PanelState.MAP
            PanelState.MAP     -> PanelState.MINIMAL
            PanelState.MINIMAL -> PanelState.MINIMAL
        }
        applyState(animate = true)
    }

    private fun ensureMapVisible() {
        if (currentState == PanelState.MINIMAL) {
            currentState = PanelState.MAP
            applyState(animate = true)
        }
    }

    private fun applyState(animate: Boolean) {
        val showMap     = currentState != PanelState.MINIMAL
        val showActions = currentState == PanelState.FULL

        if (showMap && cardMap.visibility != View.VISIBLE) {
            if (animate) expandView(cardMap, dpToPx(MAP_HEIGHT_DP))
            else {
                val lp = cardMap.layoutParams; lp.height = dpToPx(MAP_HEIGHT_DP); cardMap.layoutParams = lp
                cardMap.visibility = View.VISIBLE
            }
        } else if (!showMap && cardMap.visibility != View.GONE) {
            if (animate) collapseView(cardMap, dpToPx(MAP_HEIGHT_DP))
            else cardMap.visibility = View.GONE
        }

        if (showActions && cardActions.visibility != View.VISIBLE) {
            if (animate) { fadeIn(cardActions); fadeIn(tvSettingsSummary) }
            else { cardActions.visibility = View.VISIBLE; tvSettingsSummary.visibility = View.VISIBLE }
            refreshDisabledSaveState()
        } else if (!showActions && cardActions.visibility != View.GONE) {
            if (animate) {
                fadeOut(cardActions)
                fadeOut(tvSettingsSummary)
                if (tvDisabledWarning.visibility == View.VISIBLE) fadeOut(tvDisabledWarning)
            } else {
                cardActions.visibility = View.GONE
                tvSettingsSummary.visibility = View.GONE
                tvDisabledWarning.visibility = View.GONE
            }
        }

        updateDragHint()

        // Pintar el fondo de rootOuter con el mismo color que la carta de acciones
        // para que el área de la navigation bar sea visualmente continua con la carta.
        val surfaceColor = ContextCompat.getColor(this, if (showActions) R.color.bg_surface else R.color.bg_primary)
        rootOuter.setBackgroundColor(surfaceColor)
        window.navigationBarColor = surfaceColor
    }

    private fun updateDragHint() {
        tvDragHint.text = when (currentState) {
            PanelState.MINIMAL -> "\u25b2"
            PanelState.MAP     -> "\u25b2  \u25bc"
            PanelState.FULL    -> "\u25bc"
        }
    }

    private fun expandView(view: View, targetHeight: Int) {
        val lp = view.layoutParams; lp.height = 0; view.layoutParams = lp
        view.visibility = View.VISIBLE
        ValueAnimator.ofInt(0, targetHeight).apply {
            duration = ANIM_DURATION_MS
            addUpdateListener {
                view.layoutParams.height = it.animatedValue as Int
                view.requestLayout()
            }
            start()
        }
    }

    private fun collapseView(view: View, fallbackHeight: Int) {
        val startH = view.layoutParams.height.takeIf { it > 0 } ?: fallbackHeight
        ValueAnimator.ofInt(startH, 0).apply {
            duration = ANIM_DURATION_MS
            addUpdateListener {
                view.layoutParams.height = it.animatedValue as Int
                view.requestLayout()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    view.visibility = View.GONE
                    val lp2 = view.layoutParams; lp2.height = fallbackHeight; view.layoutParams = lp2
                }
            })
            start()
        }
    }

    private fun fadeIn(view: View) {
        view.alpha = 0f
        view.visibility = View.VISIBLE
        view.animate().alpha(1f).setDuration(ANIM_DURATION_MS).start()
    }

    private fun fadeOut(view: View) {
        view.animate().alpha(0f).setDuration(ANIM_DURATION_MS).withEndAction {
            view.visibility = View.GONE
        }.start()
    }

    private fun setupMap() {
        mapView.setTileSource(MapTiles.OSM_MAPNIK)
        mapView.setMultiTouchControls(true)
        mapView.controller.setZoom(15.5)
        mapView.controller.setCenter(selectedPoint)

        val eventsOverlay = MapEventsOverlay(object : MapEventsReceiver {
            override fun singleTapConfirmedHelper(p: GeoPoint?): Boolean = false

            override fun longPressHelper(p: GeoPoint?): Boolean {
                if (p == null) return false
                selectedPoint = p
                renderSelection()
                reverseGeocodeAndSuggestTitle(p)
                return true
            }
        })
        mapView.overlays.add(eventsOverlay)
    }

    private fun setupActions() {
        updateSettingsSummary()
        refreshDisabledSaveState()

        btnSearchPlace.setOnClickListener {
            ensureMapVisible()
            hideKeyboard()
            searchPlaceAndCenter(etPlaceSearch.text.toString())
        }

        btnCenterMap.setOnClickListener {
            ensureMapVisible()
            requestLocationAndCenter()
        }

        btnActionColor.setOnClickListener { showColorDialog() }
        btnActionRadius.setOnClickListener { showRadiusDialog() }
        btnActionRepeats.setOnClickListener { showRepeatsDialog() }
        btnActionAlert.setOnClickListener { showAlertDialog() }
        btnActionSave.setOnClickListener { saveNote() }

        etPlaceSearch.setOnEditorActionListener { _, actionId, event ->
            val isSearchAction = actionId == EditorInfo.IME_ACTION_SEARCH
            val isEnter = event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
            if (isSearchAction || isEnter) {
                hideKeyboard()
                searchPlaceAndCenter(etPlaceSearch.text.toString())
                true
            } else {
                false
            }
        }
    }

    private fun showColorDialog() {
        val labels = buildColorCircles()
        val currentIndex = COLOR_OPTIONS.indexOfFirst { it.hex == currentColorHex }.coerceAtLeast(0)

        MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_GeoReminder_KeepDialog)
            .setTitle(R.string.pick_color_title)
            .setSingleChoiceItems(labels, currentIndex) { dialog, which ->
                currentColorHex = COLOR_OPTIONS[which].hex
                updateSettingsSummary()
                dialog.dismiss()
            }
            .show()
    }

    private fun buildColorCircles(): Array<CharSequence> {
        return COLOR_OPTIONS.map { option ->
            val symbol = if (option.hex == COLOR_NONE) "◯" else "⬤"
            val color = if (option.hex == COLOR_NONE) "#9AA0A6" else option.hex
            SpannableString(symbol).apply {
                setSpan(
                    AbsoluteSizeSpan(26, true),
                    0,
                    length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                setSpan(
                    ForegroundColorSpan(Color.parseColor(color)),
                    0,
                    length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
        }.toTypedArray()
    }

    private fun showRadiusDialog() {
        val values = intArrayOf(80, 100, 150, 200, 300, 500, 800, 1200)
        val labels = values.map { "$it m" }.toTypedArray()
        val currentIndex = values.indexOfFirst { it == radiusMeters.toInt() }.let { if (it == -1) 2 else it }

        MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_GeoReminder_KeepDialog)
            .setTitle(R.string.pick_radius_title)
            .setSingleChoiceItems(labels, currentIndex) { dialog, which ->
                radiusMeters = values[which].toFloat()
                renderSelection()
                updateSettingsSummary()
                dialog.dismiss()
            }
            .show()
    }

    private fun showRepeatsDialog() {
        val values = intArrayOf(1, 2, 3, 4, 5)
        val labels = values.map { getString(R.string.repeats_item, it) }.toTypedArray()
        val currentIndex = values.indexOfFirst { it == repeatCount }.coerceAtLeast(0)

        MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_GeoReminder_KeepDialog)
            .setTitle(R.string.pick_repeats_title)
            .setSingleChoiceItems(labels, currentIndex) { dialog, which ->
                repeatCount = values[which]
                updateSettingsSummary()
                dialog.dismiss()
            }
            .show()
    }

    private fun showAlertDialog() {
        val options = listOf(
            AlertChoice("Sonido", ALERT_MODE_SOUND, VIBRATION_LOW),
            AlertChoice("Vibracion menor", ALERT_MODE_VIBRATION, VIBRATION_LOW),
            AlertChoice("Vibracion mayor", ALERT_MODE_VIBRATION, VIBRATION_HIGH),
            AlertChoice("Sonido + vibracion menor", ALERT_MODE_BOTH, VIBRATION_LOW),
            AlertChoice("Sonido + vibracion mayor", ALERT_MODE_BOTH, VIBRATION_HIGH)
        )
        val labels = options.map { it.label }.toTypedArray()
        val currentIndex = options.indexOfFirst {
            it.mode == alertMode && it.vibration == vibrationStrength
        }.let { if (it == -1) 0 else it }

        MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_GeoReminder_KeepDialog)
            .setTitle(R.string.pick_alert_type_title)
            .setSingleChoiceItems(labels, currentIndex) { dialog, which ->
                alertMode = options[which].mode
                vibrationStrength = options[which].vibration
                updateSettingsSummary()
                dialog.dismiss()
            }
            .show()
    }

    private fun requestLocationAndCenter() {
        val hasFine = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        val hasCoarse = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        if (hasFine || hasCoarse) {
            centerOnCurrentLocation()
            return
        }

        locationPermissionLauncher.launch(
            arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
            )
        )
    }

    private fun centerOnCurrentLocation() {
        val fusedClient = LocationServices.getFusedLocationProviderClient(this)

        if (
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED
        ) {
            Toast.makeText(this, R.string.location_permission_denied, Toast.LENGTH_SHORT).show()
            return
        }

        btnCenterMap.isEnabled = false
        btnCenterMap.visibility = android.view.View.INVISIBLE
        progressLocation.visibility = android.view.View.VISIBLE

        fusedClient.getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, null)
            .addOnSuccessListener { location ->
                btnCenterMap.isEnabled = true
                btnCenterMap.visibility = android.view.View.VISIBLE
                progressLocation.visibility = android.view.View.GONE
                if (location == null) {
                    Toast.makeText(this, R.string.location_unavailable, Toast.LENGTH_SHORT).show()
                    return@addOnSuccessListener
                }

                selectedPoint = GeoPoint(location.latitude, location.longitude)
                mapView.controller.animateTo(selectedPoint)
                renderSelection()
                reverseGeocodeAndSuggestTitle(selectedPoint)
                repository.setLastMapSelection(selectedPoint.latitude, selectedPoint.longitude, radiusMeters)
            }
            .addOnFailureListener {
                btnCenterMap.isEnabled = true
                btnCenterMap.visibility = android.view.View.VISIBLE
                progressLocation.visibility = android.view.View.GONE
                btnCenterMap.alpha = 1f
                Toast.makeText(this, R.string.location_unavailable, Toast.LENGTH_SHORT).show()
            }
    }

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        currentFocus?.let { imm.hideSoftInputFromWindow(it.windowToken, 0) }
    }

    private fun searchPlaceAndCenter(query: String) {
        val q = query.trim()
        if (q.isBlank()) return

        networkExecutor.execute {
            val result = try {
                val encoded = URLEncoder.encode(q, "UTF-8")
                val url = "https://nominatim.openstreetmap.org/search?q=$encoded&format=json&limit=1"
                val body = fetchUrl(url)
                val array = JSONArray(body)
                if (array.length() == 0) null else array.getJSONObject(0)
            } catch (_: Exception) {
                null
            }

            runOnUiThread {
                if (result == null) {
                    Toast.makeText(this, R.string.place_not_found, Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }

                val lat = result.optString("lat").toDoubleOrNull()
                val lon = result.optString("lon").toDoubleOrNull()
                if (lat == null || lon == null) {
                    Toast.makeText(this, R.string.place_not_found, Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }

                selectedPoint = GeoPoint(lat, lon)
                mapView.controller.animateTo(selectedPoint)
                renderSelection()

                val displayName = result.optString("display_name", "")
                suggestTitleFromPlace(displayName)
                repository.setLastMapSelection(selectedPoint.latitude, selectedPoint.longitude, radiusMeters)
            }
        }
    }

    private fun reverseGeocodeAndSuggestTitle(point: GeoPoint) {
        networkExecutor.execute {
            val displayName = try {
                val url = "https://nominatim.openstreetmap.org/reverse?format=jsonv2&lat=${point.latitude}&lon=${point.longitude}"
                val body = fetchUrl(url)
                JSONObject(body).optString("display_name", "")
            } catch (_: Exception) {
                ""
            }

            runOnUiThread {
                if (displayName.isNotBlank()) {
                    suggestTitleFromPlace(displayName)
                }
            }
        }
    }

    private fun suggestTitleFromPlace(displayName: String) {
        val clean = displayName.substringBefore(',').trim().ifBlank { displayName.trim() }
        if (clean.isBlank()) return

        val current = etTitle.text?.toString()?.trim().orEmpty()
        if (current.isBlank() || current == lastAutoTitle) {
            etTitle.setText(clean)
            lastAutoTitle = clean
        }
    }

    private fun fetchUrl(url: String): String {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 12000
            readTimeout = 12000
            setRequestProperty("User-Agent", packageName)
        }

        connection.inputStream.bufferedReader().use { reader ->
            return reader.readText()
        }
    }

    private fun renderExistingAreas() {
        existingAreaOverlays.forEach { mapView.overlays.remove(it) }
        existingAreaOverlays.clear()

        repository.getAllReminders()
            .filter { it.id != editingNoteId }
            .forEach { note ->
                val center = GeoPoint(note.latitude, note.longitude)
                val fillColor = if (note.isEnabled) 0x2200C853.toInt() else 0x22FF1744.toInt()
                val strokeColor = if (note.isEnabled) 0x8800C853.toInt() else 0x88FF1744.toInt()
                val area = Polygon(mapView).apply {
                    points = Polygon.pointsAsCircle(center, note.radiusMeters.toDouble())
                    fillPaint.color = fillColor
                    outlinePaint.color = strokeColor
                    outlinePaint.strokeWidth = 1.5f
                }
                val m = Marker(mapView).apply {
                    position = center
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                    title = note.title
                    subDescription = "Radio ${note.radiusMeters.toInt()} m · ${if (note.isEnabled) "✅ activa" else "⛔ desactivada"}"
                    alpha = 0.7f
                }
                mapView.overlays.add(0, area)
                mapView.overlays.add(1, m)
                existingAreaOverlays.add(area)
                existingAreaOverlays.add(m)
            }
        mapView.invalidate()
    }

    private fun renderSelection() {
        updateSettingsSummary()

        if (marker == null) {
            marker = Marker(mapView).apply {
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                title = getString(R.string.map_selected_point)
            }
            mapView.overlays.add(marker)
        }

        marker?.position = selectedPoint

        circle?.let { mapView.overlays.remove(it) }
        circle = Polygon(mapView).apply {
            points = Polygon.pointsAsCircle(selectedPoint, radiusMeters.toDouble())
            fillPaint.color = 0x2251A8FF
            outlinePaint.color = 0xCC1E88E5.toInt()
            outlinePaint.strokeWidth = 3f
        }
        mapView.overlays.add(circle)

        mapView.invalidate()
    }

    private fun saveNote() {
        val title = etTitle.text.toString().trim()
        val body = etBody.text.toString().trim()

        if (title.isBlank()) {
            Toast.makeText(this, R.string.invalid_note_title, Toast.LENGTH_SHORT).show()
            return
        }

        val note = if (editingNoteId == null) {
            repository.addReminder(
                title = title,
                content = body,
                latitude = selectedPoint.latitude,
                longitude = selectedPoint.longitude,
                radiusMeters = radiusMeters,
                colorHex = currentColorHex,
                repeatCount = repeatCount,
                alertMode = alertMode,
                vibrationStrength = vibrationStrength
            ).also {
                GeofenceScheduler.register(this, it)
            }
        } else {
            val updated = repository.updateReminder(
                noteId = editingNoteId ?: return,
                title = title,
                content = body,
                latitude = selectedPoint.latitude,
                longitude = selectedPoint.longitude,
                radiusMeters = radiusMeters,
                colorHex = currentColorHex,
                repeatCount = repeatCount,
                alertMode = alertMode,
                vibrationStrength = vibrationStrength
            ) ?: return

            val finalNote = if (editingNoteWasDisabled) {
                repository.setReminderEnabled(updated.id, true) ?: updated
            } else {
                updated
            }

            GeofenceScheduler.reregister(this, finalNote)
            editingNoteWasDisabled = false
            refreshDisabledSaveState()
            finalNote
        }

        repository.setLastMapSelection(note.latitude, note.longitude, note.radiusMeters)
        startPermissionGuidanceFlow()
    }

    private fun refreshDisabledSaveState() {
        if (editingNoteId == null || !editingNoteWasDisabled) {
            tvDisabledWarning.visibility = View.GONE
            btnActionSave.alpha = 1f
            btnActionSave.imageTintList = ColorStateList.valueOf(ACTIVE_BUTTON_TINT)
            return
        }

        tvDisabledWarning.text = getString(R.string.note_disabled_warning)
        tvDisabledWarning.visibility = View.VISIBLE
        btnActionSave.alpha = 0.65f
        btnActionSave.imageTintList = ColorStateList.valueOf(INACTIVE_SAVE_TINT)
    }

    private fun completeSaveAndExit() {
        setResult(RESULT_OK)
        finish()
    }

    private fun startPermissionGuidanceFlow() {
        pendingPermissionGuidance.clear()
        pendingPermissionGuidance.addAll(
            listOf(
                PermissionGuidanceType.NOTIFICATIONS,
                PermissionGuidanceType.LOCATION_PERMISSION,
                PermissionGuidanceType.LOCATION_SERVICES,
                PermissionGuidanceType.BACKGROUND_LOCATION
            )
        )
        showNextPermissionGuidanceDialogOrFinish()
    }

    private fun showNextPermissionGuidanceDialogOrFinish() {
        while (pendingPermissionGuidance.isNotEmpty()) {
            val next = pendingPermissionGuidance.removeFirst()
            if (!shouldShowGuidance(next)) {
                continue
            }
            showGuidanceDialog(next)
            return
        }
        completeSaveAndExit()
    }

    private fun shouldShowGuidance(type: PermissionGuidanceType): Boolean {
        when (type) {
            PermissionGuidanceType.NOTIFICATIONS -> {
                if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU) {
                    return false
                }
                return ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            }

            PermissionGuidanceType.LOCATION_PERMISSION -> {
                val hasFine = ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.ACCESS_FINE_LOCATION
                ) == PackageManager.PERMISSION_GRANTED
                val hasCoarse = ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                ) == PackageManager.PERMISSION_GRANTED
                return !hasFine && !hasCoarse
            }

            PermissionGuidanceType.LOCATION_SERVICES -> {
                return !isLocationServicesEnabled()
            }

            PermissionGuidanceType.BACKGROUND_LOCATION -> {
                if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q) {
                    return false
                }
                val hasFine = ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.ACCESS_FINE_LOCATION
                ) == PackageManager.PERMISSION_GRANTED
                val hasBackground = ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.ACCESS_BACKGROUND_LOCATION
                ) == PackageManager.PERMISSION_GRANTED
                return hasFine && !hasBackground
            }
        }
    }

    private fun showGuidanceDialog(type: PermissionGuidanceType) {
        val (titleRes, messageRes) = when (type) {
            PermissionGuidanceType.NOTIFICATIONS -> {
                R.string.permission_help_notifications_title to R.string.permission_help_notifications_message
            }

            PermissionGuidanceType.LOCATION_PERMISSION -> {
                R.string.permission_help_location_title to R.string.permission_help_location_message
            }

            PermissionGuidanceType.LOCATION_SERVICES -> {
                R.string.permission_help_location_services_title to R.string.permission_help_location_services_message
            }

            PermissionGuidanceType.BACKGROUND_LOCATION -> {
                R.string.permission_help_background_title to R.string.permission_help_background_message
            }
        }

        MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_GeoReminder_KeepDialog)
            .setTitle(titleRes)
            .setMessage(messageRes)
            .setNegativeButton(R.string.cancel_action) { _, _ ->
                showNextPermissionGuidanceDialogOrFinish()
            }
            .setPositiveButton(R.string.open_settings_action) { _, _ ->
                openSettingsForGuidance(type)
                awaitingSettingsReturn = true
            }
            .setOnCancelListener {
                showNextPermissionGuidanceDialogOrFinish()
            }
            .show()
    }

    private fun openSettingsForGuidance(type: PermissionGuidanceType) {
        when (type) {
            PermissionGuidanceType.NOTIFICATIONS -> {
                val intent = Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                    putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, packageName)
                }
                runCatching { startActivity(intent) }
                    .onFailure { openAppDetailsSettings() }
            }

            PermissionGuidanceType.LOCATION_PERMISSION,
            PermissionGuidanceType.BACKGROUND_LOCATION -> openAppDetailsSettings()

            PermissionGuidanceType.LOCATION_SERVICES -> {
                startActivity(Intent(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS))
            }
        }
    }

    private fun openAppDetailsSettings() {
        val intent = Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:$packageName")
        }
        startActivity(intent)
    }

    private fun isLocationServicesEnabled(): Boolean {
        val locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        return if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            locationManager.isLocationEnabled
        } else {
            @Suppress("DEPRECATION")
            locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER) ||
                locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
        }
    }

    private fun configureOsmdroid(context: Context) {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        Configuration.getInstance().load(context, prefs)
        // Use app-internal cache: always writable, no storage permission needed
        Configuration.getInstance().osmdroidBasePath = context.cacheDir
        Configuration.getInstance().osmdroidTileCache = java.io.File(context.cacheDir, "osmdroid")
        Configuration.getInstance().userAgentValue = "GeoReminder/1.0 (Android)"
    }

    companion object {
        const val EXTRA_NOTE_ID = "extra_note_id"

        private const val DEFAULT_LATITUDE = 40.4168
        private const val DEFAULT_LONGITUDE = -3.7038
        private const val DEFAULT_RADIUS = 150f
        private const val ALERT_MODE_SOUND = "sound"
        private const val ALERT_MODE_VIBRATION = "vibration"
        private const val ALERT_MODE_BOTH = "both"
        private const val VIBRATION_LOW = "low"
        private const val VIBRATION_HIGH = "high"
        private const val COLOR_NONE = "NONE"
        private const val MAP_HEIGHT_DP = 240
        private const val ANIM_DURATION_MS = 260L
        private const val SWIPE_THRESHOLD_DP = 50
        private val ACTIVE_BUTTON_TINT = Color.parseColor("#8AB4F8")
        private val INACTIVE_SAVE_TINT = Color.parseColor("#F6C344")

        private val COLOR_OPTIONS = listOf(
            ColorOption("Sin color", COLOR_NONE),
            ColorOption("Verde", "#0E6655"),
            ColorOption("Morado", "#6D1B7B"),
            ColorOption("Naranja", "#8D5600"),
            ColorOption("Azul", "#1E3A8A"),
            ColorOption("Marron", "#5D4037"),
            ColorOption("Gris", "#37474F")
        )
    }
}

data class ColorOption(
    val label: String,
    val hex: String
)

data class AlertChoice(
    val label: String,
    val mode: String,
    val vibration: String
)
