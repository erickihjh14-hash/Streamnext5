package com.streamnext.app.data.addons

/**
 * Addons preinstalados de fábrica (verificados con su manifest.json real).
 *
 * Motivo: los addons de STREAMS se consultan en paralelo, así que tener varios
 * proveedores da el primer enlace reproducible mucho antes y un failover
 * instantáneo si uno tarda. Las listas M3U de IPTV-Org son públicas y gratuitas.
 *
 * Se instalan UNA sola vez (flag en SharedPreferences del manager): si el usuario
 * desinstala uno, no vuelve a aparecer. Nunca pisan addons ya instalados por el
 * usuario (misma URL o mismo id = se respeta lo existente).
 */
object PresetExternalAddons {

    val addons: List<ExternalAddonConfig> = listOf(
        ExternalAddonConfig(
            id = "torrentio",
            name = "Torrentio",
            baseUrl = "https://torrentio.strem.fun",
            manifestUrl = "https://torrentio.strem.fun/manifest.json",
            type = ExternalAddonType.STREMIO_JSON,
            version = "0.0.15",
            description = "Streams torrent de múltiples proveedores (YTS, EZTV, 1337x, TPB, Nyaa y más). Sin configuración funciona; Real-Debrid opcional en torrentio.strem.fun.",
            supportsCatalog = false,
            supportsSearch = false,
            supportsMeta = false,
            supportsStreams = true,
            accentHex = "#7C3AED"
        ),
        ExternalAddonConfig(
            id = "comet_elfhosted",
            name = "Comet · ElfHosted",
            baseUrl = "https://comet.elfhosted.com",
            manifestUrl = "https://comet.elfhosted.com/manifest.json",
            type = ExternalAddonType.STREMIO_JSON,
            version = "2.0.0",
            description = "Búsqueda de streams torrent/debrid muy rápida (ElfHosted). Funciona sin configurar; debrid opcional.",
            supportsCatalog = false,
            supportsSearch = false,
            supportsMeta = false,
            supportsStreams = true,
            accentHex = "#06B6D4"
        ),
        ExternalAddonConfig(
            id = "mediafusion_elfhosted",
            name = "MediaFusion · ElfHosted",
            baseUrl = "https://mediafusion.elfhosted.com",
            manifestUrl = "https://mediafusion.elfhosted.com/manifest.json",
            type = ExternalAddonType.STREMIO_JSON,
            version = "6.2.0",
            description = "Addon universal de torrent/debrid (ElfHosted) con meta y streams de TorBox y otras fuentes. Sin configuración obligatoria.",
            supportsCatalog = false,
            supportsSearch = false,
            supportsMeta = true,
            supportsStreams = true,
            accentHex = "#F59E0B"
        ),
        ExternalAddonConfig(
            id = "vidsrc_addon",
            name = "VidSrc",
            baseUrl = "https://vidsrc-stremio.vercel.app",
            manifestUrl = "https://vidsrc-stremio.vercel.app/manifest.json",
            type = ExternalAddonType.STREMIO_JSON,
            version = "1.0.0",
            description = "Streams directos de películas y series vía VidSrc (HTTP, sin torrents). Alternativa rápida cuando los torrent tardan.",
            supportsCatalog = false,
            supportsSearch = false,
            supportsMeta = false,
            supportsStreams = true,
            accentHex = "#EC4899"
        ),
        ExternalAddonConfig(
            id = "iptv_org_global",
            name = "IPTV-Org · Global",
            baseUrl = "https://iptv-org.github.io/iptv/index.m3u",
            manifestUrl = "https://iptv-org.github.io/iptv/index.m3u",
            type = ExternalAddonType.M3U_PLAYLIST,
            version = "M3U",
            description = "Lista pública de canales IPTV de todo el mundo (iptv-org).",
            supportsCatalog = true,
            supportsSearch = true,
            supportsMeta = false,
            supportsStreams = true,
            accentHex = "#10B981"
        ),
        ExternalAddonConfig(
            id = "iptv_org_mx",
            name = "IPTV-Org · México",
            baseUrl = "https://iptv-org.github.io/iptv/countries/mx.m3u",
            manifestUrl = "https://iptv-org.github.io/iptv/countries/mx.m3u",
            type = ExternalAddonType.M3U_PLAYLIST,
            version = "M3U",
            description = "Canales IPTV públicos de México (iptv-org).",
            supportsCatalog = true,
            supportsSearch = true,
            supportsMeta = false,
            supportsStreams = true,
            accentHex = "#10B981"
        ),
        ExternalAddonConfig(
            id = "iptv_org_es",
            name = "IPTV-Org · España",
            baseUrl = "https://iptv-org.github.io/iptv/countries/es.m3u",
            manifestUrl = "https://iptv-org.github.io/iptv/countries/es.m3u",
            type = ExternalAddonType.M3U_PLAYLIST,
            version = "M3U",
            description = "Canales IPTV públicos de España en español (iptv-org): cine, series y TV en directo.",
            supportsCatalog = true,
            supportsSearch = true,
            supportsMeta = false,
            supportsStreams = true,
            accentHex = "#F59E0B"
        ),
        ExternalAddonConfig(
            id = "iptv_org_us",
            name = "IPTV-Org · EE. UU. (cine/series)",
            baseUrl = "https://iptv-org.github.io/iptv/countries/us.m3u",
            manifestUrl = "https://iptv-org.github.io/iptv/countries/us.m3u",
            type = ExternalAddonType.M3U_PLAYLIST,
            version = "M3U",
            description = "Canales IPTV públicos de EE. UU. (iptv-org): mucho cine y series en inglés/HD.",
            supportsCatalog = true,
            supportsSearch = true,
            supportsMeta = false,
            supportsStreams = true,
            accentHex = "#06B6D4"
        ),
        ExternalAddonConfig(
            id = "iptv_org_co",
            name = "IPTV-Org · Colombia",
            baseUrl = "https://iptv-org.github.io/iptv/countries/co.m3u",
            manifestUrl = "https://iptv-org.github.io/iptv/countries/co.m3u",
            type = ExternalAddonType.M3U_PLAYLIST,
            version = "M3U",
            description = "Canales IPTV públicos de Colombia (iptv-org).",
            supportsCatalog = true,
            supportsSearch = true,
            supportsMeta = false,
            supportsStreams = true,
            accentHex = "#F59E0B"
        ),
        ExternalAddonConfig(
            id = "iptv_org_ar",
            name = "IPTV-Org · Argentina",
            baseUrl = "https://iptv-org.github.io/iptv/countries/ar.m3u",
            manifestUrl = "https://iptv-org.github.io/iptv/countries/ar.m3u",
            type = ExternalAddonType.M3U_PLAYLIST,
            version = "M3U",
            description = "Canales IPTV públicos de Argentina (iptv-org).",
            supportsCatalog = true,
            supportsSearch = true,
            supportsMeta = false,
            supportsStreams = true,
            accentHex = "#06B6D4"
        ),
        ExternalAddonConfig(
            id = "iptv_org_cl",
            name = "IPTV-Org · Chile",
            baseUrl = "https://iptv-org.github.io/iptv/countries/cl.m3u",
            manifestUrl = "https://iptv-org.github.io/iptv/countries/cl.m3u",
            type = ExternalAddonType.M3U_PLAYLIST,
            version = "M3U",
            description = "Canales IPTV públicos de Chile (iptv-org).",
            supportsCatalog = true,
            supportsSearch = true,
            supportsMeta = false,
            supportsStreams = true,
            accentHex = "#10B981"
        ),
        ExternalAddonConfig(
            id = "iptv_org_pe",
            name = "IPTV-Org · Perú",
            baseUrl = "https://iptv-org.github.io/iptv/countries/pe.m3u",
            manifestUrl = "https://iptv-org.github.io/iptv/countries/pe.m3u",
            type = ExternalAddonType.M3U_PLAYLIST,
            version = "M3U",
            description = "Canales IPTV públicos de Perú (iptv-org).",
            supportsCatalog = true,
            supportsSearch = true,
            supportsMeta = false,
            supportsStreams = true,
            accentHex = "#8B5CF6"
        ),
        // v1.5 verificado en vivo: 2190 canales, listas FAST curadas.
        ExternalAddonConfig(
            id = "free_tv_global",
            name = "Free-TV · Global",
            baseUrl = "https://raw.githubusercontent.com/Free-TV/IPTV/master/playlist.m3u8",
            manifestUrl = "https://raw.githubusercontent.com/Free-TV/IPTV/master/playlist.m3u8",
            type = ExternalAddonType.M3U_PLAYLIST,
            version = "M3U",
            description = "Lista pública Free-TV con más de 2000 canales gratuitos verificados (deportes, cine, noticias).",
            supportsCatalog = true,
            supportsSearch = true,
            supportsMeta = false,
            supportsStreams = true,
            accentHex = "#06B6D4"
        )
    )

    /**
     * v1.5 — Catálogo de addons OPCIONALES (verificados en vivo con su
     * manifest/lista real). NO se instalan solos: el usuario los ve en el
     * panel de Fuentes → Addons y elige cuáles agregar con el botón Instalar.
     * Así el catálogo crece sin llenar la búsqueda de proveedores que el
     * usuario no pidió (p. ej. Jackettio requiere su propio Jackett/Debrid).
     */
    val catalogAddons: List<ExternalAddonConfig> = buildList {
        add(
            ExternalAddonConfig(
                id = "aiostreams_elfhosted",
                name = "AIOStreams",
                baseUrl = "https://aiostreams.elfhosted.com",
                manifestUrl = "https://aiostreams.elfhosted.com/manifest.json",
                type = ExternalAddonType.STREMIO_JSON,
                version = "1.0",
                description = "Agregador todo-en-uno de streams (torrent/debrid/IPTV) de ElfHosted.",
                supportsCatalog = false,
                supportsSearch = false,
                supportsMeta = false,
                supportsStreams = true,
                accentHex = "#F59E0B"
            )
        )
        add(
            ExternalAddonConfig(
                id = "jackettio_elfhosted",
                name = "Jackettio ElfHosted",
                baseUrl = "https://jackettio.elfhosted.com",
                manifestUrl = "https://jackettio.elfhosted.com/manifest.json",
                type = ExternalAddonType.STREMIO_JSON,
                version = "1.7.0",
                description = "Streams via Jackett + Debrid. Solo util si configuras tu Jackett/Debrid.",
                supportsCatalog = false,
                supportsSearch = false,
                supportsMeta = false,
                supportsStreams = true,
                accentHex = "#10B981"
            )
        )
        for (code in listOf("uy", "ve", "ec", "bo", "py", "gt", "do", "cr")) {
            add(
                ExternalAddonConfig(
                    id = "iptv_org_$code",
                    name = "IPTV-Org " + code.uppercase(),
                    baseUrl = "https://iptv-org.github.io/iptv/countries/$code.m3u",
                    manifestUrl = "https://iptv-org.github.io/iptv/countries/$code.m3u",
                    type = ExternalAddonType.M3U_PLAYLIST,
                    version = "M3U",
                    description = "Canales IPTV publicos verificados (iptv-org), pais $code.",
                    supportsCatalog = true,
                    supportsSearch = true,
                    supportsMeta = false,
                    supportsStreams = true,
                    accentHex = "#8B5CF6"
                )
            )
        }
        for (category in listOf("series", "sports", "news")) {
            add(
                ExternalAddonConfig(
                    id = "iptv_org_cat_$category",
                    name = "IPTV-Org Categoria $category",
                    baseUrl = "https://iptv-org.github.io/iptv/categories/$category.m3u",
                    manifestUrl = "https://iptv-org.github.io/iptv/categories/$category.m3u",
                    type = ExternalAddonType.M3U_PLAYLIST,
                    version = "M3U",
                    description = "Canales IPTV publicos verificados por categoria $category (iptv-org).",
                    supportsCatalog = true,
                    supportsSearch = true,
                    supportsMeta = false,
                    supportsStreams = true,
                    accentHex = "#EC4899"
                )
            )
        }
    }


    private fun normalizedUrl(url: String): String =
        url.trim().trimEnd('/').lowercase()

    /**
     * Fusiona los presets que falten respetando lo ya instalado (por id o por URL
     * de manifiesto). Devuelve la lista resultante; si no cambió nada, la misma
     * lista de entrada (comparable por igualdad para tests/persistencia).
     */
    fun mergeMissing(current: List<ExternalAddonConfig>): List<ExternalAddonConfig> {
        val existingIds = current.map { it.id.lowercase() }.toSet()
        val existingUrls = current.map { normalizedUrl(it.manifestUrl) }.toSet()
        val missing = addons.filter { preset ->
            preset.id.lowercase() !in existingIds &&
                normalizedUrl(preset.manifestUrl) !in existingUrls
        }
        if (missing.isEmpty()) return current
        return current + missing
    }
}
