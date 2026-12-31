package app.ftbtv.core.ui.components

import app.ftbtv.core.data.net.ServerAddress
import coil3.intercept.Interceptor
import coil3.request.ErrorResult
import coil3.request.ImageResult
import java.io.IOException

/**
 * Image addresses come from the server. Coil would also open files, content providers and app resources; this lets only
 * web addresses through. Every client's ImageLoader has it.
 */
object WebImagesOnly : Interceptor {
    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val address = chain.request.data.toString()
        if (ServerAddress.webUrl(address) == null) {
            return ErrorResult(null, chain.request, IOException("Not a web address"))
        }
        return chain.proceed()
    }
}
