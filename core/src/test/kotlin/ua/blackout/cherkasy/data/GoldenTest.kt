package ua.blackout.cherkasy.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test
import ua.blackout.cherkasy.domain.Timeline
import java.io.File
import java.time.LocalDate

/**
 * What the parser makes of every saved page. worker/schedule.test.js checks the JavaScript port
 * against the same golden.json. After a deliberate change: `UPDATE_GOLDEN=1 ./gradlew :core:test`.
 */
class GoldenTest {
    @Serializable
    private data class Ref(val date: String, val path: String)

    @Serializable
    private data class ListPage(val file: String, val today: String, val posts: List<Ref>, val uman: List<String>)

    @Serializable
    private data class Post(val file: String, val slugDate: String, val region: DaySchedule, val uman: DaySchedule?)

    @Serializable
    private data class Golden(val lists: List<ListPage>, val posts: List<Post>, val temporary: DaySchedule, val combined: DaySchedule, val combinedPartial: DaySchedule)

    private fun fixture(name: String) = javaClass.classLoader!!.getResource(name)!!.readText()

    private val october = LocalDate.of(2026, 10, 18)
    private val versions = listOf(
        "hrafik-pohodynnykh-vidklyuchen-hpv-na-18-zhovtnya",
        "onovleno-hrafik-pohodynnykh-vidklyuchen-hpv-na-18-zhovtnya",
        "onovleno-hrafik-pohodynnykh-vidklyuchen-hpv-na-18-zhovtnya-1",
        "onovleno-hrafik-pohodynnykh-vidklyuchen-hpv-na-18-zhovtnya-2",
    ).map { "versions-2026-10-18/$it.html" }

    /** The first update was drafted the evening before, posted at 09:25, and lists only later hours. */
    private val partial = listOf(
        "hrafik-pohodynnykh-vidklyuchen-hpv-na-1-sichnya",
        "onovleno-hrafik-pohodynnykh-vidklyuchen-hpv-na-1-sichnya",
        "onovleno-hrafik-pohodynnykh-vidklyuchen-hpv-na-1-sichnya-1",
    ).map { "versions-2027-01-01/$it.html" }

    @Test
    fun parserMatchesGolden() {
        val lists = listOf(
            "list-2026-10-18.html" to october,
            "versions-2026-10-18/list.html" to october,
            "list-2026-11-17.html" to LocalDate.of(2026, 11, 17),
        ).map { (file, today) ->
            val html = fixture(file)
            ListPage(file, today.toString(), ScheduleParser.findSchedulePosts(html, today).map { Ref(it.date.toString(), it.path) }, ScheduleParser.findUmanPosts(html))
        }
        val posts = (versions + "versions-2026-10-18/mislabelled-19-as-18-zhovtnya-4.html" + "post-2026-10-18.html").map { it to october }
            .plus("post-2026-11-24-with-uman.html" to LocalDate.of(2026, 11, 24))
            .plus(partial.map { it to LocalDate.of(2027, 1, 1) })
            .map { (file, date) ->
                val (region, uman) = ScheduleParser.parsePostSections(date, file, fixture(file))
                Post(file, date.toString(), region, uman)
            }
        val temporaryFile = "uman-temporary-2026-11-17.html"
        val actual = Golden(
            lists,
            posts,
            ScheduleParser.parseTemporaryPost(temporaryFile, fixture(temporaryFile), LocalDate.of(2026, 11, 17)),
            Timeline.combineVersions(posts.filter { it.file in versions }.map { it.region }),
            Timeline.combineVersions(posts.filter { it.file in partial }.map { it.region }),
        )
        val json = Json { prettyPrint = true }
        if (System.getenv("UPDATE_GOLDEN") != null) {
            File("src/test/resources/golden.json").writeText(json.encodeToString(Golden.serializer(), actual) + "\n")
            return
        }
        assertEquals(json.decodeFromString(Golden.serializer(), fixture("golden.json")), actual)
    }
}
