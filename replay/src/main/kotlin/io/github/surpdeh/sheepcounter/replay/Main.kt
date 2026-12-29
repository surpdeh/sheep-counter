package io.github.surpdeh.sheepcounter.replay

import io.github.surpdeh.sheepcounter.counting.Pace
import io.github.surpdeh.sheepcounter.testing.SyntheticClips
import java.io.File
import kotlin.system.exitProcess
import kotlinx.serialization.encodeToString

private const val USAGE = """usage:
  replay.sh generate <folder>                     write each synthetic clip as .mp4 and .json
  replay.sh run [--real-time] <clip.mp4|.json>... count clips and print the result as JSON
  replay.sh run --mobs [seed]...                  the same for made-up mobs of a hundred animals
  replay.sh track <clip.mp4|.json>...             follow each animal and print the result as JSON
  replay.sh track --mobs [seed]...                the same for made-up mobs of a hundred animals
  replay.sh detect <model.tflite> <frames a second> <clip.mp4> <boxes.json>
                                                  find objects at a phone's speed, and write a box list
  replay.sh score <set.json>                      compare counts with the truth. See docs/benchmark.md
  replay.sh score --mobs [seed]...                the same for made-up mobs of a hundred animals
  replay.sh recount <recording.jsonl>...          count the app's recordings again, and fail if one differs"""

fun main(arguments: Array<String>) {
    val rest = arguments.drop(1)
    when (arguments.firstOrNull()) {
        "generate" -> generate(File(rest.singleOrNull() ?: fail()))
        "run" -> {
            if (rest.firstOrNull() == "--mobs") return println(json.encodeToString(countMobs(seeds(rest.drop(1)))))
            val (flags, inputs) = rest.partition { it.startsWith("--") }
            if (inputs.isEmpty() || flags.any { it != "--real-time" }) fail()
            val pace = if (flags.isEmpty()) Pace.AS_FAST_AS_POSSIBLE else Pace.REAL_TIME
            println(json.encodeToString(inputs.map { run(File(it), pace) }))
        }
        "track" -> {
            val reports = when {
                rest.isEmpty() -> fail()
                rest[0] == "--mobs" -> trackMobs(seeds(rest.drop(1)))
                else -> rest.map { track(File(it)) }
            }
            println(json.encodeToString(reports))
        }
        "detect" -> {
            if (rest.size != 4) fail()
            val framesPerSecond = rest[1].toDoubleOrNull()?.takeIf { it > 0 } ?: fail()
            File(rest[3]).writeText(json.encodeToString(detect(File(rest[0]), framesPerSecond, File(rest[2]))))
        }
        "score" -> {
            val clips = if (rest.firstOrNull() == "--mobs") mobClips(seeds(rest.drop(1))) else readClips(File(rest.singleOrNull() ?: fail()))
            println(json.encodeToString(benchmark(clips)))
        }
        "recount" -> {
            if (rest.isEmpty()) fail()
            val reports = rest.map { recountFile(File(it)) }
            println(json.encodeToString(reports))
            if (reports.any { !it.isSame }) exitProcess(1)
        }
        else -> fail()
    }
}

private fun seeds(arguments: List<String>) = arguments.map { it.toIntOrNull() ?: fail() }.ifEmpty { listOf(1) }

private fun generate(folder: File) {
    folder.mkdirs()
    for (clip in SyntheticClips.all) {
        clip.writeMp4(folder.resolve("${clip.name}.mp4"))
        folder.resolve("${clip.name}.json").writeText(json.encodeToString(clip.toBoxList()))
        System.err.println("${clip.name}: ${clip.frameTimes.size} frames, true tally ${clip.expectedTally}")
    }
}

private fun fail(): Nothing {
    System.err.println(USAGE)
    exitProcess(2)
}
