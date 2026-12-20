package app.lectrice

import android.content.Context
import java.net.HttpURLConnection
import java.net.URL

/** How model archives are fetched: always from the catalog's own address. Debug builds have a test version of this file. */
@Suppress("UNUSED_PARAMETER")
fun modelConnection(context: Context): (String) -> HttpURLConnection = { url -> URL(url).openConnection() as HttpURLConnection }
