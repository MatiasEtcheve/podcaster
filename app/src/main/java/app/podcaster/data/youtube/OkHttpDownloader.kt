package app.podcaster.data.youtube

import com.github.kiulian.downloader.http.HttpTransport
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.InputStream

internal class OkHttpDownloader(private val client: OkHttpClient) : HttpTransport {
    override fun send(request: HttpTransport.Request): HttpTransport.Response {
        val builder = okhttp3.Request.Builder()
            .url(request.url())
            .method(request.method(), request.body()?.toRequestBody())
        request.headers().forEach { (key, value) -> builder.header(key, value) }

        // The extractor reads the body and owns the response until close().
        val response = client.newCall(builder.build()).execute()
        return object : HttpTransport.Response {
            override fun status() = response.code
            override fun header(name: String) = response.header(name)
            override fun body(): InputStream = checkNotNull(response.body).byteStream()
            override fun close() = response.close()
        }
    }
}
