package app.ftbtv.core.data.repo

import app.ftbtv.core.data.api.FtbtvApi
import app.ftbtv.core.model.AppRelease
import app.ftbtv.core.model.Health

class AppRepository(private val api: FtbtvApi) {
    suspend fun health(): Health = api.health()

    /** Returns the newer release, or null if [currentVersionCode] is the latest. */
    suspend fun checkForUpdate(currentVersionCode: Int): AppRelease? =
        api.appUpdate(currentVersionCode).latest?.takeIf { it.versionCode > currentVersionCode }
}
