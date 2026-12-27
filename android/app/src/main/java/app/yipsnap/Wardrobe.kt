package app.yipsnap

import org.json.JSONArray
import org.json.JSONObject

/** What an avatar has on: a skin by its id, empty for the original, the pieces that are switched off, and its own shapes in percent, without those at 0. */
data class Worn(val skin: String = "", val off: Set<String> = emptySet(), val shapes: Map<String, Int> = emptyMap()) {
    fun shaped(name: String, percent: Int) = copy(shapes = if (percent > 0) shapes + (name to percent) else shapes - name)
    fun json(): JSONObject = JSONObject().put("skin", skin).put("off", JSONArray(off.sorted())).also { if (shapes.isNotEmpty()) it.put("shapes", JSONObject(shapes)) }
    companion object {
        fun of(o: JSONObject?) = if (o == null) Worn() else Worn(o.optString("skin"), o.optJSONArray("off").strings().toSet(), o.optJSONObject("shapes")?.let { s -> s.keys().asSequence().associateWith { s.getInt(it) } } ?: emptyMap())
        fun of(text: String?) = try { of(text?.let(::JSONObject)) } catch (_: org.json.JSONException) { Worn() }
    }
}
/** A set of textures for an avatar: for each slot (see Slots) that was changed, the name of the texture file, or nothing if the slot was emptied.
 *  The other slots have what the avatar's own file brings, or nothing if the skin is `bare`. Skins may use the same file, but never each other's slots. */
class Skin(val id: String, var name: String, var pictures: Map<String, String>, val bare: Boolean = false) {
    /** Up to 0.35 a skin was only "pictures": the colour for each material. Those are still written that way, so that such a version can read them. */
    fun json(): JSONObject { val (plain, rest) = pictures.entries.partition { it.key.endsWith("\t" + Slots.COLOUR) && it.value.isNotEmpty() }
        return JSONObject().put("id", id).put("name", name).put("pictures", JSONObject(plain.associate { it.key.substringBefore("\t") to it.value })).put("slots", JSONObject(rest.associate { it.key to it.value })).put("bare", bare) }
    companion object {
        fun of(o: JSONObject): Skin { val p = o.optJSONObject("pictures").texts(); return Skin(o.getString("id"), o.getString("name"), o.optJSONObject("slots").texts() + p.mapKeys { Slots.of(it.key, Slots.COLOUR) }, o.optBoolean("bare")) }
    }
}
/** A saved combination of a skin, accessories and shapes. */
class SavedLook(var name: String, val worn: Worn)

/** The skins and looks of one avatar, which of its pieces are offered as accessories, and which of its shapes get a slider; both null until the user chooses. */
class Wardrobe(text: String?) {
    val skins = ArrayList<Skin>()
    /** The avatar as its file made it, with the slots that were changed since. */
    val original: Skin
    /** What the texture files were called when the user chose them. */
    val names = HashMap<String, String>()
    val looks = ArrayList<SavedLook>()
    var chosen: Set<String>? = null
    var sliders: Set<String>? = null
    init {
        val o = try { JSONObject(text ?: "{}") } catch (_: org.json.JSONException) { JSONObject() }
        o.optJSONArray("skins").objects().forEach { skins += Skin.of(it) }
        original = o.optJSONObject("original")?.let(Skin::of) ?: Skin("", "Original", emptyMap()); names += o.optJSONObject("names").texts()
        o.optJSONArray("looks").objects().forEach { looks += SavedLook(it.getString("name"), Worn.of(it)) }
        chosen = o.optJSONArray("chosen")?.strings()?.toSet(); sliders = o.optJSONArray("sliders")?.strings()?.toSet()
    }
    fun text(): String = JSONObject().put("skins", JSONArray(skins.map { it.json() })).put("original", original.json()).put("names", JSONObject(names.filterKeys { it in files() }))
        .put("looks", JSONArray(looks.map { it.worn.json().put("name", it.name) })).also { o -> chosen?.let { o.put("chosen", JSONArray(it.sorted())) }; sliders?.let { o.put("sliders", JSONArray(it.sorted())) } }.toString()
    fun skin(id: String) = skins.find { it.id == id } ?: original
    fun skinName(id: String) = skin(id).name
    /** All texture files that are still used. */
    fun files() = (skins + original).flatMap { it.pictures.values }.toSet()
    fun freeSkinName(name: String): String { var n = name; var i = 2; while (skins.any { it.name == n }) n = "$name ${i++}"; return n }
    /** A name that no look has yet: Sky, Sky 2, Sky 3. */
    fun freeName(name: String): String { var n = name; var i = 2; while (looks.any { it.name == n }) n = "$name ${i++}"; return n }
}
private fun JSONObject?.texts() = this?.let { o -> o.keys().asSequence().associateWith { o.getString(it) } } ?: emptyMap()
private fun JSONArray?.strings() = if (this == null) emptyList() else (0 until length()).map { getString(it) }
private fun JSONArray?.objects() = if (this == null) emptyList() else (0 until length()).map { getJSONObject(it) }
