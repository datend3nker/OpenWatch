package tech.mmarca.openwatch.data.local

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** Every schema change the app has shipped, in order. Each is final once on main: the nightly ships it. */
object OpenWatchMigrations {

    /**
     * Version 2. The device registry and what integrations keep per device move into the
     * database, empty here: the registry imports its old JSON once, at its first read. The three
     * device tables key their rows by the device's id salt as well, so two devices of one family
     * keep apart; every row already there is the first device's, the empty salt.
     */
    val MIGRATION_1_2 = object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `devices` (`id` TEXT NOT NULL, `integration` TEXT, `kind` TEXT NOT NULL, " +
                    "`display_name` TEXT NOT NULL, `address` TEXT NOT NULL, `bluetooth_name` TEXT, `capabilities` TEXT NOT NULL, " +
                    "`enabled` INTEGER NOT NULL, `wheel_circumference_mm` INTEGER, `battery_percent` INTEGER, " +
                    "`battery_updated_at` INTEGER, `added_at` INTEGER NOT NULL, `last_synced_at` INTEGER, " +
                    "`id_salt` TEXT NOT NULL, PRIMARY KEY(`id`))",
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `device_state` (`device_id` TEXT NOT NULL, `key` TEXT NOT NULL, " +
                    "`value` TEXT NOT NULL, PRIMARY KEY(`device_id`, `key`), FOREIGN KEY(`device_id`) " +
                    "REFERENCES `devices`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            )
            db.rebuild(
                table = "garmin_wellness_samples",
                create = "(`metric` TEXT NOT NULL, `time_millis` INTEGER NOT NULL, `value` INTEGER NOT NULL, " +
                    "`device_salt` TEXT NOT NULL DEFAULT '', PRIMARY KEY(`metric`, `time_millis`, `device_salt`))",
                columns = "`metric`, `time_millis`, `value`",
            )
            db.rebuild(
                table = "garmin_sleep_minutes",
                create = "(`time_millis` INTEGER NOT NULL, `kind` TEXT NOT NULL, `heart_rate` REAL, `movement` REAL, " +
                    "`activity` REAL, `offset_seconds` INTEGER NOT NULL, `features` BLOB, " +
                    "`device_salt` TEXT NOT NULL DEFAULT '', PRIMARY KEY(`time_millis`, `device_salt`))",
                columns = "`time_millis`, `kind`, `heart_rate`, `movement`, `activity`, `offset_seconds`, `features`",
            )
            db.rebuild(
                table = "scale_weigh_ins",
                create = "(`scale_timestamp` INTEGER NOT NULL, `profile` INTEGER NOT NULL, `time_millis` INTEGER NOT NULL, " +
                    "`weight_kg` REAL, `heart_rate_bpm` INTEGER, `impedance_low_ohm` REAL, `impedance_high_ohm` REAL, " +
                    "`updated_millis` INTEGER NOT NULL, `written_millis` INTEGER, `device_salt` TEXT NOT NULL DEFAULT '', " +
                    "PRIMARY KEY(`scale_timestamp`, `profile`, `device_salt`))",
                columns = "`scale_timestamp`, `profile`, `time_millis`, `weight_kg`, `heart_rate_bpm`, " +
                    "`impedance_low_ohm`, `impedance_high_ohm`, `updated_millis`, `written_millis`",
            )
        }
    }

    /** Version 3. A Wear OS watch's run dynamics, a row a minute, empty here. */
    val MIGRATION_2_3 = object : Migration(2, 3) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `run_dynamics_minutes` (`device_id` TEXT NOT NULL, `minute_millis` INTEGER NOT NULL, " +
                    "`workout_start_millis` INTEGER NOT NULL, `steps` INTEGER NOT NULL, `cadence10` INTEGER NOT NULL, " +
                    "`step_cv10` INTEGER NOT NULL, `contact10` INTEGER, `flight10` INTEGER, `impact100` INTEGER NOT NULL, " +
                    "`swing10` INTEGER, `tilt10` INTEGER, `impact_asymmetry10` INTEGER, `contact_asymmetry10` INTEGER, " +
                    "PRIMARY KEY(`device_id`, `minute_millis`), FOREIGN KEY(`device_id`) REFERENCES `devices`(`id`) " +
                    "ON UPDATE NO ACTION ON DELETE CASCADE )",
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_run_dynamics_minutes_workout_start_millis` " +
                    "ON `run_dynamics_minutes` (`workout_start_millis`)",
            )
        }
    }

    /** Version 4. A Wear OS watch's ECGs and their traces, empty here. */
    val MIGRATION_3_4 = object : Migration(3, 4) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `ecg_recordings` (`device_id` TEXT NOT NULL, `start_millis` INTEGER NOT NULL, " +
                    "`sample_rate_hz` INTEGER NOT NULL, `sample_count` INTEGER NOT NULL, `bpm` INTEGER, `rhythm` TEXT, " +
                    "`irregularity1000` INTEGER, `p_wave` INTEGER, PRIMARY KEY(`device_id`, `start_millis`), " +
                    "FOREIGN KEY(`device_id`) REFERENCES `devices`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_ecg_recordings_start_millis` ON `ecg_recordings` (`start_millis`)")
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `ecg_trace_chunks` (`device_id` TEXT NOT NULL, `chunk_millis` INTEGER NOT NULL, " +
                    "`recording_millis` INTEGER NOT NULL, `microvolts` BLOB NOT NULL, PRIMARY KEY(`device_id`, `chunk_millis`), " +
                    "FOREIGN KEY(`device_id`) REFERENCES `devices`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_ecg_trace_chunks_device_id_recording_millis` " +
                    "ON `ecg_trace_chunks` (`device_id`, `recording_millis`)",
            )
        }
    }

    /** Version 5. A Wear OS watch's pulse-wave windows, empty here. */
    val MIGRATION_4_5 = object : Migration(4, 5) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `pulse_wave_windows` (`device_id` TEXT NOT NULL, `start_millis` INTEGER NOT NULL, " +
                    "`beats` INTEGER NOT NULL, `detected_beats` INTEGER NOT NULL, `quality100` INTEGER NOT NULL, " +
                    "`interval_millis` INTEGER NOT NULL, `rise10` INTEGER NOT NULL, `width_half10` INTEGER, " +
                    "`b_over_a1000` INTEGER, `augmentation1000` INTEGER, `motion1000` INTEGER, " +
                    "PRIMARY KEY(`device_id`, `start_millis`), FOREIGN KEY(`device_id`) REFERENCES `devices`(`id`) " +
                    "ON UPDATE NO ACTION ON DELETE CASCADE )",
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_pulse_wave_windows_start_millis` ON `pulse_wave_windows` (`start_millis`)")
        }
    }

    /** Version 6. A pulse-wave window says whether the wearer asked for it; every window kept so far was the log's. */
    val MIGRATION_5_6 = object : Migration(5, 6) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `pulse_wave_windows` ADD COLUMN `on_demand` INTEGER NOT NULL DEFAULT 0")
        }
    }

    /** Version 7. What a Huawei band measures that Health Connect has no type for: a table of its own, empty. */
    val MIGRATION_6_7 = object : Migration(6, 7) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `huawei_wellness_samples` (`device_id` TEXT NOT NULL, `metric` TEXT NOT NULL, " +
                    "`time_millis` INTEGER NOT NULL, `end_millis` INTEGER NOT NULL, `value` INTEGER NOT NULL, " +
                    "PRIMARY KEY(`device_id`, `metric`, `time_millis`), " +
                    "FOREIGN KEY(`device_id`) REFERENCES `devices`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            )
        }
    }

    val ALL: Array<Migration> = arrayOf(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7)

    /** A key cannot change in place in SQLite: a new table, the rows copied, the old one dropped. */
    private fun SupportSQLiteDatabase.rebuild(table: String, create: String, columns: String) {
        execSQL("CREATE TABLE `${table}_new` $create")
        execSQL("INSERT INTO `${table}_new` ($columns) SELECT $columns FROM `$table`")
        execSQL("DROP TABLE `$table`")
        execSQL("ALTER TABLE `${table}_new` RENAME TO `$table`")
    }
}
