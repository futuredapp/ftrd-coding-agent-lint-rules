package app.futured.lint.detekt

import app.futured.lint.detekt.layout.DeclarationRole
import app.futured.lint.detekt.layout.FileOwner
import app.futured.lint.detekt.layout.FunctionBand
import app.futured.lint.detekt.layout.Region
import app.futured.lint.detekt.layout.Regions
import app.futured.lint.detekt.layout.callableName
import app.futured.lint.detekt.layout.label
import org.jetbrains.kotlin.psi.KtDeclaration
import org.jetbrains.kotlin.psi.KtNamedDeclaration
import org.jetbrains.kotlin.psi.KtNamedFunction

/** How the messages call the declarations and regions of a file. */
internal class FileNames(
    private val declarations: List<KtDeclaration>,
    private val regions: Regions,
    private val owner: FileOwner,
    private val roles: Map<KtDeclaration, DeclarationRole>,
) {
    private val overloadedNames = declarations.filterIsInstance<KtNamedFunction>()
        .groupingBy { it.name }.eachCount().filterValues { it > 1 }.keys

    /** The parameter types only where the file has overloads, because the name alone is easier to read. */
    fun shown(declaration: KtDeclaration): String = when {
        declaration !is KtNamedFunction -> "`${(declaration as? KtNamedDeclaration)?.name}`"
        declaration.name in overloadedNames -> "`${declaration.label}`"
        else -> "`${declaration.callableName}()`"
    }

    fun shown(node: FileNode): String = node.region?.let { shown(it) } ?: shown(checkNotNull(node.declaration))

    fun shown(region: Region): String {
        val inside = declarations.filter { it in region }
        val start = inside.find { it is KtNamedFunction } ?: inside.firstOrNull()
        return (if (region.name.isEmpty()) "the region without a name" else "the region `${region.name}`") +
            if (start != null && regions.hasTwin(region)) " that starts with ${shown(start)}" else ""
    }

    fun shown(member: FileMember): String = member.region?.let { shown(it) } ?: shown(member.main)

    fun shown(declarations: List<KtDeclaration>): String = listed(declarations.map { shown(it) })

    /** Whether the file has another function with this name. The receiver does not count, because this only has to be careful. */
    fun hasOverloads(function: KtNamedFunction): Boolean = function.name in overloadedNames

    fun listed(names: List<String>): String =
        if (names.size < 2) names.joinToString() else names.dropLast(1).joinToString() + " and " + names.last()

    fun described(member: FileMember): String =
        "${shown(member)}, ${if (member.region == null) nounOf(member.main) else groupNounOf(member)},"

    fun nounOf(declaration: KtDeclaration): String = when {
        declaration in owner.main -> "the main declaration"
        declaration in owner.implementations -> "the implementation of ${shown(owner.main.first())}"
        roles[declaration] == DeclarationRole.PREVIEW -> if (declaration is KtNamedFunction) "a preview" else "a preview provider"
        roles[declaration] == DeclarationRole.PREVIEW_HELPER -> "a preview helper"
        declaration is KtNamedFunction -> visibilityOf(declaration).let { if (it == "internal") "an $it function" else "a $it function" }
        roles[declaration] == DeclarationRole.ERROR_TEMPLATE -> "an error template"
        owner.main.isEmpty() -> "a type"
        else -> "a supporting type"
    }

    fun visibilityOf(function: KtNamedFunction, band: FunctionBand = FunctionBand.of(function)): String = when (band) {
        FunctionBand.PUBLIC -> "public"
        FunctionBand.INTERNAL_OR_PROTECTED -> "internal"
        FunctionBand.PRIVATE -> "private"
    }

    private fun groupNounOf(member: FileMember): String = when {
        member.section == FileSection.MAIN -> "the group with the main declaration"
        member.block != null -> {
            val functions = "${visibilityOf(member.block.main, member.block.band)} functions"
            val previews = declarations.count { member.region?.contains(it) == true && roles[it] == DeclarationRole.PREVIEW }
            if (previews > member.functions.size) "a group of previews and $functions" else "a group of $functions"
        }
        member.section == FileSection.PREVIEWS -> "a group of previews"
        else -> "a group of types"
    }
}
