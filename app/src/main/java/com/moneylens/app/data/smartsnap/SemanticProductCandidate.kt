package com.moneylens.app.data.smartsnap

import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs

internal object SemanticProductCandidate {
    const val VERSION = "P3_SEMANTIC_CANDIDATE"

    data class SourceLine(
        val id: String,
        val box: OcrLineBox,
        val readingOrder: Int,
        val confidence: Float? = null
    )

    data class SpatialInput(
        val lines: List<SourceLine>,
        val width: Int,
        val height: Int,
        val frame: String,
        val attemptId: String? = null,
        val rawText: String? = null
    )

    data class Link(
        val gapInLineHeights: Double,
        val overlapOfNarrower: Double,
        val heightRatio: Double,
        val leftAligned: Boolean,
        val centerAligned: Boolean
    )

    data class RoleEvidence(
        val id: String,
        val sourceLineIds: List<String>,
        val displayText: String,
        val comparisonText: String,
        val role: String,
        val state: String,
        val support: List<String>,
        val conflicts: List<String> = emptyList(),
        val alternatives: List<String> = emptyList(),
        val links: List<Link> = emptyList()
    )

    data class Result(
        val status: String,
        val source: SpatialInput?,
        val roles: List<RoleEvidence> = emptyList(),
        val groups: List<RoleEvidence> = emptyList(),
        val brand: String? = null,
        val productName: String? = null,
        val variant: String? = null,
        val packageSize: String? = null,
        val reasons: List<String> = emptyList()
    )

    private data class LineRole(
        val source: SourceLine,
        val text: String,
        val role: String,
        val reason: String
    ) {
        val box get() = source.box
    }

    private data class Group(val members: List<LineRole>, val links: List<Link>) {
        val id get() = members.joinToString("+") { it.source.id }
        val text get() = members.joinToString(" ") { it.text }
    }

    private val spaces = Regex("\\s+")
    private val wordmark = Regex("^[\\p{L}\\p{M}]+(?:[ ’'-][\\p{L}\\p{M}]+){0,3}$")
    private val descriptorCue = Regex(
        "^(?:NATURAL|EXTRA|LONG[- ]LASTING|ULTRA|SUPER|THOM NGON|SIEU)\\b"
    )
    private val incomplete = Regex("[?\\uFFFD]")

    fun parse(input: SpatialInput?): Result {
        if (input == null) return Result("GEOMETRY_UNAVAILABLE", null)
        val source = input.copy(lines = input.lines.toList())
        if (source.lines.isEmpty()) return Result("EMPTY_INPUT", source)
        if (source.frame != "ROI_PIXELS" || source.width <= 0 || source.height <= 0 ||
            source.lines.map { it.id }.distinct().size != source.lines.size ||
            source.lines.any { it.id.isBlank() || !valid(it.box, source.width, source.height) }
        ) return Result("INVALID_GEOMETRY", source)
        if (source.lines.size > 128) return Result("INPUT_LIMIT", source)

        val boxes = source.lines.map { it.box }
        val baseline = ProductLayoutParser.parse(boxes, source.width, source.height)
        val evidenceByBox = baseline.candidates.groupBy { it.box }
        val receipt = "RECEIPT_EVIDENCE" in baseline.reasons
        val lines = source.lines.map { line ->
            val classified = evidenceByBox[line.box].orEmpty()
            val text = line.box.text.trim().replace(spaces, " ")
            classified.ifEmpty { listOf(null) }.map { evidence ->
                val role = when {
                    receipt -> "BACKGROUND_TEXT"
                    evidence?.role == ProductLayoutRole.MARKETING ||
                        (evidence?.role == ProductLayoutRole.UNRESOLVED &&
                            descriptorCue.containsMatchIn(ReceiptScanParser.normalizeAsciiUpper(text))) -> "DESCRIPTOR"
                    evidence?.role == ProductLayoutRole.PRODUCT_NAME && incomplete.containsMatchIn(evidence.text) -> "UNKNOWN"
                    evidence?.evidence == "ALIGNED_WITH_PRODUCT_AND_PACKAGE" -> "BRAND_CANDIDATE"
                    evidence?.role == ProductLayoutRole.UNRESOLVED || evidence == null -> "UNKNOWN"
                    evidence.role == ProductLayoutRole.BACKGROUND -> "BACKGROUND_TEXT"
                    evidence.role == ProductLayoutRole.PACKAGE -> "PACKAGE_SIZE"
                    evidence.role == ProductLayoutRole.INGREDIENTS -> "INGREDIENT"
                    evidence.role == ProductLayoutRole.EXPIRY -> "REGULATORY_TEXT"
                    else -> evidence.role.name
                }
                LineRole(line, evidence?.text ?: text, role, if (receipt) "RECEIPT_EVIDENCE" else
                    evidence?.evidence ?: "NO_ROLE_EVIDENCE")
            }
        }.flatten().sortedWith(compareBy({ it.box.top }, { it.box.left }, { it.source.id }))
        val anchors = lines.filter { it.role == "PRODUCT_NAME" }
        val anchor = anchors.singleOrNull()
        val descriptors = lines.filter { it.role == "DESCRIPTOR" }
        val wordmarks = lines.filter { it.role in setOf("UNKNOWN", "BRAND_CANDIDATE") &&
            wordmark.matches(it.text) && '\n' !in it.source.box.text }
        val groups = group(lines, wordmarks)

        val explicit = lines.filter {
            it.role == "BRAND" && (it.reason != "KNOWN_BRAND_EXACT" || anchor != null) &&
                (anchor == null || samePanel(it.box, anchor.box))
        }
        val alignedMarks = wordmarks.filter { mark -> anchor != null && samePanel(mark.box, anchor.box) }
        val supportedGroups = groups.filter { group ->
            explicit.isEmpty() && when {
                anchor != null -> group.members.all { it in alignedMarks && it.box.bottom <= anchor.box.top }
                anchors.isEmpty() -> descriptors.singleOrNull()?.let { descriptor ->
                    group.members.all { it.box.bottom <= descriptor.box.top } &&
                        samePanel(group.members.last().box, descriptor.box) &&
                        group.members.all { member -> member.text.any(Char::isUpperCase) }
                } == true
                else -> false
            }
        }
        val maximal = supportedGroups.filter { group ->
            supportedGroups.none { it.members.size > group.members.size && it.members.containsAll(group.members) }
        }
        val selectedGroup = maximal.singleOrNull()?.takeIf { group ->
            val competitors = if (anchor == null) wordmarks else alignedMarks
            competitors.all { it in group.members }
        }
        val singleMark = alignedMarks.singleOrNull()?.takeIf { mark ->
            val name = checkNotNull(anchor)
            val regionalCompetitor = wordmarks.any { it !== mark && tightlyStacked(mark.box, it.box) }
            !regionalCompetitor && (mark.reason == "ALIGNED_WITH_PRODUCT_AND_PACKAGE" ||
                (mark.box.bottom <= name.box.top && height(mark.box) >= 1.1 * height(name.box)))
        }
        val selectedLine = when {
            anchors.size > 1 -> null
            explicit.size == 1 -> explicit.single()
            explicit.isEmpty() && selectedGroup == null -> singleMark
            else -> null
        }
        val roles = lines.mapIndexed { index, line ->
            val selected = line === selectedLine
            val wordmarkCandidate = line in wordmarks || line.role == "BRAND"
            RoleEvidence(
                "${line.source.id}:$index", listOf(line.source.id), line.text, normalize(line.text),
                when {
                    selected -> "BRAND"
                    wordmarkCandidate -> "BRAND_CANDIDATE"
                    else -> line.role
                },
                if (selected) "SUPPORTED_PROPOSAL" else if (wordmarkCandidate || line.role == "UNKNOWN")
                    "UNRESOLVED" else "CLASSIFIED",
                listOf(line.reason),
                if (!selected && wordmarkCandidate) listOf("NO_UNIQUE_CORROBORATED_BRAND_ROLE") else emptyList(),
                groups.filter { line in it.members }.map { it.id }
            )
        }
        val groupEvidence = groups.map { group ->
            val selected = group === selectedGroup
            val alternatives = groups.filter { other ->
                other !== group && other.members.any { it in group.members }
            }.map { it.id }
            RoleEvidence(group.id, group.members.map { it.source.id }, group.text, normalize(group.text),
                if (selected) "BRAND" else "BRAND_CANDIDATE",
                if (selected) "SUPPORTED_PROPOSAL" else "UNRESOLVED",
                listOf("ALIGNED_ADJACENT_WORDMARK", if (selected) "CORROBORATED_PANEL" else "LAYOUT_ONLY"),
                if (selected) emptyList() else listOf("NO_UNIQUE_CORROBORATED_BRAND_ROLE"),
                alternatives, group.links)
        }
        val brand = selectedGroup?.text ?: selectedLine?.text
        val productName = anchor?.text
        return Result("RAN", source, roles, groupEvidence, brand, productName,
            baseline.variant.takeIf { productName != null }, baseline.packageSize?.packageSize,
            buildList {
                if (brand == null) add("BRAND_UNRESOLVED")
                if (anchors.size > 1) add("COMPETING_PRODUCT_NAMES")
                if (productName == null) add("PRODUCT_NAME_UNRESOLVED")
                if (maximal.size > 1) add("COMPETING_GROUPS")
            })
    }

    private fun group(lines: List<LineRole>, wordmarks: List<LineRole>): List<Group> {
        val groups = mutableListOf<Group>()
        for (first in wordmarks) {
            val seconds = wordmarks.mapNotNull { second ->
                adjacent(first, second, lines)?.let { second to it }
            }.take(3)
            for ((second, firstLink) in seconds) {
                groups += Group(listOf(first, second), listOf(firstLink))
                for (third in wordmarks) {
                    val secondLink = adjacent(second, third, lines) ?: continue
                    if (samePanel(first.box, third.box)) {
                        groups += Group(listOf(first, second, third), listOf(firstLink, secondLink))
                    }
                    if (groups.size >= 64) return groups
                }
                if (groups.size >= 64) return groups
            }
        }
        return groups
    }

    private fun adjacent(a: LineRole, b: LineRole, lines: List<LineRole>): Link? {
        val first = a.box
        val second = b.box
        if (second.top <= first.top || !tightlyStacked(first, second)) return null
        if (lines.any { it !== a && it !== b && it.box.top in (first.top + 1) until second.top &&
                samePanel(first, it.box) && samePanel(it.box, second) }) return null
        val maxHeight = maxOf(height(first), height(second)).toDouble()
        val gap = (second.top - first.bottom) / maxHeight
        val overlap = overlap(first, second)
        val left = abs(first.left - second.left) <= 0.7 * maxHeight
        val center = abs((first.left.toDouble() + first.right) - (second.left.toDouble() + second.right)) <=
            1.4 * maxHeight
        val ratio = minOf(height(first), height(second)) / maxHeight
        return if (overlap >= 0.5 && (left || center) && ratio >= 0.45)
            Link(gap, overlap, ratio, left, center) else null
    }

    private fun tightlyStacked(a: OcrLineBox, b: OcrLineBox): Boolean {
        val gap = maxOf(a.top, b.top) - minOf(a.bottom, b.bottom)
        val height = maxOf(height(a), height(b))
        return gap >= -0.15 * height && gap <= 0.85 * height
    }

    private fun samePanel(a: OcrLineBox, b: OcrLineBox): Boolean =
        overlap(a, b) >= 0.5 && maxOf(a.top, b.top) - minOf(a.bottom, b.bottom) <=
            4.0 * maxOf(height(a), height(b))

    private fun overlap(a: OcrLineBox, b: OcrLineBox): Double =
        (minOf(a.right, b.right) - maxOf(a.left, b.left)).toDouble() /
            minOf(a.right - a.left, b.right - b.left)

    private fun height(box: OcrLineBox) = box.bottom - box.top

    private fun valid(box: OcrLineBox, width: Int, height: Int): Boolean =
        box.left in 0 until box.right && box.top in 0 until box.bottom &&
            box.right <= width && box.bottom <= height

    fun normalize(text: String): String =
        Normalizer.normalize(text.trim().replace(spaces, " "), Normalizer.Form.NFC).uppercase(Locale.ROOT)
}
