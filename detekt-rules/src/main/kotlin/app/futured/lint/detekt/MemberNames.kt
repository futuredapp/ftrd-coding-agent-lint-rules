package app.futured.lint.detekt

import app.futured.lint.detekt.layout.FunctionBand
import app.futured.lint.detekt.layout.Region
import app.futured.lint.detekt.layout.Regions
import app.futured.lint.detekt.layout.callableName
import app.futured.lint.detekt.layout.label
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtClassInitializer
import org.jetbrains.kotlin.psi.KtDeclaration
import org.jetbrains.kotlin.psi.KtEnumEntry
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtObjectDeclaration
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.KtSecondaryConstructor

/** How the messages call the members of one class with these [functions]. */
internal class MemberNames(
    private val declarations: List<KtDeclaration>,
    private val regions: Regions,
    private val bandOf: (KtNamedFunction) -> FunctionBand?,
) {
    private val overloadedNames = declarations.filterIsInstance<KtNamedFunction>()
        .groupingBy { it.name }.eachCount().filterValues { it > 1 }.keys
    private val finalInitializer = declarations.filterIsInstance<KtClassInitializer>().takeIf { it.size > 1 }?.last()
    private val hasOneConstructor = declarations.count { it is KtSecondaryConstructor } == 1

    /** With its kind, `load()`, a public function, for example. */
    fun described(member: Member): String {
        val noun = when {
            member.region != null && member.kind != Section.INTERFACES -> "a group of ${member.kind.functions} functions"
            member.region == null && member.main is KtNamedFunction && member.kind != Section.ENTRY_POINT -> nounOf(member.main)
            member.first is KtClassInitializer -> null
            else -> member.kind.noun
        }
        return listOfNotNull(shown(member), noun).joinToString(", ") + if (noun != null) "," else ""
    }

    fun isFinalInitializer(declaration: KtDeclaration) = declaration == finalInitializer

    fun shown(member: Member): String = member.region?.let { shown(it) } ?: shown(member.main)

    fun shown(declaration: KtDeclaration, isLast: Boolean = false): String = when {
        // The parameter types only where the class has overloads, because the name alone is easier to read.
        declaration is KtNamedFunction ->
            if (declaration.name in overloadedNames) "`${declaration.label}`" else "`${declaration.callableName}()`"

        declaration is KtClassInitializer -> if (isLast) "the final `init` block" else "the `init` block"

        declaration is KtSecondaryConstructor -> if (hasOneConstructor) "the secondary constructor" else "`${declaration.label}`"

        declaration is KtEnumEntry -> "the enum entries"

        declaration is KtObjectDeclaration && declaration.isCompanion() -> "the companion object"

        declaration is KtProperty -> "`${declaration.callableName}`"

        else -> "`${declaration.name}`"
    }

    fun shown(region: Region): String {
        val inside = declarations.filter { it in region }
        // Every `init` block but the final one has the same name, so it tells few regions apart.
        val start = inside.find { it is KtNamedFunction } ?: inside.find { it !is KtClassInitializer } ?: inside.firstOrNull()
        return regions.shown(region, start?.let { shown(it, isLast = it == finalInitializer) })
    }

    fun shown(declarations: List<KtDeclaration>): String = listed(declarations.map { shown(it) })

    fun listed(names: List<String>): String =
        if (names.size < 2) names.joinToString() else names.dropLast(1).joinToString() + " and " + names.last()

    /** What a region in a list leaves behind when it moves. The brackets tell it from the rest of the list. */
    fun without(others: List<KtDeclaration>) = if (others.isEmpty()) "" else " (without ${shown(others)})"

    fun nounOf(declaration: KtDeclaration): String = when (declaration.writtenVisibility()) {
        "internal", "internal or protected" -> "an ${declaration.writtenVisibility()} function"
        else -> "a ${declaration.writtenVisibility()} function"
    }

    fun pluralNounOf(declaration: KtDeclaration) = "${declaration.writtenVisibility()} functions"

    private fun KtDeclaration.writtenVisibility(): String = when {
        hasModifier(KtTokens.INTERNAL_KEYWORD) -> "internal"
        hasModifier(KtTokens.PROTECTED_KEYWORD) -> "protected"
        else -> when ((this as? KtNamedFunction)?.let { bandOf(it) }) {
            FunctionBand.PRIVATE -> "private"
            FunctionBand.INTERNAL_OR_PROTECTED -> "internal or protected"
            else -> "public"
        }
    }
}
