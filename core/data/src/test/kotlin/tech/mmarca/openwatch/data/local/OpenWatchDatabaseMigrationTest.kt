package tech.mmarca.openwatch.data.local

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Every Room version this app has shipped opens as the current one, with its rows kept. Each
 * migration has its case: a database of the older version with rows in every table, migrated,
 * checked against the exported schema, and read back.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OpenWatchDatabaseMigrationTest {

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        OpenWatchDatabase::class.java,
    )

    @Test
    fun `version 1 becomes 2 with every row kept as the first device's`() {
        helper.createDatabase(DB, 1).apply {
            execSQL("INSERT INTO garmin_wellness_samples (metric, time_millis, value) VALUES ('stress', 1700000000000, 42)")
            execSQL(
                "INSERT INTO garmin_sleep_minutes (time_millis, kind, heart_rate, offset_seconds) " +
                    "VALUES (1700000060000, 'raw', 52.0, 3600)",
            )
            execSQL(
                "INSERT INTO scale_weigh_ins (scale_timestamp, profile, time_millis, weight_kg, updated_millis) " +
                    "VALUES (1700000000, 1, 1700000000000, 71.5, 1700000000000)",
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(DB, 2, true, OpenWatchMigrations.MIGRATION_1_2)

        fun row(sql: String): List<String> = db.query(sql).use { cursor ->
            check(cursor.moveToFirst()) { "no row: $sql" }
            (0 until cursor.columnCount).map { cursor.getString(it) ?: "null" }
        }
        assertEquals(listOf("stress", "1700000000000", "42", ""), row("SELECT metric, time_millis, value, device_salt FROM garmin_wellness_samples"))
        assertEquals(listOf("1700000060000", "52", ""), row("SELECT time_millis, heart_rate, device_salt FROM garmin_sleep_minutes"))
        assertEquals(listOf("1700000000", "71.5", ""), row("SELECT scale_timestamp, weight_kg, device_salt FROM scale_weigh_ins"))
        // The registry and the per-device state start empty; the registry imports its JSON itself.
        assertEquals(listOf("0"), row("SELECT COUNT(*) FROM devices"))
        assertEquals(listOf("0"), row("SELECT COUNT(*) FROM device_state"))
        db.close()
    }

    @Test
    fun `version 5 becomes 6 with every pulse wave window kept as the log's own`() {
        helper.createDatabase(DB, 5).apply {
            execSQL(
                "INSERT INTO pulse_wave_windows (device_id, start_millis, beats, detected_beats, quality100, interval_millis, rise10, " +
                    "width_half10, b_over_a1000, augmentation1000, motion1000) VALUES ('w', 1700000000000, 24, 26, 87, 812, 1960, NULL, NULL, NULL, NULL)",
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(DB, 6, true, OpenWatchMigrations.MIGRATION_5_6)

        db.query("SELECT on_demand FROM pulse_wave_windows").use {
            assertTrue(it.moveToFirst())
            assertEquals(0, it.getInt(0))
        }
        db.close()
    }

    @Test
    fun `version 4 becomes 5 with an empty pulse wave table and every row kept`() {
        helper.createDatabase(DB, 4).apply {
            execSQL(
                "INSERT INTO scale_weigh_ins (scale_timestamp, profile, time_millis, updated_millis, device_salt) " +
                    "VALUES (1700000000, 1, 1700000000000, 1700000000000, 'a')",
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(DB, 5, true, OpenWatchMigrations.MIGRATION_4_5)

        fun count(table: String): Int = db.query("SELECT COUNT(*) FROM $table").use { it.moveToFirst(); it.getInt(0) }
        assertEquals(1, count("scale_weigh_ins"))
        assertEquals(0, count("pulse_wave_windows"))
        db.close()
    }

    @Test
    fun `version 3 becomes 4 with empty ECG tables and every row kept`() {
        helper.createDatabase(DB, 3).apply {
            execSQL(
                "INSERT INTO scale_weigh_ins (scale_timestamp, profile, time_millis, updated_millis, device_salt) " +
                    "VALUES (1700000000, 1, 1700000000000, 1700000000000, 'a')",
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(DB, 4, true, OpenWatchMigrations.MIGRATION_3_4)

        fun count(table: String): Int = db.query("SELECT COUNT(*) FROM $table").use { it.moveToFirst(); it.getInt(0) }
        assertEquals(1, count("scale_weigh_ins"))
        assertEquals(0, count("ecg_recordings"))
        assertEquals(0, count("ecg_trace_chunks"))
        db.close()
    }

    @Test
    fun `version 6 becomes 7 with an empty Huawei table and every row kept`() {
        helper.createDatabase(DB, 6).apply {
            execSQL(
                "INSERT INTO scale_weigh_ins (scale_timestamp, profile, time_millis, updated_millis, device_salt) " +
                    "VALUES (1700000000, 1, 1700000000000, 1700000000000, 'a')",
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(DB, 7, true, OpenWatchMigrations.MIGRATION_6_7)

        fun count(table: String): Int = db.query("SELECT COUNT(*) FROM $table").use { it.moveToFirst(); it.getInt(0) }
        assertEquals(1, count("scale_weigh_ins"))
        assertEquals(0, count("huawei_wellness_samples"))
        db.close()
    }

    @Test
    fun `version 2 becomes 3 with an empty run dynamics table and every row kept`() {
        helper.createDatabase(DB, 2).apply {
            execSQL(
                "INSERT INTO scale_weigh_ins (scale_timestamp, profile, time_millis, updated_millis, device_salt) " +
                    "VALUES (1700000000, 1, 1700000000000, 1700000000000, 'a')",
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(DB, 3, true, OpenWatchMigrations.MIGRATION_2_3)

        fun count(table: String): Int = db.query("SELECT COUNT(*) FROM $table").use { it.moveToFirst(); it.getInt(0) }
        assertEquals(1, count("scale_weigh_ins"))
        assertEquals(0, count("run_dynamics_minutes"))
        db.close()
    }

    @Test
    fun `a version-1 database opens with the current code`() {
        helper.createDatabase(DB, 1).apply {
            execSQL(
                "INSERT INTO scale_weigh_ins (scale_timestamp, profile, time_millis, updated_millis) " +
                    "VALUES (1700000000, 1, 1700000000000, 1700000000000)",
            )
            close()
        }

        val database = Room.databaseBuilder(
            ApplicationProvider.getApplicationContext(),
            OpenWatchDatabase::class.java,
            DB,
        ).addMigrations(*OpenWatchMigrations.ALL).allowMainThreadQueries().build()
        val count = database.openHelper.readableDatabase
            .query("SELECT COUNT(*) FROM scale_weigh_ins").use { it.moveToFirst(); it.getInt(0) }
        database.close()

        assertEquals(1, count)
    }

    private companion object {
        const val DB = "migration-test.db"
    }
}
