package app.futured.lint.detekt

import app.futured.lint.detekt.layout.Region
import org.jetbrains.kotlin.psi.KtDeclaration
import org.jetbrains.kotlin.psi.KtNamedFunction

/** Says where something goes in the words of a fix, with the others that go to the same place. */
internal class PlaceTexts(
    private val names: MemberNames,
) {
    fun shown(place: MemberPlace): String {
        val anchor = place.anchor
        val end = if (anchor.isAbove) "to the top of the class" else "to the end of the class"
        if (anchor.target == null) {
            val sides = listOf("after" to place.others, "before" to place.following).filter { (_, others) -> others.isNotEmpty() }
                .map { (word, others) -> "$word ${listed(others, place, isFirst = word == "before")}" }
            val count = place.others.size + place.following.size
            return end + if (sides.isEmpty()) "" else ", ${sides.joinToString(" and ")}, which also ${goOr(count)} there"
        }
        val targets = listOf(shownTarget(anchor)) + place.beyond.map { shownTarget(it) }.filter { it != shownTarget(anchor) }
        val isAtEnd = anchor.isAtEnd && place.isLast
        val direct = if (place.isDirect && !isAtEnd) "directly " else ""
        return (if (isAtEnd) "$end, " else "") + "$direct${sideOf(anchor)} ${names.listed(targets)}${between(place)}"
    }

    /** Names the others that go to the same place and belong between this one and the member there. */
    fun between(place: MemberPlace): String {
        if (place.others.isEmpty()) return ""
        val word = if (place.anchor.isAbove) "before" else "after"
        return ", $word ${listed(place.others, place, place.anchor.isAbove)}, which also ${goOr(place.others.size)} there"
    }

    /** What would stand on the wrong side of the region leaves it. */
    private fun makeRoom(place: MemberPlace, next: String, region: String): String =
        if (place.leaving.isEmpty()) "" else ", and ${names.shown(place.leaving)} out of $region, ${sideOf(place.anchor)} $next"

    fun makeRoom(place: MemberPlace, member: Member): String {
        val edge = if (place.anchor.isAbove) member.first else member.declarations.last()
        return makeRoom(place, if (member.region == null) names.shown(edge) else names.shown(member), "that region")
    }

    /** Without a target the [function] goes to the end of the class, where nothing has to make room. */
    fun makeRoom(place: MemberPlace, function: KtNamedFunction): String =
        place.anchor.target?.let { makeRoom(place, names.shown(function), shownTarget(it)) }.orEmpty()

    fun shownTarget(anchor: Anchor): String = shownTarget(checkNotNull(anchor.target))

    fun shownTarget(target: Any): String =
        if (target is Region) names.shown(target) else names.shown(target as KtDeclaration, isLast = true)

    fun shownEdge(traveller: Traveller, isFirst: Boolean): String =
        traveller.region?.let { names.shown(it) } ?: names.shown(if (isFirst) traveller.first else traveller.declarations.last())

    fun goOr(count: Int) = if (count == 1) "goes" else "go"

    /** A long list gives the number of functions of each other section instead of their names. */
    private fun listed(others: List<Traveller>, place: MemberPlace, isFirst: Boolean): String {
        val parts = others.groupBy { it.section }.flatMap { (section, group) ->
            val (loose, whole) = group.partition { it.region == null && section in COUNTED && section != place.section }
            // With a private overload that moves along, the number would not tell which functions it counts.
            val shown = if (others.size > MAX_NAMES && loose.size > 1 && loose.all { it.declarations.size == 1 }) {
                listOf("the ${loose.size} ${section.functions} functions")
            } else {
                loose.map { shownEdge(it, isFirst) }
            }
            shown + whole.map { shownEdge(it, isFirst) }
        }
        return names.listed(parts)
    }

    private fun sideOf(anchor: Anchor) = if (anchor.isAbove) "above" else "below"

    private companion object {
        val COUNTED = setOf(Section.PUBLIC, Section.INTERNAL_OR_PROTECTED, Section.PRIVATE)
        const val MAX_NAMES = 3
    }
}
