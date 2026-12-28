package app.podcaster

import android.app.Application
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import app.podcaster.data.db.PodcasterDatabase
import app.podcaster.data.download.EpisodeDownloadManager
import app.podcaster.data.repository.PodcasterRepository
import app.podcaster.data.settings.SettingsRepository
import app.podcaster.data.sync.FeedRefreshWorker
import app.podcaster.data.youtube.NewPipeYouTubeExtractor
import app.podcaster.data.youtube.OkHttpDownloader
import app.podcaster.data.youtube.SponsorBlockClient
import app.podcaster.playback.EpisodePreCacher
import app.podcaster.playback.PlaybackController
import app.podcaster.playback.PodcasterMediaFactories
import app.podcaster.playback.RepositoryStreamUrlResolver
import okhttp3.OkHttpClient
import org.schabi.newpipe.extractor.NewPipe
import java.io.File
import java.util.concurrent.TimeUnit

@OptIn(UnstableApi::class)
class AppContainer(app: Application) {
    val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    val mediaCacheDir: File = File(app.cacheDir, "media_cache").apply { mkdirs() }
    val mediaCache: SimpleCache = SimpleCache(
        mediaCacheDir,
        LeastRecentlyUsedCacheEvictor(150L * 1024L * 1024L), // 150 MiB LRU audio cache
        StandaloneDatabaseProvider(app),
    )

    val settings: SettingsRepository = SettingsRepository(app)
    val database: PodcasterDatabase = PodcasterDatabase.build(app)
    val extractor: NewPipeYouTubeExtractor = NewPipeYouTubeExtractor(httpClient)
    val sponsorBlock: SponsorBlockClient = SponsorBlockClient(httpClient)
    val repository: PodcasterRepository = PodcasterRepository(database, extractor)
    val downloadManager: EpisodeDownloadManager =
        EpisodeDownloadManager(app, repository, settings, httpClient, mediaCacheDir)

    val streamCacheDataSourceFactory = PodcasterMediaFactories.createStreamCacheDataSourceFactory(
        mediaCache = mediaCache,
        httpClient = httpClient,
        resolver = RepositoryStreamUrlResolver(repository),
    )
    val playbackDataSourceFactory =
        PodcasterMediaFactories.createPlaybackDataSourceFactory(streamCacheDataSourceFactory)
    val episodePreCacher = EpisodePreCacher(mediaCache, streamCacheDataSourceFactory)

    val playback: PlaybackController =
        PlaybackController(app, repository, downloadManager, sponsorBlock, settings, episodePreCacher)

    fun clearMediaCache() {
        episodePreCacher.cancel()
        for (key in mediaCache.keys.toList()) {
            runCatching { mediaCache.removeResource(key) }
        }
    }
}

class PodcasterApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        NewPipe.init(OkHttpDownloader(container.httpClient))
        if (container.settings.settings.value.backgroundRefreshEnabled) {
            FeedRefreshWorker.schedule(this)
        } else {
            FeedRefreshWorker.cancel(this)
        }
    }
}
