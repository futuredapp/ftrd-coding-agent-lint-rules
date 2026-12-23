package app.futured.lint.detekt

import org.jetbrains.kotlin.lexer.KtModifierKeywordToken
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtAnnotationEntry
import org.jetbrains.kotlin.psi.KtClass
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtDeclaration
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtFunctionType
import org.jetbrains.kotlin.psi.KtModifierListOwner
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtNullableType
import org.jetbrains.kotlin.psi.KtObjectDeclaration
import org.jetbrains.kotlin.psi.KtParameter
import org.jetbrains.kotlin.psi.KtTypeElement
import org.jetbrains.kotlin.psi.KtTypeReference
import org.jetbrains.kotlin.psi.KtUserType
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType
import org.jetbrains.kotlin.psi.psiUtil.parentsWithSelf

// What the source text alone says about a declaration, for the rule ScreenNamePairing.

private val WORD = Regex("""\p{Lu}+(?!\p{Ll})|\p{Lu}?[\p{Ll}\d]+""")
private val SOURCE_SET = Regex(""".*/src/([^/]+)/""")
private val VALUE_MODIFIERS = listOf(KtTokens.DATA_KEYWORD, KtTokens.ENUM_KEYWORD, KtTokens.VALUE_KEYWORD, KtTokens.INLINE_KEYWORD)

/** Open and abstract classes stand for several components, and the `expect` class speaks for its `actual` ones. */
private val NOT_A_COMPONENT = VALUE_MODIFIERS +
    listOf(
        KtTokens.ANNOTATION_KEYWORD,
        KtTokens.ABSTRACT_KEYWORD,
        KtTokens.OPEN_KEYWORD,
        KtTokens.SEALED_KEYWORD,
        KtTokens.INNER_KEYWORD,
        KtTokens.ACTUAL_KEYWORD,
    )

internal fun KtClass.canBeComponent(): Boolean =
    superTypeListEntries.isNotEmpty() && !isInterface() && !isLocal && !hasAnyModifier(NOT_A_COMPONENT) && !isPrivate()

/** An object, an enum, a data class or a value class: one of several values, such as a tab or a route. */
internal fun KtClassOrObject.isDestination(): Boolean =
    (this is KtObjectDeclaration && !isObjectLiteral()) || hasAnyModifier(VALUE_MODIFIERS)

internal fun KtDeclaration.isPrivate(): Boolean =
    parentsWithSelf.filterIsInstance<KtModifierListOwner>().any { it.hasModifier(KtTokens.PRIVATE_KEYWORD) }

/** Annotated with a preview or a multipreview annotation, or fed by a `@PreviewParameter`. */
internal fun KtDeclaration.isPreview(): Boolean {
    val parameters = (this as? KtNamedFunction)?.valueParameters.orEmpty()
    return (parameters + this).any { declaration ->
        declaration.annotationEntries.any { "Preview" in it.shortName?.asString().orEmpty() }
    }
}

/** Nothing about the function says that it is a child, a member or one of several implementations. */
internal fun KtNamedFunction.isPlain(): Boolean =
    isTopLevel && receiverTypeReference == null && typeParameters.isEmpty() && modifierList?.contextParameterList == null &&
        !hasAnyModifier(listOf(KtTokens.EXPECT_KEYWORD, KtTokens.ACTUAL_KEYWORD))

/** `content: @Composable () -> Unit`, the mark of a scaffold. */
internal fun KtParameter.isComposableSlot(): Boolean =
    typeReference?.collectDescendantsOfType<KtAnnotationEntry>().orEmpty().any { it.shortName?.asString() == "Composable" }

/** A callback, a `Modifier` or a parameter with a default: any caller can fill it, also a navigation host. */
internal fun KtParameter.isOptionalForCaller(): Boolean =
    hasDefaultValue() || typeReference?.typeElement?.withoutNullability() is KtFunctionType || typeReference?.shortName() == "Modifier"

internal fun KtTypeReference.isNullableType(): Boolean = typeElement is KtNullableType

internal fun KtTypeReference.shortName(): String? = (typeElement?.withoutNullability() as? KtUserType)?.referencedName

private fun KtTypeElement.withoutNullability(): KtTypeElement? = if (this is KtNullableType) innerType else this

private fun KtModifierListOwner.hasAnyModifier(modifiers: List<KtModifierKeywordToken>) = modifiers.any { hasModifier(it) }

/** The declarations in the files that mention [name], so the types of the other files stay unresolved. */
internal inline fun <reified T : KtDeclaration> List<KtFile>.declarations(name: String): List<T> =
    filter { name in it.text }.flatMap { it.collectDescendantsOfType<T>() }

/** `main` for `app/src/main/kotlin/…`, and null outside the folder layout of Gradle. */
internal fun KtFile.sourceSet(): String? = SOURCE_SET.find(virtualFilePath)?.groupValues?.get(1)

/** False in the source set of a flavor or a build type, because another variant has its own files there. */
internal fun KtFile.isInSourceSetWithoutVariants(): Boolean = sourceSet().let { it == null || it == "main" || it.endsWith("Main") }

/** `Guest`, `Checkout` and `Screen` for `GuestCheckoutScreen`. */
internal fun String.words(): Set<String> = WORD.findAll(this).map { it.value }.toSet()
