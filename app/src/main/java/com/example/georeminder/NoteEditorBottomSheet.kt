package com.example.georeminder

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.SpannableString
import android.text.Spanned
import android.text.style.AbsoluteSizeSpan
import android.text.style.ForegroundColorSpan
import android.os.Build
import android.os.Bundle
import android.preference.PreferenceManager
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.example.georeminder.data.ReminderRepository
import com.example.georeminder.model.ReminderNote
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.chip.Chip
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import org.json.JSONArray
import org.osmdroid.config.Configuration as OsmdroidConfiguration
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polygon
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors

class NoteEditorBottomSheet : BottomSheetDialogFragment() {
    private lateinit var repository: ReminderRepository
    private lateinit var etPlaceSearch: TextInputEditText
    private lateinit var etBody: TextInputEditText
    private lateinit var btnCurrentLocation: MaterialButton
    private lateinit var btnSave: MaterialButton
    private lateinit var btnAdvanced: MaterialButton
    private lateinit var mapContainer: MaterialCardView
    private lateinit var tilBody: TextInputLayout
    private lateinit var rowActions: View
    private lateinit var sectionAdvanced: View
    private lateinit var bottomFillSpacer: View
    private lateinit var mapView: MapView
    private lateinit var chipColor: Chip
    private lateinit var chipRadius: Chip
    private lateinit var chipRepeats: Chip
    private lateinit var chipAlert: Chip
    private lateinit var chipDisabledWarning: Chip
    private lateinit var sectionHistory: View
    private lateinit var tvHistoryList: android.widget.TextView

    private val networkExecutor = Executors.newSingleThreadExecutor()
    private var sheetBehavior: BottomSheetBehavior<*>? = null
    private var marker: Marker? = null
    private var circle: Polygon? = null
    private var selectedPoint = GeoPoint(DEFAULT_LATITUDE, DEFAULT_LONGITUDE)
    private var radiusMeters = DEFAULT_RADIUS
    private var repeatCount = 1
    private var alertMode = ALERT_MODE_BOTH
    private var vibrationStrength = VIBRATION_LOW
    private var currentColorHex = COLOR_NONE
    private var editingNoteId: Long? = null
    private var editingNoteWasDisabled = false
    private var locationSet = false

    var onSaved: ((Note) -> Unit)? = null

    private val locationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { granted ->
        val hasFine = granted[Manifest.permission.ACCESS_FINE_LOCATION] == true
        val hasCoarse = granted[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (hasFine || hasCoarse) {
            centerOnCurrentLocation()
        } else {
            Toast.makeText(requireContext(), R.string.location_permission_denied, Toast.LENGTH_SHORT).show()
        }
    }

    override fun getTheme(): Int = R.style.Theme_GeoReminder_BottomSheet

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val context = requireContext()
        repository = ReminderRepository(context)
        configureOsmdroid(context)
        repository.getLastMapSelection()?.let { last ->
            selectedPoint = GeoPoint(last.latitude, last.longitude)
            radiusMeters = last.radiusMeters
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.bottom_sheet_note_editor, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        bindViews(view)
        ensureLargeSheetBody()
        setupMap()
        setupActions()
        loadEditModeIfNeeded()
        if (locationSet) {
            renderSelection()
            updateContentVisibility(expand = false)
        }
    }

    override fun onStart() {
        super.onStart()
        val dialog = dialog ?: return
        val rootView = requireView()
        val sheetView = dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet) ?: return
        val sheetColor = ContextCompat.getColor(requireContext(), R.color.bg_surface_variant)

        rootView.setBackgroundColor(sheetColor)

        dialog.window?.let { win ->
            WindowCompat.setDecorFitsSystemWindows(win, false)
            win.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            win.navigationBarColor = sheetColor
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                win.isNavigationBarContrastEnforced = false
            }
            win.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN)
            win.setDimAmount(0f)
            win.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        }

        ViewCompat.setOnApplyWindowInsetsListener(rootView) { viewInsetsTarget, insets ->
            val navInsets = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
            val imeVisible = insets.isVisible(WindowInsetsCompat.Type.ime())

            viewInsetsTarget.setPadding(
                viewInsetsTarget.paddingLeft,
                viewInsetsTarget.paddingTop,
                viewInsetsTarget.paddingRight,
                navInsets.bottom
            )

            // Shrink the map when the keyboard is open so btnSave stays reachable.
            if (mapContainer.visibility == View.VISIBLE) {
                mapContainer.layoutParams = mapContainer.layoutParams.apply {
                    height = if (imeVisible) dpToPx(120) else dpToPx(220)
                }
            }

            insets
        }
        ViewCompat.requestApplyInsets(rootView)

        sheetView.layoutParams = sheetView.layoutParams.apply {
            height = ViewGroup.LayoutParams.WRAP_CONTENT
        }

        val corner = 24f * resources.displayMetrics.density
        sheetView.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(sheetColor)
            cornerRadii = floatArrayOf(corner, corner, corner, corner, 0f, 0f, 0f, 0f)
        }
        sheetView.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height + dpToPx(200), corner)
            }
        }
        sheetView.clipToOutline = true

        sheetBehavior?.removeBottomSheetCallback(sheetCallback)
        sheetBehavior = BottomSheetBehavior.from(sheetView).also { behavior ->
            behavior.isFitToContents = false
            behavior.expandedOffset = dpToPx(64)
            behavior.halfExpandedRatio = 0.62f
            behavior.skipCollapsed = false
            behavior.isHideable = true
            behavior.isDraggable = true
            behavior.isGestureInsetBottomIgnored = true
            behavior.addBottomSheetCallback(sheetCallback)
            rootView.post {
                behavior.peekHeight = dpToPx(COLLAPSED_PEEK_DP)
                behavior.state = if (locationSet) BottomSheetBehavior.STATE_HALF_EXPANDED else BottomSheetBehavior.STATE_COLLAPSED
            }
        }
    }

    override fun onStop() {
        sheetBehavior?.removeBottomSheetCallback(sheetCallback)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        if (::mapView.isInitialized) {
            mapView.onResume()
        }
    }

    override fun onPause() {
        if (::mapView.isInitialized) {
            mapView.onPause()
        }
        super.onPause()
    }

    override fun onDestroyView() {
        networkExecutor.shutdownNow()
        if (::mapView.isInitialized) {
            mapView.onDetach()
        }
        super.onDestroyView()
    }

    private fun bindViews(view: View) {
        etPlaceSearch = view.findViewById(R.id.etPlaceSearch)
        etBody = view.findViewById(R.id.etBody)
        btnCurrentLocation = view.findViewById(R.id.btnCurrentLocation)
        btnSave = view.findViewById(R.id.btnSave)
        btnAdvanced = view.findViewById(R.id.btnAdvanced)
        mapContainer = view.findViewById(R.id.mapContainer)
        tilBody = view.findViewById(R.id.tilBody)
        rowActions = view.findViewById(R.id.rowActions)
        sectionAdvanced = view.findViewById(R.id.sectionAdvanced)
        bottomFillSpacer = view.findViewById(R.id.bottomFillSpacer)
        mapView = view.findViewById(R.id.mapView)
        chipColor = view.findViewById(R.id.chipColor)
        chipRadius = view.findViewById(R.id.chipRadius)
        chipRepeats = view.findViewById(R.id.chipRepeats)
        chipAlert = view.findViewById(R.id.chipAlert)
        chipDisabledWarning = view.findViewById(R.id.chipDisabledWarning)
        sectionHistory = view.findViewById(R.id.sectionHistory)
        tvHistoryList = view.findViewById(R.id.tvHistoryList)
    }

    private fun setupMap() {
        mapView.setTileSource(MapTiles.OSM_MAPNIK)
        mapView.setMultiTouchControls(true)
        mapView.controller.setZoom(15.5)
        mapView.controller.setCenter(selectedPoint)

        // Disable sheet dragging while the user touches the map so panning/zooming
        // doesn't fight with the bottom sheet gesture.
        mapView.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> sheetBehavior?.isDraggable = false
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> sheetBehavior?.isDraggable = true
            }
            false
        }
        mapView.overlays.add(MapEventsOverlay(object : MapEventsReceiver {
            override fun singleTapConfirmedHelper(p: GeoPoint?): Boolean = false

            override fun longPressHelper(p: GeoPoint?): Boolean {
                if (p == null) return false
                selectedPoint = p
                locationSet = true
                updateContentVisibility(expand = true)
                renderSelection()
                repository.setLastMapSelection(selectedPoint.latitude, selectedPoint.longitude, radiusMeters)
                return true
            }
        }))
    }

    private fun setupActions() {
        btnCurrentLocation.setOnClickListener {
            requestLocationAndCenter()
        }

        // When the user taps the search field in COLLAPSED state, move to HALF_EXPANDED
        // immediately (same result as the location button) so the card is fully visible
        // above the keyboard before it even opens.
        etPlaceSearch.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus && sheetBehavior?.state == BottomSheetBehavior.STATE_COLLAPSED) {
                sheetBehavior?.state = BottomSheetBehavior.STATE_HALF_EXPANDED
            }
        }

        btnAdvanced.setOnClickListener {
            sectionAdvanced.visibility = if (sectionAdvanced.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }

        chipColor.setOnClickListener { showColorDialog() }
        chipRadius.setOnClickListener { showRadiusDialog() }
        chipRepeats.setOnClickListener { showRepeatsDialog() }
        chipAlert.setOnClickListener { showAlertDialog() }
        updateChips()

        btnSave.setOnClickListener {
            saveNote()
        }

        etPlaceSearch.setOnEditorActionListener { _, actionId, event ->
            val isSearchAction = actionId == EditorInfo.IME_ACTION_SEARCH
            val isEnter = event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
            if (isSearchAction || isEnter) {
                hideKeyboard()
                searchPlaceAndCenter(etPlaceSearch.text?.toString().orEmpty())
                true
            } else {
                false
            }
        }
    }

    private fun loadEditModeIfNeeded() {
        val noteId = arguments?.getLong(ARG_NOTE_ID)?.takeIf { it > 0 } ?: return
        val note = repository.getReminderById(noteId) ?: return

        editingNoteId = note.id
        editingNoteWasDisabled = !note.isEnabled
        etPlaceSearch.setText(note.title)
        etBody.setText(note.content)
        selectedPoint = GeoPoint(note.latitude, note.longitude)
        radiusMeters = note.radiusMeters
        repeatCount = note.repeatCount
        alertMode = note.alertMode
        vibrationStrength = note.vibrationStrength
        currentColorHex = note.colorHex
        locationSet = true
        updateChips()
        if (editingNoteWasDisabled) chipDisabledWarning.visibility = View.VISIBLE

        // Notification history
        refreshHistorySection(note.id)
    }

    private fun refreshHistorySection(noteId: Long) {
        val history = repository.getNotificationHistory(noteId)
        if (history.isNotEmpty()) {
            sectionHistory.visibility = View.VISIBLE
            val now = System.currentTimeMillis()
            val maxRepeats = repeatCount.coerceAtLeast(1)
            val sentCount = repository.getNotificationDispatchCount(noteId)
            val remaining = (maxRepeats - sentCount).coerceAtLeast(0)
            val remainingLine = if (remaining == 0) {
                "Límite alcanzado ($sentCount/$maxRepeats disparos usados)"
            } else {
                "Quedan $remaining/$maxRepeats disparos"
            }
            tvHistoryList.text = buildString {
                appendLine(remainingLine)
                appendLine()
                append(history.reversed().mapIndexed { i, entry ->
                    val diff = now - entry.timestamp
                    val label = when {
                        diff < 60_000L              -> "ahora mismo"
                        diff < 3_600_000L           -> "hace ${diff / 60_000} min"
                        diff < 86_400_000L          -> "hace ${diff / 3_600_000} h"
                        diff / 86_400_000L == 1L    -> "ayer"
                        diff < 7 * 86_400_000L      -> "hace ${diff / 86_400_000} días"
                        else                        -> "hace ${diff / (7 * 86_400_000L)} sem"
                    }
                    val typeLabel = if (entry.isPassThrough) "🚶 has pasado por" else "📍 estás en"
                    "${history.size - i}. $label · $typeLabel"
                }.joinToString("\n"))
            }
        } else {
            sectionHistory.visibility = View.GONE
        }
    }

    private fun requestLocationAndCenter() {
        val context = requireContext()
        val hasFine = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(
            context,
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
        val context = requireContext()
        if (
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED
        ) {
            Toast.makeText(context, R.string.location_permission_denied, Toast.LENGTH_SHORT).show()
            return
        }

        btnCurrentLocation.isEnabled = false
        btnCurrentLocation.alpha = 0.5f

        LocationServices.getFusedLocationProviderClient(context)
            .getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, null)
            .addOnSuccessListener { location ->
                btnCurrentLocation.isEnabled = true
                btnCurrentLocation.alpha = 1f

                if (location == null) {
                    Toast.makeText(context, R.string.location_unavailable, Toast.LENGTH_SHORT).show()
                    return@addOnSuccessListener
                }

                selectedPoint = GeoPoint(location.latitude, location.longitude)
                locationSet = true
                updateContentVisibility(expand = true)
                mapView.controller.animateTo(selectedPoint)
                renderSelection()
                repository.setLastMapSelection(selectedPoint.latitude, selectedPoint.longitude, radiusMeters)
            }
            .addOnFailureListener {
                btnCurrentLocation.isEnabled = true
                btnCurrentLocation.alpha = 1f
                Toast.makeText(context, R.string.location_unavailable, Toast.LENGTH_SHORT).show()
            }
    }

    private fun searchPlaceAndCenter(query: String) {
        val trimmedQuery = query.trim()
        if (trimmedQuery.isBlank()) return
        // Capture context on main thread before launching background work
        val appContext = context?.applicationContext ?: return

        networkExecutor.execute {
            val results = try {
                val encoded = URLEncoder.encode(trimmedQuery, "UTF-8")
                val lat = selectedPoint.latitude
                val lon = selectedPoint.longitude
                // Photon (Komoot) — OSM-based, supports POIs, biased by proximity
                val url = "https://photon.komoot.io/api/?q=$encoded&lat=$lat&lon=$lon&limit=5&lang=default"
                val body = fetchUrl(url, appContext)
                val features = org.json.JSONObject(body).optJSONArray("features") ?: org.json.JSONArray()
                (0 until features.length()).mapNotNull { i ->
                    val feat = features.getJSONObject(i)
                    val coords = feat.optJSONObject("geometry")?.optJSONArray("coordinates") ?: return@mapNotNull null
                    val fLon = coords.optDouble(0).takeIf { !it.isNaN() } ?: return@mapNotNull null
                    val fLat = coords.optDouble(1).takeIf { !it.isNaN() } ?: return@mapNotNull null
                    val props = feat.optJSONObject("properties") ?: return@mapNotNull null

                    val name     = props.optString("name").ifBlank { null }
                    val housenum = props.optString("housenumber").ifBlank { null }
                    val street   = props.optString("street").ifBlank { null }
                    val streetFull = listOfNotNull(street, housenum).joinToString(" ").ifBlank { null }
                    val district = props.optString("district").ifBlank { null }
                    val city     = props.optString("city").ifBlank { props.optString("town").ifBlank { props.optString("village").ifBlank { null } } }
                    val state    = props.optString("state").ifBlank { null }
                    val country  = props.optString("country").ifBlank { null }
                    val osmValue = props.optString("osm_value").ifBlank { null }

                    // Emoji tipo de lugar
                    val typeEmoji = when (osmValue) {
                        "city", "town", "village", "hamlet", "municipality" -> "🏙️"
                        "suburb", "district", "neighbourhood", "quarter", "borough" -> "🏘️"
                        "restaurant", "cafe", "bar", "fast_food", "pub", "biergarten" -> "🍽️"
                        "supermarket", "convenience", "mall", "shop", "marketplace" -> "🛒"
                        "hotel", "hostel", "guest_house", "motel" -> "🏨"
                        "station", "halt", "stop_position", "subway_entrance" -> "🚉"
                        "school", "university", "college", "kindergarten" -> "🎓"
                        "hospital", "clinic", "pharmacy", "doctors" -> "🏥"
                        "park", "garden", "playground", "nature_reserve", "forest" -> "🌳"
                        "museum", "gallery", "theatre", "cinema", "attraction" -> "🎭"
                        "fuel", "parking", "car_repair" -> "🚗"
                        "bank", "atm" -> "🏦"
                        else -> null
                    }

                    // Distancia desde la ubicación actual
                    val distM = selectedPoint.distanceToAsDouble(GeoPoint(fLat, fLon))
                    val distLabel = when {
                        distM < 100    -> "<100 m"
                        distM < 1000   -> "${distM.toInt()} m"
                        distM < 10000  -> String.format("%.1f km", distM / 1000.0)
                        else           -> "${(distM / 1000.0).toInt()} km"
                    }

                    // Evitar repetir el nombre si coincide con la ciudad
                    val cityPart = if (city != null && city != name) city else null
                    val addressParts = listOfNotNull(name, streetFull, district, cityPart, state, country)
                    val mainLabel = addressParts.joinToString(", ").ifBlank { return@mapNotNull null }
                    val suffix = listOfNotNull(typeEmoji, distLabel).joinToString(" · ")
                    val label = if (suffix.isNotBlank()) "$mainLabel  ·  $suffix" else mainLabel

                    Triple(label, fLat, fLon)
                }
            } catch (e: Exception) {
                DebugLogStore.append(appContext, "❌ Photon search error: ${e.javaClass.simpleName}: ${e.message}")
                emptyList()
            }

            activity?.runOnUiThread {
                val context = context ?: return@runOnUiThread
                if (results.isEmpty()) {
                    Toast.makeText(context, R.string.place_not_found, Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }
                if (results.size == 1) {
                    applySearchResult(results[0].second, results[0].third)
                    return@runOnUiThread
                }
                // Show picker so the user can choose among multiple results
                val labels = results.map { it.first }.toTypedArray()
                MaterialAlertDialogBuilder(context, R.style.ThemeOverlay_GeoReminder_KeepDialog)
                    .setTitle(R.string.pick_search_result_title)
                    .setItems(labels) { _, which ->
                        applySearchResult(results[which].second, results[which].third)
                    }
                    .show()
            }
        }
    }

    private fun applySearchResult(lat: Double, lon: Double) {
        selectedPoint = GeoPoint(lat, lon)
        locationSet = true
        updateContentVisibility(expand = true)
        mapView.controller.animateTo(selectedPoint)
        renderSelection()
        repository.setLastMapSelection(selectedPoint.latitude, selectedPoint.longitude, radiusMeters)
    }

    private fun updateContentVisibility(expand: Boolean) {
        mapContainer.visibility = View.VISIBLE
        tilBody.visibility = View.VISIBLE
        rowActions.visibility = View.VISIBLE
        ensureLargeSheetBody()
        if (expand) {
            requireView().post {
                sheetBehavior?.state = BottomSheetBehavior.STATE_HALF_EXPANDED
            }
        }
    }

    private fun ensureLargeSheetBody() {
        val layoutParams = bottomFillSpacer.layoutParams
        layoutParams.height = resources.displayMetrics.heightPixels
        bottomFillSpacer.layoutParams = layoutParams
        bottomFillSpacer.visibility = View.VISIBLE
    }

    private fun renderSelection() {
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
        val title = etPlaceSearch.text?.toString()?.trim().orEmpty()
        val body = etBody.text?.toString()?.trim().orEmpty()

        if (title.isBlank()) {
            Toast.makeText(requireContext(), R.string.invalid_note_title, Toast.LENGTH_SHORT).show()
            return
        }

        if (!locationSet) {
            Toast.makeText(requireContext(), R.string.location_unavailable, Toast.LENGTH_SHORT).show()
            return
        }

        val savedNote = if (editingNoteId == null) {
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
                GeofenceScheduler.register(requireContext(), it)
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
            GeofenceScheduler.reregister(requireContext(), finalNote)
            finalNote
        }

        repository.setLastMapSelection(savedNote.latitude, savedNote.longitude, savedNote.radiusMeters)
        onSaved?.invoke(savedNote.toEditorNote())
        dismissAllowingStateLoss()
    }

    private fun hideKeyboard() {
        val imm = requireContext().getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        dialog?.currentFocus?.let { focusedView ->
            imm.hideSoftInputFromWindow(focusedView.windowToken, 0)
        }
    }

    private fun fetchUrl(url: String, ctx: Context = requireContext()): String {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 12000
            readTimeout = 12000
            setRequestProperty("User-Agent", ctx.packageName)
        }
        return try {
            val stream = if (connection.responseCode < 400) connection.inputStream else connection.errorStream
            stream.bufferedReader().use { it.readText() }.also {
                if (connection.responseCode >= 400) {
                    throw Exception("HTTP ${connection.responseCode}: $it")
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun configureOsmdroid(context: Context) {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        OsmdroidConfiguration.getInstance().load(context, prefs)
        // Use app-internal cache: always writable, no storage permission needed
        OsmdroidConfiguration.getInstance().osmdroidBasePath = context.cacheDir
        OsmdroidConfiguration.getInstance().osmdroidTileCache = java.io.File(context.cacheDir, "osmdroid")
        OsmdroidConfiguration.getInstance().userAgentValue = "GeoReminder/1.0 (Android)"
    }

    private fun dpToPx(dp: Int): Int = (dp * resources.displayMetrics.density).toInt()

    private fun updateChips() {
        val colorLabel = COLOR_OPTIONS.firstOrNull { it.hex == currentColorHex }?.label ?: "Sin color"
        chipColor.text = "🎨 $colorLabel"
        chipRadius.text = "${radiusMeters.toInt()} m"
        chipRepeats.text = "×$repeatCount"
        chipAlert.text = when {
            alertMode == ALERT_MODE_SOUND -> "🔊 Sonido"
            alertMode == ALERT_MODE_VIBRATION && vibrationStrength == VIBRATION_HIGH -> "📳 Vibración +"
            alertMode == ALERT_MODE_VIBRATION -> "📳 Vibración"
            vibrationStrength == VIBRATION_HIGH -> "🔔 Ambos +"
            else -> "🔔 Ambos"
        }
    }

    private fun showColorDialog() {
        val labels = COLOR_OPTIONS.map { option ->
            val symbol = if (option.hex == COLOR_NONE) "◯" else "⬤"
            val color = if (option.hex == COLOR_NONE) "#9AA0A6" else option.hex
            SpannableString(symbol).apply {
                setSpan(AbsoluteSizeSpan(26, true), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(ForegroundColorSpan(Color.parseColor(color)), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }.toTypedArray<CharSequence>()
        val currentIndex = COLOR_OPTIONS.indexOfFirst { it.hex == currentColorHex }.coerceAtLeast(0)
        MaterialAlertDialogBuilder(requireContext(), R.style.ThemeOverlay_GeoReminder_KeepDialog)
            .setTitle(R.string.pick_color_title)
            .setSingleChoiceItems(labels, currentIndex) { dialog, which ->
                currentColorHex = COLOR_OPTIONS[which].hex
                updateChips()
                dialog.dismiss()
            }
            .show()
    }

    private fun showRadiusDialog() {
        val values = intArrayOf(80, 100, 150, 200, 300, 500, 800, 1200)
        val labels = values.map { "$it m" }.toTypedArray()
        val currentIndex = values.indexOfFirst { it == radiusMeters.toInt() }.let { if (it == -1) 2 else it }
        MaterialAlertDialogBuilder(requireContext(), R.style.ThemeOverlay_GeoReminder_KeepDialog)
            .setTitle(R.string.pick_radius_title)
            .setSingleChoiceItems(labels, currentIndex) { dialog, which ->
                radiusMeters = values[which].toFloat()
                renderSelection()
                updateChips()
                dialog.dismiss()
            }
            .show()
    }

    private fun showRepeatsDialog() {
        val values = intArrayOf(1, 2, 3, 4, 5)
        val labels = values.map { getString(R.string.repeats_item, it) }.toTypedArray()
        val currentIndex = values.indexOfFirst { it == repeatCount }.coerceAtLeast(0)
        val noteId = editingNoteId
        val sentCount = if (noteId != null) repository.getNotificationDispatchCount(noteId) else 0
        val builder = MaterialAlertDialogBuilder(requireContext(), R.style.ThemeOverlay_GeoReminder_KeepDialog)
            .setTitle(R.string.pick_repeats_title)
            .setSingleChoiceItems(labels, currentIndex) { dialog, which ->
                repeatCount = values[which]
                updateChips()
                dialog.dismiss()
            }
        if (noteId != null && sentCount > 0) {
            builder.setNeutralButton("Reiniciar disparos ($sentCount usados)") { _, _ ->
                repository.resetNotificationDispatch(noteId)
                updateChips()
                refreshHistorySection(noteId)
            }
        }
        builder.show()
    }

    private fun showAlertDialog() {
        val options = listOf(
            AlertChoice("Sonido", ALERT_MODE_SOUND, VIBRATION_LOW),
            AlertChoice("Vibración menor", ALERT_MODE_VIBRATION, VIBRATION_LOW),
            AlertChoice("Vibración mayor", ALERT_MODE_VIBRATION, VIBRATION_HIGH),
            AlertChoice("Sonido + vibración menor", ALERT_MODE_BOTH, VIBRATION_LOW),
            AlertChoice("Sonido + vibración mayor", ALERT_MODE_BOTH, VIBRATION_HIGH)
        )
        val labels = options.map { it.label }.toTypedArray()
        val currentIndex = options.indexOfFirst {
            it.mode == alertMode && it.vibration == vibrationStrength
        }.let { if (it == -1) 3 else it }
        MaterialAlertDialogBuilder(requireContext(), R.style.ThemeOverlay_GeoReminder_KeepDialog)
            .setTitle(R.string.pick_alert_type_title)
            .setSingleChoiceItems(labels, currentIndex) { dialog, which ->
                alertMode = options[which].mode
                vibrationStrength = options[which].vibration
                updateChips()
                dialog.dismiss()
            }
            .show()
    }

    private val sheetCallback = object : BottomSheetBehavior.BottomSheetCallback() {
        override fun onStateChanged(bottomSheet: View, newState: Int) {
            if (mapContainer.visibility != View.VISIBLE) return
            val targetHeight = if (newState == BottomSheetBehavior.STATE_EXPANDED) dpToPx(440) else dpToPx(220)
            if (mapContainer.layoutParams.height != targetHeight) {
                mapContainer.layoutParams = mapContainer.layoutParams.apply { height = targetHeight }
            }
        }

        override fun onSlide(bottomSheet: View, slideOffset: Float) = Unit
    }

    data class Note(
        val id: Long = 0,
        val title: String = "",
        val content: String = "",
        val latitude: Double = 0.0,
        val longitude: Double = 0.0,
        val radiusMeters: Float = 150f,
        val colorHex: String = "",
        val repeatCount: Int = 0,
        val alertMode: String = "",
        val vibrationStrength: String = ""
    )

    companion object {
        private const val ARG_NOTE_ID = "note_id"
        private const val DEFAULT_LATITUDE = 40.4168
        private const val DEFAULT_LONGITUDE = -3.7038
        private const val DEFAULT_RADIUS = 150f
        private const val COLLAPSED_PEEK_DP = 132
        private const val ALERT_MODE_BOTH = "both"
        private const val ALERT_MODE_SOUND = "sound"
        private const val ALERT_MODE_VIBRATION = "vibration"
        private const val VIBRATION_LOW = "low"
        private const val VIBRATION_HIGH = "high"
        private const val COLOR_NONE = "NONE"

        private val COLOR_OPTIONS = listOf(
            ColorOption("Sin color", COLOR_NONE),
            ColorOption("Verde", "#0E6655"),
            ColorOption("Morado", "#6D1B7B"),
            ColorOption("Naranja", "#8D5600"),
            ColorOption("Azul", "#1E3A8A"),
            ColorOption("Marrón", "#5D4037"),
            ColorOption("Gris", "#37474F")
        )

        fun forCreate() = NoteEditorBottomSheet()

        fun forEdit(noteId: Long) = NoteEditorBottomSheet().apply {
            arguments = Bundle().apply { putLong(ARG_NOTE_ID, noteId) }
        }
    }
}

private fun ReminderNote.toEditorNote() = NoteEditorBottomSheet.Note(
    id = id,
    title = title,
    content = content,
    latitude = latitude,
    longitude = longitude,
    radiusMeters = radiusMeters,
    colorHex = colorHex,
    repeatCount = repeatCount,
    alertMode = alertMode,
    vibrationStrength = vibrationStrength
)
