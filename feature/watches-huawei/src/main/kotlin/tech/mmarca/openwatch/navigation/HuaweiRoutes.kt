package tech.mmarca.openwatch.navigation

import kotlinx.serialization.Serializable

/*
 * The Huawei band's own destinations, which its panel opens through DeviceScreenHost.navigate
 * and its screens read back with toRoute. The app's graph holds them.
 */

/** What the band measures that Health Connect has no type for. */
@Serializable
data class HuaweiBandData(val deviceId: String)

/** The band's alarms. */
@Serializable
data class HuaweiBandAlarms(val deviceId: String)

/** The band's own settings. */
@Serializable
data class HuaweiSettings(val deviceId: String)

/** The band's watch faces. */
@Serializable
data class HuaweiBandFaces(val deviceId: String)
