package com.streamnext.app.data

import com.streamnext.app.data.model.PresetStreamingProvider
import com.streamnext.app.data.model.SourceCategory

object PresetSources {
    val accentPalette: List<String> = listOf(
        "#9D34FF",
        "#D946EF",
        "#8B5CF6",
        "#06B6D4",
        "#10B981",
        "#F59E0B"
    )

    /**
     * Catálogo completo de sitios web y repositorios populares predeterminados de cine, series, anime y doramas.
     * Todos vienen habilitados por defecto para maximizar la cobertura y rapidez de búsqueda.
     */
    val presetProviders: List<PresetStreamingProvider> = listOf(
        PresetStreamingProvider(
            id = "preset_cuevana",
            name = "Cuevana 3",
            url = "https://cuevana.gs",
            category = SourceCategory.MOVIES.label,
            description = "Estrenos de películas y series en español latino y subtitulado.",
            accentHex = "#06B6D4",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_cinecalidad",
            name = "CineCalidad",
            url = "https://www.cinecalidad.am",
            category = SourceCategory.MOVIES.label,
            description = "Películas en HD 1080p con audio latino y enlaces directos.",
            accentHex = "#E50914",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_poseidon",
            name = "PoseidonHD2",
            url = "https://www.poseidonhd2.co",
            category = SourceCategory.SERIES.label,
            description = "Amplio catálogo de series y películas actualizadas al día.",
            accentHex = "#8B5CF6",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_pluto_es",
            name = "Pluto TV España",
            url = "https://raw.githubusercontent.com/BuddyChewChew/app-m3u-generator/main/playlists/plutotv_es.m3u",
            category = SourceCategory.LIVE.label,
            description = "Canales en directo de cine, series y entretenimiento en español.",
            accentHex = "#F59E0B",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_sololatino",
            name = "SoloLatino",
            url = "https://sololatino.net",
            category = SourceCategory.MOVIES.label,
            description = "Películas, series y anime en español latino.",
            accentHex = "#10B981",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_seriesflix",
            name = "SeriesFlix",
            url = "https://seriesflixhd.lol",
            category = SourceCategory.SERIES.label,
            description = "Series populares completas por temporadas y episodios.",
            accentHex = "#EC4899",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_flixlatam",
            name = "FlixLatam",
            url = "https://flixlatam.com",
            category = SourceCategory.MOVIES.label,
            description = "Cine y series recientes en múltiples servidores de video.",
            accentHex = "#E50914",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_pelisflix",
            name = "PelisflixHD",
            url = "https://pelisflixhd.win",
            category = SourceCategory.MOVIES.label,
            description = "Catálogo variado de cine en español y versión original.",
            accentHex = "#F59E0B",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_tioplus",
            name = "TioPlus",
            url = "https://tioplus.app",
            category = SourceCategory.SERIES.label,
            description = "Películas, series y animes con reproductores rápidos.",
            accentHex = "#06B6D4",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_cine24h",
            name = "Cine24h",
            url = "https://cine24h.online",
            category = SourceCategory.MOVIES.label,
            description = "Estrenos y clásicos organizados por año y género.",
            accentHex = "#8B5CF6",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_cinehax",
            name = "CineHax",
            url = "https://cinehax.com",
            category = SourceCategory.MOVIES.label,
            description = "Portal de películas y series con búsqueda rápida.",
            accentHex = "#10B981",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_doramasflix",
            name = "Doramasflix",
            url = "https://doramasflix.in",
            category = SourceCategory.SERIES.label,
            description = "Doramas asiáticos y series en español latino/subtitulado.",
            accentHex = "#EC4899",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_lacartoons",
            name = "La Cartoons",
            url = "https://www.lacartoons.com",
            category = SourceCategory.ANIME.label,
            description = "Series animadas y caricaturas clásicas en español.",
            accentHex = "#F59E0B",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_tioanime",
            name = "TioAnime",
            url = "https://tioanime.com",
            category = SourceCategory.ANIME.label,
            description = "Directorio de anime en emisión y series completas.",
            accentHex = "#06B6D4",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_animeflv",
            name = "AnimeFLV",
            url = "https://animeflv.net",
            category = SourceCategory.ANIME.label,
            description = "El portal líder de anime en español con estrenos diarios y series completas.",
            accentHex = "#E50914",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_monoschinos",
            name = "MonosChinos",
            url = "https://monoschinos2.com",
            category = SourceCategory.ANIME.label,
            description = "Anime en alta definición subtitulado y latino.",
            accentHex = "#8B5CF6",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_jkanime",
            name = "JKAnime",
            url = "https://jkanime.net",
            category = SourceCategory.ANIME.label,
            description = "Catálogo masivo de anime clásico y en emisión.",
            accentHex = "#F59E0B",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_gnula",
            name = "Gnula",
            url = "https://gnula.is",
            category = SourceCategory.MOVIES.label,
            description = "Películas y series completas en excelente calidad.",
            accentHex = "#06B6D4",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_repelisplus",
            name = "RepelisPlus",
            url = "https://repelisplus.lat",
            category = SourceCategory.MOVIES.label,
            description = "Cine y series de estreno con múltiples servidores.",
            accentHex = "#10B981",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_animeblix",
            name = "AnimeBlix",
            url = "https://animeblix.com",
            category = SourceCategory.ANIME.label,
            description = "Anime en streaming rápido sin anuncios molestos.",
            accentHex = "#EC4899",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_pelispedia",
            name = "PelisPedia",
            url = "https://www.pelispedia.de",
            category = SourceCategory.MOVIES.label,
            description = "Películas completas subtituladas y en español latino.",
            accentHex = "#8B5CF6",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_iptv_es",
            name = "IPTV España",
            url = "https://iptv-org.github.io/iptv/languages/spa.m3u",
            category = SourceCategory.LIVE.label,
            description = "Lista IPTV abierta con canales en español en vivo.",
            accentHex = "#10B981",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_pelisplushd",
            name = "PelisPlusHD",
            url = "https://pelisplushd.bz",
            category = SourceCategory.MOVIES.label,
            description = "Películas y series en HD con audio latino, castellano y subtitulado.",
            accentHex = "#E50914",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_cuevana_pro",
            name = "Cuevana Pro",
            url = "https://cuevana.biz",
            category = SourceCategory.MOVIES.label,
            description = "Espejo rápido de Cuevana con estrenos recientes y series completas.",
            accentHex = "#06B6D4",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_repelishd",
            name = "RePelisHD",
            url = "https://repelishd.city",
            category = SourceCategory.MOVIES.label,
            description = "Catálogo amplio de cine completo en español latino y HD.",
            accentHex = "#F59E0B",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_pelis28",
            name = "Pelis28",
            url = "https://pelis28.re",
            category = SourceCategory.MOVIES.label,
            description = "Estrenos de cine y clásicos completos con múltiples servidores.",
            accentHex = "#8B5CF6",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_miradetodo",
            name = "MiraDeTodo",
            url = "https://miradetodo.co",
            category = SourceCategory.MOVIES.label,
            description = "Películas completas en Full HD sin cortes.",
            accentHex = "#10B981",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_pelisforte",
            name = "PelisForte",
            url = "https://pelisforte.se",
            category = SourceCategory.MOVIES.label,
            description = "Películas en español latino, castellano y subtituladas en 1080p.",
            accentHex = "#E50914",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_seriespapaya",
            name = "SeriesPapaya",
            url = "https://seriespapaya.tv",
            category = SourceCategory.SERIES.label,
            description = "Temporadas completas de series populares actualizadas.",
            accentHex = "#EC4899",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_doramasmp4",
            name = "DoramasMP4",
            url = "https://doramasmp4.dev",
            category = SourceCategory.SERIES.label,
            description = "K-Dramas, C-Dramas y películas asiáticas completas subtituladas.",
            accentHex = "#8B5CF6",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_animefenix",
            name = "AnimeFenix",
            url = "https://www3.animefenix.tv",
            category = SourceCategory.ANIME.label,
            description = "Anime en HD subtitulado y doblado al español latino.",
            accentHex = "#F59E0B",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_animeid",
            name = "AnimeID",
            url = "https://www.animeid.tv",
            category = SourceCategory.ANIME.label,
            description = "Gran archivo de anime clásico y temporadas completas.",
            accentHex = "#06B6D4",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_animeyt",
            name = "AnimeYT",
            url = "https://animeyt.es",
            category = SourceCategory.ANIME.label,
            description = "Episodios de anime en emisión y series finalizadas en HD.",
            accentHex = "#EC4899",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_archive_films",
            name = "Internet Archive Cine",
            url = "https://archive.org/details/feature_films",
            category = SourceCategory.MOVIES.label,
            description = "Películas completas de dominio público en descarga y reproducción directa.",
            accentHex = "#10B981",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_animepahe",
            name = "AnimePahe",
            url = "https://animepahe.ru",
            category = SourceCategory.ANIME.label,
            description = "Anime completo en 720p y 1080p de carga ultraligera.",
            accentHex = "#E50914",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_hianime",
            name = "HiAnime",
            url = "https://hianime.to",
            category = SourceCategory.ANIME.label,
            description = "Uno de los portales de anime más populares del mundo en HD.",
            accentHex = "#8B5CF6",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_henaojara",
            name = "HenaoJara Anime",
            url = "https://henaojara.com",
            category = SourceCategory.ANIME.label,
            description = "Anime completo subtitulado y en español latino con múltiples opciones.",
            accentHex = "#06B6D4",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_animeonline_ninja",
            name = "AnimeOnline Ninja",
            url = "https://ww3.animeonline.ninja",
            category = SourceCategory.ANIME.label,
            description = "Anime completo en audio latino, castellano y japonés subtitulado.",
            accentHex = "#F59E0B",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_latinoanime",
            name = "LatinoAnime",
            url = "https://latinoanime.co",
            category = SourceCategory.ANIME.label,
            description = "Catálogo especializado en series de anime dobladas al español latino.",
            accentHex = "#10B981",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_pelisplusgo",
            name = "PelisPlusGo",
            url = "https://pelisplusgo.vip",
            category = SourceCategory.MOVIES.label,
            description = "Cine reciente y sagas completas con varios servidores rápidos.",
            accentHex = "#E50914",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_verpelisgratis",
            name = "VerPelisGratis",
            url = "https://verpelisgratis.org",
            category = SourceCategory.MOVIES.label,
            description = "Películas completas en español latino y subtituladas en HD.",
            accentHex = "#10B981",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_cuevana8",
            name = "Cuevana 8",
            url = "https://cuevana8.com",
            category = SourceCategory.MOVIES.label,
            description = "Catálogo rápido de películas completas y estrenos de series.",
            accentHex = "#06B6D4",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_serieslan",
            name = "SeriesLan",
            url = "https://serieslan.com",
            category = SourceCategory.SERIES.label,
            description = "Series animadas y clásicas completas en español latino.",
            accentHex = "#F59E0B",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_doramasyt",
            name = "DoramasYT",
            url = "https://doramasyt.com",
            category = SourceCategory.SERIES.label,
            description = "Doramas coreanos, japoneses y chinos completos en alta calidad.",
            accentHex = "#EC4899",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_pelisplay",
            name = "PelisPlay",
            url = "https://pelisplay.lat",
            category = SourceCategory.MOVIES.label,
            description = "Películas y series en español latino con múltiples reproductores.",
            accentHex = "#E50914",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_pelisplanet",
            name = "PelisPlanet",
            url = "https://pelisplanet.tv",
            category = SourceCategory.MOVIES.label,
            description = "Cine de estreno en alta definición y audio latino.",
            accentHex = "#F59E0B",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_gnulahd",
            name = "GnulaHD",
            url = "https://gnulahd.nu",
            category = SourceCategory.MOVIES.label,
            description = "Clásicos y estrenos de cine y series completas en HD.",
            accentHex = "#06B6D4",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_cuevanaplus",
            name = "Cuevana Plus",
            url = "https://cuevanaplus.cc",
            category = SourceCategory.MOVIES.label,
            description = "Estrenos de cartelera y series en español latino y subtitulado.",
            accentHex = "#8B5CF6",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_pelisplus_io",
            name = "PelisPlus IO",
            url = "https://pelisplus.io",
            category = SourceCategory.MOVIES.label,
            description = "Películas y series en streaming rápido sin cortes.",
            accentHex = "#10B981",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_pelisgratishd_io",
            name = "PelisGratisHD",
            url = "https://pelisgratishd.io",
            category = SourceCategory.MOVIES.label,
            description = "Cine completo en español latino y castellano en HD.",
            accentHex = "#E50914",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_seriesmetro_net",
            name = "SeriesMetro",
            url = "https://seriesmetro.net",
            category = SourceCategory.SERIES.label,
            description = "Temporadas completas de series populares en HD.",
            accentHex = "#EC4899",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_cuevana3_eu",
            name = "Cuevana3 EU",
            url = "https://www.cuevana3.eu",
            category = SourceCategory.MOVIES.label,
            description = "Espejo internacional de Cuevana con estrenos latinos y series.",
            accentHex = "#06B6D4",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_pelisplus24",
            name = "PelisPlus24",
            url = "https://pelisplus24.to",
            category = SourceCategory.MOVIES.label,
            description = "Películas y series recientes en audio latino y castellano.",
            accentHex = "#E50914",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_series24",
            name = "Series24",
            url = "https://series24.org",
            category = SourceCategory.SERIES.label,
            description = "Catálogo dedicado a series completas con todas las temporadas.",
            accentHex = "#8B5CF6",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_verpelisonline",
            name = "VerPelisOnline",
            url = "https://verpelisonline.org",
            category = SourceCategory.MOVIES.label,
            description = "Estrenos y catálogo clásico en español latino.",
            accentHex = "#10B981",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_pelislatinohd",
            name = "PelisLatinoHD",
            url = "https://pelislatinohd.net",
            category = SourceCategory.MOVIES.label,
            description = "Cine completo en español latino HD con varios servidores.",
            accentHex = "#F59E0B",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_animeav1",
            name = "AnimeAV1",
            url = "https://animeav1.com",
            category = SourceCategory.ANIME.label,
            description = "Anime moderno en alta compresión HD con audio latino y sub español.",
            accentHex = "#06B6D4",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_veranime",
            name = "VerAnime",
            url = "https://veranime.top",
            category = SourceCategory.ANIME.label,
            description = "Series y películas de anime organizadas por temporada.",
            accentHex = "#EC4899",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_estrenosdoramas",
            name = "EstrenosDoramas",
            url = "https://estrenosdoramas.net",
            category = SourceCategory.SERIES.label,
            description = "Doramas coreanos, chinos y japoneses completos subtitulados.",
            accentHex = "#EC4899",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_doramasqueen",
            name = "DoramasQueen",
            url = "https://doramasqueen.com",
            category = SourceCategory.SERIES.label,
            description = "K-Dramas en emisión y doramas finalizados en HD.",
            accentHex = "#8B5CF6",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_pandrama",
            name = "Pandrama",
            url = "https://pandrama.tv",
            category = SourceCategory.SERIES.label,
            description = "Portal rápido de doramas asiáticos y películas coreanas.",
            accentHex = "#F59E0B",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_archive_tv",
            name = "Internet Archive Series",
            url = "https://archive.org/details/classic_tv",
            category = SourceCategory.SERIES.label,
            description = "Series clásicas y programas de TV completos de acceso libre y directo.",
            accentHex = "#10B981",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_archive_animation",
            name = "Internet Archive Animación",
            url = "https://archive.org/details/animationandcartoons",
            category = SourceCategory.ANIME.label,
            description = "Animación, cortos y series clásicas de dominio público en MP4 directo.",
            accentHex = "#10B981",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_tokyvideo",
            name = "TokyVideo Cine",
            url = "https://www.tokyvideo.com",
            category = SourceCategory.MOVIES.label,
            description = "Películas, documentales y episodios completos en streaming abierto.",
            accentHex = "#10B981",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_dailymotion_open",
            name = "Dailymotion Cine",
            url = "https://www.dailymotion.com",
            category = SourceCategory.MOVIES.label,
            description = "Películas, documentales y episodios completos en reproducción abierta.",
            accentHex = "#06B6D4",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_tubi_open",
            name = "Tubi TV",
            url = "https://tubitv.com",
            category = SourceCategory.MOVIES.label,
            description = "Catálogo gratuito de cine y series bajo demanda en HD.",
            accentHex = "#F59E0B",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_mercadoplay",
            name = "Mercado Play",
            url = "https://play.mercadolibre.com",
            category = SourceCategory.MOVIES.label,
            description = "Películas y series completas gratuitas en español latino.",
            accentHex = "#F59E0B",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_vix_free",
            name = "ViX Gratis",
            url = "https://vix.com",
            category = SourceCategory.SERIES.label,
            description = "Series, cine y novelas en español latino gratis.",
            accentHex = "#E50914",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_runtime_tv",
            name = "Runtime TV",
            url = "https://www.runtime.tv",
            category = SourceCategory.MOVIES.label,
            description = "Películas y series gratuitas bajo demanda en español.",
            accentHex = "#10B981",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_pelishd24",
            name = "PelisHD24",
            url = "https://pelishd24.com",
            category = SourceCategory.MOVIES.label,
            description = "Estrenos y cine completo en Full HD con servidores rápidos.",
            accentHex = "#E50914",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_cuevana4",
            name = "Cuevana 4",
            url = "https://cuevana4.nu",
            category = SourceCategory.MOVIES.label,
            description = "Portal rápido de películas y series recientes en español latino.",
            accentHex = "#06B6D4",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_pelisplus_lat",
            name = "PelisPlus Lat",
            url = "https://pelisplus.lat",
            category = SourceCategory.MOVIES.label,
            description = "Espejo latinoamericano de PelisPlus con estrenos diarios.",
            accentHex = "#F59E0B",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_pelisflix2",
            name = "Pelisflix 2",
            url = "https://pelisflix2.one",
            category = SourceCategory.MOVIES.label,
            description = "Películas y series completas en audio latino, castellano y subtitulado.",
            accentHex = "#8B5CF6",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_pelismart",
            name = "PelisMart",
            url = "https://pelismart.tv",
            category = SourceCategory.MOVIES.label,
            description = "Catálogo optimizado de películas en HD con carga directa.",
            accentHex = "#10B981",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_cinemitas",
            name = "Cinemitas",
            url = "https://cinemitas.net",
            category = SourceCategory.MOVIES.label,
            description = "Cine latino, clásicos y estrenos organizados por género.",
            accentHex = "#EC4899",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_pelispop",
            name = "PelisPop",
            url = "https://pelispop.org",
            category = SourceCategory.MOVIES.label,
            description = "Películas populares y sagas completas en múltiples reproductores.",
            accentHex = "#E50914",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_pelisking",
            name = "PelisKing",
            url = "https://pelisking.com",
            category = SourceCategory.MOVIES.label,
            description = "Estrenos de cartelera y cine de acción en 1080p.",
            accentHex = "#F59E0B",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_peliscloud",
            name = "PelisCloud",
            url = "https://peliscloud.net",
            category = SourceCategory.MOVIES.label,
            description = "Películas en la nube con enlaces directos y baja latencia.",
            accentHex = "#06B6D4",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_pelismax",
            name = "PelisMax",
            url = "https://pelismax.tv",
            category = SourceCategory.MOVIES.label,
            description = "Cine HD y series actualizadas con varios idiomas disponibles.",
            accentHex = "#8B5CF6",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_pelisretro",
            name = "PelisRetro",
            url = "https://pelisretro.com",
            category = SourceCategory.MOVIES.label,
            description = "Cine clásico de los 80s, 90s y 2000s completo en español.",
            accentHex = "#10B981",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_cinecalidad_lol",
            name = "CineCalidad Plus",
            url = "https://cinecalidad.lol",
            category = SourceCategory.MOVIES.label,
            description = "Espejo alternativo de CineCalidad en 1080p audio dual.",
            accentHex = "#E50914",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_inkapelis",
            name = "InkaPelis",
            url = "https://inkapelis.me",
            category = SourceCategory.MOVIES.label,
            description = "Películas completas en español latino y subtituladas con alta disponibilidad.",
            accentHex = "#F59E0B",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_repelis24",
            name = "Repelis24",
            url = "https://repelis24.co",
            category = SourceCategory.MOVIES.label,
            description = "Catálogo rápido de estrenos y series en HD.",
            accentHex = "#06B6D4",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_pelis123",
            name = "Pelis123",
            url = "https://pelis123.tv",
            category = SourceCategory.MOVIES.label,
            description = "Películas y series en streaming con búsqueda instantánea.",
            accentHex = "#8B5CF6",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_pelispedia_mov",
            name = "PelisPedia Mov",
            url = "https://pelispedia.mov",
            category = SourceCategory.MOVIES.label,
            description = "Espejo rápido de PelisPedia con películas y temporadas completas.",
            accentHex = "#10B981",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_pelispro",
            name = "PelisPro",
            url = "https://pelispro.org",
            category = SourceCategory.MOVIES.label,
            description = "Cine de estreno y sagas completas en audio latino.",
            accentHex = "#EC4899",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_allpeliculas",
            name = "AllPeliculas",
            url = "https://allpeliculas.nu",
            category = SourceCategory.MOVIES.label,
            description = "Directorio amplio de películas completas en español.",
            accentHex = "#E50914",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_cinehdplus",
            name = "CineHDPlus",
            url = "https://cinehdplus.org",
            category = SourceCategory.MOVIES.label,
            description = "Películas en 1080p y series con servidores múltiples.",
            accentHex = "#F59E0B",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_pelisvip",
            name = "PelisVIP",
            url = "https://pelisvip.lat",
            category = SourceCategory.MOVIES.label,
            description = "Cine reciente en HD con reproducción ágil.",
            accentHex = "#06B6D4",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_hdfull",
            name = "HDFull",
            url = "https://hdfull.love",
            category = SourceCategory.SERIES.label,
            description = "Gran archivo de series y películas en castellano, latino y VOSE.",
            accentHex = "#8B5CF6",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_zoowomaniacos",
            name = "Zoowomaniacos",
            url = "https://zoowomaniacos.org",
            category = SourceCategory.MOVIES.label,
            description = "Cine de autor, clásicos y películas internacionales en VOSE.",
            accentHex = "#10B981",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_cineclasico",
            name = "CineClásico",
            url = "https://cineclasicodownload.com",
            category = SourceCategory.MOVIES.label,
            description = "Colección de cine clásico y joyas históricas en español.",
            accentHex = "#F59E0B",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_pelisgratis_tv",
            name = "PelisGratis TV",
            url = "https://pelisgratis.tv",
            category = SourceCategory.MOVIES.label,
            description = "Películas completas gratuitas con carga directa.",
            accentHex = "#E50914",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_vercine",
            name = "VerCine",
            url = "https://vercine.lat",
            category = SourceCategory.MOVIES.label,
            description = "Estrenos y cartelera completa en español latino.",
            accentHex = "#06B6D4",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_cuevana_hd",
            name = "Cuevana HD",
            url = "https://cuevanahd.vip",
            category = SourceCategory.MOVIES.label,
            description = "Portal rápido de estrenos Cuevana en Full HD.",
            accentHex = "#8B5CF6",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_estrenoscine",
            name = "EstrenosCine",
            url = "https://estrenoscine.net",
            category = SourceCategory.MOVIES.label,
            description = "Últimos lanzamientos de cine en español y versión original.",
            accentHex = "#EC4899",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_seriesgato",
            name = "SeriesGato",
            url = "https://seriesgato.tv",
            category = SourceCategory.SERIES.label,
            description = "Series actuales y clásicas con todas sus temporadas.",
            accentHex = "#EC4899",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_seriesbiblia",
            name = "SeriesBiblia",
            url = "https://seriesbiblia.com",
            category = SourceCategory.SERIES.label,
            description = "Índice completo de series en emisión y episodios diarios.",
            accentHex = "#8B5CF6",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_seriesblanco",
            name = "SeriesBlanco",
            url = "https://seriesblanco.org",
            category = SourceCategory.SERIES.label,
            description = "Directorio veterano de series en castellano, latino y subtituladas.",
            accentHex = "#06B6D4",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_plex_free",
            name = "Plex Free",
            url = "https://watch.plex.tv",
            category = SourceCategory.MOVIES.label,
            description = "Películas, documentales y canales gratuitos bajo demanda en HD.",
            accentHex = "#F59E0B",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_rakuten_free",
            name = "Rakuten TV Free",
            url = "https://www.rakuten.tv",
            category = SourceCategory.MOVIES.label,
            description = "Cine gratuito bajo demanda y canales temáticos en español.",
            accentHex = "#8B5CF6",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_fawesome",
            name = "Fawesome TV",
            url = "https://fawesome.tv",
            category = SourceCategory.MOVIES.label,
            description = "Miles de películas y series gratuitas en streaming directo.",
            accentHex = "#10B981",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_filmrise",
            name = "FilmRise",
            url = "https://filmrise.com",
            category = SourceCategory.SERIES.label,
            description = "Cine independiente y series clásicas gratuitas en HD.",
            accentHex = "#06B6D4",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_pluto_vod",
            name = "Pluto TV OnDemand",
            url = "https://pluto.tv",
            category = SourceCategory.SERIES.label,
            description = "Catálogo gratuito bajo demanda de películas y series en español.",
            accentHex = "#F59E0B",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_documaniatv",
            name = "DocumaníaTV",
            url = "https://www.documaniatv.com",
            category = SourceCategory.MOVIES.label,
            description = "Mayor archivo de documentales completos en español por temáticas.",
            accentHex = "#10B981",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_rtve_play",
            name = "RTVE Play",
            url = "https://www.rtve.es/play",
            category = SourceCategory.SERIES.label,
            description = "Cine español, series, documentales y programas gratuitos abiertos.",
            accentHex = "#06B6D4",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_nasa_plus",
            name = "NASA+",
            url = "https://plus.nasa.gov",
            category = SourceCategory.MOVIES.label,
            description = "Documentales espaciales y transmisiones científicas gratuitas en 4K.",
            accentHex = "#8B5CF6",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_archive_docs",
            name = "Archive Documentales",
            url = "https://archive.org/details/documentaries",
            category = SourceCategory.MOVIES.label,
            description = "Documentales históricos y científicos de dominio público en MP4 directo.",
            accentHex = "#10B981",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_vimeo_staff",
            name = "Vimeo Cine Independiente",
            url = "https://vimeo.com/channels/staffpicks",
            category = SourceCategory.MOVIES.label,
            description = "Cortometrajes premiados, animación y cine independiente en HD.",
            accentHex = "#06B6D4",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_animejl",
            name = "AnimeJL",
            url = "https://www.anime-jl.net",
            category = SourceCategory.ANIME.label,
            description = "Anime en emisión y clásico subtitulado y doblado al español.",
            accentHex = "#E50914",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_animebum",
            name = "AnimeBum",
            url = "https://animebum.net",
            category = SourceCategory.ANIME.label,
            description = "Episodios diarios de anime y OVAs en español latino.",
            accentHex = "#F59E0B",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_animelatinohd",
            name = "AnimeLatinoHD",
            url = "https://animelatinohd.com",
            category = SourceCategory.ANIME.label,
            description = "Series y películas de anime con doblaje latino y sub español.",
            accentHex = "#10B981",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_animefenix2",
            name = "AnimeFenix HD",
            url = "https://animefenix2.tv",
            category = SourceCategory.ANIME.label,
            description = "Espejo rápido de AnimeFenix con estrenos de temporada.",
            accentHex = "#F59E0B",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_animeonegai_preset",
            name = "Anime Onegai",
            url = "https://www.animeonegai.com",
            category = SourceCategory.ANIME.label,
            description = "Anime con doblaje latino oficial y catálogo variado.",
            accentHex = "#EC4899",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_crunchyroll_preset",
            name = "Crunchyroll",
            url = "https://www.crunchyroll.com",
            category = SourceCategory.ANIME.label,
            description = "Catálogo oficial de anime en HD subtitulado y doblado.",
            accentHex = "#F59E0B",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_aniwatch",
            name = "AniWatch",
            url = "https://aniwatchtv.to",
            category = SourceCategory.ANIME.label,
            description = "Buscador masivo de anime en alta calidad subtitulado y doblado.",
            accentHex = "#8B5CF6",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_9animetv",
            name = "9Anime TV",
            url = "https://9animetv.to",
            category = SourceCategory.ANIME.label,
            description = "Amplia biblioteca internacional de anime en 1080p.",
            accentHex = "#8B5CF6",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_gogoanime",
            name = "GogoAnime",
            url = "https://anitaku.bz",
            category = SourceCategory.ANIME.label,
            description = "Portal clásico de anime con miles de series y películas.",
            accentHex = "#06B6D4",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_animez",
            name = "AnimeZ",
            url = "https://animez.org",
            category = SourceCategory.ANIME.label,
            description = "Anime en streaming ligero con múltiples servidores.",
            accentHex = "#E50914",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_retrocrush",
            name = "RetroCrush",
            url = "https://www.retrocrush.tv",
            category = SourceCategory.ANIME.label,
            description = "Anime retro y clásicos de los 70s, 80s y 90s gratuitos.",
            accentHex = "#EC4899",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_animeomega",
            name = "AnimeOmega",
            url = "https://animeomega.net",
            category = SourceCategory.ANIME.label,
            description = "Series de anime completas en español latino y subtitulado.",
            accentHex = "#10B981",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_doramasvip",
            name = "DoramasVIP",
            url = "https://doramasvip.com",
            category = SourceCategory.SERIES.label,
            description = "Doramas coreanos y chinos completos con carga veloz en HD.",
            accentHex = "#EC4899",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_doramasgo",
            name = "DoramasGo",
            url = "https://doramasgo.net",
            category = SourceCategory.SERIES.label,
            description = "K-Dramas, J-Dramas y C-Dramas doblados y subtitulados al español.",
            accentHex = "#8B5CF6",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_doramasonline",
            name = "DoramasOnline",
            url = "https://doramasonline.org",
            category = SourceCategory.SERIES.label,
            description = "Catálogo actualizado de series asiáticas y películas románticas.",
            accentHex = "#F59E0B",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_mundodrama",
            name = "MundoDrama",
            url = "https://mundodrama.tv",
            category = SourceCategory.SERIES.label,
            description = "Novelas asiáticas y dramas populares en español.",
            accentHex = "#06B6D4",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_estrenosk",
            name = "EstrenosK",
            url = "https://estrenosk.com",
            category = SourceCategory.SERIES.label,
            description = "Estrenos coreanos recientes en alta definición.",
            accentHex = "#EC4899",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_kissasian",
            name = "KissAsian",
            url = "https://kissasian.lu",
            category = SourceCategory.SERIES.label,
            description = "Biblioteca internacional de dramas y cine asiático en HD.",
            accentHex = "#8B5CF6",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_viki_free",
            name = "Rakuten Viki Free",
            url = "https://www.viki.com",
            category = SourceCategory.SERIES.label,
            description = "Dramas asiáticos oficiales subtitulados por comunidad.",
            accentHex = "#06B6D4",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_dramacool",
            name = "DramaCool",
            url = "https://asianc.sh",
            category = SourceCategory.SERIES.label,
            description = "Catálogo masivo de K-Dramas y películas asiáticas.",
            accentHex = "#10B981",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_tdtchannels_tv",
            name = "TDTChannels TV",
            url = "https://www.tdtchannels.com/lists/tv.m3u8",
            category = SourceCategory.LIVE.label,
            description = "Canales de TV en directo abiertos en español listos para ExoPlayer.",
            accentHex = "#06B6D4",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_iptv_movies_cat",
            name = "IPTV Cine Mundial",
            url = "https://iptv-org.github.io/iptv/categories/movies.m3u",
            category = SourceCategory.LIVE.label,
            description = "Canales en vivo dedicados a cine 24/7 vía lista M3U abierta.",
            accentHex = "#E50914",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_iptv_animation_cat",
            name = "IPTV Animación",
            url = "https://iptv-org.github.io/iptv/categories/animation.m3u",
            category = SourceCategory.LIVE.label,
            description = "Canales en vivo de animación y caricaturas 24/7.",
            accentHex = "#F59E0B",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_samsung_tv_es",
            name = "Samsung TV Plus ES",
            url = "https://raw.githubusercontent.com/BuddyChewChew/app-m3u-generator/main/playlists/samsungtvplus_es.m3u",
            category = SourceCategory.LIVE.label,
            description = "Canales temáticos gratuitos de cine, series y noticias en español.",
            accentHex = "#8B5CF6",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_plex_iptv_es",
            name = "Plex TV M3U",
            url = "https://raw.githubusercontent.com/BuddyChewChew/app-m3u-generator/main/playlists/plex_es.m3u",
            category = SourceCategory.LIVE.label,
            description = "Lista abierta de canales en vivo de Plex en español.",
            accentHex = "#10B981",
            defaultEnabled = true
        ),
        // v1.5 (verificadas en vivo 2026-12: HTTP 200 + contenido real):
        // listas M3U gratuitas oficiales de cada plataforma (FAST).
        PresetStreamingProvider(
            id = "preset_pluto_mx",
            name = "Pluto TV México",
            url = "https://raw.githubusercontent.com/BuddyChewChew/app-m3u-generator/main/playlists/plutotv_mx.m3u",
            category = SourceCategory.LIVE.label,
            description = "Canales de cine, series y TV de Pluto TV México en español.",
            accentHex = "#F59E0B",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_pluto_us",
            name = "Pluto TV EE. UU. (cine)",
            url = "https://raw.githubusercontent.com/BuddyChewChew/app-m3u-generator/main/playlists/plutotv_us.m3u",
            category = SourceCategory.LIVE.label,
            description = "Canales de películas y series de Pluto TV EE. UU., mucho cine en inglés/HD.",
            accentHex = "#EC4899",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_pluto_ar",
            name = "Pluto TV Argentina",
            url = "https://raw.githubusercontent.com/BuddyChewChew/app-m3u-generator/main/playlists/plutotv_ar.m3u",
            category = SourceCategory.LIVE.label,
            description = "Canales de Pluto TV Argentina en español.",
            accentHex = "#06B6D4",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_plex_mx",
            name = "Plex TV México M3U",
            url = "https://raw.githubusercontent.com/BuddyChewChew/app-m3u-generator/main/playlists/plex_mx.m3u",
            category = SourceCategory.LIVE.label,
            description = "Canales en vivo de Plex para México en español.",
            accentHex = "#EAB308",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_tubi_m3u",
            name = "Tubi M3U",
            url = "https://raw.githubusercontent.com/BuddyChewChew/app-m3u-generator/main/playlists/tubi_all.m3u",
            category = SourceCategory.LIVE.label,
            description = "Canales gratuitos de Tubi: cine y series en HD.",
            accentHex = "#8B5CF6",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_roku_m3u",
            name = "Roku Channel M3U",
            url = "https://raw.githubusercontent.com/BuddyChewChew/app-m3u-generator/main/playlists/roku_all.m3u",
            category = SourceCategory.LIVE.label,
            description = "Cine y series gratuitos de Roku Channel en streaming directo.",
            accentHex = "#10B981",
            defaultEnabled = true
        ),
        PresetStreamingProvider(
            id = "preset_samsung_us",
            name = "Samsung TV Plus EE. UU.",
            url = "https://raw.githubusercontent.com/BuddyChewChew/app-m3u-generator/main/playlists/samsungtvplus_us.m3u",
            category = SourceCategory.LIVE.label,
            description = "Canales FAST de Samsung TV Plus EE. UU.: cine, series y deportes.",
            accentHex = "#38BDF8",
            defaultEnabled = true
        )
    )

    /**
     * Sitios populares adicionales sugeridos para agregar con un solo toque desde "Agregar repositorio web".
     */
    val popularQuickAddSites: List<PresetStreamingProvider> = listOf(
        PresetStreamingProvider(
            id = "quick_tubi",
            name = "Tubi TV",
            url = "https://tubitv.com",
            category = SourceCategory.MOVIES.label,
            description = "Cine y series gratuitas en HD con amplio catálogo.",
            accentHex = "#F59E0B"
        ),
        PresetStreamingProvider(
            id = "quick_plex_free",
            name = "Plex Free",
            url = "https://watch.plex.tv",
            category = SourceCategory.MOVIES.label,
            description = "Películas gratuitas y canales en vivo bajo demanda.",
            accentHex = "#F59E0B"
        ),
        PresetStreamingProvider(
            id = "quick_vix",
            name = "ViX Gratis",
            url = "https://vix.com",
            category = SourceCategory.SERIES.label,
            description = "Series, novelas y cine en español latino.",
            accentHex = "#E50914"
        ),
        PresetStreamingProvider(
            id = "quick_pluto_web",
            name = "Pluto TV Web",
            url = "https://pluto.tv",
            category = SourceCategory.LIVE.label,
            description = "TV en vivo y catálogo on-demand gratuito.",
            accentHex = "#06B6D4"
        ),
        PresetStreamingProvider(
            id = "quick_rakuten_free",
            name = "Rakuten TV Free",
            url = "https://www.rakuten.tv",
            category = SourceCategory.MOVIES.label,
            description = "Películas gratuitas y canales temáticos en HD.",
            accentHex = "#8B5CF6"
        ),
        PresetStreamingProvider(
            id = "quick_crunchyroll",
            name = "Crunchyroll",
            url = "https://www.crunchyroll.com",
            category = SourceCategory.ANIME.label,
            description = "Portal oficial de anime en HD subtitulado y doblado.",
            accentHex = "#F59E0B"
        ),
        PresetStreamingProvider(
            id = "quick_animeonegai",
            name = "Anime Onegai",
            url = "https://www.animeonegai.com",
            category = SourceCategory.ANIME.label,
            description = "Anime con doblaje latino oficial y catálogo completo.",
            accentHex = "#EC4899"
        ),
        PresetStreamingProvider(
            id = "quick_mercadoplay",
            name = "Mercado Play",
            url = "https://play.mercadolibre.com",
            category = SourceCategory.MOVIES.label,
            description = "Películas y series completas gratis en español latino.",
            accentHex = "#F59E0B"
        ),
        PresetStreamingProvider(
            id = "quick_runtime",
            name = "Runtime TV",
            url = "https://www.runtime.tv",
            category = SourceCategory.MOVIES.label,
            description = "Cine y series gratis bajo demanda y canales en vivo.",
            accentHex = "#10B981"
        ),
        PresetStreamingProvider(
            id = "quick_pelisgratishd",
            name = "PelisGratisHD",
            url = "https://pelisgratishd.io",
            category = SourceCategory.MOVIES.label,
            description = "Películas completas en español latino y HD.",
            accentHex = "#E50914"
        ),
        PresetStreamingProvider(
            id = "quick_seriesmetro",
            name = "SeriesMetro",
            url = "https://seriesmetro.net",
            category = SourceCategory.SERIES.label,
            description = "Series populares completas con episodios en HD.",
            accentHex = "#8B5CF6"
        ),
        PresetStreamingProvider(
            id = "quick_tokyvideo",
            name = "TokyVideo",
            url = "https://www.tokyvideo.com",
            category = SourceCategory.MOVIES.label,
            description = "Películas, documentales y episodios completos subidos por la comunidad.",
            accentHex = "#10B981"
        ),
        PresetStreamingProvider(
            id = "quick_dailymotion_cine",
            name = "Dailymotion Cine",
            url = "https://www.dailymotion.com",
            category = SourceCategory.MOVIES.label,
            description = "Películas, documentales y episodios completos en streaming.",
            accentHex = "#06B6D4"
        ),
        PresetStreamingProvider(
            id = "quick_tdtchannels",
            name = "TDTChannels IPTV",
            url = "https://www.tdtchannels.com/lists/tv.m3u8",
            category = SourceCategory.LIVE.label,
            description = "Lista M3U8 gratuita con canales abiertos de TV en español.",
            accentHex = "#06B6D4"
        )
    )
}
