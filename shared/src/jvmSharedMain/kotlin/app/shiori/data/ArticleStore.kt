package app.shiori.data

import app.shiori.model.ArticleBlock
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import org.jsoup.nodes.Element

private const val MAX_PAGE_BYTES = 8L * 1024 * 1024
private const val MAX_PICTURE_BYTES = 30L * 1024 * 1024
private const val MAX_PICTURES = 100
/** これより重い画像は、画面で見るのに足りる大きさに縮める */
private const val HEAVY_BYTES = 600 * 1024
private const val PICTURE_WIDTH = 1600
/** 縮められない重い画像（動くGIFなど）は残さない。画面では元のURLから読む */
private const val MAX_KEPT_BYTES = 8 * 1024 * 1024
private const val HTML_ENTRY = "article.html"
/** 画像のファイル名。URLから作った16進数の名前 */
private val PICTURE_NAME = Regex("[0-9a-f]{32}")

/** スクリプトで中身を組み立てるページを、組み立て終わったHTMLにする */
fun interface PageRenderer {
    suspend fun render(url: String): String?
}

/** @param root 画像を置く場所。ブックマークごとにフォルダを分ける */
class ArticleStore(
    private val root: File,
    client: OkHttpClient = OkHttpClient(),
    private val renderer: PageRenderer = PageRenderer { null },
) : ArticleSource {
    private val client = client.newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .callTimeout(40, TimeUnit.SECONDS)
        .build()

    override suspend fun fetch(id: String, url: String): ArticleResult = withContext(Dispatchers.IO) {
        when (val page = client.loadPage(url, MAX_PAGE_BYTES)) {
            is Page.Html -> {
                val location = page.document.location()
                val body = page.document.extractArticle()
                    ?: renderer.render(location)?.let { Jsoup.parse(it, location).extractArticle() }
                    ?: return@withContext ArticleResult.Unreadable
                body.savePictures(root.resolve(id), location)
                body.ownerDocument()?.outputSettings()?.prettyPrint(false)
                ArticleResult.Found(body.html())
            }
            is Page.Image, Page.Missing -> ArticleResult.Unreadable
            Page.Offline -> ArticleResult.Offline
        }
    }

    override suspend fun parse(id: String, html: String): List<ArticleBlock> = withContext(Dispatchers.Default) {
        val folder = root.resolve(id)
        ArticleParser { url -> folder.resolve(nameOf(url)).takeIf(File::exists)?.path }.parse(Jsoup.parseBodyFragment(html).body())
    }

    override suspend fun keepOnly(ids: Set<String>) = withContext(Dispatchers.IO) {
        root.listFiles().orEmpty().filter { it.name !in ids }.forEach { it.deleteRecursively() }
    }

    override suspend fun pack(id: String, html: String): ByteArray = withContext(Dispatchers.IO) {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            zip.putNextEntry(ZipEntry(HTML_ENTRY))
            zip.write(html.toByteArray())
            root.resolve(id).listFiles().orEmpty().filter { it.isFile && PICTURE_NAME.matches(it.name) }.forEach { file ->
                zip.putNextEntry(ZipEntry(file.name))
                file.inputStream().use { it.copyTo(zip) }
            }
        }
        bytes.toByteArray()
    }

    override suspend fun unpack(id: String, data: ByteArray): String = withContext(Dispatchers.IO) {
        // 全部書き終えてから入れ替え、途中で止まっても前の画像が残るようにする
        val part = root.resolve("$id.part").apply { deleteRecursively(); mkdirs() }
        var html: String? = null
        ZipInputStream(data.inputStream()).use { zip ->
            generateSequence { zip.nextEntry }.forEach { entry ->
                when {
                    entry.name == HTML_ENTRY -> html = zip.readBytes().decodeToString()
                    // 名前で場所を変えられないよう、こちらで付けた形の名前だけを受け取る
                    PICTURE_NAME.matches(entry.name) -> part.resolve(entry.name).outputStream().use { zip.copyTo(it) }
                }
            }
        }
        val folder = root.resolve(id)
        folder.deleteRecursively()
        if (!part.renameTo(folder)) throw IOException("画像を置けませんでした")
        html ?: throw IOException("本文が入っていません")
    }

    /** 画像を保存し、読む画面で場所を空けて待てるよう大きさをHTMLに書く。取れない画像があっても、本文の保存は続ける */
    private suspend fun Element.savePictures(folder: File, referer: String) = coroutineScope {
        val slots = Semaphore(4)
        val pictures = select("img").groupBy { it.attr("src") }.entries.take(MAX_PICTURES)
        val sizes = pictures.map { (url, _) -> async { slots.withPermit { savePicture(url, folder, referer) } } }.awaitAll()
        pictures.zip(sizes).forEach { (picture, size) ->
            // 大きさが分からない形式は、縮尺を決めずに画面で読み込んでから広げる
            if (size == null) return@forEach
            picture.value.forEach { it.attr("width", "${size.first}").attr("height", "${size.second}") }
        }
        // 取り直したときに、もう本文にない画像を残さない
        val used = pictures.map { nameOf(it.key) }.toSet()
        folder.listFiles().orEmpty().filter { it.name !in used }.forEach(File::delete)
    }

    private fun savePicture(url: String, folder: File, referer: String): Pair<Int, Int>? =
        try {
            val request = Request.Builder().url(url).header("Referer", referer).build()
            client.ask(request).use { response ->
                if (!response.isSuccessful) return null
                val source = response.body.source()
                if (source.request(MAX_PICTURE_BYTES + 1)) return null
                var bytes = source.buffer.readByteArray()
                var size = ImageReader.size(bytes)
                if (size == null && response.body.contentType()?.type != "image") return null
                val isGif = bytes.size > 3 && String(bytes, 0, 3, Charsets.ISO_8859_1) == "GIF"
                if (bytes.size > HEAVY_BYTES && !isGif) {
                    ImageReader.shrink(bytes, PICTURE_WIDTH)?.takeIf { it.size < bytes.size }?.let { bytes = it }
                    size = ImageReader.size(bytes) ?: size
                }
                if (bytes.size > MAX_KEPT_BYTES) return null
                folder.mkdirs()
                // 途中で止まっても壊れた画像が残らないよう、書き終えてから名前を付ける
                val part = folder.resolve(nameOf(url) + ".part")
                part.writeBytes(bytes)
                Files.move(part.toPath(), folder.resolve(nameOf(url)).toPath(), StandardCopyOption.REPLACE_EXISTING)
                size
            }
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }

    private fun nameOf(url: String): String =
        MessageDigest.getInstance("SHA-256").digest(url.toByteArray()).take(16).joinToString("") { "%02x".format(it) }
}
