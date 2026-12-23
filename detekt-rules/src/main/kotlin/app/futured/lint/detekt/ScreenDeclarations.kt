package app.futured.lint.detekt

import org.jetbrains.kotlin.lexer.KtModifierKeywordToken
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtAnnotated
import org.jetbrains.kotlin.psi.KtClass
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtDeclaration
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtModifierListOwner
import org.jetbrains.kotlin.psi.KtNamedDeclaration
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtObjectDeclaration
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType
import org.jetbrains.kotlin.psi.psiUtil.containingClassOrObject
import org.jetbrains.kotlin.psi.psiUtil.parentsWithSelf

// What the source text alone says about a declaration, for the rule ScreenNamePairing.

private val WORD = Regex("""\p{Lu}+(?!\p{Ll})|\p{Lu}?[\p{Ll}\d]+""")

/** The first `src` that holds source roots: not one in the path of the checkout, and not one in a package. */
private val SOURCE_SET = Regex("""/src/([^/]+)/(?:kotlin|java)/""")
private val SOURCE_SET_WITHOUT_ROOT = Regex(""".*/src/([^/]+)/""")
private val SHARED_AND_ANDROID = listOf("main", "commonMain", "androidMain")
private val JVM_ONLY = listOf("desktopMain", "jvmMain")
private val VALUE_MODIFIERS = listOf(KtTokens.DATA_KEYWORD, KtTokens.ENUM_KEYWORD, KtTokens.VALUE_KEYWORD, KtTokens.INLINE_KEYWORD)

private val SUPPRESS_ANNOTATIONS = setOf("Suppress", "SuppressWarnings")

/** The spellings detekt accepts for the rule: its name, its rule set or all rules. */
private val SUPPRESSED_PAIRING = Regex("""(?:detekt[.:])?(?:(?:futured[.:])?ScreenNamePairing|futured|all|All|ALL)""")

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
    superTypeListEntries.isNotEmpty() && !isInterface() && !isLocal && !hasAnyModifier(NOT_A_COMPONENT) && !isPrivate() &&
        containingKtFile.sourceSet() !in JVM_ONLY && !isPairingSuppressed()

/** An object, an enum, a data class or a value class: one of several values, such as a tab or a route. */
internal fun KtClassOrObject.isDestination(): Boolean =
    (this is KtObjectDeclaration && !isObjectLiteral()) || hasAnyModifier(VALUE_MODIFIERS)

internal fun KtDeclaration.isPrivate(): Boolean =
    parentsWithSelf.filterIsInstance<KtModifierListOwner>().any { it.hasModifier(KtTokens.PRIVATE_KEYWORD) }

/** Also a class inside an `expect` class, which has no modifier of its own. */
internal fun KtClass.isExpect(): Boolean = parentsWithSelf.any { it is KtClass && it.hasModifier(KtTokens.EXPECT_KEYWORD) }

/** Whether detekt drops the finding of the rule on this declaration: by a `@Suppress` on it, around it or on the file. */
internal fun KtNamedDeclaration.isPairingSuppressed(): Boolean =
    parentsWithSelf.filterIsInstance<KtAnnotated>()
        .flatMap { it.annotationEntries }
        .filter { it.shortName?.asString() in SUPPRESS_ANNOTATIONS }
        .flatMap { it.valueArguments }
        .any { argument -> argument.getArgumentExpression()?.text.orEmpty().trim('"').matches(SUPPRESSED_PAIRING) }

/** Only the suffix declares a composable an entry point: without it, any composable can be a child. */
internal fun KtNamedFunction.canBeEntryPoint(suffixes: List<String>): Boolean =
    annotationEntries.isNotEmpty() && hasEntrySuffix(suffixes) && containingKtFile.isInSharedOrAndroidSourceSet() && !isPairingSuppressed()

internal fun KtNamedFunction.hasEntrySuffix(suffixes: List<String>): Boolean = suffixes.any { name.orEmpty().hasPrefixBefore(it) }

/** False for the bare suffix, which names no feature. */
internal fun String.hasPrefixBefore(suffix: String): Boolean = length > suffix.length && endsWith(suffix)

/** Nothing about the function says that it is a child, a member or one of several implementations. */
internal fun KtNamedFunction.isPlain(): Boolean =
    isTopLevel && receiverTypeReference == null && typeParameters.isEmpty() && modifierList?.contextParameterList == null &&
        !hasAnyModifier(listOf(KtTokens.EXPECT_KEYWORD, KtTokens.ACTUAL_KEYWORD)) &&
        valueParameters.none { it.isVarArg }

internal inline fun <reified T : KtDeclaration> List<KtFile>.declarations(): List<T> = flatMap { it.collectDescendantsOfType<T>() }

/** What stands next to [declaration], and itself: in the class around it, or at the top level of its package. */
internal fun List<KtFile>.siblingsOf(declaration: KtNamedDeclaration): List<KtNamedDeclaration> {
    val siblings = declaration.containingClassOrObject?.declarations
        ?: filter { it.packageFqName == declaration.containingKtFile.packageFqName }.flatMap { it.declarations }
    return siblings.filterIsInstance<KtNamedDeclaration>()
}

/** `main` for `app/src/main/kotlin/…`, and null outside the folder layout of Gradle. */
internal fun KtFile.sourceSet(): String? =
    (SOURCE_SET.find(virtualFilePath) ?: SOURCE_SET_WITHOUT_ROOT.find(virtualFilePath))?.groupValues?.get(1)

/** False on another platform, such as `desktopMain`, and in a flavor or a build type, where another variant has its own files. */
internal fun KtFile.isInSharedOrAndroidSourceSet(): Boolean = sourceSet().let { it == null || it in SHARED_AND_ANDROID }

/** `Guest`, `Checkout` and `Screen` for `GuestCheckoutScreen`. */
internal fun String.words(): Set<String> = WORD.findAll(this).map { it.value }.toSet()

private fun KtModifierListOwner.hasAnyModifier(modifiers: List<KtModifierKeywordToken>) = modifiers.any { hasModifier(it) }
