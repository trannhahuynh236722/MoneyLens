package com.moneylens.app.buddy

import android.content.res.AssetManager
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.InputStreamReader

enum class BuddyClipMode {
    LOOP,
    ONE_SHOT;

    companion object {
        fun fromManifest(raw: String?): BuddyClipMode =
            if (raw.equals("one_shot", ignoreCase = true)) ONE_SHOT else LOOP
    }
}

enum class BuddyFxLayer {
    BACK,
    FRONT;

    companion object {
        fun fromManifest(raw: String?): BuddyFxLayer =
            if (raw.equals("back", ignoreCase = true)) BACK else FRONT
    }
}

data class BuddyFrameSpec(
    val id: String,
    val path: String,
    val pixelSha256: String,
    val bbox: List<Int>,
    val bytes: Long
)

data class BuddyClipSpec(
    val id: String,
    val fps: Int,
    val mode: BuddyClipMode,
    val frames: List<String>,
    val sourcePack: Int,
    val sourceNote: String
)

data class BuddyFxSpec(
    val id: String,
    val fps: Int,
    val sizeWidth: Int,
    val sizeHeight: Int,
    val renderWidth: Int,
    val renderHeight: Int,
    val topLeftX: Int,
    val topLeftY: Int,
    val layer: BuddyFxLayer,
    val mode: BuddyClipMode,
    val frames: List<String>
)

data class BuddyRouteJoin(
    val route: String,
    val from: String,
    val to: String,
    val exitFrameIndex: Int,
    val entryFrameIndex: Int,
    val exact: Boolean,
    val policy: String
)

data class BuddyTransitionSpec(
    val policy: String = "single_sprite_fade_through",
    val outMs: Int = 80,
    val inMs: Int = 80
)

data class BuddyLocomotionSpec(
    val walkDisplayWidthsPerSec: Float = 0.35f,
    val runDisplayWidthsPerSec: Float = 0.85f
)

data class BuddyAnimationCatalog(
    val schemaVersion: Int,
    val project: String,
    val release: String,
    val canvasWidth: Int,
    val canvasHeight: Int,
    val anchorX: Int,
    val anchorY: Int,
    val frameIndexBase: Int,
    val masterFrameId: String,
    val frames: Map<String, BuddyFrameSpec>,
    val clips: Map<String, BuddyClipSpec>,
    val fx: Map<String, BuddyFxSpec>,
    val routes: Map<String, List<String>>,
    val routeJoins: List<BuddyRouteJoin>,
    val events: Map<String, String>,
    val aliases: Map<String, String>,
    val defaultTransition: BuddyTransitionSpec,
    val fxBindings: Map<String, List<String>>,
    val locomotion: BuddyLocomotionSpec
) {
    fun resolveClipId(clipIdOrAlias: String): String {
        if (clips.containsKey(clipIdOrAlias)) return clipIdOrAlias
        val aliased = aliases[clipIdOrAlias]
        if (aliased != null && clips.containsKey(aliased)) return aliased
        return "idle"
    }

    fun resolveClip(clipIdOrAlias: String): BuddyClipSpec? {
        val resolvedId = resolveClipId(clipIdOrAlias)
        return clips[resolvedId] ?: clips["idle"]
    }

    fun resolveFramePath(frameId: String): String? {
        val spec = frames[frameId] ?: frames[masterFrameId] ?: return null
        return spec.path.takeIf { isSafeRelativeAssetPath(it) }
    }

    fun resolveMasterFramePath(): String? {
        val spec = frames[masterFrameId] ?: return null
        return spec.path.takeIf { isSafeRelativeAssetPath(it) }
    }

    fun clipIdForEvent(eventKey: String): String? {
        val raw = events[eventKey] ?: return null
        return resolveClipId(raw)
    }

    fun fxForClip(clipId: String): List<BuddyFxSpec> {
        val resolved = resolveClipId(clipId)
        val fxIds = fxBindings[resolved].orEmpty()
        return fxIds.mapNotNull { fx[it] }
    }

    fun findRouteJoin(route: String, fromClip: String, toClip: String): BuddyRouteJoin? =
        routeJoins.firstOrNull { it.route == route && it.from == fromClip && it.to == toClip }

    fun allClipIds(): List<String> = clips.keys.toList()

    companion object {
        const val DEFAULT_ASSET_DIR = "buddy"
        const val MANIFEST_FILE = "manifest.json"

        fun isSafeRelativeAssetPath(path: String): Boolean {
            if (path.isBlank()) return false
            if (path.startsWith("/") || path.startsWith("\\") || path.contains(":")) return false
            if (path.contains("..")) return false
            if (path.contains("\\")) return false
            return path.startsWith("frames/") || path.startsWith("fx/")
        }

        fun fromAssets(
            assetManager: AssetManager,
            baseDir: String = DEFAULT_ASSET_DIR
        ): BuddyAnimationCatalog {
            val manifestPath = "$baseDir/$MANIFEST_FILE"
            val jsonText = assetManager.open(manifestPath).use { stream ->
                InputStreamReader(stream, Charsets.UTF_8).readText()
            }
            return parse(jsonText)
        }

        fun parse(jsonText: String): BuddyAnimationCatalog {
            val root = JsonParser.parseString(jsonText).asJsonObject
            val schemaVersion = root.intOr("schema_version", 1)
            require(schemaVersion == 1) { "Unsupported Buddy manifest schema_version=$schemaVersion" }

            val canvasArr = root.getAsJsonArray("canvas")
            val canvasW = canvasArr?.get(0)?.asInt ?: 512
            val canvasH = canvasArr?.get(1)?.asInt ?: 512

            val anchorArr = root.getAsJsonArray("anchor")
            val anchorX = anchorArr?.get(0)?.asInt ?: 256
            val anchorY = anchorArr?.get(1)?.asInt ?: 470

            val masterFrameId = root.stringOr("master_frame", "")
            require(masterFrameId.isNotBlank()) { "Manifest missing master_frame" }

            val framesMap = buildMap {
                val obj = root.getAsJsonObject("frames") ?: JsonObject()
                for ((id, el) in obj.entrySet()) {
                    val f = el.asJsonObject
                    val path = f.stringOr("path", "")
                    require(isSafeRelativeAssetPath(path)) {
                        "Unsafe frame asset path for $id: $path"
                    }
                    put(
                        id,
                        BuddyFrameSpec(
                            id = id,
                            path = path,
                            pixelSha256 = f.stringOr("pixel_sha256", ""),
                            bbox = f.getAsJsonArray("bbox")?.map { it.asInt }.orEmpty(),
                            bytes = f.get("bytes")?.asLong ?: 0L
                        )
                    )
                }
            }

            val clipsMap = buildMap {
                val obj = root.getAsJsonObject("clips") ?: JsonObject()
                for ((id, el) in obj.entrySet()) {
                    val c = el.asJsonObject
                    val frameIds = c.getAsJsonArray("frames")?.map { it.asString }.orEmpty()
                    put(
                        id,
                        BuddyClipSpec(
                            id = id,
                            fps = c.intOr("fps", 12).coerceAtLeast(1),
                            mode = BuddyClipMode.fromManifest(c.stringOr("mode", "loop")),
                            frames = frameIds,
                            sourcePack = c.intOr("source_pack", 0),
                            sourceNote = c.stringOr("source_note", "")
                        )
                    )
                }
            }

            val fxMap = buildMap {
                val obj = root.getAsJsonObject("fx") ?: JsonObject()
                for ((id, el) in obj.entrySet()) {
                    val fxObj = el.asJsonObject
                    val sizeArr = fxObj.getAsJsonArray("size")
                    val renderArr = fxObj.getAsJsonArray("render_size")
                    val topLeftArr = fxObj.getAsJsonArray("top_left_on_512")
                    val fxFrames = fxObj.getAsJsonArray("frames")?.map { it.asString }.orEmpty()
                    fxFrames.forEach { path ->
                        require(isSafeRelativeAssetPath(path)) {
                            "Unsafe FX asset path for $id: $path"
                        }
                    }
                    put(
                        id,
                        BuddyFxSpec(
                            id = id,
                            fps = fxObj.intOr("fps", 12).coerceAtLeast(1),
                            sizeWidth = sizeArr?.get(0)?.asInt ?: 128,
                            sizeHeight = sizeArr?.get(1)?.asInt ?: 128,
                            renderWidth = renderArr?.get(0)?.asInt ?: 64,
                            renderHeight = renderArr?.get(1)?.asInt ?: 64,
                            topLeftX = topLeftArr?.get(0)?.asInt ?: 0,
                            topLeftY = topLeftArr?.get(1)?.asInt ?: 0,
                            layer = BuddyFxLayer.fromManifest(fxObj.stringOr("layer", "front")),
                            mode = BuddyClipMode.fromManifest(fxObj.stringOr("mode", "loop")),
                            frames = fxFrames
                        )
                    )
                }
            }

            val routesMap = buildMap {
                val obj = root.getAsJsonObject("routes") ?: JsonObject()
                for ((name, el) in obj.entrySet()) {
                    put(name, el.asJsonArray.map { it.asString })
                }
            }

            val joins = root.getAsJsonArray("route_joins")?.map { el ->
                val j = el.asJsonObject
                BuddyRouteJoin(
                    route = j.stringOr("route", ""),
                    from = j.stringOr("from", ""),
                    to = j.stringOr("to", ""),
                    exitFrameIndex = j.intOr("exit_frame_index", 0),
                    entryFrameIndex = j.intOr("entry_frame_index", 0),
                    exact = j.get("exact")?.asBoolean ?: false,
                    policy = j.stringOr("policy", "")
                )
            }.orEmpty()

            val eventsMap = root.getAsJsonObject("events").toStringMap()
            val aliasesMap = root.getAsJsonObject("aliases").toStringMap()

            val transObj = root.getAsJsonObject("default_transition")
            val transition = BuddyTransitionSpec(
                policy = transObj?.stringOr("policy", "single_sprite_fade_through")
                    ?: "single_sprite_fade_through",
                outMs = transObj?.intOr("out_ms", 80) ?: 80,
                inMs = transObj?.intOr("in_ms", 80) ?: 80
            )

            val fxBindingsMap = buildMap {
                val obj = root.getAsJsonObject("fx_bindings") ?: JsonObject()
                for ((clipId, el) in obj.entrySet()) {
                    put(clipId, el.asJsonArray.map { it.asString })
                }
            }

            val locoObj = root.getAsJsonObject("locomotion")
            val locomotion = BuddyLocomotionSpec(
                walkDisplayWidthsPerSec = locoObj?.get("walk_initial_display_widths_per_sec")?.asFloat ?: 0.35f,
                runDisplayWidthsPerSec = locoObj?.get("run_initial_display_widths_per_sec")?.asFloat ?: 0.85f
            )

            return BuddyAnimationCatalog(
                schemaVersion = schemaVersion,
                project = root.stringOr("project", "MoneyLens Buddy"),
                release = root.stringOr("release", ""),
                canvasWidth = canvasW,
                canvasHeight = canvasH,
                anchorX = anchorX,
                anchorY = anchorY,
                frameIndexBase = root.intOr("frame_index_base", 0),
                masterFrameId = masterFrameId,
                frames = framesMap,
                clips = clipsMap,
                fx = fxMap,
                routes = routesMap,
                routeJoins = joins,
                events = eventsMap,
                aliases = aliasesMap,
                defaultTransition = transition,
                fxBindings = fxBindingsMap,
                locomotion = locomotion
            )
        }

        private fun JsonObject.stringOr(key: String, default: String): String =
            get(key)?.takeIf { !it.isJsonNull }?.asString ?: default

        private fun JsonObject.intOr(key: String, default: Int): Int =
            get(key)?.takeIf { !it.isJsonNull }?.asInt ?: default

        private fun JsonObject?.toStringMap(): Map<String, String> {
            if (this == null) return emptyMap()
            return entrySet().associate { (k, v: JsonElement) -> k to v.asString }
        }
    }
}
