package app.podcaster.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        ChannelEntity::class,
        EpisodeEntity::class,
        QueueEntity::class,
        RecentSearchEntity::class,
    ],
    version = 1,
    exportSchema = false,
)
abstract class PodcasterDatabase : RoomDatabase() {
    abstract fun channelDao(): ChannelDao
    abstract fun episodeDao(): EpisodeDao
    abstract fun queueDao(): QueueDao
    abstract fun recentSearchDao(): RecentSearchDao

    companion object {
        fun build(context: Context): PodcasterDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                PodcasterDatabase::class.java,
                "podcaster.db",
            )
                .fallbackToDestructiveMigration(dropAllTables = true)
                .build()
    }
}
