package app.perigee.audio

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.ParserException
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.extractor.AacUtil
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.SeekPoint
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.mp4.FragmentedMp4Extractor
import androidx.media3.extractor.mp4.Mp4Extractor
import androidx.media3.extractor.text.SubtitleParser
import java.io.EOFException

/**
 * Starts a long audiobook without its whole index.
 *
 * An m4b file lists the size of every frame of sound, 43 or more a second. For a book of 24 hours that list has 15 MB, and the usual
 * reader wants all of it before the first word. On a thin connection that takes minutes. This one leaves the lists where they are, and
 * reads the few kilobytes of them that belong to the place that is played.
 *
 * It does so for plain AAC with a long index. Everything else is left to Media3.
 */
@OptIn(UnstableApi::class)
internal class LongM4b : Extractor {
    private lateinit var output: ExtractorOutput
    private lateinit var out: TrackOutput
    /** Media3's own reader, once it is clear that this file is for it. */
    private var other: Extractor? = null

    override fun sniff(input: ExtractorInput): Boolean { val b = ByteArray(8); return input.peekFully(b, 0, 8, true) && String(b, 4, 4, Charsets.US_ASCII) == "ftyp" }
    override fun init(output: ExtractorOutput) { this.output = output }
    override fun release() { other?.release() }
    override fun getUnderlyingImplementation(): Extractor = other ?: this
    override fun read(input: ExtractorInput, seek: PositionHolder): Int = other?.read(input, seek) ?: if (leaving) leave(input, seek) else if (index != null) play(input, seek) else {
        // An index that ends in the middle of a word is for Media3 to judge.
        val result = try { search(input, seek) } catch (_: RuntimeException) { handOver(input, seek) }
        result.also { if (index != null) announce() }
    }

    override fun seek(position: Long, timeUs: Long) {
        other?.let { return it.seek(position, timeUs) }
        if (index == null) { next = 0; found = Found(); inside = false } else { jump = timeUs }
    }

    private var leaving = false
    private fun handOver(input: ExtractorInput, seek: PositionHolder): Int { leaving = true; return leave(input, seek) }
    /** Back to the beginning, where Media3 looks at the file the way it always does. */
    private fun leave(input: ExtractorInput, seek: PositionHolder): Int {
        if (!go(input, 0, seek)) return Extractor.RESULT_SEEK
        fun fits(e: Extractor) = try { e.sniff(input) } catch (_: EOFException) { false } finally { input.resetPeekPosition() }
        val e = FragmentedMp4Extractor(SubtitleParser.Factory.UNSUPPORTED).takeIf(::fits) ?: Mp4Extractor(SubtitleParser.Factory.UNSUPPORTED)
        e.init(output); e.seek(0, 0); other = e
        return Extractor.RESULT_CONTINUE
    }

    /** True when the input is at [to]. A short way is read over, as a new request takes longer than that. */
    private fun go(input: ExtractorInput, to: Long, seek: PositionHolder): Boolean {
        val gap = to - input.position
        if (gap in 1..NEAR) input.skipFully(gap.toInt()) else if (gap != 0L) { seek.position = to; return false }
        return true
    }

    // Looking for the index

    /** What is known of the sound so far. */
    private class Found {
        var end = 0L; var named = false; var scale = 0L; var shift = 0L; var asc: ByteArray? = null; var times: ParsableByteArray? = null; var chunks: ParsableByteArray? = null
        var sizes = -1L; var fixed = 0; var frames = 0; var places = -1L; var parts = 0; var wide = false
        val complete: Boolean get() = scale > 0 && asc != null && times != null && chunks != null && sizes >= 0 && places >= 0
    }
    private var next = 0L
    private var found = Found()
    private var inside = false
    private var index: Index? = null
    private val head = ParsableByteArray(16)

    private fun search(input: ExtractorInput, seek: PositionHolder): Int {
        if (!go(input, next, seek)) return Extractor.RESULT_SEEK
        val at = next
        if (!input.readFully(head.data, 0, 8, true)) return handOver(input, seek)
        head.position = 0
        var size = head.readUnsignedInt(); val type = head.readInt(); var body = at + 8
        if (size == 1L) { input.readFully(head.data, 0, 8); head.position = 0; size = head.readUnsignedLongToLong(); body += 8 }
        if (size < body - at) return handOver(input, seek)
        val end = at + size
        fun all(): ParsableByteArray? = if (end - body > MOST) null else ParsableByteArray((end - body).toInt()).also { input.readFully(it.data, 0, it.limit()) }
        when (type) {
            MOOV -> { if (size < LONG) return handOver(input, seek); inside = true; next = body }
            MOOF, MVEX, STZ2, CTTS -> return handOver(input, seek)
            TRAK -> { found = Found().also { it.end = end }; next = body }
            EDTS, MDIA, MINF, STBL -> next = if (inside) body else end
            // The first one names the kind of track. Old files have a second one, which names something else.
            HDLR -> { val b = all() ?: return handOver(input, seek); b.position = 8; next = if (found.named || b.readInt() == SOUN) end else found.end; found.named = true }
            MDHD -> { val b = all() ?: return handOver(input, seek); val long = b.readUnsignedByte() == 1; b.position = if (long) 20 else 12; found.scale = b.readUnsignedInt(); next = end }
            ELST -> { val b = all() ?: return handOver(input, seek); if (!shift(b)) return handOver(input, seek); next = end }
            STSD -> { found.asc = all()?.let(::sound) ?: return handOver(input, seek); next = end }
            STTS -> { found.times = all() ?: return handOver(input, seek); next = end }
            STSC -> { found.chunks = all() ?: return handOver(input, seek); next = end }
            STSZ -> { input.readFully(head.data, 0, 12); head.position = 4; found.fixed = head.readInt(); found.frames = head.readInt(); found.sizes = body + 12; next = end }
            STCO, CO64 -> { input.readFully(head.data, 0, 8); head.position = 4; found.parts = head.readInt(); found.places = body + 8; found.wide = type == CO64; next = end }
            else -> next = end
        }
        if (!found.complete) return Extractor.RESULT_CONTINUE
        val i = Index.of(found) ?: return handOver(input, seek)
        sort = try { AacUtil.parseAudioSpecificConfig(found.asc!!) } catch (_: ParserException) { return handOver(input, seek) }
        index = i; jump = 0
        return Extractor.RESULT_CONTINUE
    }

    private lateinit var sort: AacUtil.Config
    private fun announce() {
        out = output.track(0, C.TRACK_TYPE_AUDIO)
        out.format(
            Format.Builder().setId(1).setContainerMimeType(MimeTypes.AUDIO_MP4).setSampleMimeType(MimeTypes.AUDIO_AAC).setCodecs(sort.codecs).setChannelCount(sort.channelCount).setSampleRate(sort.sampleRateHz)
                .setInitializationData(listOf(found.asc!!)).setMaxInputSize(8192).build(),
        )
        output.endTracks(); output.seekMap(index!!)
    }

    /** False when the sound does not simply begin at the beginning. */
    private fun shift(b: ParsableByteArray): Boolean {
        val long = b.readUnsignedByte() == 1
        b.position = 4; if (b.readInt() != 1) return false
        b.skipBytes(if (long) 8 else 4)
        found.shift = if (long) b.readLong() else b.readInt().toLong()
        return found.shift >= 0
    }

    /** What the decoder must know, or null when it is not plain AAC. */
    private fun sound(b: ParsableByteArray): ByteArray? {
        b.position = 4; if (b.readInt() != 1) return null
        val end = b.position.let { it + b.readInt() }.coerceAtMost(b.limit())
        if (b.readInt() != MP4A) return null
        b.skipBytes(8); val version = b.readUnsignedShort(); if (version > 1) return null
        b.skipBytes(18 + if (version == 1) 16 else 0)
        while (b.position + 8 <= end) {
            val at = b.position; val size = b.readInt(); if (size < 8) return null
            if (b.readInt() != ESDS) { if (at + size > end) return null; b.position = at + size; continue }
            fun length(): Int { var n = 0; do { val x = b.readUnsignedByte(); n = n shl 7 or (x and 127) } while (x and 128 != 0); return n }
            b.skipBytes(4); if (b.readUnsignedByte() != 3) return null
            length(); b.skipBytes(2); val flags = b.readUnsignedByte(); if (flags and 0xE0 != 0) return null
            if (b.readUnsignedByte() != 4) return null
            length(); if (b.readUnsignedByte() != 0x40) return null
            b.skipBytes(12); if (b.readUnsignedByte() != 5) return null
            val n = length(); if (n !in 2..64 || n > b.bytesLeft()) return null
            return ByteArray(n).also { b.readBytes(it, 0, n) }
        }
        return null
    }

    // Playing

    /** Which frame is when, and in which chunk of the file. Small enough to keep, unlike the size of every frame and the place of every chunk. */
    private class Index(
        val frames: Int, private val scale: Long, private val timeFrom: IntArray, private val timeAt: LongArray, private val step: LongArray,
        private val runFrom: IntArray, private val runChunk: IntArray, private val per: IntArray, val fixed: Int, val sizes: Long, val places: Long, val parts: Int, val wide: Boolean,
    ) : SeekMap {
        private fun run(list: IntArray, x: Int): Int { val i = list.binarySearch(x); return if (i >= 0) i else -i - 2 }
        private fun ticks(frame: Int): Long { val r = run(timeFrom, frame); return timeAt[r] + (frame - timeFrom[r]) * step[r] }
        fun time(frame: Int): Long = Util.scaleLargeTimestamp(ticks(frame), 1_000_000, scale)
        fun frameAt(timeUs: Long): Int {
            val t = Util.scaleLargeTimestamp(timeUs.coerceAtLeast(0), scale, 1_000_000)
            val r = timeAt.binarySearch(t).let { if (it >= 0) it else -it - 2 }
            val f = (timeFrom[r] + if (step[r] == 0L) 0 else (t - timeAt[r]) / step[r]).coerceAtMost(frames - 1L).toInt()
            return if (f + 1 < frames && time(f + 1) <= timeUs) f + 1 else f
        }
        fun chunk(frame: Int): Int { val r = run(runFrom, frame); return runChunk[r] + (frame - runFrom[r]) / per[r] }
        fun first(chunk: Int): Int { val r = run(runChunk, chunk); return runFrom[r] + (chunk - runChunk[r]) * per[r] }
        fun count(chunk: Int): Int = per[run(runChunk, chunk)]

        override fun isSeekable() = true
        override fun getDurationUs(): Long = Util.scaleLargeTimestamp(ticks(frames - 1) + step.last(), 1_000_000, scale)
        /** Names the place in the lists where reading starts, as that is what is fetched first. */
        override fun getSeekPoints(timeUs: Long): SeekMap.SeekPoints { val f = frameAt(timeUs); val c = chunk(f); return SeekMap.SeekPoints(SeekPoint(time(f), if (fixed > 0) places + c.toLong() * (if (wide) 8 else 4) else sizes + first(c) * 4L)) }

        companion object {
            /** Null when the lists contradict each other or are not what this is made for. */
            fun of(f: Found): Index? {
                if (f.frames <= 0 || f.parts <= 0 || f.fixed < 0 || f.shift > f.scale / 2) return null
                val t = f.times!!; t.position = 4; val n = t.readInt(); if (n <= 0 || n > t.bytesLeft() / 8) return null
                val timeFrom = IntArray(n); val timeAt = LongArray(n); val step = LongArray(n)
                var frame = 0L; var at = 0L
                for (i in 0 until n) { val many = t.readUnsignedInt(); step[i] = t.readUnsignedInt(); if (many == 0L || step[i] == 0L && many > 1) return null; timeFrom[i] = frame.toInt(); timeAt[i] = at; frame += many; at += many * step[i]; if (frame > Int.MAX_VALUE) return null }
                if (frame < f.frames) return null
                val c = f.chunks!!; c.position = 4; val m = c.readInt(); if (m <= 0 || m > c.bytesLeft() / 12) return null
                val runFrom = IntArray(m); val runChunk = IntArray(m); val per = IntArray(m)
                frame = 0
                for (i in 0 until m) {
                    runChunk[i] = c.readInt() - 1; per[i] = c.readInt(); c.skipBytes(4)
                    if (per[i] !in 1..MANY || (if (i == 0) runChunk[i] != 0 else runChunk[i] <= runChunk[i - 1]) || runChunk[i] >= f.parts) return null
                    if (i > 0) frame += (runChunk[i] - runChunk[i - 1]).toLong() * per[i - 1]
                    if (frame > Int.MAX_VALUE) return null; runFrom[i] = frame.toInt()
                }
                if (frame + (f.parts - runChunk[m - 1]).toLong() * per[m - 1] < f.frames || runFrom[m - 1] >= f.frames) return null
                return Index(f.frames, f.scale, timeFrom, timeAt, step, runFrom, runChunk, per, f.fixed, f.sizes, f.places, f.parts, f.wide)
            }
        }
    }

    /** A stretch of a list, read from the file when it is needed. */
    private class Slice { var from = 0; var list = LongArray(0); var n = 0; operator fun contains(i: Int) = i >= from && i < from + n; operator fun get(i: Int) = list[i - from] }
    private val sizes = Slice()
    private val places = Slice()
    private val raw = ParsableByteArray(0)

    private var jump = C.TIME_UNSET
    private var frame = 0
    private var chunk = 0
    /** The first frame of this chunk. */
    private var first = 0
    /** Where the next frame lies in the file, or -1 when that must be worked out. */
    private var place = -1L

    private fun play(input: ExtractorInput, seek: PositionHolder): Int {
        val i = index!!
        val landed = jump != C.TIME_UNSET
        if (landed) { frame = i.frameAt(jump); chunk = i.chunk(frame); first = i.first(chunk); place = -1; jump = C.TIME_UNSET }
        if (frame >= i.frames) return Extractor.RESULT_END_OF_INPUT
        if (place < 0) {
            // The way to a frame leads over all frames before it in its chunk.
            if (i.fixed == 0 && (first !in sizes || frame !in sizes)) return fetch(input, seek, sizes, i.sizes, first, i.frames, frame - first + FEW, 4)
            if (chunk !in places) return fetch(input, seek, places, i.places, chunk, i.parts, FEW, if (i.wide) 8 else 4)
            var p = places[chunk]; if (i.fixed > 0) p += (frame - first).toLong() * i.fixed else for (f in first until frame) p += sizes[f]
            place = p
        }
        if (i.fixed == 0 && frame !in sizes) return fetch(input, seek, sizes, i.sizes, frame, i.frames, MORE, 4)
        if (!go(input, place, seek)) return Extractor.RESULT_SEEK
        val n = if (i.fixed > 0) i.fixed else sizes[frame].toInt()
        if (n !in 0..LARGEST) throw ParserException.createForMalformedContainer("A frame of $n bytes", null)
        raw.ensureCapacity(n); raw.position = 0; raw.setLimit(n)
        input.readFully(raw.data, 0, n)
        out.sampleData(raw, n); out.sampleMetadata(i.time(frame), C.BUFFER_FLAG_KEY_FRAME, n, 0, null)
        frame++; place += n
        if (frame - first == i.count(chunk)) { chunk++; first = frame; place = -1 }
        return Extractor.RESULT_CONTINUE
    }

    private fun fetch(input: ExtractorInput, seek: PositionHolder, into: Slice, list: Long, from: Int, all: Int, many: Int, width: Int): Int {
        if (from >= all) throw ParserException.createForMalformedContainer("The index ends too early", null)
        if (!go(input, list + from.toLong() * width, seek)) return Extractor.RESULT_SEEK
        val n = many.coerceAtMost(all - from); val b = ParsableByteArray(n * width)
        input.readFully(b.data, 0, n * width)
        into.list = LongArray(n) { if (width == 8) b.readLong() else b.readUnsignedInt() }; into.from = from; into.n = n
        return Extractor.RESULT_CONTINUE
    }

    companion object {
        val factory = ExtractorsFactory { arrayOf<Extractor>(LongM4b()) + DefaultExtractorsFactory().createExtractors() }

        /** A shorter index than this is no trouble. */
        private const val LONG = 200_000L
        private const val NEAR = 24_000L
        /** The most to read at once of a list that should be short. */
        private const val MOST = 300_000L
        private const val MANY = 100_000
        private const val LARGEST = 1 shl 20
        /** Frames, one and a half minutes, for a quick start. Later six minutes at a time. */
        private const val FEW = 4096
        private const val MORE = 16_384

        private fun code(s: String) = s.fold(0) { n, c -> n shl 8 or c.code }
        private val MOOV = code("moov"); private val MOOF = code("moof"); private val MVEX = code("mvex"); private val TRAK = code("trak"); private val EDTS = code("edts"); private val ELST = code("elst")
        private val MDIA = code("mdia"); private val MDHD = code("mdhd"); private val HDLR = code("hdlr"); private val SOUN = code("soun"); private val MINF = code("minf"); private val STBL = code("stbl")
        private val STSD = code("stsd"); private val STTS = code("stts"); private val STSC = code("stsc"); private val STSZ = code("stsz"); private val STZ2 = code("stz2"); private val STCO = code("stco"); private val CO64 = code("co64")
        private val CTTS = code("ctts"); private val MP4A = code("mp4a"); private val ESDS = code("esds")
    }
}
