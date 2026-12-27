package com.example.jellytune

/** App constants used at runtime (the build-time name and version are in gradle.properties / project.yml). */
object AppInfo {
    /** Display name; also the name of the default download folder. Keep in sync with app.name in gradle.properties. */
    const val NAME = "JellyTune"

    /** Client name sent to the Jellyfin server in the Authorization header. */
    const val CLIENT = "JellyTune"

    /** Suffix of a file that is still being downloaded. */
    const val PART_SUFFIX = ".jellytune-part"
}
