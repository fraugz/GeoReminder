package com.example.georeminder

import android.content.ClipData
import android.content.ClipboardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.Location
import android.os.Bundle
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.doAfterTextChanged
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.StaggeredGridLayoutManager
import com.example.georeminder.data.ReminderRepository
import com.example.georeminder.model.ReminderNote
import com.google.android.gms.location.LocationServices
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder

class MainActivity : AppCompatActivity() {
    private lateinit var repository: ReminderRepository

    private lateinit var etSearch: EditText
    private lateinit var tvEmpty: TextView
    private lateinit var rvNotes: RecyclerView
    private lateinit var fabAdd: MaterialButton
    private lateinit var btnSettings: MaterialButton
    private lateinit var btnHistory: MaterialButton
    private lateinit var rootMain: View

    private lateinit var notesAdapter: NotesAdapter

    private var activeNoteIds: Set<Long> = emptySet()

    private var currentQuery: String = ""
    private val geofenceUiReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == GeofenceReceiver.ACTION_GEOFENCE_ENTERED) {
                renderNotes(currentQuery)
            }
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        DebugLogStore.append(this, "🔑 Notificaciones: ${if (granted) "✓ concedido" else "✗ denegado"}")
    }

    // Paso 1: pedir ubicación en primer plano (fine + coarse)
    private val fineLocationLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val hasFine = results[android.Manifest.permission.ACCESS_FINE_LOCATION] == true
        DebugLogStore.append(this, "🔑 Ubicación primer plano: ${if (hasFine) "✓ precisa" else "✗ denegado"}")
        if (hasFine) requestBackgroundLocationIfNeeded()
        ensureLocationMonitorService()
    }

    // Paso 2: pedir ubicación en segundo plano (debe hacerse tras conceder el primer plano)
    private val backgroundLocationLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        DebugLogStore.append(this, "🔑 Segundo plano: ${if (granted) "✓ concedido" else "✗ denegado"}")
        ensureLocationMonitorService()
    }

    private fun openNoteEditor(noteId: Long? = null) {
        val sheet = if (noteId == null) NoteEditorBottomSheet.forCreate()
                    else NoteEditorBottomSheet.forEdit(noteId)
        sheet.onSaved = { renderNotes(currentQuery) }
        sheet.show(supportFragmentManager, "note_editor")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        repository = ReminderRepository(this)
        activeNoteIds = repository.getActiveReminderIds()
        logMainState("MainActivity iniciada")
        NotificationHelper.createNotificationChannel(this)
        requestNotificationPermissionIfNeeded()
        requestLocationPermissionsIfNeeded()

        bindViews()
        setupRecycler()
        bindActions()
        renderNotes("")
        handleOpenNoteIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleOpenNoteIntent(intent)
    }

    private fun handleOpenNoteIntent(intent: Intent?) {
        val noteId = intent?.getLongExtra(NotificationHelper.EXTRA_OPEN_NOTE_ID, -1L) ?: -1L
        if (noteId != -1L) {
            intent?.removeExtra(NotificationHelper.EXTRA_OPEN_NOTE_ID)
            openNoteEditor(noteId)
        }
    }

    override fun onResume() {
        super.onResume()
        logMainState("MainActivity onResume")
        ensureGeofencesActive()
        ensureLocationMonitorService()
        renderNotes(currentQuery)
        refreshActiveNoteByCurrentLocation()
    }

    private fun logMainState(origin: String) {
        val permissions = describePermissionState()
        DebugLogStore.append(this, "📱 $origin  ‹ $permissions ›")
    }

    private fun describePermissionState(): String {
        val hasFine = ContextCompat.checkSelfPermission(
            this,
            android.Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        val hasCoarse = ContextCompat.checkSelfPermission(
            this,
            android.Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        val hasBackground = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContextCompat.checkSelfPermission(
                this,
                android.Manifest.permission.ACCESS_BACKGROUND_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

        val hasNotifications = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                this,
                android.Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

        return "ubicación: ${if (hasFine) "✓ precisa" else if (hasCoarse) "✓ aprox." else "✗"}  " +
            "bg: ${if (hasBackground) "✓" else "✗"}  " +
            "notif: ${if (hasNotifications) "✓" else "✗"}"
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter(GeofenceReceiver.ACTION_GEOFENCE_ENTERED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(geofenceUiReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(geofenceUiReceiver, filter)
        }
    }

    override fun onStop() {
        runCatching { unregisterReceiver(geofenceUiReceiver) }
        super.onStop()
    }

    private fun bindViews() {
        etSearch = findViewById(R.id.etSearch)
        tvEmpty = findViewById(R.id.tvEmpty)
        rvNotes = findViewById(R.id.rvNotes)
        fabAdd = findViewById(R.id.fabAdd)
        btnSettings = findViewById(R.id.btnSettings)
        btnHistory = findViewById(R.id.btnHistory)
        rootMain = findViewById(R.id.rootMain)

        applySystemInsets()
    }

    private fun applySystemInsets() {
        val fabLp = fabAdd.layoutParams as ViewGroup.MarginLayoutParams
        val baseFabBottom = fabLp.bottomMargin

        ViewCompat.setOnApplyWindowInsetsListener(rootMain) { _, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())

            rootMain.setPadding(
                rootMain.paddingLeft,
                systemBars.top + dpToPx(4),
                rootMain.paddingRight,
                rootMain.paddingBottom
            )

            fabLp.bottomMargin = baseFabBottom + systemBars.bottom
            fabAdd.layoutParams = fabLp

            insets
        }
    }

    private fun dpToPx(dp: Int): Int {
        val density = resources.displayMetrics.density
        return (dp * density).toInt()
    }

    private fun setupRecycler() {
        notesAdapter = NotesAdapter(
            onNoteClick = { note -> openNoteEditor(note.id) },
            onNoteLongClick = { note -> showNoteActions(note) }
        )
        rvNotes.layoutManager = StaggeredGridLayoutManager(2, StaggeredGridLayoutManager.VERTICAL)
        rvNotes.adapter = notesAdapter
    }

    private fun showDeleteDialog(noteId: Long, title: String) {
        MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_GeoReminder_KeepDialog)
            .setMessage(getString(R.string.delete_note_message, title))
            .setNegativeButton(R.string.cancel_action, null)
            .setPositiveButton(R.string.delete_action) { _, _ ->
                val removed = repository.deleteReminder(noteId)
                if (removed != null) {
                    GeofenceScheduler.unregister(this, removed.id)
                    renderNotes(currentQuery)
                }
            }
            .show()
    }

    private fun showNoteActions(note: ReminderNote) {
        val sentCount = repository.getNotificationDispatchCount(note.id)
        NoteActionsSheet.create(
            note = note,
            sentCount = sentCount,
            onEdit = { openNoteEditor(note.id) },
            onToggle = {
                val updated = repository.setReminderEnabled(note.id, !note.isEnabled)
                if (updated != null) {
                    if (!note.isEnabled) GeofenceScheduler.reregister(this, updated)
                    else GeofenceScheduler.unregister(this, note.id)
                }
                renderNotes(currentQuery)
            },
            onDelete = { showDeleteConfirmDialog(note) },
            onReset = {
                repository.resetNotificationDispatch(note.id)
                renderNotes(currentQuery)
            }
        ).show(supportFragmentManager, "note_actions")
    }

    private fun showDeleteConfirmDialog(note: ReminderNote) {
        MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_GeoReminder_KeepDialog)
            .setMessage(getString(R.string.delete_note_message, note.title))
            .setNegativeButton(R.string.cancel_action, null)
            .setPositiveButton(R.string.delete_action) { _, _ ->
                val removed = repository.deleteReminder(note.id)
                if (removed != null) {
                    GeofenceScheduler.unregister(this, removed.id)
                    renderNotes(currentQuery)
                }
            }.show()
    }

    // Recarga el estado activo usando sólo la caché (coste 0 de batería),
    // coherente con el enfoque pasivo del PassiveLocationReceiver.
    private fun refreshActiveNoteByCurrentLocation() {
        val hasFine = ContextCompat.checkSelfPermission(
            this,
            android.Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasFine) return

        LocationServices.getFusedLocationProviderClient(this)
            .lastLocation
            .addOnSuccessListener { location ->
                if (location == null) return@addOnSuccessListener
                val notes = repository.getEnabledReminders()

                val insideNotes = notes.filter { note ->
                    val distance = FloatArray(1)
                    Location.distanceBetween(
                        location.latitude, location.longitude,
                        note.latitude, note.longitude,
                        distance
                    )
                    distance[0] <= note.radiusMeters
                }
                val insideIds = insideNotes.map { it.id }.toSet()
                activeNoteIds = insideIds

                val previousActiveIds = repository.getActiveReminderIds()
                if (previousActiveIds != insideIds) {
                    // Only mark a note as active in the dedup guard if it has already been
                    // notified (count > 0) or was already active — to avoid stealing the
                    // first-entry event from PassiveLocationReceiver for fresh/re-enabled notes.
                    val safeToAdd = insideIds.filter { id ->
                        id in previousActiveIds || repository.getNotificationDispatchCount(id) > 0
                    }.toSet()
                    val updatedActiveIds = (previousActiveIds intersect insideIds) union safeToAdd
                    if (updatedActiveIds != previousActiveIds) {
                        repository.setActiveReminderIds(updatedActiveIds)
                    }
                    renderNotes(currentQuery)
                } else if (activeNoteIds != insideIds) {
                    renderNotes(currentQuery)
                }
            }
    }

    private fun bindActions() {
        fabAdd.setOnClickListener {
            openNoteEditor()
        }

        etSearch.doAfterTextChanged {
            currentQuery = it?.toString().orEmpty()
            renderNotes(currentQuery)
        }

        btnSettings.setOnClickListener { showSettingsMenu(it) }
        btnHistory.setOnClickListener { showGlobalHistoryDialog() }
    }

    private fun showSettingsMenu(anchor: View) {
        val popup = android.widget.PopupMenu(this, anchor)
        popup.menuInflater.inflate(R.menu.menu_settings, popup.menu)
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.menu_map   -> startActivity(Intent(this, GeoAreasActivity::class.java))
                R.id.menu_log   -> showLogsDialog()
                R.id.menu_theme -> showThemeChooser()
            }
            true
        }
        popup.show()
    }

    private fun showThemeChooser() {
        val options = arrayOf("Según el sistema", "Claro", "Oscuro")
        val modes = intArrayOf(
            androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM,
            androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_NO,
            androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_YES
        )
        val current = androidx.appcompat.app.AppCompatDelegate.getDefaultNightMode()
        val currentIdx = modes.indexOfFirst { it == current }.coerceAtLeast(0)
        MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_GeoReminder_KeepDialog)
            .setTitle("Tema")
            .setSingleChoiceItems(options, currentIdx) { dialog, which ->
                val selected = modes[which]
                android.preference.PreferenceManager.getDefaultSharedPreferences(this)
                    .edit().putInt(GeoReminderApp.PREF_NIGHT_MODE, selected).apply()
                androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(selected)
                dialog.dismiss()
            }
            .show()
    }

    private fun showGlobalHistoryDialog() {
        val history = repository.getGlobalNotificationHistory().reversed()
        val now = System.currentTimeMillis()
        val content = if (history.isEmpty()) {
            "Aún no hay notificaciones disparadas."
        } else {
            history.mapIndexed { i, entry ->
                val diff = now - entry.timestamp
                val label = when {
                    diff < 60_000L -> "hace ${diff / 1000}s"
                    diff < 3_600_000L -> "hace ${diff / 60_000}min"
                    diff < 86_400_000L -> "hace ${diff / 3_600_000}h"
                    else -> "hace ${diff / 86_400_000}d"
                }
                val typeLabel = if (entry.isPassThrough) "🚶 paso por" else "📍 entrada en"
                "${i + 1}. $label · $typeLabel «${entry.noteTitle}»"
            }.joinToString("\n")
        }

        val textView = android.widget.TextView(this).apply {
            text = content
            textSize = 13f
            setPadding(dpToPx(16), dpToPx(12), dpToPx(16), dpToPx(12))
            setTextIsSelectable(true)
        }
        val scrollView = android.widget.ScrollView(this).apply { addView(textView) }

        val builder = MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_GeoReminder_KeepDialog)
            .setTitle("🔔 Historial global")
            .setView(scrollView)
            .setNegativeButton("Cerrar", null)
        if (history.isNotEmpty()) {
            builder.setNeutralButton("Borrar historial") { _, _ ->
                repository.clearGlobalNotificationHistory()
            }
        }
        builder.show()
    }

    private fun showLogsDialog() {
        val content = DebugLogStore.read(this).ifBlank { getString(R.string.logs_empty) }

        val textView = TextView(this).apply {
            text = content
            textSize = 12f
            setPadding(dpToPx(14), dpToPx(10), dpToPx(14), dpToPx(10))
            setTextIsSelectable(true)
        }

        val scrollView = ScrollView(this).apply {
            addView(textView)
            post { fullScroll(ScrollView.FOCUS_DOWN) }
        }

        val horizontalScrollView = HorizontalScrollView(this).apply {
            addView(scrollView)
        }

        MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_GeoReminder_KeepDialog)
            .setTitle(R.string.logs_dialog_title)
            .setView(horizontalScrollView)
            .setNegativeButton(R.string.cancel_action, null)
            .setNeutralButton(R.string.logs_clear_action) { _, _ ->
                DebugLogStore.clear(this)
            }
            .setPositiveButton(R.string.logs_copy_action) { _, _ ->
                val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("GeoReminder logs", content))
            }
            .show()
    }

    private fun renderNotes(query: String) {
        val notes = repository.search(query)

        val fireInfo = notes.associate { note ->
            note.id to Pair(
                repository.getNotificationDispatchCount(note.id),
                repository.getNotificationLastAt(note.id)
            )
        }
        notesAdapter.submitList(notes, activeNoteIds, fireInfo)

        val isEmpty = notes.isEmpty()
        tvEmpty.text = if (query.isBlank()) {
            getString(R.string.no_reminders)
        } else {
            getString(R.string.no_search_results)
        }
        tvEmpty.visibility = if (isEmpty) View.VISIBLE else View.GONE
        rvNotes.visibility = if (isEmpty) View.GONE else View.VISIBLE
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) {
            DebugLogStore.append(this, "🔑 Solicitando permiso de notificaciones")
            notificationPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun requestLocationPermissionsIfNeeded() {
        val hasFine = ContextCompat.checkSelfPermission(
            this, android.Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        if (!hasFine) {
            // Primero pedimos ubicación en primer plano; el callback pedirá background si procede
            DebugLogStore.append(this, "🔑 Solicitando permiso de ubicación")
            fineLocationLauncher.launch(arrayOf(
                android.Manifest.permission.ACCESS_FINE_LOCATION,
                android.Manifest.permission.ACCESS_COARSE_LOCATION
            ))
        } else {
            // Fine ya concedido: pedir background si falta
            requestBackgroundLocationIfNeeded()
        }
    }

    private fun requestBackgroundLocationIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val hasBackground = ContextCompat.checkSelfPermission(
            this, android.Manifest.permission.ACCESS_BACKGROUND_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasBackground) {
            DebugLogStore.append(this, "🔑 Solicitando permiso de segundo plano")
            backgroundLocationLauncher.launch(android.Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        }
    }

    private fun ensureGeofencesActive() {
        // GeofenceScheduler.register/reregister son no-op en el nuevo flujo pasivo.
        // Solo limpiamos del sistema geofences de recordatorios desactivados por si
        // quedaron registrados de versiones anteriores de la app.
        repository.getAllReminders()
            .filter { !it.isEnabled }
            .forEach { GeofenceScheduler.unregister(this, it.id) }
    }

    private fun ensureLocationMonitorService() {
        val hasFine = ContextCompat.checkSelfPermission(
            this,
            android.Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        val hasBackground = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            ContextCompat.checkSelfPermission(
                this,
                android.Manifest.permission.ACCESS_BACKGROUND_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

        val hasReminders = repository.getEnabledReminders().isNotEmpty()

        if (hasFine && hasBackground && hasReminders) {
            DebugLogStore.append(this, "⚙️ Activando suscripción GPS pasiva")
            LocationRegistrar.register(this)
        } else {
            val missing = mutableListOf<String>()
            if (!hasFine) missing += "ACCESS_FINE_LOCATION"
            if (!hasBackground) missing += "ACCESS_BACKGROUND_LOCATION"
            if (!hasReminders) missing += "ACTIVE_REMINDERS"
            DebugLogStore.append(this, "⚙️ Suscripción GPS omitida · faltan: ${missing.joinToString(", ")}")  
            if (!hasReminders) LocationRegistrar.unregister(this)
        }
    }

    companion object
}
