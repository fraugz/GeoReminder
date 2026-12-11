package com.example.georeminder

import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.example.georeminder.model.ReminderNote
import com.google.android.material.card.MaterialCardView
import java.util.concurrent.TimeUnit

class NotesAdapter(
    private val onNoteClick: (ReminderNote) -> Unit,
    private val onNoteLongClick: (ReminderNote) -> Unit
) : RecyclerView.Adapter<NotesAdapter.NoteViewHolder>() {
    private var notes: List<ReminderNote> = emptyList()
    private var activeNoteIds: Set<Long> = emptySet()
    /** noteId → Pair(dispatchCount, lastFiredMs). 0L means never fired. */
    private var fireInfo: Map<Long, Pair<Int, Long>> = emptyMap()

    fun submitList(items: List<ReminderNote>, activeIds: Set<Long>, info: Map<Long, Pair<Int, Long>> = emptyMap()) {
        notes = items
        activeNoteIds = activeIds
        fireInfo = info
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): NoteViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_note, parent, false)
        return NoteViewHolder(view)
    }

    override fun onBindViewHolder(holder: NoteViewHolder, position: Int) {
        val note = notes[position]
        holder.bind(
            note,
            note.id in activeNoteIds,
            fireInfo[note.id],
            onNoteClick,
            onNoteLongClick
        )
    }

    override fun getItemCount(): Int = notes.size

    class NoteViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val card = itemView.findViewById<MaterialCardView>(R.id.cardNote)
        private val tvTitle = itemView.findViewById<TextView>(R.id.tvTitle)
        private val tvBody = itemView.findViewById<TextView>(R.id.tvBody)
        private val tvLastFired = itemView.findViewById<TextView>(R.id.tvLastFired)

        fun bind(
            note: ReminderNote,
            isActive: Boolean,
            fireInfo: Pair<Int, Long>?,
            onNoteClick: (ReminderNote) -> Unit,
            onNoteLongClick: (ReminderNote) -> Unit
        ) {
            tvTitle.text = if (note.isEnabled) {
                note.title
            } else {
                "${note.title} ${itemView.context.getString(R.string.note_disabled_suffix)}"
            }
            tvBody.text = note.content.ifBlank {
                "Lat ${"%.5f".format(note.latitude)}, Lng ${"%.5f".format(note.longitude)}"
            }

            val hasCustomColor = note.colorHex.isNotBlank() && note.colorHex != COLOR_NONE
            val baseColor = if (hasCustomColor) {
                try {
                    Color.parseColor(note.colorHex)
                } catch (_: IllegalArgumentException) {
                    ContextCompat.getColor(itemView.context, R.color.note_card_bg)
                }
            } else {
                ContextCompat.getColor(itemView.context, R.color.note_card_bg)
            }

            val cardColor = if (isActive) {
                if (hasCustomColor) {
                    // blend 20% towards green
                    val g = Color.parseColor("#00C853")
                    Color.rgb(
                        (Color.red(baseColor) * 0.80f + Color.red(g) * 0.20f).toInt(),
                        (Color.green(baseColor) * 0.80f + Color.green(g) * 0.20f).toInt(),
                        (Color.blue(baseColor) * 0.80f + Color.blue(g) * 0.20f).toInt()
                    )
                } else {
                    ContextCompat.getColor(itemView.context, R.color.note_card_active_bg)
                }
            } else baseColor

            card.setCardBackgroundColor(cardColor)
            card.strokeWidth = when {
                isActive -> 5
                hasCustomColor -> 0
                else -> 1
            }
            card.strokeColor = when {
                isActive -> ContextCompat.getColor(itemView.context, R.color.note_card_active_stroke)
                hasCustomColor -> Color.TRANSPARENT
                else -> ContextCompat.getColor(itemView.context, R.color.note_card_stroke)
            }
            card.alpha = when {
                !note.isEnabled -> 0.62f
                isActive -> 1f
                else -> 0.93f
            }
            card.setOnClickListener { onNoteClick(note) }
            card.setOnLongClickListener {
                onNoteLongClick(note)
                true
            }

            // Last fired summary
            val count = fireInfo?.first ?: 0
            val lastMs = fireInfo?.second ?: 0L
            if (count > 0 && lastMs > 0L) {
                tvLastFired.visibility = View.VISIBLE
                val maxRepeats = note.repeatCount.coerceAtLeast(1)
                tvLastFired.text = "🔔 $count/$maxRepeats disparos · último ${relativeTime(lastMs)}"
            } else {
                tvLastFired.visibility = View.GONE
            }
        }

        companion object {
            private const val COLOR_NONE = "NONE"

            fun relativeTime(ms: Long): String {
                val diff = System.currentTimeMillis() - ms
                val mins = TimeUnit.MILLISECONDS.toMinutes(diff)
                val hours = TimeUnit.MILLISECONDS.toHours(diff)
                val days = TimeUnit.MILLISECONDS.toDays(diff)
                return when {
                    mins < 1   -> "ahora mismo"
                    mins < 60  -> "hace ${mins}min"
                    hours < 24 -> "hace ${hours}h"
                    days == 1L -> "ayer"
                    days < 7   -> "hace ${days} días"
                    else       -> "hace ${days / 7} sem"
                }
            }
        }
    }
}
