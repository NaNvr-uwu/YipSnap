package app.yipsnap

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

// Everything here is plain Kotlin without Android, so it can be tested on a computer.

/** Small JSON reader: objects become Map, arrays List, numbers Double. */
class Json(private val s: String) {
    private var i = 0
    fun read(): Any? {
        skip()
        return when (val c = s[i]) {
            '{' -> { i++; val m = LinkedHashMap<String, Any?>(); skip()
                if (s[i] == '}') { i++; return m }
                while (true) { skip(); val k = text(); skip(); i++; m[k] = read(); skip(); if (s[i++] == '}') return m }
                @Suppress("UNREACHABLE_CODE") m }
            '[' -> { i++; val l = ArrayList<Any?>(); skip()
                if (s[i] == ']') { i++; return l }
                while (true) { l += read(); skip(); if (s[i++] == ']') return l }
                @Suppress("UNREACHABLE_CODE") l }
            '"' -> text()
            't' -> { i += 4; true }
            'f' -> { i += 5; false }
            'n' -> { i += 4; null }
            else -> { val a = i; while (i < s.length && s[i] in "+-.eE0123456789") i++
                require(i > a) { "unexpected '$c' in the file" }; s.substring(a, i).toDouble() }
        }
    }
    private fun skip() { while (s[i].isWhitespace()) i++ }
    private fun text(): String {
        val b = StringBuilder(); i++
        while (s[i] != '"') {
            if (s[i] == '\\') { i++
                when (val e = s[i]) { 'n' -> b.append('\n'); 't' -> b.append('\t'); 'r' -> b.append('\r'); 'b' -> b.append('\b'); 'f' -> b.append('\u000c')
                    'u' -> { b.append(s.substring(i + 1, i + 5).toInt(16).toChar()); i += 4 }
                    else -> b.append(e) }
            } else b.append(s[i])
            i++
        }
        i++; return b.toString()
    }
}

/** 4x4 matrices, column by column, as OpenGL wants them. */
object M4 {
    fun id() = FloatArray(16).also { it[0] = 1f; it[5] = 1f; it[10] = 1f; it[15] = 1f }
    fun mul(a: FloatArray, b: FloatArray, r: FloatArray = FloatArray(16)): FloatArray {
        for (c in 0..3) for (w in 0..3) r[c * 4 + w] = a[w] * b[c * 4] + a[4 + w] * b[c * 4 + 1] + a[8 + w] * b[c * 4 + 2] + a[12 + w] * b[c * 4 + 3]
        return r
    }
    fun rotX(a: Float) = id().also { val c = cos(a); val s = sin(a); it[5] = c; it[6] = s; it[9] = -s; it[10] = c }
    fun rotY(a: Float) = id().also { val c = cos(a); val s = sin(a); it[0] = c; it[2] = -s; it[8] = s; it[10] = c }
    fun rotZ(a: Float) = id().also { val c = cos(a); val s = sin(a); it[0] = c; it[1] = s; it[4] = -s; it[5] = c }
    fun quat(x: Float, y: Float, z: Float, w: Float) = id().also {
        it[0] = 1 - 2 * (y * y + z * z); it[1] = 2 * (x * y + z * w); it[2] = 2 * (x * z - y * w)
        it[4] = 2 * (x * y - z * w); it[5] = 1 - 2 * (x * x + z * z); it[6] = 2 * (y * z + x * w)
        it[8] = 2 * (x * z + y * w); it[9] = 2 * (y * z - x * w); it[10] = 1 - 2 * (x * x + y * y)
    }
    fun move(m: FloatArray, x: Float, y: Float, z: Float) = m.also { it[12] = x; it[13] = y; it[14] = z }
    fun scale(m: FloatArray, k: Float) = m.also { for (i in 0..10) it[i] *= k }
    fun point(m: FloatArray, x: Float, y: Float, z: Float) = FloatArray(4) { m[it] * x + m[4 + it] * y + m[8 + it] * z + m[12 + it] }
    fun perspective(fov: Double, aspect: Float, near: Float, far: Float) = FloatArray(16).also {
        val f = (1 / tan(fov * PI / 360)).toFloat()
        it[0] = f / aspect; it[5] = f; it[10] = (far + near) / (near - far); it[11] = -1f; it[14] = 2 * far * near / (near - far)
    }
    /** MediaPipe's matrix, whichever way round this version hands it over. */
    fun columns(m: FloatArray): FloatArray = if (abs(m[3]) + abs(m[7]) + abs(m[11]) < 1e-3f) m else FloatArray(16) { m[(it % 4) * 4 + it / 4] }
}

/** `short` is the name on the screen where the full one would repeat what stands above it. */
class Slider(val key: String, val name: String, val from: Float, val to: Float, val normal: Float, val step: Float = 1f, val short: String = name)

const val FINE = "Fine-tune expressions"

object Settings {
    val groups = listOf(
        "Fit and expression" to listOf(
            Slider("size", "Size", 60f, 160f, 92f), Slider("up", "Up / down", -10f, 10f, -.5f, .5f), Slider("fwd", "Forward / back", -10f, 10f, 0f, .5f),
            Slider("tip", "Nod angle", -30f, 30f, 0f), Slider("brows", "Brows", 0f, 250f, 100f), Slider("eyes", "Eyes", 0f, 250f, 100f),
            Slider("mouth", "Mouth", 0f, 250f, 100f), Slider("voice", "Voice shapes", 0f, 100f, 70f), Slider("ears", "Ear bounce", 0f, 300f, 170f)),
        "Light and blending" to listOf(
            Slider("room", "Room light", 0f, 2f, 1f), // three buttons, saved like the sliders: 0 is Off, 1 Simple, 2 Dynamic
            Slider("match", "Room light strength", 0f, 100f, 90f, short = "Strength"), Slider("bright", "Brightness", 50f, 150f, 100f), Slider("warm", "Warmth", -100f, 100f, 0f),
            Slider("colour", "Colour strength", 0f, 150f, 96f), Slider("shade", "Shading", 0f, 100f, 50f), Slider("side", "Light side", -100f, 100f, 0f), Slider("detail", "Fine detail", 0f, 100f, 100f), Slider("glow", "Glow", 0f, 100f, 100f),
            Slider("shadow", "Shadow on you", 0f, 100f, 45f), Slider("soft", "Soft edges", 0f, 100f, 50f)),
        "Live movement" to listOf(Slider("flow", "Quick to smooth", 0f, 100f, 40f)),
        // Each is also a ceiling: at 60 an expression never goes past 60% of what the avatar can do.
        FINE to listOf(
            Slider("x-raise", "Brows up", 0f, 150f, 100f), Slider("x-lower", "Brows down", 0f, 150f, 100f), Slider("x-blink", "Blink", 50f, 150f, 100f),
            Slider("x-wide", "Eyes wide", 0f, 150f, 100f), Slider("x-squint", "Squint", 0f, 150f, 100f), Slider("x-turn", "Eye turn", 0f, 200f, 100f), Slider("x-open", "Mouth open", 0f, 150f, 100f),
            Slider("x-smile", "Smile", 0f, 150f, 100f), Slider("x-frown", "Frown", 0f, 150f, 100f), Slider("x-pucker", "Pucker", 0f, 150f, 80f),
            Slider("x-lip", "Upper lip", 0f, 150f, 80f), Slider("x-nose", "Nose wrinkle", 0f, 150f, 50f),
            Slider("x-angry", "Angry mood", 0f, 150f, 100f), Slider("x-sad", "Sad mood", 0f, 150f, 100f)),
        "Camera" to listOf(
            Slider("ev", "Exposure", -2f, 2f, 0f, .1f), Slider("contrast", "Contrast", 50f, 150f, 100f), Slider("saturation", "Saturation", 0f, 200f, 100f),
            Slider("white", "White balance", -100f, 100f, 0f), Slider("distance", "Distance", 0f, 100f, 50f)))
    /** These belong to the phone, all others to the avatar. */
    val shared = setOf("flow", "ev", "contrast", "saturation", "white", "distance")
    private val now = ConcurrentHashMap<String, Float>()
    init { for ((_, g) in groups) for (s in g) now[s.key] = s.normal }
    operator fun get(k: String) = now.getValue(k)
    fun find(k: String) = groups.firstNotNullOf { g -> g.second.find { it.key == k } }
    operator fun set(k: String, v: Float) { now[k] = v }
}

/**
 * Learns how far this person's face really moves, simply by watching while the app is used.
 * For every score it keeps a slowly fading count of how often each value was seen.
 */
class Habits {
    private val seen = HashMap<String, FloatArray>()
    private var n = 0
    /** Learned [rest, full] for each score, with how sure we are from 0 to 1. */
    @Volatile var ranges: Map<String, FloatArray> = emptyMap(); private set

    @Synchronized fun watch(raw: Map<String, Float>, head: FloatArray) {
        // Only when facing the camera; turned faces give misleading scores.
        val k = sqrt(head[8] * head[8] + head[9] * head[9] + head[10] * head[10]); if (k <= 0f || head[10] / k < .88f) return
        for ((key, x) in raw) {
            val h = seen.getOrPut(key) { FloatArray(BINS) }
            for (i in h.indices) h[i] *= FADE
            h[(put(key, x) * BINS).toInt().coerceIn(0, BINS - 1)] += 1f
        }
        if (++n % 30 == 0) ranges = seen.mapValues { (key, h) -> range(key, h) }
    }
    private fun at(h: FloatArray, from: Int, q: Float): Float { var s = 0f; for (i in from until BINS) s += h[i]; s *= q; for (i in from until BINS) { s -= h[i]; if (s <= 0) return (i + .5f) / BINS }; return 1f }
    /** Lip measurements are tiny, so they are stretched to use the whole scale. */
    private fun put(key: String, x: Float) = when (key) { "lipGap" -> x * LIP; "lipCorner" -> (x + .04f) * 12; else -> x }
    private fun back(key: String, y: Float) = when (key) { "lipGap" -> y / LIP; "lipCorner" -> y / 12 - .04f; else -> y }
    private fun range(key: String, h: FloatArray): FloatArray {
        val all = h.sum()
        val rest = at(h, 0, when (key) { "lipGap" -> .08f; "lipCorner" -> .5f; else -> .25f })
        val from = min(BINS - 1, ((rest + .07f) * BINS).toInt() + 1); var active = 0f; for (i in from until BINS) active += h[i]
        return floatArrayOf(back(key, rest), back(key, at(h, from, .95f)), all / (all + 400), active / (active + 150))
    }
    @Synchronized fun forget() { seen.clear(); ranges = emptyMap(); n = 0 }
    @Synchronized fun write() = seen.entries.joinToString(";") { (k, h) -> k + "=" + h.joinToString(",") { ((it * 10).toInt() / 10f).toString() } }
    @Synchronized fun read(s: String) { try { for (e in s.split(";")) { val h = e.substringAfter("=").split(",").map { it.toFloat() }.toFloatArray(); if (h.size == BINS) seen[e.substringBefore("=")] = h }; ranges = seen.mapValues { (key, h) -> range(key, h) } } catch (_: Exception) { forget() } }
    private companion object { const val BINS = 50; const val FADE = .9999f; const val LIP = 2.5f }
}

/** What the voice says about the mouth at one moment. The three vowel kinds add up to `sure`. */
class Sound(val round: Float, val wide: Float, val open: Float, val teeth: Float, val beat: Float) { val sure get() = round + wide + open }

/**
 * Listens for the kind of sound being spoken: round (O, U), wide (E, I), open (A) or hissing (S, F).
 * It compares each sound with this speaker's own average, so nothing needs to be calibrated.
 * Nothing is stored apart from a few numbers per moment, and live only for the last seconds.
 */
class Voice(rate: Int, private val keep: Int) {
    private class Bit(val t: Long, val e: Float, val f: Float, val o: Float, val h: Float, val ok: Boolean)
    private val bits = ArrayDeque<Bit>()
    private val step = rate / 16000.0
    private val ring = FloatArray(SIZE); private var filled = 0; private var since = 0; private var place = 0.0; private var sum = 0f; private var got = 0; private var before = 0f; private var head = 0
    private val re = FloatArray(SIZE); private val im = FloatArray(SIZE)
    private var peak = -9f; private var floor = -9f
    private var n = 100f; private var mf = -1.6f; private var mo = .1f; private var vf = 5.3f; private var vo = 5.8f // a typical voice, until this one is known

    /** `t` is when the first of these samples was heard, in microseconds. */
    @Synchronized fun feed(pcm: ShortArray, frames: Int, channels: Int, t: Long) {
        if (bits.isNotEmpty() && t < bits.last().t - 100_000) bits.clear()
        for (i in 0 until frames) {
            var x = 0f; for (c in 0 until channels) x += pcm[i * channels + c]
            sum += x / channels / 32768f; got++; place += 1.0
            if (place < step) continue
            place -= step; val y = sum / got; sum = 0f; got = 0
            ring[head] = y; head = (head + 1) % SIZE; if (filled < SIZE) filled++
            if (++since >= HOP && filled == SIZE) { since = 0; hear(t + ((i + 1) / step * 62.5).toLong() - SIZE / 2 * 1_000_000L / 16000) }
        }
    }
    private fun hear(t: Long) {
        var e = 0f
        for (i in 0 until SIZE) { val a = ring[(head + i) % SIZE]; e += a * a; re[i] = (a - .95f * before) * WINDOW[i]; im[i] = 0f; before = a }
        val level = kotlin.math.ln(e / SIZE + 1e-9f)
        peak = max(level, peak - .002f); floor = min(level, floor + .004f)
        fft(re, im)
        fun band(a: Int, b: Int): Float { var s = 1e-10f; for (i in a * SIZE / 16000 + 1..b * SIZE / 16000) s += re[i] * re[i] + im[i] * im[i]; return kotlin.math.ln(s) }
        val f = band(1500, 3000) - band(500, 1300); val o = band(500, 1100) - band(100, 450); val h = band(4000, 7800) - band(200, 2500)
        val ok = level > peak - 5 && level > floor + 1.5f && level > -14f
        if (ok && h < -.8f) { // learn this voice from its vowels only
            n = min(n + 1, 3000f); val a = 1 / n
            mf += (f - mf) * a; mo += (o - mo) * a; vf += ((f - mf) * (f - mf) - vf) * a; vo += ((o - mo) * (o - mo) - vo) * a
        }
        bits += Bit(t, level, f, o, h, ok); while (bits.size > keep) bits.removeFirst()
    }

    /** What was heard at this time, or null if nobody was listening. */
    @Synchronized fun at(t: Long): Sound? {
        var hi = bits.size; var lo = 0
        while (lo < hi) { val m = (lo + hi) / 2; if (bits[m].t < t - 160_000) lo = m + 1 else hi = m }
        var top = -99f; var near = 0; var e = 0f; var teeth = 0f; val p = FloatArray(3); var i = lo
        val sf = sqrt(max(1f, vf)); val so = sqrt(max(1f, vo))
        while (i < bits.size && bits[i].t <= t + 160_000) {
            val b = bits[i++]; top = max(top, b.e)
            if (abs(b.t - t) > 35_000) continue
            near++; e += b.e; if (!b.ok) continue
            val hiss = ((b.h + .8f) / 1.8f).coerceIn(0f, 1f); teeth += hiss
            // How well does this sound fit each kind? Averages and spread come from recordings of several people.
            val x = (b.f - mf) / sf; val y = (b.o - mo) / so; val q = FloatArray(3)
            for (k in 0..2) { val u = x - KINDS[k * 2]; val w = y - KINDS[k * 2 + 1]; q[k] = kotlin.math.exp(-.5f * (2.15f * u * u + 2 * 1.27f * u * w + 1.99f * w * w)) }
            val all = q[0] + q[1] + q[2] + 1e-3f; for (k in 0..2) p[k] += q[k] / all * (1 - hiss)
        }
        if (near < 3) return null
        return Sound(p[0] / near, p[1] / near, p[2] / near, teeth / near, kotlin.math.exp((e / near - top) / 2).coerceIn(0f, 1f))
    }
    private fun fft(a: FloatArray, b: FloatArray) {
        val n = a.size; var j = 0
        for (i in 1 until n) { var bit = n shr 1; while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }; j = j xor bit; if (i < j) { val x = a[i]; a[i] = a[j]; a[j] = x; val y = b[i]; b[i] = b[j]; b[j] = y } }
        var len = 2
        while (len <= n) {
            for (k in 0 until len / 2) { val c = COS[k * n / len]; val s = SIN[k * n / len]; var i = k
                while (i < n) { val q = i + len / 2; val x = a[q] * c - b[q] * s; val y = a[q] * s + b[q] * c; a[q] = a[i] - x; b[q] = b[i] - y; a[i] += x; b[i] += y; i += len } }
            len *= 2
        }
    }
    private companion object {
        const val SIZE = 512; const val HOP = 160
        val WINDOW = FloatArray(SIZE) { (.5 - .5 * cos(2 * PI * it / SIZE)).toFloat() }
        val COS = FloatArray(SIZE / 2) { cos(2 * PI * it / SIZE).toFloat() }; val SIN = FloatArray(SIZE / 2) { -sin(2 * PI * it / SIZE).toFloat() }
        val KINDS = floatArrayOf(-.64f, -.09f, .76f, .02f, -.47f, 1.06f) // round, wide, open
    }
}

/** Turns the tracker's scores into the avatar's expressions. */
object Face {
    private val range = mapOf("eyeBlink" to (.12f to .62f), "eyeSquint" to (.45f to 1.1f), "eyeWide" to (.02f to .35f), "mouthFrown" to (.02f to .32f), "browDown" to (.05f to .7f),
        "browInnerUp" to (.05f to .75f), "browOuterUp" to (.08f to .75f), "jawOpen" to (.03f to .7f), "mouthPucker" to (.25f to .95f), "mouthFunnel" to (.03f to .4f),
        "mouthSmile" to (.05f to .8f), "mouthUpperUp" to (.05f to .75f), "mouthLowerDown" to (.05f to .8f), "mouthClose" to (.02f to .5f))
    @Volatile var calm: Map<String, Float>? = null
    @Volatile var most: Map<String, Float> = emptyMap()
    val habits = Habits()
    @Volatile var learn = true
    /** How far below the usual full value a learned one may go. Weakly tracked expressions get more help. */
    private val help = mapOf("mouthFrown" to .4f, "mouthUpperUp" to .4f, "eyeWide" to .5f, "browDown" to .6f, "mouthFunnel" to .6f)

    private val fine = mapOf("browInnerUp" to "x-raise", "browOuterUp" to "x-raise", "browDown" to "x-lower", "eyeBlink" to "x-blink", "eyeWide" to "x-wide", "eyeSquint" to "x-squint",
        "jawOpen" to "x-open", "mouthSmile" to "x-smile", "mouthFrown" to "x-frown", "mouthPucker" to "x-pucker", "mouthFunnel" to "x-pucker", "mouthUpperUp" to "x-lip", "noseSneer" to "x-nose")

    /** The gap between the lips is measured directly and much steadier than the jaw score, so it leads. */
    private fun lips(gap: Float?, corner: Float?, talk: Float, swing: Float, v: HashMap<String, Float>) {
        v.remove("lipGap"); v.remove("lipCorner"); if (gap == null) return
        fun g(k: String) = v[k] ?: 0f
        if (corner != null) { // the tracker's own frown score often stays at zero, but drooping corners can be measured
            val c = habits.ranges["lipCorner"]?.takeIf { learn }
            val rest = .004f + if (c != null) (c[0].coerceIn(-.006f, .012f) - .004f) * c[2] else 0f
            val f = ((corner - rest - .006f) / .009f).coerceIn(0f, 1f)
            for (s in arrayOf("mouthFrownLeft", "mouthFrownRight")) v[s] = max(g(s), f)
        }
        val r = habits.ranges["lipGap"]?.takeIf { learn }
        val shut = .004f + if (r != null) (r[0].coerceIn(0f, .02f)) * r[2] else 0f
        val full = .22f + if (r != null) (r[1].coerceIn(.13f, .3f) - .22f) * r[3] else 0f
        // Teeth showing in a smile or snarl is a gap too, but not an open jaw.
        val teeth = .035f * max(g("mouthSmileLeft"), g("mouthSmileRight")) + .03f * max(g("mouthUpperUpLeft"), g("mouthUpperUpRight"))
        // Speech uses only a small part of the range, so it gets more of the movement. In fast speech the tracker lags and evens
        // the openings out; `swing`, how far this one is from the middle of the last moments, brings the up and down back.
        val open = ((gap + swing - shut - teeth) / (full - shut)).coerceIn(0f, 1f).pow(.62f)
        val parted = ((gap - shut) / .012f).coerceIn(0f, 1f)
        v["jawOpen"] = (open * .85f + g("jawOpen") * .15f) * parted
        for (k in arrayOf("mouthPucker", "mouthFunnel")) v[k] = g(k) * (1 - .5f * open)
        // On most avatars the lip shrug parts the lips, which is wrong for a closed mouth. The frown above says it better.
        for (k in arrayOf("mouthShrugLower", "mouthShrugUpper")) v[k] = g(k) * (.1f + .3f * parted)
        val press = .5f * talk * (1 - parted); for (k in arrayOf("mouthPressLeft", "mouthPressRight")) v[k] = max(g(k), press)
        v["mouthRollLower"] = max(g("mouthRollLower"), press * .6f)
        v["mouthClose"] = g("mouthClose") * parted
        // Shut lips hide the teeth, which is what makes M, B and P readable.
        for (k in arrayOf("mouthUpperUpLeft", "mouthUpperUpRight", "mouthLowerDownLeft", "mouthLowerDownRight", "mouthFunnel")) v[k] = g(k) * (.25f + .75f * parted)
    }

    /** The current avatar's own mouth shapes for A, O, U, E and I, if it has all of them. */
    @Volatile var vowels: List<String>? = null
    fun meet(a: Avatar?) {
        angry = a?.shapeNamed("Angry"); sad = a?.shapeNamed("Sad")
        vowels = listOf("aa", "oh", "ou", "e", "ih").map { k -> a?.shapeNamed("vrc.v_$k") ?: a?.shapeNamed("v_$k") ?: a?.shapeNamed(k) ?: if (k == "e") a?.shapeNamed("ee") else null }.takeIf { null !in it }?.filterNotNull()
    }

    /** The voice picks the form of the mouth; how far it opens and when it closes stays with the camera. */
    private fun speak(v: HashMap<String, Float>, s: Sound, gap: Float) {
        val k = Settings["voice"] / 100; val some = s.sure + s.teeth; if (k <= 0) return
        fun g(n: String) = v[n] ?: 0f
        // In a pause the lips often stay a little apart. That should look like a rest, not like a held sound. A real yawn still opens wide.
        val quiet = k * (1 - some * 2.5f).coerceIn(0f, 1f); v["jawOpen"] = g("jawOpen").let { it + (it.pow(2f) * 1.1f - it) * quiet }.coerceIn(0f, 1f)
        if (some < .02f) return
        fun more(n: String, x: Float) { for (e in arrayOf("Left", "Right")) v[n + e] = min(1f, g(n + e) + x) }
        val parted = ((gap - .004f) / .012f).coerceIn(0f, 1f)
        // An A opens wider than an E or O, an S hardly at all, and every syllable has its own swell.
        var jaw = g("jawOpen") * (1 + k * (.3f * s.open - .15f * s.wide - .2f * s.round - .5f * s.teeth)) * (1 - k * .45f * min(1f, some) * (1 - s.beat))
        val a = k * parted * (.18f + jaw) * min(1f, Settings["mouth"] / 100)
        val names = vowels
        if (names != null) {
            val u = (1 - jaw * 2.5f).coerceIn(.2f, .8f) // a narrow round mouth is a U, a taller one an O
            val add = floatArrayOf(a * s.open, a * s.round * (1 - u), a * s.round * u, a * s.wide * .5f, a * (s.wide * .5f + s.teeth * .4f))
            for (i in 0..4) v[names[i]] = min(.9f, add[i] * 1.1f)
            jaw *= 1 - .5f * k * s.sure // these shapes open the mouth themselves
            for (n in arrayOf("mouthPucker", "mouthFunnel")) v[n] = g(n) * (1 - .5f * k * s.round)
        } else {
            v["mouthFunnel"] = min(1f, g("mouthFunnel") + a * s.round * 1.1f); v["mouthPucker"] = min(1f, g("mouthPucker") + a * s.round * .5f)
            val ooh = g("mouthPucker") + g("mouthFunnel"); if (ooh > 1) { v["mouthPucker"] = g("mouthPucker") / ooh; v["mouthFunnel"] = g("mouthFunnel") / ooh }
            more("mouthStretch", a * (s.wide * .9f + s.teeth * .6f)); more("mouthLowerDown", a * (s.wide * .5f + s.teeth * .6f))
        }
        for (e in arrayOf("Left", "Right")) for (n in arrayOf("mouthStretch", "mouthSmile")) v[n + e] = g(n + e) * (1 - .4f * k * s.round * parted)
        v["jawOpen"] = jaw.coerceIn(0f, 1f)
    }

    /** The current avatar's own names for whole faces, if it has any. */
    @Volatile var angry: String? = null
    @Volatile var sad: String? = null
    private fun step(x: Float, a: Float, b: Float): Float { val t = ((x - a) / (b - a)).coerceIn(0f, 1f); return t * t * (3 - 2 * t) }

    /** Reads angry and sad from several signs together and lets the avatar show them properly. */
    private fun moods(v: HashMap<String, Float>) {
        fun g(k: String) = v[k] ?: 0f
        fun both(k: String) = (g(k + "Left") + g(k + "Right")) / 2
        val open = 1 - step(both("eyeBlink"), .25f, .9f) // mood and blink both pull the lid down, so the mood makes way
        val a = step(both("browDown"), .5f, .85f) * (1 - g("browInnerUp")) * (1 - .8f * both("mouthSmile")) * min(1.5f, Settings["x-angry"] / 100)
        val s = step(g("browInnerUp"), .12f, .45f) * step(both("mouthFrown"), .15f, .7f) * (1 - .8f * both("mouthSmile")) * min(1.5f, Settings["x-sad"] / 100)
        val still = 1 - min(1f, g("jawOpen") * 2)
        for (e in arrayOf("Left", "Right")) {
            v["mouthFrown$e"] = max(g("mouthFrown$e"), .5f * a * still).coerceAtMost(1f)
            if (angry != null) { v["browDown$e"] = g("browDown$e") * (1 - .4f * min(1f, a)); v["eyeSquint$e"] = g("eyeSquint$e") * (1 - min(1f, a)) }
            else { v["eyeSquint$e"] = max(g("eyeSquint$e"), .6f * a).coerceAtMost(1f); v["noseSneer$e"] = max(g("noseSneer$e"), .3f * a).coerceAtMost(1f) }
            if (sad == null) v["eyeBlink$e"] = max(g("eyeBlink$e"), .12f * s)
        }
        angry?.let { v[it] = (.85f * a * open).coerceAtMost(1f) }
        sad?.let { v[it] = (.85f * s * open).coerceAtMost(1f); v["browInnerUp"] = g("browInnerUp") * (1 - .5f * min(1f, s)) }
        if (sad == null) v["browInnerUp"] = min(1f, g("browInnerUp") * (1 + .8f * s))
    }

    /** Shapes are made to be used one at a time. Where several pull on the same skin, they share the room instead of adding up. */
    private fun calmDown(v: HashMap<String, Float>) {
        fun g(k: String) = v[k] ?: 0f
        // Pucker and funnel together bend the lower lip into a V, and the small lip shapes make it worse.
        val ooh = g("mouthPucker") + g("mouthFunnel")
        if (ooh > 1) { v["mouthPucker"] = g("mouthPucker") / ooh; v["mouthFunnel"] = g("mouthFunnel") / ooh }
        val p = min(1f, ooh)
        for (k in arrayOf("mouthShrugUpper", "mouthShrugLower", "mouthRollUpper", "mouthRollLower", "mouthPressLeft", "mouthPressRight")) v[k] = g(k) * (1 - .8f * p)
        for (s in arrayOf("Left", "Right")) {
            for (k in arrayOf("mouthStretch", "mouthUpperUp", "mouthLowerDown")) v[k + s] = g(k + s) * (1 - .6f * p)
            // A snarl is lip, nose and brow at once; full force on all three shows the gums and tears at the eyelids.
            val lip = g("mouthUpperUp$s"); val nose = g("noseSneer$s"); val brow = g("browDown$s"); val pull = lip + nose + brow * .5f
            if (pull > 1.5f) { val k = 1.5f / pull; v["mouthUpperUp$s"] = lip * k; v["noseSneer$s"] = nose * k; v["browDown$s"] = brow * (.5f + .5f * k) }
        }
        for ((k, x) in v.entries.toList()) fine[k.removeSuffix("Left").removeSuffix("Right")]?.let { v[k] = (x * Settings[it] / 100).coerceIn(0f, 1f) }
    }

    /** Sideways the scores grow evenly with the angle of the eye, up to about 30 degrees, so they are taken as they come: 1 stands for Aim.FULL, and the avatar knows how far that is for its own eyes.
     *  Up and down they do not, so there they stay a share of what the avatar can do. */
    private fun gaze(raw: Map<String, Float>, v: HashMap<String, Float>) {
        val k = Settings["x-turn"] / 100 * Aim.REAL // so 100 fits a real face
        for (s in arrayOf("Left", "Right")) {
            for (n in arrayOf("eyeLookIn$s", "eyeLookOut$s")) raw[n]?.let { v[n] = max(0f, it - .05f) * k }
            for (n in arrayOf("eyeLookUp$s", "eyeLookDown$s")) v[n]?.let { v[n] = min(1f, it * k) }
        }
    }

    /** `talk` says from 0 to 1 whether the mouth was open a moment ago, which tells an M from a resting mouth. */
    fun shape(raw: Map<String, Float>, talk: Float = 0f, swing: Float = 0f, sound: Sound? = null): HashMap<String, Float> {
        val v = HashMap<String, Float>(raw.size * 2); val calm = calm; val most = most
        for ((k, x) in raw) {
            var (lo, hi) = range[k.removeSuffix("Left").removeSuffix("Right")] ?: (.05f to .9f)
            if (calm != null) {
                val c = calm[k] ?: 0f
                most[k]?.let { hi = max(c + .12f, it * .92f) }
                lo = max(.01f, min(c + .03f, hi - .08f))
            }
            habits.ranges[k]?.takeIf { learn }?.let { r ->
                // Learning moves the range away from its starting point only as fast as there is proof, and only so far.
                val usual = range[k.removeSuffix("Left").removeSuffix("Right")] ?: (.05f to .9f)
                lo += ((r[0] + .03f).coerceIn(usual.first * .5f, usual.first + if (k.startsWith("browDown") || k.startsWith("eyeSquint")) .6f else .3f) - lo) * r[2]
                hi += (r[1].coerceIn(usual.second * (help[k.removeSuffix("Left").removeSuffix("Right")] ?: .75f), usual.second * 1.25f) - hi) * r[3]
                if (k.startsWith("eyeBlink")) hi = min(hi, .65f)
                hi = max(hi, lo + .12f)
            }
            v[k] = ((x - lo) / (hi - lo)).coerceIn(0f, 1f)
        }
        fun g(k: String) = v[k] ?: 0f
        lips(raw["lipGap"], raw["lipCorner"], talk, swing, v)
        for (k in arrayOf("eyeWide", "mouthFrown")) { val m = max(g(k + "Left"), g(k + "Right")); v[k + "Left"] = m; v[k + "Right"] = m }
        for (s in arrayOf("Left", "Right")) {
            v["noseSneer$s"] = max(g("noseSneer$s"), g("mouthUpperUp$s") * g("browDown$s"))
            v["eyeSquint$s"] = g("eyeSquint$s") * (1 - g("eyeBlink$s"))
            v["eyeWide$s"] = g("eyeWide$s") * (1 - g("eyeBlink$s"))
            v["mouthFrown$s"] = g("mouthFrown$s") * (1 - g("mouthSmile$s"))
        }
        for (k in v.keys.toList()) if (!k.startsWith("eyeLook") && !k.startsWith("eyeBlink"))
            v[k] = (g(k) * Settings[if (k.startsWith("brow")) "brows" else if (k.startsWith("eye")) "eyes" else "mouth"] / 100).coerceIn(0f, 1f)
        gaze(raw, v)
        calmDown(v)
        if (sound != null) speak(v, sound, raw["lipGap"] ?: (g("jawOpen") * .1f))
        moods(v)
        v["mouthClose"] = min(g("mouthClose"), g("jawOpen"))
        return v
    }
}

/** Colour of the room and the side the light comes from. `shine` is the light from every side, see Shine; null when it could not be read. */
class Light(val c: FloatArray, val side: Float, val shine: FloatArray? = null)

/** Dynamic lighting: reads from the real face how much light of which colour arrives from which side, so the avatar can be lit the same way.
 *  Light on a surface is described as a + b · (direction the surface faces), for red, green and blue on their own.
 *  The result holds a, b.x, b.y, b.z with three colours each, then the glow behind the head: its middle, how it changes to the right and upwards. */
object Shine {
    /** Places on the face without lips, eyes or much beard, as numbers of the tracker's points, and where each one faces when looking straight at the camera. */
    val spots = intArrayOf(151, 5, 195, 199, 69, 299, 50, 280, 117, 346, 205, 425, 187, 411, 123, 352)
    private val ways = floatArrayOf(0f, .27f, .96f, 0f, .55f, .84f, 0f, .78f, .63f, 0f, -.16f, .99f, -.42f, .23f, .88f, .42f, .23f, .88f, -.57f, .24f, .78f, .57f, .24f, .78f,
        -.63f, .34f, .69f, .63f, .34f, .69f, -.42f, .07f, .91f, .42f, .07f, .91f, -.67f, -.16f, .73f, .67f, -.16f, .73f, -.88f, .13f, .45f, .88f, .13f, .45f)
    private val skin = floatArrayOf(1.34f, .88f, .70f) // the usual tint of skin, dark or light; only its hue counts
    private fun lum(c: FloatArray) = c[0] * .3f + c[1] * .59f + c[2] * .11f

    /** `seen` holds the colour of every spot, or null where it is outside the picture. `room` is the average colour of the whole picture, `glow` as described above. */
    fun of(seen: List<FloatArray?>, head: FloatArray, room: FloatArray, glow: FloatArray): FloatArray? {
        val k = sqrt(head[0] * head[0] + head[1] * head[1] + head[2] * head[2]); if (k < 1e-4f) return null
        val way = ArrayList<FloatArray>(); val got = ArrayList<FloatArray>()
        for ((i, c) in seen.withIndex()) if (c != null) {
            val x = ways[i * 3]; val y = ways[i * 3 + 1]; val z = ways[i * 3 + 2]
            val n = FloatArray(4) { if (it == 0) 1f else (head[it - 1] * x + head[3 + it] * y + head[7 + it] * z) / k }
            if (n[3] > .15f) { way += n; got += FloatArray(3) { c[it].coerceIn(0f, 1f).pow(2.2f) } } // turned away from the camera, a spot shows something else
        }
        if (way.size < 8) return null
        val mean = FloatArray(3) { c -> max(.0005f, got.map { it[c] }.average().toFloat()) }
        val trust = FloatArray(way.size) { 1f }; var fit = Array(3) { FloatArray(4) }
        // Hair, glasses or a hand do not fit the rest of the face. What fits badly counts less in the next round.
        repeat(4) {
            fit = Array(3) { c -> solve(way, FloatArray(way.size) { got[it][c] / mean[c] }, trust) ?: return null }
            for (i in way.indices) { var off = 0f; for (c in 0..2) off += abs(got[i][c] / mean[c] - (0..3).sumOf { (fit[c][it] * way[i][it]).toDouble() }.toFloat()) / 3; trust[i] = 1 / (1 + (off / .15f).pow(2)) }
        }
        // How bright it is comes from the room alone. Taken from the face, dark skin would make the avatar dark and light skin make it pale.
        val r = FloatArray(3) { max(.0005f, room[it]).pow(2.2f) }
        val level = ((lum(r) / .2f).pow(.75f) * .62f).coerceIn(.12f, 1.25f)
        // The tint is read from the face, but counts only as far as the room has it too. Otherwise it may be the skin itself, and a tint that only the room has is a painted wall or clothes.
        val x = FloatArray(3) { ln((mean[it] / lum(mean) / skin[it]).coerceIn(.2f, 3f)) }; val y = FloatArray(3) { ln((r[it] / lum(r)).coerceIn(.2f, 3f)) }
        fun dot(p: FloatArray, q: FloatArray) = p[0] * q[0] + p[1] * q[1] + p[2] * q[2]
        val lx = sqrt(dot(x, x)) + 1e-4f; val ly = sqrt(dot(y, y)) + 1e-4f; val both = (dot(x, y) / lx / ly * sqrt(ly / lx)).coerceIn(0f, 1f)
        val hue = FloatArray(3) { exp(x[it] * both) }; val h = lum(hue)
        val o = FloatArray(21) { i -> if (i < 12) fit[i % 3][i / 3] * hue[i % 3] / h * level else glow[i - 12] }
        return if (o.all { it.isFinite() }) o else null
    }

    /** Least squares for four unknowns, slightly pulled towards even light so that a few odd spots cannot make it wild. */
    private fun solve(way: List<FloatArray>, y: FloatArray, trust: FloatArray): FloatArray? {
        val m = Array(4) { FloatArray(5) }
        for ((i, n) in way.withIndex()) for (a in 0..3) { for (b in 0..3) m[a][b] += n[a] * n[b] * trust[i]; m[a][4] += n[a] * y[i] * trust[i] }
        for (a in 1..3) m[a][a] += .25f
        for (i in 0..3) {
            val p = (i..3).maxByOrNull { abs(m[it][i]) }!!; val t = m[i]; m[i] = m[p]; m[p] = t; if (abs(m[i][i]) < 1e-6f) return null
            for (j in 0..3) if (j != i) { val f = m[j][i] / m[i][i]; for (q in i..4) m[j][q] -= f * m[i][q] }
        }
        return FloatArray(4) { m[it][4] / m[it][it] }
    }
}

/** What the avatar's light should look like now, eased so it never flickers. */
class Look {
    private var c: FloatArray? = null
    private var side = 0f
    val tint = FloatArray(3); val sun = FloatArray(3)
    var detail = 1f; var lit = 1f; var soft = 0f; var shadow = 0f; var colour = 1f; var shade = 0f
    /** Dynamic room light: how strongly it applies (0 is off), the light as Shine describes it, and the glow behind the head. */
    var dynamic = 0f; private set
    val shine = FloatArray(12); val glow = FloatArray(9)
    private var goal: FloatArray? = null; private var near: FloatArray? = null
    fun forget() { c = null; goal = null; near = null }
    fun learn(l: Light?, f: Float) {
        if (l == null) return
        if (l.shine != null) { goal = l.shine; if (near == null || f >= 1f) near = l.shine.clone() }
        val o = c; if (o == null) { c = l.c.clone(); side = l.side; return }
        for (i in 0..2) o[i] += (l.c[i] - o[i]) * f
        side += (l.side - side) * f
    }
    fun update(longSide: Int) {
        val room = Settings["room"]; val m = if (room < .5f) 0f else Settings["match"] / 100; val k = Settings["warm"] / 100 * .22f
        val o = c
        for (i in 0..2) tint[i] = 1f
        if (o != null) {
            val l = max(.02f, o[0] * .3f + o[1] * .59f + o[2] * .11f); val b = (l / .46f).pow(.6f).coerceIn(.4f, 1.1f)
            for (i in 0..2) tint[i] = 1 + (b * sqrt(max(.02f, o[i]) / l).coerceIn(.8f, 1.2f) - 1) * m
        }
        val bright = Settings["bright"] / 100
        for (i in 0..2) tint[i] *= bright
        tint[0] *= 1 + k; tint[2] *= 1 - k
        colour = Settings["colour"] / 100; shade = Settings["shade"] / 100; detail = Settings["detail"] / 100; lit = Settings["glow"] / 100
        sun[0] = ((if (o == null) 0f else side) * m * 1.2f + Settings["side"] / 100 * 1.6f).coerceIn(-1.8f, 1.8f); sun[1] = .7f; sun[2] = .6f
        val n = sqrt(sun[0] * sun[0] + sun[1] * sun[1] + sun[2] * sun[2]); for (i in 0..2) sun[i] /= n
        soft = Settings["soft"] / 100 * 3 * longSide / 1920; shadow = Settings["shadow"] / 100 * .8f
        val s = near; val g = goal; dynamic = 0f
        if (s == null || g == null) return
        for (i in s.indices) s[i] += (g[i] - s[i]) * .1f // the light is read a few times a second, but moves a little in every picture
        if (room < 1.5f) return
        dynamic = m; val turn = shade * 2 // the normal position of Shading is the light as it was read
        for (i in 0..11) shine[i] = if (i < 3) s[i] else s[i] * turn
        val by = Settings["side"] / 100 * .8f; for (i in 0..2) shine[3 + i] += s[i] * by
        for (i in 0..8) glow[i] = s[12 + i]
        for (i in 0..2) tint[i] = bright // the room is already in the light
        tint[0] *= 1 + k; tint[2] *= 1 - k
    }
}

internal fun Any?.obj(): Map<String, Any?> { @Suppress("UNCHECKED_CAST") return this as Map<String, Any?> }
internal fun Map<String, Any?>.list(k: String) = (this[k] as? List<*>) ?: emptyList<Any?>()
internal fun Map<String, Any?>.int(k: String) = (this[k] as? Double)?.toInt() ?: 0

/** A list of numbers from a GLB file. It can be written out in full, or name only the places that are not zero, or both. */
internal fun gltfNumbers(b: ByteBuffer, bin: Int, views: List<Any?>, accessor: Any?): FloatArray {
    val a = accessor.obj(); val n = mapOf("SCALAR" to 1, "VEC2" to 2, "VEC3" to 3, "VEC4" to 4, "MAT4" to 16).getValue(a["type"] as String)
    val c = a.int("count"); val r = FloatArray(c * n); val norm = a["normalized"] == true
    fun number(o: Int, ct: Int) = when (ct) { 5126 -> b.getFloat(o); 5125 -> b.getInt(o).toFloat(); 5123 -> (b.getShort(o).toInt() and 0xffff).toFloat().let { if (norm) it / 65535 else it }
        5121 -> (b.get(o).toInt() and 0xff).toFloat().let { if (norm) it / 255 else it }; 5122 -> b.getShort(o).toFloat().let { if (norm) max(it / 32767, -1f) else it }; else -> b.get(o).toFloat().let { if (norm) max(it / 127, -1f) else it } }
    fun wide(ct: Int) = when (ct) { 5120, 5121 -> 1; 5122, 5123 -> 2; else -> 4 }
    val ct = a.int("componentType"); val size = wide(ct)
    a["bufferView"]?.let { views[(it as Double).toInt()].obj() }?.let { v ->
        val start = bin + v.int("byteOffset") + a.int("byteOffset"); val stride = v.int("byteStride").let { if (it == 0) n * size else it }
        for (p in 0 until c) for (k in 0 until n) r[p * n + k] = number(start + p * stride + k * size, ct)
    }
    a["sparse"]?.obj()?.let { s ->
        val at = s["indices"].obj(); val to = s["values"].obj(); val it0 = at.int("componentType")
        val i0 = bin + views[at.int("bufferView")].obj().int("byteOffset") + at.int("byteOffset"); val v0 = bin + views[to.int("bufferView")].obj().int("byteOffset") + to.int("byteOffset")
        for (j in 0 until s.int("count")) { val o = i0 + j * wide(it0); val p = when (it0) { 5121 -> b.get(o).toInt() and 0xff; 5123 -> b.getShort(o).toInt() and 0xffff; else -> b.getInt(o) }
            for (k in 0 until n) r[p * n + k] = number(v0 + (j * n + k) * size, ct) }
    }
    return r
}

/** The three textures a material can have: its colour, how its surface leans in small places, and where it shines by itself. */
object Slots {
    const val COLOUR = "colour"; const val NORMAL = "normal"; const val GLOW = "glow"
    val all = listOf(COLOUR, NORMAL, GLOW)
    /** The name of one slot of one material in a map. Names of materials never hold a tab. */
    fun of(material: String, kind: String) = "$material\t$kind"
    /** The longest side that is kept, because a texture of 4096 takes 85 MB. The colour is what one sees most, so it may be large. */
    fun most(kind: String) = when (kind) { NORMAL -> 2048; GLOW -> 1024; else -> 4096 }
    private val glow = Regex("emis|emit", RegexOption.IGNORE_CASE); private val normal = Regex("normal|_nrml?(?![a-z])|_nor(?![a-z])|_nm(?![a-z])|_n(?![a-z])", RegexOption.IGNORE_CASE)
    private val colour = Regex("base|albedo|diffuse|colou?r", RegexOption.IGNORE_CASE); private val shine = Regex("glow|_em?(?![a-z])|illum", RegexOption.IGNORE_CASE)
    private val other = Regex("rough|metal|smooth|mask|_ao(?![a-z])|occlusion|height|bump|specular|matcap", RegexOption.IGNORE_CASE)
    /** Which slot a texture file is for, judged by its name, or null for one that the app has no use for. */
    fun kindOf(file: String): String? { val n = file.substringBeforeLast('.')
        return when { glow.containsMatchIn(n) -> GLOW; normal.containsMatchIn(n) -> NORMAL; colour.containsMatchIn(n) -> COLOUR; shine.containsMatchIn(n) -> GLOW; other.containsMatchIn(n) -> null; else -> COLOUR } }
    /** A file name without the words that tell the slot, so that textures of the same part can be matched with each other. */
    fun stem(file: String) = file.substringBeforeLast('.').lowercase().replace(Regex("normals?|emissi(on|ve)|emit|base|albedo|diffuse|colou?r|glow|map|_(d|n|nrml?|nor|nm|em?|c|bc)(?![a-z])"), "").filter { it.isLetterOrDigit() }
}

/** What an avatar has on, ready to draw: the pieces left out, by name, for a slot the texture file that takes the place of the avatar's own (nothing in place of the name for a slot that was emptied), and how far its own shapes are moved, from 0 to 1.
 *  With `bare`, slots that are not named are empty; otherwise they have what the avatar's file brings. */
class Wear(val off: Set<String> = emptySet(), val pictures: Map<String, String> = emptyMap(), val shapes: Map<String, Float> = emptyMap(), val bare: Boolean = false)

/** How one of the avatar's shapes for looking sideways turns the eye, found out from the way its points move. Avatars differ a lot here: one turns its eyes by 10 degrees at most, another by 40.
 *  Real eyeballs turn around a middle, so they can be turned further than the shape goes without bulging. Flat eyes only slide, and so does this. */
class Aim private constructor(/** The angle of the shape as it is, in radians. */ val full: Float, /** As far as it may go, so that the iris does not end up under the lid. */ var most: Float, private val middle: FloatArray?, private val axis: FloatArray,
    /** The angle around the middle. Differs from `full` where the middle lies far behind the eye. */ private val way: Float = full) {
    /** How much of the turn each point takes part in; below 0 for points that move in another way, such as lids. */
    fun shares(pos: FloatArray, at: IntArray, d: FloatArray): FloatArray {
        val c = middle ?: return FloatArray(at.size) { -1f }
        val m = matrix(way)
        return FloatArray(at.size) { i ->
            val e = by(m, pos, at[i] * 3, c); var de = 0f; var ee = 0f; var dd = 0f
            for (k in 0..2) { val x = d[i * 3 + k]; de += x * e[k]; ee += e[k] * e[k]; dd += x * x }
            val s = if (ee > 0) de / ee else 0f; var off = 0f; for (k in 0..2) { val x = d[i * 3 + k] - s * e[k]; off += x * x }
            if (s > .02f && s < 1.2f && off < .09f * dd) s else -1f
        }
    }
    /** Moves the points in `q` as looking this far to the side does. */
    fun turn(angle: Float, pos: FloatArray, at: IntArray, d: FloatArray, share: FloatArray, q: FloatArray) {
        val a = min(angle, most); val w = a / full; val c = middle; val m = if (c != null) matrix(w * way) else null; val rest = if (c != null) min(1f, w) else w
        for (i in at.indices) { val o = at[i] * 3; val s = share[i]
            if (m != null && s > 0) {
                val x = pos[o] - c!![0]; val y = pos[o + 1] - c[1]; val z = pos[o + 2] - c[2]
                for (k in 0..2) q[o + k] += (m[k] * x + m[4 + k] * y + m[8 + k] * z - (if (k == 0) x else if (k == 1) y else z)) * s
            } else for (k in 0..2) q[o + k] += d[i * 3 + k] * rest }
    }
    private fun matrix(a: Float) = sin(a / 2).let { M4.quat(axis[0] * it, axis[1] * it, axis[2] * it, cos(a / 2)) }
    private fun by(m: FloatArray, pos: FloatArray, o: Int, c: FloatArray): FloatArray { val x = pos[o] - c[0]; val y = pos[o + 1] - c[1]; val z = pos[o + 2] - c[2]; return floatArrayOf(m[0] * x + m[4] * y + m[8] * z - x, m[1] * x + m[5] * y + m[9] * z - y, m[2] * x + m[6] * y + m[10] * z - z) }

    companion object {
        /** The angle that a tracker score of 1 stands for; measured with drawn faces whose eyes were turned by known angles. */
        const val FULL = 36 * PI.toFloat() / 180
        /** On a real face the scores are lower than on the drawn ones; found by trying on the phone, with two avatars. */
        const val REAL = 1.5f

        /** `points` are the places of the moved points and `d` how the shape moves them, `half` is half the width of the eye's opening. Null if the shape seems not to move the iris; then it stays an ordinary shape. */
        fun of(points: FloatArray, d: FloatArray, half: Float): Aim? {
            val n = points.size / 3; if (n < 3 || half <= 0) return null
            fun long(i: Int) = sqrt(d[i * 3] * d[i * 3] + d[i * 3 + 1] * d[i * 3 + 1] + d[i * 3 + 2] * d[i * 3 + 2])
            val far = FloatArray(n) { long(it) }; val top = far.max(); if (top <= 0) return null
            turning(points, d, far, top, half)?.let { return it }
            var side = 0f; var count = 0; for (i in 0 until n) if (far[i] > .6f * top) { side += d[i * 3]; count++ }
            return slid(abs(side / count), half, null, floatArrayOf(0f, 1f, 0f), 0f)
        }
        /** An iris that slides this far looks as if an eyeball that fits the opening had turned by this angle. */
        private fun slid(slide: Float, half: Float, middle: FloatArray?, axis: FloatArray, way: Float): Aim? {
            if (slide < .12f * half) return null
            val full = asin(min(.95f, slide / (.8f * half)))
            return Aim(full, full * (ROOM * half / slide).coerceIn(1f, 2.5f), middle, axis, way)
        }
        private const val ROOM = .75f // how far the middle of the iris may go, as a share of half the opening

        /** Looks for one turn around one middle that explains most of the movement. The lids often move along; they are sorted out step by step. */
        private fun turning(p: FloatArray, d: FloatArray, far: FloatArray, top: Float, half: Float): Aim? {
            val n = far.size; val step = max(1, n / 1500); val mid = FloatArray(3); var sum = 0f
            for (i in 0 until n step step) { sum += far[i]; for (k in 0..2) mid[k] += p[i * 3 + k] * far[i] }
            for (k in 0..2) mid[k] /= sum
            // For a turn by a, d = 2 tan(a / 2) · axis × (halfway point - middle), so `x` holds the axis times that, and a shift.
            var x = DoubleArray(6); val row = DoubleArray(6)
            for (round in 0 until 12) {
                val a = Array(6) { DoubleArray(7) }
                for (i in 0 until n step step) {
                    val q = DoubleArray(3) { ((p[i * 3 + it] + d[i * 3 + it] / 2 - mid[it]) / half).toDouble() }; val e = DoubleArray(3) { (d[i * 3 + it] / half).toDouble() }
                    var off = 0.0; if (round > 0) for (k in 0..2) { val t = e[k] - cross(x, q, k) - x[3 + k]; off += t * t }
                    val loose = (if (round < 6) .4 else .15) * top / half; val w = far[i] / top / (1 + off / (loose * loose)).let { it * it }
                    for (k in 0..2) { row.fill(0.0); row[(k + 1) % 3] = q[(k + 2) % 3]; row[(k + 2) % 3] = -q[(k + 1) % 3]; row[3 + k] = 1.0
                        for (r in 0..5) { for (c in 0..5) a[r][c] += w * row[r] * row[c]; a[r][6] += w * row[r] * e[k] } }
                }
                x = solve(a) ?: return null
            }
            val size = sqrt(x[0] * x[0] + x[1] * x[1] + x[2] * x[2]); if (size < 1e-6) return null
            val full = 2 * atan(size / 2).toFloat(); if (full < .07f || full > 1.05f || abs(x[1]) < .6 * size) return null // from 4 to 60 degrees, and sideways
            val axis = FloatArray(3) { (x[it] / size).toFloat() }
            val middle = FloatArray(3) { k -> mid[k] + half * (cross(x, doubleArrayOf(x[3], x[4], x[5]), k) / (size * size)).toFloat() }
            val sure = Aim(full, full, middle, axis); val share = sure.shares(p, IntArray(n) { it }, d); var turned = 0f; var all = 0f; var front = 0f
            for (i in 0 until n) { all += far[i]; if (share[i] > 0) { turned += far[i]; if (share[i] > .5f) front = max(front, middle[2] - p[i * 3 + 2]) } } // the head looks along -Z
            if (turned < .4f * all || front <= 0) return null
            if (front > 2 * half) return slid(2 * front * sin(full / 2), half, middle, axis, full) // so far behind the eye that the iris really slides over a curved face
            return Aim(full, max(full, asin(min(.7f, ROOM * half / front))), middle, axis)
        }
        private fun cross(a: DoubleArray, b: DoubleArray, k: Int) = a[(k + 1) % 3] * b[(k + 2) % 3] - a[(k + 2) % 3] * b[(k + 1) % 3]
        private fun solve(a: Array<DoubleArray>): DoubleArray? {
            for (i in 0..5) a[i][i] += 1e-9
            for (c in 0..5) {
                val r = (c..5).maxByOrNull { abs(a[it][c]) }!!; if (abs(a[r][c]) < 1e-12) return null
                val t = a[c]; a[c] = a[r]; a[r] = t
                for (i in 0..5) if (i != c) { val f = a[i][c] / a[c][c]; for (k in c..6) a[i][k] -= f * a[c][k] }
            }
            return DoubleArray(6) { a[it][6] / a[it][it] }
        }
    }
}

/** A head read from a GLB file with ARKit face shapes. Moves its points on the processor, which is quick for this size. */
class Avatar(file: ByteArray) {
    class Node(val name: String, val t: FloatArray, val r: FloatArray?, val s: FloatArray?) {
        var parent = -1; var bendX = 0f; var bendZ = 0f
        val world = FloatArray(16)
    }
    private class Morph(val at: IntArray, val d: FloatArray) { var share: FloatArray? = null }
    class Part(val both: Boolean, val count: Int, val uv: FloatArray, val tri: IntArray, val image: Int, val colour: FloatArray, internal val pos: FloatArray, internal val nor: FloatArray, internal val joint: IntArray, internal val weight: FloatArray, val name: String = "", val material: String = "", val holes: Boolean = false, /** The numbers of the other two textures, or -1. */ val normal: Int = -1, val glow: Int = -1, val glowColour: FloatArray = floatArrayOf(1f, 1f, 1f)) {
        fun image(kind: String) = when (kind) { Slots.NORMAL -> normal; Slots.GLOW -> glow; else -> image }
        internal val moved = FloatArray(pos.size)
        /** Position and normal of every point, six numbers each. */
        val out: FloatBuffer = ByteBuffer.allocateDirect(count * 24).order(ByteOrder.nativeOrder()).asFloatBuffer()
        internal val line = FloatArray(count * 6)
    }
    private class Spring(val node: Node, val k: Float) { var x = 0f; var z = 0f; var vx = 0f; var vz = 0f }

    val parts = ArrayList<Part>()
    val images = ArrayList<ByteArray>()
    /** Pieces the file has but the app does not show, because no bone holds them. */
    val left = ArrayList<String>()
    @Volatile var wear = Wear()
    /** The names of the pieces. Several can share a name, such as the frame and the lenses of a pair of glasses; they count as one. */
    val pieces get() = parts.map { it.name }.distinct()
    /** The pieces that look like something to put on or take off: not the face, and nothing whose name says that it belongs to the head. */
    fun extras() = pieces.filter { n ->
        val face = parts.indices.any { parts[it].name == n && "jawOpen" in morphs[it] }
        !face && (Regex("glass|goggle|earring|mask|hat|cap|hood|mic|phone|piercing|band|clip|bow", RegexOption.IGNORE_CASE).containsMatchIn(n) || !Regex("eye|hair|face|head|body|teeth|tooth|tongue|brow|lash|mouth|jaw|nose|ear|fur|fluff|neck|horn", RegexOption.IGNORE_CASE).containsMatchIn(n))
    }
    /** The names of the materials. Each has its own slots for textures. */
    val materials get() = parts.map { it.material }.distinct()
    /** Whether the file itself has a texture for this slot. */
    fun brings(material: String, kind: String) = parts.any { it.material == material && it.image(kind) >= 0 }
    /** The file's own shapes, such as other ears, in the order of the file: all that move something and that neither face tracking nor speech uses. */
    val ownShapes: List<String> get() = morphs.flatMap { m -> m.filterValues { it.at.isNotEmpty() }.keys }.distinct().filter { it.lowercase() !in taken && !it.startsWith("vrc.", true) }
    /** Those that seem to change how the head is built. The others are mostly expressions; the user can add them. */
    fun likelyShapes() = ownShapes.filter { n -> n.replace(Regex("(?<=[a-z])(?=[A-Z])"), " ").lowercase().split(Regex("[^a-z]+")).any { it.removeSuffix("s").removeSuffix("e") in build } }
    val shapes: Int
    /** Finds a shape whatever its spelling, such as Angry or angry. */
    fun shapeNamed(name: String) = morphs.flatMap { it.keys }.firstOrNull { it.equals(name, true) }
    val eye = FloatArray(3)
    private val nodes: List<Node>
    private val order: IntArray
    private val joints: IntArray
    private val inverse: FloatArray
    private val morphs = ArrayList<Map<String, Morph>>()
    private val springs = ArrayList<Spring>()
    /** How each of the four shapes for looking sideways turns its eye. */
    private val aims = HashMap<String, Aim>()
    /** How far the eyes turn sideways: with the shapes as they are, and at most, in degrees. For Copy results. */
    fun gaze() = aims.entries.sortedBy { it.key }.joinToString(", ") { (k, a) -> "${k.removePrefix("eyeLook")} ${Math.round(a.full * 180 / PI)}° to ${Math.round(a.most * 180 / PI)}°" }.ifEmpty { "not found" }
    private val turn = FloatArray(16)
    private var turned = false

    init {
        val b = ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN)
        require(file.size > 28 && b.getInt(0) == 0x46546C67) { "this is not a GLB file" }
        val jl = b.getInt(12)
        val g = Json(String(file, 20, jl, Charsets.UTF_8)).read().obj()
        val bin = 20 + jl + 8
        val views = g.list("bufferViews"); val accs = g.list("accessors")
        fun numbers(i: Int) = gltfNumbers(b, bin, views, accs[i])
        fun Any?.floats() = (this as? List<*>)?.map { (it as Double).toFloat() }?.toFloatArray()
        val raw = g.list("nodes").map { it.obj() }
        nodes = raw.map { Node(it["name"] as? String ?: "", it["translation"].floats() ?: FloatArray(3), it["rotation"].floats(), it["scale"].floats()) }
        raw.forEachIndexed { i, n -> for (c in n.list("children")) nodes[(c as Double).toInt()].parent = i }
        val seen = ArrayList<Int>(); fun visit(i: Int) { if (i in seen) return; if (nodes[i].parent >= 0) visit(nodes[i].parent); seen += i }
        nodes.indices.forEach(::visit); order = seen.toIntArray()
        val skin = g.list("skins").firstOrNull()?.obj() ?: throw IllegalArgumentException("this file has no head bones")
        joints = skin.list("joints").map { (it as Double).toInt() }.toIntArray()
        inverse = numbers(skin.int("inverseBindMatrices"))
        val meshes = g.list("meshes"); val mats = g.list("materials"); val texs = g.list("textures"); val imgs = g.list("images")
        for (im in imgs) { val v = views[im.obj().int("bufferView")].obj(); val o = bin + v.int("byteOffset"); images += file.copyOfRange(o, o + v.int("byteLength")) }
        var most = 0
        for (n in raw) {
            val mesh = meshes.getOrNull((n["mesh"] as? Double)?.toInt() ?: continue)?.obj() ?: continue
            val name = (n["name"] ?: mesh["name"] ?: "no name").toString().replace(Regex("\\s+"), " ")
            if (n["skin"] == null) { left += name; continue }
            for (p0 in mesh.list("primitives")) {
                val p = p0.obj(); val at = p["attributes"].obj(); val pos = numbers(at.int("POSITION")); val c = pos.size / 3
                val mat = (p["material"] as? Double)?.let { mats[it.toInt()].obj() }; val pbr = mat?.get("pbrMetallicRoughness")?.obj()
                fun source(t: Any?) = t?.obj()?.let { texs[it.int("index")].obj().int("source") } ?: -1
                val image = source(pbr?.get("baseColorTexture")); val lit = mat?.get("emissiveFactor").floats()?.takeIf { it.size == 3 && it.any { x -> x > 0 } } // without a factor the format says that nothing glows
                parts += Part(mat?.get("doubleSided") == true, c, at["TEXCOORD_0"]?.let { numbers((it as Double).toInt()) } ?: FloatArray(c * 2), p["indices"]?.let { q -> numbers((q as Double).toInt()).let { f -> IntArray(f.size) { f[it].toInt() } } } ?: IntArray(c) { it },
                    image, pbr?.get("baseColorFactor").floats() ?: floatArrayOf(1f, 1f, 1f, 1f), pos, numbers(at.int("NORMAL")), numbers(at.int("JOINTS_0")).let { f -> IntArray(f.size) { f[it].toInt() } }, numbers(at.int("WEIGHTS_0")), name, (mat?.get("name") ?: "no name").toString().replace(Regex("\\s+"), " "), mat?.get("alphaMode") == "MASK", source(mat?.get("normalTexture")), if (lit != null) source(mat?.get("emissiveTexture")) else -1, lit ?: floatArrayOf(1f, 1f, 1f))
                val names = (mesh["extras"] as? Map<*, *>)?.get("targetNames") as? List<*> ?: emptyList<Any>()
                val shapes = LinkedHashMap<String, Morph>()
                p.list("targets").forEachIndexed { i, t ->
                    val d = numbers(t.obj().int("POSITION")); val hit = (0 until c).filter { abs(d[it * 3]) + abs(d[it * 3 + 1]) + abs(d[it * 3 + 2]) > 1e-6f }.toIntArray()
                    shapes[names.getOrNull(i) as? String ?: "$i"] = Morph(hit, FloatArray(hit.size * 3) { d[hit[it / 3] * 3 + it % 3] })
                }
                if ("jawOpen" in shapes) most = max(most, shapes.size)
                morphs += shapes
            }
        }
        shapes = most
        require(shapes > 0) { "this file has no face tracking shapes (ARKit names)" }
        pose()
        val l = nodes.find { it.name.replace(".", "") == "eyeL" }; val r = nodes.find { it.name.replace(".", "") == "eyeR" }
        for (i in 0..2) eye[i] = if (l != null && r != null) (l.world[12 + i] + r.world[12 + i]) / 2 else floatArrayOf(0f, .128f, -.02f)[i]
        for (n in nodes) { val s = n.name.replace(".", ""); if (Regex("^(ear1|earA1|hairroot00[123]|hair0)", RegexOption.IGNORE_CASE).containsMatchIn(s)) springs += Spring(n, if (s.startsWith("ear", true)) 1f else .6f) }
        aim()
        move(emptyMap())
    }

    private fun aim() {
        fun gather(name: String): Pair<FloatArray, FloatArray> { // over all pieces, because pupils are often one of their own
            val hits = morphs.indices.mapNotNull { i -> morphs[i][name]?.let { i to it } }
            return hits.flatMap { (i, s) -> s.at.flatMap { q -> List(3) { parts[i].pos[q * 3 + it] } } }.toFloatArray() to hits.flatMap { it.second.d.asList() }.toFloatArray()
        }
        for (s in arrayOf("Left", "Right")) {
            val (p, d) = gather("eyeBlink$s"); val far = FloatArray(d.size / 3) { abs(d[it * 3]) + abs(d[it * 3 + 1]) + abs(d[it * 3 + 2]) }; val top = far.maxOrNull() ?: continue
            val xs = far.indices.filter { far[it] > .5f * top }.map { p[it * 3] }; val half = (xs.max() - xs.min()) / 2
            for (n in arrayOf("eyeLookIn$s", "eyeLookOut$s")) { val (q, e) = gather(n); val a = Aim.of(q, e, half) ?: continue; aims[n] = a
                morphs.forEachIndexed { i, m -> m[n]?.let { it.share = a.shares(parts[i].pos, it.at, it.d) } } }
        }
        val most = aims.values.minOfOrNull { it.most } ?: return; for (a in aims.values) a.most = most // otherwise the eyes would part at the end of their way
    }

    /** What the file is made of, as text: pieces with their size, then shapes with how far they move something and in which pieces. */
    fun contents(picture: (ByteArray) -> String): String {
        fun cm(x: Float) = String.format(java.util.Locale.US, "%.1f", x * 100)
        val sizes = images.map(picture)
        val pieces = parts.mapIndexed { i, p ->
            fun wide(k: Int): String { var lo = Float.MAX_VALUE; var hi = -Float.MAX_VALUE; for (o in k until p.pos.size step 3) { lo = min(lo, p.pos[o]); hi = max(hi, p.pos[o]) }; return if (hi < lo) "0" else cm(hi - lo) }
            "${i + 1} ${p.name} [${p.material}], ${p.tri.size / 3} triangles, ${wide(0)} × ${wide(1)} × ${wide(2)} cm, ${morphs[i].size} shapes, " + (sizes.getOrNull(p.image)?.let { "picture ${p.image + 1}: $it" } ?: "no picture") + (sizes.getOrNull(p.normal)?.let { ", normal $it" } ?: "") + (sizes.getOrNull(p.glow)?.let { ", glow $it" } ?: "")
        }
        val far = java.util.TreeMap<String, Float>(); val where = HashMap<String, ArrayList<Int>>()
        morphs.forEachIndexed { i, m -> for ((name, s) in m) {
            var most = 0f; for (o in s.at.indices) most = max(most, sqrt(s.d[o * 3] * s.d[o * 3] + s.d[o * 3 + 1] * s.d[o * 3 + 1] + s.d[o * 3 + 2] * s.d[o * 3 + 2]))
            far[name] = max(far[name] ?: 0f, most); if (s.at.isNotEmpty()) where.getOrPut(name) { ArrayList() } += i + 1
        } }
        val (move, still) = far.entries.partition { it.key in where }
        return listOfNotNull("Pieces: ${parts.size}", *pieces.toTypedArray(), left.joinToString(", ").ifEmpty { null }?.let { "Not shown, no bones: $it" },
            "Shapes, cm (pieces): " + move.joinToString(", ") { "${it.key} ${cm(it.value)} (${where.getValue(it.key).joinToString("+")})" },
            "Eyes turn sideways: ${gaze()}", still.joinToString(", ") { it.key }.ifEmpty { null }?.let { "Shapes that move nothing: $it" }).joinToString("\n")
    }

    private fun pose() {
        for (i in order) {
            val n = nodes[i]
            var m = n.r?.let { M4.quat(it[0], it[1], it[2], it[3]) } ?: M4.id()
            if (n.bendX != 0f || n.bendZ != 0f) m = M4.mul(m, M4.mul(M4.rotX(n.bendX), M4.rotZ(n.bendZ)))
            n.s?.let { for (c in 0..2) for (w in 0..2) m[c * 4 + w] *= it[c] }
            M4.move(m, n.t[0], n.t[1], n.t[2])
            if (n.parent >= 0) M4.mul(nodes[n.parent].world, m, n.world) else m.copyInto(n.world)
        }
    }

    /** Ears and hair lag behind when the head turns. `head` is the head's matrix, `dt` seconds since the last picture. */
    fun bounce(head: FloatArray?, dt: Float) {
        if (head == null) { turned = false; return }
        val k = sqrt(head[0] * head[0] + head[1] * head[1] + head[2] * head[2])
        val r = FloatArray(16) { if (it % 4 < 3 && it < 12) head[it] / k else 0f }
        if (turned) {
            fun d(a: Int, b: Int): Float { var s = 0f; for (i in 0..2) s += turn[a * 4 + i] * r[b * 4 + i]; return s } // previous turned back, times now
            val wx = (d(2, 1) - d(1, 2)) / 2 / dt; val wy = (d(0, 2) - d(2, 0)) / 2 / dt; val wz = (d(1, 0) - d(0, 1)) / 2 / dt
            val tx = (wx * .09f).coerceIn(-.5f, .5f); val tz = ((wz + wy * .5f) * .09f).coerceIn(-.5f, .5f); val g = Settings["ears"] / 100; val h = dt / 4
            for (e in springs) {
                repeat(4) { e.vx += ((tx - e.x) * 130 - e.vx * 11) * h; e.x += e.vx * h; e.vz += ((tz - e.z) * 130 - e.vz * 11) * h; e.z += e.vz * h }
                e.node.bendX = e.x.coerceIn(-.6f, .6f) * g * e.k; e.node.bendZ = e.z.coerceIn(-.6f, .6f) * g * e.k
            }
        }
        r.copyInto(turn); turned = true
    }

    /** Applies the expressions and bones and leaves the result in each part's `out`. */
    fun move(v: Map<String, Float>) {
        pose()
        val bones = Array(joints.size) { j -> M4.mul(nodes[joints[j]].world, inverse.copyOfRange(j * 16, j * 16 + 16)) }
        val m = FloatArray(12)
        val wear = wear; val off = wear.off
        parts.forEachIndexed { pi, p ->
            if (p.name in off) return@forEachIndexed
            val q = p.moved; p.pos.copyInto(q)
            for ((name, s) in morphs[pi]) {
                val w = v[name] ?: wear.shapes[name] ?: continue; if (w < .002f) continue
                val aim = aims[name]; val share = s.share; if (aim != null && share != null) { aim.turn(w * Aim.FULL, p.pos, s.at, s.d, share, q); continue }
                val w1 = if (name.startsWith("eyeLook")) min(1f, w) else w
                for (i in s.at.indices) { val o = s.at[i] * 3; q[o] += s.d[i * 3] * w1; q[o + 1] += s.d[i * 3 + 1] * w1; q[o + 2] += s.d[i * 3 + 2] * w1 }
            }
            val l = p.line; val n = p.nor
            for (i in 0 until p.count) {
                m.fill(0f)
                for (k in 0..3) { val w = p.weight[i * 4 + k]; if (w == 0f) continue
                    val o = bones[p.joint[i * 4 + k]]
                    m[0] += o[0] * w; m[1] += o[1] * w; m[2] += o[2] * w; m[3] += o[4] * w; m[4] += o[5] * w; m[5] += o[6] * w; m[6] += o[8] * w; m[7] += o[9] * w; m[8] += o[10] * w; m[9] += o[12] * w; m[10] += o[13] * w; m[11] += o[14] * w }
                val x = q[i * 3]; val y = q[i * 3 + 1]; val z = q[i * 3 + 2]; val a = n[i * 3]; val b = n[i * 3 + 1]; val c = n[i * 3 + 2]; val o = i * 6
                l[o] = m[0] * x + m[3] * y + m[6] * z + m[9]; l[o + 1] = m[1] * x + m[4] * y + m[7] * z + m[10]; l[o + 2] = m[2] * x + m[5] * y + m[8] * z + m[11]
                l[o + 3] = m[0] * a + m[3] * b + m[6] * c; l[o + 4] = m[1] * a + m[4] * b + m[7] * c; l[o + 5] = m[2] * a + m[5] * b + m[8] * c
            }
            p.out.position(0); p.out.put(l); p.out.position(0)
        }
    }

    /** Puts the head over the face: tracker units are centimetres, the avatar's are metres. */
    fun place(head: FloatArray): FloatArray {
        val k = 95 * Settings["size"] / 100
        val fit = M4.scale(M4.mul(M4.rotY(PI.toFloat()), M4.rotX((Settings["tip"] * PI / 180).toFloat())), k)
        val e = M4.point(fit, eye[0], eye[1], eye[2])
        return M4.mul(head, M4.move(fit, -e[0], 2.6f + Settings["up"] - e[1], .5f + Settings["fwd"] - e[2]))
    }
}

/** Shapes the app moves by itself, in small letters: the 52 of face tracking, two moods, and speech. */
private val taken = ("browInnerUp cheekPuff jawForward jawLeft jawRight jawOpen mouthClose mouthFunnel mouthPucker mouthLeft mouthRight mouthRollLower mouthRollUpper mouthShrugLower mouthShrugUpper tongueOut angry sad aa oh ou e ee ih v_aa v_oh v_ou v_e v_ee v_ih".split(" ") +
    "browDown browOuterUp cheekSquint eyeBlink eyeLookDown eyeLookIn eyeLookOut eyeLookUp eyeSquint eyeWide mouthDimple mouthFrown mouthLowerDown mouthPress mouthSmile mouthStretch mouthUpperUp noseSneer".split(" ").flatMap { listOf(it + "Left", it + "Right") }).map { it.lowercase() }.toSet()
/** Words in the names of shapes that change how a head is built, without a final e or s. */
private val build = "ear cheek fluff fur lash eyelash hair man snout muzzl nos horn fang tooth teeth whisker beard chin jaw neck pupil iri constrict dilation hid siz length width".split(" ").toSet()

object Swing { fun of(x: Float, lo: Float, hi: Float) = ((x - (lo + hi) / 2) * .9f).coerceIn(-.03f, .03f) }

/** Every face found in a clip. Unlike live, it can look ahead: it steadies the head and bridges short moments without a face. */
class Track {
    private class Seen(val t: Long, val head: FloatArray, val raw: Map<String, Float>)
    class Pose(val head: FloatArray, val shapes: Map<String, Float>)
    private val seen = ArrayList<Seen>()
    private val lights = ArrayList<Pair<Long, Light>>()
    val size get() = seen.size
    /** The clip's sound, on the same clock. */
    @Volatile var voice: Voice? = null
    /** Where this clip's pictures start on the sound's clock. */
    @Volatile var voiceFrom = 0L
    /** Times are in microseconds and must rise. */
    fun add(t: Long, head: FloatArray?, raw: Map<String, Float>?, light: Light?) { if (head != null && raw != null) seen += Seen(t, head, raw); if (light != null) lights += t to light }
    fun raw(t: Long) = seen.minByOrNull { abs(it.t - t) }?.raw
    fun light(t: Long) = (lights.lastOrNull { it.first <= t } ?: lights.firstOrNull())?.second

    /** Lips open shortly before and shortly after: this closed mouth is an M, B or P. */
    private fun talk(i: Int): Float {
        fun wide(d: Int): Float { var j = i + d; var m = 0f; while (j in seen.indices && abs(seen[j].t - seen[i].t) < 350_000) { m = max(m, seen[j].raw["lipGap"] ?: 0f); j += d }; return (m / .03f).coerceAtMost(1f) }
        return min(wide(-1), wide(1))
    }
    /** How far this opening is from the middle of its neighbours. */
    private fun swing(i: Int): Float {
        val x = seen[i].raw["lipGap"] ?: return 0f; var lo = x; var hi = x
        for (d in intArrayOf(-1, 1)) { var j = i + d; while (j in seen.indices && abs(seen[j].t - seen[i].t) < 260_000) { val y = seen[j].raw["lipGap"] ?: x; lo = min(lo, y); hi = max(hi, y); j += d } }
        return Swing.of(x, lo, hi)
    }
    private fun form(i: Int) = Face.shape(seen[i].raw, talk(i), swing(i), voice?.at(seen[i].t + voiceFrom))
    /** For the preview pictures: talk, swing and sound of the nearest moment. */
    fun still(t: Long): Map<String, Float>? { val i = seen.indices.minByOrNull { abs(seen[it].t - t) } ?: return null; return form(i) }
    private fun steady(i: Int): Pose {
        val c = seen[i]; val a = seen.getOrNull(i - 1); val b = seen.getOrNull(i + 1); val v = form(i)
        if (a == null || b == null || c.t - a.t > 80_000 || b.t - c.t > 80_000) return Pose(c.head, v)
        val va = form(i - 1); val vb = form(i + 1)
        for ((k, x) in v.entries.toList()) if (!k.startsWith("eyeBlink")) {
            val c0 = if (k.startsWith("mouth") || k.startsWith("jaw")) .7f else .5f // blinks stay sharp, and speech nearly so
            v[k] = x * c0 + ((va[k] ?: 0f) + (vb[k] ?: 0f)) * (1 - c0) / 2
        }
        return Pose(tidy(FloatArray(16) { c.head[it] * .5f + a.head[it] * .25f + b.head[it] * .25f }), v)
    }
    /** True where the face is really gone, not just for a moment. */
    fun lost(t: Long): Boolean {
        val a = seen.lastOrNull { it.t <= t + 500 }; val b = seen.firstOrNull { it.t > t + 500 }
        if (a != null && t - a.t < 2_000) return false
        return if (a != null && b != null) b.t - a.t >= 1_000_000 else true
    }
    fun at(t: Long): Pose? {
        var lo = 0; var hi = seen.size
        while (lo < hi) { val m = (lo + hi) / 2; if (seen[m].t <= t + 500) lo = m + 1 else hi = m }
        val a = seen.getOrNull(lo - 1); val b = seen.getOrNull(lo)
        if (a != null && t - a.t < 2_000) return steady(lo - 1)
        if (a != null && b != null) {
            if (b.t - a.t < 1_000_000) {
                val f = (t - a.t).toFloat() / (b.t - a.t); val x = steady(lo - 1); val y = steady(lo)
                return Pose(tidy(FloatArray(16) { x.head[it] + (y.head[it] - x.head[it]) * f }), (x.shapes.keys + y.shapes.keys).associateWith { k -> (x.shapes[k] ?: 0f).let { s -> s + ((y.shapes[k] ?: 0f) - s) * f } })
            }
            return if (t - a.t < 300_000) steady(lo - 1) else if (b.t - t < 300_000) steady(lo) else null
        }
        return when { a != null && t - a.t < 500_000 -> steady(lo - 1); b != null && b.t - t < 500_000 -> steady(lo); else -> null }
    }
    /** Averaging bends the axes a little; this makes them square again. */
    private fun tidy(m: FloatArray): FloatArray {
        fun len(o: Int) = sqrt(m[o] * m[o] + m[o + 1] * m[o + 1] + m[o + 2] * m[o + 2])
        val k = (len(0) + len(4) + len(8)) / 3
        val l = len(0); for (i in 0..2) m[i] /= l
        val d = m[0] * m[4] + m[1] * m[5] + m[2] * m[6]; for (i in 0..2) m[4 + i] -= m[i] * d
        val n = len(4); for (i in 0..2) m[4 + i] /= n
        m[8] = m[1] * m[6] - m[2] * m[5]; m[9] = m[2] * m[4] - m[0] * m[6]; m[10] = m[0] * m[5] - m[1] * m[4]
        for (o in intArrayOf(0, 4, 8)) for (i in 0..2) m[o + i] *= k
        return m
    }
}

/** The tracker assumes a camera with this opening angle, so its matrix can be used as it is. */
const val FOV = 63.0

/** The part of the picture that the avatar's layer covers, in pixels counted from the bottom left. Drawing only there saves power and looks the same. */
class Box {
    var x = 0; private set
    var y = 0; private set
    var w = 0; private set
    var h = 0; private set
    private var roomy = 0
    fun whole(pw: Int, ph: Int) { x = 0; y = 0; w = pw; h = ph; roomy = 0 }

    /** Lays the box around these points; `m` brings them to the picture. Steps of 16 and 64 pixels keep the small copies of the layer, used for soft edges and shadow, just as they would be for the whole picture. */
    fun around(parts: List<Avatar.Part>, m: FloatArray, pw: Int, ph: Int) {
        var x0 = 1e9f; var x1 = -1e9f; var y0 = 1e9f; var y1 = -1e9f
        for (p in parts) { val l = p.line; var i = 0; while (i < l.size) {
            val a = l[i]; val b = l[i + 1]; val c = l[i + 2]; i += 6
            val d = m[3] * a + m[7] * b + m[11] * c + m[15]
            if (d < 1f) { whole(pw, ph); return } // so close that it reaches the camera
            val u = (m[0] * a + m[4] * b + m[8] * c + m[12]) / d; val v = (m[1] * a + m[5] * b + m[9] * c + m[13]) / d
            if (u < x0) x0 = u; if (u > x1) x1 = u; if (v < y0) y0 = v; if (v > y1) y1 = v
        } }
        fun from(v: Float, size: Int) = Math.floorDiv((((v * .5f + .5f) * size).coerceIn(0f, size.toFloat()) - EDGE).toInt(), 16) * 16
        fun long(start: Int, v: Float, size: Int) = (((((v * .5f + .5f) * size).coerceIn(0f, size.toFloat()) + EDGE).toInt() - start + 63) / 64 * 64).coerceAtLeast(64) // with nothing to draw it stays tiny
        val nx = from(x0, pw); val ny = from(y0, ph); val nw = long(nx, x1, pw); val nh = long(ny, y1, ph)
        // Growing happens at once, shrinking only after two seconds, because a new size costs a moment.
        roomy = if (nw < w - 64 || nh < h - 64) roomy + 1 else 0
        if (roomy > 60 || w == 0) { w = nw; h = nh; roomy = 0 } else { w = max(w, nw); h = max(h, nh) }
        x = nx; y = ny
        if (w.toLong() * h >= pw.toLong() * ph) whole(pw, ph)
    }
    /** The camera's view, narrowed to the box. */
    fun view(p: FloatArray, pw: Int, ph: Int) = p.copyOf().also { r ->
        for (c in 0..3) { r[c * 4] = p[c * 4] * pw / w + p[c * 4 + 3] * ((pw - 2f * x) / w - 1); r[c * 4 + 1] = p[c * 4 + 1] * ph / h + p[c * 4 + 3] * ((ph - 2f * y) / h - 1) }
    }
    private companion object { const val EDGE = 48 } // stays empty around the avatar, so nothing is cut off when it is blurred
}

object Shaders {
    const val HEAD_V = """#version 300 es
layout(location=0) in vec3 p; layout(location=1) in vec3 n; layout(location=2) in vec2 t;
uniform mat4 model, view; out vec3 vN, vP; out vec2 vT;
void main(){ vec4 q = model * vec4(p, 1.); vN = mat3(model) * n; vP = q.xyz; vT = t; gl_Position = view * q; }"""
    const val HEAD_F = """#version 300 es
precision highp float;
in vec3 vN, vP; in vec2 vT; out vec4 o;
uniform sampler2D map, mapNormal, mapGlow; uniform float uDetail; uniform vec3 uLit; // how strong the normal texture is, and the glow 
uniform vec4 base; uniform vec3 uTint, uSun; uniform float uHoles, uColour, uShade, uDynamic; uniform vec3 uShine[4], uGlow[3];
void main(){
  vec4 t = texture(map, vT); vec3 c = t.rgb * base.rgb, n = normalize(vN), lit = vec3(0.);
  if (!gl_FrontFacing) n = -n;
  if (uDetail > 0.) { // which way the texture lies on the surface is read from neighbouring pixels, because avatar files often do not tell
    vec3 a = dFdx(vP), b = dFdy(vP); vec2 s = dFdx(vT), r = dFdy(vT); float d = s.x * r.y - r.x * s.y;
    vec3 x = (a * r.y - b * s.y) * sign(d), y = (a * r.x - b * s.x) * sign(d); // to the right and up in the texture
    x -= n * dot(n, x); y -= n * dot(n, y); float lx = length(x), ly = length(y);
    if (lx > 0. && ly > 0.) { vec2 m = texture(mapNormal, vT).rg * 2. - 1.; float z = sqrt(max(0., 1. - dot(m, m))); m *= uDetail; n = normalize(x / lx * m.x + y / ly * m.y + n * max(z, .05)); }
  }
  if (uLit.r + uLit.g + uLit.b > 0.) lit = texture(mapGlow, vT).rgb * uLit;
  if (t.a < uHoles) discard; // around lashes, for example
  if (uDynamic > 0.) { // the light read from the real face, and a faint edge in the colour of what is behind
    c *= mix(1., mix(.42, 1.06, smoothstep(.12, .88, dot(n, uSun) * .5 + .5)), uShade * (1. - uDynamic)); // the weaker it is, the more of the plain shading stays
    c = mix(vec3(dot(c, vec3(.3, .59, .11))), c, uColour) * uTint;
    vec3 e = max(uShine[0] + uShine[1] * n.x + uShine[2] * n.y + uShine[3] * n.z, uShine[0] * .12);
    c = clamp(c * mix(vec3(1.), pow(max(e, vec3(0.)), vec3(1. / 2.2)), uDynamic), 0., 1.);
    vec3 g = clamp(uGlow[0] + uGlow[1] * n.x + uGlow[2] * n.y, 0., 1.);
    c = 1. - (1. - c) * (1. - g * g * pow(1. - clamp(n.z, 0., 1.), 2.5) * .55 * uDynamic);
  } else {
    c *= mix(1., mix(.42, 1.06, smoothstep(.12, .88, dot(n, uSun) * .5 + .5)), uShade);
    c = mix(vec3(dot(c, vec3(.3, .59, .11))), c, uColour) * uTint;
  }
  o = vec4(clamp(c + lit, 0., 1.), 1.); // what glows stays bright in a dark room
}"""
    const val MIX_V = """#version 300 es
out vec2 u; uniform float mirror;
void main(){ vec2 q = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2)); u = vec2(mix(q.x, 1. - q.x, mirror), q.y); gl_Position = vec4(q * 2. - 1., 0., 1.); }"""
    /** `turnX` and `turnY` turn an upright place into one on the camera's own, sideways picture. */
    const val MIX_F = """#version 300 es
precision highp float;
in vec2 u; out vec4 o;
uniform sampler2D film, layer; uniform vec3 turnX, turnY; uniform vec2 px, mid; uniform float soft, shadow, head, hide;
uniform vec4 box; // from a place in the picture to one in the avatar's layer
uniform vec4 grade; // contrast, saturation, then how much red and blue the white balance gives
vec4 avatar(vec2 p, float lod) { return textureLod(layer, p * box.xy + box.zw, lod); }
void main(){
  vec3 at = vec3(u.x, 1. - u.y, 1.); vec2 f = vec2(dot(turnX, at), dot(turnY, at));
  vec3 v;
  if (hide > .5) { // no face to cover: blur everything so strongly that nobody can be recognised
    vec2 big = vec2(textureSize(film, 0)); float lod = log2(max(big.x, big.y) / 16.); vec2 s = exp2(lod) / big; v = vec3(0.);
    for (int i = 0; i < 16; i++) v += textureLod(film, f + s * (vec2(i & 3, i >> 2) - 1.5) * .7, lod).rgb;
    v /= 16.;
  } else v = texture(film, f).rgb;
  vec4 a = avatar(u, 0.);
  float near = avatar(u, 3.).a;
  if (soft > 0. && near > .001 && near < .999) {
    vec2 s = px * soft; a *= 4.;
    a += (avatar(u + vec2(s.x, 0.), 0.) + avatar(u - vec2(s.x, 0.), 0.) + avatar(u + vec2(0., s.y), 0.) + avatar(u - vec2(0., s.y), 0.)) * 2.;
    a += avatar(u + s, 0.) + avatar(u - s, 0.) + avatar(u + vec2(s.x, -s.y), 0.) + avatar(u + vec2(-s.x, s.y), 0.);
    a /= 16.;
  }
  if (shadow > 0. && a.a < .999) {
    vec2 q = (u - mid) / px / max(head, 1.);
    float m = smoothstep(.12, .3, -q.y) * (1. - smoothstep(.22, .42, abs(q.x)));
    if (m > .001 && q.y > -1.) {
      float d = 0.; vec2 r = px * head * .07;
      for (int i = 0; i < 12; i++) { float t = float(i) * .5236; d += avatar(u + vec2(0., px.y * head * .10) + vec2(cos(t), sin(t)) * r * ((i & 1) == 0 ? 1. : .5), 4.).a; }
      v *= 1. - shadow * m * smoothstep(0., 1., d / 12.);
    }
  }
  vec3 c = v * (1. - a.a) + a.rgb, grey = vec3(.3, .59, .11), white = vec3(grade.z, 1., grade.w);
  c *= white / dot(white, grey);
  c = (mix(vec3(dot(c, grey)), c, grade.y) - .5) * grade.x + .5;
  o = vec4(clamp(c, 0., 1.), 1.);
}"""
    const val COPY_V = """#version 300 es
out vec2 q;
void main(){ q = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2)); gl_Position = vec4(q * 2. - 1., 0., 1.); }"""
    /** From the video decoder to an ordinary picture whose first row is the top, turned if wanted. */
    const val COPY_F = """#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision highp float;
in vec2 q; out vec4 o; uniform samplerExternalOES clip; uniform mat4 fit; uniform vec3 turnX, turnY;
void main(){ vec3 at = vec3(q, 1.); vec2 r = vec2(dot(turnX, at), dot(turnY, at)); o = vec4(texture(clip, (fit * vec4(r.x, 1. - r.y, 0., 1.)).xy).rgb, 1.); }"""
    /** For a picture that must be turned clockwise by this many degrees to stand upright. */
    fun turn(degrees: Int): Pair<FloatArray, FloatArray> = when ((degrees % 360 + 360) % 360) {
        90 -> floatArrayOf(0f, 1f, 0f) to floatArrayOf(-1f, 0f, 1f)
        180 -> floatArrayOf(-1f, 0f, 1f) to floatArrayOf(0f, -1f, 1f)
        270 -> floatArrayOf(0f, -1f, 1f) to floatArrayOf(1f, 0f, 0f)
        else -> floatArrayOf(1f, 0f, 0f) to floatArrayOf(0f, 1f, 0f)
    }
}
