package code.name.monkey.retromusic.network.subsonic

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

object SubsonicClientFactory {
    private const val API_VERSION = "1.16.1"
    private const val CLIENT_NAME = "RetroDrome"

    @Volatile
    private var cachedApi: SubsonicApi? = null
    @Volatile
    private var cachedClient: OkHttpClient? = null
    @Volatile
    private var lastUrl: String? = null
    @Volatile
    private var lastUser: String? = null
    @Volatile
    private var lastPass: String? = null
    @Volatile
    private var lastAllowSelfSigned: Boolean? = null

    private val random = SecureRandom()

    fun generateSalt(length: Int = 8): String {
        val allowedChars = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"
        return (1..length)
            .map { allowedChars[random.nextInt(allowedChars.length)] }
            .joinToString("")
    }

    fun md5Hex(input: String): String {
        val md = MessageDigest.getInstance("MD5")
        val digest = md.digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun buildStreamUrl(songId: String): String {
        val baseUrl = SubsonicPreferences.serverUrl
        if (baseUrl.isBlank()) return ""
        val cleanBase = baseUrl.trimEnd('/')
        val salt = generateSalt()
        val token = md5Hex(SubsonicPreferences.password + salt)
        return "$cleanBase/rest/stream.view".toHttpUrlOrNull()?.newBuilder()
            ?.addQueryParameter("id", songId)
            ?.addQueryParameter("u", SubsonicPreferences.username)
            ?.addQueryParameter("t", token)
            ?.addQueryParameter("s", salt)
            ?.addQueryParameter("v", API_VERSION)
            ?.addQueryParameter("c", CLIENT_NAME)
            ?.build()
            ?.toString()
            ?: ""
    }

    /** Stable cover-art URL without per-call random salt so Glide can cache cleanly; auth is added by [SubsonicAuthInterceptor]. */
    fun buildCoverArtBaseUrl(id: String, size: Int = 500): String {
        val baseUrl = SubsonicPreferences.serverUrl
        if (baseUrl.isBlank() || id.isBlank()) return ""
        val cleanBase = baseUrl.trimEnd('/')
        return "$cleanBase/rest/getCoverArt.view".toHttpUrlOrNull()?.newBuilder()
            ?.addQueryParameter("id", id)
            ?.addQueryParameter("size", size.toString())
            ?.build()
            ?.toString()
            ?: ""
    }

    fun buildCoverArtUrl(id: String, size: Int = 500): String {
        val baseUrl = SubsonicPreferences.serverUrl
        if (baseUrl.isBlank() || id.isBlank()) return ""
        val cleanBase = baseUrl.trimEnd('/')
        val salt = generateSalt()
        val token = md5Hex(SubsonicPreferences.password + salt)
        return "$cleanBase/rest/getCoverArt.view".toHttpUrlOrNull()?.newBuilder()
            ?.addQueryParameter("id", id)
            ?.addQueryParameter("size", size.toString())
            ?.addQueryParameter("u", SubsonicPreferences.username)
            ?.addQueryParameter("t", token)
            ?.addQueryParameter("s", salt)
            ?.addQueryParameter("v", API_VERSION)
            ?.addQueryParameter("c", CLIENT_NAME)
            ?.build()
            ?.toString()
            ?: ""
    }

    private class SubsonicAuthInterceptor : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val originalRequest = chain.request()
            val originalUrl = originalRequest.url

            val password = SubsonicPreferences.password
            val salt = generateSalt()
            val token = md5Hex(password + salt)

            val urlBuilder = originalUrl.newBuilder()
                .setQueryParameter("u", SubsonicPreferences.username)
                .setQueryParameter("t", token)
                .setQueryParameter("s", salt)
                .setQueryParameter("v", API_VERSION)
                .setQueryParameter("c", CLIENT_NAME)

            // Binary endpoints like getCoverArt.view must not request JSON format
            if (!originalUrl.encodedPath.endsWith("getCoverArt.view") &&
                !originalUrl.encodedPath.endsWith("stream.view")
            ) {
                urlBuilder.setQueryParameter("f", "json")
            }

            val newRequest = originalRequest.newBuilder()
                .url(urlBuilder.build())
                .build()

            return try {
                chain.proceed(newRequest)
            } catch (e: SecurityException) {
                throw IOException("Network security error: ${e.message}", e)
            }
        }
    }

    @Synchronized
    fun getOkHttpClient(): OkHttpClient {
        val allowSelfSigned = SubsonicPreferences.allowSelfSignedSsl
        val existing = cachedClient
        if (existing != null && lastAllowSelfSigned == allowSelfSigned) {
            return existing
        }
        val client = createOkHttpClient(allowSelfSigned)
        cachedClient = client
        lastAllowSelfSigned = allowSelfSigned
        return client
    }

    @Synchronized
    fun getApi(): SubsonicApi? {
        val currentUrl = SubsonicPreferences.serverUrl
        val currentUser = SubsonicPreferences.username
        val currentPass = SubsonicPreferences.password
        val allowSelfSigned = SubsonicPreferences.allowSelfSignedSsl

        if (currentUrl.isBlank()) return null

        if (cachedApi != null &&
            currentUrl == lastUrl &&
            currentUser == lastUser &&
            currentPass == lastPass &&
            allowSelfSigned == lastAllowSelfSigned
        ) {
            return cachedApi
        }

        val formattedBaseUrl = if (currentUrl.endsWith("/")) currentUrl else "$currentUrl/"
        val okHttpClient = getOkHttpClient()

        return try {
            val retrofit = Retrofit.Builder()
                .baseUrl(formattedBaseUrl)
                .client(okHttpClient)
                .addConverterFactory(GsonConverterFactory.create())
                .build()

            val api = retrofit.create(SubsonicApi::class.java)
            cachedApi = api
            lastUrl = currentUrl
            lastUser = currentUser
            lastPass = currentPass
            api
        } catch (_: Exception) {
            null
        }
    }

    @Synchronized
    fun invalidate() {
        cachedApi = null
        cachedClient = null
    }

    private fun createOkHttpClient(allowSelfSigned: Boolean): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .addInterceptor(SubsonicAuthInterceptor())
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)

        if (allowSelfSigned) {
            try {
                val trustAllCerts = arrayOf<TrustManager>(object : X509TrustManager {
                    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
                    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
                    override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf()
                })
                val sslContext = SSLContext.getInstance("TLS")
                sslContext.init(null, trustAllCerts, SecureRandom())
                builder.sslSocketFactory(sslContext.socketFactory, trustAllCerts[0] as X509TrustManager)
                builder.hostnameVerifier { _, _ -> true }
            } catch (_: Exception) {
                // Fall back to standard TLS verification if custom trust manager fails
            }
        }

        return builder.build()
    }
}
