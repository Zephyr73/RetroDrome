package code.name.monkey.retromusic

import androidx.room.Room
import code.name.monkey.retromusic.auto.AutoMusicProvider
import code.name.monkey.retromusic.cast.RetroWebServer
import code.name.monkey.retromusic.db.MIGRATION_23_24
import code.name.monkey.retromusic.db.RetroDatabase
import code.name.monkey.retromusic.fragments.LibraryViewModel
import code.name.monkey.retromusic.fragments.albums.AlbumDetailsViewModel
import code.name.monkey.retromusic.fragments.artists.ArtistDetailsViewModel
import code.name.monkey.retromusic.fragments.genres.GenreDetailsViewModel
import code.name.monkey.retromusic.fragments.playlists.PlaylistDetailsViewModel
import code.name.monkey.retromusic.model.Genre
import code.name.monkey.retromusic.network.provideDefaultCache
import code.name.monkey.retromusic.network.provideLastFmRest
import code.name.monkey.retromusic.network.provideLastFmRetrofit
import code.name.monkey.retromusic.network.provideLrclib
import code.name.monkey.retromusic.network.provideNetease
import code.name.monkey.retromusic.network.provideOkHttp
import code.name.monkey.retromusic.repository.*
import org.koin.android.ext.koin.androidContext
import org.koin.androidx.viewmodel.dsl.viewModel
import org.koin.dsl.bind
import org.koin.dsl.module

val networkModule = module {

    factory {
        provideDefaultCache()
    }
    factory {
        provideOkHttp(get(), get())
    }
    single {
        provideLastFmRetrofit(get())
    }
    single {
        provideLastFmRest(get())
    }
}

private val roomModule = module {

    single {
        Room.databaseBuilder(androidContext(), RetroDatabase::class.java, "playlist.db")
            .addMigrations(MIGRATION_23_24)
            .build()
    }

    factory {
        get<RetroDatabase>().playlistDao()
    }

    factory {
        get<RetroDatabase>().playCountDao()
    }

    factory {
        get<RetroDatabase>().historyDao()
    }

    single {
        RealRoomRepository(get(), get(), get())
    } bind RoomRepository::class
}

private val catalogModule = module {
    single {
        Room.databaseBuilder(
            androidContext(),
            code.name.monkey.retromusic.db.catalog.MusicCatalogDatabase::class.java,
            "music_catalog.db"
        ).fallbackToDestructiveMigration(true).build()
    }

    factory {
        get<code.name.monkey.retromusic.db.catalog.MusicCatalogDatabase>().unifiedMusicDao()
    }

    single {
        code.name.monkey.retromusic.db.catalog.MusicCatalogSyncEngine(
            context = androidContext(),
            dao = get(),
            subsonicRepo = get()
        )
    }
}
private val autoModule = module {
    single {
        AutoMusicProvider(
            androidContext(),
            get(),
            get(),
            get(),
            get(),
            get(),
            get()
        )
    }
}
private val mainModule = module {
    single {
        androidContext().contentResolver
    }
    single {
        RetroWebServer(get())
    }
}
private val dataModule = module {
    single {
        RealSubsonicRepository()
    } bind SubsonicRepository::class

    single {
        RealRepository(
            get(),
            get(),
            get(),
            get(),
            get(),
            get(),
            get(),
            get(),
            get(),
            get(),
            get(),
            get(),
            get(),
            get(),
            get(),
        )
    } bind Repository::class

    single {
        RealSongRepository(get())
    } bind SongRepository::class

    single {
        RealGenreRepository(get(), get())
    } bind GenreRepository::class

    single {
        RealAlbumRepository(get())
    } bind AlbumRepository::class

    single {
        RealArtistRepository(get(), get())
    } bind ArtistRepository::class

    single {
        RealPlaylistRepository(get())
    } bind PlaylistRepository::class

    single {
        RealTopPlayedRepository(get(), get(), get(), get())
    } bind TopPlayedRepository::class

    single {
        RealLastAddedRepository(
            get(),
            get(),
            get()
        )
    } bind LastAddedRepository::class

    single {
        RealSearchRepository(
            get(),
            get(),
            get(),
            get(),
            get()
        )
    }
    single {
        RealLocalDataRepository(get())
    } bind LocalDataRepository::class
}

private val viewModules = module {

    viewModel {
        LibraryViewModel(get())
    }

    viewModel { (albumId: Long) ->
        AlbumDetailsViewModel(
            get(),
            albumId
        )
    }

    viewModel { (artistId: Long?, artistName: String?) ->
        ArtistDetailsViewModel(
            get(),
            artistId,
            artistName
        )
    }

    viewModel { (playlistId: Long) ->
        PlaylistDetailsViewModel(
            get(),
            playlistId
        )
    }

    viewModel { (genre: Genre) ->
        GenreDetailsViewModel(
            get(),
            genre
        )
    }
}

private val lyricsModule = module {
    single {
        provideLrclib(get())
    }

    single {
        provideNetease(get())
    }

    single {
        Room.databaseBuilder(
            androidContext(),
            code.name.monkey.retromusic.db.lyrics.LyricsCacheDatabase::class.java,
            "lyrics_cache.db"
        )
            .addMigrations(
                code.name.monkey.retromusic.db.lyrics.LyricsCacheDatabase.MIGRATION_1_2,
                code.name.monkey.retromusic.db.lyrics.LyricsCacheDatabase.MIGRATION_2_3,
                code.name.monkey.retromusic.db.lyrics.LyricsCacheDatabase.MIGRATION_3_4,
                code.name.monkey.retromusic.db.lyrics.LyricsCacheDatabase.MIGRATION_4_5,
                code.name.monkey.retromusic.db.lyrics.LyricsCacheDatabase.MIGRATION_5_6,
                code.name.monkey.retromusic.db.lyrics.LyricsCacheDatabase.MIGRATION_6_7
            )
            .fallbackToDestructiveMigration(true)
            .build()
    }

    factory {
        get<code.name.monkey.retromusic.db.lyrics.LyricsCacheDatabase>().cachedLyricsDao()
    }

    single {
        code.name.monkey.retromusic.repository.LyricsRepository(get(), get(), get())
    }

    viewModel {
        code.name.monkey.retromusic.fragments.lyrics.LyricsViewModel(get())
    }
}

val appModules = listOf(mainModule, dataModule, autoModule, viewModules, networkModule, roomModule, catalogModule, lyricsModule)