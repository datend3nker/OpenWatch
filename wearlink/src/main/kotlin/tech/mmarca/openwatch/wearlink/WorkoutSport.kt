package tech.mmarca.openwatch.wearlink

/**
 * The sports the watch records, with the facts both apps need about each:
 * the phone's entry form reads the same table, so a sport is described once.
 * Names and icons stay in the apps' string resources.
 *
 * [gps], [distance] and [elevation] are what the phone's form offers for the
 * sport. [steps] and [floors] are what the watch counts while it records.
 * The watch measures a distance only with GPS; the phone derives an indoor
 * one afterwards.
 *
 * [savesGps] marks a sport recorded for a whole day at a time with the GPS in its
 * saving mode (a longer fix interval, no route kept, see `GpsSaver` in the watch app's
 * recording core), on whatever the watch's setting says. [autoPause] is whether the
 * sport pauses by itself when the wearer stops: false where a stop is part of the
 * activity (a lift ride). Health Connect has no cross-country type of its own, so the
 * cross-country sports (classic, skating) take [EXERCISE_TYPE_SKIING] too, with
 * their own [id], `gps = true`, `steps = false`, no [savesGps] and [autoPause] left on;
 * [fromExerciseType] gives the first of them, so the watch names the others in the workout's header
 * ([WearLinkWorkout.sportId]).
 */
enum class WorkoutSport(
    /** The phone's entry type id. Stored in its preferences, so never renamed. */
    val id: String,
    /** The Health Connect `EXERCISE_TYPE_*` value, which is also what the wire carries. */
    val exerciseType: Int,
    val gps: Boolean,
    val distance: Boolean,
    val elevation: Boolean,
    val steps: Boolean,
    val floors: Boolean = false,
    val savesGps: Boolean = false,
    val autoPause: Boolean = gps,
) {
    WALKING("79", 79, gps = true, distance = true, elevation = true, steps = true),
    RUNNING("56", 56, gps = true, distance = true, elevation = true, steps = true),
    HIKING("37", 37, gps = true, distance = true, elevation = true, steps = true),
    BIKING("8", 8, gps = true, distance = true, elevation = true, steps = false),

    /** Downhill (alpine) skiing: Health Connect's `EXERCISE_TYPE_SKIING` (61), its only skiing type besides snowboarding. */
    DOWNHILL_SKIING("61", 61, gps = true, distance = true, elevation = true, steps = false, savesGps = true, autoPause = false),

    /** Snowboarding: Health Connect's `EXERCISE_TYPE_SNOWBOARDING` (62), recorded like downhill skiing. */
    SNOWBOARDING("62", 62, gps = true, distance = true, elevation = true, steps = false, savesGps = true, autoPause = false),

    /** Cross-country skiing, classic: Health Connect's skiing (61) too, told from downhill by its [id] (see [WearLinkWorkout.sportId]). */
    CROSS_COUNTRY_CLASSIC("xc_classic", 61, gps = true, distance = true, elevation = true, steps = false),

    /** Cross-country skiing, skating: the same, with its own [id]. */
    CROSS_COUNTRY_SKATING("xc_skating", 61, gps = true, distance = true, elevation = true, steps = false),

    TREADMILL("treadmill", 57, gps = false, distance = true, elevation = false, steps = true),
    STAIR_CLIMBING("68", 68, gps = false, distance = true, elevation = true, steps = true, floors = true),
    STAIR_CLIMBING_MACHINE("69", 69, gps = false, distance = true, elevation = false, steps = false),
    STATIONARY_BIKE("stationary_bike", 9, gps = false, distance = true, elevation = false, steps = false),
    ELLIPTICAL("25", 25, gps = false, distance = true, elevation = false, steps = false),
    ROWING_MACHINE("54", 54, gps = false, distance = true, elevation = false, steps = false),
    STRENGTH_TRAINING("70", 70, gps = false, distance = false, elevation = false, steps = false),
    HIIT("36", 36, gps = false, distance = false, elevation = false, steps = false),
    YOGA("83", 83, gps = false, distance = false, elevation = false, steps = false),
    PILATES("48", 48, gps = false, distance = false, elevation = false, steps = false),
    STRETCHING("71", 71, gps = false, distance = false, elevation = false, steps = false),
    DANCING("16", 16, gps = false, distance = false, elevation = false, steps = false),
    SWIMMING_POOL("74", 74, gps = false, distance = false, elevation = false, steps = false),
    VOLLEYBALL("78", 78, gps = false, distance = false, elevation = false, steps = false),
    OTHER_WORKOUT("0", 0, gps = false, distance = false, elevation = false, steps = false),
    ;

    /** True for a sport where speed reads as pace (on foot), false where it reads as km/h. */
    val pace: Boolean get() = gps && steps

    /** The id a workout's header carries when the exercise type alone names another sport ([fromExerciseType]); null otherwise. */
    val headerId: String? get() = id.takeIf { fromExerciseType(exerciseType) != this }

    /** Cross-country skiing: no ski-day minutes are published for it, and its descents are no snow speed. */
    val crossCountry: Boolean get() = this == CROSS_COUNTRY_CLASSIC || this == CROSS_COUNTRY_SKATING

    companion object {
        /** The first sport for a wire or Health Connect type (skiing 61 is downhill), or null for a type the watch does not record. */
        fun fromExerciseType(exerciseType: Int): WorkoutSport? = entries.firstOrNull { it.exerciseType == exerciseType }

        fun fromId(id: String?): WorkoutSport? = entries.firstOrNull { it.id == id }
    }
}
