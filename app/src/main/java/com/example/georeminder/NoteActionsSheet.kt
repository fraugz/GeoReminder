package com.example.georeminder

import android.content.DialogInterface
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.example.georeminder.model.ReminderNote
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialogFragment

class NoteActionsSheet : BottomSheetDialogFragment() {

    var onEdit: (() -> Unit)? = null
    var onToggleEnabled: (() -> Unit)? = null
    var onDelete: (() -> Unit)? = null
    var onReset: (() -> Unit)? = null

    private enum class PendingAction { NONE, EDIT, TOGGLE, DELETE, RESET }
    private var pendingAction = PendingAction.NONE

    private var noteTitle: String = ""
    private var noteSubtitle: String = ""
    private var noteIsEnabled: Boolean = true
    private var noteSentCount: Int = 0

    override fun getTheme(): Int = R.style.Theme_GeoReminder_BottomSheet

    override fun onStart() {
        super.onStart()
        val dialog = dialog ?: return
        dialog.window?.let { win ->
            androidx.core.view.WindowCompat.setDecorFitsSystemWindows(win, false)
            win.navigationBarColor = ContextCompat.getColor(requireContext(), R.color.bg_surface_variant)
        }
        val sheetView = dialog.findViewById<View>(
            com.google.android.material.R.id.design_bottom_sheet) ?: return
        val surfaceColor = ContextCompat.getColor(requireContext(), R.color.bg_surface_variant)

        val radiusPx = resources.displayMetrics.density * 24f
        sheetView.background = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.RECTANGLE
            setColor(surfaceColor)
            cornerRadii = floatArrayOf(radiusPx, radiusPx, radiusPx, radiusPx, 0f, 0f, 0f, 0f)
        }

        sheetView.outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(view: View, outline: android.graphics.Outline) {
                outline.setRoundRect(0, 0, view.width, (view.height + radiusPx).toInt(), radiusPx)
            }
        }
        sheetView.clipToOutline = true

        val rootView = requireView()
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(rootView) { v, insets ->
            val navBarHeight = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.navigationBars()).bottom
            v.setPadding(v.paddingLeft, v.paddingTop, v.paddingRight, navBarHeight)
            insets
        }
        androidx.core.view.ViewCompat.requestApplyInsets(rootView)
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        return inflater.inflate(R.layout.bottom_sheet_note_actions, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        view.findViewById<TextView>(R.id.tvNoteTitle).text = noteTitle
        view.findViewById<TextView>(R.id.tvNoteSubtitle).text = noteSubtitle

        val tvToggleIcon = view.findViewById<TextView>(R.id.tvToggleIcon)
        val tvToggleLabel = view.findViewById<TextView>(R.id.tvToggleLabel)
        if (noteIsEnabled) {
            tvToggleIcon.text = "⏸️"
            tvToggleLabel.text = getString(R.string.note_action_disable)
        } else {
            tvToggleIcon.text = "▶️"
            tvToggleLabel.text = getString(R.string.note_action_enable)
        }

        view.findViewById<View>(R.id.rowEdit).setOnClickListener {
            pendingAction = PendingAction.EDIT
            dismiss()
        }
        view.findViewById<View>(R.id.rowToggle).setOnClickListener {
            pendingAction = PendingAction.TOGGLE
            dismiss()
        }
        view.findViewById<View>(R.id.rowDelete).setOnClickListener {
            pendingAction = PendingAction.DELETE
            dismiss()
        }

        val rowReset = view.findViewById<View>(R.id.rowReset)
        if (noteSentCount > 0) {
            rowReset.visibility = View.VISIBLE
            view.findViewById<TextView>(R.id.tvResetLabel).text =
                "Reiniciar disparos ($noteSentCount usados)"
            rowReset.setOnClickListener {
                pendingAction = PendingAction.RESET
                dismiss()
            }
        }
    }

    override fun onDismiss(dialog: DialogInterface) {
        super.onDismiss(dialog)
        when (pendingAction) {
            PendingAction.EDIT -> onEdit?.invoke()
            PendingAction.TOGGLE -> onToggleEnabled?.invoke()
            PendingAction.DELETE -> onDelete?.invoke()
            PendingAction.RESET -> onReset?.invoke()
            PendingAction.NONE -> Unit
        }
    }

    companion object {
        fun create(
            note: ReminderNote,
            sentCount: Int = 0,
            onEdit: () -> Unit,
            onToggle: () -> Unit,
            onDelete: () -> Unit,
            onReset: (() -> Unit)? = null
        ): NoteActionsSheet {
            val subtitle = note.content.take(60).ifBlank {
                "${"%.5f".format(note.latitude)}, ${"%.5f".format(note.longitude)}"
            }
            return NoteActionsSheet().apply {
                this.noteTitle = note.title
                this.noteSubtitle = subtitle
                this.noteIsEnabled = note.isEnabled
                this.noteSentCount = sentCount
                this.onEdit = onEdit
                this.onToggleEnabled = onToggle
                this.onDelete = onDelete
                this.onReset = onReset
            }
        }
    }
}
