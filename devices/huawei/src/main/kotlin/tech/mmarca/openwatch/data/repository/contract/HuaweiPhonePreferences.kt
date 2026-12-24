package tech.mmarca.openwatch.data.repository.contract

/**
 * What a Huawei band is told of the app's own choices: the units its screens use. The app's
 * `OpenWatchPreferences` implements it, as it implements `BodyProfilePreferences`.
 */
interface HuaweiPhonePreferences {
    /** Imperial units on the screens, OpenVitals' choice while it decides them: Fahrenheit on the band. */
    val imperialUnits: Boolean
}
