package app.naviamp.tools.apiv1diff

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import kotlin.system.exitProcess

/** Exit code when an operation moved to beta or stable, so a scheduled run can flag it. */
private const val EXIT_PROMOTED = 2

fun main(args: Array<String>) {
    if (args.size != 2) {
        System.err.println("Usage: run --args=\"<snapshot.json> <server-base-url>\"")
        exitProcess(1)
    }
    val snapshot = Json.parseToJsonElement(File(args[0]).readText()) as JsonObject
    val url = args[1].trimEnd('/') + "/api/v1/openapi.json"
    val response = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build().send(
        HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30)).GET().build(),
        HttpResponse.BodyHandlers.ofString(),
    )
    check(response.statusCode() == 200) { "GET $url returned ${response.statusCode()}" }
    val live = Json.parseToJsonElement(response.body()) as JsonObject

    val diff = diffSpecs(snapshot, live)
    println(diff.render())
    if (diff.promotedOperations.isNotEmpty()) exitProcess(EXIT_PROMOTED)
}
