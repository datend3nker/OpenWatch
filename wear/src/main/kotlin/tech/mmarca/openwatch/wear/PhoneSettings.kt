package tech.mmarca.openwatch.wear

import android.content.Context
import java.time.DayOfWeek
import java.time.format.TextStyle
import tech.mmarca.openwatch.wear.sources.SourceChoice
import tech.mmarca.openwatch.wear.sources.SourceChoices
import tech.mmarca.openwatch.wearlink.HeartRateInterval
import tech.mmarca.openwatch.wearlink.WearLinkSettings.Control
import tech.mmarca.openwatch.wearlink.WearLinkSettings.Option
import tech.mmarca.openwatch.wearlink.WearLinkSettings.Setting
import tech.mmarca.openwatch.wearlink.WearLinkPreferences as Preferences

/**
 * The watch's settings as the phone shows them (`GET_SETS`, [tech.mmarca.openwatch.wearlink.WearLinkSettings]):
 * which ones, under which area, in the watch's words, and how each is changed. The phone draws
 * this list and knows none of it, so a setting added here reaches the phone without its update.
 * Each value is what [WearPreferenceCodec] sends and takes; a setting the watch cannot offer now
 * (a source without its platform, a series without its sensor) is left out.
 */
internal object PhoneSettings {
    fun describe(
        context: Context,
        preferences: WatchPreferences,
        abilities: WatchAbilities,
        choices: SourceChoices?,
        skinAvailable: Boolean,
        spo2Available: Boolean,
        sweatLossListed: Boolean,
        platformMotionAvailable: Boolean,
        rawMotionAvailable: Boolean,
        /** The watch has the raw PPG: the pulse-wave log is offered. */
        pulseWaveAvailable: Boolean = false,
        /** The skin source can record all day on the wrist, not only asleep: the all-day setting is offered. */
        skinAllDay: Boolean = false,
    ): List<Setting> {
        val held = WearPreferenceCodec.encode(preferences, abilities)
        fun text(id: Int) = context.getString(id)
        fun on(key: String) = held[key] == Preferences.ON
        val onOff = Control.Switch(Preferences.ON, Preferences.OFF)
        fun setting(area: Int, key: String, title: Int, control: Control, info: String = "", note: String = "") =
            Setting(key, text(area), text(title), held.getValue(key), control, info, note)
        // What only the watch can grant, while the switch is on and the grant is not in.
        fun grantNote(switchKey: String, grantKey: String) =
            if (on(switchKey) && !on(grantKey)) text(R.string.phone_settings_allow_on_watch) else ""

        val recording = R.string.phone_settings_area_recording
        val goals = R.string.phone_settings_area_goals
        return buildList {
            add(
                setting(
                    recording, Preferences.HEART_RATE_DAY, R.string.phone_settings_power_save,
                    Control.Switch(HeartRateInterval.POWER_SAVE.wire, HeartRateInterval.EVERY_10_SECONDS.wire),
                    info = text(R.string.phone_settings_power_save_body),
                ),
            )
            add(
                setting(
                    recording, Preferences.SLEEP_HOLD, R.string.phone_settings_synced,
                    Control.Switch(Preferences.SYNCED, Preferences.LOCK),
                    info = text(R.string.phone_settings_synced_body),
                ),
            )
            choices?.let { offered ->
                val note = text(offered.note)
                sourceSetting(context, recording, Preferences.HEART_RATE_SOURCE, R.string.phone_settings_hr_source, offered.heartRate, abilities, held)
                    ?.let { add(it.copy(info = text(R.string.settings_heart_rate_source_explained) + "\n\n" + note)) }
                sourceSetting(context, recording, Preferences.HRV_SOURCE, R.string.phone_settings_hrv_source, offered.hrv, abilities, held)
                    ?.let { add(it.copy(info = text(R.string.settings_hrv_source_explained) + "\n\n" + note)) }
            }
            if (skinAvailable) {
                add(
                    setting(
                        recording, Preferences.SKIN_TEMPERATURE, R.string.phone_settings_skin, onOff,
                        info = text(R.string.phone_settings_skin_explained),
                        note = grantNote(Preferences.SKIN_TEMPERATURE, Preferences.SKIN_GRANTED),
                    ),
                )
                // As on the watch: all day follows the skin switch, where the source can.
                if (skinAllDay && on(Preferences.SKIN_TEMPERATURE)) {
                    add(
                        setting(
                            recording, Preferences.SKIN_ALL_DAY, R.string.phone_settings_skin_all_day, onOff,
                            info = text(R.string.phone_settings_skin_all_day_explained),
                        ),
                    )
                }
            }
            if (spo2Available) {
                add(
                    setting(
                        recording, Preferences.SPO2, R.string.phone_settings_spo2, onOff,
                        info = text(R.string.phone_settings_spo2_explained),
                        note = grantNote(Preferences.SPO2, Preferences.SPO2_GRANTED),
                    ),
                )
            }
            add(setting(recording, Preferences.NIGHT_HRV, R.string.phone_settings_night_hrv, onOff, info = text(R.string.settings_night_hrv_explained)))
            if (pulseWaveAvailable) {
                add(setting(recording, Preferences.PULSE_WAVE_LOG, R.string.phone_settings_pulse_wave, onOff, info = text(R.string.settings_pulse_wave_explained)))
            }
            add(setting(recording, Preferences.DAYTIME_HRV, R.string.phone_settings_daytime_hrv, onOff, info = text(R.string.settings_daytime_hrv_explained)))
            if (platformMotionAvailable) {
                add(
                    setting(
                        recording, Preferences.PLATFORM_MOTION, R.string.phone_settings_platform_motion, onOff,
                        info = text(R.string.settings_platform_motion_explained),
                    ),
                )
            }
            val workouts = R.string.phone_settings_area_workouts
            add(setting(workouts, Preferences.AUTO_PAUSE, R.string.phone_settings_auto_pause, onOff, info = text(R.string.settings_auto_pause_explained)))
            add(setting(workouts, Preferences.AUTO_DETECT, R.string.phone_settings_auto_detect, onOff, info = text(R.string.settings_auto_detect_explained)))
            // As on the watch: starting by itself follows detecting.
            if (on(Preferences.AUTO_DETECT)) {
                add(setting(workouts, Preferences.AUTO_START, R.string.phone_settings_auto_start, onOff, info = text(R.string.settings_auto_start_explained)))
            }
            add(
                setting(
                    workouts, Preferences.RUNNING_DYNAMICS, R.string.phone_settings_running_dynamics, onOff,
                    info = text(R.string.settings_running_dynamics_explained),
                ),
            )
            add(
                setting(
                    workouts, Preferences.POOL_LENGTH, R.string.phone_settings_pool_length,
                    Control.Choice(Preferences.POOL_LENGTHS.map { Option(it.toString(), context.getString(R.string.settings_pool_length_metres, it)) }),
                    info = text(R.string.settings_pool_length_explained),
                ),
            )
            if (sweatLossListed) {
                add(setting(workouts, Preferences.SWEAT_LOSS, R.string.phone_settings_sweat_loss, onOff, info = text(R.string.settings_sweat_loss_explained)))
            }
            // As on the watch: only a debuggable build keeps the file, the only one adb reads.
            if (rawMotionAvailable) {
                add(setting(workouts, Preferences.RECORD_MOTION, R.string.phone_settings_record_motion, onOff, info = text(R.string.settings_record_motion_explained)))
            }
            val goalsInfo = text(R.string.phone_settings_goals_explained)
            val noGoal = Option(Preferences.OFF, text(R.string.phone_settings_goal_none))
            fun goal(key: String, title: Int, range: IntRange, clearable: Boolean) =
                setting(goals, key, title, Control.Number(range.first, range.last, noGoal.takeIf { clearable }), info = goalsInfo)
            add(goal(Preferences.GOAL_STEPS, R.string.phone_settings_goal_steps, Preferences.STEP_GOAL_RANGE, clearable = true))
            add(goal(Preferences.GOAL_ACTIVE_KCAL, R.string.phone_settings_goal_active_kcal, Preferences.ACTIVE_KCAL_GOAL_RANGE, clearable = true))
            add(goal(Preferences.GOAL_WATER_ML, R.string.phone_settings_goal_water_ml, Preferences.WATER_GOAL_RANGE, clearable = false))
            // Under the goals: the hours and days follow the switch, as on the watch.
            val move = R.string.settings_toggle_move_reminder
            add(setting(move, Preferences.MOVE_REMINDER, R.string.settings_toggle_move_reminder, onOff, info = text(R.string.settings_move_reminder_hours_explained)))
            if (on(Preferences.MOVE_REMINDER)) {
                // Each range ends at the other hour, so the phone's field refuses a start after the end.
                val hours = preferences.moveHours
                add(setting(move, Preferences.MOVE_START_HOUR, R.string.phone_settings_move_from, Control.Number(0, hours.endHour - 1)))
                add(setting(move, Preferences.MOVE_END_HOUR, R.string.phone_settings_move_until, Control.Number(hours.startHour + 1, 24)))
                val locale = context.resources.configuration.locales[0]
                DayOfWeek.entries.forEach { day ->
                    val key = Preferences.moveDay(day.value)
                    add(Setting(key, text(move), day.getDisplayName(TextStyle.FULL_STANDALONE, locale), held.getValue(key), onOff))
                }
            }
            add(
                setting(
                    R.string.phone_settings_area_display, Preferences.UNIT_SYSTEM, R.string.settings_units,
                    Control.Choice(
                        listOf(
                            Option(Preferences.METRIC, text(R.string.settings_units_metric)),
                            Option(Preferences.IMPERIAL, text(R.string.settings_units_imperial)),
                        ),
                    ),
                ),
            )
        }
    }

    /**
     * A source's setting as a choice of the sources the watch offers now, by its own labels; a
     * source that needs a grant only the watch can ask for is offered once the grant is in.
     * Nothing without a choice to make.
     */
    private fun sourceSetting(
        context: Context,
        area: Int,
        key: String,
        title: Int,
        sources: List<SourceChoice>,
        abilities: WatchAbilities,
        held: Map<String, String>,
    ): Setting? {
        val options = sources
            .filter { it.permission == null || it.id in abilities.offered }
            .map { Option(WearPreferenceCodec.source(it.id), context.getString(it.label)) }
        if (options.size < 2) return null
        return Setting(key, context.getString(area), context.getString(title), held.getValue(key), Control.Choice(options))
    }
}
