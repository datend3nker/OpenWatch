package tech.mmarca.openwatch.wear.workout

import tech.mmarca.openwatch.wearlink.WearLinkWorkoutControl

/**
 * The phone's positions a workout takes of [fixes], oldest first, each at the watch's own time: accurate enough, and
 * accepted by [switch] with the steps counted up to it ([stepsAt]).
 */
internal fun PhoneGpsSwitch.take(fixes: List<WearLinkWorkoutControl.PhoneFix>, heardAt: Long, stepsAt: (Long) -> Long): List<WorkoutFix> =
    fixes.mapNotNull { phone ->
        if ((phone.accuracyMetres ?: 0.0) > WorkoutTracker.MAX_ACCURACY_METRES) return@mapNotNull null
        val at = heardAt - phone.ageMillis
        if (!onPhoneFix(at, phone.latitude, phone.longitude, stepsAt(at))) return@mapNotNull null
        WorkoutFix(at, phone.latitude, phone.longitude, phone.altitudeMetres, phone.accuracyMetres, phone.speedMetresPerSecond)
    }
