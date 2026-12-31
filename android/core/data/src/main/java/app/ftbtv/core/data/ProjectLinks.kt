package app.ftbtv.core.data

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Web pages of the project this build came from. The address is compiled in ([BuildInfo.repoUrl]), so unlike anything a
 * server sends it can be trusted. Everything is null when none was compiled in, or it isn't an https address.
 */
class ProjectLinks(repoUrl: String) {
    /** The source code. */
    val repo: String? = repoUrl.trim().trimEnd('/').takeIf { it.toHttpUrlOrNull()?.isHttps == true }

    /** Ready-made builds. */
    val releases: String? = repo?.let { "$it/releases" }
}
