package com.example.georeminder

import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase
import org.osmdroid.tileprovider.tilesource.TileSourcePolicy
import org.osmdroid.tileprovider.tilesource.XYTileSource

/**
 * Custom OpenStreetMap tile source without FLAG_USER_AGENT_NORMALIZED.
 * The stock TileSourceFactory.MAPNIK forces osmdroid to send the normalized
 * user agent ("<packageName>/<versionCode>"), which OSM blocks for generic
 * "com.example.*" ids (returns a 403 "access blocked" tile). Dropping that flag
 * makes osmdroid use Configuration.userAgentValue instead.
 */
object MapTiles {
    val OSM_MAPNIK: OnlineTileSourceBase = XYTileSource(
        "Mapnik",
        0, 19, 256, ".png",
        arrayOf("https://tile.openstreetmap.org/"),
        "© OpenStreetMap contributors",
        TileSourcePolicy(
            2,
            TileSourcePolicy.FLAG_NO_BULK
                or TileSourcePolicy.FLAG_NO_PREVENTIVE
                or TileSourcePolicy.FLAG_USER_AGENT_MEANINGFUL
        )
    )
}
