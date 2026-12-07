package testsupport

import io.ktor.client.call.HttpClientCall
import io.ktor.client.statement.HttpResponse
import io.ktor.http.Headers
import io.ktor.http.HttpProtocolVersion
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.util.date.GMTDate
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.InternalAPI
import kotlin.coroutines.EmptyCoroutineContext

/**
 * Builds an empty synthetic response with the given status. Intended for tests of the error
 * extraction path, which only needs a status code and an identity to associate a body with.
 */
fun createErrorResponse(statusCode: HttpStatusCode): HttpResponse = SyntheticErrorResponse(statusCode)

/**
 * Minimal [HttpResponse] used by tests to associate an error body with a status code. It does not
 * represent a real network call, so [call] is intentionally unavailable.
 */
@OptIn(InternalAPI::class)
private class SyntheticErrorResponse(
    override val status: HttpStatusCode,
) : HttpResponse() {
    override val call: HttpClientCall
        get() = error("Synthetic response has no HTTP call")

    override val version: HttpProtocolVersion = HttpProtocolVersion.HTTP_1_1
    override val requestTime: GMTDate = GMTDate()
    override val responseTime: GMTDate = GMTDate()
    override val headers: Headers = headersOf()
    override val coroutineContext = EmptyCoroutineContext
    override val rawContent: ByteReadChannel get() = ByteReadChannel(ByteArray(0))
}
