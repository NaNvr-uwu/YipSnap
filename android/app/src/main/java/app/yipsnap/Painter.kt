package app.yipsnap

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.opengl.GLES30 as G
import android.opengl.GLUtils
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.tan

/** All drawing of picture plus avatar. Used for the live view, for recording and for finished clips. */
class Painter {
    val look = Look()
    /** The contrast, colours and white balance from the camera panel. Only for pictures from the camera, not for files. */
    var graded = false
    var w = 0; private set
    var h = 0; private set
    private var headP = 0; private var mixP = 0; private var film = 0; private var layer = 0
    private var filmW = 0; private var filmH = 0
    /** Draws the avatar on a layer just around it instead of one as large as the picture. */
    var tight = false
    private val box = Box(); private var layerW = 0; private var layerH = 0
    private val fbo = IntArray(2); private val rbo = IntArray(2); private val into = IntArray(1)
    private class Mesh(val vao: Int, val points: Int, val count: Int, val part: Avatar.Part) { /** Colour, normal and glow; 0 for none. */ val textures = IntArray(3); var base = part.colour; var lit = part.glowColour }
    private var meshes = emptyList<Mesh>()
    private var avatar: Avatar? = null
    private var worn: Wear? = null // what the pictures below belong to
    private val pictures = HashMap<String, Int>() // each picture is loaded once, however many pieces use it
    private var fresh = true
    private var bare = false // the layer is empty and stays so

    /** Call once whenever the drawing context is new. */
    fun start() {
        headP = program(Shaders.HEAD_V, Shaders.HEAD_F); mixP = program(Shaders.MIX_V, Shaders.MIX_F)
        film = 0; layer = 0; filmW = 0; filmH = 0; w = 0; h = 0; layerW = 0; layerH = 0; into[0] = 0; meshes = emptyList(); pictures.clear(); worn = null; fresh = true
        G.glDisable(G.GL_DITHER)
    }
    fun setAvatar(a: Avatar?) { avatar = a; fresh = true }

    fun picture(b: Bitmap) {
        if (film == 0) film = texture(false)
        G.glBindTexture(G.GL_TEXTURE_2D, film)
        if (filmW != b.width || filmH != b.height) { GLUtils.texImage2D(G.GL_TEXTURE_2D, 0, b, 0); filmW = b.width; filmH = b.height } else GLUtils.texSubImage2D(G.GL_TEXTURE_2D, 0, 0, 0, b)
    }
    /** Makes the picture a drawing target, for clips that are decoded straight to the graphics chip. */
    fun pictureTarget(pw: Int, ph: Int) {
        if (film == 0) {
            film = texture(false); G.glTexImage2D(G.GL_TEXTURE_2D, 0, G.GL_RGBA, pw, ph, 0, G.GL_RGBA, G.GL_UNSIGNED_BYTE, null); filmW = pw; filmH = ph
            G.glGenFramebuffers(1, into, 0); G.glBindFramebuffer(G.GL_FRAMEBUFFER, into[0]); G.glFramebufferTexture2D(G.GL_FRAMEBUFFER, G.GL_COLOR_ATTACHMENT0, G.GL_TEXTURE_2D, film, 0)
        }
        G.glBindFramebuffer(G.GL_FRAMEBUFFER, into[0]); G.glViewport(0, 0, pw, ph)
    }

    fun size(nw: Int, nh: Int) {
        if (w == nw && h == nh) return
        w = nw; h = nh; box.whole(w, h); layer(w, h)
    }
    private fun layer(nw: Int, nh: Int) {
        if (layerW == nw && layerH == nh) return
        if (layer != 0) { G.glDeleteTextures(1, intArrayOf(layer), 0); G.glDeleteFramebuffers(2, fbo, 0); G.glDeleteRenderbuffers(2, rbo, 0) }
        layerW = nw; layerH = nh; bare = false
        layer = texture(true); G.glTexStorage2D(G.GL_TEXTURE_2D, 32 - Integer.numberOfLeadingZeros(max(nw, nh)), G.GL_RGBA8, nw, nh)
        G.glGenFramebuffers(2, fbo, 0); G.glGenRenderbuffers(2, rbo, 0)
        G.glBindFramebuffer(G.GL_FRAMEBUFFER, fbo[0])
        G.glBindRenderbuffer(G.GL_RENDERBUFFER, rbo[0]); G.glRenderbufferStorageMultisample(G.GL_RENDERBUFFER, 4, G.GL_RGBA8, nw, nh); G.glFramebufferRenderbuffer(G.GL_FRAMEBUFFER, G.GL_COLOR_ATTACHMENT0, G.GL_RENDERBUFFER, rbo[0])
        G.glBindRenderbuffer(G.GL_RENDERBUFFER, rbo[1]); G.glRenderbufferStorageMultisample(G.GL_RENDERBUFFER, 4, G.GL_DEPTH_COMPONENT24, nw, nh); G.glFramebufferRenderbuffer(G.GL_FRAMEBUFFER, G.GL_DEPTH_ATTACHMENT, G.GL_RENDERBUFFER, rbo[1])
        G.glBindFramebuffer(G.GL_FRAMEBUFFER, fbo[1]); G.glFramebufferTexture2D(G.GL_FRAMEBUFFER, G.GL_COLOR_ATTACHMENT0, G.GL_TEXTURE_2D, layer, 0)
    }

    /** Draws the avatar alone into its layer. */
    fun head(head: FloatArray?, shapes: Map<String, Float>, dt: Float, on: Boolean) {
        val a = avatar
        if (fresh) { meshes.forEach { G.glDeleteVertexArrays(1, intArrayOf(it.vao), 0); G.glDeleteBuffers(1, intArrayOf(it.points), 0) }; pictures.values.forEach { G.glDeleteTextures(1, intArrayOf(it), 0) }; pictures.clear(); worn = null; meshes = a?.let(::build) ?: emptyList(); fresh = false }
        val wear = a?.wear; if (a != null && wear != null && wear !== worn) { dress(a, wear); worn = wear }
        if (!Trial.avatar) { // the heat test leaves the avatar out: empty the layer once, then do nothing
            if (!bare) { G.glBindFramebuffer(G.GL_FRAMEBUFFER, fbo[1]); G.glClearColor(0f, 0f, 0f, 0f); G.glClear(G.GL_COLOR_BUFFER_BIT); G.glBindTexture(G.GL_TEXTURE_2D, layer); G.glGenerateMipmap(G.GL_TEXTURE_2D); bare = true }
            return
        }
        look.update(max(w, h))
        a?.bounce(head, dt)
        val shows = a != null && head != null && on
        if (!shows && bare) return // still empty from last time
        val model = if (shows) { a!!.move(shapes); a.place(head!!) } else null
        val view = M4.perspective(FOV, w / h.toFloat(), 1f, 1000f)
        if (model != null) { if (tight) box.around(a!!.parts.filter { it.name !in wear!!.off }, M4.mul(view, model), w, h) else box.whole(w, h); layer(box.w, box.h) }
        bare = !shows
        G.glBindFramebuffer(G.GL_FRAMEBUFFER, fbo[0]); G.glViewport(0, 0, layerW, layerH)
        G.glEnable(G.GL_DEPTH_TEST); G.glDisable(G.GL_BLEND)
        G.glClearColor(0f, 0f, 0f, 0f); G.glClear(G.GL_COLOR_BUFFER_BIT or G.GL_DEPTH_BUFFER_BIT)
        if (model != null) {
            G.glUseProgram(headP)
            G.glUniformMatrix4fv(G.glGetUniformLocation(headP, "model"), 1, false, model, 0)
            G.glUniformMatrix4fv(G.glGetUniformLocation(headP, "view"), 1, false, box.view(view, w, h), 0)
            G.glUniform3fv(G.glGetUniformLocation(headP, "uTint"), 1, look.tint, 0); G.glUniform3fv(G.glGetUniformLocation(headP, "uSun"), 1, look.sun, 0)
            G.glUniform1f(G.glGetUniformLocation(headP, "uColour"), look.colour); G.glUniform1f(G.glGetUniformLocation(headP, "uShade"), look.shade)
            G.glUniform1f(G.glGetUniformLocation(headP, "uDynamic"), look.dynamic); G.glUniform3fv(G.glGetUniformLocation(headP, "uShine"), 4, look.shine, 0); G.glUniform3fv(G.glGetUniformLocation(headP, "uGlow"), 3, look.glow, 0)
            for ((i, n) in listOf("map", "mapNormal", "mapGlow").withIndex()) G.glUniform1i(G.glGetUniformLocation(headP, n), i)
            for (m in meshes) {
                if (wear != null && m.part.name in wear.off) continue
                // Surfaces made to be seen from one side only have hidden insides that would show through, such as behind the eyelids.
                if (m.part.both) G.glDisable(G.GL_CULL_FACE) else G.glEnable(G.GL_CULL_FACE)
                G.glBindVertexArray(m.vao); G.glBindBuffer(G.GL_ARRAY_BUFFER, m.points)
                G.glBufferData(G.GL_ARRAY_BUFFER, m.part.count * 24, m.part.out, G.GL_STREAM_DRAW)
                for (i in 0..2) { G.glActiveTexture(G.GL_TEXTURE0 + i); G.glBindTexture(G.GL_TEXTURE_2D, m.textures[i]) }
                G.glUniform1f(G.glGetUniformLocation(headP, "uDetail"), if (m.textures[1] != 0) look.detail else 0f); val l = if (m.textures[2] != 0) look.lit else 0f; G.glUniform3f(G.glGetUniformLocation(headP, "uLit"), m.lit[0] * l, m.lit[1] * l, m.lit[2] * l)
                G.glUniform4fv(G.glGetUniformLocation(headP, "base"), 1, m.base, 0); G.glUniform1f(G.glGetUniformLocation(headP, "uHoles"), if (m.part.holes) .4f else 0f)
                G.glDrawElements(G.GL_TRIANGLES, m.count, G.GL_UNSIGNED_INT, 0)
            }
            G.glBindVertexArray(0); for (i in 2 downTo 0) { G.glActiveTexture(G.GL_TEXTURE0 + i); G.glBindTexture(G.GL_TEXTURE_2D, 0) }
        }
        G.glDisable(G.GL_DEPTH_TEST); G.glDisable(G.GL_CULL_FACE)
        G.glBindFramebuffer(G.GL_READ_FRAMEBUFFER, fbo[0]); G.glBindFramebuffer(G.GL_DRAW_FRAMEBUFFER, fbo[1])
        G.glBlitFramebuffer(0, 0, layerW, layerH, 0, 0, layerW, layerH, G.GL_COLOR_BUFFER_BIT, G.GL_NEAREST)
        G.glInvalidateFramebuffer(G.GL_READ_FRAMEBUFFER, 2, intArrayOf(G.GL_COLOR_ATTACHMENT0, G.GL_DEPTH_ATTACHMENT), 0)
        G.glBindTexture(G.GL_TEXTURE_2D, layer); G.glGenerateMipmap(G.GL_TEXTURE_2D)
    }

    /** The avatar's own layer as RGBA, bottom row first. Not with `tight`. */
    fun readHead(b: java.nio.ByteBuffer) { G.glBindFramebuffer(G.GL_FRAMEBUFFER, fbo[1]); G.glReadPixels(0, 0, w, h, G.GL_RGBA, G.GL_UNSIGNED_BYTE, b); b.position(0) }

    /** Puts picture and avatar together on the current surface, which is the screen or a video. */
    fun blend(head: FloatArray?, turn: Int, mirror: Boolean, x: Int, y: Int, tw: Int, th: Int, plain: Boolean = false, hide: Boolean = false) {
        G.glBindFramebuffer(G.GL_FRAMEBUFFER, 0)
        G.glViewport(x, y, tw, th); G.glUseProgram(mixP)
        fun u(n: String) = G.glGetUniformLocation(mixP, n)
        G.glActiveTexture(G.GL_TEXTURE0); G.glBindTexture(G.GL_TEXTURE_2D, film); G.glUniform1i(u("film"), 0)
        if (hide) G.glGenerateMipmap(G.GL_TEXTURE_2D)
        G.glTexParameteri(G.GL_TEXTURE_2D, G.GL_TEXTURE_MIN_FILTER, if (hide) G.GL_LINEAR_MIPMAP_LINEAR else G.GL_LINEAR); G.glUniform1f(u("hide"), if (hide) 1f else 0f)
        G.glActiveTexture(G.GL_TEXTURE1); G.glBindTexture(G.GL_TEXTURE_2D, layer); G.glUniform1i(u("layer"), 1); G.glActiveTexture(G.GL_TEXTURE0)
        val (tx, ty) = Shaders.turn(turn); G.glUniform3fv(u("turnX"), 1, tx, 0); G.glUniform3fv(u("turnY"), 1, ty, 0)
        G.glUniform1f(u("mirror"), if (mirror) 1f else 0f); G.glUniform2f(u("px"), 1f / w, 1f / h); G.glUniform4f(u("box"), w / layerW.toFloat(), h / layerH.toFloat(), -box.x / layerW.toFloat(), -box.y / layerH.toFloat())
        G.glUniform1f(u("soft"), if (plain) 0f else look.soft); G.glUniform1f(u("shadow"), if (plain) 0f else look.shadow)
        val warm = if (graded) Settings["white"] / 100 else 0f
        G.glUniform4f(u("grade"), if (graded) Settings["contrast"] / 100 else 1f, if (graded) Settings["saturation"] / 100 else 1f, 1 + warm * .25f, 1 - warm * .25f)
        if (head != null) {
            val p = M4.point(M4.perspective(FOV, w / h.toFloat(), 1f, 1000f), head[12], head[13], head[14])
            G.glUniform2f(u("mid"), p[0] / p[3] * .5f + .5f, p[1] / p[3] * .5f + .5f)
            G.glUniform1f(u("head"), (28 * Settings["size"] / 100 / max(10f, -head[14]) / (2 * tan(FOV * PI / 360)) * h).toFloat())
        } else { G.glUniform2f(u("mid"), .5f, .5f); G.glUniform1f(u("head"), 1f) }
        G.glDrawArrays(G.GL_TRIANGLES, 0, 3)
    }

    private fun build(a: Avatar): List<Mesh> = a.parts.map { p ->
        val ids = IntArray(4); G.glGenVertexArrays(1, ids, 0); G.glGenBuffers(3, ids, 1)
        G.glBindVertexArray(ids[0])
        G.glBindBuffer(G.GL_ARRAY_BUFFER, ids[1]); G.glEnableVertexAttribArray(0); G.glVertexAttribPointer(0, 3, G.GL_FLOAT, false, 24, 0); G.glEnableVertexAttribArray(1); G.glVertexAttribPointer(1, 3, G.GL_FLOAT, false, 24, 12)
        val uv = ByteBuffer.allocateDirect(p.uv.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().put(p.uv).apply { position(0) }
        G.glBindBuffer(G.GL_ARRAY_BUFFER, ids[2]); G.glBufferData(G.GL_ARRAY_BUFFER, p.uv.size * 4, uv, G.GL_STATIC_DRAW); G.glEnableVertexAttribArray(2); G.glVertexAttribPointer(2, 2, G.GL_FLOAT, false, 0, 0)
        val tri = ByteBuffer.allocateDirect(p.tri.size * 4).order(ByteOrder.nativeOrder()).asIntBuffer().put(p.tri).apply { position(0) }
        G.glBindBuffer(G.GL_ELEMENT_ARRAY_BUFFER, ids[3]); G.glBufferData(G.GL_ELEMENT_ARRAY_BUFFER, p.tri.size * 4, tri, G.GL_STATIC_DRAW)
        G.glBindVertexArray(0)
        Mesh(ids[0], ids[1], p.tri.size, p)
    }

    /** Loads the pictures of the pieces that are on, and lets go of those no longer needed first, because a large one takes 85 MB. */
    private fun dress(a: Avatar, wear: Wear) {
        val need = meshes.filter { it.part.name !in wear.off }.associateWith { m -> Slots.all.map { k ->
            val chosen = wear.pictures[Slots.of(m.part.material, k)]; val own = m.part.image(k)
            if (k == Slots.COLOUR) m.base = if (chosen == null && !wear.bare || !chosen.isNullOrEmpty() && own >= 0) m.part.colour else if (chosen.isNullOrEmpty()) GREY else WHITE
            if (k == Slots.GLOW) m.lit = if (chosen == null) m.part.glowColour else WHITE
            when { !chosen.isNullOrEmpty() -> "$k $chosen"; chosen == null && !wear.bare && own >= 0 -> "$k #$own"; k == Slots.COLOUR -> "$k #-1"; else -> "" } } }
        for (k in pictures.keys - need.values.flatten().toSet()) G.glDeleteTextures(1, intArrayOf(pictures.remove(k)!!), 0)
        for ((m, keys) in need) keys.forEachIndexed { i, k -> m.textures[i] = if (k.isEmpty()) 0 else pictures.getOrPut(k) { val kind = Slots.all[i]; val from = k.substring(kind.length + 1); load(kind, if (from == "#-1") null else a.images.getOrNull(m.part.image(kind)), if (from.startsWith("#")) null else from) } }
    }
    private fun load(kind: String, image: ByteArray?, file: String?): Int {
        val most = Slots.most(kind)
        val b = file?.let { f -> small(most) { BitmapFactory.decodeFile(f, it) } } ?: image?.let { i -> small(most) { BitmapFactory.decodeByteArray(i, 0, i.size, it) } }
            ?: if (kind == Slots.COLOUR) Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).apply { eraseColor(-1) } else return 0
        val t = texture(true); G.glTexParameteri(G.GL_TEXTURE_2D, G.GL_TEXTURE_WRAP_S, G.GL_REPEAT); G.glTexParameteri(G.GL_TEXTURE_2D, G.GL_TEXTURE_WRAP_T, G.GL_REPEAT)
        if (kind == Slots.NORMAL) { // only two of its three numbers are needed, which halves the memory
            val px = ByteBuffer.allocateDirect(b.width * b.height * 2); val row = IntArray(b.width); val out = ByteArray(b.width * 2)
            for (y in 0 until b.height) { b.getPixels(row, 0, b.width, 0, y, b.width, 1); for (x in row.indices) { out[x * 2] = (row[x] shr 16).toByte(); out[x * 2 + 1] = (row[x] shr 8).toByte() }; px.put(out) }
            px.position(0); G.glPixelStorei(G.GL_UNPACK_ALIGNMENT, 1); G.glTexImage2D(G.GL_TEXTURE_2D, 0, G.GL_RG8, b.width, b.height, 0, G.GL_RG, G.GL_UNSIGNED_BYTE, px); G.glPixelStorei(G.GL_UNPACK_ALIGNMENT, 4)
            G.glGenerateMipmap(G.GL_TEXTURE_2D); b.recycle(); return t
        }
        // Uploaded by hand because Android refuses pictures whose colours are not premultiplied.
        val px = ByteBuffer.allocateDirect(b.width * b.height * 4).order(ByteOrder.nativeOrder()); val argb = if (b.config == Bitmap.Config.ARGB_8888) b else b.copy(Bitmap.Config.ARGB_8888, false)
        argb.copyPixelsToBuffer(px); px.position(0)
        G.glTexImage2D(G.GL_TEXTURE_2D, 0, G.GL_RGBA, b.width, b.height, 0, G.GL_RGBA, G.GL_UNSIGNED_BYTE, px); G.glGenerateMipmap(G.GL_TEXTURE_2D)
        if (argb !== b) argb.recycle(); b.recycle(); return t
    }

    fun texture(mip: Boolean): Int {
        val t = IntArray(1); G.glGenTextures(1, t, 0); G.glBindTexture(G.GL_TEXTURE_2D, t[0])
        G.glTexParameteri(G.GL_TEXTURE_2D, G.GL_TEXTURE_MIN_FILTER, if (mip) G.GL_LINEAR_MIPMAP_LINEAR else G.GL_LINEAR); G.glTexParameteri(G.GL_TEXTURE_2D, G.GL_TEXTURE_MAG_FILTER, G.GL_LINEAR)
        G.glTexParameteri(G.GL_TEXTURE_2D, G.GL_TEXTURE_WRAP_S, G.GL_CLAMP_TO_EDGE); G.glTexParameteri(G.GL_TEXTURE_2D, G.GL_TEXTURE_WRAP_T, G.GL_CLAMP_TO_EDGE)
        return t[0]
    }
    fun program(v: String, f: String): Int {
        val p = G.glCreateProgram()
        for ((type, src) in listOf(G.GL_VERTEX_SHADER to v, G.GL_FRAGMENT_SHADER to f)) {
            val s = G.glCreateShader(type); G.glShaderSource(s, src); G.glCompileShader(s); val ok = IntArray(1); G.glGetShaderiv(s, G.GL_COMPILE_STATUS, ok, 0)
            check(ok[0] != 0) { "shader: " + G.glGetShaderInfoLog(s) }; G.glAttachShader(p, s)
        }
        G.glLinkProgram(p); val ok = IntArray(1); G.glGetProgramiv(p, G.GL_LINK_STATUS, ok, 0); check(ok[0] != 0) { "shader: " + G.glGetProgramInfoLog(p) }
        return p
    }
    companion object {
        private val WHITE = floatArrayOf(1f, 1f, 1f, 1f); private val GREY = floatArrayOf(.72f, .72f, .72f, 1f)
        /** Opens a picture with at most this many pixels on its longest side. Its colours stay as they are in the file, also where it is transparent. */
        fun small(most: Int, how: (BitmapFactory.Options) -> Bitmap?): Bitmap? {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; how(o)
            return how(BitmapFactory.Options().apply { inScaled = false; inPremultiplied = false; inSampleSize = 1; while (max(o.outWidth, o.outHeight) / inSampleSize > most) inSampleSize *= 2 })
        }
        /** Writes a smaller copy of a texture file that has more detail than the app uses for this slot, so that it takes less room and opens faster. Returns the file itself if it is small enough. */
        fun slim(f: java.io.File, kind: String): java.io.File {
            val most = Slots.most(kind); if (kind == Slots.COLOUR) return f
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(f.path, o); if (max(o.outWidth, o.outHeight) <= most) return f
            val b = small(most * 2) { BitmapFactory.decodeFile(f.path, it) } ?: return f; b.setHasAlpha(false) // otherwise Android would not scale it
            val k = most / max(b.width, b.height).toFloat(); val s = if (k < 1) Bitmap.createScaledBitmap(b, max(1, (b.width * k).toInt()), max(1, (b.height * k).toInt()), true) else b
            val to = java.io.File(f.path + ".small"); to.outputStream().use { s.compress(Bitmap.CompressFormat.PNG, 100, it) }; if (s !== b) s.recycle(); b.recycle(); f.delete(); return to
        }
    }
}
