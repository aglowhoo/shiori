package app.shiori.data

import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import okhttp3.OkHttpClient

/**
 * 一覧などの画像を、アプリの名前を付けて読み込む。
 * Wikipediaのように、名乗らないアプリからの読み込みを断るサイトがある。
 */
fun nameImageRequests() = SingletonImageLoader.setSafe { context ->
    val client = OkHttpClient.Builder()
        .addInterceptor { it.proceed(it.request().newBuilder().header("User-Agent", OWN_NAME).build()) }
        .build()
    ImageLoader.Builder(context)
        .components { add(OkHttpNetworkFetcherFactory(callFactory = { client })) }
        .build()
}
