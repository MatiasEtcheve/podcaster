package app.podcaster

import android.app.Application
import app.podcaster.data.db.PodcasterDatabase
import app.podcaster.data.download.EpisodeDownloadManager
import app.podcaster.data.repository.PodcasterRepository
import app.podcaster.data.sync.FeedRefreshWorker
import app.podcaster.data.youtube.NewPipeYouTubeExtractor
import app.podcaster.data.youtube.OkHttpDownloader
import app.podcaster.data.youtube.SponsorBlockClient
import app.podcaster.playback.PlaybackController
import okhttp3.OkHttpClient
import org.schabi.newpipe.extractor.NewPipe
import java.util.concurrent.TimeUnit

class AppContainer(app: Application) {
    val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    val database: PodcasterDatabase = PodcasterDatabase.build(app)
    val extractor: NewPipeYouTubeExtractor = NewPipeYouTubeExtractor(httpClient)
    val sponsorBlock: SponsorBlockClient = SponsorBlockClient(httpClient)
    val repository: PodcasterRepository = PodcasterRepository(database, extractor)
    val downloadManager: EpisodeDownloadManager = EpisodeDownloadManager(app, repository, httpClient)
    val playback: PlaybackController = PlaybackController(app, repository, downloadManager, sponsorBlock, httpClient)
}

class PodcasterApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        NewPipe.init(OkHttpDownloader(container.httpClient))
        FeedRefreshWorker.schedule(this)
    }
}
