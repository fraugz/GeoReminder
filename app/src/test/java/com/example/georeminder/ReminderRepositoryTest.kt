package com.example.georeminder

import com.example.georeminder.data.ReminderRepository
import org.junit.Assert.assertEquals
import org.junit.Test

class ReminderRepositoryTest {
    @Test
    fun addReminder_storesReminderWithIncrementalId() {
        val repository = ReminderRepository()

        val first = repository.addReminder("Casa", 40.0, -3.0, 150f)
        val second = repository.addReminder("Trabajo", 41.0, -4.0, 200f)

        assertEquals(1L, first.id)
        assertEquals(2L, second.id)
        assertEquals(2, repository.getAllReminders().size)
    }
}
